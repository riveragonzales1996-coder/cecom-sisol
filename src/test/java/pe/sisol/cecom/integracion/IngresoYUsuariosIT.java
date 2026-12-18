package pe.sisol.cecom.integracion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.sql.Types;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** Fase F1.2: ingreso, bloqueo por intentos, sesiones, clave temporal y gestión de usuarios. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class IngresoYUsuariosIT extends ConBaseDeDatos {

  static final String CLAVE = "Clave-De-Prueba-77";
  static final AtomicInteger SERIE = new AtomicInteger(100);

  @Autowired MockMvc mvc;
  @Autowired JdbcClient jdbc;
  @Autowired PasswordEncoder codificador;

  // ---------------------------------------------------------------- ayudas

  /** Cada prueba usa su propia dirección de red, para no chocar con el límite por conexión. */
  String ipNueva() {
    return "10.9." + (SERIE.incrementAndGet() % 250) + "." + (SERIE.incrementAndGet() % 250);
  }

  static RequestPostProcessor desde(String ip) {
    return pedido -> {
      pedido.setRemoteAddr(ip);
      return pedido;
    };
  }

  String nombreNuevo(String prefijo) {
    return prefijo + SERIE.incrementAndGet();
  }

  long crear(String usuario, String rol, String zona, boolean debeCambiar) {
    return jdbc.sql(
            "INSERT INTO usuario (usuario, nombre, rol_id, zona_id, hash_clave,"
                + " debe_cambiar_clave) VALUES (:u, 'Persona de Prueba',"
                + " (SELECT id FROM rol WHERE codigo = :r),"
                + " (SELECT id FROM zona WHERE codigo = :z), :h, :d) RETURNING id")
        .param("u", usuario)
        .param("r", rol)
        .param("z", zona, Types.VARCHAR)
        .param("h", codificador.encode(CLAVE))
        .param("d", debeCambiar)
        .query(Long.class)
        .single();
  }

  MvcResult intentar(String usuario, String clave, String ip) throws Exception {
    return mvc.perform(
            post("/api/v1/sesion/ingresar")
                .with(csrf())
                .with(desde(ip))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"usuario\":\"" + usuario + "\",\"clave\":\"" + clave + "\"}"))
        .andReturn();
  }

  static Cookie cookieDeSesion(MvcResult r) {
    for (Cookie c : r.getResponse().getCookies()) {
      if (!c.getName().contains("XSRF")) {
        return c;
      }
    }
    throw new AssertionError("El ingreso no entregó una cookie de sesión");
  }

  Cookie entrar(String usuario, String clave) throws Exception {
    MvcResult r = intentar(usuario, clave, ipNueva());
    assertThat(r.getResponse().getStatus()).as("ingreso de " + usuario).isEqualTo(200);
    return cookieDeSesion(r);
  }

  int estado(MockHttpServletRequestBuilder pedido, Cookie sesion) throws Exception {
    return mvc.perform(pedido.cookie(sesion).with(csrf())).andReturn().getResponse().getStatus();
  }

  String cuerpo(MvcResult r) throws Exception {
    return r.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
  }

  // ---------------------------------------------------------------- pruebas

  @Test
  @DisplayName("El primer administrador se crea solo y debe cambiar su clave")
  void administradorInicial() throws Exception {
    assertThat(
            jdbc.sql(
                    "SELECT r.codigo || ':' || u.debe_cambiar_clave FROM usuario u"
                        + " JOIN rol r ON r.id = u.rol_id WHERE u.usuario = :u")
                .param("u", ADMIN_INICIAL)
                .query(String.class)
                .single())
        .isEqualTo("ADMIN:true");
    assertThat(
            jdbc.sql("SELECT count(*) FROM bitacora WHERE accion = 'ADMIN_INICIAL_CREADO'")
                .query(Long.class)
                .single())
        .isEqualTo(1L);
    // La clave inicial nunca queda escrita en la bitácora.
    assertThat(
            jdbc.sql("SELECT count(*) FROM bitacora WHERE detalle::text LIKE :c")
                .param("c", "%" + CLAVE_INICIAL + "%")
                .query(Long.class)
                .single())
        .isZero();
  }

  @Test
  @DisplayName(
      "Hallazgo 134: una visita sin ingresar no deja sesión en la base; la de quien ingresa dura"
          + " 30 días sin uso (D215)")
  void sesionesSinIngresarNoSeAcumulan() throws Exception {
    String contar = "SELECT count(*) FROM spring_session WHERE principal_name IS NULL";
    long antes = jdbc.sql(contar).query(Long.class).single();
    for (String ruta : List.of("/", "/api/v1/hora", "/api/v1/personal", "/index.html")) {
      MvcResult r =
          mvc.perform(get(ruta).header("Accept", "text/html,application/json")).andReturn();
      assertThat(r.getResponse().getStatus()).as(ruta).isIn(302, 401);
      assertThat(r.getResponse().getHeaders("Set-Cookie"))
          .as(ruta)
          .noneMatch(c -> c.startsWith("__Host-CECOM") || c.startsWith("SESSION"));
    }
    assertThat(jdbc.sql(contar).query(Long.class).single()).isEqualTo(antes);

    String u = nombreNuevo("operador.");
    crear(u, "OPERADOR", null, false);
    entrar(u, CLAVE);
    assertThat(
            jdbc.sql("SELECT max_inactive_interval FROM spring_session WHERE principal_name = :u")
                .param("u", u)
                .query(Integer.class)
                .single())
        .isEqualTo(30 * 24 * 3600);
  }

  @Test
  @DisplayName("Ingreso correcto: abre sesión, dice quién soy y deja usar la API")
  void ingresoCorrecto() throws Exception {
    String u = nombreNuevo("operador.");
    crear(u, "OPERADOR", null, false);
    MvcResult r = intentar(u, CLAVE, ipNueva());
    assertThat(r.getResponse().getStatus()).isEqualTo(200);
    assertThat(JsonPath.<String>read(cuerpo(r), "$.rol")).isEqualTo("OPERADOR");
    assertThat(cuerpo(r)).doesNotContain("argon2").doesNotContain(CLAVE);
    Cookie sesion = cookieDeSesion(r);
    // La cookie de sesión no la puede leer el JavaScript de la página, solo viaja por HTTPS y no
    // se envía desde otros sitios.
    assertThat(String.join(" | ", r.getResponse().getHeaders("Set-Cookie")))
        .contains(sesion.getName() + "=")
        .contains("HttpOnly")
        .contains("Secure")
        .contains("SameSite=Strict");
    MvcResult yo = mvc.perform(get("/api/v1/sesion/yo").cookie(sesion)).andReturn();
    assertThat(yo.getResponse().getStatus()).isEqualTo(200);
    assertThat(JsonPath.<String>read(cuerpo(yo), "$.usuario")).isEqualTo(u);
    assertThat(estado(get("/api/v1/hora"), sesion)).isEqualTo(200);
    assertThat(mvc.perform(get("/api/v1/hora")).andReturn().getResponse().getStatus())
        .isEqualTo(401);
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM ingreso_historial WHERE usuario_intentado = :u"
                        + " AND resultado = 'EXITO'")
                .param("u", u)
                .query(Long.class)
                .single())
        .isEqualTo(1L);
  }

  @Test
  @DisplayName(
      "El rechazo es idéntico si el usuario no existe, si la clave falla o si está de baja")
  void rechazoSinPistas() throws Exception {
    String u = nombreNuevo("operador.");
    crear(u, "OPERADOR", null, false);
    String deBaja = nombreNuevo("operador.");
    long idBaja = crear(deBaja, "OPERADOR", null, false);
    jdbc.sql("UPDATE usuario SET estado = 'BAJA' WHERE id = :id").param("id", idBaja).update();
    String ip = ipNueva();
    MvcResult noExiste = intentar("nadie.existe", CLAVE, ip);
    MvcResult claveMala = intentar(u, "otra-clave-cualquiera", ip);
    MvcResult baja = intentar(deBaja, CLAVE, ip);
    assertThat(noExiste.getResponse().getStatus()).isEqualTo(401);
    assertThat(claveMala.getResponse().getStatus()).isEqualTo(401);
    assertThat(baja.getResponse().getStatus()).isEqualTo(401);
    assertThat(cuerpo(claveMala)).isEqualTo(cuerpo(noExiste));
    assertThat(cuerpo(baja)).isEqualTo(cuerpo(noExiste));
  }

  @Test
  @DisplayName("Un agente no entra a la consola aunque su clave sea correcta")
  void agenteNoEntraALaConsola() throws Exception {
    String u = nombreNuevo("agente.");
    crear(u, "AGENTE", null, false);
    assertThat(intentar(u, CLAVE, ipNueva()).getResponse().getStatus()).isEqualTo(401);
  }

  @Test
  @DisplayName("A los 5 intentos fallidos se bloquea 15 minutos, incluso con la clave correcta")
  void bloqueoPorIntentos() throws Exception {
    String u = nombreNuevo("operador.");
    long id = crear(u, "OPERADOR", null, false);
    String ip = ipNueva();
    for (int i = 0; i < 5; i++) {
      assertThat(intentar(u, "clave-equivocada-" + i, ip).getResponse().getStatus()).isEqualTo(401);
    }
    assertThat(intentar(u, CLAVE, ipNueva()).getResponse().getStatus()).isEqualTo(401);
    assertThat(
            jdbc.sql(
                    "SELECT bloqueado_hasta > now() + interval '14 minutes' FROM usuario"
                        + " WHERE id = :id")
                .param("id", id)
                .query(Boolean.class)
                .single())
        .isTrue();
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM bitacora WHERE accion ="
                        + " 'INGRESO_BLOQUEADO_POR_INTENTOS' AND detalle ->> 'usuario' = :u")
                .param("u", u)
                .query(Long.class)
                .single())
        .isEqualTo(1L);
    // Pasado el plazo, vuelve a entrar.
    jdbc.sql("UPDATE usuario SET bloqueado_hasta = now() - interval '1 second' WHERE id = :id")
        .param("id", id)
        .update();
    assertThat(intentar(u, CLAVE, ipNueva()).getResponse().getStatus()).isEqualTo(200);
  }

  @Test
  @DisplayName(
      "Hallazgo 142: muchos intentos a la vez sobre un mismo usuario no prueban más de 5 claves")
  void bloqueoConIntentosEnParalelo() throws Exception {
    String usuario = nombreNuevo("paralelo.");
    crear(usuario, "OPERADOR", null, false);
    int cuantos = 24;
    java.util.concurrent.ExecutorService hilos =
        java.util.concurrent.Executors.newFixedThreadPool(cuantos);
    java.util.concurrent.CountDownLatch salida = new java.util.concurrent.CountDownLatch(1);
    try {
      List<java.util.concurrent.Future<Integer>> intentos = new java.util.ArrayList<>();
      for (int i = 0; i < cuantos; i++) {
        String clave = "Adivinanza-numero-" + i;
        String ip = ipNueva(); // cada intento desde otra conexión: no actúa el límite por conexión
        intentos.add(
            hilos.submit(
                () -> {
                  salida.await();
                  return intentar(usuario, clave, ip).getResponse().getStatus();
                }));
      }
      salida.countDown();
      for (java.util.concurrent.Future<Integer> f : intentos) {
        // 401: clave equivocada o usuario ya bloqueado. 429: el servidor atiende pocas
        // comprobaciones de clave a la vez y las demás se rechazan enseguida.
        assertThat(f.get(90, java.util.concurrent.TimeUnit.SECONDS)).isIn(401, 429);
      }
    } finally {
      hilos.shutdownNow();
    }
    // Lo que importa: cuántas claves se llegaron a comparar con la verdadera. Antes del arreglo,
    // los intentos simultáneos leían «todavía no está bloqueado» y se comparaban unas 20.
    long probadas =
        jdbc.sql(
                "SELECT count(*) FROM ingreso_historial WHERE usuario_intentado = :u"
                    + " AND resultado = 'CLAVE_INCORRECTA'")
            .param("u", usuario)
            .query(Long.class)
            .single();
    assertThat(probadas).isBetween(1L, 5L);
    // Y la persona sigue pudiendo entrar con su clave si no llegó a bloquearse (o queda
    // bloqueada si se llegó a 5): el contador nunca pasa del máximo.
    assertThat(
            jdbc.sql("SELECT intentos_fallidos FROM usuario WHERE usuario = :u")
                .param("u", usuario)
                .query(Integer.class)
                .single())
        .isLessThan(5);
  }

  @Test
  @DisplayName("Demasiados fallos desde una misma conexión detienen esa conexión (429)")
  void limitePorConexion() throws Exception {
    String u = nombreNuevo("operador.");
    crear(u, "OPERADOR", null, false);
    String ip = ipNueva();
    for (int i = 0; i < 30; i++) {
      jdbc.sql(
              "INSERT INTO ingreso_historial (usuario_intentado, ip, resultado)"
                  + " VALUES ('x', CAST(:ip AS inet), 'USUARIO_INEXISTENTE')")
          .param("ip", ip)
          .update();
    }
    assertThat(intentar(u, CLAVE, ip).getResponse().getStatus()).isEqualTo(429);
    assertThat(intentar(u, CLAVE, ipNueva()).getResponse().getStatus()).isEqualTo(200);
  }

  @Test
  @DisplayName("Un usuario bloqueado por el administrador pierde su sesión al instante")
  void bloqueadoPierdeLaSesion() throws Exception {
    String admin = nombreNuevo("admin.");
    crear(admin, "ADMIN", null, false);
    String u = nombreNuevo("operador.");
    long id = crear(u, "OPERADOR", null, false);
    Cookie sesionAdmin = entrar(admin, CLAVE);
    Cookie sesionUsuario = entrar(u, CLAVE);
    assertThat(estado(get("/api/v1/sesion/yo"), sesionUsuario)).isEqualTo(200);
    assertThat(estado(post("/api/v1/usuarios/" + id + "/bloquear"), sesionAdmin)).isEqualTo(200);
    assertThat(estado(get("/api/v1/sesion/yo"), sesionUsuario)).isEqualTo(401);
    assertThat(intentar(u, CLAVE, ipNueva()).getResponse().getStatus()).isEqualTo(401);
    assertThat(estado(post("/api/v1/usuarios/" + id + "/desbloquear"), sesionAdmin)).isEqualTo(200);
    assertThat(intentar(u, CLAVE, ipNueva()).getResponse().getStatus()).isEqualTo(200);
  }

  @Test
  @DisplayName(
      "Clave temporal: se entrega una vez, obliga a cambiarla y la anterior deja de servir")
  void claveTemporal() throws Exception {
    String admin = nombreNuevo("admin.");
    crear(admin, "ADMIN", null, false);
    Cookie sesionAdmin = entrar(admin, CLAVE);
    String u = nombreNuevo("supervisor.");
    MvcResult creado =
        mvc.perform(
                post("/api/v1/usuarios")
                    .cookie(sesionAdmin)
                    .with(csrf())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "{\"usuario\":\""
                            + u
                            + "\",\"nombre\":\"Supervisora de Prueba\",\"rol\":\"SUPERVISOR\","
                            + "\"zona\":\"NORTE\"}"))
            .andReturn();
    assertThat(creado.getResponse().getStatus()).isEqualTo(201);
    String temporal = JsonPath.read(cuerpo(creado), "$.claveTemporal");
    assertThat(temporal).hasSize(14);
    // La clave temporal no queda escrita en ninguna parte legible.
    assertThat(
            jdbc.sql("SELECT count(*) FROM bitacora WHERE detalle::text LIKE :c")
                .param("c", "%" + temporal + "%")
                .query(Long.class)
                .single())
        .isZero();

    MvcResult ingreso = intentar(u, temporal, ipNueva());
    assertThat(ingreso.getResponse().getStatus()).isEqualTo(200);
    assertThat(JsonPath.<Boolean>read(cuerpo(ingreso), "$.debeCambiarClave")).isTrue();
    assertThat(JsonPath.<String>read(cuerpo(ingreso), "$.zona")).isEqualTo("NORTE");
    Cookie sesion = cookieDeSesion(ingreso);
    // Con clave temporal no puede usar nada más que su propia sesión.
    MvcResult hora = mvc.perform(get("/api/v1/hora").cookie(sesion)).andReturn();
    assertThat(hora.getResponse().getStatus()).isEqualTo(403);
    assertThat(cuerpo(hora)).contains("CAMBIO_DE_CLAVE");
    assertThat(estado(get("/api/v1/sesion/yo"), sesion)).isEqualTo(200);

    assertThat(cambiarClave(sesion, temporal, "corta")).isEqualTo(400);
    assertThat(cambiarClave(sesion, temporal, "aaaaaaaaaaaaaaaa")).isEqualTo(400);
    assertThat(cambiarClave(sesion, temporal, "Mi" + u + "2026")).isEqualTo(400);
    assertThat(cambiarClave(sesion, "no-es-la-actual", "Nueva-Clave-Larga-2026")).isEqualTo(400);
    assertThat(cambiarClave(sesion, temporal, "Nueva-Clave-Larga-2026")).isEqualTo(200);

    assertThat(estado(get("/api/v1/hora"), sesion)).isEqualTo(200);
    assertThat(intentar(u, temporal, ipNueva()).getResponse().getStatus()).isEqualTo(401);
    assertThat(intentar(u, "Nueva-Clave-Larga-2026", ipNueva()).getResponse().getStatus())
        .isEqualTo(200);
  }

  int cambiarClave(Cookie sesion, String actual, String nueva) throws Exception {
    return mvc.perform(
            post("/api/v1/sesion/clave")
                .cookie(sesion)
                .with(csrf())
                .with(desde(ipNueva()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"actual\":\"" + actual + "\",\"nueva\":\"" + nueva + "\"}"))
        .andReturn()
        .getResponse()
        .getStatus();
  }

  @Test
  @DisplayName(
      "Hallazgo 164: cambiar la clave con la actual equivocada cuenta como intento fallido; a los 5"
          + " seguidos se bloquea y ni la clave correcta sirve hasta que pase el bloqueo")
  void cambiarClaveTieneLimiteDeIntentos() throws Exception {
    String u = nombreNuevo("operador.");
    long id = crear(u, "OPERADOR", null, false);
    Cookie sesion = entrar(u, CLAVE);
    for (int n = 0; n < 5; n++) {
      assertThat(cambiarClave(sesion, "No-Es-La-Actual-" + n, "Nueva-Clave-Larga-2026"))
          .as("intento " + n)
          .isEqualTo(400);
    }
    // Bloqueado: ni con la clave actual correcta se cambia, ni se puede ingresar.
    assertThat(cambiarClave(sesion, CLAVE, "Nueva-Clave-Larga-2026")).isEqualTo(409);
    assertThat(intentar(u, CLAVE, ipNueva()).getResponse().getStatus()).isEqualTo(401);
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM ingreso_historial WHERE usuario_id = :id"
                        + " AND resultado = 'CLAVE_INCORRECTA'")
                .param("id", id)
                .query(Long.class)
                .single())
        .isEqualTo(5);
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM bitacora WHERE accion = 'INGRESO_BLOQUEADO_POR_INTENTOS'"
                        + " AND detalle ->> 'usuario' = :u")
                .param("u", u)
                .query(Long.class)
                .single())
        .isEqualTo(1);
  }

  @Test
  @DisplayName("Una clave temporal vencida ya no sirve")
  void claveTemporalVencida() throws Exception {
    String u = nombreNuevo("operador.");
    long id = crear(u, "OPERADOR", null, true);
    jdbc.sql(
            "UPDATE usuario SET clave_temporal_vence = now() - interval '1 minute'"
                + " WHERE id = :id")
        .param("id", id)
        .update();
    assertThat(intentar(u, CLAVE, ipNueva()).getResponse().getStatus()).isEqualTo(401);
  }

  @Test
  @DisplayName("Solo el administrador gestiona usuarios; la lista nunca trae huellas de claves")
  void soloElAdministradorGestiona() throws Exception {
    String admin = nombreNuevo("admin.");
    crear(admin, "ADMIN", null, false);
    String operador = nombreNuevo("operador.");
    crear(operador, "OPERADOR", null, false);
    String supervisor = nombreNuevo("supervisor.");
    crear(supervisor, "SUPERVISOR", "SUR", false);
    String pantalla = nombreNuevo("pantalla.");
    crear(pantalla, "PANTALLA", null, false);
    for (String u : new String[] {operador, supervisor, pantalla}) {
      Cookie sesion = entrar(u, CLAVE);
      assertThat(estado(get("/api/v1/usuarios"), sesion)).as(u).isEqualTo(403);
      assertThat(estado(post("/api/v1/usuarios/1/bloquear"), sesion)).as(u).isEqualTo(403);
    }
    MvcResult lista = mvc.perform(get("/api/v1/usuarios").cookie(entrar(admin, CLAVE))).andReturn();
    assertThat(lista.getResponse().getStatus()).isEqualTo(200);
    assertThat(cuerpo(lista)).contains(operador).doesNotContain("argon2").doesNotContain("hash");
    // Sin sesión, ni siquiera se sabe que la ruta existe.
    assertThat(mvc.perform(get("/api/v1/usuarios")).andReturn().getResponse().getStatus())
        .isEqualTo(401);
  }

  @Test
  @DisplayName("Reglas de usuarios: supervisor con zona, sin duplicados, sin dejarse fuera")
  void reglasDeUsuarios() throws Exception {
    String admin = nombreNuevo("admin.");
    long idAdmin = crear(admin, "ADMIN", null, false);
    Cookie sesion = entrar(admin, CLAVE);
    String u = nombreNuevo("nuevo.");
    assertThat(crearPorApi(sesion, u, "SUPERVISOR", null)).isEqualTo(400);
    assertThat(crearPorApi(sesion, u, "AGENTE", null)).isEqualTo(400);
    assertThat(crearPorApi(sesion, "Con Espacios", "OPERADOR", null)).isEqualTo(400);
    assertThat(crearPorApi(sesion, u, "OPERADOR", null)).isEqualTo(201);
    assertThat(crearPorApi(sesion, u, "OPERADOR", null)).isEqualTo(409);
    assertThat(estado(post("/api/v1/usuarios/" + idAdmin + "/bloquear"), sesion)).isEqualTo(409);
    assertThat(estado(post("/api/v1/usuarios/" + idAdmin + "/baja"), sesion)).isEqualTo(409);
    assertThat(estado(post("/api/v1/usuarios/999999/bloquear"), sesion)).isEqualTo(404);

    long id =
        jdbc.sql("SELECT id FROM usuario WHERE usuario = :u")
            .param("u", u)
            .query(Long.class)
            .single();
    int cambio =
        mvc.perform(
                put("/api/v1/usuarios/" + id + "/rol")
                    .cookie(sesion)
                    .with(csrf())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"rol\":\"SUPERVISOR\",\"zona\":\"ESTE\"}"))
            .andReturn()
            .getResponse()
            .getStatus();
    assertThat(cambio).isEqualTo(200);
    assertThat(estado(post("/api/v1/usuarios/" + id + "/baja"), sesion)).isEqualTo(200);
    // Hallazgo 165: la baja es definitiva; bloquear y desbloquear no le devuelven el acceso.
    assertThat(estado(post("/api/v1/usuarios/" + id + "/bloquear"), sesion)).isEqualTo(409);
    assertThat(estado(post("/api/v1/usuarios/" + id + "/desbloquear"), sesion)).isEqualTo(409);
    assertThat(
            jdbc.sql("SELECT estado FROM usuario WHERE id = :id")
                .param("id", id)
                .query(String.class)
                .single())
        .isEqualTo("BAJA");
    assertThat(
            jdbc.sql(
                    "SELECT string_agg(accion, ',' ORDER BY id) FROM bitacora"
                        + " WHERE detalle ->> 'usuario' = :u")
                .param("u", u)
                .query(String.class)
                .single())
        .isEqualTo("USUARIO_CREADO,USUARIO_ROL_CAMBIADO,USUARIO_BAJA");
  }

  int crearPorApi(Cookie sesion, String usuario, String rol, String zona) throws Exception {
    String z = zona == null ? "null" : "\"" + zona + "\"";
    return mvc.perform(
            post("/api/v1/usuarios")
                .cookie(sesion)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"usuario\":\""
                        + usuario
                        + "\",\"nombre\":\"Persona Nueva\",\"rol\":\""
                        + rol
                        + "\",\"zona\":"
                        + z
                        + "}"))
        .andReturn()
        .getResponse()
        .getStatus();
  }

  @Test
  @DisplayName("Salir cierra la sesión; como máximo 3 sesiones por persona")
  void salirYTopeDeSesiones() throws Exception {
    String u = nombreNuevo("operador.");
    crear(u, "OPERADOR", null, false);
    Cookie primera = entrar(u, CLAVE);
    Cookie segunda = entrar(u, CLAVE);
    Cookie tercera = entrar(u, CLAVE);
    Cookie cuarta = entrar(u, CLAVE);
    assertThat(estado(get("/api/v1/sesion/yo"), primera)).isEqualTo(401);
    assertThat(estado(get("/api/v1/sesion/yo"), segunda)).isEqualTo(200);
    assertThat(estado(get("/api/v1/sesion/yo"), tercera)).isEqualTo(200);
    assertThat(estado(get("/api/v1/sesion/yo"), cuarta)).isEqualTo(200);
    assertThat(estado(post("/api/v1/sesion/salir"), cuarta)).isEqualTo(200);
    assertThat(estado(get("/api/v1/sesion/yo"), cuarta)).isEqualTo(401);
  }

  @Test
  @DisplayName("Sin la ficha contra falsificación de peticiones, no se puede ni intentar entrar")
  void sinFichaNoEntra() throws Exception {
    int sinFicha =
        mvc.perform(
                post("/api/v1/sesion/ingresar")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"usuario\":\"x\",\"clave\":\"y\"}"))
            .andReturn()
            .getResponse()
            .getStatus();
    assertThat(sinFicha).isEqualTo(403);
    MvcResult ficha = mvc.perform(get("/api/v1/sesion/csrf")).andReturn();
    assertThat(ficha.getResponse().getStatus()).isEqualTo(200);
    assertThat(JsonPath.<String>read(cuerpo(ficha), "$.cabecera")).isEqualTo("X-XSRF-TOKEN");
  }

  @Test
  @DisplayName("Sin sesión, el navegador va a la pantalla de ingreso; la pantalla es pública")
  void pantallaDeIngreso() throws Exception {
    MvcResult raiz = mvc.perform(get("/").accept(MediaType.TEXT_HTML)).andReturn();
    assertThat(raiz.getResponse().getStatus()).isEqualTo(302);
    assertThat(raiz.getResponse().getRedirectedUrl()).isEqualTo("/ingreso.html");
    MvcResult pagina = mvc.perform(get("/ingreso.html")).andReturn();
    assertThat(pagina.getResponse().getStatus()).isEqualTo(200);
    assertThat(cuerpo(pagina)).contains("<form").doesNotContain("<script>");
    for (String ruta : new String[] {"/js/ingreso.js", "/js/comun.js", "/css/cecom.css"}) {
      assertThat(mvc.perform(get(ruta)).andReturn().getResponse().getStatus())
          .as(ruta)
          .isEqualTo(200);
    }
    // El resto de la consola no se entrega sin sesión.
    assertThat(mvc.perform(get("/js/consola.js")).andReturn().getResponse().getStatus())
        .isEqualTo(401);
  }
}
