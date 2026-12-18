package pe.sisol.cecom.acceso;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Entrar, saber quién soy y cambiar mi clave. Salir lo atiende Spring Security. */
@RestController
@RequestMapping("/api/v1/sesion")
public class SesionController {

  /** Sesiones abiertas a la vez por una misma persona. Al pasar el tope se cierra la más vieja. */
  static final int SESIONES_MAXIMAS = 3;

  /** D215: la consola no se cierra sola; 30 días sin ningún uso es el tope técnico. */
  static final java.time.Duration SESION_ABIERTA = java.time.Duration.ofDays(30);

  /** Comprobaciones de clave a la vez, y cuánto espera una más antes de responder «ocupado». */
  static final int INGRESOS_A_LA_VEZ = 4;

  private static final CupoSimultaneo CUPO =
      new CupoSimultaneo(INGRESOS_A_LA_VEZ, java.time.Duration.ofMillis(400));

  public record Credenciales(String usuario, String clave) {}

  public record CambioDeClave(String actual, String nueva) {}

  /**
   * @param zonas todas sus zonas: la principal y las adicionales de un supervisor (D217, hallazgo
   *     172); vacía si no tiene zona
   */
  public record Yo(
      String usuario,
      String nombre,
      String rol,
      String zona,
      List<String> zonas,
      boolean debeCambiarClave,
      List<String> permisos) {}

  private final ServicioIngreso ingreso;
  private final ServicioUsuarios usuarios;
  private final FindByIndexNameSessionRepository<? extends Session> sesiones;
  private final HttpSessionSecurityContextRepository contextos =
      new HttpSessionSecurityContextRepository();

  public SesionController(
      ServicioIngreso ingreso,
      ServicioUsuarios usuarios,
      FindByIndexNameSessionRepository<? extends Session> sesiones) {
    this.ingreso = ingreso;
    this.usuarios = usuarios;
    this.sesiones = sesiones;
  }

  /** Entrega la ficha contra falsificación de peticiones que el navegador debe devolver. */
  @GetMapping("/csrf")
  public Map<String, String> csrf(HttpServletRequest pedido) {
    CsrfToken ficha = (CsrfToken) pedido.getAttribute(CsrfToken.class.getName());
    return Map.of("cabecera", ficha.getHeaderName(), "ficha", ficha.getToken());
  }

  @PostMapping("/ingresar")
  public ResponseEntity<Object> ingresar(
      @RequestBody Credenciales c, HttpServletRequest pedido, HttpServletResponse respuesta) {
    // Como mucho unas pocas comprobaciones de clave a la vez (hallazgo 142): lo que no cabe se
    // rechaza enseguida, sin ocupar una conexión a la base.
    ServicioIngreso.Resultado r =
        CUPO.ejecutar(
            () ->
                ingreso.ingresar(
                    c.usuario(), c.clave(), pedido.getRemoteAddr(), pedido.getHeader("User-Agent")),
            () -> null);
    if (r == null) {
      return ResponseEntity.status(429)
          .body(
              Map.of(
                  "mensaje",
                  "El servidor está atendiendo muchos ingresos a la vez. Espera unos segundos e"
                      + " intenta de nuevo."));
    }
    if (r.limiteDeConexion()) {
      return ResponseEntity.status(429)
          .body(
              Map.of(
                  "mensaje",
                  "Demasiados intentos desde esta conexión. Espera 10 minutos e intenta de"
                      + " nuevo."));
    }
    if (!r.exito()) {
      return ResponseEntity.status(401).body(Map.of("mensaje", ServicioIngreso.MENSAJE_RECHAZO));
    }
    abrirSesion(r.usuario().usuario(), pedido, respuesta);
    return ResponseEntity.ok(vista(r.usuario()));
  }

  @GetMapping("/yo")
  public Yo yo(@AuthenticationPrincipal UsuarioActual quien) {
    return vista(quien);
  }

  @PostMapping("/clave")
  public ResponseEntity<Map<String, String>> cambiarClave(
      @AuthenticationPrincipal UsuarioActual quien,
      @RequestBody CambioDeClave c,
      HttpServletRequest pedido) {
    // Hallazgo 164: comprobar la clave es caro a propósito; entra en el mismo tope que el ingreso.
    Boolean hecho =
        CUPO.ejecutar(
            () -> {
              ingreso.cambiarClavePropia(
                  quien,
                  c.actual(),
                  c.nueva(),
                  pedido.getRemoteAddr(),
                  pedido.getHeader("User-Agent"));
              return Boolean.TRUE;
            },
            () -> Boolean.FALSE);
    if (!Boolean.TRUE.equals(hecho)) {
      return ResponseEntity.status(429)
          .body(
              Map.of(
                  "mensaje",
                  "El servidor está atendiendo muchos ingresos a la vez. Espera unos segundos e"
                      + " intenta de nuevo."));
    }
    // Quien tuviera abierta otra sesión con la clave anterior queda fuera.
    HttpSession actual = pedido.getSession(false);
    usuarios.cerrarSesiones(quien.usuario(), actual == null ? null : actual.getId());
    return ResponseEntity.ok(Map.of("mensaje", "Clave cambiada."));
  }

  private Yo vista(UsuarioActual u) {
    return new Yo(
        u.usuario(),
        u.nombre(),
        u.rol(),
        u.zona(),
        usuarios.zonasDe(u),
        u.debeCambiarClave(),
        u.permisos().stream().sorted().toList());
  }

  private void abrirSesion(
      String usuario, HttpServletRequest pedido, HttpServletResponse respuesta) {
    // Sesión nueva siempre: nadie puede "prestar" un identificador de sesión preparado de antemano.
    HttpSession vieja = pedido.getSession(false);
    if (vieja != null) {
      vieja.invalidate();
    }
    cerrarLasMasViejas(usuario);
    // D215: la sesión de quien entró dura hasta 30 días sin uso. Cualquier otra (sin ingresar)
    // vence a los 30 minutos (spring.session.timeout), así no se acumulan en la base (hallazgo
    // 134).
    pedido.getSession(true).setMaxInactiveInterval((int) SESION_ABIERTA.toSeconds());
    // En la sesión solo se guarda el nombre de usuario. El rol y los permisos se leen de la base
    // en cada petición (FiltroUsuarioVigente), así un cambio surte efecto de inmediato.
    SecurityContext contexto = SecurityContextHolder.createEmptyContext();
    contexto.setAuthentication(
        UsernamePasswordAuthenticationToken.authenticated(usuario, null, List.of()));
    contextos.saveContext(contexto, pedido, respuesta);
  }

  private void cerrarLasMasViejas(String usuario) {
    List<? extends Session> abiertas =
        sesiones.findByPrincipalName(usuario).values().stream()
            .sorted(Comparator.comparing(Session::getCreationTime))
            .toList();
    for (int i = 0; i <= abiertas.size() - SESIONES_MAXIMAS; i++) {
      sesiones.deleteById(abiertas.get(i).getId());
    }
  }
}
