package pe.sisol.cecom.muro;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import pe.sisol.cecom.acceso.UsuarioActual;

/**
 * El muro de Inicio (D231): lo que mandan los agentes en las últimas 24 horas. Lo ven quienes ven
 * las ocurrencias (PULSO_VER: administrador, operador y supervisores; el televisor no).
 */
@RestController
public class MuroController {

  private final ServicioMuro muro;

  public MuroController(ServicioMuro muro) {
    this.muro = muro;
  }

  @GetMapping("/api/v1/muro")
  @PreAuthorize("hasAuthority('PULSO_VER')")
  public ServicioMuro.Muro muro(@AuthenticationPrincipal UsuarioActual quien) {
    return muro.muro(quien);
  }
}
