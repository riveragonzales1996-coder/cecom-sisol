package pe.sisol.cecom.cobertura;

import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.sisol.cecom.acceso.UsuarioActual;

/**
 * Cubrir un puesto sin asignar (F1.6, D113): el operador pide, el supervisor de la zona o el
 * administrador autoriza. El servicio vuelve a comprobar la zona de quien decide, y la base
 * también.
 */
@RestController
public class CoberturaController {

  public record Pedido(Short sedeId, Long agenteId, String motivo, Integer horas) {}

  public record Motivo(String motivo) {}

  private final ServicioCoberturas coberturas;

  public CoberturaController(ServicioCoberturas coberturas) {
    this.coberturas = coberturas;
  }

  @GetMapping("/api/v1/coberturas")
  @PreAuthorize("hasAnyAuthority('COBERTURA_SOLICITAR','COBERTURA_AUTORIZAR')")
  public ServicioCoberturas.Bandeja bandeja(@AuthenticationPrincipal UsuarioActual quien) {
    return coberturas.bandeja(quien);
  }

  @GetMapping("/api/v1/coberturas/opciones")
  @PreAuthorize("hasAuthority('COBERTURA_SOLICITAR')")
  public ServicioCoberturas.Opciones opciones(
      @AuthenticationPrincipal UsuarioActual quien, @RequestParam Short sedeId) {
    return coberturas.opciones(quien, sedeId);
  }

  @PostMapping("/api/v1/coberturas")
  @PreAuthorize("hasAuthority('COBERTURA_SOLICITAR')")
  public Map<String, String> pedir(
      @AuthenticationPrincipal UsuarioActual quien, @RequestBody Pedido p) {
    return Map.of(
        "mensaje", coberturas.pedir(quien, p.sedeId(), p.agenteId(), p.motivo(), p.horas()));
  }

  @PostMapping("/api/v1/coberturas/{id}/autorizar")
  @PreAuthorize("hasAuthority('COBERTURA_AUTORIZAR')")
  public ResponseEntity<Map<String, String>> autorizar(
      @AuthenticationPrincipal UsuarioActual quien,
      @PathVariable long id,
      @RequestBody(required = false) Motivo m) {
    ServicioCoberturas.Decision d = coberturas.autorizar(quien, id, m == null ? null : m.motivo());
    return ResponseEntity.status(d.hecho() ? 200 : 409).body(Map.of("mensaje", d.mensaje()));
  }

  @PostMapping("/api/v1/coberturas/{id}/rechazar")
  @PreAuthorize("hasAuthority('COBERTURA_AUTORIZAR')")
  public Map<String, String> rechazar(
      @AuthenticationPrincipal UsuarioActual quien,
      @PathVariable long id,
      @RequestBody(required = false) Motivo m) {
    return Map.of("mensaje", coberturas.rechazar(quien, id, m == null ? null : m.motivo()));
  }

  @PostMapping("/api/v1/coberturas/{id}/retirar")
  @PreAuthorize("hasAuthority('COBERTURA_SOLICITAR')")
  public Map<String, String> retirar(
      @AuthenticationPrincipal UsuarioActual quien, @PathVariable long id) {
    return Map.of("mensaje", coberturas.retirar(quien, id));
  }
}
