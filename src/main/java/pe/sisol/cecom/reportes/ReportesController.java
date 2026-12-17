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
import pe.sisol.cecom.asistencia.ServicioAsistencia;
import pe.sisol.cecom.fuerazona.ServicioFueraDeZona;

/**
 * Reportes periódicos de los agentes y sus alarmas (F1.7). Ver exige PULSO_VER; atender una alarma,
 * ALERTA_SILENCIAR (supervisor, operador y administrador: D149); cambiar los minutos, CONFIG_EDITAR
 * (administrador).
 */
@RestController
public class ReportesController {

  public record Nota(String nota) {}

  /** D216: varias marcadas, una sola nota. */
  public record Varias(java.util.List<Long> ids, String nota) {}

  public record Minutos(Integer dia, Integer noche, Integer tolerancia) {}

  /** D243: reportes de ronda activados o desactivados. */
  public record Activo(Boolean activo) {}

  private final ServicioReportes reportes;
  private final ServicioAsistencia asistencia;
  private final ServicioFueraDeZona fueraDeZona;

  public ReportesController(
      ServicioReportes reportes, ServicioAsistencia asistencia, ServicioFueraDeZona fueraDeZona) {
    this.reportes = reportes;
    this.asistencia = asistencia;
    this.fueraDeZona = fueraDeZona;
  }

  @GetMapping("/api/v1/reportes")
  @PreAuthorize("hasAuthority('PULSO_VER')")
  public ServicioReportes.Panel panel(@AuthenticationPrincipal UsuarioActual quien) {
    return reportes.panel(quien);
  }

  @GetMapping("/api/v1/reportes/alarmas/cuenta")
  @PreAuthorize("hasAuthority('PULSO_VER')")
  public Map<String, Integer> cuenta(@AuthenticationPrincipal UsuarioActual quien) {
    // La pestaña muestra un solo número: reportes omitidos, alertas de asistencia y agentes que
    // salieron de su puesto (D227), sin señal (D249) o con ubicación simulada (D247). D250: esas
    // tres últimas van también aparte («ubicacion»): mientras haya alguna, la consola da un pitido.
    int ubicacion = fueraDeZona.sinAtender(quien);
    return Map.of(
        "sinAtender",
        reportes.alarmasSinAtender(quien) + asistencia.alertasSinAtender(quien) + ubicacion,
        "ubicacion",
        ubicacion);
  }

  @PostMapping("/api/v1/reportes/alarmas/atender-varias")
  @PreAuthorize("hasAuthority('ALERTA_SILENCIAR')")
  public Map<String, String> atenderVarias(
      @AuthenticationPrincipal UsuarioActual quien, @RequestBody Varias v) {
    return Map.of("mensaje", reportes.atenderVarias(quien, v.ids(), v.nota()));
  }

  @PostMapping("/api/v1/reportes/alarmas/{id}/atender")
  @PreAuthorize("hasAuthority('ALERTA_SILENCIAR')")
  public Map<String, String> atender(
      @AuthenticationPrincipal UsuarioActual quien, @PathVariable long id, @RequestBody Nota n) {
    return Map.of("mensaje", reportes.atender(quien, id, n.nota()));
  }

  @PostMapping("/api/v1/reportes/activar")
  @PreAuthorize("hasAuthority('CONFIG_EDITAR')")
  public Map<String, String> activar(
      @AuthenticationPrincipal UsuarioActual quien, @RequestBody Activo a) {
    return Map.of("mensaje", reportes.activar(quien, a.activo()));
  }

  @PostMapping("/api/v1/reportes/configuracion")
  @PreAuthorize("hasAuthority('CONFIG_EDITAR')")
  public Map<String, String> configurar(
      @AuthenticationPrincipal UsuarioActual quien, @RequestBody Minutos m) {
    return Map.of("mensaje", reportes.configurar(quien, m.dia(), m.noche(), m.tolerancia()));
  }
}
