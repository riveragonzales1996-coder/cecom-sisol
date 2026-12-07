package pe.sisol.cecom.tareo;

import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.excel.LibroExcel;

/**
 * Tareo de asistencia (F1.6). Verlo exige TAREO_VER; el servicio limita al supervisor a los agentes
 * de su zona.
 */
@RestController
public class TareoController {

  private final ServicioTareo tareo;

  public TareoController(ServicioTareo tareo) {
    this.tareo = tareo;
  }

  @GetMapping("/api/v1/tareo")
  @PreAuthorize("hasAuthority('TAREO_VER')")
  public ServicioTareo.Tareo ver(
      @AuthenticationPrincipal UsuarioActual quien,
      @RequestParam(required = false) String mes,
      @RequestParam(required = false) String sede) {
    return tareo.tareo(quien, mes, sede);
  }

  /** Excel del mes (D56): todo el personal, con DNI. Solo el administrador; queda en bitácora. */
  @GetMapping("/api/v1/tareo/excel")
  @PreAuthorize("hasAuthority('TAREO_CORREGIR') and hasAuthority('EXPORTAR')")
  public ResponseEntity<byte[]> excel(
      @AuthenticationPrincipal UsuarioActual quien, @RequestParam(required = false) String mes) {
    ServicioTareo.Archivo a = tareo.excel(quien, mes);
    return ResponseEntity.ok()
        .header("Content-Type", LibroExcel.TIPO_MIME)
        .header("Content-Disposition", "attachment; filename=\"" + a.nombre() + "\"")
        .header("Cache-Control", "no-store")
        .header("X-Content-Type-Options", "nosniff")
        .body(a.contenido());
  }

  @PostMapping("/api/v1/tareo/correcciones")
  @PreAuthorize("hasAuthority('TAREO_CORREGIR')")
  public Map<String, String> corregir(
      @AuthenticationPrincipal UsuarioActual quien, @RequestBody ServicioTareo.CorreccionDatos d) {
    return Map.of("mensaje", tareo.corregir(quien, d));
  }

  @GetMapping("/api/v1/tareo/correcciones")
  @PreAuthorize("hasAuthority('TAREO_CORREGIR')")
  public List<ServicioTareo.CorreccionVista> historial(
      @AuthenticationPrincipal UsuarioActual quien,
      @RequestParam long agenteId,
      @RequestParam String fecha) {
    return tareo.historial(quien, agenteId, fecha);
  }
}
