package pe.sisol.cecom.app;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import pe.sisol.cecom.acceso.CupoSimultaneo;
import pe.sisol.cecom.operacion.ServicioLlegada;

/**
 * Rutas que usa la app del agente: activar el celular, pantalla de inicio, aviso de uso de la
 * ubicación y salir (F2.1); enviar la ubicación y el estado del celular, reportar la llegada y el
 * relevo de equipos (F2.2); el reporte de cada ronda y la confirmación de asistencia (F2.3); la
 * ocurrencia con fotos y la emergencia (F2.4); «Mi semana» y «Mis horas» (F2.5). Solo responden a
 * un celular registrado, salvo «activar» y «versión», y siempre con lo del propio agente.
 */
@RestController
@RequestMapping("/api/app/v1")
public class AppController {

  /** Datos del celular que envía la app al activarse. */
  public record DatosDelCelular(String modelo, String android, String app) {}

  public record PedidoDeActivacion(String dni, String codigo, DatosDelCelular celular) {}

  public record RespuestaAlAviso(String version, Boolean aceptado) {}

  public record EnvioDeUbicaciones(
      List<ServicioAppUbicacion.LecturaApp> lecturas,
      ServicioAppUbicacion.EstadoDelCelular celular) {}

  /** Relevo de equipos (D51): lo que recibió, si recibe arma y sus accesorios, y un comentario. */
  public record RelevoDeEquipos(
      String uuid,
      List<String> recibidos,
      Boolean arma,
      List<String> armaRecibidos,
      String comentario,
      String horaCelular) {}

  /** «Enviar mi reporte» (F2.3): cuándo lo hizo, según el reloj interno del celular (D168). */
  public record EnvioDeReporte(String uuid, String horaCelular, Long edadMs) {}

  /** Confirmación de asistencia (D62): si asistirá y, si no, por qué. Sin ubicación. */
  public record RespuestaDeAsistencia(
      String uuid, Boolean asistira, String motivo, String horaCelular) {}

  /** Una ocurrencia (F2.4): su texto y cuántas fotos ya subió, una por envío. */
  public record EnvioDeOcurrencia(String uuid, String texto, Integer fotos, String horaCelular) {}

  /** Una emergencia (F2.4): la ubicación solo si toca enviarla (D204). */
  public record EnvioDeEmergencia(
      String uuid,
      String texto,
      String horaCelular,
      ServicioAppEmergencia.UbicacionApp ubicacion) {}

  /**
   * Respuesta a un envío: lo recibido, si la llegada se validó sola el resultado, y las rondas que
   * le tocan (para que el celular suene a tiempo, F2.3).
   */
  public record RespuestaEnvio(
      ServicioAppUbicacion.Recibido recibido,
      ServicioLlegada.Resultado llegada,
      ServicioAppReportes.ReportesVista reportes) {}

  /** Comprobaciones de código de activación a la vez (cada una cuesta lo que una clave). */
  static final int ACTIVACIONES_A_LA_VEZ = 4;

  private static final CupoSimultaneo CUPO_DE_ACTIVACIONES =
      new CupoSimultaneo(ACTIVACIONES_A_LA_VEZ, Duration.ofMillis(400));

  private final ServicioAppIngreso ingreso;
  private final ServicioAppSesion sesiones;
  private final ServicioAppInicio inicio;
  private final ServicioAppUbicacion ubicacion;
  private final ServicioLlegada llegada;
  private final ServicioAppEquipos equipos;
  private final ServicioAppReportes reportes;
  private final ServicioAppOcurrencias ocurrencias;
  private final ServicioAppEmergencia emergencia;
  private final ServicioAppSemana semana;
  private final ServicioAppHoras horas;
  private final Clock reloj;

  public AppController(
      ServicioAppIngreso ingreso,
      ServicioAppSesion sesiones,
      ServicioAppInicio inicio,
      ServicioAppUbicacion ubicacion,
      ServicioLlegada llegada,
      ServicioAppEquipos equipos,
      ServicioAppReportes reportes,
      ServicioAppOcurrencias ocurrencias,
      ServicioAppEmergencia emergencia,
      ServicioAppSemana semana,
      ServicioAppHoras horas,
      Clock reloj) {
    this.ingreso = ingreso;
    this.sesiones = sesiones;
    this.inicio = inicio;
    this.ubicacion = ubicacion;
    this.llegada = llegada;
    this.equipos = equipos;
    this.reportes = reportes;
    this.ocurrencias = ocurrencias;
    this.emergencia = emergencia;
    this.semana = semana;
    this.horas = horas;
    this.reloj = reloj;
  }

  @PostMapping("/activar")
  public ResponseEntity<Map<String, String>> activar(
      @RequestBody(required = false) PedidoDeActivacion p, HttpServletRequest pedido) {
    PedidoDeActivacion d = p == null ? new PedidoDeActivacion(null, null, null) : p;
    DatosDelCelular c = d.celular() == null ? new DatosDelCelular(null, null, null) : d.celular();
    // Como mucho unas pocas comprobaciones de código a la vez (hallazgo 142), aparte de las de la
    // consola: lo que no cabe se rechaza enseguida, sin ocupar una conexión a la base.
    ServicioAppIngreso.Activacion r =
        CUPO_DE_ACTIVACIONES.ejecutar(
            () ->
                ingreso.activar(
                    d.dni(),
                    d.codigo(),
                    c.modelo(),
                    c.android(),
                    c.app(),
                    pedido.getRemoteAddr(),
                    reloj.instant()),
            () -> null);
    if (r == null) {
      return ResponseEntity.status(429)
          .body(
              error(
                  "SERVIDOR_OCUPADO",
                  "El servidor está atendiendo muchas activaciones a la vez. Espera unos segundos"
                      + " e intenta de nuevo."));
    }
    if (r.limiteDeConexion()) {
      return ResponseEntity.status(429)
          .body(
              error(
                  "DEMASIADOS_INTENTOS",
                  "Demasiados intentos desde esta conexión. Espera 10 minutos e intenta de"
                      + " nuevo."));
    }
    if (!r.exito()) {
      return ResponseEntity.status(401)
          .body(error("ACTIVACION_RECHAZADA", ServicioAppIngreso.MENSAJE_RECHAZO));
    }
    Map<String, String> cuerpo = new LinkedHashMap<>();
    cuerpo.put("secreto", r.secreto());
    cuerpo.put("nombres", r.nombres());
    cuerpo.put("apellidos", r.apellidos());
    return ResponseEntity.ok(cuerpo);
  }

  /** Sin registro: la app pregunta si su versión todavía sirve antes de pedir nada más. */
  @GetMapping("/version")
  public Map<String, Integer> version() {
    return Map.of("minima", ServicioAppInicio.VERSION_MINIMA);
  }

  @GetMapping("/inicio")
  public ServicioAppInicio.Inicio inicio(@AuthenticationPrincipal AgenteActual quien) {
    return inicio.inicio(quien, reloj.instant());
  }

  @PostMapping("/consentimiento")
  public ServicioAppInicio.AvisoVista consentimiento(
      @AuthenticationPrincipal AgenteActual quien, @RequestBody RespuestaAlAviso r) {
    return inicio.responderAviso(quien, r.version(), r.aceptado(), reloj.instant());
  }

  /**
   * La app envía las ubicaciones de su cola. Después de guardarlas (y en otra transacción, para que
   * un rechazo no anule lo guardado) se intenta validar la llegada sola (D164).
   */
  @PostMapping("/lecturas")
  public RespuestaEnvio lecturas(
      @AuthenticationPrincipal AgenteActual quien,
      @RequestBody(required = false) EnvioDeUbicaciones envio) {
    ServicioAppUbicacion.Recibido r =
        ubicacion.recibir(
            quien,
            envio == null ? null : envio.lecturas(),
            envio == null ? null : envio.celular(),
            reloj.instant());
    ServicioLlegada.Resultado l = null;
    if (r.aceptadas() > 0) {
      l = intentarLlegada(quien, false);
      if (l != null && !l.validada()) {
        l = null; // solo se avisa a la app cuando se validó; si no, sigue esperando sin molestar
      }
    }
    return new RespuestaEnvio(
        r, l, reportes.reportes(quien.agenteId(), reloj.instant()).orElse(null));
  }

  /** El agente tocó «Reportar mi llegada». */
  @PostMapping("/llegada")
  public ServicioLlegada.Resultado llegada(@AuthenticationPrincipal AgenteActual quien) {
    ubicacion.exigirAviso(quien, reloj.instant());
    ServicioLlegada.Resultado l = intentarLlegada(quien, true);
    return l != null
        ? l
        : new ServicioLlegada.Resultado(
            "LO_DECIDE_EL_OPERADOR",
            "No se pudo validar tu llegada en este momento. Avisa al operador.",
            null);
  }

  /**
   * @param toco si el agente tocó el botón (un doble turno no se marca solo, D273)
   */
  private ServicioLlegada.Resultado intentarLlegada(AgenteActual quien, boolean toco) {
    try {
      return llegada.reportar(
          quien.agenteId(), quien.celularId(), quien.nombre(), reloj.instant(), toco);
    } catch (DataAccessException e) {
      return null; // el candado de la base no lo aceptó: lo decide el operador (ya quedó anotado)
    }
  }

  /** El agente marca los equipos que recibió al llegar (D51, D54, D70). */
  @PostMapping("/equipos")
  public ServicioAppEquipos.Registro equipos(
      @AuthenticationPrincipal AgenteActual quien,
      @RequestBody(required = false) RelevoDeEquipos e) {
    RelevoDeEquipos d = e == null ? new RelevoDeEquipos(null, null, null, null, null, null) : e;
    return equipos.registrar(
        quien,
        d.uuid(),
        d.recibidos(),
        d.arma(),
        d.armaRecibidos(),
        d.comentario(),
        d.horaCelular(),
        reloj.instant());
  }

  /** El agente tocó «Enviar mi reporte» en una ronda (F2.3, D139 a D142, D198). */
  @PostMapping("/reportes")
  public ServicioAppReportes.ResultadoReporte reporte(
      @AuthenticationPrincipal AgenteActual quien,
      @RequestBody(required = false) EnvioDeReporte e) {
    EnvioDeReporte d = e == null ? new EnvioDeReporte(null, null, null) : e;
    return reportes.reportar(quien, d.uuid(), d.horaCelular(), d.edadMs(), reloj.instant());
  }

  /** El agente responde si asistirá a su próximo turno (D62, D145 a D148). */
  @PostMapping("/asistencia")
  public ServicioAppReportes.ResultadoAsistencia asistencia(
      @AuthenticationPrincipal AgenteActual quien,
      @RequestBody(required = false) RespuestaDeAsistencia r) {
    RespuestaDeAsistencia d = r == null ? new RespuestaDeAsistencia(null, null, null, null) : r;
    return reportes.confirmar(
        quien, d.uuid(), d.asistira(), d.motivo(), d.horaCelular(), reloj.instant());
  }

  /**
   * Una foto de una ocurrencia, sola en su envío (hallazgo 47): el cuerpo es la imagen, de hasta
   * 700 KB.
   */
  @PostMapping("/ocurrencias/{uuid}/fotos/{orden}")
  public ServicioAppOcurrencias.ResultadoFoto foto(
      @AuthenticationPrincipal AgenteActual quien,
      @PathVariable String uuid,
      @PathVariable int orden,
      @RequestBody(required = false) byte[] imagen) {
    return ocurrencias.subirFoto(quien, uuid, orden, imagen, reloj.instant());
  }

  /** La ocurrencia: junta las fotos que ya llegaron y la registra (D58, D156). */
  @PostMapping("/ocurrencias")
  public ServicioAppOcurrencias.ResultadoOcurrencia ocurrencia(
      @AuthenticationPrincipal AgenteActual quien,
      @RequestBody(required = false) EnvioDeOcurrencia o) {
    EnvioDeOcurrencia d = o == null ? new EnvioDeOcurrencia(null, null, null, null) : o;
    return ocurrencias.registrar(
        quien, d.uuid(), d.texto(), d.fotos(), d.horaCelular(), reloj.instant());
  }

  /** El agente confirmó «Enviar emergencia» (D150 a D154, D204). */
  @PostMapping("/emergencia")
  public ServicioAppEmergencia.ResultadoEmergencia emergencia(
      @AuthenticationPrincipal AgenteActual quien,
      @RequestBody(required = false) EnvioDeEmergencia e) {
    EnvioDeEmergencia d = e == null ? new EnvioDeEmergencia(null, null, null, null) : e;
    return emergencia.enviar(
        quien, d.uuid(), d.texto(), d.horaCelular(), d.ubicacion(), reloj.instant());
  }

  /** Una ubicación mejor de la misma emergencia (el GPS tardó en encontrarla). */
  @PostMapping("/emergencia/{uuid}/ubicacion")
  public ServicioAppEmergencia.ResultadoEmergencia ubicacionDeEmergencia(
      @AuthenticationPrincipal AgenteActual quien,
      @PathVariable String uuid,
      @RequestBody(required = false) ServicioAppEmergencia.UbicacionApp u) {
    return emergencia.agregarUbicacion(quien, uuid, u, reloj.instant());
  }

  /** «Mi semana» (D38): su programación de hoy y los 7 días siguientes (D209). */
  @GetMapping("/semana")
  public ServicioAppSemana.SemanaVista semana(@AuthenticationPrincipal AgenteActual quien) {
    return semana.semana(quien, reloj.instant());
  }

  /** «Mis horas» (D46): su mes en curso, semana por semana, con el cálculo del tareo (D210). */
  @GetMapping("/horas")
  public ServicioAppHoras.HorasVista horas(@AuthenticationPrincipal AgenteActual quien) {
    return horas.horas(quien, reloj.instant());
  }

  @PostMapping("/salir")
  public Map<String, String> salir(@AuthenticationPrincipal AgenteActual quien) {
    sesiones.salir(quien);
    return Map.of("mensaje", "Tu cuenta se quitó de este celular.");
  }

  private static Map<String, String> error(String codigo, String mensaje) {
    Map<String, String> m = new LinkedHashMap<>();
    m.put("codigo", codigo);
    m.put("mensaje", mensaje);
    return m;
  }
}
