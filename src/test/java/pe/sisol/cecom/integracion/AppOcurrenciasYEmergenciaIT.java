package pe.sisol.cecom.integracion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;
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
import pe.sisol.cecom.app.AgenteActual;
import pe.sisol.cecom.app.ServicioAppEmergencia;
import pe.sisol.cecom.dominio.Turnos;

/**
 * Fase F2.4: la ocurrencia con fotos y la emergencia desde la app, con el sistema completo y un
 * PostgreSQL REAL. Las rutas se prueban con la hora real; lo que depende del turno, en un día que
 * ninguna otra prueba usa (03/06/2031).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AppOcurrenciasYEmergenciaIT extends ConBaseDeDatos {

  static final String CLAVE = "Clave-De-Prueba-88";
  static final String CELULAR =
      "{\"modelo\":\"Redmi Note 12\",\"android\":\"13\",\"app\":\"0.4.0\"}";
  static final AtomicInteger SERIE = new AtomicInteger(2700);
  static final LocalDate DIA = LocalDate.of(2031, 6, 3);

  @Autowired MockMvc mvc;
  @Autowired JdbcClient jdbc;
  @Autowired PasswordEncoder codificador;
  @Autowired Turnos turnos;
  @Autowired ServicioAppEmergencia appEmergencia;

  // ---------------------------------------------------------------- ayudas

  record Respuesta(int estado, String cuerpo) {
    <T> T json(String ruta) {
      return JsonPath.read(cuerpo, ruta);
    }
  }

  static OffsetDateTime utc(Instant i) {
    return OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
  }

  static Instant a(String hora) {
    return DIA.atTime(LocalTime.parse(hora)).atZone(Turnos.LIMA).toInstant();
  }

  private Respuesta ejecutar(MockHttpServletRequestBuilder pedido) throws Exception {
    MvcResult r = mvc.perform(pedido).andReturn();
    return new Respuesta(
        r.getResponse().getStatus(), r.getResponse().getContentAsString(StandardCharsets.UTF_8));
  }

  private static MockHttpServletRequestBuilder desde(MockHttpServletRequestBuilder p) {
    return p.with(
        pedido -> {
          pedido.setRemoteAddr("10.27.200.1");
          return pedido;
        });
  }

  Cookie sesion(String rol, String zona) throws Exception {
    String usuario = rol.toLowerCase(Locale.ROOT) + ".o" + SERIE.incrementAndGet();
    jdbc.sql(
            "INSERT INTO usuario (usuario, nombre, rol_id, zona_id, hash_clave, debe_cambiar_clave)"
                + " VALUES (:u, 'Persona de Prueba', (SELECT id FROM rol WHERE codigo = :r),"
                + " (SELECT id FROM zona WHERE codigo = :z), :h, false)")
        .param("u", usuario)
        .param("r", rol)
        .param("z", zona, Types.VARCHAR)
        .param("h", codificador.encode(CLAVE))
        .update();
    String ip = "10.27." + (SERIE.incrementAndGet() % 250) + ".1";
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
    assertThat(r.getResponse().getStatus()).isEqualTo(200);
    for (Cookie c : r.getResponse().getCookies()) {
      if (!c.getName().contains("XSRF")) {
        return c;
      }
    }
    throw new AssertionError("Sin cookie de sesión");
  }

  Respuesta consola(Cookie quien, String ruta, String json) throws Exception {
    return ejecutar(
        post(ruta)
            .cookie(quien)
            .with(csrf())
            .contentType(MediaType.APPLICATION_JSON)
            .content(json));
  }

  Respuesta app(String ruta, String secreto, String json) throws Exception {
    MockHttpServletRequestBuilder p = post(ruta).header("Authorization", "Bearer " + secreto);
    if (json != null) {
      p = p.contentType(MediaType.APPLICATION_JSON).content(json);
    }
    return ejecutar(desde(p));
  }

  Respuesta foto(String secreto, String uuid, int orden, byte[] imagen) throws Exception {
    return ejecutar(
        desde(
            post("/api/app/v1/ocurrencias/" + uuid + "/fotos/" + orden)
                .header("Authorization", "Bearer " + secreto)
                .contentType(MediaType.IMAGE_JPEG)
                .content(imagen)));
  }

  Respuesta ocurrencia(String secreto, String uuid, String texto, int fotos) throws Exception {
    return app(
        "/api/app/v1/ocurrencias",
        secreto,
        "{\"uuid\":\""
            + uuid
            + "\",\"texto\":\""
            + texto
            + "\",\"fotos\":"
            + fotos
            + ",\"horaCelular\":\""
            + Instant.now()
            + "\"}");
  }

  static String ubicacion(double lat, double lon, double precision, Instant hora) {
    return "{\"latitud\":"
        + lat
        + ",\"longitud\":"
        + lon
        + ",\"precisionM\":"
        + precision
        + ",\"horaToma\":\""
        + hora
        + "\",\"proveedor\":\"fused\",\"simulada\":false}";
  }

  Respuesta emergencia(String secreto, String uuid, String ubicacionJson) throws Exception {
    return app(
        "/api/app/v1/emergencia",
        secreto,
        "{\"uuid\":\""
            + uuid
            + "\",\"texto\":\"Me están asaltando\",\"horaCelular\":\""
            + Instant.now()
            + "\""
            + (ubicacionJson == null ? "" : ",\"ubicacion\":" + ubicacionJson)
            + "}");
  }

  Respuesta inicio(String secreto) throws Exception {
    return ejecutar(desde(get("/api/app/v1/inicio").header("Authorization", "Bearer " + secreto)));
  }

  static byte[] imagen(int ancho, int alto) throws Exception {
    BufferedImage img = new BufferedImage(ancho, alto, BufferedImage.TYPE_INT_RGB);
    Graphics2D g = img.createGraphics();
    try {
      g.setColor(Color.ORANGE);
      g.fillRect(0, 0, ancho, alto);
    } finally {
      g.dispose();
    }
    ByteArrayOutputStream salida = new ByteArrayOutputStream();
    ImageIO.write(img, "jpg", salida);
    return salida.toByteArray();
  }

  String dniNuevo() {
    return String.valueOf(49_700_000 + SERIE.incrementAndGet());
  }

  long admin() {
    return jdbc.sql("SELECT min(id) FROM usuario WHERE rol_id = 1 AND estado = 'ACTIVO'")
        .query(Long.class)
        .single();
  }

  long agente(String dni) {
    return jdbc.sql(
            "INSERT INTO agente (dni, nombres, apellidos, zona_id) VALUES (:d, 'Prueba', :a,"
                + " (SELECT zona_id FROM sede WHERE codigo = 'S22')) RETURNING id")
        .param("d", dni)
        .param("a", "Ocurrencia " + dni)
        .query(Long.class)
        .single();
  }

  /** Activa la app del agente (sin aceptar el aviso: ocurrencia y emergencia no lo necesitan). */
  String activar(Cookie admin, long agenteId, String dni) throws Exception {
    Respuesta c =
        ejecutar(
            post("/api/v1/personal/agentes/" + agenteId + "/app/codigo")
                .cookie(admin)
                .with(csrf()));
    assertThat(c.estado()).as(c.cuerpo()).isEqualTo(200);
    String codigo = c.json("$.codigo");
    Respuesta r =
        ejecutar(
            post("/api/app/v1/activar")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"dni\":\""
                        + dni
                        + "\",\"codigo\":\""
                        + codigo
                        + "\",\"celular\":"
                        + CELULAR
                        + "}")
                .with(
                    pedido -> {
                      pedido.setRemoteAddr("10.27.201." + (SERIE.incrementAndGet() % 250));
                      return pedido;
                    }));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    return r.json("$.secreto");
  }

  int contar(String sql, Object valor) {
    return jdbc.sql(sql).param("v", valor).query(Integer.class).single();
  }

  // ---------------------------------------------------------------- pruebas

  @Test
  @DisplayName(
      "Ocurrencia desde la app: cada foto en su envío; se juntan en una sola operación; si falta"
          + " una no se registra nada; los reintentos no duplican; fotos inválidas, de más o de"
          + " otro agente no entran; el agente ve la respuesta del centro de control (D205)")
  void ocurrenciaDesdeLaApp() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    String dniUno = dniNuevo();
    long uno = agente(dniUno);
    String sUno = activar(admin, uno, dniUno);
    String dniDos = dniNuevo();
    long dos = agente(dniDos);
    String sDos = activar(admin, dos, dniDos);
    byte[] jpeg = imagen(800, 600);
    String u = UUID.randomUUID().toString();

    Respuesta f1 = foto(sUno, u, 1, jpeg);
    assertThat(f1.estado()).as(f1.cuerpo()).isEqualTo(200);
    assertThat(f1.<String>json("$.codigo")).isEqualTo("FOTO_RECIBIDA");
    // Un reintento de la misma foto la reemplaza: sigue habiendo una sola.
    assertThat(foto(sUno, u, 1, jpeg).estado()).isEqualTo(200);
    assertThat(
            contar(
                "SELECT count(*) FROM ocurrencia_foto_subida WHERE uuid = :v", UUID.fromString(u)))
        .isEqualTo(1);

    // Falta la foto 2: no se registra nada y la respuesta dice cuál falta.
    Respuesta falta = ocurrencia(sUno, u, "Se rompió la luz del pasillo", 2);
    assertThat(falta.estado()).as(falta.cuerpo()).isEqualTo(200);
    assertThat(falta.<String>json("$.codigo")).isEqualTo("FALTAN_FOTOS");
    assertThat(falta.<List<Integer>>json("$.faltan")).containsExactly(2);
    assertThat(contar("SELECT count(*) FROM novedad WHERE uuid = :v", UUID.fromString(u))).isZero();

    assertThat(foto(sUno, u, 2, imagen(600, 800)).estado()).isEqualTo(200);
    Respuesta ok = ocurrencia(sUno, u, "Se rompió la luz del pasillo", 2);
    assertThat(ok.estado()).as(ok.cuerpo()).isEqualTo(200);
    assertThat(ok.<String>json("$.codigo")).isEqualTo("RECIBIDA");
    assertThat(ok.<String>json("$.ocurrencias[0].estado")).isEqualTo("RECIBIDA");
    assertThat(ok.<Integer>json("$.ocurrencias[0].fotos")).isEqualTo(2);
    long id =
        jdbc.sql("SELECT id FROM novedad WHERE uuid = :u AND tipo = 'NOVEDAD'")
            .param("u", UUID.fromString(u))
            .query(Long.class)
            .single();
    assertThat(contar("SELECT count(*) FROM ocurrencia_foto WHERE novedad_id = :v", id))
        .isEqualTo(2);
    // Las fotos que esperaban ya no están: se juntaron en la misma operación.
    assertThat(
            contar(
                "SELECT count(*) FROM ocurrencia_foto_subida WHERE uuid = :v", UUID.fromString(u)))
        .isZero();
    assertThat(
            contar(
                "SELECT count(*) FROM bitacora WHERE accion = 'OCURRENCIA_RECIBIDA'"
                    + " AND detalle ->> 'ocurrencia' = :v AND detalle ->> 'origen' = 'APP'",
                String.valueOf(id)))
        .isEqualTo(1);

    // Los reintentos no duplican.
    assertThat(ocurrencia(sUno, u, "Se rompió la luz del pasillo", 2).<String>json("$.codigo"))
        .isEqualTo("YA_REGISTRADA");
    assertThat(foto(sUno, u, 1, jpeg).<String>json("$.codigo")).isEqualTo("YA_REGISTRADA");
    assertThat(contar("SELECT count(*) FROM novedad WHERE uuid = :v", UUID.fromString(u)))
        .isEqualTo(1);

    // Lo que no entra.
    String otra = UUID.randomUUID().toString();
    Respuesta mala = foto(sUno, otra, 1, "esto no es una foto".getBytes(StandardCharsets.UTF_8));
    assertThat(mala.estado()).isEqualTo(400);
    assertThat(mala.<String>json("$.codigo")).isEqualTo("FOTO_INVALIDA");
    assertThat(foto(sUno, otra, 4, jpeg).<String>json("$.codigo")).isEqualTo("FOTOS_DE_MAS");
    assertThat(ocurrencia(sUno, otra, "hola", 0).<String>json("$.codigo"))
        .isEqualTo("OCURRENCIA_INVALIDA");
    // La foto de otro agente no se puede tapar ni juntar.
    assertThat(foto(sUno, otra, 1, jpeg).estado()).isEqualTo(200);
    Respuesta ajena = foto(sDos, otra, 1, jpeg);
    assertThat(ajena.estado()).isEqualTo(409);
    assertThat(ajena.<String>json("$.codigo")).isEqualTo("FOTO_AJENA");
    assertThat(ocurrencia(sDos, otra, "Una ocurrencia ajena", 1).<String>json("$.codigo"))
        .isEqualTo("FALTAN_FOTOS");
    // Sin fotos también vale.
    String sinFotos = UUID.randomUUID().toString();
    assertThat(ocurrencia(sDos, sinFotos, "Puerta trasera abierta", 0).<String>json("$.codigo"))
        .isEqualTo("RECIBIDA");

    // Un agente no puede dejar más de 9 fotos esperando de otras ocurrencias.
    for (int i = 0; i < 3; i++) {
      String x = UUID.randomUUID().toString();
      for (int orden = 1; orden <= 3; orden++) {
        assertThat(foto(sDos, x, orden, jpeg).estado()).isEqualTo(200);
      }
    }
    Respuesta demasiadas = foto(sDos, UUID.randomUUID().toString(), 1, jpeg);
    assertThat(demasiadas.estado()).as(demasiadas.cuerpo()).isEqualTo(429);
    assertThat(demasiadas.<String>json("$.codigo")).isEqualTo("DEMASIADAS_FOTOS");

    // El centro de control responde: el agente lo ve en su inicio (D205).
    Respuesta atendida =
        consola(
            admin,
            "/api/v1/ocurrencias/" + id + "/atender",
            "{\"respuesta\":\"El técnico la cambia mañana temprano\"}");
    assertThat(atendida.estado()).as(atendida.cuerpo()).isEqualTo(200);
    Respuesta i = inicio(sUno);
    assertThat(i.estado()).as(i.cuerpo()).isEqualTo(200);
    assertThat(i.<String>json("$.ocurrencias[0].estado")).isEqualTo("ATENDIDA");
    assertThat(i.<String>json("$.ocurrencias[0].respuesta"))
        .isEqualTo("El técnico la cambia mañana temprano");
    // Cada agente ve solo las suyas.
    assertThat(inicio(sDos).cuerpo()).doesNotContain("Se rompió la luz del pasillo");
  }

  @Test
  @DisplayName(
      "Emergencia desde la app: llega sin aviso aceptado y fuera de turno; lleva la ubicación que"
          + " envió el agente (D204), guardada aparte; una mejor se agrega; pulsar otra vez no crea"
          + " otra alarma y su ubicación va a la que suena; la consola la muestra y lo registra; el"
          + " agente ve recibida y atendida (D205); como máximo 5 en 10 minutos (hallazgo 40)")
  void emergenciaDesdeLaApp() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    String dni = dniNuevo();
    long ag = agente(dni);
    String s = activar(admin, ag, dni);
    Instant ahora = Instant.now();
    String e1 = UUID.randomUUID().toString();

    Respuesta r = emergencia(s, e1, ubicacion(-12.0501, -77.0301, 25, ahora.minusSeconds(20)));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(r.<String>json("$.codigo")).isEqualTo("RECIBIDA");
    assertThat(r.<String>json("$.emergencia.estado")).isEqualTo("RECIBIDA");
    assertThat(
            contar(
                "SELECT count(*) FROM alerta WHERE tipo = 'EMERGENCIA' AND fin IS NULL"
                    + " AND agente_id = :v",
                ag))
        .isEqualTo(1);
    long aviso =
        jdbc.sql("SELECT id FROM novedad WHERE uuid = :u")
            .param("u", UUID.fromString(e1))
            .query(Long.class)
            .single();
    // Fuera de turno: la envió porque él lo eligió; va aparte de las ubicaciones del turno.
    assertThat(
            jdbc.sql("SELECT en_turno FROM emergencia_ubicacion WHERE novedad_id = :n")
                .param("n", aviso)
                .query(Boolean.class)
                .single())
        .isFalse();
    assertThat(contar("SELECT count(*) FROM lectura_ubicacion WHERE agente_id = :v", ag)).isZero();

    // El GPS encontró una mejor: se agrega a la misma emergencia.
    Respuesta mejor =
        app(
            "/api/app/v1/emergencia/" + e1 + "/ubicacion",
            s,
            ubicacion(-12.0502, -77.0302, 6, ahora.minusSeconds(5)));
    assertThat(mejor.estado()).as(mejor.cuerpo()).isEqualTo(200);
    assertThat(mejor.<String>json("$.codigo")).isEqualTo("UBICACION_RECIBIDA");
    // Un reintento de la misma emergencia no crea otra.
    assertThat(emergencia(s, e1, null).<String>json("$.codigo")).isEqualTo("RECIBIDA");
    assertThat(contar("SELECT count(*) FROM novedad WHERE agente_id = :v", ag)).isEqualTo(1);
    // Pulsar otra vez: se guarda, no crea otra alarma, y su ubicación va a la que suena (D154).
    String e2 = UUID.randomUUID().toString();
    Respuesta otra = emergencia(s, e2, ubicacion(-12.0503, -77.0303, 8, ahora));
    assertThat(otra.<String>json("$.codigo")).isEqualTo("YA_LA_TIENEN");
    assertThat(
            contar("SELECT count(*) FROM alerta WHERE tipo = 'EMERGENCIA' AND agente_id = :v", ag))
        .isEqualTo(1);
    assertThat(contar("SELECT count(*) FROM emergencia_ubicacion WHERE novedad_id = :v", aviso))
        .isEqualTo(3);

    // La consola muestra dónde está (la más reciente) y queda en el registro de accesos.
    Respuesta panel = ejecutar(get("/api/v1/emergencias").cookie(admin));
    assertThat(panel.estado()).as(panel.cuerpo()).isEqualTo(200);
    String filtro = "$.activas[?(@.agente =~ /.*" + dni + ".*/)]";
    List<Double> precision = panel.json(filtro + ".ubicacion.precisionM");
    assertThat(precision).containsExactly(8.0);
    List<String> fuente = panel.json(filtro + ".ubicacion.fuente");
    assertThat(fuente).containsExactly("ENVIADA");
    List<Boolean> enTurno = panel.json(filtro + ".ubicacion.enTurno");
    assertThat(enTurno).containsExactly(false);
    assertThat(
            contar(
                "SELECT count(*) FROM acceso_ubicacion_log WHERE recurso = 'EMERGENCIAS'"
                    + " AND usuario_id = (SELECT id FROM usuario WHERE usuario = :v)",
                usuarioDe(admin)))
        .isEqualTo(1);

    // El centro de control la atiende: el agente lo ve en su inicio (D205).
    long alerta =
        jdbc.sql(
                "SELECT id FROM alerta WHERE tipo = 'EMERGENCIA' AND fin IS NULL AND agente_id = :a")
            .param("a", ag)
            .query(Long.class)
            .single();
    assertThat(
            consola(
                    admin,
                    "/api/v1/emergencias/" + alerta + "/atender",
                    "{\"nota\":\"Va el supervisor y la policía\"}")
                .estado())
        .isEqualTo(200);
    Respuesta i = inicio(s);
    assertThat(i.<String>json("$.emergencia.estado")).isEqualTo("ATENDIDA");
    assertThat(i.<String>json("$.emergencia.nota")).isEqualTo("Va el supervisor y la policía");

    // Hallazgo 157: un reintento con la misma ubicación (la respuesta no le llegó al celular) no
    // la guarda otra vez ni gasta el tope de la emergencia.
    assertThat(
            emergencia(s, e1, ubicacion(-12.0501, -77.0301, 25, ahora.minusSeconds(20)))
                .<String>json("$.codigo"))
        .isEqualTo("RECIBIDA");
    assertThat(contar("SELECT count(*) FROM emergencia_ubicacion WHERE novedad_id = :v", aviso))
        .isEqualTo(3);
    // Con 5 ubicaciones guardadas, la siguiente no se guarda y el celular no oye «ya ve dónde
    // estás».
    for (int n = 1; n <= 2; n++) {
      Respuesta otraMas =
          app(
              "/api/app/v1/emergencia/" + e1 + "/ubicacion",
              s,
              ubicacion(-12.0510 - n * 0.0001, -77.0310, 5, ahora.minusSeconds(4 - n)));
      assertThat(otraMas.<String>json("$.codigo")).isEqualTo("UBICACION_RECIBIDA");
    }
    Respuesta sobra =
        app(
            "/api/app/v1/emergencia/" + e1 + "/ubicacion",
            s,
            ubicacion(-12.0520, -77.0320, 4, ahora.minusSeconds(1)));
    assertThat(sobra.estado()).as(sobra.cuerpo()).isEqualTo(200);
    assertThat(sobra.<String>json("$.codigo")).isEqualTo("UBICACION_NO_GUARDADA");
    assertThat(contar("SELECT count(*) FROM emergencia_ubicacion WHERE novedad_id = :v", aviso))
        .isEqualTo(5);

    // Hallazgo 201: atendida la primera, otra pulsación (con otro número) es una alarma nueva y
    // lleva su texto. La app la envía así también cuando junta en ella lo que no pudo salir antes:
    // con el número de la primera sería un reintento más y no sonaría.
    String junto = "Entraron dos · Pulsó también a las 18:05 · Me amenazan";
    Respuesta nueva =
        app(
            "/api/app/v1/emergencia",
            s,
            "{\"uuid\":\"%s\",\"texto\":\"%s\",\"horaCelular\":\"%s\"}"
                .formatted(UUID.randomUUID(), junto, Instant.now()));
    assertThat(nueva.estado()).as(nueva.cuerpo()).isEqualTo(200);
    assertThat(nueva.<String>json("$.codigo")).isEqualTo("RECIBIDA");
    assertThat(nueva.<String>json("$.emergencia.estado")).isEqualTo("RECIBIDA");
    assertThat(
            jdbc.sql(
                    "SELECT detalle FROM alerta WHERE tipo = 'EMERGENCIA' AND fin IS NULL"
                        + " AND agente_id = :a")
                .param("a", ag)
                .query(String.class)
                .single())
        .isEqualTo(junto);
    assertThat(
            contar("SELECT count(*) FROM alerta WHERE tipo = 'EMERGENCIA' AND agente_id = :v", ag))
        .isEqualTo(2);

    // Como máximo 5 en 10 minutos por agente: ya envió 3; 2 más pasan y la sexta no.
    for (int n = 0; n < 2; n++) {
      assertThat(emergencia(s, UUID.randomUUID().toString(), null).estado()).isEqualTo(200);
    }
    Respuesta limite = emergencia(s, UUID.randomUUID().toString(), null);
    assertThat(limite.estado()).as(limite.cuerpo()).isEqualTo(429);
    assertThat(limite.<String>json("$.codigo")).isEqualTo("DEMASIADAS_EMERGENCIAS");

    // Lo que no vale.
    assertThat(app("/api/app/v1/emergencia", s, "{\"uuid\":\"x\"}").<String>json("$.codigo"))
        .isEqualTo("DATOS_INCOMPLETOS");
    Respuesta noExiste =
        app(
            "/api/app/v1/emergencia/" + UUID.randomUUID() + "/ubicacion",
            s,
            ubicacion(-12.05, -77.03, 5, ahora));
    assertThat(noExiste.estado()).isEqualTo(404);
    Respuesta incompleta = app("/api/app/v1/emergencia/" + e1 + "/ubicacion", s, "{}");
    assertThat(incompleta.<String>json("$.codigo")).isEqualTo("UBICACION_INVALIDA");
  }

  @Test
  @DisplayName(
      "Hallazgo 281: con el reloj del celular mal puesto, la consola muestra la última ubicación de"
          + " la emergencia que LLEGÓ, no la de hora más alta; la hora y el lugar se guardan y se"
          + " ven tal como llegaron")
  void laConsolaMuestraLaUltimaUbicacionQueLlego() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    String dni = dniNuevo();
    long ag = agente(dni);
    String s = activar(admin, ag, dni);
    Instant ahora = Instant.now();
    String e1 = UUID.randomUUID().toString();
    String suya = "$.activas[?(@.agente =~ /.*" + dni + ".*/)].ubicacion";
    DateTimeFormatter comoSeVe = DateTimeFormatter.ofPattern("dd/MM HH:mm");

    // El reloj del celular está 10 minutos adelantado: la primera ubicación, de la red, llega con
    // una hora «del futuro».
    Respuesta r = emergencia(s, e1, ubicacion(-12.0501, -77.0301, 40, ahora.plusSeconds(600)));
    assertThat(r.<String>json("$.codigo")).as(r.cuerpo()).isEqualTo("RECIBIDA");
    // Después el GPS encuentra una mejor, con la hora de verdad (la del satélite).
    r =
        app(
            "/api/app/v1/emergencia/" + e1 + "/ubicacion",
            s,
            ubicacion(-12.0502, -77.0302, 8, ahora));
    assertThat(r.<String>json("$.codigo")).as(r.cuerpo()).isEqualTo("UBICACION_RECIBIDA");

    // El operador ve la segunda, en su lugar exacto (regla 2) y con la hora que llegó (regla 4).
    Respuesta panel = ejecutar(get("/api/v1/emergencias").cookie(admin));
    assertThat(panel.estado()).as(panel.cuerpo()).isEqualTo(200);
    assertThat(panel.<List<Double>>json(suya + ".precisionM")).containsExactly(8.0);
    assertThat(panel.<List<Double>>json(suya + ".latitud")).containsExactly(-12.0502);
    assertThat(panel.<List<Double>>json(suya + ".longitud")).containsExactly(-77.0302);
    assertThat(panel.<List<String>>json(suya + ".hora"))
        .containsExactly(comoSeVe.format(ahora.atZone(Turnos.LIMA)));

    // Al revés, con el reloj atrasado: se movió, volvió a pulsar y llega con una hora más vieja.
    r =
        emergencia(
            s,
            UUID.randomUUID().toString(),
            ubicacion(-12.0503, -77.0303, 30, ahora.minusSeconds(600)));
    assertThat(r.<String>json("$.codigo")).as(r.cuerpo()).isEqualTo("YA_LA_TIENEN");
    panel = ejecutar(get("/api/v1/emergencias").cookie(admin));
    assertThat(panel.<List<Double>>json(suya + ".precisionM")).containsExactly(30.0);
    assertThat(panel.<List<Double>>json(suya + ".latitud")).containsExactly(-12.0503);

    // Las tres siguen guardadas con la hora que mandó el celular: ninguna se corrigió.
    assertThat(
            jdbc.sql(
                    "SELECT hora_toma FROM emergencia_ubicacion WHERE novedad_id ="
                        + " (SELECT id FROM novedad WHERE uuid = :u) ORDER BY id")
                .param("u", UUID.fromString(e1))
                .query((rs, n) -> rs.getTimestamp("hora_toma").toInstant().getEpochSecond())
                .list())
        .containsExactly(
            ahora.plusSeconds(600).getEpochSecond(),
            ahora.getEpochSecond(),
            ahora.minusSeconds(600).getEpochSecond());
  }

  @Test
  @DisplayName(
      "Emergencia en turno: su ubicación queda marcada como del turno (D204); la consola no se la"
          + " muestra a quien no puede ver ubicaciones")
  void emergenciaEnTurno() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    String dni = dniNuevo();
    long ag = agente(dni);
    activar(admin, ag, dni);
    Turnos.TurnoOperativo t = new Turnos.TurnoOperativo(DIA, Turnos.Turno.DIURNO);
    jdbc.sql(
            """
            INSERT INTO asignacion (agente_id, tipo, sede_id, zona_id, fecha_operativa, turno,
                                    inicio, fin, creado_por)
            SELECT :a, 'TITULAR', s.id, s.zona_id, :f, 'DIURNO', :ini, :fin, :u
              FROM sede s WHERE s.codigo = 'S22'
            """)
        .param("a", ag)
        .param("f", DIA)
        .param("ini", utc(turnos.inicio(t)))
        .param("fin", utc(turnos.fin(t)))
        .param("u", admin())
        .update();
    AgenteActual quien = new AgenteActual(ag, 0L, "Prueba", "Ocurrencia");
    String uuid = UUID.randomUUID().toString();
    ServicioAppEmergencia.ResultadoEmergencia r =
        appEmergencia.enviar(
            quien,
            uuid,
            "Persona sospechosa en la puerta",
            a("10:00").toString(),
            new ServicioAppEmergencia.UbicacionApp(
                -12.07, -77.04, 9.0, a("10:00").toString(), "gps", false),
            a("10:00"));
    assertThat(r.codigo()).isEqualTo("RECIBIDA");
    assertThat(
            jdbc.sql(
                    "SELECT en_turno FROM emergencia_ubicacion WHERE novedad_id ="
                        + " (SELECT id FROM novedad WHERE uuid = :u)")
                .param("u", UUID.fromString(uuid))
                .query(Boolean.class)
                .single())
        .isTrue();
    // El supervisor y el operador ven ubicaciones (D134); el televisor ni siquiera ve emergencias.
    Respuesta tv = ejecutar(get("/api/v1/emergencias").cookie(sesion("PANTALLA", null)));
    assertThat(tv.estado()).isEqualTo(403);
  }

  @Test
  @DisplayName(
      "Teléfono de la central (D208): lo pone el administrador en Configuración, solo números; la"
          + " app lo recibe en su inicio; vacío quita el botón")
  void telefonoDeLaCentral() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    String dni = dniNuevo();
    long ag = agente(dni);
    String s = activar(admin, ag, dni);
    try {
      assertThat(inicio(s).<Object>json("$.parametros.telefonoCentral")).isNull();
      assertThat(cambiarTelefono(admin, "llámame").estado()).isEqualTo(400);
      Respuesta ok = cambiarTelefono(admin, "01  234 5678");
      assertThat(ok.estado()).as(ok.cuerpo()).isEqualTo(200);
      assertThat(inicio(s).<String>json("$.parametros.telefonoCentral")).isEqualTo("01 234 5678");
      assertThat(inicio(s).<Integer>json("$.parametros.fotosMax")).isEqualTo(3);
      // Solo el administrador lo cambia.
      assertThat(cambiarTelefono(sesion("OPERADOR", null), "987654321").estado()).isEqualTo(403);
    } finally {
      cambiarTelefono(admin, "");
    }
    assertThat(inicio(s).<Object>json("$.parametros.telefonoCentral")).isNull();
  }

  Respuesta cambiarTelefono(Cookie quien, String valor) throws Exception {
    int version =
        jdbc.sql("SELECT version FROM configuracion WHERE clave = 'app.telefono_central'")
            .query(Integer.class)
            .single();
    return consola(
        quien,
        "/api/v1/configuracion",
        "{\"clave\":\"app.telefono_central\",\"valor\":\""
            + valor
            + "\",\"motivo\":\"Número de la central para las pruebas\",\"version\":"
            + version
            + "}");
  }

  String usuarioDe(Cookie sesion) throws Exception {
    Respuesta yo = ejecutar(get("/api/v1/sesion/yo").cookie(sesion));
    assertThat(yo.estado()).as(yo.cuerpo()).isEqualTo(200);
    return yo.json("$.usuario");
  }
}
