package pe.sisol.cecom.operacion;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.dominio.Geo;
import pe.sisol.cecom.dominio.MotivoSinUbicacion;
import pe.sisol.cecom.dominio.ReglasGps;
import pe.sisol.cecom.dominio.Turnos;

/**
 * Los agentes en el mapa de la consola (F2.2): dónde está cada agente con turno según la última
 * ubicación que mandó su celular EN ESE TURNO (regla 8: nada de turnos anteriores ni de fuera del
 * turno). La ubicación se muestra tal como llegó: nunca se mueve ni se corrige (regla 2). Cada
 * consulta queda en el registro de accesos a ubicaciones (regla 8).
 *
 * <p>Hallazgos 223 y 224: el punto y su color van en la última lectura CONFIABLE del turno; una más
 * nueva pero imprecisa se envía aparte («reciente») para dibujarla solo como área aproximada. Qué
 * se muestra lo decide {@link ServicioTablero#ver}, igual que en «Sedes y relevos».
 */
@Service
public class ServicioMapaAgentes {

  /** Retén con turno pero todavía sin puesto al que ir: no hay sede contra la cual medir. */
  public static final String EN_ESPERA = "EN_ESPERA";

  static final String RECURSO = "MAPA_AGENTES";

  private static final DateTimeFormatter HORA = DateTimeFormatter.ofPattern("HH:mm:ss");

  /** Igual que en Programación → Personal. */
  private static final DateTimeFormatter DIA_Y_HORA =
      DateTimeFormatter.ofPattern("dd/MM HH:mm").withZone(Turnos.LIMA);

  /**
   * Un agente en el mapa. La ubicación (latitud, longitud, precisión, minutos) es la de la lectura
   * con la que se decidió el estado, tal como llegó.
   *
   * @param estado EN_PUESTO, EN_TRANSITO, FUERA_RANGO, SIN_SENAL (su última ubicación es vieja),
   *     POR_CONFIRMAR (la lectura no prueba si está dentro o fuera) o EN_ESPERA
   * @param minutos cuánto hace que se tomó la ubicación
   * @param distanciaM a cuántos metros está del punto de su sede (null si no aplica)
   * @param confiable si esa lectura es confiable; si no lo es, se dibuja solo como área aproximada
   * @param reciente una lectura más nueva pero imprecisa, que no cambia el estado (null si no hay)
   * @param precisaHaceMin si la lectura es imprecisa, hace cuántos minutos fue su última lectura
   *     confiable del turno (null si no aplica o no tuvo ninguna)
   */
  public record AgenteVista(
      String agente,
      String tipo,
      String zona,
      String sede,
      String estado,
      double latitud,
      double longitud,
      double precisionM,
      long minutos,
      Double distanciaM,
      boolean confiable,
      boolean simulada,
      boolean aproximada,
      Reciente reciente,
      Long precisaHaceMin) {}

  /** Hallazgo 223: la lectura más nueva, cuando es imprecisa: solo un área aproximada. */
  public record Reciente(
      double latitud, double longitud, double precisionM, long minutos, boolean aproximada) {}

  /**
   * Hallazgo 300: un agente con turno que todavía no mandó su ubicación, y por qué.
   *
   * @param motivo un {@link MotivoSinUbicacion}; la consola lo dice en palabras
   * @param minutos hace cuánto informó su celular ese problema (permiso o GPS), o hace cuánto se
   *     conectó su app sin mandar ubicación; null en los demás motivos
   * @param ultimoContacto día y hora del último contacto de su celular, solo si no abrió la app en
   *     este turno
   */
  public record AgenteSinUbicacion(
      String agente,
      String tipo,
      String zona,
      String sede,
      MotivoSinUbicacion motivo,
      Long minutos,
      String ultimoContacto) {}

  /**
   * @param sinUbicacion agentes con turno ahora, con un puesto al que ir, que todavía no mandaron
   *     ninguna ubicación en este turno: siempre es el tamaño de la lista
   * @param listaSinUbicacion quiénes son y por qué, ordenados por motivo (primero lo que hay que
   *     resolver primero) y después por sede (hallazgo 300)
   * @param retenesEnEspera retenes sin puesto al que ir y sin ubicación que mostrar: es lo normal,
   *     no envían ubicación hasta que los mandan a un puesto (D188)
   * @param puestosCubiertos titulares que no vinieron y cuyo puesto ya cubre otra persona: no se
   *     espera su ubicación ni hay que llamarlos
   * @param sinCelular agentes con turno ahora marcados «No tiene celular» (D274): no envían
   *     ubicación y nunca se dibujan
   */
  public record MapaAgentes(
      String hora,
      List<AgenteVista> agentes,
      int sinUbicacion,
      List<AgenteSinUbicacion> listaSinUbicacion,
      int retenesEnEspera,
      int puestosCubiertos,
      int sinCelular) {}

  private final OperacionRepositorio repo;
  private final Clock reloj;

  public ServicioMapaAgentes(OperacionRepositorio repo, Clock reloj) {
    this.repo = repo;
    this.reloj = reloj;
  }

  @Transactional
  public MapaAgentes agentes(UsuarioActual quien) {
    if (!quien.puede("TELEMETRIA_VER")) {
      throw new ErrorDeNegocio(403, "No tienes permiso para ver la ubicación de los agentes.");
    }
    Instant ahora = reloj.instant();
    repo.registrarAccesoUbicacion(quien.id(), RECURSO, null);
    ReglasGps.Parametros parametros = repo.parametrosGps();
    ReglasGps reglas = new ReglasGps(parametros);
    double factor = parametros.factorTransito();
    Map<Short, List<Geo.Punto>> pines = repo.pinesAdicionalesPorSede();

    List<AgenteVista> agentes = new ArrayList<>();
    List<AgenteSinUbicacion> sinUbicacion = new ArrayList<>();
    int retenesEnEspera = 0;
    int puestosCubiertos = 0;
    int sinCelular = 0;
    boolean gestionaPersonal = quien.puede("PERSONAL_GESTIONAR");
    for (OperacionRepositorio.AgenteEnTurno a : repo.agentesEnTurno(ahora)) {
      if (a.sinCelular()) {
        // D274: tampoco si se lo robaron en este turno. Dónde quedó su celular no dice dónde está
        // él.
        sinCelular++;
        continue;
      }
      if (a.lectura() == null) {
        // Hallazgo 227: el retén en espera no envía ubicación (D188). Contarlo entre «los que
        // todavía no mandaron su ubicación» dejaba ese aviso siempre encendido y tapaba a quien de
        // verdad debía estar enviando y no envía.
        if (a.sedeId() == null) {
          retenesEnEspera++;
        } else if (a.puestoCubierto()) {
          puestosCubiertos++;
        } else {
          sinUbicacion.add(sinUbicacion(a, gestionaPersonal, ahora));
        }
        continue;
      }
      List<Geo.Punto> pinesDeLaSede = a.sedeId() == null ? null : pines.get(a.sedeId());
      agentes.add(vista(a, pinesDeLaSede, reglas, factor, ahora));
    }
    agentes.sort(Comparator.comparing(AgenteVista::agente));
    sinUbicacion.sort(
        Comparator.comparing(AgenteSinUbicacion::motivo)
            .thenComparing(AgenteSinUbicacion::sede)
            .thenComparing(AgenteSinUbicacion::agente));
    return new MapaAgentes(
        HORA.format(ahora.atZone(Turnos.LIMA)),
        agentes,
        sinUbicacion.size(),
        sinUbicacion,
        retenesEnEspera,
        puestosCubiertos,
        sinCelular);
  }

  /** Hallazgo 300: por qué no manda su ubicación alguien que tiene un puesto al que ir. */
  static AgenteSinUbicacion sinUbicacion(
      OperacionRepositorio.AgenteEnTurno a, boolean gestionaPersonal, Instant ahora) {
    MotivoSinUbicacion.SuApp app = a.app();
    MotivoSinUbicacion motivo = MotivoSinUbicacion.de(app, ahora).para(gestionaPersonal);
    Instant desdeCuando =
        switch (motivo) {
          case SIN_PERMISO_PRECISO, GPS_APAGADO -> app.estadoEn();
          case ENVIO_SIN_EMPEZAR, CONECTADA_SIN_UBICACION -> app.contacto();
          default -> null;
        };
    return new AgenteSinUbicacion(
        a.agente(),
        a.tipo(),
        a.zona(),
        sede(a),
        motivo,
        desdeCuando == null
            ? null
            : Long.valueOf(Math.max(0, Duration.between(desdeCuando, ahora).toMinutes())),
        motivo == MotivoSinUbicacion.APP_SIN_ABRIR && app.contacto() != null
            ? DIA_Y_HORA.format(app.contacto())
            : null);
  }

  private static String sede(OperacionRepositorio.AgenteEnTurno a) {
    return a.sedeId() == null ? null : a.sedeCodigo() + " · " + a.sedeNombre();
  }

  /** Un agente que tiene al menos una lectura en este turno, tal como se dibuja. */
  static AgenteVista vista(
      OperacionRepositorio.AgenteEnTurno a,
      List<Geo.Punto> pinesDeLaSede,
      ReglasGps reglas,
      double factor,
      Instant ahora) {
    ServicioTablero.Vista v;
    if (a.sedeId() == null) {
      // Hallazgo 227: el retén sin puesto no tiene sede contra la cual medir y no envía
      // ubicación mientras espera: que su última lectura sea vieja no es «sin señal». Siempre
      // «retén en espera»; la consola dice de hace cuántos minutos es esa ubicación.
      ServicioTablero.Eleccion e =
          ServicioTablero.elegir(a.lectura(), a.confiable(), reglas, ahora);
      v = new ServicioTablero.Vista(EN_ESPERA, null, e.punto(), e.reciente(), e.precisa());
    } else {
      v =
          ServicioTablero.ver(
              a.lectura(),
              a.confiable(),
              a.sedeLatitud(),
              a.sedeLongitud(),
              a.radioM(),
              pinesDeLaSede,
              reglas,
              factor,
              ahora);
    }
    OperacionRepositorio.Lectura l = v.punto();
    OperacionRepositorio.Lectura r = v.reciente();
    return new AgenteVista(
        a.agente(),
        a.tipo(),
        a.zona(),
        sede(a),
        v.estado(),
        l.latitud(),
        l.longitud(),
        l.precisionM(),
        ServicioTablero.minutos(l),
        v.distanciaM(),
        l.confiable(),
        l.simulada(),
        l.aproximada(),
        r == null
            ? null
            : new Reciente(
                r.latitud(),
                r.longitud(),
                r.precisionM(),
                ServicioTablero.minutos(r),
                r.aproximada()),
        v.precisa() == null ? null : ServicioTablero.minutos(v.precisa()));
  }
}
