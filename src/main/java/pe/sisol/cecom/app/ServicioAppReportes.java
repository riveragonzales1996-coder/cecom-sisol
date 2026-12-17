package pe.sisol.cecom.app;

import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.asistencia.ServicioAsistencia;
import pe.sisol.cecom.dominio.ReglasPulso;
import pe.sisol.cecom.dominio.Turnos;
import pe.sisol.cecom.reportes.ServicioReportes;

/**
 * Reportes en cada ronda y confirmación de asistencia desde la app (F2.3). Las reglas son las de la
 * F1.7 (las mismas del Simulador) y las decide el servidor con su propia hora. Aquí se revisa lo
 * que envía el celular y se arma lo que necesita para sonar a tiempo: las rondas que le tocan y
 * cuándo se abre la confirmación de su próximo turno.
 */
@Service
public class ServicioAppReportes {

  private static final DateTimeFormatter HORA = DateTimeFormatter.ofPattern("HH:mm");
  private static final long EDAD_MAX_MS = 86_400_000L;

  /**
   * Tope de reportes seguidos de un agente (hallazgo 110): cada intento queda guardado, y uno sano
   * hace pocos por ronda. Con 20 en 15 minutos, el siguiente se rechaza sin guardarse.
   */
  static final int MAXIMO_EN_15_MIN = 20;

  private static final Duration VENTANA_TOPE = Duration.ofMinutes(15);

  /** La ronda abierta: hasta cuándo puede reportarse y si ya tiene su reporte aceptado. */
  public record RondaVista(String hora, String cierra, boolean hecha) {}

  /**
   * Las rondas que le tocan en su turno. Solo existe si está en servicio (D141) y aceptó el aviso
   * de uso de la ubicación (D173).
   */
  public record ReportesVista(RondaVista abierta, List<String> proximas, int toleranciaMin) {}

  /**
   * La confirmación de asistencia de su próximo turno (D62, D145 a D148). No usa la ubicación.
   *
   * @param abierta si ya puede responder
   * @param respuesta CONFIRMO, NO_IRA o null si todavía no respondió
   */
  public record AsistenciaVista(
      String fecha,
      String turno,
      String inicio,
      String puesto,
      String abre,
      String alerta,
      boolean abierta,
      String respuesta,
      String respondida,
      String motivo) {}

  /**
   * Resultado de «Enviar mi reporte».
   *
   * @param codigo ACEPTADO, YA_REGISTRADO, FUERA_GEOCERCA, LECTURA_ANTIGUA, BAJA_PRECISION,
   *     SIN_LECTURA, LO_DECIDE_EL_OPERADOR (llegó tarde, D198), SIN_SERVICIO o SIN_RONDA
   * @param reportes cómo quedan sus rondas (para que el celular deje de sonar)
   */
  public record ResultadoReporte(
      String codigo, boolean aceptado, String mensaje, String ronda, ReportesVista reportes) {}

  /**
   * Resultado de la confirmación de asistencia.
   *
   * @param codigo CONFIRMADA o NO_ASISTIRA
   */
  public record ResultadoAsistencia(String codigo, String mensaje, AsistenciaVista asistencia) {}

  private final ServicioReportes reportes;
  private final ServicioAsistencia asistencia;
  private final ServicioAppUbicacion ubicacion;

  public ServicioAppReportes(
      ServicioReportes reportes, ServicioAsistencia asistencia, ServicioAppUbicacion ubicacion) {
    this.reportes = reportes;
    this.asistencia = asistencia;
    this.ubicacion = ubicacion;
  }

  private static String hora(Instant i) {
    return HORA.format(i.atZone(Turnos.LIMA));
  }

  /** Las rondas que le tocan ahora (vacío si no está en servicio). */
  public Optional<ReportesVista> reportes(long agenteId, Instant ahora) {
    return reportes
        .rondasDe(agenteId, ahora)
        .map(
            r ->
                new ReportesVista(
                    r.abierta() == null
                        ? null
                        : new RondaVista(r.abierta().toString(), r.cierra().toString(), r.hecha()),
                    r.proximas().stream().map(Instant::toString).toList(),
                    r.toleranciaMin()));
  }

  /** La confirmación de su próximo turno (vacío si no tiene ninguno programado). */
  public Optional<AsistenciaVista> asistencia(long agenteId, Instant ahora) {
    return asistencia
        .delAgente(agenteId, ahora)
        .map(
            a ->
                new AsistenciaVista(
                    a.fecha(),
                    a.turno(),
                    a.inicio().toString(),
                    a.puesto(),
                    a.abre().toString(),
                    a.alerta().toString(),
                    a.abierta(),
                    a.respuesta(),
                    a.respondida() == null ? null : a.respondida().toString(),
                    a.motivo()));
  }

  /**
   * El agente tocó «Enviar mi reporte». La app ya envió una ubicación de ese momento; el servidor
   * decide con su hora y esa ubicación (regla 1). Sin el aviso aceptado no hay reportes (D173).
   *
   * @param edadMs cuánto tardó en llegar desde que lo hizo, medido con el reloj interno del celular
   *     (null si se reinició)
   */
  public ResultadoReporte reportar(
      AgenteActual quien, String uuidTexto, String horaCelularTexto, Long edadMs, Instant ahora) {
    ubicacion.exigirAviso(quien, ahora);
    UUID uuid;
    Instant horaCelular;
    try {
      uuid = UUID.fromString(uuidTexto);
      horaCelular = Instant.parse(horaCelularTexto);
    } catch (RuntimeException e) {
      throw new ErrorDeApp(
          400,
          "DATOS_INCOMPLETOS",
          "Faltan datos del reporte. Actualiza la app e intenta de nuevo.");
    }
    Integer edad =
        edadMs == null || edadMs < 0 || edadMs > EDAD_MAX_MS
            ? null
            : Integer.valueOf(edadMs.intValue());
    if (reportes.reportesDesde(quien.agenteId(), ahora.minus(VENTANA_TOPE)) >= MAXIMO_EN_15_MIN) {
      throw new ErrorDeApp(
          429,
          "DEMASIADOS_REPORTES",
          "Enviaste muchos reportes seguidos. Espera unos minutos; si no se acepta, avisa al"
              + " operador.");
    }
    ServicioReportes.Evaluacion e =
        reportes.registrarDesdeApp(quien.agenteId(), uuid, horaCelular, edad, ahora);
    ReportesVista vista = reportes(quien.agenteId(), ahora).orElse(null);
    String ronda = e.ronda() == null ? null : e.ronda().toString();
    return switch (e.desenlace()) {
      case ACEPTADO ->
          new ResultadoReporte(
              "ACEPTADO",
              true,
              "Tu reporte de las "
                  + ronda
                  + " quedó registrado."
                  + (e.siguiente() == null
                      ? ""
                      : " La próxima ronda es a las " + hora(e.siguiente()) + "."),
              ronda,
              vista);
      case YA_REGISTRADO ->
          new ResultadoReporte(
              "YA_REGISTRADO",
              true,
              "Tu reporte de las " + ronda + " ya estaba registrado.",
              ronda,
              vista);
      case RECHAZADO ->
          new ResultadoReporte(
              e.motivo().name(),
              false,
              textoRechazo(
                  e,
                  e.motivo() == ReglasPulso.Motivo.BAJA_PRECISION
                      && reportes.conUbicacionSimulada(quien.agenteId(), e.hecho())),
              ronda,
              vista);
      case LLEGO_TARDE ->
          new ResultadoReporte(
              "LO_DECIDE_EL_OPERADOR", false, ServicioReportes.textoRechazo(e), ronda, vista);
      case SIN_SERVICIO ->
          new ResultadoReporte(
              "SIN_SERVICIO",
              false,
              "Todavía no estás en servicio en este turno: los reportes empiezan cuando tu llegada"
                  + " queda registrada.",
              null,
              vista);
      case SIN_RONDA ->
          new ResultadoReporte(
              "SIN_RONDA",
              false,
              e.siguiente() == null
                  ? "No hay ninguna ronda abierta en este momento."
                  : "Todavía no toca reportarse: la próxima ronda es a las "
                      + hora(e.siguiente())
                      + ".",
              null,
              vista);
    };
  }

  /**
   * Por qué no se aceptó y qué hacer, en palabras sencillas.
   *
   * @param simulada la ubicación con la que se evaluó estaba marcada como simulada (D247)
   */
  private static String textoRechazo(ServicioReportes.Evaluacion e, boolean simulada) {
    String que =
        switch (e.motivo()) {
          case FUERA_GEOCERCA ->
              "tu ubicación está fuera de la zona de la sede. Vuelve a tu puesto e intenta de"
                  + " nuevo.";
          case LECTURA_ANTIGUA, SIN_LECTURA ->
              "no llegó una ubicación reciente de tu celular. Revisa que el GPS esté encendido e"
                  + " intenta de nuevo.";
          case BAJA_PRECISION ->
              simulada
                  ? "tu celular indica una ubicación simulada. Desactívala en los ajustes del"
                      + " celular e intenta de nuevo."
                  : "tu GPS no está preciso. Sal a un lugar abierto, espera unos segundos e intenta"
                      + " de nuevo.";
          case FUERA_DE_VENTANA -> "llegó fuera de la hora de la ronda.";
        };
    return "Tu reporte de las " + e.ronda() + " no se aceptó: " + que;
  }

  /**
   * El agente responde si asistirá a su próximo turno. Funciona aunque no haya aceptado el aviso de
   * ubicación: no la usa (D173, regla 8).
   */
  public ResultadoAsistencia confirmar(
      AgenteActual quien,
      String uuidTexto,
      Boolean asistira,
      String motivo,
      String horaCelularTexto,
      Instant ahora) {
    UUID uuid;
    Instant horaCelular;
    try {
      uuid = UUID.fromString(uuidTexto);
      horaCelular = Instant.parse(horaCelularTexto);
    } catch (RuntimeException e) {
      throw new ErrorDeApp(
          400, "DATOS_INCOMPLETOS", "Faltan datos de tu respuesta. Actualiza la app.");
    }
    if (asistira == null) {
      throw new ErrorDeApp(400, "DATOS_INCOMPLETOS", "Responde si asistirás o no.");
    }
    AsistenciaVista antes =
        asistencia(quien.agenteId(), ahora)
            .orElseThrow(
                () ->
                    new ErrorDeApp(
                        409, "NO_TOCA_CONFIRMAR", "No tienes un turno próximo que confirmar."));
    if (!antes.abierta()) {
      throw new ErrorDeApp(
          409,
          "NO_TOCA_CONFIRMAR",
          "Todavía no toca confirmar: se abre a las " + hora(Instant.parse(antes.abre())) + ".");
    }
    try {
      asistencia.responder(quien.agenteId(), uuid, asistira, motivo, horaCelular, "APP", ahora);
    } catch (ErrorDeNegocio e) {
      throw new ErrorDeApp(
          e.estadoHttp(),
          e.estadoHttp() == 400 ? "MOTIVO_CORTO" : "NO_TOCA_CONFIRMAR",
          e.getMessage());
    }
    AsistenciaVista despues = asistencia(quien.agenteId(), ahora).orElse(antes);
    String inicio = hora(Instant.parse(despues.inicio()));
    return asistira
        ? new ResultadoAsistencia(
            "CONFIRMADA",
            "Listo: confirmaste que asistirás a tu turno de las " + inicio + ".",
            despues)
        : new ResultadoAsistencia(
            "NO_ASISTIRA",
            "Tu aviso quedó registrado: no asistirás a tu turno de las "
                + inicio
                + ". El centro de control ya lo ve. Esto no reemplaza el permiso formal.",
            despues);
  }
}
