package pe.sisol.cecom.mapa;

import java.io.IOException;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Cuadritos del mapa (teselas). El navegador NO los pide a internet: los pide a este servidor, que
 * los trae del proveedor y los guarda un rato en memoria. Así:
 *
 * <ul>
 *   <li>la consola no revela a terceros quién la usa ni desde dónde (solo sale el servidor);
 *   <li>la política de seguridad del navegador sigue permitiendo solo recursos propios;
 *   <li>la clave de un proveedor de pago (Esri, más adelante) nunca llega al navegador;
 *   <li>se respeta la política de uso del proveedor: pocas descargas, con caché e identificación.
 * </ul>
 *
 * <p>Solo se sirven teselas de Lima y alrededores, de zoom 10 a 19: el servidor no es un proxy
 * abierto a cualquier parte del mundo.
 */
@Component
public class Teselas {

  private static final Logger LOG = LoggerFactory.getLogger(Teselas.class);

  public static final int ZOOM_MIN = 10;
  public static final int ZOOM_MAX = 19;

  /** Zona servida: Lima Metropolitana con un margen (grados). */
  static final double LAT_SUR = -12.90;

  static final double LAT_NORTE = -11.25;
  static final double LON_OESTE = -77.55;
  static final double LON_ESTE = -76.25;

  /** Tope de la memoria usada por la caché (bytes) y del tamaño de una tesela. */
  static final long CACHE_MAX_BYTES = 32L * 1024 * 1024;

  static final int TESELA_MAX_BYTES = 512 * 1024;

  /**
   * Freno al proveedor: como mucho 2 descargas a la vez (lo que pide OpenStreetMap) y 600 por
   * minuto en total. Así una persona con sesión no puede usar el servidor para descargar Lima
   * entera ni hacer que el proveedor bloquee a SISOL.
   */
  static final int DESCARGAS_SIMULTANEAS = 2;

  static final int DESCARGAS_POR_MINUTO = 600;

  private final java.util.concurrent.Semaphore turnos =
      new java.util.concurrent.Semaphore(DESCARGAS_SIMULTANEAS, true);
  private long minutoActual;
  private int descargasEnElMinuto;

  private final String plantilla;
  private final String agente;
  private final HttpClient http;
  private final Map<String, byte[]> cache = new LinkedHashMap<>(256, 0.75f, true);
  private long bytesEnCache;
  private long ultimoAviso;

  public Teselas(
      @Value("${cecom.mapas.teselas-url:https://tile.openstreetmap.org/{z}/{x}/{y}.png}")
          String plantilla,
      @Value("${cecom.mapas.identificacion:CECOM-SISOL/0.1 (consola interna de SISOL, Lima)}")
          String agente) {
    if (!plantilla.startsWith("https://")
        || !plantilla.contains("{z}")
        || !plantilla.contains("{x}")
        || !plantilla.contains("{y}")) {
      throw new IllegalStateException(
          "cecom.mapas.teselas-url debe empezar con https:// y tener {z}, {x} e {y}");
    }
    this.plantilla = plantilla;
    this.agente = agente;
    this.http =
        HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER)
            .proxy(ProxySelector.getDefault())
            .build();
  }

  /** Número de tesela que contiene una longitud a cierto zoom (esquema "slippy map"). */
  public static int columna(double lon, int z) {
    return (int) Math.floor((lon + 180.0) / 360.0 * (1 << z));
  }

  public static int fila(double lat, int z) {
    double r = Math.toRadians(lat);
    return (int) Math.floor((1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2 * (1 << z));
  }

  /** ¿Es una tesela de Lima (con margen) y de un zoom permitido? */
  public static boolean permitida(int z, int x, int y) {
    if (z < ZOOM_MIN || z > ZOOM_MAX) {
      return false;
    }
    return x >= columna(LON_OESTE, z)
        && x <= columna(LON_ESTE, z)
        && y >= fila(LAT_NORTE, z)
        && y <= fila(LAT_SUR, z);
  }

  /** La tesela en PNG, o vacío si el proveedor no responde bien. */
  public Optional<byte[]> tesela(int z, int x, int y) {
    if (!permitida(z, x, y)) {
      throw new IllegalArgumentException("Tesela fuera de la zona servida");
    }
    String clave = z + "/" + x + "/" + y;
    synchronized (cache) {
      byte[] guardada = cache.get(clave);
      if (guardada != null) {
        return Optional.of(guardada);
      }
    }
    if (!cupoDelMinuto()) {
      avisar("se alcanzó el tope de " + DESCARGAS_POR_MINUTO + " descargas por minuto");
      return Optional.empty();
    }
    try {
      if (!turnos.tryAcquire(8, java.util.concurrent.TimeUnit.SECONDS)) {
        return Optional.empty();
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return Optional.empty();
    }
    try {
      return descargar(clave, z, x, y);
    } finally {
      turnos.release();
    }
  }

  /** ¿Queda cupo de descargas en este minuto? (cuenta la que se va a hacer). */
  boolean cupoDelMinuto() {
    long minuto = System.currentTimeMillis() / 60_000;
    synchronized (cache) {
      if (minuto != minutoActual) {
        minutoActual = minuto;
        descargasEnElMinuto = 0;
      }
      if (descargasEnElMinuto >= DESCARGAS_POR_MINUTO) {
        return false;
      }
      descargasEnElMinuto++;
      return true;
    }
  }

  private Optional<byte[]> descargar(String clave, int z, int x, int y) {
    synchronized (cache) {
      byte[] guardada = cache.get(clave);
      if (guardada != null) {
        return Optional.of(guardada);
      }
    }
    String url =
        plantilla
            .replace("{z}", Integer.toString(z))
            .replace("{x}", Integer.toString(x))
            .replace("{y}", Integer.toString(y));
    try {
      HttpResponse<byte[]> r =
          http.send(
              HttpRequest.newBuilder(URI.create(url))
                  .timeout(Duration.ofSeconds(10))
                  .header("User-Agent", agente)
                  .header("Accept", "image/png,image/*")
                  .GET()
                  .build(),
              HttpResponse.BodyHandlers.ofByteArray());
      byte[] cuerpo = r.body();
      if (r.statusCode() != 200 || cuerpo == null || cuerpo.length == 0) {
        avisar("el proveedor respondió " + r.statusCode());
        return Optional.empty();
      }
      if (cuerpo.length > TESELA_MAX_BYTES || !esImagen(cuerpo)) {
        avisar("el proveedor envió algo que no es una imagen");
        return Optional.empty();
      }
      guardar(clave, cuerpo);
      return Optional.of(cuerpo);
    } catch (IOException e) {
      avisar("sin conexión con el proveedor de mapas (" + e.getClass().getSimpleName() + ")");
      return Optional.empty();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return Optional.empty();
    }
  }

  /** PNG o JPEG, por sus primeros bytes. */
  static boolean esImagen(byte[] b) {
    boolean png =
        b.length > 8 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G';
    boolean jpg = b.length > 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8;
    return png || jpg;
  }

  private void guardar(String clave, byte[] cuerpo) {
    synchronized (cache) {
      byte[] previa = cache.put(clave, cuerpo);
      if (previa != null) {
        bytesEnCache -= previa.length;
      }
      bytesEnCache += cuerpo.length;
      var it = cache.entrySet().iterator();
      while (bytesEnCache > CACHE_MAX_BYTES && it.hasNext()) {
        bytesEnCache -= it.next().getValue().length;
        it.remove();
      }
    }
  }

  /** Un aviso en el registro como mucho cada minuto (si no hay internet, serían cientos). */
  private void avisar(String que) {
    long ahora = System.currentTimeMillis();
    synchronized (cache) {
      if (ahora - ultimoAviso < 60_000) {
        return;
      }
      ultimoAviso = ahora;
    }
    LOG.warn("Mapa: no se pudo traer una tesela: {}", que);
  }
}
