package pe.sisol.cecom.configuracion;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pe.sisol.cecom.configuracion.VersionInstalada.Version;

/** D284: lo que el instalador anota se muestra tal cual; lo que no se entiende, no se inventa. */
class VersionInstaladaTest {

  @Test
  @DisplayName("Con los datos del instalador: código, pull request y las dos fechas")
  void completa() {
    assertThat(new VersionInstalada("5aedecc", "30", "1798651935", "1798653000").ver())
        .isEqualTo(
            new Version(
                "5aedecc",
                30,
                Instant.parse("2026-12-30T17:32:15Z"),
                Instant.parse("2026-12-30T17:50:00Z")));
  }

  @Test
  @DisplayName("Sin datos (una PC de pruebas) o con un código que no es de un commit: no se sabe")
  void sinDatos() {
    assertThat(new VersionInstalada("", "", "", "").ver()).isNull();
    assertThat(new VersionInstalada("", "30", "1798651935", "1798653000").ver()).isNull();
    assertThat(new VersionInstalada("<b>30</b>", "30", "", "").ver()).isNull();
  }

  @Test
  @DisplayName("Un dato que falta o está mal escrito queda vacío y lo demás se muestra")
  void incompleta() {
    assertThat(new VersionInstalada("5aedecc", "", "ayer", "1798653000").ver())
        .isEqualTo(new Version("5aedecc", null, null, Instant.parse("2026-12-30T17:50:00Z")));
    assertThat(new VersionInstalada("5aedecc", "0", "-5", "99999999999999999999").ver())
        .isEqualTo(new Version("5aedecc", null, null, null));
  }
}
