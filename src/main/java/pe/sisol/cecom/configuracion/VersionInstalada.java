package pe.sisol.cecom.configuracion;

import java.time.Instant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Qué versión del código corre este servidor y desde cuándo (D284, hallazgo 209). La graba
 * despliegue/instalar-servidor.sh dentro de la imagen al construirla, así que viaja con el código
 * que de verdad está encendido: si una instalación falla a la mitad, sigue saliendo la anterior. No
 * se pregunta a GitHub.
 */
@Component
public class VersionInstalada {

  /**
   * @param codigo los 7 primeros caracteres del commit
   * @param cambio número del pull request que trajo ese commit, o null si no vino de uno
   * @param aprobada cuándo se unió ese cambio, o null
   * @param instalada cuándo se instaló, o null
   */
  public record Version(String codigo, Integer cambio, Instant aprobada, Instant instalada) {}

  private final Version version;

  public VersionInstalada(
      @Value("${cecom.version.codigo:}") String codigo,
      @Value("${cecom.version.cambio:}") String cambio,
      @Value("${cecom.version.aprobada:}") String aprobada,
      @Value("${cecom.version.instalada:}") String instalada) {
    this.version =
        codigo.matches("[0-9a-f]{7}")
            ? new Version(
                codigo,
                cambio.matches("[1-9][0-9]{0,6}") ? Integer.valueOf(cambio) : null,
                momento(aprobada),
                momento(instalada))
            : null;
  }

  /** La versión, o null si esta instalación no la anotó (por ejemplo, en una PC de pruebas). */
  public Version ver() {
    return version;
  }

  /** Segundos desde 1970, como los escribe el instalador. */
  private static Instant momento(String segundos) {
    return segundos.matches("[1-9][0-9]{8,10}")
        ? Instant.ofEpochSecond(Long.parseLong(segundos))
        : null;
  }
}
