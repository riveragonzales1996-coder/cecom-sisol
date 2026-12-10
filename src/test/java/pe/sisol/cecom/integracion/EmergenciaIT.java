package pe.sisol.cecom.integracion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.sql.Types;
import java.util.List;
import java.util.Locale;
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

/**
 * Fase F1.8 (primera parte): emergencia, con el sistema completo y un PostgreSQL REAL. La
 * emergencia se envía con el simulador de la PC de pruebas, que pasa por el mismo servicio que
 * usará la app.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class EmergenciaIT extends ConBaseDeDatos {

  static final String CLAVE = "Clave-De-Prueba-88";
  static final AtomicInteger SERIE = new AtomicInteger(900);
  @Autowired MockMvc mvc;
  @Autowired JdbcClient jdbc;
  @Autowired PasswordEncoder codificador;

  Cookie sesion(String rol, String zona) throws Exception {
    String usuario = rol.toLowerCase(Locale.ROOT) + ".e" + SERIE.incrementAndGet();
    jdbc.sql(
            "INSERT INTO usuario (usuario, nombre, rol_id, zona_id, hash_clave, debe_cambiar_clave)"
                + " VALUES (:u, 'Persona de Prueba', (SELECT id FROM rol WHERE codigo = :r),"
                + " (SELECT id FROM zona WHERE codigo = :z), :h, false)")
        .param("u", usuario)
        .param("r", rol)
        .param("z", zona, Types.VARCHAR)
        .param("h", codificador.encode(CLAVE))
        .update();
    String ip = "10.13." + (SERIE.incrementAndGet() % 250) + "." + (SERIE.incrementAndGet() % 250);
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

  Respuesta leer(Cookie c, String ruta) throws Exception {
    MvcResult r = mvc.perform(get(ruta).cookie(c)).andReturn();
    return new Respuesta(
        r.getResponse().getStatus(), r.getResponse().getContentAsString(StandardCharsets.UTF_8));
  }

  int contar(String sql, long agente) {
    return jdbc.sql(sql).param("a", agente).query(Integer.class).single();
  }

  @Test
  @DisplayName(
      "Emergencia (D150 a D153): le llega a administrador, operador y supervisores de cualquier"
          + " zona; la atiende cualquiera con una nota; no se duplica mientras está sin atender")
  void emergencia() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    Cookie supNorte = sesion("SUPERVISOR", "NORTE");
    Cookie supSur = sesion("SUPERVISOR", "SUR");
    Cookie pantalla = sesion("PANTALLA", null);
    long agente =
        jdbc.sql(
                "INSERT INTO agente (dni, nombres, apellidos, zona_id, tipo) VALUES ('48950001',"
                    + " 'De Prueba', 'Emergencia Uno', 1, 'DESCANSERO') RETURNING id")
            .query(Long.class)
            .single();
    String simulador = "/api/v1/simulador/emergencia";
    String aviso = "{\"agenteId\":" + agente + ",\"texto\":\"<b>Me están asaltando</b>\"}";
    String mia = "$.activas[?(@.agente == 'Emergencia Uno, De Prueba')]";

    // El simulador es solo del administrador; un agente que no existe no envía nada.
    assertThat(enviar(operador, simulador, aviso).estado()).isEqualTo(403);
    assertThat(enviar(admin, simulador, "{\"agenteId\":999999999}").estado()).isEqualTo(404);

    // El agente está fuera de turno: la emergencia se recibe igual.
    Respuesta r = enviar(admin, simulador, aviso);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(r.cuerpo()).contains("enviada al centro de control");
    // Vuelve a pulsar: el aviso se guarda, pero no hay una segunda alarma.
    r = enviar(admin, simulador, aviso);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(r.cuerpo()).contains("ya tiene tu emergencia");
    String alertas = "SELECT count(*) FROM alerta WHERE tipo = 'EMERGENCIA' AND agente_id = :a";
    assertThat(contar(alertas, agente)).isEqualTo(1);
    assertThat(
            contar(
                "SELECT count(*) FROM novedad WHERE tipo = 'EMERGENCIA' AND agente_id = :a",
                agente))
        .isEqualTo(2);

    // La ven todos: administrador, operador y supervisores de cualquier zona. El televisor no.
    for (Cookie c : List.of(admin, operador, supNorte, supSur)) {
      Respuesta p = leer(c, "/api/v1/emergencias");
      assertThat(p.estado()).as(p.cuerpo()).isEqualTo(200);
      List<String> textos = p.json(mia + ".texto");
      assertThat(textos).containsExactly("<b>Me están asaltando</b>");
      assertThat(p.<Boolean>json("$.puedoAtender")).isTrue();
      assertThat(p.cuerpo()).doesNotContain("\"dni\"", "celular");
      // Sin una ubicación de su turno ni una enviada con la emergencia, no hay ubicación (D204).
      List<Object> ubicacion = p.json(mia + ".ubicacion");
      assertThat(ubicacion).containsExactly((Object) null);
    }
    assertThat(leer(pantalla, "/api/v1/emergencias").estado()).isEqualTo(403);
    assertThat(mvc.perform(get("/api/v1/emergencias")).andReturn().getResponse().getStatus())
        .isEqualTo(401);
    List<String> sedes = leer(admin, "/api/v1/emergencias").json(mia + ".sede");
    assertThat(sedes).containsExactly("Sin sede asignada en este momento");

    // Atender: cualquiera de los tres, con una nota; una sola vez.
    List<Integer> ids = leer(admin, "/api/v1/emergencias").json(mia + ".id");
    String ruta = "/api/v1/emergencias/" + ids.get(0) + "/atender";
    String nota = "{\"nota\":\"Se llamó a la policía y al supervisor; el agente está bien\"}";
    assertThat(enviar(pantalla, ruta, nota).estado()).isEqualTo(403);
    assertThat(enviar(supSur, ruta, "{\"nota\":\"ok\"}").estado()).isEqualTo(400);
    assertThat(enviar(supSur, "/api/v1/emergencias/999999999/atender", nota).estado())
        .isEqualTo(404);
    r = enviar(supSur, ruta, nota);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(enviar(operador, ruta, nota).estado()).as("ya atendida").isEqualTo(409);
    Respuesta despues = leer(operador, "/api/v1/emergencias");
    List<Integer> siguenActivas = despues.json(mia + ".id");
    assertThat(siguenActivas).isEmpty();
    List<String> notas =
        despues.json("$.atendidas[?(@.agente == 'Emergencia Uno, De Prueba')].nota");
    assertThat(notas).containsExactly("Se llamó a la policía y al supervisor; el agente está bien");
    List<String> quien =
        despues.json("$.atendidas[?(@.agente == 'Emergencia Uno, De Prueba')].atendidaPor");
    assertThat(quien).containsExactly("Persona de Prueba");

    // Una emergencia nueva, después de atendida la anterior, sí crea otra alarma.
    r = enviar(admin, simulador, aviso);
    assertThat(r.cuerpo()).contains("enviada al centro de control");
    assertThat(contar(alertas, agente)).isEqualTo(2);
    List<Integer> nueva = leer(admin, "/api/v1/emergencias").json(mia + ".id");
    assertThat(nueva).hasSize(1);
    r = enviar(operador, "/api/v1/emergencias/" + nueva.get(0) + "/atender", nota);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);

    // Todo queda en la bitácora, y el aviso del agente no se puede cambiar ni borrar.
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FILTER (WHERE accion = 'EMERGENCIA_RECIBIDA') || '/' ||"
                        + " count(*) FILTER (WHERE accion = 'EMERGENCIA_ATENDIDA') FROM bitacora"
                        + " WHERE detalle::text LIKE '%Emergencia Uno%'")
                .query(String.class)
                .single())
        .isEqualTo("2/2");
    org.assertj.core.api.Assertions.assertThatThrownBy(
            () -> jdbc.sql("UPDATE novedad SET texto = 'otro'").update())
        .isInstanceOf(Exception.class);
  }
}
