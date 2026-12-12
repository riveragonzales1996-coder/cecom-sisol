package pe.sisol.cecom.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TopePorDireccionTest {

  private static final Instant INICIO = Instant.parse("2026-12-12T15:00:00Z");

  @Test
  @DisplayName("Hallazgo 131: al llegar al tope de secretos falsos, esa dirección queda bloqueada")
  void bloqueaAlLlegarAlTope() {
    TopePorDireccion tope = new TopePorDireccion(30);
    for (int i = 0; i < 29; i++) {
      tope.fallo("200.48.1.10", INICIO.plusSeconds(i));
    }
    assertThat(tope.bloqueada("200.48.1.10", INICIO.plusSeconds(30))).isFalse();
    tope.fallo("200.48.1.10", INICIO.plusSeconds(30));
    assertThat(tope.bloqueada("200.48.1.10", INICIO.plusSeconds(31))).isTrue();
    // Otra dirección no se ve afectada.
    assertThat(tope.bloqueada("190.12.5.7", INICIO.plusSeconds(31))).isFalse();
  }

  @Test
  @DisplayName("El bloqueo termina con la ventana de 10 minutos y la cuenta vuelve a cero")
  void terminaConLaVentana() {
    TopePorDireccion tope = new TopePorDireccion(3);
    for (int i = 0; i < 3; i++) {
      tope.fallo("200.48.1.10", INICIO);
    }
    assertThat(tope.bloqueada("200.48.1.10", INICIO.plusSeconds(599))).isTrue();
    Instant siguiente = INICIO.plus(TopePorDireccion.VENTANA);
    assertThat(tope.bloqueada("200.48.1.10", siguiente)).isFalse();
    tope.fallo("200.48.1.10", siguiente);
    assertThat(tope.bloqueada("200.48.1.10", siguiente)).isFalse();
  }

  @Test
  @DisplayName("Sin dirección conocida, igual se cuenta (no abre un hueco)")
  void sinDireccion() {
    TopePorDireccion tope = new TopePorDireccion(1);
    tope.fallo(null, INICIO);
    assertThat(tope.bloqueada(null, INICIO)).isTrue();
  }
}
