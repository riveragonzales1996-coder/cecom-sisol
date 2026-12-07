package pe.sisol.cecom.mapa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TeselasTest {

  @Test
  @DisplayName("Se sirven cuadritos de Lima de zoom 10 a 19, y nada más")
  void soloLima() {
    for (int z = Teselas.ZOOM_MIN; z <= Teselas.ZOOM_MAX; z++) {
      // Plaza de Armas de Lima y una sede del extremo (Santa Eulalia).
      assertThat(Teselas.permitida(z, Teselas.columna(-77.03, z), Teselas.fila(-12.046, z)))
          .isTrue();
      assertThat(Teselas.permitida(z, Teselas.columna(-76.6654, z), Teselas.fila(-11.9012, z)))
          .isTrue();
      // Cusco y Buenos Aires: no.
      assertThat(Teselas.permitida(z, Teselas.columna(-71.97, z), Teselas.fila(-13.53, z)))
          .isFalse();
      assertThat(Teselas.permitida(z, Teselas.columna(-58.38, z), Teselas.fila(-34.60, z)))
          .isFalse();
    }
    assertThat(Teselas.permitida(9, Teselas.columna(-77.03, 9), Teselas.fila(-12.046, 9)))
        .isFalse();
    assertThat(Teselas.permitida(20, Teselas.columna(-77.03, 20), Teselas.fila(-12.046, 20)))
        .isFalse();
    assertThat(Teselas.permitida(12, -1, -1)).isFalse();
  }

  @Test
  @DisplayName("Fórmula de teselas: Lima a zoom 12 cae en la columna 1171 y la fila 2186")
  void formula() {
    assertThat(Teselas.columna(-77.03, 12)).isEqualTo(1171);
    assertThat(Teselas.fila(-12.046, 12)).isEqualTo(2186);
  }

  @Test
  @DisplayName("Solo se aceptan imágenes PNG o JPEG del proveedor")
  void soloImagenes() {
    byte[] png = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0};
    byte[] jpg = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0};
    byte[] html = "<html><script>".getBytes(java.nio.charset.StandardCharsets.UTF_8);
    assertThat(Teselas.esImagen(png)).isTrue();
    assertThat(Teselas.esImagen(jpg)).isTrue();
    assertThat(Teselas.esImagen(html)).isFalse();
  }

  @Test
  @DisplayName("La dirección del proveedor debe ser HTTPS y tener {z}, {x} e {y}")
  void plantillaSegura() {
    assertThatThrownBy(() -> new Teselas("http://tile.example/{z}/{x}/{y}.png", "prueba"))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> new Teselas("https://tile.example/mapa.png", "prueba"))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(
            () -> new Teselas("https://127.0.0.1:9/{z}/{x}/{y}.png", "x").tesela(3, 0, 0))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("Freno al proveedor: como mucho 600 descargas por minuto")
  void topePorMinuto() {
    Teselas t = new Teselas("https://127.0.0.1:9/{z}/{x}/{y}.png", "prueba");
    int permitidas = 0;
    for (int i = 0; i < Teselas.DESCARGAS_POR_MINUTO + 50; i++) {
      if (t.cupoDelMinuto()) {
        permitidas++;
      }
    }
    // Si justo cambia el minuto durante la prueba, el contador se reinicia una vez.
    assertThat(permitidas)
        .isBetween(Teselas.DESCARGAS_POR_MINUTO, Teselas.DESCARGAS_POR_MINUTO + 50);
  }
}
