package pe.sisol.cecom.programacion;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.dominio.NombreCorto;
import pe.sisol.cecom.dominio.Turnos;
import pe.sisol.cecom.programacion.ProgramacionRepositorio.Plaza;
import pe.sisol.cecom.programacion.ProgramacionRepositorio.Sede;

/**
 * Turnos sin nadie programado, para avisarlo en Inicio (D283, hallazgo 208). Si la semana no se
 * programa, a ningún agente le sale «Reportar mi llegada» ni aparece en el mapa, y la consola solo
 * lo mostraba entrando a Programación. Solo lectura.
 *
 * <p>Cuenta igual que la Semana y «Sedes y relevos»: una sede no tiene a nadie si pide agentes en
 * ese turno y no hay ningún puesto programado; no cuenta el retén (es de la zona) ni la cobertura
 * por horas que ya terminó (D273).
 *
 * <p>Una sede sin nadie cuyos titulares ya tienen algo decidido ese día (día libre, retén u otra
 * sede) se avisa en su turno, pero no es que falte programarla.
 */
@Service
public class ServicioTurnosSinNadie {

  /** Con cuánta anticipación se avisa que un turno está sin programar. */
  static final Duration ANTICIPACION = Duration.ofDays(3);

  private static final DateTimeFormatter DIA_MES = DateTimeFormatter.ofPattern("dd/MM");
  private static final List<String> NOMBRE_DIA =
      List.of("lunes", "martes", "miércoles", "jueves", "viernes", "sábado", "domingo");

  /** Una sede que pide agentes en ese turno y no tiene a nadie programado. */
  public record SedeSinNadie(String codigo, String corta) {}

  /**
   * Un turno con sedes sin nadie programado.
   *
   * @param cuando EN_CURSO, SIGUIENTE o DESPUES
   * @param texto el turno en palabras: «día del lunes 04/01»
   * @param feriado el nombre del feriado de ese día, o null
   * @param piden cuántas sedes piden agentes en ese turno
   * @param faltaProgramar si falta casi todo el turno (la semana no se armó) y no solo una sede;
   *     una sede vacía cuyos titulares ya tienen algo decidido ese día no cuenta como falta
   * @param sedes las que no tienen a nadie, por código
   */
  public record TurnoSinNadie(
      String fecha,
      String turno,
      String cuando,
      String texto,
      String feriado,
      int piden,
      boolean faltaProgramar,
      List<SedeSinNadie> sedes) {}

  private final ProgramacionRepositorio repo;
  private final Turnos turnos;

  public ServicioTurnosSinNadie(ProgramacionRepositorio repo, Turnos turnos) {
    this.repo = repo;
    this.turnos = turnos;
  }

  /** El turno en curso, el siguiente y los de los próximos 3 días que haya que programar. */
  @Transactional(readOnly = true)
  public List<TurnoSinNadie> mirar(Instant ahora) {
    List<Turnos.TurnoOperativo> cuales = cuales(turnos, ahora);
    LocalDate desde = cuales.get(0).fechaOperativa();
    LocalDate hasta = cuales.get(cuales.size() - 1).fechaOperativa();
    return calcular(
        cuales,
        repo.sedes(),
        repo.plazasConTitular(),
        repo.plazasDecididas(desde, hasta),
        repo.plazasProgramadas(desde, hasta),
        repo.feriados(desde, hasta));
  }

  /** El turno en curso, el siguiente y los que empiezan dentro de la anticipación. */
  static List<Turnos.TurnoOperativo> cuales(Turnos turnos, Instant ahora) {
    List<Turnos.TurnoOperativo> r = new ArrayList<>();
    Turnos.TurnoOperativo t = turnos.de(ahora);
    r.add(t);
    t = Turnos.siguiente(t);
    Instant limite = ahora.plus(ANTICIPACION);
    do {
      r.add(t);
      t = Turnos.siguiente(t);
    } while (!turnos.inicio(t).isAfter(limite));
    return r;
  }

  /**
   * Los turnos por avisar, en orden. Del turno en curso y del siguiente se avisa cada sede sin
   * nadie. De los demás, solo si falta programar el turno: así no se repite por varios días una
   * sede que todavía no tiene agentes. Un feriado que se dejó libre para todos no se avisa.
   *
   * @param conTitular plazas (sede y turno) que tienen un titular propio
   * @param decididas plazas con algo decidido para todos sus titulares, por fecha; el valor dice si
   *     alguno tiene «Feriado libre»
   * @param programadas plazas con alguien programado, por fecha
   */
  static List<TurnoSinNadie> calcular(
      List<Turnos.TurnoOperativo> cuales,
      List<Sede> sedes,
      Set<Plaza> conTitular,
      Map<LocalDate, Map<Plaza, Boolean>> decididas,
      Map<LocalDate, Set<Plaza>> programadas,
      Map<LocalDate, String> feriados) {
    List<TurnoSinNadie> r = new ArrayList<>();
    for (int i = 0; i < cuales.size(); i++) {
      LocalDate f = cuales.get(i).fechaOperativa();
      String turno = cuales.get(i).turno().name();
      Set<Plaza> hay = programadas.getOrDefault(f, Set.of());
      Map<Plaza, Boolean> decidido = decididas.getOrDefault(f, Map.of());
      int piden = 0;
      int suyas = 0;
      int suyasSinNadie = 0;
      List<SedeSinNadie> sinNadie = new ArrayList<>();
      for (Sede s : sedes) {
        if (s.pide(turno) == 0) {
          continue;
        }
        piden++;
        Plaza plaza = new Plaza(s.id(), turno);
        boolean vacia = !hay.contains(plaza);
        if (vacia) {
          sinNadie.add(new SedeSinNadie(s.codigo(), NombreCorto.deSede(s.nombre())));
        }
        if (conTitular.contains(plaza) && !(vacia && decidido.containsKey(plaza))) {
          suyas++;
          suyasSinNadie += vacia ? 1 : 0;
        }
      }
      boolean ninguna = sinNadie.size() == piden;
      // Se mira contra las sedes que tienen titular en ese turno, sin las vacías por decisión: si a
      // la mitad o más le falta, no se armó la semana. Basta con programar a una persona para que
      // ya no sean todas.
      boolean falta = !sinNadie.isEmpty() && (ninguna || (suyas > 0 && suyasSinNadie * 2 >= suyas));
      // Nadie trabaja, no queda titular por programar y a la mayoría (de día y de noche) se le dejó
      // el feriado libre: es lo que se decidió. Ante la duda se avisa: callar de más es peor.
      long feriadoLibre = decidido.values().stream().filter(v -> v).count();
      boolean aProposito =
          ninguna && suyas == 0 && feriados.containsKey(f) && feriadoLibre * 2 > conTitular.size();
      if (sinNadie.isEmpty() || aProposito || (i > 1 && !falta)) {
        continue;
      }
      r.add(
          new TurnoSinNadie(
              f.toString(),
              turno,
              i == 0 ? "EN_CURSO" : i == 1 ? "SIGUIENTE" : "DESPUES",
              enPalabras(cuales.get(i)),
              feriados.get(f),
              piden,
              falta,
              List.copyOf(sinNadie)));
    }
    return r;
  }

  /** «día del lunes 04/01», «noche del miércoles 30/12». */
  private static String enPalabras(Turnos.TurnoOperativo t) {
    LocalDate f = t.fechaOperativa();
    return (t.turno() == Turnos.Turno.DIURNO ? "día" : "noche")
        + " del "
        + NOMBRE_DIA.get(f.getDayOfWeek().getValue() - 1)
        + " "
        + DIA_MES.format(f);
  }
}
