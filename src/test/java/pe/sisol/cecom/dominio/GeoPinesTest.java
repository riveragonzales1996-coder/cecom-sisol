package pe.sisol.cecom.dominio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class GeoPinesTest {

  static final Geo.Punto PRINCIPAL = new Geo.Punto(-12.0500, -77.0300, 80, "Punto principal");
  // Unos 300 m al norte del principal, con un radio más chico.
  static final Geo.Punto PUERTA_2 = new Geo.Punto(-12.0473, -77.0300, 60, "Puerta 2");

  @Test
  @DisplayName("Con un solo punto, la medida es la de siempre")
  void unSoloPunto() {
    Geo.Medida m = Geo.medir(List.of(PRINCIPAL), -12.0500, -77.0300);
    assertThat(m.distanciaM()).isZero();
    assertThat(m.dentro()).isTrue();
    assertThat(m.punto()).isEqualTo(PRINCIPAL);
  }

  @Test
  @DisplayName(
      "Con varios pines, vale el que más favorece a la lectura: dentro de cualquiera es dentro")
  void variosPines() {
    List<Geo.Punto> puntos = List.of(PRINCIPAL, PUERTA_2);
    // Junto a la puerta 2: lejos del principal, pero dentro del pin.
    Geo.Medida enPuerta = Geo.medir(puntos, -12.0474, -77.0300);
    assertThat(enPuerta.punto()).isEqualTo(PUERTA_2);
    assertThat(enPuerta.dentro()).isTrue();
    assertThat(enPuerta.distanciaM()).isBetween(5.0, 20.0);
    // Junto al principal.
    assertThat(Geo.medir(puntos, -12.0501, -77.0300).punto()).isEqualTo(PRINCIPAL);
    // A medio camino (150 m de cada uno): fuera de los dos.
    Geo.Medida medio = Geo.medir(puntos, -12.04865, -77.0300);
    assertThat(medio.dentro()).isFalse();
    // A 70 m del principal (dentro de sus 80 m) y a 230 m de la puerta 2: vale el principal.
    Geo.Medida cerca = Geo.medir(puntos, -12.04937, -77.0300);
    assertThat(cerca.punto()).isEqualTo(PRINCIPAL);
    assertThat(cerca.dentro()).isTrue();
  }

  @Test
  @DisplayName("El borde exacto del radio cuenta como dentro; sin puntos no se mide")
  void bordeYVacio() {
    Geo.Punto p = new Geo.Punto(-12.0500, -77.0300, 80, "P");
    double lat = -12.0500 + Math.toDegrees(80.0 / Geo.RADIO_TIERRA_M);
    assertThat(Geo.medir(List.of(p), lat, -77.0300).dentro()).isTrue();
    assertThatThrownBy(() -> Geo.medir(List.of(), -12.05, -77.03))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
