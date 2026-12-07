package pe.sisol.cecom.integracion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Arranca el sistema completo contra un PostgreSQL REAL (Testcontainers), con los mismos roles de
 * privilegios mínimos que producción, y verifica la seguridad base.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ArranqueSeguroIT extends ConBaseDeDatos {

  @Autowired MockMvc mvc;
  @Autowired JdbcClient jdbc;

  @Test
  @DisplayName("Flyway aplicó todo y cargó las 32 sedes de prueba")
  void migraciones() {
    // Las sedes de la carga de prueba no tienen autor (otras pruebas pueden crear sedes nuevas).
    assertThat(
            jdbc.sql("SELECT count(*) FROM sede WHERE creado_por IS NULL")
                .query(Long.class)
                .single())
        .isEqualTo(32L);
    assertThat(jdbc.sql("SELECT bitacora_verificar_cadena()").query(Long.class).optional())
        .isEmpty();
  }

  @Test
  @DisplayName("La aplicación se conecta como cecom_app (no como dueño)")
  void usuarioMinimo() {
    assertThat(jdbc.sql("SELECT current_user").query(String.class).single()).isEqualTo("cecom_app");
  }

  @Test
  @DisplayName("La aplicación NO puede borrar la bitácora")
  void bitacoraProtegida() {
    org.junit.jupiter.api.Assertions.assertThrows(
        Exception.class, () -> jdbc.sql("DELETE FROM bitacora").update());
  }

  @Test
  @DisplayName("Salud pública; la API sin sesión responde 401")
  void cerradoPorDefecto() throws Exception {
    mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    mvc.perform(get("/api/v1/hora")).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/v1/cualquier-cosa")).andExpect(status().isUnauthorized());
  }

  @Test
  @DisplayName("Cabeceras de seguridad presentes")
  void cabeceras() throws Exception {
    mvc.perform(get("/actuator/health"))
        .andExpect(
            header()
                .string(
                    "Content-Security-Policy",
                    org.hamcrest.Matchers.containsString("default-src 'self'")))
        .andExpect(
            header()
                .string(
                    "Content-Security-Policy",
                    org.hamcrest.Matchers.containsString("frame-ancestors 'none'")))
        .andExpect(header().string("X-Frame-Options", "DENY"))
        .andExpect(header().string("X-Content-Type-Options", "nosniff"))
        .andExpect(header().string("Referrer-Policy", "no-referrer"))
        .andExpect(header().string("Cross-Origin-Opener-Policy", "same-origin"))
        .andExpect(header().string("Cross-Origin-Resource-Policy", "same-origin"))
        .andExpect(header().string("X-Permitted-Cross-Domain-Policies", "none"));
  }

  @Test
  @DisplayName("Un envío gigante se rechaza (413) antes de leerlo; uno normal sigue su camino")
  void cuerpoGigante() throws Exception {
    mvc.perform(post("/api/v1/hora").content(new byte[1_048_577])).andExpect(status().is(413));
    int normal =
        mvc.perform(post("/api/v1/hora").content(new byte[100]))
            .andReturn()
            .getResponse()
            .getStatus();
    assertThat(normal).isIn(401, 403);
  }

  @Test
  @DisplayName("La aplicación trabaja con los límites de la base (30 s por consulta)")
  void limitesDeLaBase() {
    assertThat(jdbc.sql("SHOW statement_timeout").query(String.class).single()).isEqualTo("30s");
  }

  @Test
  @DisplayName("Rutas sensibles cerradas: .env, .git, actuator/env, h2-console")
  void rutasSensibles() throws Exception {
    for (String ruta :
        new String[] {
          "/.env", "/.git/config", "/actuator/env", "/actuator/heapdump", "/h2-console"
        }) {
      int s = mvc.perform(get(ruta)).andReturn().getResponse().getStatus();
      assertThat(s).as(ruta).isIn(401, 403, 404);
    }
  }
}
