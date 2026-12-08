package pe.sisol.cecom.configuracion;

import java.util.Map;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import pe.sisol.cecom.acceso.UsuarioActual;

/** Pantalla de configuración y tabla de permisos (F1.8). Solo el administrador (CONFIG_EDITAR). */
@RestController
@PreAuthorize("hasAuthority('CONFIG_EDITAR')")
public class ConfiguracionController {

  private final ServicioConfiguracion configuracion;

  public ConfiguracionController(ServicioConfiguracion configuracion) {
    this.configuracion = configuracion;
  }

  @GetMapping("/api/v1/configuracion")
  public ServicioConfiguracion.Pantalla pantalla(@AuthenticationPrincipal UsuarioActual quien) {
    return configuracion.pantalla(quien);
  }

  @PostMapping("/api/v1/configuracion")
  public Map<String, String> cambiar(
      @AuthenticationPrincipal UsuarioActual quien, @RequestBody ServicioConfiguracion.Cambio c) {
    return Map.of("mensaje", configuracion.cambiar(quien, c));
  }
}
