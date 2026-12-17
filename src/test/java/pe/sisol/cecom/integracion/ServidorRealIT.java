package pe.sisol.cecom.integracion;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.app.ServicioAppIngreso;

/**
 * Auditoría del 13/12 (hallazgos 141 y 143). Estas pruebas usan el servidor web de verdad (no el
 * simulado de las demás): lo que comprueban solo ocurre ahí.
 *
 * <ul>
 *   <li>Un error del servidor al atender a un celular registrado NO sale como 401. Para la app, 401
 *       es «este celular ya no está registrado» y borra su registro.
 *   <li>Las respuestas de error no llevan detalles internos ni la página de error de fábrica.
 *   <li>Detrás del proxy, la dirección del cliente se lee de la cabecera que pone el proxy (de eso
 *       dependen los límites de intentos por conexión).
 * </ul>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ServidorRealIT extends ConBaseDeDatos {

  static final String CLAVE = "Clave-De-Prueba-141";
  static final AtomicInteger SERIE = new AtomicInteger(4100);

  /** Una ruta del celular que siempre falla por dentro: solo existe en esta prueba. */
  @RestController
  static class RutaQueFalla {
    @GetMapping("/api/app/v1/prueba-de-error-interno")
    String falla() {
      throw new IllegalStateException("detalle interno que no debe salir del servidor");
    }
  }

  @TestConfiguration
  static class RutasDePrueba {
    @Bean
    RutaQueFalla rutaQueFalla() {
      return new RutaQueFalla();
    }
  }

  @LocalServerPort int puerto;
  @Autowired JdbcClient jdbc;
  @Autowired PasswordEncoder codificador;
  @Autowired ServicioAppIngreso ingresoDeLaApp;
  @Autowired Environment entorno;

  final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

  // ---------------------------------------------------------------- ayudas

  record Respuesta(int estado, String cuerpo, HttpResponse<String> cruda) {
    Optional<String> cabecera(String nombre) {
      return cruda.headers().firstValue(nombre);
    }

    /** El valor «nombre=valor» de una cookie que el servidor acaba de entregar. */
    String cookie(String empieza) {
      return cruda.headers().allValues("Set-Cookie").stream()
          .filter(c -> c.startsWith(empieza))
          .map(c -> c.substring(0, c.indexOf(';')))
          .findFirst()
          .orElseThrow(() -> new AssertionError("El servidor no entregó la cookie " + empieza));
    }
  }

  Respuesta pedir(String metodo, String ruta, String cuerpo, String... cabeceras) throws Exception {
    HttpRequest.Builder p =
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + puerto + ruta))
            .timeout(Duration.ofSeconds(30))
            .method(
                metodo,
                cuerpo == null
                    ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(cuerpo));
    for (int i = 0; i + 1 < cabeceras.length; i += 2) {
      p.header(cabeceras[i], cabeceras[i + 1]);
    }
    HttpResponse<String> r = http.send(p.build(), HttpResponse.BodyHandlers.ofString());
    return new Respuesta(r.statusCode(), r.body(), r);
  }

  /** Un celular registrado de verdad (código de activación y secreto), sin pasar por HTTP. */
  String celularRegistrado() {
    int n = SERIE.incrementAndGet();
    String dni = "4141" + n;
    long agente =
        jdbc.sql(
                "INSERT INTO agente (dni, nombres, apellidos, zona_id) VALUES (:d, 'Prueba',"
                    + " 'Servidor Real', 1) RETURNING id")
            .param("d", dni)
            .query(Long.class)
            .single();
    long admin =
        jdbc.sql("SELECT id FROM usuario WHERE usuario = :u")
            .param("u", ADMIN_INICIAL)
            .query(Long.class)
            .single();
    UsuarioActual quien =
        new UsuarioActual(
            admin,
            ADMIN_INICIAL,
            "Admin",
            "ADMIN",
            null,
            null,
            false,
            Set.of("PERSONAL_GESTIONAR"));
    String codigo = ingresoDeLaApp.generarCodigo(quien, agente).codigo();
    ServicioAppIngreso.Activacion a =
        ingresoDeLaApp.activar(
            dni,
            codigo,
            "Celular de prueba",
            "15",
            "0.6.7",
            "10.41." + (n % 250) + ".7",
            Instant.now());
    assertThat(a.exito()).as("activación del celular de prueba").isTrue();
    return a.secreto();
  }

  /** Una persona nueva ingresa a la consola: la respuesta entera del ingreso. */
  Respuesta ingresoALaConsola(String rol) throws Exception {
    String usuario = rol.toLowerCase(java.util.Locale.ROOT) + ".sr" + SERIE.incrementAndGet();
    jdbc.sql(
            "INSERT INTO usuario (usuario, nombre, rol_id, zona_id, hash_clave, debe_cambiar_clave)"
                + " VALUES (:u, 'Persona de Prueba', (SELECT id FROM rol WHERE codigo = :r),"
                + " NULL, :h, false)")
        .param("u", usuario)
        .param("r", rol)
        .param("h", codificador.encode(CLAVE))
        .update();
    Respuesta ficha = pedir("GET", "/api/v1/sesion/csrf", null);
    String csrf = JsonPath.read(ficha.cuerpo(), "$.ficha");
    Respuesta r =
        pedir(
            "POST",
            "/api/v1/sesion/ingresar",
            "{\"usuario\":\"" + usuario + "\",\"clave\":\"" + CLAVE + "\"}",
            "Content-Type",
            "application/json",
            "Cookie",
            ficha.cookie("XSRF-TOKEN="),
            "X-XSRF-TOKEN",
            csrf);
    assertThat(r.estado()).as("ingreso de " + usuario + ": " + r.cuerpo()).isEqualTo(200);
    return r;
  }

  /** Cookie de sesión («nombre=valor») de una persona que ingresa a la consola. */
  String sesionDeConsola(String rol) throws Exception {
    return ingresoALaConsola(rol).cookie("__Host-CECOM=");
  }

  static void sinDetallesInternos(Respuesta r) {
    assertThat(r.cuerpo())
        .doesNotContain("detalle interno")
        .doesNotContain("Exception")
        .doesNotContain("\"trace\"")
        .doesNotContain("\"message\"")
        .doesNotContain("pe.sisol")
        .doesNotContain("org.springframework")
        .doesNotContain("Whitelabel")
        .doesNotContain("Tomcat");
  }

  /** El agente de prueba queda de baja para no entrar en la programación de otras pruebas. */
  @AfterEach
  void darDeBajaAlAgenteDePrueba() {
    jdbc.sql(
            "UPDATE agente SET activo = false, baja_por = (SELECT id FROM usuario WHERE usuario ="
                + " :u), baja_motivo = 'Fin de la prueba automática'"
                + " WHERE apellidos = 'Servidor Real' AND activo")
        .param("u", ADMIN_INICIAL)
        .update();
  }

  // ---------------------------------------------------------------- pruebas

  @Test
  @DisplayName(
      "Hallazgo 141: con un celular registrado, un error del servidor sale con su código real,"
          + " nunca como 401 «sin registro»")
  void erroresConCelularRegistrado() throws Exception {
    String secreto = celularRegistrado();
    String[] conSecreto = {"Authorization", "Bearer " + secreto, "Accept", "application/json"};

    assertThat(pedir("GET", "/api/app/v1/inicio", null, conSecreto).estado()).isEqualTo(200);

    // Un dato mal formado (por ejemplo, la app y el servidor en versiones distintas).
    Respuesta malFormado =
        pedir(
            "POST",
            "/api/app/v1/reportes",
            "{\"uuid\": ",
            "Authorization",
            "Bearer " + secreto,
            "Content-Type",
            "application/json");
    assertThat(malFormado.estado()).isEqualTo(400);
    Respuesta tipoEquivocado =
        pedir(
            "POST",
            "/api/app/v1/reportes",
            "{\"edadMs\":\"no es un número\"}",
            "Authorization",
            "Bearer " + secreto,
            "Content-Type",
            "application/json");
    assertThat(tipoEquivocado.estado()).isEqualTo(400);
    // Una ruta que este servidor no tiene.
    assertThat(pedir("GET", "/api/app/v1/ruta-que-no-existe", null, conSecreto).estado())
        .isEqualTo(404);
    // Un error interno.
    Respuesta interno = pedir("GET", "/api/app/v1/prueba-de-error-interno", null, conSecreto);
    assertThat(interno.estado()).isEqualTo(500);
    for (Respuesta r : new Respuesta[] {malFormado, tipoEquivocado, interno}) {
      sinDetallesInternos(r);
      assertThat(r.cuerpo()).doesNotContain("SIN_REGISTRO").doesNotContain("CELULAR_BLOQUEADO");
    }
    // Después de todos esos errores, el celular sigue registrado.
    assertThat(pedir("GET", "/api/app/v1/inicio", null, conSecreto).estado()).isEqualTo(200);
  }

  @Test
  @DisplayName(
      "El 401 «sin registro» sigue saliendo solo cuando el celular de verdad no está registrado,"
          + " y siempre con su código")
  void sinRegistroDeVerdad() throws Exception {
    Respuesta sinSecreto = pedir("GET", "/api/app/v1/inicio", null);
    assertThat(sinSecreto.estado()).isEqualTo(401);
    assertThat(JsonPath.<String>read(sinSecreto.cuerpo(), "$.codigo")).isEqualTo("SIN_REGISTRO");
    Respuesta desconocido =
        pedir("GET", "/api/app/v1/inicio", null, "Authorization", "Bearer " + "A".repeat(43));
    assertThat(desconocido.estado()).isEqualTo(401);
    assertThat(JsonPath.<String>read(desconocido.cuerpo(), "$.codigo")).isEqualTo("SIN_REGISTRO");
    // Sin secreto, tampoco se revela si una ruta existe o falla por dentro.
    assertThat(pedir("GET", "/api/app/v1/prueba-de-error-interno", null).estado()).isEqualTo(401);
    assertThat(pedir("GET", "/api/app/v1/ruta-que-no-existe", null).estado()).isEqualTo(401);
  }

  @Test
  @DisplayName(
      "Consola: sin sesión la API sigue respondiendo 401 y no revela qué rutas existen; los"
          + " errores no llevan detalles internos ni la página de fábrica")
  void erroresDeLaConsola() throws Exception {
    // Sin sesión: cerrado, exista o no la ruta.
    assertThat(pedir("GET", "/api/v1/tablero", null).estado()).isEqualTo(401);
    assertThat(pedir("GET", "/api/v1/ruta-que-no-existe", null).estado()).isEqualTo(401);
    assertThat(pedir("GET", "/actuator/env", null).estado()).isEqualTo(401);
    assertThat(pedir("GET", "/error", null).estado()).isEqualTo(401);
    assertThat(pedir("GET", "/error/5xx.html", null).estado()).isEqualTo(401);

    // Un ingreso mal formado ahora dice «petición mal hecha» (antes salía 401, como si la clave
    // estuviera mal), sin detalles.
    Respuesta ficha = pedir("GET", "/api/v1/sesion/csrf", null);
    String csrf = JsonPath.read(ficha.cuerpo(), "$.ficha");
    Respuesta ingresoRoto =
        pedir(
            "POST",
            "/api/v1/sesion/ingresar",
            "{\"usuario\": ",
            "Content-Type",
            "application/json",
            "Cookie",
            ficha.cookie("XSRF-TOKEN="),
            "X-XSRF-TOKEN",
            csrf);
    assertThat(ingresoRoto.estado()).isEqualTo(400);
    sinDetallesInternos(ingresoRoto);

    // Con sesión: una dirección que no existe muestra la página propia, no la de fábrica.
    String sesion = sesionDeConsola("OPERADOR");
    Respuesta pagina =
        pedir("GET", "/pagina-que-no-existe", null, "Cookie", sesion, "Accept", "text/html");
    assertThat(pagina.estado()).isEqualTo(404);
    assertThat(pagina.cuerpo()).contains("Centro de Control CECOM").contains("Volver al inicio");
    sinDetallesInternos(pagina);
    Respuesta api =
        pedir(
            "GET",
            "/api/v1/ruta-que-no-existe",
            null,
            "Cookie",
            sesion,
            "Accept",
            "application/json");
    assertThat(api.estado()).isEqualTo(404);
    sinDetallesInternos(api);
    // Las páginas de error no rompen la política de seguridad del navegador (sin estilos ni
    // programas escritos dentro de la página).
    assertThat(pagina.cuerpo())
        .doesNotContain("<script")
        .doesNotContain("<style")
        .doesNotContain("style=");
  }

  @Test
  @DisplayName(
      "Hallazgo 150: la cookie de sesión no la lee la página, solo viaja por HTTPS, no se envía"
          + " desde otros sitios y no queda guardada al cerrar el navegador")
  void cookieDeSesion() throws Exception {
    Respuesta ingreso = ingresoALaConsola("OPERADOR");
    String cookie =
        ingreso.cruda().headers().allValues("Set-Cookie").stream()
            .filter(c -> c.startsWith("__Host-CECOM="))
            .findFirst()
            .orElseThrow();
    assertThat(cookie)
        .contains("; Path=/")
        .contains("; Secure")
        .contains("; HttpOnly")
        .contains("; SameSite=Strict")
        .doesNotContainIgnoringCase("Domain=");
    // Sin caducidad: el navegador la borra al cerrarse. Si un día se quiere que la sesión
    // sobreviva al cierre del navegador (D215), que sea una decisión, no un descuido.
    assertThat(cookie).doesNotContainIgnoringCase("Max-Age").doesNotContainIgnoringCase("Expires");
    // «Salir» la borra en el navegador y en el servidor.
    Respuesta ficha = pedir("GET", "/api/v1/sesion/csrf", null);
    String sesion = cookie.substring(0, cookie.indexOf(';'));
    Respuesta salir =
        pedir(
            "POST",
            "/api/v1/sesion/salir",
            null,
            "Cookie",
            sesion + "; " + ficha.cookie("XSRF-TOKEN="),
            "X-XSRF-TOKEN",
            JsonPath.<String>read(ficha.cuerpo(), "$.ficha"));
    assertThat(salir.estado()).isLessThan(300);
    assertThat(pedir("GET", "/api/v1/sesion/yo", null, "Cookie", sesion).estado()).isEqualTo(401);
  }

  @Test
  @DisplayName(
      "Hallazgo 143: la configuración de errores y la del proxy usan los nombres que Spring Boot 4"
          + " sí lee")
  void propiedadesVigentes() {
    assertThat(entorno.getProperty("spring.web.error.include-stacktrace")).isEqualTo("never");
    assertThat(entorno.getProperty("spring.web.error.include-message")).isEqualTo("never");
    assertThat(entorno.getProperty("spring.web.error.include-binding-errors")).isEqualTo("never");
    assertThat(entorno.getProperty("spring.web.error.whitelabel.enabled")).isEqualTo("false");
    assertThat(entorno.getProperty("server.request.header.forwarded.strategy"))
        .isEqualTo("web-server");
    // Los nombres viejos ya no deben usarse: Spring Boot 4 no los lee o los va a quitar.
    assertThat(entorno.getProperty("server.error.include-stacktrace")).isNull();
    assertThat(entorno.getProperty("server.error.whitelabel.enabled")).isNull();
    assertThat(entorno.getProperty("server.forward-headers-strategy")).isNull();
  }

  @Test
  @DisplayName(
      "Hallazgo 143: detrás del proxy, la dirección del cliente y el HTTPS se leen de las cabeceras"
          + " del proxy; una dirección inventada por el cliente no cuenta")
  void direccionDelClienteDetrasDelProxy() throws Exception {
    Respuesta ficha = pedir("GET", "/api/v1/sesion/csrf", null, "X-Forwarded-Proto", "https");
    // Con HTTPS en el proxy, el sistema manda al navegador usar siempre HTTPS.
    assertThat(ficha.cabecera("Strict-Transport-Security")).isPresent();
    String csrf = JsonPath.read(ficha.cuerpo(), "$.ficha");
    String usuario = "nadie.sr" + SERIE.incrementAndGet();
    // El proxy escribe a la derecha la dirección real; lo de la izquierda lo pudo inventar el
    // cliente.
    Respuesta r =
        pedir(
            "POST",
            "/api/v1/sesion/ingresar",
            "{\"usuario\":\"" + usuario + "\",\"clave\":\"clave-equivocada-000\"}",
            "Content-Type",
            "application/json",
            "Cookie",
            ficha.cookie("XSRF-TOKEN="),
            "X-XSRF-TOKEN",
            csrf,
            "X-Forwarded-For",
            "198.51.100.7, 203.0.113.99",
            "X-Forwarded-Proto",
            "https");
    assertThat(r.estado()).isEqualTo(401);
    assertThat(
            jdbc.sql("SELECT host(ip) FROM ingreso_historial WHERE usuario_intentado = :u")
                .param("u", usuario)
                .query(String.class)
                .single())
        .isEqualTo("203.0.113.99");
  }
}
