package pe.sisol.cecom.dominio;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pe.sisol.cecom.dominio.Turnos.Fase;
import pe.sisol.cecom.dominio.Turnos.Turno;
import pe.sisol.cecom.dominio.Turnos.TurnoOperativo;

class TurnosTest {

  final Turnos t = Turnos.porDefecto();
  static final TurnoOperativo DIURNO_3 =
      new TurnoOperativo(LocalDate.of(2026, 12, 3), Turno.DIURNO);
  static final TurnoOperativo NOCTURNO_3 =
      new TurnoOperativo(LocalDate.of(2026, 12, 3), Turno.NOCTURNO);

  static Instant lima(String fechaHora) {
    return LocalDateTime.parse(fechaHora).atZone(Turnos.LIMA).toInstant();
  }

  @Test
  @DisplayName("Fecha operativa: 06:59:59 es nocturno del día anterior; 07:00 es diurno")
  void cambioDe0700() {
    assertEquals(
        new TurnoOperativo(LocalDate.of(2026, 12, 2), Turno.NOCTURNO),
        t.de(lima("2026-12-03T06:59:59")));
    assertEquals(DIURNO_3, t.de(lima("2026-12-03T07:00:00")));
  }

  @Test
  @DisplayName("Fecha operativa: 18:59:59 es diurno; 19:00 es nocturno")
  void cambioDe1900() {
    assertEquals(DIURNO_3, t.de(lima("2026-12-03T18:59:59")));
    assertEquals(NOCTURNO_3, t.de(lima("2026-12-03T19:00:00")));
  }

  @Test
  @DisplayName("Medianoche: 00:30 del día 4 pertenece al nocturno del día 3")
  void medianoche() {
    assertEquals(NOCTURNO_3, t.de(lima("2026-12-04T00:30:00")));
  }

  @Test
  @DisplayName("Cambio de año: 01/01 03:00 pertenece al nocturno del 31/12")
  void cambioDeAnio() {
    assertEquals(
        new TurnoOperativo(LocalDate.of(2026, 12, 31), Turno.NOCTURNO),
        t.de(lima("2027-01-01T03:00:00")));
  }

  @Test
  @DisplayName("Inicio y fin: nocturno del 3 va de 3 19:00 a 4 07:00 (12 h)")
  void inicioFin() {
    assertEquals(lima("2026-12-03T19:00:00"), t.inicio(NOCTURNO_3));
    assertEquals(lima("2026-12-04T07:00:00"), t.fin(NOCTURNO_3));
    assertEquals(Instant.parse("2026-12-04T00:00:00Z"), t.inicio(NOCTURNO_3)); // Lima = UTC−5
  }

  @Test
  @DisplayName("Ventana: −11 min antes de ventana; −10 min Fase 1")
  void bordeInicial() {
    assertEquals(Fase.ANTES_DE_VENTANA, t.fase(DIURNO_3, lima("2026-12-03T06:49:59")));
    assertEquals(Fase.FASE_1, t.fase(DIURNO_3, lima("2026-12-03T06:50:00")));
  }

  @Test
  @DisplayName("Ventana: +10 min Fase 1; +11 min Fase 2")
  void borde10y11() {
    assertEquals(Fase.FASE_1, t.fase(DIURNO_3, lima("2026-12-03T07:10:00")));
    assertEquals(Fase.FASE_1, t.fase(DIURNO_3, lima("2026-12-03T07:10:59")));
    assertEquals(Fase.FASE_2, t.fase(DIURNO_3, lima("2026-12-03T07:11:00")));
  }

  @Test
  @DisplayName("Ventana: +20 min Fase 2; +21 min Fase 3")
  void borde20y21() {
    assertEquals(Fase.FASE_2, t.fase(DIURNO_3, lima("2026-12-03T07:20:59")));
    assertEquals(Fase.FASE_3, t.fase(DIURNO_3, lima("2026-12-03T07:21:00")));
  }

  @Test
  @DisplayName("Ventana nocturna 19:00: mismos bordes")
  void ventanaNocturna() {
    assertEquals(Fase.FASE_1, t.fase(NOCTURNO_3, lima("2026-12-03T18:50:00")));
    assertEquals(Fase.FASE_2, t.fase(NOCTURNO_3, lima("2026-12-03T19:11:00")));
    assertEquals(Fase.FASE_3, t.fase(NOCTURNO_3, lima("2026-12-03T19:21:00")));
  }

  @Test
  @DisplayName("Turno propuesto: 06:50 ya propone el diurno entrante; 06:49 aún el nocturno")
  void propuesto() {
    assertEquals(DIURNO_3, t.propuesto(lima("2026-12-03T06:50:00")));
    assertEquals(
        new TurnoOperativo(LocalDate.of(2026, 12, 2), Turno.NOCTURNO),
        t.propuesto(lima("2026-12-03T06:49:59")));
  }
}
