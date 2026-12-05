package pe.sisol.cecom.integracion;

import java.nio.file.Path;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * Base de las pruebas de integración: un PostgreSQL REAL (Testcontainers) con los mismos usuarios
 * de privilegios mínimos y los mismos refuerzos que producción. Todas las pruebas comparten la
 * misma base y el mismo sistema arrancado.
 */
abstract class ConBaseDeDatos {

  static final String ADMIN_INICIAL = "admin.inicial";
  static final String CLAVE_INICIAL = "Inicial-Prueba-2026";

  static final PostgreSQLContainer PG =
      new PostgreSQLContainer("postgres:16-alpine")
          .withCopyFileToContainer(
              MountableFile.forHostPath(Path.of("db/init/00_roles.sql")), "/tmp/00_roles.sql")
          .withCopyFileToContainer(
              MountableFile.forHostPath(Path.of("db/init/01_endurecer.sql")),
              "/tmp/01_endurecer.sql");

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
      var refuerzos =
          PG.execInContainer(
              "psql",
              "-U",
              PG.getUsername(),
              "-d",
              PG.getDatabaseName(),
              "-f",
              "/tmp/01_endurecer.sql");
      if (refuerzos.getExitCode() != 0) {
        throw new IllegalStateException(
            "No se pudieron aplicar los refuerzos: " + refuerzos.getStderr());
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
    r.add("cecom.admin-inicial.usuario", () -> ADMIN_INICIAL);
    r.add("cecom.admin-inicial.clave", () -> CLAVE_INICIAL);
  }
}
