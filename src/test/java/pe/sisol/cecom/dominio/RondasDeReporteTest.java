package pe.sisol.cecom.dominio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Rondas del reporte periódico (F1.7, D139 y D140). */
class RondasDeReporteTest {

  static final Turnos TURNOS = Turnos.porDefecto();
  static final LocalDate DIA = LocalDate.of(2026, 12, 8);

  static List<String> horas(Turnos.Turno turno, int intervalo) {
    Turnos.TurnoOperativo t = new Turnos.TurnoOperativo(DIA, turno);
    return ReglasPulso.rondas(TURNOS.inicio(t), TURNOS.fin(t), intervalo).stream()
        .map(i -> i.atZone(Turnos.LIMA).toLocalTime().toString())
        .toList();
  }

  static Instant a(String hora) {
    return DIA.atTime(LocalTime.parse(hora)).atZone(Turnos.LIMA).toInstant();
  }

  @Test
  @DisplayName("De día cada 180 minutos: 10:00, 13:00 y 16:00; de noche cada 150: 21:30 a 05:00")
  void rondasPorDefecto() {
    assertThat(horas(Turnos.Turno.DIURNO, 180)).containsExactly("10:00", "13:00", "16:00");
    assertThat(horas(Turnos.Turno.NOCTURNO, 150))
        .containsExactly("21:30", "00:00", "02:30", "05:00");
  }

  @Test
  @DisplayName(
      "La ronda que cae justo al final del turno no cuenta; un intervalo inválido, tampoco")
  void bordes() {
    assertThat(horas(Turnos.Turno.DIURNO, 360)).containsExactly("13:00");
    assertThat(horas(Turnos.Turno.DIURNO, 120))
        .containsExactly("09:00", "11:00", "13:00", "15:00", "17:00");
    assertThat(horas(Turnos.Turno.DIURNO, 720)).isEmpty();
    assertThatThrownBy(() -> horas(Turnos.Turno.DIURNO, 0))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName(
      "Un reporte vale desde la hora de la ronda hasta antes de los 10 minutos, con una lectura"
          + " reciente, confiable y dentro de la geocerca")
  void evaluar() {
    ReglasPulso reglas = new ReglasPulso(10, 3);
    Instant ronda = a("10:00");
    assertThat(reglas.evaluar(ronda, a("10:00"), a("09:59"), true, true)).isNull();
    assertThat(reglas.evaluar(ronda, a("10:09"), a("10:08"), true, true)).isNull();
    assertThat(reglas.evaluar(ronda, a("09:59"), a("09:59"), true, true))
        .isEqualTo(ReglasPulso.Motivo.FUERA_DE_VENTANA);
    assertThat(reglas.evaluar(ronda, a("10:10"), a("10:10"), true, true))
        .isEqualTo(ReglasPulso.Motivo.FUERA_DE_VENTANA);
    assertThat(reglas.evaluar(ronda, a("10:05"), null, true, true))
        .isEqualTo(ReglasPulso.Motivo.SIN_LECTURA);
    assertThat(reglas.evaluar(ronda, a("10:05"), a("10:01"), true, true))
        .isEqualTo(ReglasPulso.Motivo.LECTURA_ANTIGUA);
    assertThat(reglas.evaluar(ronda, a("10:05"), a("10:04"), false, true))
        .isEqualTo(ReglasPulso.Motivo.BAJA_PRECISION);
    assertThat(reglas.evaluar(ronda, a("10:05"), a("10:04"), true, false))
        .isEqualTo(ReglasPulso.Motivo.FUERA_GEOCERCA);
    // El estado de la ronda: a los 10 minutos exactos sin reporte ya es omitida.
    assertThat(reglas.estado(ronda, a("09:59"), false))
        .isEqualTo(ReglasPulso.EstadoRonda.NO_INICIADA);
    assertThat(reglas.estado(ronda, a("10:09"), false)).isEqualTo(ReglasPulso.EstadoRonda.EN_CURSO);
    assertThat(reglas.estado(ronda, a("10:10"), false)).isEqualTo(ReglasPulso.EstadoRonda.OMITIDA);
    assertThat(reglas.estado(ronda, a("10:30"), true)).isEqualTo(ReglasPulso.EstadoRonda.CUMPLIDA);
  }
}
