package pe.sisol.cecom.dominio;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

/**
 * Pulso nocturno: rondas 00:00, 02:30 y 05:00 (hora de Lima) del turno nocturno. Un pulso solo se
 * acepta con una lectura reciente, confiable y dentro de la geocerca.
 */
public final class ReglasPulso {

  public static final List<LocalTime> RONDAS =
      List.of(LocalTime.of(0, 0), LocalTime.of(2, 30), LocalTime.of(5, 0));

  public enum Motivo {
    FUERA_GEOCERCA,
    LECTURA_ANTIGUA,
    BAJA_PRECISION,
    SIN_LECTURA,
    FUERA_DE_VENTANA
  }

  public enum EstadoRonda {
    NO_INICIADA,
    EN_CURSO,
    CUMPLIDA,
    OMITIDA
  }

  private final int toleranciaMin;
  private final int lecturaMaxEdadMin;

  public ReglasPulso(int toleranciaMin, int lecturaMaxEdadMin) {
    this.toleranciaMin = toleranciaMin;
    this.lecturaMaxEdadMin = lecturaMaxEdadMin;
  }

  public static ReglasPulso porDefecto() {
    return new ReglasPulso(10, 3);
  }

  /**
   * Instante de una ronda del turno nocturno de una fecha operativa (las rondas son al día
   * siguiente).
   */
  public Instant horaRonda(LocalDate fechaOperativaNocturno, LocalTime ronda) {
    if (!RONDAS.contains(ronda)) {
      throw new IllegalArgumentException("Ronda inexistente");
    }
    return fechaOperativaNocturno.plusDays(1).atTime(ronda).atZone(Turnos.LIMA).toInstant();
  }

  /**
   * Estado de una ronda. A los 10 minutos EXACTOS sin pulso ya es OMITIDA (alarma). Suposición a
   * confirmar: el pulso vale desde la hora de la ronda hasta antes de +10 min.
   */
  public EstadoRonda estado(Instant horaRonda, Instant ahora, boolean hayPulsoAceptado) {
    if (hayPulsoAceptado) {
      return EstadoRonda.CUMPLIDA;
    }
    if (ahora.isBefore(horaRonda)) {
      return EstadoRonda.NO_INICIADA;
    }
    return ahora.isBefore(horaRonda.plus(Duration.ofMinutes(toleranciaMin)))
        ? EstadoRonda.EN_CURSO
        : EstadoRonda.OMITIDA;
  }

  /**
   * Decide si un pulso se acepta. Devuelve null si se acepta, o el motivo de rechazo.
   *
   * @param lectura resultado de la última lectura del agente (puede ser null)
   * @param horaLectura hora del celular de esa lectura
   * @param horaPulso hora de recepción del pulso en el servidor
   */
  public Motivo evaluar(
      Instant horaRonda, Instant horaPulso, ReglasGps.Resultado lectura, Instant horaLectura) {
    if (horaPulso.isBefore(horaRonda)
        || !horaPulso.isBefore(horaRonda.plus(Duration.ofMinutes(toleranciaMin)))) {
      return Motivo.FUERA_DE_VENTANA;
    }
    if (lectura == null || horaLectura == null) {
      return Motivo.SIN_LECTURA;
    }
    if (Duration.between(horaLectura, horaPulso)
            .abs()
            .compareTo(Duration.ofMinutes(lecturaMaxEdadMin))
        > 0) {
      return Motivo.LECTURA_ANTIGUA;
    }
    if (!lectura.confiable()) {
      return Motivo.BAJA_PRECISION;
    }
    if (lectura.estado() != EstadoGps.EN_PUESTO) {
      return Motivo.FUERA_GEOCERCA;
    }
    return null;
  }
}
