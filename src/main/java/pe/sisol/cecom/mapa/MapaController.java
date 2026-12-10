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
import pe.sisol.cecom.excel.LibroExcel;
import pe.sisol.cecom.operacion.ServicioMapaAgentes;

/**
 * Mapa de sedes y geocercas (F1.4). Ver exige MAPA_VER; cambiar exige GEOCERCA_EDITAR y el servicio
 * revisa además la zona (el supervisor solo en la suya). Los agentes en el mapa (F2.2) exigen
 * además TELEMETRIA_VER y cada consulta queda registrada (regla 8).
 */
@RestController
public class MapaController {

  public record Edicion(
      Double latitud, Double longitud, Integer radioM, String motivo, Integer version) {}

  public record Restauracion(Long historialId, Boolean original, String motivo, Integer version) {}

  public record PinNuevo(
      String nombre, Double latitud, Double longitud, Integer radioM, String motivo) {}

  public record SedeNueva(
      String nombre,
      String zona,
      String direccion,
      Double latitud,
      Double longitud,
      Integer radioM) {}

  public record Motivo(String motivo) {}

  private final ServicioGeocercas geocercas;
  private final ServicioImportacionSedes importacion;
  private final Teselas teselas;
  private final ServicioMapaAgentes agentes;

  public MapaController(
      ServicioGeocercas geocercas,
      ServicioImportacionSedes importacion,
      Teselas teselas,
      ServicioMapaAgentes agentes) {
    this.geocercas = geocercas;
    this.importacion = importacion;
    this.teselas = teselas;
    this.agentes = agentes;
  }

  // ------------------------------------------------------------------ importar sedes (D138)

  @GetMapping("/api/v1/mapa/importar/sedes/plantilla")
  @PreAuthorize("hasAuthority('SEDES_GESTIONAR') and hasAuthority('IMPORTAR')")
  public ResponseEntity<byte[]> plantillaDeSedes(@AuthenticationPrincipal UsuarioActual quien) {
    ServicioImportacionSedes.Plantilla p = importacion.plantilla(quien);
    return ResponseEntity.ok()
        .header("Content-Type", LibroExcel.TIPO_MIME)
        .header("Content-Disposition", "attachment; filename=\"" + p.nombre() + "\"")
        .header("Cache-Control", "no-store")
        .header("X-Content-Type-Options", "nosniff")
        .body(p.contenido());
  }

  @PostMapping("/api/v1/mapa/importar/sedes/revisar")
  @PreAuthorize("hasAuthority('SEDES_GESTIONAR') and hasAuthority('IMPORTAR')")
  public ServicioImportacionSedes.Vista revisarSedes(
      @AuthenticationPrincipal UsuarioActual quien,
      @RequestBody ServicioImportacionSedes.Subida s) {
    return importacion.revisar(quien, s);
  }

  @PostMapping("/api/v1/mapa/importar/sedes/cargar")
  @PreAuthorize("hasAuthority('SEDES_GESTIONAR') and hasAuthority('IMPORTAR')")
  public Map<String, String> cargarSedes(
      @AuthenticationPrincipal UsuarioActual quien,
      @RequestBody ServicioImportacionSedes.Subida s) {
    return Map.of("mensaje", importacion.cargar(quien, s));
  }

  @GetMapping("/api/v1/mapa/sedes")
  @PreAuthorize("hasAuthority('MAPA_VER')")
  public ServicioGeocercas.Mapa sedes(@AuthenticationPrincipal UsuarioActual quien) {
    return geocercas.mapa(quien);
  }

  /** Dónde está cada agente con turno ahora, según su última ubicación del turno (F2.2). */
  @GetMapping("/api/v1/mapa/agentes")
  @PreAuthorize("hasAuthority('MAPA_VER') and hasAuthority('TELEMETRIA_VER')")
  public ServicioMapaAgentes.MapaAgentes agentes(@AuthenticationPrincipal UsuarioActual quien) {
    return agentes.agentes(quien);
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

  // ------------------------------------------------------------------ pines adicionales

  @PostMapping("/api/v1/mapa/sedes/{id}/pines")
  @PreAuthorize("hasAuthority('GEOCERCA_EDITAR')")
  public Map<String, String> agregarPin(
      @AuthenticationPrincipal UsuarioActual quien,
      @PathVariable short id,
      @RequestBody PinNuevo p) {
    return Map.of(
        "mensaje",
        geocercas.agregarPin(
            quien, id, p.nombre(), p.latitud(), p.longitud(), p.radioM(), p.motivo()));
  }

  @PostMapping("/api/v1/mapa/sedes/{id}/pines/{pin}/eliminar")
  @PreAuthorize("hasAuthority('GEOCERCA_EDITAR')")
  public Map<String, String> eliminarPin(
      @AuthenticationPrincipal UsuarioActual quien,
      @PathVariable short id,
      @PathVariable long pin,
      @RequestBody Motivo m) {
    return Map.of("mensaje", geocercas.eliminarPin(quien, id, pin, m.motivo()));
  }

  // ------------------------------------------------------------------ alta y baja de sedes

  @PostMapping("/api/v1/mapa/sedes")
  @PreAuthorize("hasAuthority('SEDES_GESTIONAR')")
  public Map<String, String> crearSede(
      @AuthenticationPrincipal UsuarioActual quien, @RequestBody SedeNueva s) {
    return Map.of(
        "mensaje",
        geocercas.crearSede(
            quien, s.nombre(), s.zona(), s.direccion(), s.latitud(), s.longitud(), s.radioM()));
  }

  @PostMapping("/api/v1/mapa/sedes/{id}/baja")
  @PreAuthorize("hasAuthority('SEDES_GESTIONAR')")
  public Map<String, String> darDeBaja(
      @AuthenticationPrincipal UsuarioActual quien, @PathVariable short id, @RequestBody Motivo m) {
    return Map.of("mensaje", geocercas.darDeBaja(quien, id, m.motivo()));
  }

  @PostMapping("/api/v1/mapa/sedes/{id}/reactivar")
  @PreAuthorize("hasAuthority('SEDES_GESTIONAR')")
  public Map<String, String> reactivar(
      @AuthenticationPrincipal UsuarioActual quien, @PathVariable short id, @RequestBody Motivo m) {
    return Map.of("mensaje", geocercas.reactivar(quien, id, m.motivo()));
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
