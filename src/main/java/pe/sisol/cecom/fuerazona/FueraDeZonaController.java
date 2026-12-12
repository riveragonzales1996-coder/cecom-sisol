package pe.sisol.cecom.fuerazona;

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
 * Alertas «salió de su puesto» (D227). Ver exige PULSO_VER; atender, ALERTA_SILENCIAR (supervisor,
 * operador y administrador, igual que las alarmas por reporte omitido: D149).
 */
@RestController
public class FueraDeZonaController {

  public record Nota(String nota) {}

  public record Varias(List<Long> ids, String nota) {}

  private final ServicioFueraDeZona servicio;

  public FueraDeZonaController(ServicioFueraDeZona servicio) {
    this.servicio = servicio;
  }

  @GetMapping("/api/v1/fuera-de-puesto")
  @PreAuthorize("hasAuthority('PULSO_VER')")
  public ServicioFueraDeZona.Panel panel(@AuthenticationPrincipal UsuarioActual quien) {
    return servicio.panel(quien);
  }

  @PostMapping("/api/v1/fuera-de-puesto/alertas/atender-varias")
  @PreAuthorize("hasAuthority('ALERTA_SILENCIAR')")
  public Map<String, String> atenderVarias(
      @AuthenticationPrincipal UsuarioActual quien, @RequestBody Varias v) {
    return Map.of("mensaje", servicio.atenderVarias(quien, v.ids(), v.nota()));
  }

  @PostMapping("/api/v1/fuera-de-puesto/alertas/{id}/atender")
  @PreAuthorize("hasAuthority('ALERTA_SILENCIAR')")
  public Map<String, String> atender(
      @AuthenticationPrincipal UsuarioActual quien, @PathVariable long id, @RequestBody Nota n) {
    return Map.of("mensaje", servicio.atender(quien, id, n.nota()));
  }
}
