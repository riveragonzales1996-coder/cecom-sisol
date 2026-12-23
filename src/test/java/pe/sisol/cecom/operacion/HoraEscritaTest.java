package pe.sisol.cecom.operacion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.util.Arrays;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pe.sisol.cecom.acceso.ErrorDeNegocio;

/**
 * D274: al registrar un ingreso a mano la persona escribe solo la hora (HH:MM) y el servidor le
 * pone el día. Aquí se prueba qué día le pone y qué horas no acepta.
 */
class HoraEscritaTest {

  /** Ese día de diciembre de 2026 a esa hora de Lima. */
  private static Instant el(int dia, String hora) {
    return Instant.parse("2026-12-" + dia + "T" + hora + ":00-05:00");
  }

  /** El turno de día del 23, de 07:00 a 19:00. */
  private static final IngresoAManoRepositorio.Limites DE_DIA =
      limites(el(23, "06:00"), el(23, "07:00"), el(23, "19:00"));

  /** El turno de noche del 23, de 19:00 a 07:00 del 24. */
  private static final IngresoAManoRepositorio.Limites DE_NOCHE =
      limites(el(23, "18:00"), el(23, "19:00"), el(24, "07:00"));

  private static IngresoAManoRepositorio.Limites limites(Instant desde, Instant ini, Instant fin) {
    return new IngresoAManoRepositorio.Limites(desde, ini, fin, false, true);
  }

  private static String rechazo(String hora, IngresoAManoRepositorio.Limites l, Instant ahora) {
    ErrorDeNegocio e =
        assertThrows(
            ErrorDeNegocio.class, () -> ServicioIngresoAMano.horaDeLlegada(hora, l, ahora));
    assertEquals(400, e.estadoHttp());
    return e.getMessage();
  }

  @Test
  @DisplayName("Turno de día: la hora es la de ese día; las 06:00 exactas sí y las 05:59 no")
  void deDia() {
    Instant ahora = el(23, "07:20");
    assertEquals(el(23, "06:58"), ServicioIngresoAMano.horaDeLlegada("06:58", DE_DIA, ahora));
    assertEquals(el(23, "06:00"), ServicioIngresoAMano.horaDeLlegada("06:00", DE_DIA, ahora));
    assertEquals(el(23, "06:58"), ServicioIngresoAMano.horaDeLlegada(" 06:58 ", DE_DIA, ahora));
    for (String antes : new String[] {"05:59", "05:40", "00:00"}) {
      assertEquals(
          "La hora "
              + antes
              + " no vale: escribe una entre las 06:00 (una hora antes del turno) y ahora (07:20).",
          rechazo(antes, DE_DIA, ahora));
    }
  }

  @Test
  @DisplayName("Turno de noche: antes de la medianoche es de ese día y después, del siguiente")
  void deNoche() {
    Instant ahora = el(24, "03:15");
    assertEquals(el(23, "18:00"), ServicioIngresoAMano.horaDeLlegada("18:00", DE_NOCHE, ahora));
    assertEquals(el(23, "23:59"), ServicioIngresoAMano.horaDeLlegada("23:59", DE_NOCHE, ahora));
    assertEquals(el(24, "00:00"), ServicioIngresoAMano.horaDeLlegada("00:00", DE_NOCHE, ahora));
    assertEquals(el(24, "03:15"), ServicioIngresoAMano.horaDeLlegada("03:15", DE_NOCHE, ahora));
    // Antes de la medianoche, las 02:00 todavía no llegan: nunca se toman como las del día 23.
    for (String mala : new String[] {"17:59", "02:00"}) {
      assertEquals(
          "La hora "
              + mala
              + " no vale: escribe una entre las 18:00 (una hora antes del turno) y ahora (23:30).",
          rechazo(mala, DE_NOCHE, el(23, "23:30")));
    }
  }

  @Test
  @DisplayName("Una hora futura no vale, ni por un minuto; el minuto en curso sí")
  void futura() {
    Instant ahora = el(23, "07:20").plusSeconds(35);
    assertEquals(el(23, "07:20"), ServicioIngresoAMano.horaDeLlegada("07:20", DE_DIA, ahora));
    assertEquals(
        "La hora 07:21 no vale: escribe una entre las 06:00 (una hora antes del turno) y ahora"
            + " (07:20).",
        rechazo("07:21", DE_DIA, ahora));
    assertEquals(
        el(23, "07:20"), ServicioIngresoAMano.horaDeLlegada("07:20", DE_DIA, el(23, "07:20")));
  }

  @Test
  @DisplayName("Con el turno ya terminado vale hasta las 18:59; las 19:00 ya son del otro turno")
  void turnoTerminado() {
    for (Instant ahora : new Instant[] {el(23, "19:00"), el(24, "10:00"), el(30, "10:00")}) {
      assertEquals(el(23, "18:59"), ServicioIngresoAMano.horaDeLlegada("18:59", DE_DIA, ahora));
      assertEquals(
          "La hora 19:00 no vale: escribe una entre las 06:00 (una hora antes del turno) y las"
              + " 18:59 (el turno terminó a las 19:00).",
          rechazo("19:00", DE_DIA, ahora));
    }
    assertEquals(
        el(24, "06:59"),
        ServicioIngresoAMano.horaDeLlegada("06:59", DE_NOCHE, el(25, "10:00")),
        "la noche del 23 termina el 24");
  }

  @Test
  @DisplayName("Si ya había llegado y lo cambiaron de sede, a la nueva no llegó antes de eso")
  void despuesDeUnaFuerzaMayor() {
    IngresoAManoRepositorio.Limites l = limites(el(23, "14:12"), el(23, "07:00"), el(23, "19:00"));
    Instant ahora = el(23, "15:00");
    assertEquals(el(23, "14:12"), ServicioIngresoAMano.horaDeLlegada("14:12", l, ahora));
    assertEquals(
        "La hora 14:11 no vale: escribe una entre las 14:12 (cuando cambió de sede) y ahora"
            + " (15:00).",
        rechazo("14:11", l, ahora));
  }

  @Test
  @DisplayName("Lo que no es una hora se rechaza con un ejemplo de cómo se escribe")
  void loQueNoEsUnaHora() {
    for (String texto :
        Arrays.asList(null, "", "  ", "siete", "7:05", "24:00", "25:10", "06:60", "06:58:00")) {
      ErrorDeNegocio e =
          assertThrows(
              ErrorDeNegocio.class,
              () -> ServicioIngresoAMano.horaEscrita(texto, el(23, "06:00"), el(23, "19:00")),
              "«" + texto + "»");
      assertEquals(400, e.estadoHttp());
      assertEquals("Escribe la hora en que llegó. Por ejemplo: 06:58.", e.getMessage());
    }
    // Una hora bien escrita que no cae entre las dos no es un error de escritura.
    assertNull(ServicioIngresoAMano.horaEscrita("05:00", el(23, "06:00"), el(23, "19:00")));
  }
}
