package pe.sisol.cecom.ocurrencias;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Las fotos de las ocurrencias se comprueban y se reescriben antes de guardarse (F1.8). */
class FotosTest {

  static byte[] imagen(int ancho, int alto, String formato) throws Exception {
    BufferedImage b =
        new BufferedImage(
            ancho,
            alto,
            "png".equals(formato) ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
    for (int x = 0; x < ancho; x += 7) {
      for (int y = 0; y < alto; y += 5) {
        b.setRGB(x, y, 0xFF3366AA);
      }
    }
    ByteArrayOutputStream o = new ByteArrayOutputStream();
    ImageIO.write(b, formato, o);
    return o.toByteArray();
  }

  @Test
  @DisplayName(
      "Una foto JPG o PNG se vuelve a escribir como JPEG, sin transparencia ni datos extra")
  void reescribe() throws Exception {
    Fotos.Imagen deJpg = Fotos.normalizar(imagen(800, 600, "jpg"));
    assertThat(deJpg.ancho()).isEqualTo(800);
    assertThat(deJpg.alto()).isEqualTo(600);
    Fotos.Imagen dePng = Fotos.normalizar(imagen(300, 200, "png"));
    for (Fotos.Imagen i : new Fotos.Imagen[] {deJpg, dePng}) {
      byte[] j = i.jpeg();
      // Empieza como un JPEG y se puede volver a abrir.
      assertThat(j[0] & 0xFF).isEqualTo(0xFF);
      assertThat(j[1] & 0xFF).isEqualTo(0xD8);
      assertThat(ImageIO.read(new ByteArrayInputStream(j))).isNotNull();
      // Sin bloque de datos de la cámara (Exif), que es donde viaja la ubicación.
      assertThat(new String(j, StandardCharsets.ISO_8859_1)).doesNotContain("Exif");
    }
  }

  @Test
  @DisplayName("Una foto muy grande se guarda reducida (1600 de lado como máximo)")
  void reduce() throws Exception {
    // Una imagen lisa (pesa poco como archivo) pero de medidas grandes.
    ByteArrayOutputStream o = new ByteArrayOutputStream();
    ImageIO.write(new BufferedImage(2400, 1200, BufferedImage.TYPE_INT_RGB), "jpg", o);
    Fotos.Imagen i = Fotos.normalizar(o.toByteArray());
    assertThat(i.ancho()).isEqualTo(1600);
    assertThat(i.alto()).isEqualTo(800);
  }

  @Test
  @DisplayName("Lo que no es una foto se rechaza: texto, vacío, GIF, archivo enorme o dañado")
  void rechaza() throws Exception {
    assertThatThrownBy(
            () -> Fotos.normalizar("hola, no soy una foto".getBytes(StandardCharsets.UTF_8)))
        .isInstanceOf(Fotos.FotoInvalida.class)
        .hasMessageContaining("no es una foto");
    assertThatThrownBy(() -> Fotos.normalizar(new byte[0])).isInstanceOf(Fotos.FotoInvalida.class);
    assertThatThrownBy(() -> Fotos.normalizar(null)).isInstanceOf(Fotos.FotoInvalida.class);
    assertThatThrownBy(() -> Fotos.normalizar(new byte[Fotos.MAXIMO_ENTRADA + 1]))
        .isInstanceOf(Fotos.FotoInvalida.class)
        .hasMessageContaining("demasiado grande");
    byte[] gif = imagen(50, 50, "gif");
    assertThatThrownBy(() -> Fotos.normalizar(gif)).isInstanceOf(Fotos.FotoInvalida.class);
    byte[] cortada = java.util.Arrays.copyOf(imagen(400, 300, "jpg"), 300);
    assertThatThrownBy(() -> Fotos.normalizar(cortada)).isInstanceOf(Fotos.FotoInvalida.class);
  }
}
