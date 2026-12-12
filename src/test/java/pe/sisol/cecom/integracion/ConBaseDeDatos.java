package pe.sisol.cecom.integracion;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;
import pe.sisol.cecom.dominio.Turnos;

/**
 * Base de las pruebas de integración: un PostgreSQL REAL (Testcontainers) con los mismos usuarios
 * de privilegios mínimos y los mismos refuerzos que producción. Todas las pruebas comparten la
 * misma base y el mismo sistema arrancado.
 */
abstract class ConBaseDeDatos {

  static final String ADMIN_INICIAL = "admin.inicial";
  static final String CLAVE_INICIAL = "Inicial-Prueba-2026";

  /**
   * Hallazgo 24. A las 06:50 y a las 18:50 de Lima se abre la ventana del turno siguiente y las
   * pruebas pasan a usar ese turno. Las lecturas que algunas pruebas fechan segundos o minutos
   * atrás caen entonces antes de la ventana, cuando el agente todavía no tiene turno, y el servidor
   * las descarta (regla 8). Si una de esas pruebas empieza justo antes de ese momento o en los
   * minutos siguientes, espera a que pase. Solo ocurre si el filtro corre a esa hora, y la espera
   * no pasa de unos 7 minutos.
   */
  static void esperarSiSeAbreLaVentana(Turnos turnos, Clock reloj) throws InterruptedException {
    Instant ahora = reloj.instant();
    Instant apertura =
        turnos.inicio(turnos.propuesto(ahora.plusSeconds(15))).minus(Duration.ofMinutes(10));
    // La lectura más antigua de esas pruebas es de hace 6 minutos; se deja un minuto de margen.
    Instant seguro = apertura.plus(Duration.ofMinutes(7));
    if (ahora.isBefore(seguro)) {
      Thread.sleep(Duration.between(ahora, seguro));
    }
  }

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
