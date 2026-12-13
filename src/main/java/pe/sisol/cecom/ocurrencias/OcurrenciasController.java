package pe.sisol.cecom.ocurrencias;

import java.util.List;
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
 * Ocurrencias con foto en la consola (F1.8). La lista la ven administrador, operador y supervisores
 * (PULSO_VER). Abrir las fotos y atender exige OCURRENCIA_ATENDER.
 */
@RestController
public class OcurrenciasController {

  public record Respuesta(String respuesta) {}

  private final ServicioOcurrencias ocurrencias;

  public OcurrenciasController(ServicioOcurrencias ocurrencias) {
    this.ocurrencias = ocurrencias;
  }

  @GetMapping("/api/v1/ocurrencias")
  @PreAuthorize("hasAuthority('PULSO_VER')")
  public ServicioOcurrencias.Lista lista(@AuthenticationPrincipal UsuarioActual quien) {
    return ocurrencias.lista(quien);
  }

  @GetMapping("/api/v1/ocurrencias/cuenta")
  @PreAuthorize("hasAuthority('PULSO_VER')")
  public Map<String, Integer> cuenta(@AuthenticationPrincipal UsuarioActual quien) {
    return Map.of("sinAtender", ocurrencias.sinAtender(quien));
  }

  /**
   * Abre las fotos (queda en la bitácora). Nunca se guardan en el navegador. Con {@code lado}, una
   * copia más liviana para el muro de Inicio (D231).
   */
  @PostMapping("/api/v1/ocurrencias/{id}/fotos")
  @PreAuthorize("hasAuthority('OCURRENCIA_ATENDER')")
  public ResponseEntity<List<ServicioOcurrencias.FotoVista>> fotos(
      @AuthenticationPrincipal UsuarioActual quien,
      @PathVariable long id,
      @RequestParam(name = "lado", required = false) Integer lado) {
    return ResponseEntity.ok()
        .header("Cache-Control", "no-store")
        .body(ocurrencias.fotos(quien, id, lado));
  }

  @PostMapping("/api/v1/ocurrencias/{id}/atender")
  @PreAuthorize("hasAuthority('OCURRENCIA_ATENDER')")
  public Map<String, String> atender(
      @AuthenticationPrincipal UsuarioActual quien,
      @PathVariable long id,
      @RequestBody Respuesta r) {
    return Map.of("mensaje", ocurrencias.atender(quien, id, r.respuesta()));
  }
}
