package pe.sisol.cecom.operacion;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.dominio.EquiposDelRelevo;
import pe.sisol.cecom.dominio.EstadoCelular;
import pe.sisol.cecom.dominio.EstadoGps;
import pe.sisol.cecom.dominio.EstadoSede;
import pe.sisol.cecom.dominio.Geo;
import pe.sisol.cecom.dominio.ReglasGps;
import pe.sisol.cecom.dominio.Turnos;

/**
 * Estado en vivo de las sedes y sus puestos en un turno. Lo calcula el servidor con su propia hora.
 * El supervisor solo recibe su zona. La ubicación (distancia, precisión) solo va a quien tiene el
 * permiso de verla; las coordenadas nunca salen en esta pantalla.
 */
@Service
public class ServicioTablero {

  /**
   * @param aproximada la ubicación la dio la red (Wi-Fi o antenas), no el GPS (D246)
   * @param simulada el celular la marcó como simulada (GPS falso, D247)
   */
  public record Gps(
      String estado,
      Double distanciaM,
      Double precisionM,
      Long minutos,
      boolean confiable,
      boolean aproximada,
      boolean simulada) {}

  public record SolicitudVista(
      long id,
      String tipo,
      String estado,
      String agente,
      Integer horas,
      String origen,
      String por,
      Integer minutos,
      boolean llegada,
      boolean puedoDecidir) {}

  /** Retén enviado que aún no llega. */
  public record RetenVista(String agente, String por, Integer minutos) {}

  /**
   * Último relevo de equipos del puesto (D51, D70).
   *
   * @param faltantes lo que no recibió, en palabras (null si recibió todo)
   */
  public record EquiposVista(
      String faltantes, boolean arma, String comentario, String agente, String hora) {}

  public record PuestoVista(
      long relevoId,
      String agente,
      boolean conArma,
      String estado,
      Double distanciaM,
      String validadoHora,
      String validadoPor,
      Gps gps,
      SolicitudVista solicitud,
      String coberturaTipo,
      String coberturaAgente,
      String enApoyoA,
      String excepcion,
      RetenVista reten,
      String celular,
      boolean celularAviso,
      EquiposVista equipos) {}

  public record SedeVista(
      short id,
      String codigo,
      String nombre,
      String zona,
      int radioM,
      String estado,
      int listos,
      int total,
      int pide,
      int sinAsignar,
      List<PuestoVista> puestos) {}

  public record Resumen(
      int cubiertas,
      int parciales,
      int pendientes,
      int sinRelevo,
      int sinAsignar,
      int puestos,
      int listos) {}

  /**
   * Servicios del turno (D57): cuántos agentes pide la operación contra cuántos hay, y cuántos
   * supervisores deben estar en servicio contra los que ese día trabajan.
   */
  public record Servicios(
      int requeridos,
      int programados,
      int enPuesto,
      int porConfirmar,
      int sinAsignar,
      int sobran,
      int supervisoresRequeridos,
      List<String> supervisores) {}

  public record Tablero(
      String fechaOperativa,
      String turno,
      String fase,
      String horaServidor,
      boolean conUbicacion,
      Resumen resumen,
      Servicios servicios,
      List<SedeVista> sedes) {}

  private static final DateTimeFormatter HORA = DateTimeFormatter.ofPattern("HH:mm:ss");

  private final OperacionRepositorio repo;
  private final Turnos turnos;
  private final Clock reloj;

  public ServicioTablero(OperacionRepositorio repo, Turnos turnos, Clock reloj) {
    this.repo = repo;
    this.turnos = turnos;
    this.reloj = reloj;
  }

  /** Turno a mostrar: el pedido o, si no se indica, el que la consola propone ahora. */
  public Turnos.TurnoOperativo turno(LocalDate fecha, String turno) {
    if (fecha == null || turno == null) {
      return turnos.propuesto(reloj.instant());
    }
    return new Turnos.TurnoOperativo(fecha, Turnos.Turno.valueOf(turno));
  }

  @Transactional
  public Tablero tablero(UsuarioActual quien, Turnos.TurnoOperativo t) {
    Instant ahora = reloj.instant();
    String turno = t.turno().name();
    repo.crearRelevosDelTurno(t.fechaOperativa(), turno);
    Turnos.Fase fase = turnos.fase(t, ahora);
    boolean conUbicacion = quien.puede("TELEMETRIA_VER");
    if (conUbicacion) {
      repo.registrarAccesoUbicacion(quien.id(), "TABLERO_TELEMETRIA", null);
    }
    ReglasGps.Parametros parametros = repo.parametrosGps();
    ReglasGps reglas = new ReglasGps(parametros);
    double factor = parametros.factorTransito();
    Map<Short, List<Geo.Punto>> pines = conUbicacion ? repo.pinesAdicionalesPorSede() : Map.of();

    Map<Short, List<PuestoVista>> porSede = new LinkedHashMap<>();
    for (OperacionRepositorio.FilaPuesto f : repo.puestos(t.fechaOperativa(), turno, null)) {
      porSede
          .computeIfAbsent(f.sedeId(), k -> new ArrayList<>())
          .add(vista(quien, f, conUbicacion, reglas, factor, ahora, pines.get(f.sedeId())));
    }

    List<SedeVista> sedes = new ArrayList<>();
    int cubiertas = 0;
    int parciales = 0;
    int pendientes = 0;
    int sinRelevo = 0;
    int sedesSinAsignar = 0;
    int puestosTotal = 0;
    int listosTotal = 0;
    int requeridos = 0;
    int puestosSinAsignar = 0;
    int sobran = 0;
    for (OperacionRepositorio.SedeFila s : repo.sedes(null)) {
      List<PuestoVista> ps = porSede.getOrDefault(s.id(), List.of());
      int listos = (int) ps.stream().filter(p -> EstadoSede.listo(p.estado())).count();
      // Un agente que salió por cambio de sede ya no está en su puesto.
      int fuera =
          (int)
              ps.stream().filter(p -> p.enApoyoA() != null && EstadoSede.listo(p.estado())).count();
      int pide = t.turno() == Turnos.Turno.NOCTURNO ? s.pideNocturno() : s.pideDiurno();
      int sinAsignar = Math.max(0, pide - ps.size());
      requeridos += pide;
      puestosSinAsignar += sinAsignar;
      sobran += Math.max(0, ps.size() - pide);
      EstadoSede e = EstadoSede.calcular(fase, listos - fuera, ps.size(), pide);
      switch (e) {
        case CUBIERTA -> cubiertas++;
        case PARCIAL -> parciales++;
        case PENDIENTE -> pendientes++;
        case SIN_RELEVO -> sinRelevo++;
        case SIN_ASIGNAR -> sedesSinAsignar++;
        case SIN_PUESTOS -> {
          // no cuenta
        }
      }
      puestosTotal += ps.size();
      listosTotal += listos - fuera;
      sedes.add(
          new SedeVista(
              s.id(),
              s.codigo(),
              s.nombre(),
              s.zona(),
              s.radioM(),
              e.name(),
              listos - fuera,
              ps.size(),
              pide,
              sinAsignar,
              ps));
    }
    Servicios servicios =
        new Servicios(
            requeridos,
            puestosTotal,
            listosTotal,
            puestosTotal - listosTotal,
            puestosSinAsignar,
            sobran,
            repo.configEntero(
                t.turno() == Turnos.Turno.NOCTURNO
                    ? "servicios.supervisores_noche"
                    : "servicios.supervisores_dia",
                t.turno() == Turnos.Turno.NOCTURNO ? 1 : 2),
            repo.supervisoresEnServicio(t.fechaOperativa(), turno));
    return new Tablero(
        t.fechaOperativa().toString(),
        turno,
        fase.name(),
        HORA.format(ahora.atZone(Turnos.LIMA)),
        conUbicacion,
        new Resumen(
            cubiertas,
            parciales,
            pendientes,
            sinRelevo,
            sedesSinAsignar,
            puestosTotal,
            listosTotal),
        servicios,
        sedes);
  }

  /**
   * Estado del GPS de un agente frente a su sede: el mismo cálculo para el tablero y para el mapa
   * de agentes. Se mide contra el punto que más favorece a la lectura: el principal o un pin
   * adicional (D91). Una lectura vieja se ve como «sin señal».
   */
  static Gps calcularGps(
      OperacionRepositorio.Lectura l,
      double sedeLatitud,
      double sedeLongitud,
      int radioM,
      List<Geo.Punto> pinesDeLaSede,
      ReglasGps reglas,
      double factor,
      Instant ahora) {
    if (l == null) {
      return new Gps(EstadoGps.SIN_SENAL.name(), null, null, null, false, false, false);
    }
    Geo.Medida m =
        Geo.medir(
            Puestos.puntos(sedeLatitud, sedeLongitud, radioM, pinesDeLaSede),
            l.latitud(),
            l.longitud());
    double d = m.distanciaM();
    int radio = m.punto().radioM();
    EstadoGps estado;
    if (d <= radio) {
      estado = EstadoGps.EN_PUESTO;
    } else if (d <= radio * factor) {
      estado = EstadoGps.EN_TRANSITO;
    } else {
      estado = EstadoGps.FUERA_RANGO;
    }
    estado = reglas.estadoVisible(estado, l.horaCelular(), ahora);
    return new Gps(
        estado.name(),
        estado == EstadoGps.SIN_SENAL ? null : d,
        l.precisionM(),
        Math.max(0, l.edadSegundos() / 60),
        l.confiable(),
        l.aproximada(),
        l.simulada());
  }

  private static PuestoVista vista(
      UsuarioActual quien,
      OperacionRepositorio.FilaPuesto f,
      boolean conUbicacion,
      ReglasGps reglas,
      double factor,
      Instant ahora,
      List<Geo.Punto> pinesDeLaSede) {
    Gps gps =
        conUbicacion
            ? calcularGps(
                f.lectura(),
                f.sedeLatitud(),
                f.sedeLongitud(),
                f.radioM(),
                pinesDeLaSede,
                reglas,
                factor,
                ahora)
            : null;
    SolicitudVista sv = null;
    if (f.solicitudId() != null) {
      boolean puedo =
          "PENDIENTE".equals(f.solicitudEstado())
              && quien.puede(
                  "DOBLE_TURNO".equals(f.solicitudTipo())
                      ? "DOBLE_TURNO_AUTORIZAR"
                      : "CAMBIO_SEDE_AUTORIZAR")
              && quien.esDeSuZona(f.zonaId());
      sv =
          new SolicitudVista(
              f.solicitudId(),
              f.solicitudTipo(),
              f.solicitudEstado(),
              f.solicitudAgente(),
              f.solicitudHoras(),
              f.solicitudOrigen(),
              f.solicitudPor(),
              f.solicitudMinutos(),
              f.solicitudLlegada(),
              puedo);
    }
    return new PuestoVista(
        f.relevoId(),
        f.agente(),
        f.conArma(),
        f.estado(),
        conUbicacion ? f.distanciaM() : null,
        f.validadoHora(),
        f.validadoPor(),
        gps,
        sv,
        f.coberturaTipo(),
        f.coberturaAgente(),
        f.enApoyoA(),
        f.excepcionMotivo(),
        f.retenEnvioId() == null
            ? null
            : new RetenVista(f.retenAgente(), f.retenPor(), f.retenMinutos()),
        conUbicacion && f.celular() != null
            ? EstadoCelular.describir(
                f.celular().gpsActivo(),
                f.celular().permiso(),
                f.celular().ahorroBateria(),
                f.celular().version(),
                f.celular().minutos())
            : null,
        conUbicacion
            && f.celular() != null
            && EstadoCelular.conProblema(
                f.celular().gpsActivo(), f.celular().permiso(), f.celular().ahorroBateria()),
        f.equipos() == null
            ? null
            : new EquiposVista(
                EquiposDelRelevo.nombres(f.equipos().faltantes()),
                f.equipos().arma(),
                f.equipos().comentario(),
                f.equipos().agente(),
                f.equipos().hora()));
  }
}
