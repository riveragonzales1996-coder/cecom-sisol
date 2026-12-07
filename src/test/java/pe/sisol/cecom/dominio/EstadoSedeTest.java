package pe.sisol.cecom.dominio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pe.sisol.cecom.dominio.Turnos.Fase;
import pe.sisol.cecom.dominio.Turnos.Turno;
import pe.sisol.cecom.dominio.Turnos.TurnoOperativo;

/** Fase F1.3: estado de una sede según sus puestos, y turno anterior (quien sale). */
class EstadoSedeTest {

  @Test
  @DisplayName("Todos los puestos listos: cubierta, aunque sea Fase 3")
  void cubierta() {
    assertEquals(EstadoSede.CUBIERTA, EstadoSede.calcular(Fase.FASE_1, 3, 3));
    assertEquals(EstadoSede.CUBIERTA, EstadoSede.calcular(Fase.FASE_3, 2, 2));
  }

  @Test
  @DisplayName("Antes de la Fase 3: parcial si hay alguno listo, pendiente si ninguno")
  void antesDeFase3() {
    assertEquals(EstadoSede.PARCIAL, EstadoSede.calcular(Fase.FASE_2, 1, 3));
    assertEquals(EstadoSede.PENDIENTE, EstadoSede.calcular(Fase.FASE_1, 0, 2));
    assertEquals(EstadoSede.PENDIENTE, EstadoSede.calcular(Fase.ANTES_DE_VENTANA, 0, 2));
  }

  @Test
  @DisplayName("Fase 3 (+21 min) con algún puesto sin cubrir: SIN RELEVO")
  void sinRelevo() {
    assertEquals(EstadoSede.SIN_RELEVO, EstadoSede.calcular(Fase.FASE_3, 0, 2));
    assertEquals(EstadoSede.SIN_RELEVO, EstadoSede.calcular(Fase.FASE_3, 2, 3));
  }

  @Test
  @DisplayName("Sede sin agentes programados en el turno")
  void sinPuestos() {
    assertEquals(EstadoSede.SIN_PUESTOS, EstadoSede.calcular(Fase.FASE_3, 0, 0));
  }

  @Test
  @DisplayName("Cuentas imposibles se rechazan")
  void cuentasInvalidas() {
    assertThrows(IllegalArgumentException.class, () -> EstadoSede.calcular(Fase.FASE_1, 3, 2));
    assertThrows(IllegalArgumentException.class, () -> EstadoSede.calcular(Fase.FASE_1, -1, 2));
  }

  @Test
  @DisplayName("Estados de puesto que cuentan como listos")
  void listos() {
    assertTrue(EstadoSede.listo("VALIDADO"));
    assertTrue(EstadoSede.listo("VALIDADO_CON_EXCEPCION"));
    assertTrue(EstadoSede.listo("CUBIERTO_DOBLE_TURNO"));
    assertTrue(EstadoSede.listo("CUBIERTO_RETEN"));
    assertTrue(EstadoSede.listo("CUBIERTO_CAMBIO_SEDE"));
    assertFalse(EstadoSede.listo("PENDIENTE"));
  }

  @Test
  @DisplayName("Turno anterior: del diurno es el nocturno del día previo; del nocturno, el diurno")
  void turnoAnterior() {
    LocalDate d = LocalDate.of(2026, 12, 5);
    assertEquals(
        new TurnoOperativo(d.minusDays(1), Turno.NOCTURNO),
        Turnos.anterior(new TurnoOperativo(d, Turno.DIURNO)));
    assertEquals(
        new TurnoOperativo(d, Turno.DIURNO),
        Turnos.anterior(new TurnoOperativo(d, Turno.NOCTURNO)));
    assertEquals(
        new TurnoOperativo(LocalDate.of(2026, 12, 31), Turno.NOCTURNO),
        Turnos.anterior(new TurnoOperativo(LocalDate.of(2027, 1, 1), Turno.DIURNO)));
  }

  @Test
  @DisplayName("Una sede que pide más agentes que los programados no está cubierta (F1.5)")
  void puestosSinAsignar() {
    // Pide 3, tiene 2 programados y los 2 llegaron: falta asignar uno.
    assertEquals(EstadoSede.PARCIAL, EstadoSede.calcular(Fase.FASE_1, 2, 2, 3));
    assertEquals(EstadoSede.SIN_RELEVO, EstadoSede.calcular(Fase.FASE_3, 2, 2, 3));
    assertEquals(EstadoSede.PENDIENTE, EstadoSede.calcular(Fase.FASE_1, 0, 2, 3));
    // Pide agentes y no tiene a nadie programado.
    assertEquals(EstadoSede.SIN_ASIGNAR, EstadoSede.calcular(Fase.ANTES_DE_VENTANA, 0, 0, 2));
    assertEquals(EstadoSede.SIN_ASIGNAR, EstadoSede.calcular(Fase.FASE_3, 0, 0, 1));
    // No pide a nadie y nadie está programado.
    assertEquals(EstadoSede.SIN_PUESTOS, EstadoSede.calcular(Fase.FASE_1, 0, 0, 0));
    // Tiene más programados que los que pide: cuenta lo programado.
    assertEquals(EstadoSede.CUBIERTA, EstadoSede.calcular(Fase.FASE_1, 3, 3, 1));
    assertEquals(EstadoSede.PARCIAL, EstadoSede.calcular(Fase.FASE_1, 1, 3, 1));
    assertThrows(IllegalArgumentException.class, () -> EstadoSede.calcular(Fase.FASE_1, 0, 0, -1));
  }
}
