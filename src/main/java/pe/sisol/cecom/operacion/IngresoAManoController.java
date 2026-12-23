package pe.sisol.cecom.operacion;

import java.util.Map;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import pe.sisol.cecom.acceso.UsuarioActual;

/**
 * El ingreso de quien no tiene celular (D275): lo registra, lo corrige o lo anula una persona. Al
 * corregir o anular va el número del ingreso que esa persona tiene a la vista: si otro ya lo
 * cambió, se le avisa y no lo pisa.
 */
@RestController
@PreAuthorize("hasAuthority('RELEVO_VALIDAR')")
public class IngresoAManoController {

  /**
   * @param hora solo la hora en que llegó (HH:MM); el día lo pone el servidor
   */
  public record Ingreso(String hora, String motivo) {}

  public record Motivo(String motivo) {}

  private final ServicioIngresoAMano ingresos;

  public IngresoAManoController(ServicioIngresoAMano ingresos) {
    this.ingresos = ingresos;
  }

  @PostMapping("/api/v1/relevos/{id}/ingreso-a-mano")
  public Map<String, String> registrar(
      @AuthenticationPrincipal UsuarioActual quien, @PathVariable long id, @RequestBody Ingreso i) {
    return RelevosController.listo(ingresos.registrar(quien, id, i.hora(), i.motivo()));
  }

  @PostMapping("/api/v1/ingresos-a-mano/{id}/corregir")
  public Map<String, String> corregir(
      @AuthenticationPrincipal UsuarioActual quien, @PathVariable long id, @RequestBody Ingreso i) {
    return RelevosController.listo(ingresos.corregir(quien, id, i.hora(), i.motivo()));
  }

  @PostMapping("/api/v1/ingresos-a-mano/{id}/anular")
  public Map<String, String> anular(
      @AuthenticationPrincipal UsuarioActual quien, @PathVariable long id, @RequestBody Motivo m) {
    return RelevosController.listo(ingresos.anular(quien, id, m.motivo()));
  }

  /** Se quedó en un doble turno ya autorizado. */
  @PostMapping("/api/v1/solicitudes/{id}/ingreso-a-mano")
  public Map<String, String> registrarDoble(
      @AuthenticationPrincipal UsuarioActual quien, @PathVariable long id, @RequestBody Motivo m) {
    return RelevosController.listo(ingresos.registrarDoble(quien, id, m.motivo()));
  }
}
