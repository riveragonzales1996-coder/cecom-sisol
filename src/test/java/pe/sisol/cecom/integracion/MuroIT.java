package pe.sisol.cecom.integracion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Types;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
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
import pe.sisol.cecom.ocurrencias.ServicioOcurrencias;
import pe.sisol.cecom.ocurrencias.SimuladorDeOcurrenciaController;

/**
 * D231: el muro de Inicio, con el sistema completo y un PostgreSQL REAL. Junta lo que mandan los
 * agentes (ocurrencias con fotos, emergencias y reportes de ronda) con la sede bien a la vista.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class MuroIT extends ConBaseDeDatos {

  static final String CLAVE = "Clave-De-Prueba-88";
  static final AtomicInteger SERIE = new AtomicInteger(3000);
  @Autowired MockMvc mvc;
  @Autowired JdbcClient jdbc;
  @Autowired PasswordEncoder codificador;
  @Autowired ServicioOcurrencias ocurrencias;

  Cookie sesion(String rol, String zona) throws Exception {
    String usuario = rol.toLowerCase(Locale.ROOT) + ".m" + SERIE.incrementAndGet();
    jdbc.sql(
            "INSERT INTO usuario (usuario, nombre, rol_id, zona_id, hash_clave, debe_cambiar_clave)"
                + " VALUES (:u, 'Persona de Prueba', (SELECT id FROM rol WHERE codigo = :r),"
                + " (SELECT id FROM zona WHERE codigo = :z), :h, false)")
        .param("u", usuario)
        .param("r", rol)
        .param("z", zona, Types.VARCHAR)
        .param("h", codificador.encode(CLAVE))
        .update();
    String ip = "10.17." + (SERIE.incrementAndGet() % 250) + "." + (SERIE.incrementAndGet() % 250);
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

  Respuesta leer(Cookie c, String ruta) throws Exception {
    var pedido = get(ruta);
    if (c != null) {
      pedido = pedido.cookie(c);
    }
    MvcResult r = mvc.perform(pedido).andReturn();
    return new Respuesta(
        r.getResponse().getStatus(), r.getResponse().getContentAsString(StandardCharsets.UTF_8));
  }

  Respuesta enviar(Cookie c, String ruta, String json) throws Exception {
    MvcResult r =
        mvc.perform(
                post(ruta)
                    .cookie(c)
                    .with(csrf())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json))
            .andReturn();
    return new Respuesta(
        r.getResponse().getStatus(), r.getResponse().getContentAsString(StandardCharsets.UTF_8));
  }

  @Test
  @DisplayName(
      "D231: el muro junta ocurrencias (con fotos livianas), emergencias y reportes de ronda con"
          + " la sede a la vista; las fotos solo con permiso y quedan en la bitácora")
  void muro() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie supervisor = sesion("SUPERVISOR", "SUR");
    Cookie pantalla = sesion("PANTALLA", null);
    long agente =
        jdbc.sql(
                "INSERT INTO agente (dni, nombres, apellidos, zona_id, tipo, sede_id, turno) SELECT"
                    + " '49410001', 'De Prueba', 'Muro Uno', s.zona_id, 'TITULAR', s.id,"
                    + " 'DIURNO' FROM sede s WHERE s.codigo = 'S12' RETURNING id")
            .query(Long.class)
            .single();
    short sede = jdbc.sql("SELECT id FROM sede WHERE codigo = 'S12'").query(Short.class).single();
    String zona =
        jdbc.sql("SELECT z.codigo FROM sede s JOIN zona z ON z.id = s.zona_id WHERE s.id = :s")
            .param("s", sede)
            .query(String.class)
            .single();

    // Una ocurrencia con dos fotos (como la manda la app), una emergencia y dos reportes de ronda.
    long ocurrencia =
        ocurrencias
            .registrar(
                agente,
                UUID.randomUUID(),
                "Puerta lateral abierta, la cerré",
                List.of(
                    SimuladorDeOcurrenciaController.fotoDePrueba(1),
                    SimuladorDeOcurrenciaController.fotoDePrueba(2)),
                Instant.now())
            .id();
    jdbc.sql(
            "INSERT INTO alerta (tipo, clave_unica, sede_id, zona_id, agente_id, inicio, detalle)"
                + " VALUES ('EMERGENCIA', :c, :s, (SELECT zona_id FROM sede WHERE id = :s), :a,"
                + " now(), 'Botón de emergencia')")
        .param("c", "EMERGENCIA-MURO:" + UUID.randomUUID())
        .param("s", sede)
        .param("a", agente)
        .update();
    for (boolean aceptado : List.of(true, false)) {
      jdbc.sql(
              "INSERT INTO pulso (uuid, agente_id, sede_id, fecha_operativa, turno, ronda,"
                  + " hora_celular, hora_recepcion, aceptado, motivo_rechazo, origen) VALUES (:u,"
                  + " :a, :s, current_date, 'DIURNO', :r, now(), now(), :ok, :m, 'APP')")
          .param("u", UUID.randomUUID())
          .param("a", agente)
          .param("s", sede)
          .param("r", java.time.LocalTime.of(aceptado ? 10 : 13, 0))
          .param("ok", aceptado)
          .param("m", aceptado ? null : "FUERA_GEOCERCA", Types.VARCHAR)
          .update();
    }
    // Una ocurrencia de hace dos días, ya atendida: no entra (solo las últimas 24 horas).
    long vieja =
        jdbc.sql(
                "INSERT INTO novedad (uuid, agente_id, sede_id, tipo, texto, hora_celular,"
                    + " hora_recepcion) VALUES (:u, :a, :s, 'NOVEDAD', 'Ocurrencia vieja atendida',"
                    + " now() - interval '2 days', now() - interval '2 days') RETURNING id")
            .param("u", UUID.randomUUID())
            .param("a", agente)
            .param("s", sede)
            .query(Long.class)
            .single();
    enviar(admin, "/api/v1/ocurrencias/" + vieja + "/atender", "{\"respuesta\":\"Revisado ok\"}");

    Respuesta r = leer(admin, "/api/v1/muro");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    String mia = "$.mensajes[?(@.agente == 'Muro Uno, De Prueba')]";
    List<String> tipos = r.json(mia + ".tipo");
    assertThat(tipos).containsExactlyInAnyOrder("OCURRENCIA", "EMERGENCIA");
    List<String> textos = r.json(mia + ".texto");
    assertThat(textos).doesNotContain("Ocurrencia vieja atendida");
    List<String> cortas = r.json(mia + ".sedeCorta");
    assertThat(cortas).containsOnly("S. V. Salvador");
    List<String> zonas = r.json(mia + ".zona");
    assertThat(zonas).containsOnly(zona);
    List<Integer> fotos = r.json("$.mensajes[?(@.clave == 'O" + ocurrencia + "')].fotos");
    assertThat(fotos).containsExactly(2);
    List<String> estados = r.json(mia + ".estado");
    assertThat(estados).containsOnly("SIN_ATENDER");
    List<Boolean> validos = r.json("$.reportes[?(@.agente == 'Muro Uno, De Prueba')].valido");
    assertThat(validos).containsExactly(false, true); // lo más nuevo primero
    List<String> motivos =
        r.json("$.reportes[?(@.agente == 'Muro Uno, De Prueba' && @.valido == false)].motivo");
    assertThat(motivos).containsExactly("FUERA_GEOCERCA");
    assertThat(r.<Boolean>json("$.puedoVerFotos")).isTrue();
    assertThat(r.<Integer>json("$.resumen.ocurrenciasSinAtender")).isGreaterThanOrEqualTo(1);
    assertThat(r.<Integer>json("$.resumen.emergenciasSinAtender")).isGreaterThanOrEqualTo(1);

    // Las fotos del muro son livianas (lado pedido) y la apertura queda en la bitácora.
    long antes =
        jdbc.sql("SELECT count(*) FROM bitacora WHERE accion = 'OCURRENCIA_FOTOS_VISTAS'")
            .query(Long.class)
            .single();
    Respuesta f = enviar(admin, "/api/v1/ocurrencias/" + ocurrencia + "/fotos?lado=320", "{}");
    assertThat(f.estado()).as(f.cuerpo()).isEqualTo(200);
    List<String> datos = f.json("$[*].datos");
    assertThat(datos).hasSize(2);
    for (String d : datos) {
      byte[] jpeg = Base64.getDecoder().decode(d.substring(d.indexOf(',') + 1));
      BufferedImage img = ImageIO.read(new ByteArrayInputStream(jpeg));
      assertThat(Math.max(img.getWidth(), img.getHeight())).isLessThanOrEqualTo(320);
    }
    assertThat(
            jdbc.sql("SELECT count(*) FROM bitacora WHERE accion = 'OCURRENCIA_FOTOS_VISTAS'")
                .query(Long.class)
                .single())
        .isEqualTo(antes + 1);
    assertThat(enviar(admin, "/api/v1/ocurrencias/" + ocurrencia + "/fotos?lado=5", "{}").estado())
        .isEqualTo(400);

    // El supervisor también abre las fotos (D155); el televisor y quien no ingresó, no entran.
    Respuesta s = leer(supervisor, "/api/v1/muro");
    assertThat(s.estado()).isEqualTo(200);
    assertThat(s.<Boolean>json("$.puedoVerFotos")).isTrue();
    assertThat(
            enviar(supervisor, "/api/v1/ocurrencias/" + ocurrencia + "/fotos?lado=320", "{}")
                .estado())
        .isEqualTo(200);
    assertThat(
            enviar(pantalla, "/api/v1/ocurrencias/" + ocurrencia + "/fotos?lado=320", "{}")
                .estado())
        .isEqualTo(403);
    assertThat(leer(pantalla, "/api/v1/muro").estado()).isEqualTo(403);
    assertThat(leer(null, "/api/v1/muro").estado()).isEqualTo(401);

    // Lo atendido cambia de estado en el muro.
    enviar(
        admin, "/api/v1/ocurrencias/" + ocurrencia + "/atender", "{\"respuesta\":\"Se revisó\"}");
    Respuesta despues = leer(admin, "/api/v1/muro");
    List<String> ya = despues.json("$.mensajes[?(@.clave == 'O" + ocurrencia + "')].estado");
    assertThat(ya).containsExactly("ATENDIDA");
    assertThat(ChronoUnit.HOURS.between(Instant.parse(despues.json("$.ahora")), Instant.now()))
        .isLessThan(1);
  }
}
