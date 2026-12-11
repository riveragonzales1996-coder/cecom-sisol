package pe.sisol.cecom.configuracion;

import java.util.Map;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import pe.sisol.cecom.acceso.UsuarioActual;

/**
 * Horario de los turnos (D219). Lo ve cualquiera con sesión (la consola lo usa en sus textos); lo
 * cambia solo el administrador.
 */
@RestController
public class HorariosController {

  private final ServicioHorarios horarios;

  public HorariosController(ServicioHorarios horarios) {
    this.horarios = horarios;
  }

  @GetMapping("/api/v1/horario-turnos")
  @PreAuthorize("isAuthenticated()")
  public ServicioHorarios.Pantalla ver(@AuthenticationPrincipal UsuarioActual quien) {
    return horarios.pantalla(quien);
  }

  @PostMapping("/api/v1/horario-turnos")
  @PreAuthorize("hasAuthority('CONFIG_EDITAR')")
  public Map<String, String> cambiar(
      @AuthenticationPrincipal UsuarioActual quien, @RequestBody ServicioHorarios.Cambio c) {
    return Map.of("mensaje", horarios.cambiar(quien, c));
  }
}
