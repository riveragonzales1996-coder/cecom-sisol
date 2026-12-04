package pe.sisol.cecom.dominio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ReglasGpsTest {

  // Sede ATE del catálogo, radio 80 m.
  static final ReglasGps.Geocerca SEDE = new ReglasGps.Geocerca(-12.0265, -76.9182, 80);
  static final Instant T0 = Instant.parse("2026-12-03T12:00:00Z");
  final ReglasGps reglas = new ReglasGps(ReglasGps.Parametros.porDefecto());

  /** Punto a "metros" al norte de la sede (1° de latitud ≈ 111 195 m con el radio usado). */
  static double latANorte(double metros) {
    return SEDE.latitud() + Math.toDegrees(metros / Geo.RADIO_TIERRA_M);
  }

  ReglasGps.Resultado leer(double metrosNorte, double precision, Instant hora) {
    return reglas.clasificar(
        SEDE,
        new ReglasGps.Lectura(latANorte(metrosNorte), SEDE.longitud(), precision, hora),
        null,
        T0);
  }

  @Test
  @DisplayName("Haversine: Lima Plaza de Armas a ATE ≈ 13 km (referencia)")
  void haversineReferencia() {
    double d = Geo.distanciaMetros(-12.0464, -77.0300, -12.0265, -76.9182);
    assertTrue(d > 12_000 && d < 12_600, "distancia " + d);
  }

  @Test
  @DisplayName("Geocerca: dentro (10 m) = EN_PUESTO")
  void dentro() {
    assertEquals(EstadoGps.EN_PUESTO, leer(10, 8, T0).estado());
  }

  @Test
  @DisplayName("Geocerca: borde exacto (80 m) cuenta como dentro")
  void bordeExacto() {
    ReglasGps.Resultado r = leer(80, 8, T0);
    assertEquals(80.0, r.distanciaM(), 0.01);
    assertEquals(EstadoGps.EN_PUESTO, r.estado());
  }

  @Test
  @DisplayName("Geocerca: 80,5 m ya es EN_TRANSITO")
  void apenasFuera() {
    assertEquals(EstadoGps.EN_TRANSITO, leer(80.5, 8, T0).estado());
  }

  @Test
  @DisplayName("Geocerca: 240 m (3 × radio) sigue EN_TRANSITO; 241 m es FUERA_RANGO")
  void transitoYFuera() {
    assertEquals(EstadoGps.EN_TRANSITO, leer(240, 8, T0).estado());
    assertEquals(EstadoGps.FUERA_RANGO, leer(241, 8, T0).estado());
  }

  @Test
  @DisplayName("Precisión: 50 m es confiable; 50,1 m es baja confianza")
  void precision() {
    assertFalse(leer(10, 50, T0).bajaConfianza());
    assertTrue(leer(10, 50.1, T0).bajaConfianza());
    assertFalse(leer(10, 50.1, T0).confiable());
  }

  @Test
  @DisplayName("Sin señal: último dato de 5 min se muestra; 5 min y 1 s = SIN_SENAL")
  void sinSenal() {
    assertEquals(
        EstadoGps.EN_PUESTO, reglas.estadoVisible(EstadoGps.EN_PUESTO, T0, T0.plusSeconds(300)));
    assertEquals(
        EstadoGps.SIN_SENAL, reglas.estadoVisible(EstadoGps.EN_PUESTO, T0, T0.plusSeconds(301)));
    assertEquals(EstadoGps.SIN_SENAL, reglas.estadoVisible(null, null, T0));
  }

  @Test
  @DisplayName("Hora futura: +2 min se tolera; +2 min 1 s se marca")
  void horaFutura() {
    assertFalse(leer(10, 8, T0.plusSeconds(120)).horaFutura());
    assertTrue(leer(10, 8, T0.plusSeconds(121)).horaFutura());
    assertFalse(leer(10, 8, T0.plusSeconds(121)).confiable());
  }

  @Test
  @DisplayName("Lectura tardía: llega 6 min después de tomada")
  void tardia() {
    assertTrue(leer(10, 8, T0.minusSeconds(360)).tardia());
    assertFalse(leer(10, 8, T0.minusSeconds(299)).tardia());
  }

  @Test
  @DisplayName("Salto imposible: 10 km en 1 min (600 km/h) se marca; 1 km en 1 min (60 km/h) no")
  void saltoImposible() {
    ReglasGps.Lectura a = new ReglasGps.Lectura(SEDE.latitud(), SEDE.longitud(), 8, T0);
    ReglasGps.Lectura lejos =
        new ReglasGps.Lectura(latANorte(10_000), SEDE.longitud(), 8, T0.plusSeconds(60));
    ReglasGps.Lectura cerca =
        new ReglasGps.Lectura(latANorte(1_000), SEDE.longitud(), 8, T0.plusSeconds(60));
    assertTrue(reglas.clasificar(SEDE, lejos, a, T0.plusSeconds(60)).saltoImposible());
    assertFalse(reglas.clasificar(SEDE, cerca, a, T0.plusSeconds(60)).saltoImposible());
  }

  @Test
  @DisplayName("Salto imposible: dos lugares distintos con la misma hora")
  void mismoInstante() {
    ReglasGps.Lectura a = new ReglasGps.Lectura(SEDE.latitud(), SEDE.longitud(), 8, T0);
    ReglasGps.Lectura b = new ReglasGps.Lectura(latANorte(500), SEDE.longitud(), 8, T0);
    assertTrue(reglas.clasificar(SEDE, b, a, T0).saltoImposible());
  }

  @Test
  @DisplayName("Salto imposible: el margen de error del GPS no cuenta como movimiento")
  void saltoConMargenDeError() {
    // Agente quieto: dos lecturas a 1 s, a 80 m entre sí, cada una con ±45 m. Antes: 288 km/h
    // (falso).
    ReglasGps.Lectura a = new ReglasGps.Lectura(SEDE.latitud(), SEDE.longitud(), 45, T0);
    ReglasGps.Lectura b =
        new ReglasGps.Lectura(latANorte(80), SEDE.longitud(), 45, T0.plusSeconds(1));
    assertFalse(reglas.clasificar(SEDE, b, a, T0.plusSeconds(1)).saltoImposible());
    // Un salto real sigue detectándose aunque declare mala precisión: 10 km en 1 min con ±45 m.
    ReglasGps.Lectura lejos =
        new ReglasGps.Lectura(latANorte(10_000), SEDE.longitud(), 45, T0.plusSeconds(60));
    assertTrue(reglas.clasificar(SEDE, lejos, a, T0.plusSeconds(60)).saltoImposible());
  }

  @Test
  @DisplayName(
      "Alerta: exige 2 lecturas fuera seguidas; una dentro reinicia; las no confiables no cuentan")
  void lecturasConsecutivas() {
    ReglasGps.Resultado fuera = leer(500, 8, T0);
    ReglasGps.Resultado dentro = leer(10, 8, T0);
    ReglasGps.Resultado malaPrecision = leer(500, 90, T0);
    int c = 0;
    c = reglas.actualizarContadorFuera(c, fuera);
    assertFalse(reglas.debeAlertarFuera(c));
    c = reglas.actualizarContadorFuera(c, malaPrecision);
    assertEquals(1, c);
    c = reglas.actualizarContadorFuera(c, fuera);
    assertTrue(reglas.debeAlertarFuera(c));
    c = reglas.actualizarContadorFuera(c, dentro);
    assertEquals(0, c);
  }

  @Test
  @DisplayName("Entradas inválidas rechazadas: NaN, latitud 91, radio 39 y 301, precisión negativa")
  void entradasInvalidas() {
    assertThrows(
        IllegalArgumentException.class, () -> new ReglasGps.Lectura(Double.NaN, -77, 5, T0));
    assertThrows(IllegalArgumentException.class, () -> new ReglasGps.Lectura(91, -77, 5, T0));
    assertThrows(IllegalArgumentException.class, () -> new ReglasGps.Lectura(-12, -77, -1, T0));
    assertThrows(IllegalArgumentException.class, () -> new ReglasGps.Geocerca(-12, -77, 39));
    assertThrows(IllegalArgumentException.class, () -> new ReglasGps.Geocerca(-12, -77, 301));
  }

  @Test
  @DisplayName("Límites de Lima: sede del catálogo dentro; Cusco fuera")
  void lima() {
    assertTrue(Geo.dentroDeLima(-12.0265, -76.9182));
    assertTrue(Geo.dentroDeLima(-11.9012, -76.6654)); // Santa Eulalia
    assertTrue(Geo.dentroDeLima(-12.3324, -76.8245)); // Punta Hermosa
    assertFalse(Geo.dentroDeLima(-13.5320, -71.9675));
  }
}
