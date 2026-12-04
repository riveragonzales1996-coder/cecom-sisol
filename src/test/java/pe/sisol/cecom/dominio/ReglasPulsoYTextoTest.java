package pe.sisol.cecom.dominio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pe.sisol.cecom.dominio.ReglasPulso.EstadoRonda;
import pe.sisol.cecom.dominio.ReglasPulso.Motivo;

class ReglasPulsoYTextoTest {

  final ReglasPulso p = ReglasPulso.porDefecto();
  // Ronda 00:00 del nocturno del 3 = 4 de diciembre 00:00 Lima = 05:00 UTC.
  final Instant ronda = p.horaRonda(LocalDate.of(2026, 12, 3), LocalTime.of(0, 0));

  static ReglasGps.Resultado lectura(EstadoGps e, boolean bajaConfianza) {
    return new ReglasGps.Resultado(10, e, bajaConfianza, false, false, false);
  }

  @Test
  @DisplayName("Ronda 00:00 del nocturno del día 3 es el día 4 a las 00:00 Lima")
  void horaRonda() {
    assertEquals(Instant.parse("2026-12-04T05:00:00Z"), ronda);
    assertThrows(
        IllegalArgumentException.class,
        () -> p.horaRonda(LocalDate.of(2026, 12, 3), LocalTime.of(3, 0)));
  }

  @Test
  @DisplayName("Pulso a tiempo (+5 min, dentro, lectura de hace 1 min) se acepta")
  void aTiempo() {
    Instant hp = ronda.plusSeconds(300);
    assertNull(p.evaluar(ronda, hp, lectura(EstadoGps.EN_PUESTO, false), hp.minusSeconds(60)));
    assertEquals(EstadoRonda.CUMPLIDA, p.estado(ronda, hp, true));
  }

  @Test
  @DisplayName("10 minutos exactos sin pulso = OMITIDA; 9:59 = EN_CURSO")
  void diezMinutosExactos() {
    assertEquals(EstadoRonda.EN_CURSO, p.estado(ronda, ronda.plusSeconds(599), false));
    assertEquals(EstadoRonda.OMITIDA, p.estado(ronda, ronda.plusSeconds(600), false));
    assertEquals(EstadoRonda.NO_INICIADA, p.estado(ronda, ronda.minusSeconds(1), false));
  }

  @Test
  @DisplayName("Pulso omitido: llega a +10:00 → fuera de ventana")
  void omitido() {
    Instant hp = ronda.plusSeconds(600);
    assertEquals(
        Motivo.FUERA_DE_VENTANA, p.evaluar(ronda, hp, lectura(EstadoGps.EN_PUESTO, false), hp));
  }

  @Test
  @DisplayName("Pulso rechazado: fuera de geocerca, baja precisión, lectura antigua, sin lectura")
  void rechazos() {
    Instant hp = ronda.plusSeconds(120);
    assertEquals(
        Motivo.FUERA_GEOCERCA, p.evaluar(ronda, hp, lectura(EstadoGps.EN_TRANSITO, false), hp));
    assertEquals(
        Motivo.BAJA_PRECISION, p.evaluar(ronda, hp, lectura(EstadoGps.EN_PUESTO, true), hp));
    assertEquals(
        Motivo.LECTURA_ANTIGUA,
        p.evaluar(ronda, hp, lectura(EstadoGps.EN_PUESTO, false), hp.minusSeconds(181)));
    assertEquals(Motivo.SIN_LECTURA, p.evaluar(ronda, hp, null, null));
  }

  @Test
  @DisplayName("Excel: = + - @ y tabulación se neutralizan; texto normal no cambia")
  void formulasExcel() {
    assertEquals("'=HYPERLINK(\"http://x\")", TextoSeguro.celdaExcel("=HYPERLINK(\"http://x\")"));
    assertEquals("'+51 999", TextoSeguro.celdaExcel("+51 999"));
    assertEquals("'-1+1", TextoSeguro.celdaExcel("-1+1"));
    assertEquals("'@SUM(A1)", TextoSeguro.celdaExcel("@SUM(A1)"));
    assertEquals("'\t=1", TextoSeguro.celdaExcel("\t=1"));
    assertEquals("'＝1+1", TextoSeguro.celdaExcel("＝1+1"));
    assertEquals("Sede ATE", TextoSeguro.celdaExcel("Sede ATE"));
    assertEquals("", TextoSeguro.celdaExcel(""));
    assertNull(TextoSeguro.celdaExcel(null));
  }

  @Test
  @DisplayName("Limpieza: quita controles e invisibles, respeta emojis al recortar")
  void limpiar() {
    assertEquals("ab\nc", TextoSeguro.limpiar(" a\u0000b\nc‮ ", 100));
    assertEquals("😀😀", TextoSeguro.limpiar("😀😀😀", 2));
    assertEquals(
        "<script>alert(1)</script>", TextoSeguro.limpiar("<script>alert(1)</script>", 100));
  }

  @Test
  @DisplayName("Horas extras: 1 y 12 válidas; 0 y 13 rechazadas")
  void horasExtras() {
    assertEquals(1, TextoSeguro.horasExtras(1));
    assertEquals(12, TextoSeguro.horasExtras(12));
    assertThrows(IllegalArgumentException.class, () -> TextoSeguro.horasExtras(0));
    assertThrows(IllegalArgumentException.class, () -> TextoSeguro.horasExtras(13));
  }
}
