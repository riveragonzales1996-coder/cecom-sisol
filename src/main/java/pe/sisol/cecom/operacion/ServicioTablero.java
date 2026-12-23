package pe.sisol.cecom.operacion;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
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
   * Estado solo de pantalla (hallazgos 223 y 224): la lectura no prueba si el agente está dentro o
   * fuera de su geocerca, porque es imprecisa o porque está tan cerca del borde que podría estar
   * dentro. Nunca se guarda en la base: la lectura queda tal como llegó (regla 2).
   */
  public static final String POR_CONFIRMAR = "POR_CONFIRMAR";

  /**
   * Lo que se muestra de la ubicación de un agente. Los datos (distancia, precisión, minutos) son
   * los de la lectura con la que se decidió el estado.
   *
   * @param estado EN_PUESTO, EN_TRANSITO, FUERA_RANGO, SIN_SENAL o POR_CONFIRMAR
   * @param confiable si esa lectura es confiable
   * @param aproximada la ubicación la dio la red (Wi-Fi o antenas), no el GPS (D246)
   * @param simulada el celular la marcó como simulada (GPS falso, D247)
   * @param reciente una lectura más nueva pero imprecisa, que no cambia el estado (null si no hay)
   * @param precisaHaceMin si el estado sale de una lectura imprecisa, hace cuántos minutos fue su
   *     última lectura confiable del turno (null si no aplica o no tuvo ninguna)
   */
  public record Gps(
      String estado,
      Double distanciaM,
      Double precisionM,
      Long minutos,
      boolean confiable,
      boolean aproximada,
      boolean simulada,
      Reciente reciente,
      Long precisaHaceMin) {}

  /** Hallazgo 223: la lectura más nueva, cuando es imprecisa y no cambia el estado. */
  public record Reciente(double precisionM, long minutos, boolean aproximada) {}

  /**
   * Hallazgo 223: de las lecturas del turno, cuál se muestra como punto y cuál solo como área
   * aproximada.
   *
   * @param punto la lectura con la que se decide el estado
   * @param reciente una más nueva pero imprecisa: se dibuja solo como área aproximada (o null)
   * @param precisa cuando «punto» es imprecisa, la última confiable del turno, ya vieja (o null)
   * @param sinSenal la lectura más nueva de cualquier calidad ya es vieja
   */
  record Eleccion(
      OperacionRepositorio.Lectura punto,
      OperacionRepositorio.Lectura reciente,
      OperacionRepositorio.Lectura precisa,
      boolean sinSenal) {}

  /**
   * Lo mismo, con el estado frente a la sede. Lleva las lecturas enteras (con sus coordenadas) para
   * el mapa; al tablero solo sale {@link #gps()}, que no las tiene.
   */
  record Vista(
      String estado,
      Double distanciaM,
      OperacionRepositorio.Lectura punto,
      OperacionRepositorio.Lectura reciente,
      OperacionRepositorio.Lectura precisa) {

    Gps gps() {
      if (punto == null) {
        return new Gps(estado, null, null, null, false, false, false, null, null);
      }
      return new Gps(
          estado,
          distanciaM,
          punto.precisionM(),
          minutos(punto),
          punto.confiable(),
          punto.aproximada(),
          punto.simulada(),
          reciente == null
              ? null
              : new Reciente(reciente.precisionM(), minutos(reciente), reciente.aproximada()),
          precisa == null ? null : minutos(precisa));
    }
  }

  /** Hace cuántos minutos se tomó una lectura. */
  static long minutos(OperacionRepositorio.Lectura l) {
    return Math.max(0, l.edadSegundos() / 60);
  }

  /**
   * Quien ya estaba autorizado a quedarse en doble turno en un puesto y no tiene celular, cuando
   * después se pidió a otro: todavía se puede registrar que se quedó (D275).
   *
   * @param id el número de su solicitud
   * @param desde a qué hora se puede, si el turno todavía no empieza; si no, null
   */
  public record OtroSinCelular(long id, Integer horas, String desde) {}

  /**
   * La solicitud en curso de un puesto.
   *
   * @param hasta a qué hora terminan las horas de un doble turno, o null si es un cambio de sede
   * @param puedoRetirar si puede retirar un doble turno ya autorizado que el agente todavía no
   *     marcó (D273). Una solicitud pendiente se retira en «Solicitudes», como siempre
   * @param botonDesde a qué hora le sale al agente el botón para marcar su doble turno autorizado,
   *     si el turno todavía no empieza; si no, null
   * @param botonHasta hasta qué hora le sale, si antes de que terminen sus horas empieza su propio
   *     turno; si no, null
   * @param suTurno a qué hora empieza ese turno suyo (solo con botonHasta)
   * @param otroAutorizado quien ya estaba autorizado y todavía puede marcar, si se pidió a otro
   * @param sinCelular si quien se queda no tiene celular: lo registra el operador (D275)
   * @param yaNoSeRegistra si no tiene celular y ya pasó la hora de botonHasta: va primero su turno
   * @param otroSinCelular ese «otroAutorizado», si no tiene celular; si no, null
   */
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
      boolean puedoDecidir,
      String hasta,
      boolean puedoRetirar,
      String botonDesde,
      String botonHasta,
      String suTurno,
      String otroAutorizado,
      boolean sinCelular,
      boolean yaNoSeRegistra,
      OtroSinCelular otroSinCelular) {}

  /** Retén enviado que aún no llega. */
  public record RetenVista(String agente, String por, Integer minutos) {}

  /**
   * Último relevo de equipos del puesto (D51, D70).
   *
   * @param faltantes lo que no recibió, en palabras (null si recibió todo)
   */
  public record EquiposVista(
      String faltantes, boolean arma, String comentario, String agente, String hora) {}

  /**
   * Un puesto del turno.
   *
   * @param faltaQueMarque si es una cobertura por horas que el agente tiene que marcar tocando
   *     «Reportar mi llegada», porque ya estaba en esa sede (D273)
   * @param sinCelular si al titular se le puede registrar a mano su ingreso a ese turno (D275)
   * @param sinApp si el titular no tiene la app activa
   * @param aMano lo que se registró a mano en este puesto, del más antiguo al más nuevo (D275)
   * @param yaNoSeRegistra por qué ya no se le registra a mano, aunque no tenga celular; null si se
   *     puede o si no le toca
   * @param registraHasta hasta qué hora se le registra una cobertura en la sede donde acaba de
   *     trabajar, si antes de que terminen sus horas empieza su propio turno; si no, null
   * @param suTurno a qué hora empieza ese turno suyo (solo con registraHasta)
   */
  public record PuestoVista(
      long relevoId,
      String agente,
      boolean conArma,
      String estado,
      boolean faltaQueMarque,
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
      EquiposVista equipos,
      boolean sinCelular,
      boolean sinApp,
      List<IngresoAManoRepositorio.Registro> aMano,
      String yaNoSeRegistra,
      String registraHasta,
      String suTurno) {}

  /**
   * Una sede con sus puestos del turno.
   *
   * @param dobles los dobles turnos de este turno que ya terminaron en ella (D273)
   */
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
      List<PuestoVista> puestos,
      List<OperacionRepositorio.DobleTerminado> dobles) {}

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
  private final IngresoAManoRepositorio ingresosAMano;
  private final Turnos turnos;
  private final Clock reloj;

  public ServicioTablero(
      OperacionRepositorio repo,
      IngresoAManoRepositorio ingresosAMano,
      Turnos turnos,
      Clock reloj) {
    this.repo = repo;
    this.ingresosAMano = ingresosAMano;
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

    Map<Long, List<IngresoAManoRepositorio.Registro>> aMano =
        ingresosAMano.delTurno(t.fechaOperativa(), turno).stream()
            .collect(Collectors.groupingBy(IngresoAManoRepositorio.Registro::relevoId));

    Instant inicio = turnos.inicio(t);
    Instant fin = turnos.fin(t);
    Map<Short, List<PuestoVista>> porSede = new LinkedHashMap<>();
    for (OperacionRepositorio.FilaPuesto f : repo.puestos(t.fechaOperativa(), turno, null)) {
      porSede
          .computeIfAbsent(f.sedeId(), k -> new ArrayList<>())
          .add(
              vista(
                  quien,
                  f,
                  conUbicacion,
                  reglas,
                  factor,
                  ahora,
                  pines.get(f.sedeId()),
                  inicio,
                  fin,
                  aMano.getOrDefault(f.relevoId(), List.of())));
    }
    Map<Short, List<OperacionRepositorio.DobleTerminado>> dobles =
        repo.doblesTerminados(t.fechaOperativa(), turno).stream()
            .collect(Collectors.groupingBy(OperacionRepositorio.DobleTerminado::sedeId));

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
              ps,
              dobles.getOrDefault(s.id(), List.of())));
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

  /** Si una lectura ya es vieja para mostrarla como actual (los minutos de «sin señal»). */
  private static boolean vieja(OperacionRepositorio.Lectura l, ReglasGps reglas, Instant ahora) {
    return reglas.estadoVisible(EstadoGps.EN_PUESTO, l.horaCelular(), ahora) == EstadoGps.SIN_SENAL;
  }

  /**
   * Hallazgo 223: qué lectura se muestra. Antes el punto iba siempre en la última lectura, aunque
   * fuera imprecisa (de la red, ±180 m): el agente «saltaba» cientos de metros y se ponía rojo sin
   * haberse movido. Ahora:
   *
   * <ul>
   *   <li>«Sin señal» se decide, como siempre, con la lectura más nueva de CUALQUIER calidad: un
   *       celular que solo da lecturas imprecisas no está apagado.
   *   <li>Si la más nueva es confiable, el punto va en ella. Si es simulada también manda ella: la
   *       consola avisa del GPS falso (D247) y no se sabe dónde está el agente.
   *   <li>Si la más nueva es imprecisa y hay una confiable que todavía vale (no es vieja), el punto
   *       sigue en la confiable, con su hora real, y la nueva se dibuja aparte como área
   *       aproximada.
   *   <li>Si no hay ninguna confiable que valga, solo queda la imprecisa: área aproximada.
   * </ul>
   *
   * <p>Aquí solo se elige qué dibujar: ninguna lectura se mueve, se corrige ni se mezcla con otra
   * (regla 2), y las alertas no usan esta función.
   *
   * @param ultima la última lectura del turno, de cualquier calidad
   * @param confiable la última lectura confiable del turno (puede ser la misma, o null)
   */
  static Eleccion elegir(
      OperacionRepositorio.Lectura ultima,
      OperacionRepositorio.Lectura confiable,
      ReglasGps reglas,
      Instant ahora) {
    if (vieja(ultima, reglas, ahora)) {
      return new Eleccion(ultima, null, null, true);
    }
    if (ultima.confiable() || ultima.simulada()) {
      return new Eleccion(ultima, null, null, false);
    }
    if (confiable != null && !vieja(confiable, reglas, ahora)) {
      return new Eleccion(confiable, ultima, null, false);
    }
    return new Eleccion(ultima, null, confiable, false);
  }

  /**
   * Estado del GPS de un agente frente a su sede: el mismo cálculo para el tablero y para el mapa
   * de agentes. Se mide contra el punto que más favorece a la lectura: el principal o un pin
   * adicional (D91). Una lectura vieja se ve como «sin señal».
   *
   * <p>Hallazgo 224: el color sale de la misma regla que usan las alertas (D246, {@link
   * ReglasGps#evidencia}). «En tránsito» y «fuera de rango» solo cuando la lectura PRUEBA que está
   * fuera (ni restándole su margen de error entra en la geocerca); si no prueba nada (imprecisa,
   * simulada o en el borde), el estado es «por confirmar». Antes un agente a 85 m con ±45 m salía
   * «en tránsito» en la consola mientras que para la alerta esa lectura no probaba nada.
   *
   * @param ultima la última lectura del turno, de cualquier calidad (null si no hay ninguna)
   * @param confiable la última lectura confiable del turno (puede ser la misma, o null)
   */
  static Vista ver(
      OperacionRepositorio.Lectura ultima,
      OperacionRepositorio.Lectura confiable,
      double sedeLatitud,
      double sedeLongitud,
      int radioM,
      List<Geo.Punto> pinesDeLaSede,
      ReglasGps reglas,
      double factor,
      Instant ahora) {
    if (ultima == null) {
      return new Vista(EstadoGps.SIN_SENAL.name(), null, null, null, null);
    }
    Eleccion e = elegir(ultima, confiable, reglas, ahora);
    if (e.sinSenal()) {
      return new Vista(EstadoGps.SIN_SENAL.name(), null, e.punto(), null, null);
    }
    OperacionRepositorio.Lectura l = e.punto();
    Geo.Medida m =
        Geo.medir(
            Puestos.puntos(sedeLatitud, sedeLongitud, radioM, pinesDeLaSede),
            l.latitud(),
            l.longitud());
    double d = m.distanciaM();
    int radio = m.punto().radioM();
    EstadoGps porDistancia;
    if (d <= radio) {
      porDistancia = EstadoGps.EN_PUESTO;
    } else if (d <= radio * factor) {
      porDistancia = EstadoGps.EN_TRANSITO;
    } else {
      porDistancia = EstadoGps.FUERA_RANGO;
    }
    ReglasGps.Evidencia evidencia =
        l.simulada()
            ? ReglasGps.Evidencia.NINGUNA
            : reglas.evidencia(
                new ReglasGps.Resultado(
                    d, porDistancia, l.bajaConfianza(), l.saltoImposible(), l.horaFutura(), false),
                radio,
                l.precisionM());
    String estado = evidencia == ReglasGps.Evidencia.NINGUNA ? POR_CONFIRMAR : porDistancia.name();
    return new Vista(estado, d, l, e.reciente(), e.precisa());
  }

  /** Lo que sale al tablero de {@link #ver}: sin coordenadas. */
  static Gps calcularGps(
      OperacionRepositorio.Lectura ultima,
      OperacionRepositorio.Lectura confiable,
      double sedeLatitud,
      double sedeLongitud,
      int radioM,
      List<Geo.Punto> pinesDeLaSede,
      ReglasGps reglas,
      double factor,
      Instant ahora) {
    return ver(
            ultima,
            confiable,
            sedeLatitud,
            sedeLongitud,
            radioM,
            pinesDeLaSede,
            reglas,
            factor,
            ahora)
        .gps();
  }

  /**
   * Por qué ya no se registra a mano a quien no tiene celular en unas horas extras (una cobertura
   * por horas): ya pasaron, o a esta hora va primero su propio turno. Así no se ofrece lo que el
   * servidor rechazaría ({@link ServicioIngresoAMano#registrar}) ni se cuenta como pendiente.
   */
  private static String yaNoSeRegistra(
      OperacionRepositorio.FilaPuesto f, Instant ahora, Instant finDelTurno) {
    if (!f.sinCelular() || !f.horasExtra()) {
      return null;
    }
    String conOtro = ahora.isBefore(finDelTurno) ? " Si hace falta, cubre el puesto con otro." : "";
    if (!ahora.isBefore(f.fin())) {
      return "Sus horas ya pasaron (de "
          + DobleTurno.hora(f.inicio())
          + " a "
          + DobleTurno.hora(f.fin())
          + "): ya no se registran."
          + conOtro;
    }
    return f.leTocaSuTurno()
        ? "Ya le toca su propio turno: su ingreso se registra en ese turno, no en estas horas extras."
            + conOtro
        : null;
  }

  private static PuestoVista vista(
      UsuarioActual quien,
      OperacionRepositorio.FilaPuesto f,
      boolean conUbicacion,
      ReglasGps reglas,
      double factor,
      Instant ahora,
      List<Geo.Punto> pinesDeLaSede,
      Instant inicio,
      Instant fin,
      List<IngresoAManoRepositorio.Registro> aMano) {
    // Hallazgo 284: a quien salió por un cambio de sede autorizado no se le mide contra su sede de
    // origen: salía «fuera de rango» aquí y «en puesto» en el mapa, que usa la sede de destino.
    Gps gps =
        conUbicacion && f.enApoyoA() == null
            ? calcularGps(
                f.lectura(),
                f.confiable(),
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
      boolean doble = "DOBLE_TURNO".equals(f.solicitudTipo());
      boolean decide =
          quien.puede(doble ? "DOBLE_TURNO_AUTORIZAR" : "CAMBIO_SEDE_AUTORIZAR")
              && quien.esDeSuZona(f.zonaId());
      // Autorizado y con el puesto todavía pendiente: nadie lo marcó (D273).
      boolean faltaQueMarque =
          doble && "AUTORIZADA".equals(f.solicitudEstado()) && "PENDIENTE".equals(f.estado());
      Instant desde = f.solicitudCuentaDesde() == null ? inicio : f.solicitudCuentaDesde();
      Instant termina = doble ? DobleTurno.fin(desde, f.solicitudHoras(), fin) : null;
      Instant botonHasta =
          faltaQueMarque ? DobleTurno.botonHasta(f.solicitudSuTurno(), termina) : null;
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
              "PENDIENTE".equals(f.solicitudEstado()) && decide,
              doble ? DobleTurno.hora(termina) : null,
              faltaQueMarque && (decide || f.solicitudPorId() == quien.id()),
              faltaQueMarque && ahora.isBefore(inicio) ? DobleTurno.hora(inicio) : null,
              botonHasta == null ? null : DobleTurno.hora(botonHasta),
              botonHasta == null ? null : DobleTurno.hora(f.solicitudSuTurno()),
              f.otroAutorizado(),
              f.solicitudSinCelular(),
              f.solicitudSinCelular() && botonHasta != null && !ahora.isBefore(botonHasta),
              f.otroSinCelular() == null
                  ? null
                  : new OtroSinCelular(
                      f.otroSinCelular(),
                      f.otroHoras(),
                      ahora.isBefore(inicio) ? DobleTurno.hora(inicio) : null));
    }
    Instant registraHasta =
        f.sinCelular() && f.faltaQueMarque() ? DobleTurno.botonHasta(f.suTurno(), f.fin()) : null;
    return new PuestoVista(
        f.relevoId(),
        f.agente(),
        f.conArma(),
        f.estado(),
        f.faltaQueMarque(),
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
                f.equipos().hora()),
        f.sinCelular(),
        f.sinApp(),
        aMano,
        yaNoSeRegistra(f, ahora, fin),
        registraHasta == null ? null : DobleTurno.hora(registraHasta),
        registraHasta == null ? null : DobleTurno.hora(f.suTurno()));
  }
}
