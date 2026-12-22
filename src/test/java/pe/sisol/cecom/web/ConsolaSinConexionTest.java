package pe.sisol.cecom.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Hallazgos 282 y 283: si la consola pierde la conexión con el servidor, lo dice. Aquí se revisa
 * que las piezas sigan en los archivos de la consola; el dibujo en el navegador se mira a mano,
 * cortando la red.
 */
class ConsolaSinConexionTest {

  private static final Path CONSOLA = Path.of("src/main/resources/static");

  private static String leer(String archivo) throws IOException {
    // En Windows los archivos pueden venir con fin de línea «\r\n».
    return Files.readString(CONSOLA.resolve(archivo), StandardCharsets.UTF_8).replace("\r\n", "\n");
  }

  /** El texto de una función del archivo: desde su nombre hasta la llave que la cierra. */
  private static String funcion(String js, String nombre) {
    int inicio = js.indexOf("function " + nombre + "(");
    assertThat(inicio).as("la función %s", nombre).isNotNegative();
    int fin = js.indexOf("\n  }\n", inicio);
    assertThat(fin).as("el final de la función %s", nombre).isGreaterThan(inicio);
    return js.substring(inicio, fin);
  }

  @Test
  @DisplayName(
      "Hallazgo 282: la página tiene una franja propia, arriba de todo, que se anuncia sola")
  void laFranjaEstaArribaDeTodo() throws IOException {
    String html = leer("index.html");
    int franja = html.indexOf("id=\"aviso-conexion\"");
    assertThat(franja).as("la franja «Sin conexión»").isNotNegative();
    assertThat(franja)
        .as("va antes de la cabecera: no depende de la pestaña abierta")
        .isLessThan(html.indexOf("<header class=\"cabecera\">"));
    assertThat(html.substring(franja, html.indexOf('>', franja)))
        .contains("role=\"alert\"")
        .contains("hidden");
    // Al cambiar de pestaña se borra «aviso-general», nunca esta franja.
    assertThat(funcion(leer("js/consola.js"), "mostrar")).doesNotContain("aviso-conexion");
  }

  @Test
  @DisplayName(
      "Hallazgo 282: toda llamada que falla por la red (o con 502, 503 o 504) pone la franja, y la"
          + " primera buena la quita")
  void todaLlamadaMarcaLaConexion() throws IOException {
    String js = leer("js/consola.js");
    String pedir = funcion(js, "pedir");
    int fallo = pedir.indexOf("catch (e)");
    assertThat(fallo).as("pedir atrapa el fallo de la red").isNotNegative();
    assertThat(pedir.substring(fallo, pedir.indexOf('}', fallo)))
        .as("avisa y vuelve a lanzar el mismo error, para que cada pantalla siga haciendo lo suyo")
        .contains("marcarConexion(false)")
        .contains("throw e;");
    assertThat(pedir)
        .contains("r.estado === 502")
        .contains("r.estado === 503")
        .contains("r.estado === 504")
        .contains("else if (r.estado < 500) { marcarConexion(true); }")
        .contains("if (r.estado === 401) { irAlIngreso(); throw new Error('sin sesion'); }");
    // Si la red falla justo al abrir la consola, se vuelve a intentar sola (salvo sin sesión).
    assertThat(funcion(js, "arrancar"))
        .contains("iniciar().catch(")
        .contains("if (e && e.message === 'sin sesion') { return; }")
        .contains("window.setTimeout(arrancar, 10000)");
    // Con el sistema reiniciando tampoco se manda al ingreso a quien ya había entrado.
    String iniciar = funcion(js, "iniciar");
    assertThat(iniciar.indexOf("if (r.estado >= 500) { throw new Error("))
        .isNotNegative()
        .isLessThan(iniciar.indexOf("if (!r.bien) { irAlIngreso(); return; }"));
    assertThat(funcion(js, "guardarClave")).contains("window.setTimeout(arrancar, 10000)");
    assertThat(funcion(js, "marcarConexion"))
        .contains("'Sin conexión con el servidor desde las '")
        .contains("Lo que ves puede estar desactualizado")
        .contains("franja.textContent")
        .doesNotContain("innerHTML");
  }

  @Test
  @DisplayName(
      "Hallazgo 282: «Sedes y relevos» marca la hora como desactualizada y no deja suelta la"
          + " lectura que falla")
  void relevosDiceQueLoQueSeVeEsViejo() throws IOException {
    String js = leer("js/operacion.js");
    assertThat(funcion(js, "pintarHora")).contains("lecturaFalla ? ' · DESACTUALIZADO");
    assertThat(funcion(js, "cargarRelevos"))
        .contains("lecturaFalla = true; pintarHora();")
        .contains("quitarAvisoLectura();");
    // Cada llamada espera el resultado (una acción) o atrapa el fallo (la lectura automática).
    String llamada = "cargarRelevos()";
    int veces = 0;
    for (int i = js.indexOf(llamada); i >= 0; i = js.indexOf(llamada, i + 1)) {
      String antes = js.substring(0, i);
      if (antes.endsWith("function ")) {
        continue;
      }
      veces++;
      assertThat(antes.endsWith("await ") || js.startsWith(".catch(", i + llamada.length()))
          .as("llamada suelta a cargarRelevos en la letra %d de operacion.js", i)
          .isTrue();
    }
    assertThat(veces).as("llamadas a cargarRelevos").isPositive();
  }

  @Test
  @DisplayName(
      "Hallazgo 283: en el Mapa, mientras la lectura falla, el resumen dice de qué hora es lo que"
          + " se ve y los agentes se atenúan")
  void elMapaDiceQueLosPuntosSonViejos() throws IOException {
    String js = leer("js/mapa.js");
    assertThat(funcion(js, "pintarAgentes"))
        .contains("'SIN CONEXIÓN: lo que ves es de las ' + agentes.hora")
        .contains("if (avisoAgentes) { for (const c of capasAgentes)")
        .contains("style.opacity");
    String cargar = funcion(js, "cargarAgentes");
    int fallo = cargar.indexOf("if (!r.bien) {");
    assertThat(fallo).as("la rama de la lectura que falla").isNotNegative();
    assertThat(cargar.substring(fallo, cargar.indexOf("return;", fallo)))
        .as("al fallar se vuelven a pintar los mismos puntos, marcados como viejos")
        .contains("avisoAgentes = true;")
        .contains("pintarAgentes();")
        .doesNotContain("agentes = null");
  }
}
