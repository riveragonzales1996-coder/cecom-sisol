package pe.sisol.cecom.operacion;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** D273: cuántas horas se pueden pedir para un puesto que ya cubrió otro doble turno. */
class DobleTurnoTest {

  /** El 23/12/2026 a esa hora de Lima. */
  private static Instant a(String hora) {
    return Instant.parse("2026-12-23T" + hora + ":00-05:00");
  }

  @Test
  @DisplayName(
      "A las 11:03 de un turno que termina a las 19:00 se piden como máximo 8 horas, y terminan a"
          + " las 19:00 (no a las 18:03 ni a las 19:03)")
  void elTopeSeRedondeaHaciaArriba() {
    Instant fin = a("19:00");
    assertEquals(8, DobleTurno.horasQueQuedan(a("11:03"), fin));
    assertEquals(fin, DobleTurno.fin(a("11:03"), 8, fin));
    assertEquals(8, DobleTurno.horasQueQuedan(a("11:00"), fin));
    assertEquals(9, DobleTurno.horasQueQuedan(a("10:59"), fin));
    assertEquals(1, DobleTurno.horasQueQuedan(a("18:59"), fin));
  }

  @Test
  @DisplayName("Nunca más de 12 horas ni menos de cero")
  void elTopeNoPasaDeDoce() {
    assertEquals(12, DobleTurno.horasQueQuedan(a("06:50"), a("19:00")));
    assertEquals(0, DobleTurno.horasQueQuedan(a("19:00"), a("19:00")));
    assertEquals(0, DobleTurno.horasQueQuedan(a("21:30"), a("19:00")));
  }
}
