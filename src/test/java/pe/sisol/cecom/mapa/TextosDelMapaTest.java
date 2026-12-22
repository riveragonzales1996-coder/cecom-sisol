package pe.sisol.cecom.mapa;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Los textos fijos de la pestaña Mapa dicen lo mismo que se dibuja. Se buscan palabras clave, no la
 * frase entera, para que se pueda redactar distinto sin romper la prueba.
 */
class TextosDelMapaTest {

  private static final Path CONSOLA = Path.of("src/main/resources/static");

  @Test
  @DisplayName(
      "La ayuda del Mapa nombra el punto confiable, «por confirmar» y el círculo punteado, igual"
          + " que la leyenda")
  void laAyudaExplicaLoQueSeDibuja() throws IOException {
    String html = Files.readString(CONSOLA.resolve("index.html"), StandardCharsets.UTF_8);
    int seccion = html.indexOf("id=\"vista-mapa\"");
    assertThat(seccion).as("la sección del Mapa").isNotNegative();
    int inicio = html.indexOf("<details class=\"ayuda\">", seccion);
    int fin = html.indexOf("</details>", inicio);
    assertThat(inicio).as("la ayuda del Mapa").isNotNegative();
    assertThat(fin).as("el final de la ayuda del Mapa").isGreaterThan(inicio);
    String ayuda = html.substring(inicio, fin);
    assertThat(ayuda)
        .as("«¿Cómo se usa esta pantalla?» de la pestaña Mapa")
        .contains("confiable")
        .contains("por confirmar")
        .contains("punteado");
  }

  @Test
  @DisplayName(
      "El número de retenes en espera dice que es de todas las zonas, en singular y en plural")
  void losRetenesEnEsperaSonDeTodasLasZonas() throws IOException {
    String js = Files.readString(CONSOLA.resolve("js/mapa.js"), StandardCharsets.UTF_8);
    // Solo el código: los comentarios también nombran a los retenes en espera.
    String codigo =
        js.lines().filter(l -> !l.strip().startsWith("//")).collect(Collectors.joining("\n"));
    for (String frase : List.of("retén en espera", "retenes en espera")) {
      int desde = codigo.indexOf(frase);
      assertThat(desde).as("el texto «%s» del resumen del mapa", frase).isNotNegative();
      while (desde >= 0) {
        // Desde la frase hasta la comilla que cierra ese texto.
        int cierre = codigo.indexOf('\'', desde);
        assertThat(cierre).as("la comilla que cierra «%s»", frase).isGreaterThan(desde);
        assertThat(codigo.substring(desde, cierre))
            .as("el servidor cuenta los retenes de todas las zonas y el texto tiene que decirlo")
            .contains("todas las zonas");
        desde = codigo.indexOf(frase, cierre);
      }
    }
  }
}
