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
  @DisplayName("Una foto muy grande se guarda reducida (1280 de lado como máximo, D240)")
  void reduce() throws Exception {
    // Una imagen lisa (pesa poco como archivo) pero de medidas grandes.
    ByteArrayOutputStream o = new ByteArrayOutputStream();
    ImageIO.write(new BufferedImage(2400, 1200, BufferedImage.TYPE_INT_RGB), "jpg", o);
    Fotos.Imagen i = Fotos.normalizar(o.toByteArray());
    assertThat(i.ancho()).isEqualTo(1280);
    assertThat(i.alto()).isEqualTo(640);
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

  /** Un PNG liso de 16 bits por color (con transparencia): pesa muy poco y abierto ocupa mucho. */
  static byte[] pngDe16Bits(int ancho, int alto) throws Exception {
    ByteArrayOutputStream datos = new ByteArrayOutputStream();
    java.util.zip.Deflater d = new java.util.zip.Deflater(9);
    try (java.util.zip.DeflaterOutputStream z = new java.util.zip.DeflaterOutputStream(datos, d)) {
      byte[] fila = new byte[1 + ancho * 8];
      for (int y = 0; y < alto; y++) {
        z.write(fila);
      }
    } finally {
      d.end();
    }
    java.nio.ByteBuffer cabecera = java.nio.ByteBuffer.allocate(13);
    cabecera.putInt(ancho).putInt(alto).put((byte) 16).put((byte) 6).put((byte) 0).put((byte) 0);
    cabecera.put((byte) 0);
    ByteArrayOutputStream png = new ByteArrayOutputStream();
    png.write(new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'});
    for (Object[] parte :
        new Object[][] {
          {"IHDR", cabecera.array()}, {"IDAT", datos.toByteArray()}, {"IEND", new byte[0]}
        }) {
      byte[] tipo = ((String) parte[0]).getBytes(StandardCharsets.US_ASCII);
      byte[] contenido = (byte[]) parte[1];
      java.util.zip.CRC32 crc = new java.util.zip.CRC32();
      crc.update(tipo);
      crc.update(contenido);
      png.write(java.nio.ByteBuffer.allocate(4).putInt(contenido.length).array());
      png.write(tipo);
      png.write(contenido);
      png.write(java.nio.ByteBuffer.allocate(4).putInt((int) crc.getValue()).array());
    }
    return png.toByteArray();
  }

  @Test
  @DisplayName(
      "Hallazgo 148: una imagen de 16 bits por color no se abre (pesa poco y ocupa mucha memoria)")
  void rechazaDieciseisBits() throws Exception {
    byte[] pesada = pngDe16Bits(2048, 2048);
    // El archivo pasa el tope de tamaño de sobra: lo que la delata es su formato.
    assertThat(pesada.length).isLessThan(Fotos.MAXIMO_ENTRADA / 4);
    assertThatThrownBy(() -> Fotos.normalizar(pesada, Fotos.LADO_MAXIMO_APP))
        .isInstanceOf(Fotos.FotoInvalida.class)
        .hasMessageContaining("16 bits");
    ByteArrayOutputStream gris = new ByteArrayOutputStream();
    ImageIO.write(new BufferedImage(64, 64, BufferedImage.TYPE_USHORT_GRAY), "png", gris);
    assertThatThrownBy(() -> Fotos.normalizar(gris.toByteArray()))
        .isInstanceOf(Fotos.FotoInvalida.class)
        .hasMessageContaining("16 bits");
    // Las de siempre se siguen aceptando: en color, en gris y con paleta.
    for (int tipo :
        new int[] {
          BufferedImage.TYPE_INT_RGB, BufferedImage.TYPE_BYTE_GRAY, BufferedImage.TYPE_BYTE_INDEXED
        }) {
      ByteArrayOutputStream o = new ByteArrayOutputStream();
      ImageIO.write(new BufferedImage(120, 90, tipo), "png", o);
      assertThat(Fotos.normalizar(o.toByteArray()).ancho()).as("tipo " + tipo).isEqualTo(120);
    }
  }

  @Test
  @DisplayName(
      "Hallazgo 148: se abren pocas fotos a la vez; con el taller lleno, la siguiente recibe"
          + " «ocupado» (no «foto inválida») y el turno siempre se devuelve")
  void pocasFotosALaVez() throws Exception {
    byte[] foto = imagen(640, 480, "jpg");
    // Muchas a la vez: todas terminan bien (esperan su turno) y nunca hay más del cupo abiertas.
    java.util.concurrent.ExecutorService hilos =
        java.util.concurrent.Executors.newFixedThreadPool(8);
    try {
      java.util.List<java.util.concurrent.Future<Integer>> pedidos = new java.util.ArrayList<>();
      for (int i = 0; i < 8; i++) {
        pedidos.add(hilos.submit(() -> Fotos.normalizar(foto).ancho()));
      }
      for (java.util.concurrent.Future<Integer> p : pedidos) {
        assertThat(p.get(60, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo(640);
      }
    } finally {
      hilos.shutdownNow();
    }
    assertThat(Fotos.TALLER.libres()).isEqualTo(Fotos.FOTOS_A_LA_VEZ);
    // Con todos los turnos tomados, una foto más no se abre: «ocupado».
    for (int i = 0; i < Fotos.FOTOS_A_LA_VEZ; i++) {
      assertThat(Fotos.TALLER.tomar()).isTrue();
    }
    try {
      assertThatThrownBy(() -> Fotos.normalizar(foto)).isInstanceOf(Fotos.Ocupado.class);
      assertThatThrownBy(() -> Fotos.reducir(foto, 200)).isInstanceOf(Fotos.Ocupado.class);
    } finally {
      for (int i = 0; i < Fotos.FOTOS_A_LA_VEZ; i++) {
        Fotos.TALLER.soltar();
      }
    }
    // Una foto dañada también devuelve su turno.
    assertThatThrownBy(() -> Fotos.normalizar(new byte[] {1, 2, 3}))
        .isInstanceOf(Fotos.FotoInvalida.class);
    assertThat(Fotos.TALLER.libres()).isEqualTo(Fotos.FOTOS_A_LA_VEZ);
    assertThat(Fotos.normalizar(foto).alto()).isEqualTo(480);
  }
}
