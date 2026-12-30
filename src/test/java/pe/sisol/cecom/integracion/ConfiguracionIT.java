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
 * Fase F1.8 (tercera parte): pantalla de configuración y tabla de permisos, con el sistema completo
 * y un PostgreSQL REAL. Los valores que cambia vuelven a quedar como estaban.
 */
@SpringBootTest(
    properties = {
      "CECOM_VERSION_CODIGO=5aedecc",
      "CECOM_VERSION_CAMBIO=30",
      "CECOM_VERSION_APROBADA=1798651935",
      "CECOM_VERSION_INSTALADA=1798653000"
    })
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ConfiguracionIT extends ConBaseDeDatos {

  static final String CLAVE = "Clave-De-Prueba-88";
  static final AtomicInteger SERIE = new AtomicInteger(1100);
  @Autowired MockMvc mvc;
  @Autowired JdbcClient jdbc;
  @Autowired PasswordEncoder codificador;

  Cookie sesion(String rol, String zona) throws Exception {
    String usuario = rol.toLowerCase(Locale.ROOT) + ".g" + SERIE.incrementAndGet();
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

  String valor(String nombre) {
    return jdbc.sql("SELECT valor FROM configuracion WHERE clave = :c")
        .param("c", nombre)
        .query(String.class)
        .single();
  }

  int version(String nombre) {
    return jdbc.sql("SELECT version FROM configuracion WHERE clave = :c")
        .param("c", nombre)
        .query(Integer.class)
        .single();
  }

  static String cambio(String nombre, String valor, String motivo, Integer version) {
    return "{\"clave\":\""
        + nombre
        + "\",\"valor\":\""
        + valor
        + "\",\"motivo\":\""
        + motivo
        + "\""
        + (version == null ? "" : ",\"version\":" + version)
        + "}";
  }

  @Test
  @DisplayName(
      "Configuración: solo el administrador; cada cambio lleva motivo, respeta los límites y"
          + " queda en la bitácora; los valores en pareja se cambian en su propia pantalla")
  void configuracion() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    String ruta = "/api/v1/configuracion";
    String motivo = "Prueba automática de la pantalla de configuración";
    String fotos = "ocurrencia.fotos_max";
    String transito = "gps.factor_transito";

    // Solo el administrador la ve.
    for (Cookie otro :
        List.of(sesion("OPERADOR", null), sesion("SUPERVISOR", "SUR"), sesion("PANTALLA", null))) {
      assertThat(leer(otro, ruta).estado()).isEqualTo(403);
      assertThat(enviar(otro, ruta, cambio(fotos, "2", motivo, version(fotos))).estado())
          .isEqualTo(403);
      // D240: el aviso de disco del servidor también es solo del administrador.
      assertThat(leer(otro, "/api/v1/sistema/disco").estado()).isEqualTo(403);
    }
    assertThat(mvc.perform(get(ruta)).andReturn().getResponse().getStatus()).isEqualTo(401);
    assertThat(mvc.perform(get("/api/v1/sistema/disco")).andReturn().getResponse().getStatus())
        .isEqualTo(401);
    Respuesta disco = leer(admin, "/api/v1/sistema/disco");
    assertThat(disco.estado()).as(disco.cuerpo()).isEqualTo(200);
    assertThat(disco.<String>json("$.nivel")).isIn("BIEN", "AVISO", "URGENTE", "DESCONOCIDO");
    Respuesta p = leer(admin, ruta);
    assertThat(p.estado()).as(p.cuerpo()).isEqualTo(200);
    // D284: la versión que anotó el instalador.
    assertThat(p.<String>json("$.version.codigo")).isEqualTo("5aedecc");
    assertThat(p.<Integer>json("$.version.cambio")).isEqualTo(30);
    assertThat(p.<String>json("$.version.aprobada")).isEqualTo("2026-12-30T17:32:15Z");
    assertThat(p.<String>json("$.version.instalada")).isEqualTo("2026-12-30T17:50:00Z");
    List<String> grupos = p.json("$.grupos[*].nombre");
    assertThat(grupos)
        .containsExactly(
            "Relevos y solicitudes",
            "Ubicación del celular",
            "Reportes y ocurrencias",
            "Seguridad del ingreso",
            "App del agente");
    List<Boolean> editables = p.json("$.grupos[*].valores[*].editable");
    // 21 con «gps.sin_ubicacion_alerta_min» (D249) y 22 con «gps.fuera_ventana_min» (hallazgo 221).
    assertThat(editables).hasSize(22).containsOnly(true);
    List<String> sinSenal =
        p.json("$.grupos[*].valores[?(@.clave == 'gps.sin_ubicacion_alerta_min')].valor");
    assertThat(sinSenal).containsExactly("10");
    List<String> ventanaFuera =
        p.json(
            "$.grupos[?(@.nombre == 'Ubicación del celular')].valores"
                + "[?(@.clave == 'gps.fuera_ventana_min')].valor");
    assertThat(ventanaFuera).containsExactly("15");
    List<Boolean> otros = p.json("$.otros[*].editable");
    assertThat(otros).isNotEmpty().containsOnly(false);
    List<String> nota = p.json("$.otros[?(@.clave == 'reporte.intervalo_dia_min')].nota");
    assertThat(nota.get(0)).contains("Reportes y alertas");
    // La tabla de permisos: el supervisor no edita geocercas ni la configuración.
    List<List<String>> geocercas = p.json("$.permisos[?(@.codigo == 'GEOCERCA_EDITAR')].roles");
    assertThat(geocercas.get(0)).containsExactly("ADMIN");
    List<List<String>> atender = p.json("$.permisos[?(@.codigo == 'EMERGENCIA_ATENDER')].roles");
    assertThat(atender.get(0)).containsExactly("ADMIN", "OPERADOR", "SUPERVISOR");
    // La pantalla no trae contraseñas ni datos de personas.
    assertThat(p.cuerpo()).doesNotContain("hash", "\"dni\"");

    String fotosAntes = valor(fotos);
    String transitoAntes = valor(transito);
    try {
      int v = version(fotos);
      // Lo que no vale.
      assertThat(enviar(admin, ruta, cambio(fotos, "2", "corto", v)).estado()).isEqualTo(400);
      assertThat(enviar(admin, ruta, cambio(fotos, "9", motivo, v)).estado()).isEqualTo(400);
      assertThat(enviar(admin, ruta, cambio(fotos, "dos", motivo, v)).estado()).isEqualTo(400);
      assertThat(enviar(admin, ruta, cambio(fotos, "2.5", motivo, v)).estado()).isEqualTo(400);
      assertThat(enviar(admin, ruta, cambio(fotos, fotosAntes, motivo, v)).estado())
          .as("mismo valor")
          .isEqualTo(400);
      assertThat(enviar(admin, ruta, cambio("no.existe", "2", motivo, 0)).estado()).isEqualTo(404);
      Respuesta enPareja =
          enviar(admin, ruta, cambio("reporte.intervalo_dia_min", "120", motivo, 0));
      assertThat(enPareja.estado()).isEqualTo(400);
      assertThat(enPareja.cuerpo()).contains("Reportes y alertas");
      assertThat(enviar(admin, ruta, cambio("turno.diurno.inicio", "8", motivo, 0)).estado())
          .isEqualTo(400);
      assertThat(valor(fotos)).isEqualTo(fotosAntes);

      // Lo que sí: un cambio con motivo. Con la versión vieja ya no se puede.
      Respuesta r = enviar(admin, ruta, cambio(fotos, "2", motivo, v));
      assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
      assertThat(valor(fotos)).isEqualTo("2");
      assertThat(version(fotos)).isEqualTo(v + 1);
      assertThat(enviar(admin, ruta, cambio(fotos, "1", motivo, v)).estado())
          .as("versión vieja")
          .isEqualTo(409);
      // Un valor con decimales, escrito con coma.
      r = enviar(admin, ruta, cambio(transito, "2,5", motivo, version(transito)));
      assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
      assertThat(valor(transito)).isEqualTo("2.5");
      assertThat(
              jdbc.sql(
                      "SELECT count(*) FROM bitacora WHERE accion = 'CONFIGURACION_CAMBIADA'"
                          + " AND detalle ->> 'motivo' = :m")
                  .param("m", motivo)
                  .query(Integer.class)
                  .single())
          .isEqualTo(2);
    } finally {
      jdbc.sql("UPDATE configuracion SET valor = :v WHERE clave = :c")
          .param("v", fotosAntes)
          .param("c", fotos)
          .update();
      jdbc.sql("UPDATE configuracion SET valor = :v WHERE clave = :c")
          .param("v", transitoAntes)
          .param("c", transito)
          .update();
    }
  }
}
