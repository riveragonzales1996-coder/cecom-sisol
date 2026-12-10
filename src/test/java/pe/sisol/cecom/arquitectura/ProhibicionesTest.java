package pe.sisol.cecom.arquitectura;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Pruebas "guardianas": revisan TODO el código de producción (src/main) y fallan si alguien
 * introduce algo prohibido por las reglas del proyecto. Se ejecutan desde la raíz del proyecto.
 */
class ProhibicionesTest {

  static final Path MAIN = Path.of("src", "main");

  /** El código de la app Android del agente (F2). */
  static final Path APP = Path.of("app-android", "app", "src", "main");

  static List<String> buscar(Pattern patron, String... extensiones) {
    return buscarEn(MAIN, patron, extensiones);
  }

  static List<String> buscarEn(Path raiz, Pattern patron, String... extensiones) {
    List<String> hallazgos = new ArrayList<>();
    if (!Files.isDirectory(raiz)) {
      throw new IllegalStateException(
          "Ejecutar desde la raíz del proyecto (no se encontró " + raiz + ")");
    }
    try (Stream<Path> archivos = Files.walk(raiz)) {
      archivos
          .filter(Files::isRegularFile)
          .filter(
              p ->
                  extensiones.length == 0
                      || Stream.of(extensiones).anyMatch(e -> p.toString().endsWith(e)))
          .filter(p -> !p.toString().contains("vendor")) // librerías de terceros incluidas tal cual
          .forEach(
              p -> {
                try {
                  List<String> lineas = Files.readAllLines(p, StandardCharsets.UTF_8);
                  for (int i = 0; i < lineas.size(); i++) {
                    if (patron.matcher(lineas.get(i)).find()) {
                      hallazgos.add(p + ":" + (i + 1));
                    }
                  }
                } catch (IOException e) {
                  throw new UncheckedIOException(e);
                }
              });
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return hallazgos;
  }

  @Test
  @DisplayName("Nadie modifica lecturas de ubicación (prohibido mover a un agente)")
  void sinMoverUbicaciones() {
    List<String> h =
        buscar(
            Pattern.compile("(?i)update\\s+lectura_ubicacion|set\\s+latitud\\s*=.*agente"),
            ".java",
            ".sql");
    // En la pantalla: asignar coordenadas a un objeto de agente (como hacía el demo con ag.lat =
    // ...).
    h.addAll(
        buscar(
            Pattern.compile(
                "(?i)\\b(ag|agente|agent)\\w*\\.(lat|lng|lon|latitud|longitud)\\s*=(?!=)"),
            ".js",
            ".html"));
    assertTrue(h.isEmpty(), "Código que modifica ubicaciones: " + h);
  }

  @Test
  @DisplayName(
      "Regla 2 en la app del agente: el celular envía la ubicación tal como la dio Android, sin cambiarla")
  void sinMoverUbicacionesEnLaApp() {
    // Cambiar una ubicación de Android, o sumar o restar a una latitud o longitud.
    List<String> h =
        buscarEn(
            APP,
            Pattern.compile(
                "(?i)\\.set(Latitude|Longitude|Accuracy)\\s*\\(|\\.(latitude|longitude|accuracy)\\s*=(?!=)"
                    + "|\\b(latitud|longitud|latitude|longitude)\\w*\\s*[-+*/]="),
            ".kt");
    assertTrue(h.isEmpty(), "La app modifica ubicaciones: " + h);
  }

  @Test
  @DisplayName("Sin tiles de Google en ninguna parte")
  void sinGoogleTiles() {
    List<String> h =
        buscar(Pattern.compile("(?i)mt[0-3]?\\.google\\.com|google\\.com/vt|maps\\.googleapis"));
    assertTrue(h.isEmpty(), "Referencias a tiles de Google: " + h);
  }

  @Test
  @DisplayName("Sin librerías desde CDN (todo va incluido en el proyecto)")
  void sinCdn() {
    List<String> h =
        buscar(
            Pattern.compile(
                "(?i)cdn\\.tailwindcss\\.com|unpkg\\.com|cdnjs\\.cloudflare\\.com|cdn\\.jsdelivr\\.net|cdn\\.sheetjs\\.com|fonts\\.googleapis\\.com"),
            ".html",
            ".js",
            ".css");
    assertTrue(h.isEmpty(), "Dependencias por CDN: " + h);
  }

  @Test
  @DisplayName("JavaScript propio sin innerHTML / insertAdjacentHTML / document.write / eval (XSS)")
  void sinHtmlCrudoEnJs() {
    List<String> h =
        buscar(
            Pattern.compile(
                "innerHTML|outerHTML|insertAdjacentHTML|document\\.write|\\beval\\s*\\(|new\\s+Function\\s*\\("),
            ".js",
            ".html");
    assertTrue(h.isEmpty(), "Pintado de HTML sin sanear: " + h);
  }

  @Test
  @DisplayName("Sin contraseñas ni claves escritas en el código o la configuración")
  void sinSecretos() {
    List<String> h =
        buscar(
            Pattern.compile(
                "(?i)(password|clave|secret|api[_-]?key|token)\\s*[:=]\\s*['\"]?(?!\\$\\{)[A-Za-z0-9*_+/=-]{6,}"),
            ".java",
            ".yml",
            ".yaml",
            ".properties",
            ".js",
            ".html");
    assertTrue(h.isEmpty(), "Posibles secretos escritos en el código: " + h);
  }
}
