package pe.sisol.cecom.app;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import pe.sisol.cecom.operacion.ServicioLlegada;

/**
 * Rutas que usa la app del agente: activar el celular, pantalla de inicio, aviso de uso de la
 * ubicación y salir (F2.1); enviar la ubicación y el estado del celular, reportar la llegada y el
 * relevo de equipos (F2.2); el reporte de cada ronda y la confirmación de asistencia (F2.3). Solo
 * responden a un celular registrado, salvo «activar» y «versión».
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

  /**
   * Respuesta a un envío: lo recibido, si la llegada se validó sola el resultado, y las rondas que
   * le tocan (para que el celular suene a tiempo, F2.3).
   */
  public record RespuestaEnvio(
      ServicioAppUbicacion.Recibido recibido,
      ServicioLlegada.Resultado llegada,
      ServicioAppReportes.ReportesVista reportes) {}

  private final ServicioAppIngreso ingreso;
  private final ServicioAppSesion sesiones;
  private final ServicioAppInicio inicio;
  private final ServicioAppUbicacion ubicacion;
  private final ServicioLlegada llegada;
  private final ServicioAppEquipos equipos;
  private final ServicioAppReportes reportes;
  private final Clock reloj;

  public AppController(
      ServicioAppIngreso ingreso,
      ServicioAppSesion sesiones,
      ServicioAppInicio inicio,
      ServicioAppUbicacion ubicacion,
      ServicioLlegada llegada,
      ServicioAppEquipos equipos,
      ServicioAppReportes reportes,
      Clock reloj) {
    this.ingreso = ingreso;
    this.sesiones = sesiones;
    this.inicio = inicio;
    this.ubicacion = ubicacion;
    this.llegada = llegada;
    this.equipos = equipos;
    this.reportes = reportes;
    this.reloj = reloj;
  }

  @PostMapping("/activar")
  public ResponseEntity<Map<String, String>> activar(
      @RequestBody(required = false) PedidoDeActivacion p, HttpServletRequest pedido) {
    PedidoDeActivacion d = p == null ? new PedidoDeActivacion(null, null, null) : p;
    DatosDelCelular c = d.celular() == null ? new DatosDelCelular(null, null, null) : d.celular();
    ServicioAppIngreso.Activacion r =
        ingreso.activar(
            d.dni(),
            d.codigo(),
            c.modelo(),
            c.android(),
            c.app(),
            pedido.getRemoteAddr(),
            reloj.instant());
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
      l = intentarLlegada(quien);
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
    ServicioLlegada.Resultado l = intentarLlegada(quien);
    return l != null
        ? l
        : new ServicioLlegada.Resultado(
            "LO_DECIDE_EL_OPERADOR",
            "No se pudo validar tu llegada en este momento. Avisa al operador.",
            null);
  }

  private ServicioLlegada.Resultado intentarLlegada(AgenteActual quien) {
    try {
      return llegada.reportar(quien.agenteId(), quien.celularId(), quien.nombre(), reloj.instant());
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
