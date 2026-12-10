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
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
import pe.sisol.cecom.dominio.Turnos;

/**
 * Revisión de seguridad de toda la F2 (F2.5): los topes nuevos de la app (reportes seguidos,
 * hallazgo 110; ocurrencias por hora; fotos de hasta 2048 píxeles) y el tablero que muestra solo
 * las lecturas del turno (hallazgo 105), con el sistema completo y un PostgreSQL REAL.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class RevisionF2IT extends ConBaseDeDatos {

  static final String CLAVE = "Clave-De-Prueba-88";
  static final String CELULAR =
      "{\"modelo\":\"Redmi Note 12\",\"android\":\"13\",\"app\":\"0.5.1\"}";
  static final AtomicInteger SERIE = new AtomicInteger(3500);

  @Autowired MockMvc mvc;
  @Autowired JdbcClient jdbc;
  @Autowired PasswordEncoder codificador;
  @Autowired Turnos turnos;
  @Autowired Clock reloj;

  // ---------------------------------------------------------------- ayudas

  record Respuesta(int estado, String cuerpo) {
    <T> T json(String ruta) {
      return JsonPath.read(cuerpo, ruta);
    }
  }

  static OffsetDateTime utc(Instant i) {
    return OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
  }

  private Respuesta ejecutar(MockHttpServletRequestBuilder pedido) throws Exception {
    MvcResult r =
        mvc.perform(
                pedido.with(
                    p -> {
                      p.setRemoteAddr("10.35.200." + (SERIE.incrementAndGet() % 250));
                      return p;
                    }))
            .andReturn();
    return new Respuesta(
        r.getResponse().getStatus(), r.getResponse().getContentAsString(StandardCharsets.UTF_8));
  }

  Cookie sesion(String rol) throws Exception {
    String usuario = rol.toLowerCase(Locale.ROOT) + ".r" + SERIE.incrementAndGet();
    jdbc.sql(
            "INSERT INTO usuario (usuario, nombre, rol_id, zona_id, hash_clave, debe_cambiar_clave)"
                + " VALUES (:u, 'Persona de Prueba', (SELECT id FROM rol WHERE codigo = :r),"
                + " NULL, :h, false)")
        .param("u", usuario)
        .param("r", rol)
        .param("h", codificador.encode(CLAVE))
        .update();
    MvcResult r =
        mvc.perform(
                post("/api/v1/sesion/ingresar")
                    .with(csrf())
                    .with(
                        p -> {
                          p.setRemoteAddr("10.35." + (SERIE.incrementAndGet() % 250) + ".1");
                          return p;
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

  String dniNuevo() {
    return String.valueOf(49_900_000 + SERIE.incrementAndGet());
  }

  long agente(String dni, String apellidos, String sede) {
    return jdbc.sql(
            "INSERT INTO agente (dni, nombres, apellidos, zona_id, tipo, sede_id, turno) SELECT :d,"
                + " 'Agente', :a, s.zona_id, 'TITULAR', s.id, 'DIURNO' FROM sede s WHERE s.codigo"
                + " = :s RETURNING id")
        .param("d", dni)
        .param("a", apellidos)
        .param("s", sede)
        .query(Long.class)
        .single();
  }

  /** Activa la app del agente; devuelve el secreto de su celular. */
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
                        + "}"));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    return r.json("$.secreto");
  }

  Respuesta app(String ruta, String secreto, String json) throws Exception {
    return ejecutar(
        post(ruta)
            .header("Authorization", "Bearer " + secreto)
            .contentType(MediaType.APPLICATION_JSON)
            .content(json));
  }

  static byte[] jpeg(int ancho, int alto) throws Exception {
    BufferedImage img = new BufferedImage(ancho, alto, BufferedImage.TYPE_INT_RGB);
    Graphics2D g = img.createGraphics();
    try {
      g.setColor(Color.GRAY);
      g.fillRect(0, 0, ancho, alto);
    } finally {
      g.dispose();
    }
    ByteArrayOutputStream salida = new ByteArrayOutputStream();
    ImageIO.write(img, "jpg", salida);
    return salida.toByteArray();
  }

  // ---------------------------------------------------------------- topes de la app

  @Test
  @DisplayName(
      "Hallazgo 110: con 20 reportes en 15 minutos, el siguiente se rechaza sin guardarse; otro agente no se ve afectado")
  void topeDeReportes() throws Exception {
    Cookie admin = sesion("ADMIN");
    String dni = dniNuevo();
    long a = agente(dni, "Zztope Reportes", "S22");
    String secreto = activar(admin, a, dni);
    String otroDni = dniNuevo();
    String otro = activar(admin, agente(otroDni, "Zztope Otro", "S22"), otroDni);
    for (String s : List.of(secreto, otro)) {
      Respuesta acepto =
          app("/api/app/v1/consentimiento", s, "{\"version\":\"0.1\",\"aceptado\":true}");
      assertThat(acepto.estado()).as(acepto.cuerpo()).isEqualTo(200);
    }
    for (int i = 0; i < 20; i++) {
      jdbc.sql(
              "INSERT INTO pulso (uuid, agente_id, sede_id, fecha_operativa, ronda, hora_celular,"
                  + " aceptado, motivo_rechazo, turno, origen) SELECT :u, :a, s.id, CURRENT_DATE,"
                  + " TIME '10:00', now(), false, 'FUERA_GEOCERCA', 'DIURNO', 'APP' FROM sede s"
                  + " WHERE s.codigo = 'S22'")
          .param("u", UUID.randomUUID())
          .param("a", a)
          .update();
    }
    String reporte =
        "{\"uuid\":\"%s\",\"horaCelular\":\"%s\",\"edadMs\":0}";
    Respuesta r =
        app(
            "/api/app/v1/reportes",
            secreto,
            reporte.formatted(UUID.randomUUID(), Instant.now()));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(429);
    assertThat(r.<String>json("$.codigo")).isEqualTo("DEMASIADOS_REPORTES");
    // No se guardó: siguen siendo 20.
    assertThat(
            jdbc.sql("SELECT count(*) FROM pulso WHERE agente_id = :a")
                .param("a", a)
                .query(Long.class)
                .single())
        .isEqualTo(20L);
    // El otro agente sigue normal (no tiene turno: «todavía no estás en servicio»).
    Respuesta o =
        app("/api/app/v1/reportes", otro, reporte.formatted(UUID.randomUUID(), Instant.now()));
    assertThat(o.estado()).as(o.cuerpo()).isEqualTo(200);
    assertThat(o.<String>json("$.codigo")).isEqualTo("SIN_SERVICIO");
  }

  @Test
  @DisplayName(
      "Con 10 ocurrencias en la última hora, la siguiente se rechaza (la app la vuelve a enviar después); una repetida sigue respondiendo que ya llegó")
  void topeDeOcurrencias() throws Exception {
    Cookie admin = sesion("ADMIN");
    String dni = dniNuevo();
    long a = agente(dni, "Zztope Ocurrencias", "S22");
    String secreto = activar(admin, a, dni);
    String ocurrencia = "{\"uuid\":\"%s\",\"texto\":\"%s\",\"fotos\":0,\"horaCelular\":\"%s\"}";
    String primera = UUID.randomUUID().toString();
    Respuesta r =
        app(
            "/api/app/v1/ocurrencias",
            secreto,
            ocurrencia.formatted(primera, "Se rompió la luz del portón", Instant.now()));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(r.<String>json("$.codigo")).isEqualTo("RECIBIDA");
    for (int i = 0; i < 9; i++) {
      jdbc.sql(
              "INSERT INTO novedad (uuid, agente_id, tipo, texto, hora_celular) VALUES (:u, :a,"
                  + " 'NOVEDAD', 'Ocurrencia de prueba', now())")
          .param("u", UUID.randomUUID())
          .param("a", a)
          .update();
    }
    Respuesta once =
        app(
            "/api/app/v1/ocurrencias",
            secreto,
            ocurrencia.formatted(UUID.randomUUID(), "Una más de la hora", Instant.now()));
    assertThat(once.estado()).as(once.cuerpo()).isEqualTo(429);
    assertThat(once.<String>json("$.codigo")).isEqualTo("DEMASIADAS_OCURRENCIAS");
    // La que ya había llegado sigue respondiendo bien a un reintento.
    Respuesta repetida =
        app(
            "/api/app/v1/ocurrencias",
            secreto,
            ocurrencia.formatted(primera, "Se rompió la luz del portón", Instant.now()));
    assertThat(repetida.estado()).as(repetida.cuerpo()).isEqualTo(200);
    assertThat(repetida.<String>json("$.codigo")).isEqualTo("YA_REGISTRADA");
  }

  @Test
  @DisplayName(
      "Una foto de la app con un lado de más de 2048 píxeles no se abre; una de 1600 sí")
  void fotosDeLaApp() throws Exception {
    Cookie admin = sesion("ADMIN");
    String dni = dniNuevo();
    long a = agente(dni, "Zzfotos Grandes", "S22");
    String secreto = activar(admin, a, dni);
    String uuid = UUID.randomUUID().toString();
    Respuesta grande =
        ejecutar(
            post("/api/app/v1/ocurrencias/" + uuid + "/fotos/1")
                .header("Authorization", "Bearer " + secreto)
                .contentType(MediaType.IMAGE_JPEG)
                .content(jpeg(2100, 40)));
    assertThat(grande.estado()).as(grande.cuerpo()).isEqualTo(400);
    assertThat(grande.<String>json("$.codigo")).isEqualTo("FOTO_INVALIDA");
    Respuesta normal =
        ejecutar(
            post("/api/app/v1/ocurrencias/" + uuid + "/fotos/1")
                .header("Authorization", "Bearer " + secreto)
                .contentType(MediaType.IMAGE_JPEG)
                .content(jpeg(1600, 1200)));
    assertThat(normal.estado()).as(normal.cuerpo()).isEqualTo(200);
    assertThat(normal.<String>json("$.codigo")).isEqualTo("FOTO_RECIBIDA");
  }

  // ---------------------------------------------------------------- hallazgo 105

  @Test
  @DisplayName(
      "Hallazgo 105: el tablero muestra solo la lectura de este turno; una de un turno anterior no se cuenta (regla 8)")
  void tableroSoloConLecturasDelTurno() throws Exception {
    Cookie operador = sesion("OPERADOR");
    String dni = dniNuevo();
    long a = agente(dni, "Zzrevision Tablero", "S07");
    Turnos.TurnoOperativo t = turnos.propuesto(reloj.instant());
    long asignacion =
        jdbc.sql(
                "INSERT INTO asignacion (agente_id, tipo, sede_id, zona_id, fecha_operativa, turno,"
                    + " inicio, fin) SELECT :a, 'TITULAR', s.id, s.zona_id, :f, :t, :i, :fin FROM"
                    + " sede s WHERE s.codigo = 'S07' RETURNING id")
            .param("a", a)
            .param("f", t.fechaOperativa())
            .param("t", t.turno().name())
            .param("i", utc(turnos.inicio(t)))
            .param("fin", utc(turnos.fin(t)))
            .query(Long.class)
            .single();
    jdbc.sql(
            "INSERT INTO relevo (asignacion_id, sede_id, fecha_operativa, turno) SELECT id,"
                + " sede_id, fecha_operativa, turno FROM asignacion WHERE id = :a")
        .param("a", asignacion)
        .update();
    // Una lectura en la sede, pero del turno anterior (hace 13 horas).
    Instant antes = turnos.inicio(t).minus(Duration.ofHours(13));
    lectura(a, antes);
    String ruta = "$.sedes[*].puestos[?(@.agente == 'Zzrevision Tablero, Agente')].gps";
    List<Map<String, Object>> gps = leer(operador, "/api/v1/tablero").json(ruta);
    assertThat(gps).hasSize(1);
    assertThat(gps.get(0).get("estado")).isEqualTo("SIN_SENAL");
    assertThat(gps.get(0).get("minutos")).isNull();
    // Con una lectura de este turno, en la sede: en su puesto.
    lectura(a, reloj.instant().minusSeconds(20));
    gps = leer(operador, "/api/v1/tablero").json(ruta);
    assertThat(gps.get(0).get("estado")).isEqualTo("EN_PUESTO");
  }

  void lectura(long agente, Instant hora) {
    jdbc.sql(
            "INSERT INTO lectura_ubicacion (uuid, agente_id, latitud, longitud, precision_m,"
                + " hora_celular, hora_recepcion, origen) SELECT :u, :a, s.latitud, s.longitud, 8,"
                + " :h, :h, 'SIMULADOR' FROM sede s WHERE s.codigo = 'S07'")
        .param("u", UUID.randomUUID())
        .param("a", agente)
        .param("h", utc(hora))
        .update();
  }

  Respuesta leer(Cookie c, String ruta) throws Exception {
    return ejecutar(get(ruta).cookie(c));
  }
}
