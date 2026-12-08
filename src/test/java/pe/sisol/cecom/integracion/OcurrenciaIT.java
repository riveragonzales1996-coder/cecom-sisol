package pe.sisol.cecom.integracion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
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
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.ocurrencias.ServicioOcurrencias;

/**
 * Fase F1.8 (segunda parte): ocurrencias con foto, con el sistema completo y un PostgreSQL REAL.
 * Las ocurrencias se envían con el simulador de la PC de pruebas y, para los casos de fotos
 * inválidas, llamando al mismo servicio que usará la app.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class OcurrenciaIT extends ConBaseDeDatos {

  static final String CLAVE = "Clave-De-Prueba-88";
  static final AtomicInteger SERIE = new AtomicInteger(1000);
  @Autowired MockMvc mvc;
  @Autowired JdbcClient jdbc;
  @Autowired PasswordEncoder codificador;
  @Autowired ServicioOcurrencias ocurrencias;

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
    String ip = "10.15." + (SERIE.incrementAndGet() % 250) + "." + (SERIE.incrementAndGet() % 250);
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

  @Test
  @DisplayName(
      "Ocurrencias con foto (D58, D155 a D157): la ven administrador, operador y supervisores;"
          + " abrir las fotos queda en la bitácora; se atiende una sola vez; las fotos viejas se"
          + " vacían y lo que no es una foto se rechaza")
  void ocurrencias() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    Cookie supervisor = sesion("SUPERVISOR", "SUR");
    Cookie pantalla = sesion("PANTALLA", null);
    long agente =
        jdbc.sql(
                "INSERT INTO agente (dni, nombres, apellidos, zona_id, tipo) VALUES ('48960001',"
                    + " 'De Prueba', 'Ocurrencia Uno', 1, 'DESCANSERO') RETURNING id")
            .query(Long.class)
            .single();
    String simulador = "/api/v1/simulador/ocurrencia";
    String aviso =
        "{\"agenteId\":" + agente + ",\"texto\":\"<i>Dejaron un paquete</i> en la puerta\"}";
    String mia = "$.ocurrencias[?(@.agente == 'Ocurrencia Uno, De Prueba')]";

    // El simulador es solo del administrador.
    assertThat(enviar(operador, simulador, aviso).estado()).isEqualTo(403);
    Respuesta r = enviar(admin, simulador, aviso);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(r.cuerpo()).contains("enviada al centro de control", "Fotos de prueba: 2");

    // La lista: la ven los tres; el televisor no. No trae las fotos.
    for (Cookie c : List.of(admin, operador, supervisor)) {
      Respuesta l = leer(c, "/api/v1/ocurrencias");
      assertThat(l.estado()).as(l.cuerpo()).isEqualTo(200);
      List<String> textos = l.json(mia + ".texto");
      assertThat(textos).containsExactly("<i>Dejaron un paquete</i> en la puerta");
      List<Integer> fotos = l.json(mia + ".fotos");
      assertThat(fotos).containsExactly(2);
      assertThat(l.<Boolean>json("$.puedoAtender")).isTrue();
      assertThat(l.cuerpo()).doesNotContain("base64", "\"dni\"", "latitud");
      assertThat(leer(c, "/api/v1/ocurrencias/cuenta").estado()).isEqualTo(200);
    }
    assertThat(leer(pantalla, "/api/v1/ocurrencias").estado()).isEqualTo(403);
    assertThat(mvc.perform(get("/api/v1/ocurrencias")).andReturn().getResponse().getStatus())
        .isEqualTo(401);
    List<Integer> ids = leer(admin, "/api/v1/ocurrencias").json(mia + ".id");
    long id = ids.get(0);

    // Abrir las fotos: con permiso, y cada apertura queda en la bitácora con quién las abrió.
    String rutaFotos = "/api/v1/ocurrencias/" + id + "/fotos";
    assertThat(enviar(pantalla, rutaFotos, "{}").estado()).isEqualTo(403);
    assertThat(enviar(admin, "/api/v1/ocurrencias/999999999/fotos", "{}").estado())
        .isEqualTo(404);
    Respuesta f = enviar(supervisor, rutaFotos, "{}");
    assertThat(f.estado()).as(f.cuerpo().substring(0, Math.min(200, f.cuerpo().length())))
        .isEqualTo(200);
    List<String> datos = f.json("$[*].datos");
    assertThat(datos).hasSize(2).allMatch(x -> x.startsWith("data:image/jpeg;base64,/9j/"));
    enviar(operador, rutaFotos, "{}");
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM bitacora WHERE accion = 'OCURRENCIA_FOTOS_VISTAS'"
                        + " AND detalle ->> 'ocurrencia' = :o")
                .param("o", String.valueOf(id))
                .query(Integer.class)
                .single())
        .isEqualTo(2);
    // Lo guardado es un JPEG reescrito por el servidor (el simulador envió PNG).
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM ocurrencia_foto WHERE novedad_id = :n"
                        + " AND get_byte(imagen, 0) = 255 AND get_byte(imagen, 1) = 216"
                        + " AND ancho = 640 AND alto = 480 AND bytes = length(imagen)")
                .param("n", id)
                .query(Integer.class)
                .single())
        .isEqualTo(2);

    // Atender: con una respuesta; una sola vez.
    String ruta = "/api/v1/ocurrencias/" + id + "/atender";
    String respuesta = "{\"respuesta\":\"Se avisó a la administración de la sede; retiraron el paquete\"}";
    assertThat(enviar(pantalla, ruta, respuesta).estado()).isEqualTo(403);
    assertThat(enviar(supervisor, ruta, "{\"respuesta\":\"ok\"}").estado()).isEqualTo(400);
    r = enviar(supervisor, ruta, respuesta);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(enviar(operador, ruta, respuesta).estado()).as("ya atendida").isEqualTo(409);
    Respuesta despues = leer(operador, "/api/v1/ocurrencias");
    List<Boolean> atendida = despues.json(mia + ".atendida");
    assertThat(atendida).containsExactly(true);
    List<String> por = despues.json(mia + ".atendidaPor");
    assertThat(por).containsExactly("Persona de Prueba");

    // Lo que no es una foto, o son demasiadas, se rechaza y no se guarda nada.
    int antes = jdbc.sql("SELECT count(*) FROM novedad").query(Integer.class).single();
    byte[] buena =
        pe.sisol.cecom.ocurrencias.SimuladorDeOcurrenciaController.fotoDePrueba(1);
    assertThatThrownBy(
            () ->
                ocurrencias.registrar(
                    agente,
                    UUID.randomUUID(),
                    "Texto de la ocurrencia",
                    List.of("no soy una foto".getBytes(StandardCharsets.UTF_8)),
                    Instant.now()))
        .isInstanceOf(ErrorDeNegocio.class)
        .hasMessageContaining("Foto 1");
    assertThatThrownBy(
            () ->
                ocurrencias.registrar(
                    agente,
                    UUID.randomUUID(),
                    "Texto de la ocurrencia",
                    List.of(buena, buena, buena, buena),
                    Instant.now()))
        .isInstanceOf(ErrorDeNegocio.class)
        .hasMessageContaining("máximo 3");
    assertThatThrownBy(
            () -> ocurrencias.registrar(agente, UUID.randomUUID(), "no", List.of(), Instant.now()))
        .isInstanceOf(ErrorDeNegocio.class);
    assertThat(jdbc.sql("SELECT count(*) FROM novedad").query(Integer.class).single())
        .isEqualTo(antes);
    // El mismo aviso reenviado (mismo identificador) no se duplica.
    UUID mismo = UUID.randomUUID();
    long primera =
        ocurrencias.registrar(agente, mismo, "Ocurrencia sin fotos", List.of(), Instant.now()).id();
    assertThat(primera).isPositive();
    assertThat(
            ocurrencias
                .registrar(agente, mismo, "Ocurrencia sin fotos", List.of(), Instant.now())
                .mensaje())
        .contains("ya estaba registrada");

    // Retención: una foto reciente no se puede vaciar ni borrar; una de hace 100 días se vacía sola.
    assertThatThrownBy(
            () -> jdbc.sql("UPDATE ocurrencia_foto SET imagen = NULL, borrada_en = now()").update())
        .isInstanceOf(Exception.class);
    assertThatThrownBy(() -> jdbc.sql("DELETE FROM ocurrencia_foto").update())
        .isInstanceOf(Exception.class);
    assertThat(ocurrencias.vaciarFotosVencidas(Instant.now())).isZero();
    long vieja =
        ocurrencias
            .registrar(
                agente, UUID.randomUUID(), "Ocurrencia antigua", List.of(buena), Instant.now())
            .id();
    // Aunque el servicio se equivocara de fecha, la base no deja vaciar una foto vigente.
    assertThatThrownBy(
            () ->
                ocurrencias.vaciarFotosVencidas(
                    Instant.now().plus(java.time.Duration.ofDays(100))))
        .isInstanceOf(Exception.class);
    // Una segunda foto de esa ocurrencia, guardada hace 100 días.
    jdbc.sql(
            "INSERT INTO ocurrencia_foto (novedad_id, orden, imagen, bytes, ancho, alto, creado_en)"
                + " SELECT novedad_id, 2, imagen, bytes, ancho, alto, now() - interval '100 days'"
                + " FROM ocurrencia_foto WHERE novedad_id = :n AND orden = 1")
        .param("n", vieja)
        .update();
    assertThat(ocurrencias.vaciarFotosVencidas(Instant.now())).isEqualTo(1);
    assertThat(ocurrencias.vaciarFotosVencidas(Instant.now())).as("no se repite").isZero();
    assertThat(
            jdbc.sql(
                    "SELECT string_agg(orden || ':' || (imagen IS NULL) || ':' || (borrada_en IS"
                        + " NOT NULL), ',' ORDER BY orden) FROM ocurrencia_foto WHERE novedad_id ="
                        + " :n")
                .param("n", vieja)
                .query(String.class)
                .single())
        .isEqualTo("1:false:false,2:true:true");
    Respuesta lista = leer(admin, "/api/v1/ocurrencias");
    List<Integer> vigentes = lista.json("$.ocurrencias[?(@.id == " + vieja + ")].fotosVigentes");
    assertThat(vigentes).containsExactly(1);
    Respuesta abiertas = enviar(admin, "/api/v1/ocurrencias/" + vieja + "/fotos", "{}");
    List<String> segunda = abiertas.json("$[?(@.orden == 2)].datos");
    assertThat(segunda).containsOnlyNulls();
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM bitacora WHERE accion = 'FOTOS_VACIADAS_POR_RETENCION'")
                .query(Integer.class)
                .single())
        .isEqualTo(1);
  }
}
