package pe.sisol.cecom.dominio;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Collections;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Turnos, fecha operativa y ventana de relevo. Toda la hora sale del reloj del SERVIDOR.
 *
 * <p>Fecha operativa: el turno nocturno del día D va de D 19:00 a D+1 07:00 (hora de Lima), con el
 * horario por defecto. Desde D219 el horario se puede cambiar desde la consola, desde el día
 * siguiente; los turnos ya pasados conservan su horario.
 */
public final class Turnos {

  public static final ZoneId LIMA = ZoneId.of("America/Lima");

  /**
   * Desde cuánto antes del turno se puede marcar la llegada (D265): hay sedes que se relevan a las
   * 06:00 o a las 06:30 para el turno de las 07:00.
   */
  public static final Duration LLEGADA_DESDE = Duration.ofMinutes(60);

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

  /** Horario de los turnos desde una fecha operativa (D219). */
  public record Horario(LocalTime inicioDiurno, LocalTime inicioNocturno) {
    public Horario {
      Objects.requireNonNull(inicioDiurno);
      Objects.requireNonNull(inicioNocturno);
      if (!inicioDiurno.isBefore(inicioNocturno)) {
        throw new IllegalArgumentException("El diurno debe iniciar antes que el nocturno");
      }
    }
  }

  /**
   * Horarios vigentes por fecha operativa (D219): cada uno vale desde su fecha hasta el siguiente.
   * El turno nocturno de D termina cuando empieza el diurno de D+1, con el horario de D+1.
   */
  private volatile NavigableMap<LocalDate, Horario> horarios;

  public Turnos(LocalTime inicioDiurno, LocalTime inicioNocturno) {
    this.horarios = soloUno(new Horario(inicioDiurno, inicioNocturno));
  }

  private static NavigableMap<LocalDate, Horario> soloUno(Horario h) {
    TreeMap<LocalDate, Horario> m = new TreeMap<>();
    m.put(LocalDate.MIN, h);
    return Collections.unmodifiableNavigableMap(m);
  }

  public static Turnos porDefecto() {
    return new Turnos(LocalTime.of(7, 0), LocalTime.of(19, 0));
  }

  /**
   * Reemplaza los horarios (los lee de la base el servicio de horarios). El primero vale también
   * para todas las fechas anteriores a él.
   */
  public void usar(Map<LocalDate, Horario> nuevos) {
    if (nuevos == null || nuevos.isEmpty()) {
      return;
    }
    TreeMap<LocalDate, Horario> m = new TreeMap<>(nuevos);
    m.put(LocalDate.MIN, m.firstEntry().getValue());
    this.horarios = Collections.unmodifiableNavigableMap(m);
  }

  /** Horario que rige en una fecha operativa. */
  public Horario horario(LocalDate fechaOperativa) {
    return horarios.floorEntry(fechaOperativa).getValue();
  }

  /** ¿A qué fecha operativa y turno pertenece un instante? */
  public TurnoOperativo de(Instant instante) {
    ZonedDateTime l = instante.atZone(LIMA);
    LocalTime t = l.toLocalTime();
    Horario h = horario(l.toLocalDate());
    if (!t.isBefore(h.inicioDiurno()) && t.isBefore(h.inicioNocturno())) {
      return new TurnoOperativo(l.toLocalDate(), Turno.DIURNO);
    }
    if (!t.isBefore(h.inicioNocturno())) {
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

  /** Turno inmediatamente siguiente: el de quien llega a relevar. */
  public static TurnoOperativo siguiente(TurnoOperativo t) {
    return t.turno() == Turno.DIURNO
        ? new TurnoOperativo(t.fechaOperativa(), Turno.NOCTURNO)
        : new TurnoOperativo(t.fechaOperativa().plusDays(1), Turno.DIURNO);
  }

  public Instant inicio(TurnoOperativo t) {
    Horario h = horario(t.fechaOperativa());
    LocalTime hora = t.turno() == Turno.DIURNO ? h.inicioDiurno() : h.inicioNocturno();
    return t.fechaOperativa().atTime(hora).atZone(LIMA).toInstant();
  }

  public Instant fin(TurnoOperativo t) {
    if (t.turno() == Turno.DIURNO) {
      return t.fechaOperativa()
          .atTime(horario(t.fechaOperativa()).inicioNocturno())
          .atZone(LIMA)
          .toInstant();
    }
    LocalDate siguiente = t.fechaOperativa().plusDays(1);
    return siguiente.atTime(horario(siguiente).inicioDiurno()).atZone(LIMA).toInstant();
  }

  /**
   * Turno que la consola propone: el que corresponde a la hora actual, o el siguiente desde 10
   * minutos antes de su inicio.
   */
  public TurnoOperativo propuesto(Instant ahora) {
    return de(ahora.plus(Duration.ofMinutes(10)));
  }

  /** El turno en curso, o el que empieza si ya se puede marcar la llegada a él (D265). */
  public TurnoOperativo porEmpezar(Instant ahora) {
    return de(ahora.plus(LLEGADA_DESDE));
  }

  /**
   * Fase de la ventana de relevo. Se cuentan minutos enteros desde el inicio del turno, redondeando
   * hacia abajo (05:59:59 es −61; 07:10:59 es +10; 07:11:00 es +11). Fase 1: −60…+10 · Fase 2:
   * +11…+20 · Fase 3: +21 en adelante.
   */
  public Fase fase(TurnoOperativo t, Instant ahora) {
    long segundos = Duration.between(inicio(t), ahora).getSeconds();
    long minutos = Math.floorDiv(segundos, 60);
    if (minutos < -LLEGADA_DESDE.toMinutes()) {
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
