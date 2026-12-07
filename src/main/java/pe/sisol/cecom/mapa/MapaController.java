package pe.sisol.cecom.mapa;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import pe.sisol.cecom.acceso.UsuarioActual;

/**
 * Mapa de sedes y geocercas (F1.4). Ver exige MAPA_VER; cambiar exige GEOCERCA_EDITAR y el servicio
 * revisa además la zona (el supervisor solo en la suya).
 */
@RestController
public class MapaController {

  public record Edicion(
      Double latitud, Double longitud, Integer radioM, String motivo, Integer version) {}

  public record Restauracion(Long historialId, Boolean original, String motivo, Integer version) {}

  private final ServicioGeocercas geocercas;
  private final Teselas teselas;

  public MapaController(ServicioGeocercas geocercas, Teselas teselas) {
    this.geocercas = geocercas;
    this.teselas = teselas;
  }

  @GetMapping("/api/v1/mapa/sedes")
  @PreAuthorize("hasAuthority('MAPA_VER')")
  public ServicioGeocercas.Mapa sedes(@AuthenticationPrincipal UsuarioActual quien) {
    return geocercas.mapa(quien);
  }

  @GetMapping("/api/v1/mapa/sedes/{id}/historial")
  @PreAuthorize("hasAuthority('MAPA_VER')")
  public List<ServicioGeocercas.CambioVista> historial(
      @AuthenticationPrincipal UsuarioActual quien, @PathVariable short id) {
    return geocercas.historial(quien, id);
  }

  @PostMapping("/api/v1/mapa/sedes/{id}/geocerca")
  @PreAuthorize("hasAuthority('GEOCERCA_EDITAR')")
  public Map<String, String> editar(
      @AuthenticationPrincipal UsuarioActual quien,
      @PathVariable short id,
      @RequestBody Edicion e) {
    return Map.of(
        "mensaje",
        geocercas.editar(
            quien, id, e.latitud(), e.longitud(), e.radioM(), e.motivo(), e.version()));
  }

  @PostMapping("/api/v1/mapa/sedes/{id}/restaurar")
  @PreAuthorize("hasAuthority('GEOCERCA_EDITAR')")
  public Map<String, String> restaurar(
      @AuthenticationPrincipal UsuarioActual quien,
      @PathVariable short id,
      @RequestBody Restauracion r) {
    return Map.of(
        "mensaje",
        geocercas.restaurar(
            quien,
            id,
            r.historialId(),
            Boolean.TRUE.equals(r.original()),
            r.motivo(),
            r.version()));
  }

  /** Un cuadrito del mapa de Lima. Lo trae el servidor; el navegador nunca sale a internet. */
  @GetMapping("/api/v1/mapa/teselas/{z}/{x}/{y}")
  @PreAuthorize("hasAuthority('MAPA_VER')")
  public ResponseEntity<byte[]> tesela(
      @PathVariable int z, @PathVariable int x, @PathVariable int y) {
    if (!Teselas.permitida(z, x, y)) {
      return ResponseEntity.notFound().build();
    }
    return teselas
        .tesela(z, x, y)
        .map(
            b ->
                ResponseEntity.ok()
                    .contentType(MediaType.IMAGE_PNG)
                    .cacheControl(CacheControl.maxAge(Duration.ofDays(1)).cachePrivate())
                    .body(b))
        .orElseGet(() -> ResponseEntity.status(502).build());
  }
}
