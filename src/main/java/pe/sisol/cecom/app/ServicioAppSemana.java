package pe.sisol.cecom.app;

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.app.SemanaRepositorio.Libre;
import pe.sisol.cecom.app.SemanaRepositorio.Programado;
import pe.sisol.cecom.dominio.Turnos;

/**
 * «Mi semana» (F2.5, D38): lo que el agente tiene programado hoy y los 7 días siguientes (D209).
 * Empieza en el día operativo de este momento: de madrugada, el turno de noche que empezó ayer
 * todavía es «hoy» para quien lo está trabajando. Solo lo suyo y sin datos de otras personas.
 *
 * <p>D251: si un día tiene dos turnos (uno de día y otro de noche, por ejemplo al cubrir un puesto
 * sin asignar), salen los dos, primero el que empieza antes. Antes salía solo uno y el agente no
 * veía el otro.
 */
@Service
public class ServicioAppSemana {

  /** Días que se muestran después de hoy (D209). */
  public static final int DIAS_SIGUIENTES = 7;

  private static final DateTimeFormatter HORA = DateTimeFormatter.ofPattern("HH:mm");

  /**
   * Un día de su programación.
   *
   * @param que TURNO, RETEN, DESCANSO, PERMISO, DESCANSO_MEDICO, VACACIONES, FERIADO_LIBRE o
   *     SIN_PROGRAMAR
   * @param texto lo mismo, en palabras (por ejemplo, «Turno de noche»)
   * @param turno DIURNO o NOCTURNO (solo turno o retén)
   * @param inicio hora de entrada (HH:mm, hora de Lima)
   * @param fin hora de salida (HH:mm; de noche, al día siguiente)
   * @param sede la sede del turno (o a la que enviaron al retén)
   * @param zona la zona del retén
   * @param feriado el nombre del feriado, si ese día lo es
   */
  public record DiaVista(
      String fecha,
      String que,
      String texto,
      String turno,
      String inicio,
      String fin,
      String sede,
      String direccion,
      String zona,
      String feriado) {}

  public record SemanaVista(String hoy, List<DiaVista> dias) {}

  private final SemanaRepositorio repo;
  private final Turnos turnos;

  public ServicioAppSemana(SemanaRepositorio repo, Turnos turnos) {
    this.repo = repo;
    this.turnos = turnos;
  }

  @Transactional(readOnly = true)
  public SemanaVista semana(AgenteActual quien, Instant ahora) {
    LocalDate desde = turnos.de(ahora).fechaOperativa();
    LocalDate hoy = ahora.atZone(Turnos.LIMA).toLocalDate();
    LocalDate hasta = hoy.plusDays(DIAS_SIGUIENTES);
    // Los turnos de cada día, en el orden en que empiezan (la consulta ya los trae así). La base
    // admite como mucho dos por día: uno de día y otro de noche.
    Map<LocalDate, List<Programado>> turnosDe = new HashMap<>();
    for (Programado p : repo.programados(quien.agenteId(), desde, hasta)) {
      turnosDe.computeIfAbsent(p.fecha(), f -> new ArrayList<>()).add(p);
    }
    Map<LocalDate, Libre> libreDe = new HashMap<>();
    for (Libre l : repo.libres(quien.agenteId(), desde, hasta)) {
      libreDe.put(l.fecha(), l);
    }
    Map<LocalDate, String> feriados = repo.feriados(desde, hasta);
    List<DiaVista> dias = new ArrayList<>();
    for (LocalDate f = desde; !f.isAfter(hasta); f = f.plusDays(1)) {
      List<Programado> turnosDelDia = turnosDe.get(f);
      Libre l = libreDe.get(f);
      String feriado = feriados.get(f);
      if (turnosDelDia != null) {
        for (Programado p : turnosDelDia) {
          boolean reten = "RETEN".equals(p.tipo());
          boolean diurno = "DIURNO".equals(p.turno());
          dias.add(
              new DiaVista(
                  f.toString(),
                  reten ? "RETEN" : "TURNO",
                  (reten ? "Retén" : "Turno") + (diurno ? " de día" : " de noche"),
                  p.turno(),
                  hora(p.inicio()),
                  hora(p.fin()),
                  p.sede(),
                  p.sede() == null ? null : p.direccion(),
                  reten ? nombreZona(p.zona()) : null,
                  feriado));
        }
      } else if (l != null) {
        String que = "FERIADO".equals(l.tipo()) ? "FERIADO_LIBRE" : l.tipo();
        dias.add(
            new DiaVista(
                f.toString(), que, textoLibre(que), null, null, null, null, null, null, feriado));
      } else {
        dias.add(
            new DiaVista(
                f.toString(),
                "SIN_PROGRAMAR",
                "Sin programar",
                null,
                null,
                null,
                null,
                null,
                null,
                feriado));
      }
    }
    return new SemanaVista(hoy.toString(), List.copyOf(dias));
  }

  private static String hora(Instant i) {
    return i == null ? null : HORA.format(i.atZone(Turnos.LIMA));
  }

  private static String textoLibre(String que) {
    return switch (que) {
      case "DESCANSO" -> "Descanso";
      case "PERMISO" -> "Permiso";
      case "DESCANSO_MEDICO" -> "Descanso médico";
      case "VACACIONES" -> "Vacaciones";
      case "FERIADO_LIBRE" -> "Feriado libre";
      default -> "Día libre";
    };
  }

  /** NORTE → Norte. */
  static String nombreZona(String codigo) {
    if (codigo == null || codigo.isEmpty()) {
      return null;
    }
    return codigo.substring(0, 1).toUpperCase(Locale.ROOT)
        + codigo.substring(1).toLowerCase(Locale.ROOT);
  }
}
