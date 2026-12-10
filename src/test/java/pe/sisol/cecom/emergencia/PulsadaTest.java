package pe.sisol.cecom.emergencia;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Hallazgo 115: la hora en que el agente pulsó una emergencia que salió tarde. */
class PulsadaTest {

  private static final Instant LLEGO = Instant.parse("2031-06-03T15:30:00Z"); // 10:30 en Lima

  @Test
  @DisplayName("Se muestra si llegó entre 2 y 40 minutos después de pulsarla")
  void entreDosYCuarenta() {
    assertThat(ServicioEmergencias.pulsada(LLEGO.minus(Duration.ofMinutes(12)), LLEGO))
        .isEqualTo("03/06 10:18");
    assertThat(ServicioEmergencias.pulsada(LLEGO.minus(Duration.ofMinutes(2)), LLEGO))
        .isEqualTo("03/06 10:28");
    assertThat(ServicioEmergencias.pulsada(LLEGO.minus(Duration.ofMinutes(40)), LLEGO))
        .isEqualTo("03/06 09:50");
  }

  @Test
  @DisplayName(
      "No se muestra si llegó enseguida, si la hora del celular va adelantada o si es increíble")
  void noSeMuestra() {
    assertThat(ServicioEmergencias.pulsada(LLEGO.minusSeconds(90), LLEGO)).isNull();
    assertThat(ServicioEmergencias.pulsada(LLEGO.plus(Duration.ofMinutes(5)), LLEGO)).isNull();
    assertThat(ServicioEmergencias.pulsada(LLEGO.minus(Duration.ofMinutes(41)), LLEGO)).isNull();
    assertThat(ServicioEmergencias.pulsada(null, LLEGO)).isNull();
  }
}
