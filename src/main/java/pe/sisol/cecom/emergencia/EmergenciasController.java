package pe.sisol.cecom.emergencia;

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
 * Emergencias en la consola (F1.8). Las ven administrador, operador y supervisores (PULSO_VER) y
 * las atiende cualquiera de ellos (EMERGENCIA_ATENDER).
 */
@RestController
public class EmergenciasController {

  public record Nota(String nota) {}

  private final ServicioEmergencias emergencias;

  public EmergenciasController(ServicioEmergencias emergencias) {
    this.emergencias = emergencias;
  }

  @GetMapping("/api/v1/emergencias")
  @PreAuthorize("hasAuthority('PULSO_VER')")
  public ServicioEmergencias.Panel panel(@AuthenticationPrincipal UsuarioActual quien) {
    return emergencias.panel(quien);
  }

  @PostMapping("/api/v1/emergencias/{id}/atender")
  @PreAuthorize("hasAuthority('EMERGENCIA_ATENDER')")
  public Map<String, String> atender(
      @AuthenticationPrincipal UsuarioActual quien, @PathVariable long id, @RequestBody Nota n) {
    return Map.of("mensaje", emergencias.atender(quien, id, n.nota()));
  }
}
