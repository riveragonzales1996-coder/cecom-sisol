package pe.sisol.cecom.parte;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.sisol.cecom.acceso.UsuarioActual;

/** Parte diario (F1.8). Lo ven administrador, operador y supervisores (PARTE_VER). */
@RestController
public class ParteController {

  private final ServicioParte parte;

  public ParteController(ServicioParte parte) {
    this.parte = parte;
  }

  @GetMapping("/api/v1/parte")
  @PreAuthorize("hasAuthority('PARTE_VER')")
  public ServicioParte.Parte parte(
      @AuthenticationPrincipal UsuarioActual quien, @RequestParam(required = false) String fecha) {
    return parte.parte(quien, fecha);
  }
}
