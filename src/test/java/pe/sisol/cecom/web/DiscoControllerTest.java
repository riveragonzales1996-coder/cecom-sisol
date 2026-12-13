package pe.sisol.cecom.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** D240: aviso de disco del servidor. */
class DiscoControllerTest {

  static final long GB = 1024L * 1024 * 1024;

  @Test
  @DisplayName("Avisa desde el 70 % ocupado y es urgente desde el 85 %")
  void niveles() {
    assertThat(DiscoController.medir(30 * GB, 20 * GB).nivel()).isEqualTo("BIEN");
    assertThat(DiscoController.medir(30 * GB, 9 * GB))
        .isEqualTo(new DiscoController.Disco(70, 30, 9, "AVISO"));
    assertThat(DiscoController.medir(100 * GB, 15 * GB).nivel()).isEqualTo("URGENTE");
    assertThat(DiscoController.medir(100 * GB, 0).ocupado()).isEqualTo(100);
  }

  @Test
  @DisplayName("Si no se puede medir, lo dice en vez de inventar un número")
  void sinMedida() {
    assertThat(DiscoController.medir(0, 0).nivel()).isEqualTo("DESCONOCIDO");
    assertThat(DiscoController.medir(10 * GB, 11 * GB).ocupado()).isEqualTo(-1);
    assertThat(new DiscoController().disco().nivel()).isNotNull();
  }
}
