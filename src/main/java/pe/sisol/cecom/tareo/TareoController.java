package pe.sisol.cecom.tareo;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.sisol.cecom.acceso.UsuarioActual;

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
}
