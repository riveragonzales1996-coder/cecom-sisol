package pe.sisol.cecom.operacion;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.dominio.Geo;
import pe.sisol.cecom.dominio.ReglasGps;
import pe.sisol.cecom.dominio.Turnos;
import pe.sisol.cecom.fuerazona.ServicioFueraDeZona;

/**
 * Recibe lecturas de ubicación y las CLASIFICA contra la geocerca que corresponde (regla 1: el
 * cálculo es siempre del servidor). Nunca modifica una lectura ni "acerca" a un agente (regla 2):
 * cada lectura se guarda tal como llegó, con la hora del celular y la hora de recepción (regla 4).
 *
 * <p>La usan el simulador de la PC de pruebas y la app Android (desde F2.2).
 */
@Service
public class ServicioUbicacion {

  /** Así llama Android al GPS. Cualquier otro proveedor (la red) da una ubicación aproximada. */
  public static final String PROVEEDOR_GPS = "gps";

  /** Hallazgo 292: cuánto puede equivocarse la ubicación de la red aunque diga ser precisa. */
  static final double ERROR_DE_LA_RED_M = 3_000;

  /** Desde cuánto antes del turno se sigue la ubicación de quien todavía no marcó su llegada. */
  private static final Duration ANTES_DE_LLEGAR = Duration.ofMinutes(10);

  /**
   * D273: a más de esta distancia de la sede, descontado todo lo que puede equivocarse su
   * ubicación, quien no marcó su doble turno ya se fue.
   */
  private static final double SE_FUE_M = 1_000;

  /**
   * De quien ya se fue sin marcar se guarda, como mucho, una ubicación en este tiempo (regla 8).
   */
  private static final Duration SE_FUE_CADA = Duration.ofMinutes(4);

  /**
   * Resultado de registrar una lectura.
   *
   * @param lejos si prueba que el agente está fuera de la geocerca. Una de la red (Wi-Fi o antenas)
   *     por sí sola no lo prueba: hacen falta varias seguidas (D246)
   */
  public record Registro(
      long lecturaId,
      String sede,
      Double distanciaM,
      String estado,
      boolean confiable,
      boolean lejos) {}

  private final OperacionRepositorio repo;
  private final Turnos turnos;
  private final Clock reloj;
  private final ServicioFueraDeZona fueraDeZona;

  public ServicioUbicacion(
      OperacionRepositorio repo, Turnos turnos, Clock reloj, ServicioFueraDeZona fueraDeZona) {
    this.repo = repo;
    this.turnos = turnos;
    this.reloj = reloj;
    this.fueraDeZona = fueraDeZona;
  }

  /**
   * Geocerca donde debe estar el agente en ese instante (si tiene un puesto en ese turno).
   *
   * <p>El turno que empieza vale desde 10 minutos antes; desde una hora antes, solo para quien ya
   * marcó su llegada (D265). A quien todavía no llega no se le sigue tan temprano (regla 8).
   */
  public Optional<OperacionRepositorio.Objetivo> objetivo(long agenteId, Instant hora) {
    Optional<OperacionRepositorio.Objetivo> o =
        objetivo(agenteId, hora, turnos.de(hora), ANTES_DE_LLEGAR);
    if (o.isEmpty()) {
      o = objetivo(agenteId, hora, turnos.propuesto(hora), ANTES_DE_LLEGAR);
    }
    Turnos.TurnoOperativo t = turnos.porEmpezar(hora);
    if (o.isEmpty()
        && repo.puestoOcupado(agenteId, t.fechaOperativa(), t.turno().name(), hora).isPresent()) {
      o = objetivo(agenteId, hora, t, Turnos.LLEGADA_DESDE);
    }
    return o;
  }

  /**
   * La geocerca del puesto al que el agente puede llegar ya (D265): sirve solo para medir la
   * ubicación que él envía al tocar «Reportar mi llegada» antes de que empiece su turno.
   */
  private Optional<OperacionRepositorio.Objetivo> puestoPorLlegar(long agenteId, Instant hora) {
    return objetivo(agenteId, hora, turnos.porEmpezar(hora), Turnos.LLEGADA_DESDE);
  }

  /**
   * La geocerca del doble turno que el agente todavía no marca (D273), también si es una cobertura
   * por horas en la sede donde acaba de trabajar: sirve para medir si ya puede tocar «Reportar mi
   * llegada», y para saber de qué sede es su emergencia. Todavía no está de turno.
   */
  public Optional<OperacionRepositorio.Objetivo> doblePorMarcar(long agenteId, Instant hora) {
    return repo.doblePorMarcar(agenteId, turnos.de(hora), hora)
        .map(OperacionRepositorio.DoblePorMarcar::sede)
        .or(
            () ->
                repo.coberturaPorMarcar(agenteId, hora)
                    .map(OperacionRepositorio.CoberturaPorMarcar::sede));
  }

  private Optional<OperacionRepositorio.Objetivo> objetivo(
      long agenteId, Instant hora, Turnos.TurnoOperativo t, Duration antes) {
    return repo.objetivo(agenteId, hora, t.fechaOperativa(), t.turno().name(), antes.toMinutes());
  }

  @Transactional
  public Optional<Registro> registrar(
      UUID uuid,
      long agenteId,
      double latitud,
      double longitud,
      double precisionM,
      Integer bateria,
      Instant horaCelular,
      String origen) {
    validar(latitud, longitud, precisionM, bateria);
    Optional<OperacionRepositorio.Objetivo> enTurno = objetivo(agenteId, horaCelular);
    Optional<OperacionRepositorio.Objetivo> objetivo =
        enTurno
            .or(() -> puestoPorLlegar(agenteId, horaCelular))
            .or(() -> doblePorMarcar(agenteId, horaCelular));
    if (objetivo.isEmpty()) {
      // Regla 8 (Ley 29733): solo se rastrea durante el turno asignado. Fuera de él, nada se
      // guarda.
      throw ErrorDeNegocio.conflicto(
          "El agente no tiene un turno asignado a esa hora: la ubicación no se guarda.");
    }
    return guardar(
        uuid,
        agenteId,
        latitud,
        longitud,
        precisionM,
        bateria,
        horaCelular,
        horaCelular,
        reloj.instant(),
        origen,
        null,
        objetivo.get(),
        enTurno.isPresent());
  }

  /** Qué pasó con una lectura de la app. */
  public enum Recepcion {
    NUEVA,
    REPETIDA,
    FUERA_DE_TURNO
  }

  /**
   * Una lectura de la app ya atendida.
   *
   * @param lejos si prueba que el agente está fuera de la geocerca, o que se fue sin marcar su
   *     doble turno. Solo decide si su celular deja de enviar
   */
  public record Recibida(Recepcion recepcion, boolean lejos) {}

  /**
   * Lectura enviada por la app (F2.2). La hora que vale es la del SERVIDOR: hora de recepción menos
   * la edad que midió el celular con su reloj interno (D168). Solo si no se pudo medir la edad se
   * usa la hora que dice el celular, y entonces vale como cualquier lectura (puede quedar tardía o
   * con hora adelantada).
   *
   * <p>No lanza error si el agente no tiene turno: la lectura se descarta (regla 8) y la app deja
   * de enviar. La de quien tiene un doble turno autorizado sin marcar se guarda como la de quien
   * todavía no llega (D265): solo mide; no abre alertas ni sale en el Mapa (D273). Si ya se fue, no
   * se guarda una detrás de otra: las apps anteriores a la 0.6.18 vuelven a empezar el envío cada
   * vez que el agente las tiene en pantalla.
   */
  @Transactional
  public Recibida registrarDeApp(
      UUID uuid,
      long agenteId,
      double latitud,
      double longitud,
      double precisionM,
      Integer bateria,
      Instant horaCelular,
      OperacionRepositorio.DatosApp app) {
    validar(latitud, longitud, precisionM, bateria);
    Instant recepcion = reloj.instant();
    Instant horaReal =
        app.edadMs() == null ? horaCelular : recepcion.minusMillis(app.edadMs().longValue());
    Optional<OperacionRepositorio.Objetivo> enTurno = objetivo(agenteId, horaReal);
    Optional<OperacionRepositorio.Objetivo> objetivo =
        enTurno.or(() -> puestoPorLlegar(agenteId, horaReal));
    boolean seFue = false;
    if (objetivo.isEmpty()) {
      objetivo = doblePorMarcar(agenteId, horaReal);
      if (objetivo.isEmpty()) {
        return new Recibida(Recepcion.FUERA_DE_TURNO, false);
      }
      seFue = !app.simulada() && seFue(objetivo.get(), latitud, longitud, precisionM, app);
      if (seFue && repo.hayLecturaDesde(agenteId, recepcion.minus(SE_FUE_CADA))) {
        return new Recibida(Recepcion.FUERA_DE_TURNO, true);
      }
    }
    boolean sinMarcarYLejos = seFue;
    return guardar(
            uuid,
            agenteId,
            latitud,
            longitud,
            precisionM,
            bateria,
            horaCelular,
            horaReal,
            recepcion,
            "APP",
            app,
            objetivo.get(),
            enTurno.isPresent())
        .map(r -> new Recibida(Recepcion.NUEVA, r.lejos() || sinMarcarYLejos))
        .orElse(new Recibida(Recepcion.REPETIDA, false));
  }

  /**
   * D273: si quien no marcó su doble turno ya está lejos de la sede aun contando lo que puede
   * equivocarse esa ubicación, también una imprecisa. No valida nada ni abre ninguna alerta: solo
   * sirve para dejar de seguirlo. Bajo techo en la sede no se llega a esa distancia.
   */
  private boolean seFue(
      OperacionRepositorio.Objetivo g,
      double latitud,
      double longitud,
      double precisionM,
      OperacionRepositorio.DatosApp app) {
    double margen =
        PROVEEDOR_GPS.equals(app.proveedor())
            ? precisionM
            : Math.max(precisionM, ERROR_DE_LA_RED_M);
    return Geo.medir(
                Puestos.puntos(
                    g.latitud(), g.longitud(), g.radioM(), repo.pinesAdicionales(g.sedeId())),
                latitud,
                longitud)
            .distanciaM()
        > SE_FUE_M + margen;
  }

  /** Comprueba que los números de una lectura tengan sentido (lanza IllegalArgumentException). */
  public static void validar(double latitud, double longitud, double precisionM, Integer bateria) {
    Geo.validar(latitud, longitud);
    if (!Double.isFinite(precisionM) || precisionM < 0 || precisionM > 100_000) {
      throw new IllegalArgumentException("Precisión inválida");
    }
    if (bateria != null && (bateria < 0 || bateria > 100)) {
      throw new IllegalArgumentException("Batería inválida");
    }
  }

  /**
   * @param horaCelular la hora que dice el celular (se guarda tal cual, regla 4)
   * @param horaReal la hora con la que se aplican las reglas
   * @param enTurno false si todavía no empieza a trabajar y solo se mide si ya llegó (D265, D273)
   */
  private Optional<Registro> guardar(
      UUID uuid,
      long agenteId,
      double latitud,
      double longitud,
      double precisionM,
      Integer bateria,
      Instant horaCelular,
      Instant horaReal,
      Instant recepcion,
      String origen,
      OperacionRepositorio.DatosApp app,
      OperacionRepositorio.Objetivo g,
      boolean enTurno) {
    ReglasGps reglas = new ReglasGps(repo.parametrosGps());
    boolean delGps = app == null || PROVEEDOR_GPS.equals(app.proveedor());
    ReglasGps.Lectura anterior =
        repo.anteriorConfiable(agenteId, horaReal)
            .map(
                a ->
                    new ReglasGps.Lectura(
                        a.latitud(), a.longitud(), margenParaElSalto(a, delGps), a.horaCelular()))
            .orElse(null);
    // Si la sede tiene pines adicionales, vale el punto que más favorece a la lectura (D91).
    Geo.Punto punto =
        Geo.medir(
                Puestos.puntos(
                    g.latitud(), g.longitud(), g.radioM(), repo.pinesAdicionales(g.sedeId())),
                latitud,
                longitud)
            .punto();
    ReglasGps.Resultado r =
        reglas.clasificar(
            new ReglasGps.Geocerca(punto.latitud(), punto.longitud(), punto.radioM()),
            new ReglasGps.Lectura(latitud, longitud, precisionM, horaReal),
            anterior,
            recepcion);
    Optional<Long> id =
        repo.guardarLectura(
            uuid, agenteId, latitud, longitud, precisionM, bateria, horaCelular, r, origen, app);
    if (id.isEmpty()) {
      return Optional.empty(); // el mismo envío ya había llegado: no se duplica
    }
    // Hallazgo 151: una lectura sin edad medida y con la hora del celular adelantada no puede dejar
    // el estado del agente «en el futuro»: congelaba el contador de lecturas fuera (sin alerta de
    // salida), tapaba la alerta «sin señal» y escondía las lecturas reales siguientes. La lectura
    // se guarda tal como llegó (regla 4); el estado y las alertas usan, como mucho, la hora en que
    // llegó al servidor.
    Instant horaEstado = horaReal.isAfter(recepcion) ? recepcion : horaReal;
    // D245: una ubicación que el celular marcó como simulada es dudosa (regla 3): no cuenta como
    // «en su puesto» ni como «fuera», así que no reinicia el contador ni abre o cierra la alerta
    // de salida. D247: en cambio, avisa al centro de control.
    boolean simulada = app != null && app.simulada();
    // D246: solo cuenta como «fuera» la lectura que lo prueba, y la de la red pesa menos.
    ReglasGps.Evidencia evidencia =
        simulada ? ReglasGps.Evidencia.NINGUNA : reglas.evidencia(r, punto.radioM(), precisionM);
    // Hallazgo 221: «seguidas» también en el tiempo. Si la lectura «fuera» anterior es más vieja
    // que la ventana, la cuenta empieza de nuevo. Se compara con la hora real de la lectura.
    OperacionRepositorio.FueraSeguidas antes = repo.fueraSeguidas(agenteId);
    int fuera =
        reglas.actualizarContadorFuera(
            antes.cuenta(), evidencia, antes.ultimaEn(), horaEstado, repo.ventanaFuera());
    Instant fueraUltimaEn =
        switch (evidencia) {
          case FUERA -> horaEstado;
          case EN_PUESTO -> null;
          case NINGUNA -> antes.ultimaEn(); // no prueba nada: ni suma ni reinicia (D246)
        };
    repo.actualizarEstadoAgente(
        agenteId,
        id.get(),
        horaEstado,
        r.estado().name(),
        r.distanciaM(),
        precisionM,
        bateria,
        fuera,
        fueraUltimaEn);
    // D249: llegó una ubicación: si tenía una alerta «sin señal», vuelve.
    fueraDeZona.llegoUbicacion(agenteId, g.sedeId(), recepcion);
    if (simulada) {
      fueraDeZona.revisarSimulada(agenteId, g.sedeId(), id.get(), horaEstado);
    } else if (enTurno || evidencia == ReglasGps.Evidencia.EN_PUESTO) {
      // D227: si ya estuvo en su puesto y salió, alerta a la central. Quien todavía no llega a su
      // turno (D265) no «salió» de ningún puesto, aunque antes haya trabajado en esa sede.
      fueraDeZona.revisar(
          agenteId,
          g.sedeId(),
          punto.radioM(),
          id.get(),
          horaEstado,
          r,
          evidencia,
          fuera,
          delGps,
          reglas);
    }
    return Optional.of(
        new Registro(
            id.get(),
            g.sedeNombre(),
            r.distanciaM(),
            r.estado().name(),
            r.confiable() && !simulada,
            evidencia == ReglasGps.Evidencia.FUERA
                && (delGps || reglas.debeAlertarFuera(fuera, false))));
  }

  /**
   * Hallazgo 292: el margen de la lectura anterior al buscar un salto imposible. La de la red
   * (Wi-Fi o antenas) a veces está a cientos de metros aunque declare 20: comparada con ella, la
   * buena del GPS que llega segundos después parecía un viaje a más de 200 km/h y no movía el
   * punto. Contra una de la red se da un margen amplio; un salto de muchos kilómetros se sigue
   * marcando. Es solo para esta comparación: ninguna ubicación guardada cambia (regla 2).
   */
  private static double margenParaElSalto(
      OperacionRepositorio.Lectura anterior, boolean laNuevaEsDelGps) {
    return laNuevaEsDelGps && anterior.aproximada()
        ? Math.max(anterior.precisionM(), ERROR_DE_LA_RED_M)
        : anterior.precisionM();
  }
}
