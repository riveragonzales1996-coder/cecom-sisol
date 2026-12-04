package pe.sisol.cecom.integracion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * Arranca el sistema completo contra un PostgreSQL REAL (Testcontainers), con los mismos roles de
 * privilegios mínimos que producción, y verifica la seguridad base.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ArranqueSeguroIT {

  static final PostgreSQLContainer PG =
      new PostgreSQLContainer("postgres:16-alpine")
          .withCopyFileToContainer(
              MountableFile.forHostPath(Path.of("db/init/00_roles.sql")), "/tmp/00_roles.sql");

  static {
    PG.start();
    try {
      var r =
          PG.execInContainer(
              "psql",
              "-U",
              PG.getUsername(),
              "-d",
              PG.getDatabaseName(),
              "-v",
              "owner_pass=prueba_owner",
              "-v",
              "app_pass=prueba_app",
              "-v",
              "backup_pass=prueba_backup",
              "-f",
              "/tmp/00_roles.sql");
      if (r.getExitCode() != 0) {
        throw new IllegalStateException("No se pudieron crear los roles: " + r.getStderr());
      }
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  @DynamicPropertySource
  static void propiedades(DynamicPropertyRegistry r) {
    String url = "jdbc:postgresql://" + PG.getHost() + ":" + PG.getMappedPort(5432) + "/cecom";
    r.add("CECOM_DB_URL", () -> url);
    r.add("CECOM_DB_APP_CLAVE", () -> "prueba_app");
    r.add("CECOM_DB_OWNER_CLAVE", () -> "prueba_owner");
  }

  @Autowired MockMvc mvc;
  @Autowired JdbcClient jdbc;

  @Test
  @DisplayName("Flyway aplicó todo y cargó las 32 sedes de prueba")
  void migraciones() {
    assertThat(jdbc.sql("SELECT count(*) FROM sede").query(Long.class).single()).isEqualTo(32L);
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
        .andExpect(header().string("Referrer-Policy", "no-referrer"));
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
