package pe.sisol.cecom.integracion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.sql.Types;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.app.AppRepositorio;
import pe.sisol.cecom.app.ServicioAppIngreso;
import pe.sisol.cecom.app.ServicioAppSesion;
import pe.sisol.cecom.registro.Bitacora;

/**
 * Fase F2.1: ingreso del agente a la app, con el sistema completo y un PostgreSQL REAL. El
 * administrador genera el código en la consola; la «app» de estas pruebas son peticiones a las
 * rutas del celular, sin cookies. Usa agentes ficticios propios (DNI 4920…).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AppIngresoIT extends ConBaseDeDatos {

  static final String CLAVE = "Clave-De-Prueba-88";
  static final String FORMA_DEL_CODIGO = "^[A-HJKMNP-Z2-9]{4}-[A-HJKMNP-Z2-9]{4}$";
  static final String CELULAR =
      "{\"modelo\":\"Redmi Note 12\",\"android\":\"13\",\"app\":\"0.1.0\"}";
  static final AtomicInteger SERIE = new AtomicInteger(1300);

  @Autowired MockMvc mvc;
  @Autowired JdbcClient jdbc;
  @Autowired PasswordEncoder codificador;
  @Autowired ServicioAppIngreso ingreso;
  @Autowired AppRepositorio repositorio;
  @Autowired Bitacora bitacora;
  @Autowired ServicioAppSesion sesiones;

  Cookie sesion(String rol, String zona) throws Exception {
    String usuario = rol.toLowerCase(Locale.ROOT) + ".a" + SERIE.incrementAndGet();
    jdbc.sql(
            "INSERT INTO usuario (usuario, nombre, rol_id, zona_id, hash_clave, debe_cambiar_clave)"
                + " VALUES (:u, 'Persona de Prueba', (SELECT id FROM rol WHERE codigo = :r),"
                + " (SELECT id FROM zona WHERE codigo = :z), :h, false)")
        .param("u", usuario)
        .param("r", rol)
        .param("z", zona, Types.VARCHAR)
        .param("h", codificador.encode(CLAVE))
        .update();
    String ip = "10.19." + (SERIE.incrementAndGet() % 250) + "." + (SERIE.incrementAndGet() % 250);
    MvcResult r =
        mvc.perform(
                post("/api/v1/sesion/ingresar")
                    .with(csrf())
                    .with(
                        pedido -> {
                          pedido.setRemoteAddr(ip);
                          return pedido;
                        })
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"usuario\":\"" + usuario + "\",\"clave\":\"" + CLAVE + "\"}"))
            .andReturn();
    assertThat(r.getResponse().getStatus()).as("ingreso de " + usuario).isEqualTo(200);
    for (Cookie c : r.getResponse().getCookies()) {
      if (!c.getName().contains("XSRF")) {
        return c;
      }
    }
    throw new AssertionError("Sin cookie de sesión");
  }

  record Respuesta(int estado, String cuerpo) {
    <T> T json(String ruta) {
      return JsonPath.read(cuerpo, ruta);
    }
  }

  private Respuesta ejecutar(MockHttpServletRequestBuilder pedido) throws Exception {
    MvcResult r = mvc.perform(pedido).andReturn();
    return new Respuesta(
        r.getResponse().getStatus(), r.getResponse().getContentAsString(StandardCharsets.UTF_8));
  }

  /** Petición de la consola (con cookie de sesión y ficha contra falsificación). */
  Respuesta enviar(Cookie c, String ruta, String json) throws Exception {
    MockHttpServletRequestBuilder p = post(ruta).cookie(c).with(csrf());
    if (json != null) {
      p = p.contentType(MediaType.APPLICATION_JSON).content(json);
    }
    return ejecutar(p);
  }

  Respuesta leer(Cookie c, String ruta) throws Exception {
    return ejecutar(get(ruta).cookie(c));
  }

  /** Petición de la app: sin cookies ni ficha; solo el secreto del celular, si lo tiene. */
  Respuesta app(String metodo, String ruta, String secreto, String json, String ip)
      throws Exception {
    MockHttpServletRequestBuilder p = "GET".equals(metodo) ? get(ruta) : post(ruta);
    if (secreto != null) {
      p = p.header("Authorization", "Bearer " + secreto);
    }
    if (json != null) {
      p = p.contentType(MediaType.APPLICATION_JSON).content(json);
    }
    return ejecutar(
        p.with(
            pedido -> {
              pedido.setRemoteAddr(ip);
              return pedido;
            }));
  }

  Respuesta activar(String dni, String codigo, String ip) throws Exception {
    return app(
        "POST",
        "/api/app/v1/activar",
        null,
        "{\"dni\":\"" + dni + "\",\"codigo\":\"" + codigo + "\",\"celular\":" + CELULAR + "}",
        ip);
  }

  long agente(String dni, String nombres, String apellidos) {
    return jdbc.sql(
            "INSERT INTO agente (dni, nombres, apellidos, zona_id) VALUES (:d, :n, :a, 1)"
                + " RETURNING id")
        .param("d", dni)
        .param("n", nombres)
        .param("a", apellidos)
        .query(Long.class)
        .single();
  }

  String codigoPara(Cookie admin, long agenteId) throws Exception {
    Respuesta r = enviar(admin, "/api/v1/personal/agentes/" + agenteId + "/app/codigo", null);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    String codigo = r.json("$.codigo");
    assertThat(codigo).matches(FORMA_DEL_CODIGO);
    return codigo;
  }

  String estadoEnConsola(Cookie admin, long agenteId, String campo) throws Exception {
    Respuesta r = leer(admin, "/api/v1/personal/app");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    List<String> v = r.json("$[?(@.agenteId == " + agenteId + ")]." + campo);
    assertThat(v).as("agente " + agenteId + " en la lista").hasSize(1);
    return v.get(0);
  }

  int contar(String sql, long id) {
    return jdbc.sql(sql).param("a", id).query(Integer.class).single();
  }

  int enBitacora(String accion, String apellidos) {
    return jdbc.sql(
            "SELECT count(*) FROM bitacora WHERE accion = :x AND detalle ->> 'agente' LIKE :n")
        .param("x", accion)
        .param("n", apellidos + ",%")
        .query(Integer.class)
        .single();
  }

  /** Otro código con la misma forma, que con seguridad no es el verdadero. */
  static String otroCodigo(String verdadero) {
    char primera = verdadero.charAt(0) == 'A' ? 'B' : 'A';
    return primera + verdadero.substring(1);
  }

  @Test
  @DisplayName(
      "Consola: solo el administrador genera el código y bloquea la app; el código se muestra una"
          + " vez y no queda legible en la base ni en la bitácora")
  void consola() throws Exception {
    long id = agente("49200001", "Marta", "Consola Uno");
    Cookie admin = sesion("ADMIN", null);
    String rutaCodigo = "/api/v1/personal/agentes/" + id + "/app/codigo";
    String rutaBloqueo = "/api/v1/personal/agentes/" + id + "/app/bloquear";
    String motivo = "{\"motivo\":\"Prueba automática: celular perdido\"}";

    // Solo el administrador (permiso de personal).
    for (Cookie otro :
        List.of(
            sesion("OPERADOR", null), sesion("SUPERVISOR", "NORTE"), sesion("PANTALLA", null))) {
      assertThat(leer(otro, "/api/v1/personal/app").estado()).isEqualTo(403);
      assertThat(enviar(otro, rutaCodigo, null).estado()).isEqualTo(403);
      assertThat(enviar(otro, rutaBloqueo, motivo).estado()).isEqualTo(403);
    }
    assertThat(mvc.perform(get("/api/v1/personal/app")).andReturn().getResponse().getStatus())
        .isEqualTo(401);
    assertThat(estadoEnConsola(admin, id, "estado")).isEqualTo("SIN_ACTIVAR");

    // Generar: código con la forma esperada, vigencia de 24 horas.
    Respuesta r = enviar(admin, rutaCodigo, null);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    String primero = r.json("$.codigo");
    assertThat(primero).matches(FORMA_DEL_CODIGO);
    assertThat(r.<Integer>json("$.vigenciaMin")).isEqualTo(1440);
    assertThat(r.<String>json("$.agente")).isEqualTo("Consola Uno, Marta");
    assertThat(r.cuerpo()).doesNotContain("49200001");
    assertThat(estadoEnConsola(admin, id, "estado")).isEqualTo("CODIGO");

    // Ni la base ni la bitácora guardan el código legible.
    String sinGuion = primero.replace("-", "");
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM bitacora WHERE detalle::text LIKE :a"
                        + " OR detalle::text LIKE :b")
                .param("a", "%" + primero + "%")
                .param("b", "%" + sinGuion + "%")
                .query(Integer.class)
                .single())
        .isZero();
    assertThat(
            contar(
                "SELECT count(*) FROM app_activacion WHERE agente_id = :a"
                    + " AND huella_codigo LIKE '$argon2id$%'",
                id))
        .isEqualTo(1);
    assertThat(enBitacora("APP_CODIGO_GENERADO", "Consola Uno")).isEqualTo(1);

    // Un código nuevo anula el anterior: el primero ya no sirve.
    String segundo = codigoPara(admin, id);
    assertThat(segundo).isNotEqualTo(primero);
    assertThat(
            contar(
                "SELECT count(*) FROM app_activacion WHERE agente_id = :a"
                    + " AND anulado_motivo = 'NUEVO_CODIGO'",
                id))
        .isEqualTo(1);
    assertThat(activar("49200001", primero, "10.19.201.1").estado()).isEqualTo(401);

    // Bloquear: con motivo; anula el código pendiente; no hay nada que bloquear dos veces.
    assertThat(enviar(admin, rutaBloqueo, "{\"motivo\":\"corto\"}").estado()).isEqualTo(400);
    Respuesta b = enviar(admin, rutaBloqueo, motivo);
    assertThat(b.estado()).as(b.cuerpo()).isEqualTo(200);
    assertThat(activar("49200001", segundo, "10.19.201.1").estado()).isEqualTo(401);
    assertThat(enviar(admin, rutaBloqueo, motivo).estado()).isEqualTo(409);
    assertThat(enBitacora("APP_BLOQUEADA", "Consola Uno")).isEqualTo(1);
    assertThat(estadoEnConsola(admin, id, "estado")).isEqualTo("SIN_ACTIVAR");

    // Un agente que no existe.
    assertThat(enviar(admin, "/api/v1/personal/agentes/99999999/app/codigo", null).estado())
        .isEqualTo(404);
  }

  /** El estado de la app de un agente como lo daría el servidor a esa hora de su reloj. */
  ServicioAppIngreso.EstadoApp estadoALas(long agenteId, Instant hora) {
    long admin =
        jdbc.sql(
                "SELECT max(u.id) FROM usuario u JOIN rol r ON r.id = u.rol_id WHERE r.codigo = 'ADMIN'")
            .query(Long.class)
            .single();
    UsuarioActual quien =
        new UsuarioActual(
            admin,
            "admin",
            "Persona de Prueba",
            "ADMIN",
            null,
            null,
            false,
            Set.of("PERSONAL_GESTIONAR"));
    return new ServicioAppIngreso(
            repositorio, codificador, bitacora, Clock.fixed(hora, ZoneOffset.UTC))
        .estados(quien).stream().filter(e -> e.agenteId() == agenteId).findFirst().orElseThrow();
  }

  @Test
  @DisplayName(
      "Hallazgo 296: un código que venció sin usarse se ve como vencido, con su fecha, y no como"
          + " «sin activar»; al generar otro vuelve a estar pendiente")
  void codigoVencido() throws Exception {
    long id = agente("49200006", "Julia", "Vencido Seis");
    Cookie admin = sesion("ADMIN", null);
    Instant ahora = Instant.now();
    Instant manana = ahora.plus(Duration.ofMinutes(1441));

    // Nunca tuvo código: «sin activar», hoy y mañana.
    assertThat(estadoALas(id, manana).estado()).isEqualTo("SIN_ACTIVAR");
    assertThat(estadoALas(id, manana).codigoVencido()).isNull();

    String codigo = codigoPara(admin, id);
    ServicioAppIngreso.EstadoApp e = estadoALas(id, ahora);
    assertThat(e.estado()).isEqualTo("CODIGO");
    assertThat(e.codigoVence()).isNotNull();
    assertThat(e.codigoVencido()).isNull();

    // Pasadas las 24 horas sin usarlo: vencido, con su fecha. Ya no cuenta como pendiente.
    e = estadoALas(id, manana);
    assertThat(e.estado()).isEqualTo("CODIGO_VENCIDO");
    assertThat(e.codigoVencido())
        .isEqualTo(
            jdbc.sql(
                    "SELECT to_char(vence_en AT TIME ZONE 'America/Lima', 'DD/MM \"a las\" HH24:MI')"
                        + " FROM app_activacion WHERE agente_id = :a")
                .param("a", id)
                .query(String.class)
                .single());
    assertThat(e.codigoVence()).isNull();
    assertThat(e.toString()).doesNotContain(codigo).doesNotContain(codigo.replace("-", ""));

    // Con la app activa, el código vencido para otro celular no se anuncia como pendiente.
    assertThat(activar("49200006", codigo, "10.19.206.1").estado()).isEqualTo(200);
    codigoPara(admin, id);
    assertThat(estadoALas(id, ahora).codigoVence()).isNotNull();
    e = estadoALas(id, manana);
    assertThat(e.estado()).isEqualTo("ACTIVA");
    assertThat(e.codigoVence()).isNull();
    assertThat(e.codigoVencido()).isNull();
  }

  @Test
  @DisplayName(
      "D252: un agente con carnet de extranjería activa la app con el número de su carnet y su"
          + " código")
  void activarConCarnetDeExtranjeria() throws Exception {
    long id =
        jdbc.sql(
                "INSERT INTO agente (documento, dni, nombres, apellidos, zona_id) VALUES ('CE',"
                    + " '004920077', 'Yusmary', 'Carnet Uno', 1) RETURNING id")
            .query(Long.class)
            .single();
    Cookie admin = sesion("ADMIN", null);
    String ip = "10.19.207.1";
    String codigo = codigoPara(admin, id);
    // Con otro número, o con los ocho primeros números de su carnet, no entra.
    assertThat(activar("004920078", codigo, ip).estado()).isEqualTo(401);
    assertThat(activar("00492007", codigo, ip).estado()).isEqualTo(401);
    Respuesta ok = activar(" 004920077 ", codigo, ip);
    assertThat(ok.estado()).as(ok.cuerpo()).isEqualTo(200);
    assertThat(ok.<String>json("$.secreto")).hasSize(43);
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM app_dispositivo WHERE agente_id = :a AND revocado_en"
                        + " IS NULL")
                .param("a", id)
                .query(Integer.class)
                .single())
        .isEqualTo(1);
  }

  @Test
  @DisplayName(
      "App: activar con DNI y código registra el celular; el secreto abre solo las rutas del"
          + " celular; aviso de ubicación; otro celular bloquea el anterior; bloquear y salir")
  void activacionYSesion() throws Exception {
    long id = agente("49200002", "Pedro", "Celular Dos");
    Cookie admin = sesion("ADMIN", null);
    String ip = "10.19.202.1";
    // Un turno suyo, lejos en el futuro, para ver «tu próximo turno».
    jdbc.sql(
            """
            INSERT INTO asignacion (agente_id, tipo, sede_id, zona_id, fecha_operativa, turno,
                                    inicio, fin, creado_por)
            SELECT :a, 'TITULAR', s.id, s.zona_id, DATE '2032-05-10', 'DIURNO',
                   TIMESTAMPTZ '2032-05-10 12:00:00+00', TIMESTAMPTZ '2032-05-11 00:00:00+00',
                   (SELECT min(id) FROM usuario WHERE rol_id = 1 AND estado = 'ACTIVO')
              FROM sede s WHERE s.codigo = 'S05'
            """)
        .param("a", id)
        .update();
    String codigo = codigoPara(admin, id);

    // Rechazos: siempre la misma respuesta, exista o no el DNI.
    Respuesta malCodigo = activar("49200002", otroCodigo(codigo.replace("-", "")), ip);
    Respuesta sinAgente = activar("49299999", codigo, ip);
    Respuesta malEscrito = activar("abc", "123", ip);
    for (Respuesta x : List.of(malCodigo, sinAgente, malEscrito)) {
      assertThat(x.estado()).isEqualTo(401);
      assertThat(x.<String>json("$.codigo")).isEqualTo("ACTIVACION_RECHAZADA");
      assertThat(x.<String>json("$.mensaje")).isEqualTo(ServicioAppIngreso.MENSAJE_RECHAZO);
    }
    assertThat(malCodigo.cuerpo()).isEqualTo(sinAgente.cuerpo()).isEqualTo(malEscrito.cuerpo());

    // Activar: el agente lo escribe en minúsculas y con espacios; vale igual.
    Respuesta ok = activar("49200002", " " + codigo.toLowerCase(Locale.ROOT).replace("-", " "), ip);
    assertThat(ok.estado()).as(ok.cuerpo()).isEqualTo(200);
    String secreto = ok.json("$.secreto");
    assertThat(secreto).matches("^[A-Za-z0-9_-]{43}$");
    assertThat(ok.<String>json("$.nombres")).isEqualTo("Pedro");
    assertThat(ok.cuerpo()).doesNotContain("49200002");
    assertThat(enBitacora("APP_ACTIVADA", "Celular Dos")).isEqualTo(1);
    // El código sirve una sola vez.
    assertThat(activar("49200002", codigo, ip).estado()).isEqualTo(401);
    // La base guarda la huella (32 bytes), y la bitácora no lleva el secreto.
    assertThat(
            contar(
                "SELECT count(*) FROM app_dispositivo WHERE agente_id = :a"
                    + " AND octet_length(huella) = 32 AND revocado_en IS NULL",
                id))
        .isEqualTo(1);
    assertThat(
            jdbc.sql("SELECT count(*) FROM bitacora WHERE detalle::text LIKE :s")
                .param("s", "%" + secreto + "%")
                .query(Integer.class)
                .single())
        .isZero();

    // Inicio: solo con el secreto de un celular registrado.
    String rutaInicio = "/api/app/v1/inicio";
    Respuesta sinNada = app("GET", rutaInicio, null, null, ip);
    assertThat(sinNada.estado()).isEqualTo(401);
    assertThat(sinNada.<String>json("$.codigo")).isEqualTo("SIN_REGISTRO");
    assertThat(app("GET", rutaInicio, "x".repeat(43), null, ip).estado()).isEqualTo(401);
    assertThat(app("GET", rutaInicio, "demasiado-corto", null, ip).estado()).isEqualTo(401);
    Respuesta inicio = app("GET", rutaInicio, secreto, null, ip);
    assertThat(inicio.estado()).as(inicio.cuerpo()).isEqualTo(200);
    assertThat(inicio.<String>json("$.agente.apellidos")).isEqualTo("Celular Dos");
    assertThat(inicio.<String>json("$.aviso.version")).isEqualTo("0.1");
    assertThat(inicio.<Boolean>json("$.aviso.borrador")).isTrue();
    assertThat(inicio.<String>json("$.aviso.respuesta")).isEqualTo("PENDIENTE");
    assertThat(inicio.<String>json("$.turno.estado")).isEqualTo("PROXIMO");
    assertThat(inicio.<String>json("$.turno.fecha")).isEqualTo("2032-05-10");
    assertThat(inicio.<String>json("$.turno.inicio")).isEqualTo("2032-05-10T12:00:00Z");
    assertThat(inicio.<String>json("$.turno.sede")).isNotBlank();
    assertThat(inicio.<Integer>json("$.parametros.versionMinima")).isEqualTo(1);
    assertThat(inicio.cuerpo()).doesNotContain("49200002").doesNotContain(secreto);
    assertThat(app("GET", "/api/app/v1/version", null, null, ip).estado()).isEqualTo(200);

    // Separación: el secreto del celular no abre la consola, ni la consola abre la app.
    assertThat(app("GET", "/api/v1/tablero", secreto, null, ip).estado()).isEqualTo(401);
    assertThat(app("GET", "/api/v1/personal/app", secreto, null, ip).estado()).isEqualTo(401);
    assertThat(leer(admin, rutaInicio).estado()).isEqualTo(401);
    assertThat(enviar(admin, "/api/app/v1/salir", null).estado()).isEqualTo(401);

    // Aviso de ubicación: cada respuesta se guarda; vale la última.
    String rutaAviso = "/api/app/v1/consentimiento";
    Respuesta viejo =
        app("POST", rutaAviso, secreto, "{\"version\":\"9.9\",\"aceptado\":true}", ip);
    assertThat(viejo.estado()).isEqualTo(409);
    assertThat(viejo.<String>json("$.codigo")).isEqualTo("AVISO_DESACTUALIZADO");
    assertThat(app("POST", rutaAviso, secreto, "{\"version\":\"0.1\"}", ip).estado())
        .isEqualTo(400);
    assertThat(app("POST", rutaAviso, null, "{\"version\":\"0.1\",\"aceptado\":true}", ip).estado())
        .isEqualTo(401);
    Respuesta no = app("POST", rutaAviso, secreto, "{\"version\":\"0.1\",\"aceptado\":false}", ip);
    assertThat(no.estado()).as(no.cuerpo()).isEqualTo(200);
    assertThat(no.<String>json("$.respuesta")).isEqualTo("NO_ACEPTO");
    Respuesta si = app("POST", rutaAviso, secreto, "{\"version\":\"0.1\",\"aceptado\":true}", ip);
    assertThat(si.<String>json("$.respuesta")).isEqualTo("ACEPTO");
    assertThat(si.<String>json("$.respondido")).isNotBlank();
    assertThat(
            contar(
                "SELECT count(*) FROM consentimiento WHERE agente_id = :a AND canal = 'APP'", id))
        .isEqualTo(2);
    assertThat(enBitacora("APP_AVISO_UBICACION", "Celular Dos")).isEqualTo(2);
    assertThat(app("GET", rutaInicio, secreto, null, ip).<String>json("$.aviso.respuesta"))
        .isEqualTo("ACEPTO");

    // La consola lo ve activo, con su celular y su respuesta.
    assertThat(estadoEnConsola(admin, id, "estado")).isEqualTo("ACTIVA");
    assertThat(estadoEnConsola(admin, id, "celular")).isEqualTo("Redmi Note 12 · Android 13");
    assertThat(estadoEnConsola(admin, id, "aviso")).isEqualTo("ACEPTO");

    // Otro celular: el anterior sigue hasta que el nuevo se activa; entonces queda bloqueado.
    String codigoNuevo = codigoPara(admin, id);
    assertThat(app("GET", rutaInicio, secreto, null, ip).estado()).isEqualTo(200);
    Respuesta otro = activar("49200002", codigoNuevo, ip);
    assertThat(otro.estado()).as(otro.cuerpo()).isEqualTo(200);
    String secretoNuevo = otro.json("$.secreto");
    assertThat(secretoNuevo).isNotEqualTo(secreto);
    Respuesta anterior = app("GET", rutaInicio, secreto, null, ip);
    assertThat(anterior.estado()).isEqualTo(401);
    assertThat(anterior.<String>json("$.codigo")).isEqualTo("CELULAR_BLOQUEADO");
    assertThat(app("GET", rutaInicio, secretoNuevo, null, ip).estado()).isEqualTo(200);
    assertThat(
            contar(
                "SELECT count(*) FROM app_dispositivo WHERE agente_id = :a"
                    + " AND revocado_motivo = 'NUEVO_CELULAR'",
                id))
        .isEqualTo(1);

    // Bloqueo desde la consola: surte efecto en la siguiente petición.
    Respuesta b =
        enviar(
            admin,
            "/api/v1/personal/agentes/" + id + "/app/bloquear",
            "{\"motivo\":\"Prueba automática: celular perdido\"}");
    assertThat(b.estado()).as(b.cuerpo()).isEqualTo(200);
    assertThat(app("GET", rutaInicio, secretoNuevo, null, ip).<String>json("$.codigo"))
        .isEqualTo("CELULAR_BLOQUEADO");
    assertThat(estadoEnConsola(admin, id, "estado")).isEqualTo("BLOQUEADA");
    assertThat(estadoEnConsola(admin, id, "bloqueo")).startsWith("Bloqueada por el administrador");

    // Salir: el propio agente quita su cuenta del celular.
    Respuesta tercera = activar("49200002", codigoPara(admin, id), ip);
    String secretoTres = tercera.json("$.secreto");
    assertThat(app("POST", "/api/app/v1/salir", secretoTres, null, ip).estado()).isEqualTo(200);
    assertThat(app("GET", rutaInicio, secretoTres, null, ip).estado()).isEqualTo(401);
    assertThat(enBitacora("APP_SALIDA", "Celular Dos")).isEqualTo(1);
  }

  @Test
  @DisplayName(
      "Límites: cinco intentos anulan el código; el código vence; el celular vence por"
          + " inactividad; la baja del agente cierra su app; tope de intentos por conexión")
  void limites() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    long id = agente("49200003", "Rosa", "Limite Tres");
    String ip = "10.19.203.1";

    // Cinco intentos fallidos: el código se anula y el correcto ya no sirve.
    String codigo = codigoPara(admin, id);
    String malo = otroCodigo(codigo.replace("-", ""));
    for (int i = 0; i < 5; i++) {
      assertThat(activar("49200003", malo, ip).estado()).isEqualTo(401);
    }
    assertThat(
            contar(
                "SELECT count(*) FROM app_activacion WHERE agente_id = :a"
                    + " AND anulado_motivo = 'INTENTOS' AND intentos = 5",
                id))
        .isEqualTo(1);
    assertThat(enBitacora("APP_CODIGO_ANULADO", "Limite Tres")).isEqualTo(1);
    assertThat(activar("49200003", codigo, ip).estado()).isEqualTo(401);

    // Vencimiento: pasadas las 24 horas el código no sirve; dentro del plazo, sí.
    String vigente = codigoPara(admin, id);
    Instant ahora = Instant.now();
    assertThat(
            ingreso
                .activar(
                    "49200003",
                    vigente,
                    "Moto G",
                    "14",
                    "0.1.0",
                    ip,
                    ahora.plus(Duration.ofMinutes(1441)))
                .exito())
        .isFalse();
    ServicioAppIngreso.Activacion a =
        ingreso.activar("49200003", vigente, "Moto G", "14", "0.1.0", ip, ahora);
    assertThat(a.exito()).isTrue();

    // Inactividad: a los 59 días sigue registrado; pasados los 60, no (y queda así).
    assertThat(sesiones.reconocer(a.secreto(), ahora.plus(Duration.ofDays(59))).estado())
        .isEqualTo(ServicioAppSesion.Estado.VIGENTE);
    assertThat(sesiones.reconocer(a.secreto(), ahora.plus(Duration.ofDays(61))).estado())
        .isEqualTo(ServicioAppSesion.Estado.REVOCADO);
    assertThat(sesiones.reconocer(a.secreto(), ahora).estado())
        .isEqualTo(ServicioAppSesion.Estado.REVOCADO);
    assertThat(
            contar(
                "SELECT count(*) FROM app_dispositivo WHERE agente_id = :a"
                    + " AND revocado_motivo = 'INACTIVIDAD'",
                id))
        .isEqualTo(1);
    assertThat(enBitacora("APP_CELULAR_VENCIDO", "Limite Tres")).isEqualTo(1);

    // Baja del agente: su celular deja de estar registrado en la misma operación.
    long baja = agente("49200004", "Luis", "Baja Cuatro");
    Respuesta ok = activar("49200004", codigoPara(admin, baja), ip);
    String secreto = ok.json("$.secreto");
    String pendiente = codigoPara(admin, baja);
    assertThat(app("GET", "/api/app/v1/inicio", secreto, null, ip).estado()).isEqualTo(200);
    Respuesta b =
        enviar(
            admin,
            "/api/v1/personal/agentes/" + baja + "/baja",
            "{\"motivo\":\"Prueba automática de la baja de un agente\"}");
    assertThat(b.estado()).as(b.cuerpo()).isEqualTo(200);
    assertThat(app("GET", "/api/app/v1/inicio", secreto, null, ip).<String>json("$.codigo"))
        .isEqualTo("CELULAR_BLOQUEADO");
    assertThat(
            contar(
                "SELECT count(*) FROM app_dispositivo WHERE agente_id = :a"
                    + " AND revocado_motivo = 'BAJA'",
                baja))
        .isEqualTo(1);
    assertThat(
            contar(
                "SELECT count(*) FROM app_activacion WHERE agente_id = :a"
                    + " AND anulado_motivo = 'BAJA'",
                baja))
        .isEqualTo(1);
    assertThat(activar("49200004", pendiente, ip).estado()).isEqualTo(401);
    assertThat(enviar(admin, "/api/v1/personal/agentes/" + baja + "/app/codigo", null).estado())
        .isEqualTo(404);

    // Tope por conexión: tras 30 fallos en 10 minutos, esa conexión espera (aunque acierte).
    String ipAbusiva = "10.19.203.77";
    for (int i = 0; i < 30; i++) {
      assertThat(activar("49299998", "AAAAAAAA", ipAbusiva).estado()).isEqualTo(401);
    }
    long otroAgente = agente("49200005", "Ana", "Tope Cinco");
    Respuesta frenada = activar("49200005", codigoPara(admin, otroAgente), ipAbusiva);
    assertThat(frenada.estado()).isEqualTo(429);
    assertThat(frenada.<String>json("$.codigo")).isEqualTo("DEMASIADOS_INTENTOS");
  }
}
