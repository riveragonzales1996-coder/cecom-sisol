package pe.sisol.cecom.tareo;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.dominio.NombreCorto;
import pe.sisol.cecom.dominio.Turnos;
import pe.sisol.cecom.tareo.TareoRepositorio.Extra;
import pe.sisol.cecom.tareo.TareoRepositorio.Libre;
import pe.sisol.cecom.tareo.TareoRepositorio.Persona;
import pe.sisol.cecom.tareo.TareoRepositorio.SedeOpcion;
import pe.sisol.cecom.tareo.TareoRepositorio.Turno;

/**
 * Tareo de asistencia (F1.6, D49 y D53): una fila por persona y una columna por cada día del mes.
 * No se escribe a mano: el SERVIDOR lo calcula con la hora real de cada relevo validado.
 *
 * <ul>
 *   <li>Trabajado: su relevo fue validado. Ingreso = hora de la validación. Salida = cuando llega
 *       su relevo, es decir, la primera llegada validada del turno siguiente en esa sede (D115); si
 *       hizo doble turno, el fin de su turno más las horas autorizadas; si nadie lo relevó, el fin
 *       de su turno (marcada como estimada).
 *   <li>Falta: tenía turno y no llegó (el turno terminó sin relevo validado, o el puesto lo cubrió
 *       otra persona).
 *   <li>Día libre: descanso, permiso, descanso médico, vacaciones o feriado libre.
 *   <li>Doble turno: cada uno suma un día extra («total de días» = trabajados + dobles, D59).
 * </ul>
 *
 * <p>Lo ve quien tiene TAREO_VER; el supervisor, solo a los agentes de su zona. A quien no puede
 * corregir el tareo, el permiso y el descanso médico se le muestran juntos (D116).
 */
@Service
public class ServicioTareo {

  private static final DateTimeFormatter HORA = DateTimeFormatter.ofPattern("HH:mm");
  private static final String[] LETRAS = {"L", "M", "M", "J", "V", "S", "D"};

  /** Lo que pasó con una persona un día. */
  public record Celda(
      String estado,
      String turno,
      String sede,
      String ingreso,
      String salida,
      boolean salidaEstimada,
      boolean feriado,
      Integer horasExtra,
      boolean cobertura,
      String sedeExtra) {}

  public record Totales(
      int trabajados,
      int descansos,
      int faltas,
      Integer permisos,
      Integer descansosMedicos,
      int permisosYMedicos,
      int vacaciones,
      int feriadosLibres,
      int feriadosTrabajados,
      int doblesTurnos,
      int coberturas,
      int totalDias) {}

  public record Fila(
      long id,
      String nombre,
      String tipo,
      Short sedeId,
      String sede,
      String turno,
      String zona,
      boolean activo,
      List<Celda> dias,
      Totales totales) {}

  public record DiaMes(int numero, String letra, String feriado, boolean futuro) {}

  public record Tareo(
      String mes,
      String hoy,
      List<DiaMes> dias,
      List<SedeOpcion> sedes,
      List<Fila> filas,
      boolean detalleCompleto,
      boolean puedoCorregir) {}

  private final TareoRepositorio repo;
  private final Clock reloj;

  public ServicioTareo(TareoRepositorio repo, Clock reloj) {
    this.repo = repo;
    this.reloj = reloj;
  }

  @Transactional(readOnly = true)
  public Tareo tareo(UsuarioActual quien, String mesTexto, String sedeFiltro) {
    if (!quien.puede("TAREO_VER")) {
      throw new ErrorDeNegocio(403, "No tienes permiso para ver el tareo.");
    }
    Instant ahora = reloj.instant();
    LocalDate hoy = ahora.atZone(Turnos.LIMA).toLocalDate();
    YearMonth mes = mes(mesTexto, hoy);
    LocalDate desde = mes.atDay(1);
    LocalDate hasta = mes.atEndOfMonth();
    boolean detalle = quien.puede("TAREO_CORREGIR");

    Short sedeElegida = null;
    boolean soloDescanseros = "DESC".equals(sedeFiltro);
    if (sedeFiltro != null && !sedeFiltro.isBlank() && !soloDescanseros) {
      try {
        sedeElegida = Short.valueOf(sedeFiltro.strip());
      } catch (NumberFormatException e) {
        throw ErrorDeNegocio.invalido("Elige una sede de la lista.");
      }
    }

    Map<LocalDate, String> feriados = repo.feriados(desde, hasta);
    Map<String, Turno> turnoDe = new HashMap<>();
    Map<Long, Boolean> enLaSede = new HashMap<>();
    // Doble turno para cubrir un puesto sin asignar (D121): horas extras cuando llegó al puesto.
    Map<String, Integer> horasDeCobertura = new HashMap<>();
    Map<String, String> sedeDeCobertura = new HashMap<>();
    for (Turno t : repo.turnos(desde, hasta.plusDays(1))) {
      if (t.coberturaHoras() != null) {
        boolean llego =
            "VALIDADO".equals(t.relevoEstado())
                || "VALIDADO_CON_EXCEPCION".equals(t.relevoEstado());
        if (llego) {
          horasDeCobertura.merge(
              t.agenteId() + "|" + t.fecha() + "|" + t.turno(), t.coberturaHoras(), Integer::sum);
          sedeDeCobertura.put(t.agenteId() + "|" + t.fecha(), NombreCorto.deSede(t.sedeNombre()));
          if (sedeElegida != null && sedeElegida.equals(t.sedeId())) {
            enLaSede.put(t.agenteId(), true);
          }
        }
        continue;
      }
      if (t.fecha().isAfter(hasta)) {
        continue;
      }
      String clave = t.agenteId() + "|" + t.fecha();
      Turno previo = turnoDe.get(clave);
      // Si un día tuviera más de un turno, manda el puesto en una sede sobre el retén.
      if (previo == null || ("RETEN".equals(previo.tipo()) && !"RETEN".equals(t.tipo()))) {
        turnoDe.put(clave, t);
      }
      if (sedeElegida != null
          && (sedeElegida.equals(t.sedeId()) || sedeElegida.equals(t.sedeDespachoId()))) {
        enLaSede.put(t.agenteId(), true);
      }
    }
    Map<String, Libre> libreDe = new HashMap<>();
    for (Libre l : repo.libres(desde, hasta)) {
      libreDe.put(l.agenteId() + "|" + l.fecha(), l);
    }
    // Un día más: el doble turno o el relevo de quien trabajó la última noche del mes.
    Map<String, Integer> extraDe = new HashMap<>();
    for (Extra x : repo.extras(desde, hasta.plusDays(1))) {
      extraDe.merge(x.agenteId() + "|" + x.fecha() + "|" + x.turno(), x.horas(), Integer::sum);
    }
    horasDeCobertura.forEach((clave, horas) -> extraDe.merge(clave, horas, Integer::sum));
    Map<String, Instant> llegadas = repo.primerasLlegadas(desde, hasta.plusDays(1));

    List<DiaMes> dias = new ArrayList<>();
    for (int d = 1; d <= mes.lengthOfMonth(); d++) {
      LocalDate f = mes.atDay(d);
      dias.add(
          new DiaMes(d, LETRAS[f.getDayOfWeek().getValue() - 1], feriados.get(f), f.isAfter(hoy)));
    }

    List<Fila> filas = new ArrayList<>();
    for (Persona p : repo.personas(desde, hasta, quien.zonaLimitada())) {
      if (soloDescanseros && !"DESCANSERO".equals(p.tipo())) {
        continue;
      }
      if (sedeElegida != null && !sedeElegida.equals(p.sedeId()) && !enLaSede.containsKey(p.id())) {
        continue;
      }
      List<Celda> celdas = new ArrayList<>();
      int trabajados = 0;
      int descansos = 0;
      int faltas = 0;
      int permisos = 0;
      int medicos = 0;
      int vacaciones = 0;
      int feriadosLibres = 0;
      int feriadosTrabajados = 0;
      int dobles = 0;
      int coberturas = 0;
      for (int d = 1; d <= mes.lengthOfMonth(); d++) {
        LocalDate f = mes.atDay(d);
        boolean esFeriado = feriados.containsKey(f);
        Turno t = turnoDe.get(p.id() + "|" + f);
        Libre l = libreDe.get(p.id() + "|" + f);
        String estado = null;
        String turno = null;
        String sede = null;
        Instant ingreso = null;
        Short sedeDeTrabajo = null;
        if (t != null) {
          turno = t.turno();
          if ("RETEN".equals(t.tipo())) {
            if (t.llegadaReten() != null) {
              estado = "TRABAJADO";
              sede = NombreCorto.deSede(t.sedeDespachoNombre());
              sedeDeTrabajo = t.sedeDespachoId();
              ingreso = t.llegadaReten();
            } else {
              estado = ahora.isBefore(t.inicio()) ? "PROGRAMADO" : "RETEN";
            }
          } else {
            sede = NombreCorto.deSede(t.sedeNombre());
            String relevo = t.relevoEstado();
            if ("VALIDADO".equals(relevo) || "VALIDADO_CON_EXCEPCION".equals(relevo)) {
              estado = "TRABAJADO";
              sedeDeTrabajo = t.sedeId();
              ingreso = t.validadoEn();
            } else if (relevo != null && relevo.startsWith("CUBIERTO")) {
              estado = "FALTA";
            } else if (!ahora.isBefore(t.fin())) {
              estado = "FALTA";
            } else {
              estado = ahora.isBefore(t.inicio()) ? "PROGRAMADO" : "EN_CURSO";
            }
          }
        } else if (l != null) {
          estado =
              switch (l.tipo()) {
                case "DESCANSO" -> "DESCANSO";
                case "VACACIONES" -> "VACACIONES";
                case "FERIADO" -> "FERIADO_LIBRE";
                case "PERMISO" -> detalle ? "PERMISO" : "PERMISO_O_MEDICO";
                default -> detalle ? "DESCANSO_MEDICO" : "PERMISO_O_MEDICO";
              };
        }
        Integer horasExtra = null;
        for (String tx : List.of("DIURNO", "NOCTURNO")) {
          Integer h = extraDe.get(p.id() + "|" + f + "|" + tx);
          if (h != null) {
            horasExtra = horasExtra == null ? h : horasExtra + h;
            dobles++;
          }
        }
        if (estado == null && horasExtra != null) {
          estado = "DOBLE_TURNO";
        }
        Instant salida = null;
        boolean estimada = false;
        if ("TRABAJADO".equals(estado) && ingreso != null && t != null) {
          boolean diurno = "DIURNO".equals(t.turno());
          LocalDate f2 = diurno ? f : f.plusDays(1);
          String t2 = diurno ? "NOCTURNO" : "DIURNO";
          Integer sigue = extraDe.get(p.id() + "|" + f2 + "|" + t2);
          Instant relevo = llegadas.get(sedeDeTrabajo + "|" + f2 + "|" + t2);
          if (sigue != null) {
            salida = t.fin().plus(Duration.ofHours(sigue));
          } else if (relevo != null && relevo.isAfter(ingreso)) {
            salida = relevo;
          } else if (!ahora.isBefore(t.fin())) {
            salida = t.fin();
            estimada = true;
          }
        }
        // Cobertura autorizada de un puesto sin asignar (D113): se marca en el día.
        boolean cubrio = t != null && t.cobertura() && !"RETEN".equals(t.tipo());
        if (cubrio && "TRABAJADO".equals(estado)) {
          coberturas++;
        }
        if (estado != null) {
          switch (estado) {
            case "TRABAJADO", "RETEN" -> {
              trabajados++;
              if (esFeriado) {
                feriadosTrabajados++;
              }
            }
            case "FALTA" -> faltas++;
            case "DESCANSO" -> descansos++;
            case "VACACIONES" -> vacaciones++;
            case "FERIADO_LIBRE" -> feriadosLibres++;
            default -> {
              // programado, en curso o doble turno: no suma aquí
            }
          }
        }
        if (l != null && t == null) {
          if ("PERMISO".equals(l.tipo())) {
            permisos++;
          } else if ("DESCANSO_MEDICO".equals(l.tipo())) {
            medicos++;
          }
        }
        celdas.add(
            new Celda(
                estado,
                turno,
                sede,
                hora(ingreso),
                hora(salida),
                estimada,
                esFeriado,
                horasExtra,
                cubrio,
                horasExtra == null ? null : sedeDeCobertura.get(p.id() + "|" + f)));
      }
      filas.add(
          new Fila(
              p.id(),
              p.nombre(),
              p.tipo(),
              p.sedeId(),
              p.sede() == null ? null : NombreCorto.deSede(p.sede()),
              p.turno(),
              p.zona(),
              p.activo(),
              celdas,
              new Totales(
                  trabajados,
                  descansos,
                  faltas,
                  detalle ? Integer.valueOf(permisos) : null,
                  detalle ? Integer.valueOf(medicos) : null,
                  permisos + medicos,
                  vacaciones,
                  feriadosLibres,
                  feriadosTrabajados,
                  dobles,
                  coberturas,
                  trabajados + dobles)));
    }
    return new Tareo(
        mes.toString(),
        hoy.toString(),
        dias,
        repo.sedes(quien.zonaLimitada()),
        filas,
        detalle,
        detalle);
  }

  private static String hora(Instant i) {
    return i == null ? null : HORA.format(i.atZone(Turnos.LIMA));
  }

  /** El mes pedido (AAAA-MM) o, si no se indica, el actual. Desde 2024 hasta dos meses adelante. */
  private static YearMonth mes(String texto, LocalDate hoy) {
    YearMonth actual = YearMonth.from(hoy);
    if (texto == null || texto.isBlank()) {
      return actual;
    }
    YearMonth m;
    try {
      m = YearMonth.parse(texto.strip());
    } catch (DateTimeParseException e) {
      throw ErrorDeNegocio.invalido("Elige un mes válido.");
    }
    if (m.isBefore(YearMonth.of(2024, 1)) || m.isAfter(actual.plusMonths(2))) {
      throw ErrorDeNegocio.invalido("El tareo se puede ver desde 2024 hasta dos meses adelante.");
    }
    return m;
  }
}
