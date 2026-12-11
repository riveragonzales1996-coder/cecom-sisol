package pe.sisol.cecom.asistencia;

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
 * Confirmación de asistencia (F1.7). Ver exige PULSO_VER; atender una alerta, ASISTENCIA_ATENDER
 * (supervisor de cualquier zona, operador y administrador: D149); cambiar los tiempos,
 * CONFIG_EDITAR.
 */
@RestController
public class AsistenciaController {

  public record Nota(String nota) {}

  /** D216: varias marcadas, una sola nota. */
  public record Varias(java.util.List<Long> ids, String nota) {}

  public record Tiempos(Integer confirmar, Integer alerta) {}

  private final ServicioAsistencia asistencia;

  public AsistenciaController(ServicioAsistencia asistencia) {
    this.asistencia = asistencia;
  }

  @GetMapping("/api/v1/asistencia")
  @PreAuthorize("hasAuthority('PULSO_VER')")
  public ServicioAsistencia.Panel panel(@AuthenticationPrincipal UsuarioActual quien) {
    return asistencia.panel(quien);
  }

  @PostMapping("/api/v1/asistencia/alertas/atender-varias")
  @PreAuthorize("hasAuthority('ASISTENCIA_ATENDER')")
  public Map<String, String> atenderVarias(
      @AuthenticationPrincipal UsuarioActual quien, @RequestBody Varias v) {
    return Map.of("mensaje", asistencia.atenderVarias(quien, v.ids(), v.nota()));
  }

  @PostMapping("/api/v1/asistencia/alertas/{id}/atender")
  @PreAuthorize("hasAuthority('ASISTENCIA_ATENDER')")
  public Map<String, String> atender(
      @AuthenticationPrincipal UsuarioActual quien, @PathVariable long id, @RequestBody Nota n) {
    return Map.of("mensaje", asistencia.atender(quien, id, n.nota()));
  }

  @PostMapping("/api/v1/asistencia/configuracion")
  @PreAuthorize("hasAuthority('CONFIG_EDITAR')")
  public Map<String, String> configurar(
      @AuthenticationPrincipal UsuarioActual quien, @RequestBody Tiempos t) {
    return Map.of("mensaje", asistencia.configurar(quien, t.confirmar(), t.alerta()));
  }
}
