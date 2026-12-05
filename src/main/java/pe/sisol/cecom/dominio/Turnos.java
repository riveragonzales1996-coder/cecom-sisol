package pe.sisol.cecom.dominio;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Objects;

/**
 * Turnos, fecha operativa y ventana de relevo. Toda la hora sale del reloj del SERVIDOR.
 *
 * <p>Fecha operativa: el turno nocturno del día D va de D 19:00 a D+1 07:00 (hora de Lima).
 */
public final class Turnos {

  public static final ZoneId LIMA = ZoneId.of("America/Lima");

  public enum Turno {
    DIURNO,
    NOCTURNO
  }

  public enum Fase {
    ANTES_DE_VENTANA,
    FASE_1,
    FASE_2,
    FASE_3
  }

  public record TurnoOperativo(LocalDate fechaOperativa, Turno turno) {}

  private final LocalTime inicioDiurno;
  private final LocalTime inicioNocturno;

  public Turnos(LocalTime inicioDiurno, LocalTime inicioNocturno) {
    this.inicioDiurno = Objects.requireNonNull(inicioDiurno);
    this.inicioNocturno = Objects.requireNonNull(inicioNocturno);
    if (!inicioDiurno.isBefore(inicioNocturno)) {
      throw new IllegalArgumentException("El diurno debe iniciar antes que el nocturno");
    }
  }

  public static Turnos porDefecto() {
    return new Turnos(LocalTime.of(7, 0), LocalTime.of(19, 0));
  }

  /** ¿A qué fecha operativa y turno pertenece un instante? */
  public TurnoOperativo de(Instant instante) {
    ZonedDateTime l = instante.atZone(LIMA);
    LocalTime t = l.toLocalTime();
    if (!t.isBefore(inicioDiurno) && t.isBefore(inicioNocturno)) {
      return new TurnoOperativo(l.toLocalDate(), Turno.DIURNO);
    }
    if (!t.isBefore(inicioNocturno)) {
      return new TurnoOperativo(l.toLocalDate(), Turno.NOCTURNO);
    }
    return new TurnoOperativo(l.toLocalDate().minusDays(1), Turno.NOCTURNO);
  }

  /** Turno inmediatamente anterior: el de quien sale (y puede quedarse en doble turno). */
  public static TurnoOperativo anterior(TurnoOperativo t) {
    return t.turno() == Turno.DIURNO
        ? new TurnoOperativo(t.fechaOperativa().minusDays(1), Turno.NOCTURNO)
        : new TurnoOperativo(t.fechaOperativa(), Turno.DIURNO);
  }

  public Instant inicio(TurnoOperativo t) {
    LocalTime h = t.turno() == Turno.DIURNO ? inicioDiurno : inicioNocturno;
    return t.fechaOperativa().atTime(h).atZone(LIMA).toInstant();
  }

  public Instant fin(TurnoOperativo t) {
    return t.turno() == Turno.DIURNO
        ? t.fechaOperativa().atTime(inicioNocturno).atZone(LIMA).toInstant()
        : t.fechaOperativa().plusDays(1).atTime(inicioDiurno).atZone(LIMA).toInstant();
  }

  /**
   * Turno que la consola propone: el que corresponde a la hora actual, o el siguiente si ya se
   * abrió su ventana de relevo (10 minutos antes de su inicio).
   */
  public TurnoOperativo propuesto(Instant ahora) {
    return de(ahora.plus(Duration.ofMinutes(10)));
  }

  /**
   * Fase de la ventana de relevo. Se cuentan minutos enteros desde el inicio del turno, redondeando
   * hacia abajo (06:49:59 es −11; 07:10:59 es +10; 07:11:00 es +11). Fase 1: −10…+10 · Fase 2:
   * +11…+20 · Fase 3: +21 en adelante.
   */
  public Fase fase(TurnoOperativo t, Instant ahora) {
    long segundos = Duration.between(inicio(t), ahora).getSeconds();
    long minutos = Math.floorDiv(segundos, 60);
    if (minutos < -10) {
      return Fase.ANTES_DE_VENTANA;
    }
    if (minutos <= 10) {
      return Fase.FASE_1;
    }
    if (minutos <= 20) {
      return Fase.FASE_2;
    }
    return Fase.FASE_3;
  }
}
