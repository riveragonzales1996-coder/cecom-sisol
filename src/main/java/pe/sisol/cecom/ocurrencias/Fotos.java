package pe.sisol.cecom.ocurrencias;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import pe.sisol.cecom.acceso.CupoSimultaneo;

/**
 * Fotos de las ocurrencias. El servidor nunca guarda el archivo tal como llega: lo abre, comprueba
 * que de verdad es una imagen y la vuelve a escribir como JPEG. Así se descartan los datos ocultos
 * de la cámara (ubicación, modelo del celular) y cualquier cosa que no sea la imagen.
 */
public final class Fotos {

  /** Tamaño máximo del archivo que llega. */
  public static final int MAXIMO_ENTRADA = 700_000;

  static final int LADO_MAXIMO_ENTRADA = 4096;

  /**
   * Las fotos de la app llegan achicadas a 1600 píxeles: no se abre nada más grande que esto (una
   * imagen enorme de pocos bytes ocupa mucha memoria al abrirla).
   */
  public static final int LADO_MAXIMO_APP = 2048;

  /** Lado mayor con que se guarda una foto (D240: 1280 y no 1600, para que el disco alcance). */
  static final int LADO_MAXIMO_GUARDADO = 1280;

  private static final float CALIDAD = 0.8f;

  /**
   * Fotos que se abren a la vez en todo el servidor (auditoría del 13/12, hallazgo 148). Abrir una
   * foto ocupa por unos instantes hasta unos 30 megas de memoria: sin tope, un celular registrado
   * que enviara decenas de fotos a la vez agotaba la memoria y el sistema se reiniciaba. Las demás
   * esperan su turno unos segundos; si no les llega, {@link Ocupado}.
   */
  static final int FOTOS_A_LA_VEZ = 2;

  static final CupoSimultaneo TALLER =
      new CupoSimultaneo(FOTOS_A_LA_VEZ, java.time.Duration.ofSeconds(4));

  /**
   * La copia liviana de una foto ya guardada espera menos por su turno: se pide desde la consola
   * con una conexión a la base ocupada, y si no alcanza turno se entrega la foto guardada, que ya
   * está comprobada.
   */
  static final java.time.Duration ESPERA_DE_LA_COPIA = java.time.Duration.ofSeconds(1);

  /** Una imagen ya reescrita, lista para guardar. */
  public record Imagen(byte[] jpeg, int ancho, int alto) {
    public Imagen {
      jpeg = jpeg.clone();
    }

    @Override
    public byte[] jpeg() {
      return jpeg.clone();
    }
  }

  /** La foto no se puede aceptar; el mensaje se le muestra a la persona. */
  public static final class FotoInvalida extends Exception {
    private static final long serialVersionUID = 1L;

    FotoInvalida(String mensaje) {
      super(mensaje);
    }
  }

  /**
   * El servidor está abriendo otras fotos y esta no alcanzó turno: no es culpa de la foto, se puede
   * volver a intentar en un momento.
   */
  public static final class Ocupado extends RuntimeException {
    private static final long serialVersionUID = 1L;

    Ocupado() {
      super("El servidor está ocupado con otras fotos.");
    }
  }

  private Fotos() {}

  /** Comprueba y reescribe la foto. Lanza FotoInvalida si no es una imagen aceptable. */
  public static Imagen normalizar(byte[] original) throws FotoInvalida {
    return normalizar(original, LADO_MAXIMO_ENTRADA);
  }

  /** Igual, sin abrir imágenes con un lado de más de ladoMaximo píxeles. */
  public static Imagen normalizar(byte[] original, int ladoMaximo) throws FotoInvalida {
    if (original == null || original.length == 0) {
      throw new FotoInvalida("La foto llegó vacía.");
    }
    if (original.length > MAXIMO_ENTRADA) {
      throw new FotoInvalida("La foto es demasiado grande (máximo 700 KB).");
    }
    if (!TALLER.tomar()) {
      throw new Ocupado();
    }
    try {
      BufferedImage imagen = leer(original, Math.min(ladoMaximo, LADO_MAXIMO_ENTRADA));
      int ancho = imagen.getWidth();
      int alto = imagen.getHeight();
      double escala = Math.min(1.0, (double) LADO_MAXIMO_GUARDADO / Math.max(ancho, alto));
      int w = Math.max(1, (int) Math.round(ancho * escala));
      int h = Math.max(1, (int) Math.round(alto * escala));
      // Se dibuja sobre un lienzo nuevo, sin transparencia: lo único que pasa es la imagen.
      BufferedImage limpia = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
      Graphics2D g = limpia.createGraphics();
      try {
        g.setRenderingHint(
            RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setColor(java.awt.Color.WHITE);
        g.fillRect(0, 0, w, h);
        g.drawImage(imagen, 0, 0, w, h, null);
      } finally {
        g.dispose();
      }
      return new Imagen(escribir(limpia), w, h);
    } finally {
      TALLER.soltar();
    }
  }

  /**
   * D231: una copia más liviana de una foto ya guardada, para mostrarla en el muro de Inicio (el
   * original se abre al tocarla). Si ya es chica, se devuelve tal cual.
   */
  public static byte[] reducir(byte[] jpeg, int lado) throws FotoInvalida {
    if (!TALLER.tomar(ESPERA_DE_LA_COPIA)) {
      throw new Ocupado();
    }
    try {
      BufferedImage imagen = leer(jpeg, LADO_MAXIMO_ENTRADA);
      int ancho = imagen.getWidth();
      int alto = imagen.getHeight();
      if (Math.max(ancho, alto) <= lado) {
        return jpeg.clone();
      }
      double escala = (double) lado / Math.max(ancho, alto);
      int w = Math.max(1, (int) Math.round(ancho * escala));
      int h = Math.max(1, (int) Math.round(alto * escala));
      BufferedImage chica = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
      Graphics2D g = chica.createGraphics();
      try {
        g.setRenderingHint(
            RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(imagen, 0, 0, w, h, null);
      } finally {
        g.dispose();
      }
      return escribir(chica);
    } finally {
      TALLER.soltar();
    }
  }

  private static BufferedImage leer(byte[] original, int ladoMaximo) throws FotoInvalida {
    try (ImageInputStream entrada =
        ImageIO.createImageInputStream(new ByteArrayInputStream(original))) {
      Iterator<ImageReader> lectores = ImageIO.getImageReaders(entrada);
      if (!lectores.hasNext()) {
        throw new FotoInvalida("El archivo no es una foto (se aceptan JPG y PNG).");
      }
      ImageReader lector = lectores.next();
      try {
        String formato = lector.getFormatName().toLowerCase(java.util.Locale.ROOT);
        if (!formato.contains("jpeg") && !formato.contains("jpg") && !formato.contains("png")) {
          throw new FotoInvalida("El archivo no es una foto (se aceptan JPG y PNG).");
        }
        lector.setInput(entrada, true, true);
        // Las medidas se miran ANTES de abrir la imagen entera (una imagen enorme no se abre).
        int ancho = lector.getWidth(0);
        int alto = lector.getHeight(0);
        if (ancho < 1 || alto < 1 || ancho > ladoMaximo || alto > ladoMaximo) {
          throw new FotoInvalida("La foto tiene unas medidas que no se aceptan.");
        }
        // Tampoco se abren imágenes de más de 8 bits por color (hallazgo 148): ninguna cámara de
        // celular las envía así, y abiertas ocupan el doble de memoria.
        Iterator<javax.imageio.ImageTypeSpecifier> tipos = lector.getImageTypes(0);
        if (tipos == null || !tipos.hasNext()) {
          throw new FotoInvalida("La foto tiene un formato que no se acepta.");
        }
        for (int bits : tipos.next().getSampleModel().getSampleSize()) {
          if (bits > 8) {
            throw new FotoInvalida(
                "La foto tiene un formato que no se acepta (colores de 16 bits).");
          }
        }
        BufferedImage imagen = lector.read(0);
        if (imagen == null) {
          throw new FotoInvalida("No se pudo abrir la foto.");
        }
        return imagen;
      } finally {
        lector.dispose();
      }
    } catch (IOException | RuntimeException e) {
      throw new FotoInvalida("No se pudo abrir la foto: el archivo está dañado.");
    }
  }

  private static byte[] escribir(BufferedImage imagen) throws FotoInvalida {
    Iterator<ImageWriter> escritores = ImageIO.getImageWritersByFormatName("jpeg");
    if (!escritores.hasNext()) {
      throw new FotoInvalida("El servidor no puede guardar fotos en este momento.");
    }
    ImageWriter escritor = escritores.next();
    ByteArrayOutputStream salida = new ByteArrayOutputStream();
    try (ImageOutputStream destino = ImageIO.createImageOutputStream(salida)) {
      ImageWriteParam parametros = escritor.getDefaultWriteParam();
      parametros.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
      parametros.setCompressionQuality(CALIDAD);
      escritor.setOutput(destino);
      // Sin metadatos: solo los píxeles.
      escritor.write(null, new IIOImage(imagen, null, null), parametros);
    } catch (IOException e) {
      throw new FotoInvalida("No se pudo guardar la foto.");
    } finally {
      escritor.dispose();
    }
    return salida.toByteArray();
  }
}
