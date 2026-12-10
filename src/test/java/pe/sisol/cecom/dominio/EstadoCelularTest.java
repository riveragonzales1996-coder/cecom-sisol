package pe.sisol.cecom.dominio;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class EstadoCelularTest {

  @Test
  void todoBien() {
    assertThat(EstadoCelular.describir(true, "PRECISA", false, "0.2.0", 3))
        .isEqualTo(
            "GPS encendido · ubicación precisa · sin ahorro de batería · app 0.2.0 (informado hace"
                + " 3 min)");
    assertThat(EstadoCelular.conProblema(true, "PRECISA", false)).isFalse();
  }

  @Test
  void problemasResaltados() {
    assertThat(EstadoCelular.describir(false, "APROXIMADA", true, null, null))
        .isEqualTo(
            "GPS APAGADO · ubicación solo APROXIMADA (debe ser precisa) · ahorro de batería ACTIVO"
                + " (puede cortar el envío)");
    assertThat(EstadoCelular.conProblema(false, "PRECISA", false)).isTrue();
    assertThat(EstadoCelular.conProblema(true, "APROXIMADA", false)).isTrue();
    assertThat(EstadoCelular.conProblema(true, "NINGUNO", false)).isTrue();
    assertThat(EstadoCelular.conProblema(true, "PRECISA", true)).isTrue();
    assertThat(EstadoCelular.describir(true, "NINGUNO", null, null, 0))
        .isEqualTo("GPS encendido · SIN permiso de ubicación (informado hace 0 min)");
  }

  @Test
  void sinInformar() {
    assertThat(EstadoCelular.describir(null, null, null, "0.1.0", null)).isNull();
    assertThat(EstadoCelular.conProblema(null, null, null)).isFalse();
  }
}
