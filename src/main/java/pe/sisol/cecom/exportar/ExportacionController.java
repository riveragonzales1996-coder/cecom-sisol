package pe.sisol.cecom.exportar;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import pe.sisol.cecom.acceso.UsuarioActual;

/**
 * «Descargar todo el sistema» (D220). Solo el administrador; queda en la bitácora. El ZIP se
 * escribe directo en la respuesta, mientras se arma, sin guardarlo entero en memoria.
 */
@RestController
public class ExportacionController {

  private final ServicioExportacion exportacion;

  public ExportacionController(ServicioExportacion exportacion) {
    this.exportacion = exportacion;
  }

  @GetMapping("/api/v1/exportar/todo")
  @PreAuthorize("hasAuthority('EXPORTAR') and hasAuthority('CONFIG_EDITAR')")
  public void todo(@AuthenticationPrincipal UsuarioActual quien, HttpServletResponse respuesta)
      throws IOException {
    ServicioExportacion.exigirPermiso(quien);
    respuesta.setContentType("application/zip");
    respuesta.setHeader(
        "Content-Disposition", "attachment; filename=\"" + exportacion.nombreArchivo() + "\"");
    respuesta.setHeader("Cache-Control", "no-store");
    respuesta.setHeader("X-Content-Type-Options", "nosniff");
    exportacion.escribir(quien, respuesta.getOutputStream());
  }
}
