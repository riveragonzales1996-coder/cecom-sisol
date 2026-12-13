package pe.sisol.cecom.app;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Puerta de las rutas del celular ({@code /api/app/**}). En CADA petición lee el secreto del
 * celular de la cabecera Authorization y lo comprueba contra la base: no hay cookies ni sesión de
 * consola. Un secreto de celular no abre la consola, y una sesión de consola no abre estas rutas.
 *
 * <p>No es un componente de Spring a propósito: se registra a mano dentro de la cadena de seguridad
 * de la app (ver SeguridadConfig).
 */
public class FiltroAgenteApp extends OncePerRequestFilter {

  /** Lo único que funciona sin un celular registrado. */
  static final Set<String> SIN_SECRETO = Set.of("/api/app/v1/activar", "/api/app/v1/version");

  static final String ROL = "AGENTE_APP";
  private static final String PREFIJO = "Bearer ";

  private final ServicioAppSesion sesiones;
  private final LimiteDeFrecuencia limite;
  private final TopePorDireccion topeDirecciones;
  private final Clock reloj;

  public FiltroAgenteApp(
      ServicioAppSesion sesiones,
      LimiteDeFrecuencia limite,
      TopePorDireccion topeDirecciones,
      Clock reloj) {
    this.sesiones = sesiones;
    this.limite = limite;
    this.topeDirecciones = topeDirecciones;
    this.reloj = reloj;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest pedido, HttpServletResponse respuesta, FilterChain cadena)
      throws ServletException, IOException {
    if (SIN_SECRETO.contains(pedido.getRequestURI())) {
      cadena.doFilter(pedido, respuesta);
      return;
    }
    String cabecera = pedido.getHeader("Authorization");
    String secreto =
        cabecera != null && cabecera.startsWith(PREFIJO)
            ? cabecera.substring(PREFIJO.length()).strip()
            : null;
    Instant ahora = reloj.instant();
    // Detrás del proxy HTTPS, la dirección es la del celular (ver
    // server.request.header.forwarded.strategy).
    String direccion = pedido.getRemoteAddr();
    if (topeDirecciones.bloqueada(direccion, ahora)) {
      responder(
          respuesta,
          429,
          "DEMASIADOS_INTENTOS",
          "Demasiados intentos desde esta conexión. Espera 10 minutos e intenta de nuevo.");
      return;
    }
    ServicioAppSesion.Resultado r = sesiones.reconocer(secreto, ahora);
    if (r.estado() == ServicioAppSesion.Estado.REVOCADO) {
      responder(
          respuesta,
          401,
          "CELULAR_BLOQUEADO",
          "Este celular ya no está registrado. Pide un código nuevo al administrador.");
      return;
    }
    if (r.estado() != ServicioAppSesion.Estado.VIGENTE) {
      // Solo cuenta lo que obligó a buscar en la base: un secreto bien formado que no existe.
      if (Secretos.pareceSecreto(secreto)) {
        topeDirecciones.fallo(direccion, ahora);
      }
      responder(respuesta, 401, "SIN_REGISTRO", "Este celular no está registrado.");
      return;
    }
    if (!limite.permitir(r.agente().celularId(), ahora)) {
      responder(
          respuesta, 429, "DEMASIADAS_PETICIONES", "Demasiadas peticiones. Espera un minuto.");
      return;
    }
    SecurityContext contexto = SecurityContextHolder.createEmptyContext();
    contexto.setAuthentication(
        UsernamePasswordAuthenticationToken.authenticated(
            r.agente(), null, List.of(new SimpleGrantedAuthority("ROLE_" + ROL))));
    SecurityContextHolder.setContext(contexto);
    try {
      cadena.doFilter(pedido, respuesta);
    } finally {
      SecurityContextHolder.clearContext();
    }
  }

  static void responder(HttpServletResponse respuesta, int estado, String codigo, String mensaje)
      throws IOException {
    respuesta.setStatus(estado);
    respuesta.setContentType("application/json");
    respuesta.setCharacterEncoding(StandardCharsets.UTF_8.name());
    respuesta.getWriter().write("{\"codigo\":\"" + codigo + "\",\"mensaje\":\"" + mensaje + "\"}");
  }
}
