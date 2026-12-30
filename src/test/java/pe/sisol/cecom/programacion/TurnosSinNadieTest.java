package pe.sisol.cecom.programacion;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pe.sisol.cecom.dominio.Turnos;
import pe.sisol.cecom.programacion.ProgramacionRepositorio.Plaza;
import pe.sisol.cecom.programacion.ProgramacionRepositorio.Sede;
import pe.sisol.cecom.programacion.ServicioTurnosSinNadie.SedeSinNadie;
import pe.sisol.cecom.programacion.ServicioTurnosSinNadie.TurnoSinNadie;

/** D283: qué turnos se avisan en Inicio por no tener a nadie programado, con fechas fijas. */
class TurnosSinNadieTest {

  private static final Turnos TURNOS = Turnos.porDefecto();
  private static final String DIA = "DIURNO";
  private static final String NOCHE = "NOCTURNO";

  /** Sábado 02/01/2027 a las 09:00 de Lima: turno de día. */
  private static final Instant SABADO = lima("2027-01-02", "09:00");

  /** Cuatro sedes que piden un agente de día y uno de noche. */
  private static final List<Sede> CUATRO =
      List.of(sede(1, 1, 1), sede(2, 1, 1), sede(3, 1, 1), sede(4, 1, 1));

  private static Instant lima(String fecha, String hora) {
    return LocalDate.parse(fecha).atTime(LocalTime.parse(hora)).atZone(Turnos.LIMA).toInstant();
  }

  private static Sede sede(int id, int diurno, int nocturno) {
    return new Sede(
        (short) id, "S0" + id, "PRUEBA " + id, (short) 1, "NORTE", diurno, nocturno);
  }

  /** Esas sedes, en los dos turnos. */
  private static Set<Plaza> plazas(int... sedes) {
    Set<Plaza> r = new HashSet<>();
    for (int s : sedes) {
      r.add(new Plaza((short) s, DIA));
      r.add(new Plaza((short) s, NOCHE));
    }
    return r;
  }

  /** Todos los días cercanos al sábado, con esas sedes programadas. */
  private static Map<LocalDate, Set<Plaza>> todosLosDias(int... sedes) {
    Map<LocalDate, Set<Plaza>> r = new HashMap<>();
    for (int i = -1; i <= 5; i++) {
      r.put(LocalDate.parse("2027-01-02").plusDays(i), plazas(sedes));
    }
    return r;
  }

  private static List<TurnoSinNadie> avisos(
      Instant ahora, List<Sede> sedes, Set<Plaza> titulares, Map<LocalDate, Set<Plaza>> hay) {
    return ServicioTurnosSinNadie.calcular(
        ServicioTurnosSinNadie.cuales(TURNOS, ahora), sedes, titulares, hay, Map.of());
  }

  private static List<String> enCorto(List<TurnoSinNadie> avisos) {
    List<String> r = new ArrayList<>();
    for (TurnoSinNadie t : avisos) {
      r.add(
          t.cuando()
              + " · "
              + t.texto()
              + " · "
              + t.sedes().size()
              + "/"
              + t.piden()
              + (t.faltaProgramar() ? " · falta programar" : ""));
    }
    return r;
  }

  @Test
  @DisplayName("Con todo programado no hay ningún aviso")
  void todoProgramado() {
    assertThat(avisos(SABADO, CUATRO, plazas(1, 2, 3, 4), todosLosDias(1, 2, 3, 4))).isEmpty();
  }

  @Test
  @DisplayName("Sábado con la semana del lunes sin programar: se avisa desde el sábado")
  void semanaSinArmar() {
    Map<LocalDate, Set<Plaza>> hay = todosLosDias(1, 2, 3, 4);
    hay.keySet().removeIf(f -> !f.isBefore(LocalDate.parse("2027-01-04")));
    assertThat(enCorto(avisos(SABADO, CUATRO, plazas(1, 2, 3, 4), hay)))
        .containsExactly(
            "DESPUES · día del lunes 04/01 · 4/4 · falta programar",
            "DESPUES · noche del lunes 04/01 · 4/4 · falta programar",
            "DESPUES · día del martes 05/01 · 4/4 · falta programar");
  }

  @Test
  @DisplayName("Programar a una sola persona no esconde que falta la semana")
  void unaPersonaNoLoEsconde() {
    Map<LocalDate, Set<Plaza>> hay = todosLosDias(1, 2, 3, 4);
    hay.put(LocalDate.parse("2027-01-04"), Set.of(new Plaza((short) 2, DIA)));
    assertThat(enCorto(avisos(SABADO, CUATRO, plazas(1, 2, 3, 4), hay)))
        .containsExactly(
            "DESPUES · día del lunes 04/01 · 3/4 · falta programar",
            "DESPUES · noche del lunes 04/01 · 4/4 · falta programar");
  }

  @Test
  @DisplayName("Una sede suelta sin nadie se avisa solo en el turno en curso y en el siguiente")
  void unaSedeSuelta() {
    List<TurnoSinNadie> r = avisos(SABADO, CUATRO, plazas(1, 2, 3, 4), todosLosDias(1, 2, 3));
    assertThat(enCorto(r))
        .containsExactly(
            "EN_CURSO · día del sábado 02/01 · 1/4", "SIGUIENTE · noche del sábado 02/01 · 1/4");
    assertThat(r.get(0).sedes()).containsExactly(new SedeSinNadie("S04", "S. Prueba 4"));
  }

  @Test
  @DisplayName("Las sedes que todavía no tienen titulares no hacen creer que falta la semana")
  void sedesSinTitulares() {
    // Solo la sede 1 tiene titular y está programada: faltan 3 de 4, pero la semana sí se armó.
    assertThat(enCorto(avisos(SABADO, CUATRO, plazas(1), todosLosDias(1))))
        .containsExactly(
            "EN_CURSO · día del sábado 02/01 · 3/4", "SIGUIENTE · noche del sábado 02/01 · 3/4");
  }

  @Test
  @DisplayName("La mitad de las sedes con titular ya cuenta como falta programar; menos, no")
  void laMitad() {
    assertThat(avisos(SABADO, CUATRO, plazas(1, 2, 3, 4), todosLosDias(1, 2)))
        .hasSizeGreaterThan(2)
        .allMatch(TurnoSinNadie::faltaProgramar);
    assertThat(avisos(SABADO, CUATRO, plazas(1, 2, 3, 4), todosLosDias(1, 2, 3)))
        .hasSize(2)
        .noneMatch(TurnoSinNadie::faltaProgramar);
  }

  @Test
  @DisplayName("Una sede que no pide agentes en ese turno no cuenta")
  void noPideAgentes() {
    List<Sede> sedes = List.of(sede(1, 1, 0), sede(2, 0, 0));
    assertThat(enCorto(avisos(SABADO, sedes, Set.of(), Map.of())))
        .containsExactly(
            "EN_CURSO · día del sábado 02/01 · 1/1 · falta programar",
            "DESPUES · día del domingo 03/01 · 1/1 · falta programar",
            "DESPUES · día del lunes 04/01 · 1/1 · falta programar",
            "DESPUES · día del martes 05/01 · 1/1 · falta programar");
    assertThat(avisos(SABADO, List.of(), Set.of(), Map.of())).isEmpty();
  }

  @Test
  @DisplayName("De madrugada el turno en curso es la noche del día anterior")
  void madrugada() {
    List<TurnoSinNadie> r =
        avisos(lima("2027-01-02", "02:00"), CUATRO, plazas(1, 2, 3, 4), Map.of());
    assertThat(enCorto(r).subList(0, 2))
        .containsExactly(
            "EN_CURSO · noche del viernes 01/01 · 4/4 · falta programar",
            "SIGUIENTE · día del sábado 02/01 · 4/4 · falta programar");
    assertThat(r.get(0).fecha()).isEqualTo("2027-01-01");
  }

  @Test
  @DisplayName("El turno cambia a la hora exacta, y siempre se miran 3 días hacia adelante")
  void turnosQueSeMiran() {
    Turnos.TurnoOperativo antes =
        ServicioTurnosSinNadie.cuales(TURNOS, lima("2027-01-02", "18:59")).get(0);
    assertThat(antes)
        .isEqualTo(new Turnos.TurnoOperativo(LocalDate.parse("2027-01-02"), Turnos.Turno.DIURNO));
    List<Turnos.TurnoOperativo> r =
        ServicioTurnosSinNadie.cuales(TURNOS, lima("2027-01-02", "19:00"));
    assertThat(r.get(0))
        .isEqualTo(new Turnos.TurnoOperativo(LocalDate.parse("2027-01-02"), Turnos.Turno.NOCTURNO));
    assertThat(r).hasSize(7).doesNotHaveDuplicates();
    assertThat(TURNOS.inicio(r.get(6))).isEqualTo(lima("2027-01-05", "19:00"));
  }

  @Test
  @DisplayName("El feriado va con su nombre")
  void feriado() {
    List<TurnoSinNadie> r =
        ServicioTurnosSinNadie.calcular(
            ServicioTurnosSinNadie.cuales(TURNOS, lima("2026-12-31", "20:00")),
            CUATRO,
            plazas(1, 2, 3, 4),
            Map.of(LocalDate.parse("2026-12-31"), plazas(1, 2, 3, 4)),
            Map.of(LocalDate.parse("2027-01-01"), "Año Nuevo"));
    assertThat(r.get(0).texto()).isEqualTo("día del viernes 01/01");
    assertThat(r.get(0).cuando()).isEqualTo("SIGUIENTE");
    assertThat(r.get(0).feriado()).isEqualTo("Año Nuevo");
    assertThat(r.get(2).feriado()).isNull();
  }
}
