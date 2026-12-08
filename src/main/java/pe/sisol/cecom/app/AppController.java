package pe.sisol.cecom.app;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Rutas que usa la app del agente (fase F2.1): activar el celular, pantalla de inicio, aviso de uso
 * de la ubicación y salir. Solo responden a un celular registrado, salvo «activar» y «versión».
 */
@RestController
@RequestMapping("/api/app/v1")
public class AppController {

  /** Datos del celular que envía la app al activarse. */
  public record DatosDelCelular(String modelo, String android, String app) {}

  public record PedidoDeActivacion(String dni, String codigo, DatosDelCelular celular) {}

  public record RespuestaAlAviso(String version, Boolean aceptado) {}

  private final ServicioAppIngreso ingreso;
  private final ServicioAppSesion sesiones;
  private final ServicioAppInicio inicio;
  private final Clock reloj;

  public AppController(
      ServicioAppIngreso ingreso,
      ServicioAppSesion sesiones,
      ServicioAppInicio inicio,
      Clock reloj) {
    this.ingreso = ingreso;
    this.sesiones = sesiones;
    this.inicio = inicio;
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
