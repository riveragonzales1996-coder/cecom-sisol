package pe.sisol.cecom.web;

import java.io.IOException;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Cuánto disco del servidor está ocupado (D240). Con el disco lleno la base deja de guardar y el
 * sistema se detiene: el administrador ve un aviso en la consola antes de que eso pase. Solo
 * entrega porcentajes y tamaños, nada del contenido.
 */
@RestController
public class DiscoController {

  /** Desde este porcentaje ocupado se avisa; desde el segundo, el aviso es urgente. */
  static final int AVISO = 70;

  static final int URGENTE = 85;

  /**
   * @param ocupado porcentaje ocupado (0 a 100), o -1 si no se pudo medir
   * @param nivel BIEN, AVISO, URGENTE o DESCONOCIDO
   */
  public record Disco(int ocupado, long totalGb, long libreGb, String nivel) {}

  @GetMapping("/api/v1/sistema/disco")
  @PreAuthorize("hasAuthority('CONFIG_EDITAR')")
  public Disco disco() {
    try {
      // Dentro del contenedor, «/» está sobre el disco del servidor: mide ese disco, que es el
      // mismo donde viven la base de datos y los respaldos.
      FileStore f = Files.getFileStore(Path.of("/"));
      return medir(f.getTotalSpace(), f.getUsableSpace());
    } catch (IOException | RuntimeException e) {
      return new Disco(-1, 0, 0, "DESCONOCIDO");
    }
  }

  static Disco medir(long total, long libre) {
    if (total <= 0 || libre < 0 || libre > total) {
      return new Disco(-1, 0, 0, "DESCONOCIDO");
    }
    int ocupado = (int) Math.round((total - libre) * 100.0 / total);
    String nivel = ocupado >= URGENTE ? "URGENTE" : ocupado >= AVISO ? "AVISO" : "BIEN";
    long gb = 1024L * 1024 * 1024;
    return new Disco(ocupado, total / gb, libre / gb, nivel);
  }
}
