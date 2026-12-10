package pe.sisol.cecom.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pe.sisol.cecom.tareo.ServicioTareo.Celda;
import pe.sisol.cecom.tareo.ServicioTareo.DiaMes;
import pe.sisol.cecom.tareo.ServicioTareo.Fila;
import pe.sisol.cecom.tareo.ServicioTareo.MesDelAgente;
import pe.sisol.cecom.tareo.ServicioTareo.Totales;

/** «Mis horas» (F2.5, D46, D209, D210): cómo se arma el mes del agente a partir del tareo. */
class ServicioAppHorasTest {

  private static Celda trabajo(String ingreso, String salida, Integer extra, boolean feriado) {
    return new Celda(
        "TRABAJADO",
        "DIURNO",
        "S. Mirones",
        ingreso,
        salida,
        false,
        feriado,
        extra,
        false,
        null,
        false,
        null);
  }

  private static Celda estado(String estado) {
    return new Celda(estado, null, null, null, null, false, false, null, false, null, false, null);
  }

  /** Julio de 2031 empieza en martes; hoy es el miércoles 16. */
  private static MesDelAgente julio() {
    List<Celda> celdas = new ArrayList<>();
    List<DiaMes> dias = new ArrayList<>();
    for (int d = 1; d <= 31; d++) {
      Celda c =
          switch (d) {
            case 1 -> trabajo("07:02", "19:04", null, false);
            case 2 -> estado("FALTA");
            case 3 -> estado("DESCANSO");
            case 4 -> estado("DESCANSO_MEDICO");
            case 5 -> trabajo("07:00", "23:00", 4, true); // feriado trabajado, con doble turno
            case 6 -> estado("RETEN");
            case 8 -> estado("PERMISO");
            case 9 -> estado("VACACIONES");
            case 10 -> estado("FERIADO_LIBRE");
            case 15 -> trabajo("06:58", "19:01", null, false);
            case 16 -> trabajo("07:05", null, null, false); // hoy, todavía en su turno
            case 20 -> estado("DESCANSO"); // futuro: no se muestra ni se cuenta
            default -> estado(null);
          };
      celdas.add(c);
      dias.add(new DiaMes(d, "X", d == 5 ? "Feriado de prueba" : null, d > 16, d < 16));
    }
    Fila fila =
        new Fila(
            7L,
            "Prueba, Agente",
            "TITULAR",
            null,
            null,
            "DIURNO",
            "CENTRO",
            true,
            celdas,
            new Totales(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
            null);
    return new MesDelAgente("2031-07", LocalDate.of(2031, 7, 16), dias, fila);
  }

  @Test
  @DisplayName(
      "Del día 1 a hoy, en semanas de lunes a domingo (la de hoy primero); 12 horas por día trabajado y las extras de sus dobles turnos")
  void mesPorSemanas() {
    ServicioAppHoras.HorasVista v = ServicioAppHoras.vista(julio());

    assertThat(v.mes()).isEqualTo("2031-07");
    assertThat(v.hoy()).isEqualTo("2031-07-16");
    assertThat(v.horasPorDia()).isEqualTo(12);
    // 1-6 (martes a domingo), 7-13 y 14-16: la de hoy primero.
    assertThat(v.semanas()).hasSize(3);
    assertThat(v.semanas().get(0).desde()).isEqualTo("2031-07-14");
    assertThat(v.semanas().get(0).hasta()).isEqualTo("2031-07-16");
    assertThat(v.semanas().get(1).desde()).isEqualTo("2031-07-07");
    assertThat(v.semanas().get(1).hasta()).isEqualTo("2031-07-13");
    assertThat(v.semanas().get(2).desde()).isEqualTo("2031-07-01");
    assertThat(v.semanas().get(2).hasta()).isEqualTo("2031-07-06");
    assertThat(v.semanas().get(2).dias()).hasSize(6);

    // Primera semana: trabajó el 1, el 5 (feriado, con 4 extras) y el 6 (retén).
    ServicioAppHoras.SemanaHoras primera = v.semanas().get(2);
    assertThat(primera.trabajados()).isEqualTo(3);
    assertThat(primera.horasNormales()).isEqualTo(36);
    assertThat(primera.horasExtras()).isEqualTo(4);
    ServicioAppHoras.DiaHoras dia1 = primera.dias().get(0);
    assertThat(dia1.texto()).isEqualTo("Trabajó");
    assertThat(dia1.ingreso()).isEqualTo("07:02");
    assertThat(dia1.salida()).isEqualTo("19:04");
    assertThat(dia1.horasNormales()).isEqualTo(12);
    assertThat(primera.dias().get(1).texto()).isEqualTo("Falta");
    assertThat(primera.dias().get(1).horasNormales()).isZero();
    assertThat(primera.dias().get(3).texto()).isEqualTo("Descanso médico");
    ServicioAppHoras.DiaHoras dia5 = primera.dias().get(4);
    assertThat(dia5.horasExtras()).isEqualTo(4);
    assertThat(dia5.feriado()).isEqualTo("Feriado de prueba");
    assertThat(primera.dias().get(5).texto()).isEqualTo("Retén");
    assertThat(primera.dias().get(5).horasNormales()).isEqualTo(12);

    // Un día sin nada dice «Sin registro» y no suma.
    assertThat(v.semanas().get(1).dias().get(4).texto()).isEqualTo("Sin registro");
    assertThat(v.semanas().get(1).dias().get(4).horasNormales()).isZero();
    // Hoy, en su turno: cuenta como trabajado, sin hora de salida todavía.
    ServicioAppHoras.DiaHoras hoy = v.semanas().get(0).dias().get(2);
    assertThat(hoy.fecha()).isEqualTo("2031-07-16");
    assertThat(hoy.salida()).isNull();
    assertThat(hoy.horasNormales()).isEqualTo(12);

    // Totales del 1 al 16 (el descanso del 20 todavía no cuenta).
    ServicioAppHoras.Totales t = v.totales();
    assertThat(t.trabajados()).isEqualTo(5);
    assertThat(t.horasNormales()).isEqualTo(60);
    assertThat(t.horasExtras()).isEqualTo(4);
    assertThat(t.faltas()).isEqualTo(1);
    assertThat(t.descansos()).isEqualTo(1);
    assertThat(t.permisos()).isEqualTo(1);
    assertThat(t.descansosMedicos()).isEqualTo(1);
    assertThat(t.vacaciones()).isEqualTo(1);
    assertThat(t.feriadosLibres()).isEqualTo(1);
    assertThat(t.feriadosTrabajados()).isEqualTo(1);
  }

  @Test
  @DisplayName("El primer día del mes muestra solo ese día")
  void primerDia() {
    MesDelAgente m = julio();
    MesDelAgente primero = new MesDelAgente(m.mes(), LocalDate.of(2031, 7, 1), m.dias(), m.fila());
    ServicioAppHoras.HorasVista v = ServicioAppHoras.vista(primero);
    assertThat(v.semanas()).hasSize(1);
    assertThat(v.semanas().get(0).dias()).hasSize(1);
    assertThat(v.totales().trabajados()).isEqualTo(1);
    assertThat(v.totales().horasNormales()).isEqualTo(12);
  }
}
