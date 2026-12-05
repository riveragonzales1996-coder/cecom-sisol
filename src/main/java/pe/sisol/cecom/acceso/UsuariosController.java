package pe.sisol.cecom.acceso;

import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Administración de usuarios de la consola. Solo quien tiene el permiso USUARIOS_GESTIONAR. */
@RestController
@RequestMapping("/api/v1/usuarios")
@PreAuthorize("hasAuthority('USUARIOS_GESTIONAR')")
public class UsuariosController {

  public record Nuevo(String usuario, String nombre, String rol, String zona) {}

  public record RolYZona(String rol, String zona) {}

  private final ServicioUsuarios servicio;

  public UsuariosController(ServicioUsuarios servicio) {
    this.servicio = servicio;
  }

  @GetMapping
  public List<UsuarioRepositorio.Vista> listar() {
    return servicio.listar();
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  public ServicioUsuarios.ClaveEntregada crear(
      @AuthenticationPrincipal UsuarioActual quien, @RequestBody Nuevo n) {
    return servicio.crear(quien, n.usuario(), n.nombre(), n.rol(), n.zona());
  }

  @PostMapping("/{id}/bloquear")
  public Map<String, String> bloquear(
      @AuthenticationPrincipal UsuarioActual quien, @PathVariable long id) {
    servicio.bloquear(quien, id);
    return Map.of("mensaje", "Usuario bloqueado. Sus sesiones se cerraron.");
  }

  @PostMapping("/{id}/desbloquear")
  public Map<String, String> desbloquear(
      @AuthenticationPrincipal UsuarioActual quien, @PathVariable long id) {
    servicio.desbloquear(quien, id);
    return Map.of("mensaje", "Usuario desbloqueado.");
  }

  @PostMapping("/{id}/baja")
  public Map<String, String> baja(
      @AuthenticationPrincipal UsuarioActual quien, @PathVariable long id) {
    servicio.darDeBaja(quien, id);
    return Map.of("mensaje", "Usuario dado de baja. Su historial se conserva.");
  }

  @PostMapping("/{id}/clave-temporal")
  public ServicioUsuarios.ClaveEntregada claveTemporal(
      @AuthenticationPrincipal UsuarioActual quien, @PathVariable long id) {
    return servicio.claveTemporal(quien, id);
  }

  @PutMapping("/{id}/rol")
  public Map<String, String> rol(
      @AuthenticationPrincipal UsuarioActual quien,
      @PathVariable long id,
      @RequestBody RolYZona r) {
    servicio.cambiarRol(quien, id, r.rol(), r.zona());
    return Map.of("mensaje", "Rol actualizado. Debe volver a ingresar.");
  }
}
