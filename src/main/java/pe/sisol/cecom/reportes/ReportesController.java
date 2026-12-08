package pe.sisol.cecom.reportes;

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
 * Reportes periódicos de los agentes y sus alarmas (F1.7). Ver exige PULSO_VER; atender una alarma,
 * ALERTA_SILENCIAR (operador y administrador); cambiar los minutos, CONFIG_EDITAR (administrador).
 */
@RestController
public class ReportesController {

  public record Nota(String nota) {}

  public record Minutos(Integer dia, Integer noche, Integer tolerancia) {}

  private final ServicioReportes reportes;

  public ReportesController(ServicioReportes reportes) {
    this.reportes = reportes;
  }

  @GetMapping("/api/v1/reportes")
  @PreAuthorize("hasAuthority('PULSO_VER')")
  public ServicioReportes.Panel panel(@AuthenticationPrincipal UsuarioActual quien) {
    return reportes.panel(quien);
  }

  @GetMapping("/api/v1/reportes/alarmas/cuenta")
  @PreAuthorize("hasAuthority('PULSO_VER')")
  public Map<String, Integer> cuenta(@AuthenticationPrincipal UsuarioActual quien) {
    return Map.of("sinAtender", reportes.alarmasSinAtender(quien));
  }

  @PostMapping("/api/v1/reportes/alarmas/{id}/atender")
  @PreAuthorize("hasAuthority('ALERTA_SILENCIAR')")
  public Map<String, String> atender(
      @AuthenticationPrincipal UsuarioActual quien, @PathVariable long id, @RequestBody Nota n) {
    return Map.of("mensaje", reportes.atender(quien, id, n.nota()));
  }

  @PostMapping("/api/v1/reportes/configuracion")
  @PreAuthorize("hasAuthority('CONFIG_EDITAR')")
  public Map<String, String> configurar(
      @AuthenticationPrincipal UsuarioActual quien, @RequestBody Minutos m) {
    return Map.of("mensaje", reportes.configurar(quien, m.dia(), m.noche(), m.tolerancia()));
  }
}
