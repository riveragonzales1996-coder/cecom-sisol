package pe.sisol.cecom.acceso;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * En CADA petición vuelve a leer de la base a la persona de la sesión:
 *
 * <ul>
 *   <li>si ya no está activa (bloqueada o de baja), la sesión se cierra en ese momento;
 *   <li>sus permisos son los de ahora, no los del momento en que entró;
 *   <li>si tiene una clave temporal, solo puede cambiarla: nada más funciona hasta que lo haga.
 * </ul>
 *
 * <p>No es un componente de Spring a propósito: se registra a mano dentro de la cadena de seguridad
 * (ver SeguridadConfig) para que corra después de leer la sesión y antes de revisar permisos.
 */
public class FiltroUsuarioVigente extends OncePerRequestFilter {

  private final UsuarioRepositorio usuarios;

  public FiltroUsuarioVigente(UsuarioRepositorio usuarios) {
    this.usuarios = usuarios;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest pedido, HttpServletResponse respuesta, FilterChain cadena)
      throws ServletException, IOException {
    Authentication actual = SecurityContextHolder.getContext().getAuthentication();
    boolean conSesion =
        actual != null
            && actual.isAuthenticated()
            && !(actual instanceof AnonymousAuthenticationToken)
            && actual.getPrincipal() instanceof String;
    if (!conSesion) {
      cadena.doFilter(pedido, respuesta);
      return;
    }
    Optional<UsuarioActual> vigente = usuarios.vigente((String) actual.getPrincipal());
    if (vigente.isEmpty()) {
      HttpSession sesion = pedido.getSession(false);
      if (sesion != null) {
        sesion.invalidate();
      }
      SecurityContextHolder.clearContext();
      responder(respuesta, 401, "SESION_CERRADA", "Tu sesión se cerró. Vuelve a ingresar.");
      return;
    }
    UsuarioActual quien = vigente.get();
    List<GrantedAuthority> permisos = new ArrayList<>();
    permisos.add(new SimpleGrantedAuthority("ROLE_" + quien.rol()));
    for (String p : quien.permisos()) {
      permisos.add(new SimpleGrantedAuthority(p));
    }
    SecurityContext contexto = SecurityContextHolder.createEmptyContext();
    contexto.setAuthentication(
        UsernamePasswordAuthenticationToken.authenticated(quien, null, permisos));
    SecurityContextHolder.setContext(contexto);
    if (quien.debeCambiarClave() && esDatoProtegido(pedido)) {
      responder(
          respuesta,
          403,
          "CAMBIO_DE_CLAVE",
          "Antes de continuar debes cambiar tu clave temporal.");
      return;
    }
    cadena.doFilter(pedido, respuesta);
  }

  /** Con clave temporal solo se permite la propia sesión (saber quién soy, cambiar clave, salir). */
  private static boolean esDatoProtegido(HttpServletRequest pedido) {
    String ruta = pedido.getRequestURI();
    return ruta.startsWith("/api/") && !ruta.startsWith("/api/v1/sesion/");
  }

  private static void responder(HttpServletResponse respuesta, int estado, String codigo, String m)
      throws IOException {
    respuesta.setStatus(estado);
    respuesta.setContentType("application/json");
    respuesta.setCharacterEncoding(StandardCharsets.UTF_8.name());
    respuesta
        .getWriter()
        .write("{\"codigo\":\"" + codigo + "\",\"mensaje\":\"" + m.replace("\"", "'") + "\"}");
  }
}
