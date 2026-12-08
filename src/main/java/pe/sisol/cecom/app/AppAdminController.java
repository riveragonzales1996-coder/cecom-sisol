package pe.sisol.cecom.app;

import java.util.List;
import java.util.Map;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import pe.sisol.cecom.acceso.UsuarioActual;

/**
 * Lo que el administrador hace en la consola con la app de los agentes (Programación → Personal):
 * ver su estado, generar el código de activación y bloquearla.
 */
@RestController
@PreAuthorize("hasAuthority('PERSONAL_GESTIONAR')")
public class AppAdminController {

  public record Motivo(String motivo) {}

  private final ServicioAppIngreso ingreso;

  public AppAdminController(ServicioAppIngreso ingreso) {
    this.ingreso = ingreso;
  }

  @GetMapping("/api/v1/personal/app")
  public List<ServicioAppIngreso.EstadoApp> estados(@AuthenticationPrincipal UsuarioActual quien) {
    return ingreso.estados(quien);
  }

  /**
   * El código viaja una sola vez, en esta respuesta. No se puede volver a pedir: se genera otro.
   */
  @PostMapping("/api/v1/personal/agentes/{id}/app/codigo")
  public ServicioAppIngreso.CodigoEntregado generarCodigo(
      @AuthenticationPrincipal UsuarioActual quien, @PathVariable long id) {
    return ingreso.generarCodigo(quien, id);
  }

  @PostMapping("/api/v1/personal/agentes/{id}/app/bloquear")
  public Map<String, String> bloquear(
      @AuthenticationPrincipal UsuarioActual quien, @PathVariable long id, @RequestBody Motivo m) {
    return Map.of("mensaje", ingreso.bloquear(quien, id, m.motivo()));
  }
}
