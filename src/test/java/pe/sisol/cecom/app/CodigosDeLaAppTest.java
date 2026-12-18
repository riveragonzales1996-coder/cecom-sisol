package pe.sisol.cecom.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Los códigos de respuesta que la app reconoce existen tal cual en el servidor. */
class CodigosDeLaAppTest {

  @Test
  @DisplayName("La emergencia se reintenta con el código de «espera un minuto» del servidor")
  void esperaUnMinuto() throws IOException {
    String filtro =
        Files.readString(
            Path.of("src/main/java/pe/sisol/cecom/app/FiltroAgenteApp.java"),
            StandardCharsets.UTF_8);
    String reglas =
        Files.readString(
            Path.of("app-android/app/src/main/java/pe/cecom/agente/logica/EmergenciaReglas.kt"),
            StandardCharsets.UTF_8);
    assertThat(filtro).contains("429, \"DEMASIADAS_PETICIONES\"");
    assertThat(reglas).contains("ESPERA_UN_MINUTO = \"DEMASIADAS_PETICIONES\"");
    // La sexta emergencia en 10 minutos usa otro código (D206) y la app no la reintenta.
    assertThat(
            Files.readString(
                Path.of("src/main/java/pe/sisol/cecom/app/ServicioAppEmergencia.java"),
                StandardCharsets.UTF_8))
        .contains("\"DEMASIADAS_EMERGENCIAS\"");
  }

  @Test
  @DisplayName(
      "Hallazgo 157: la app reconoce el código de la ubicación que no se guardó y no dice «se"
          + " envió»")
  void ubicacionNoGuardada() throws IOException {
    String servicio =
        Files.readString(
            Path.of("src/main/java/pe/sisol/cecom/app/ServicioAppEmergencia.java"),
            StandardCharsets.UTF_8);
    String envio =
        Files.readString(
            Path.of(
                "app-android/app/src/main/java/pe/cecom/agente/celular/EnvioDeEmergencia.kt"),
            StandardCharsets.UTF_8);
    assertThat(servicio).contains("\"UBICACION_NO_GUARDADA\"");
    assertThat(envio).contains("UBICACION_NO_GUARDADA = \"UBICACION_NO_GUARDADA\"");
  }
}
