package pe.sisol.cecom.tareo;

import java.text.Normalizer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.dominio.NombreCorto;
import pe.sisol.cecom.dominio.TextoSeguro;
import pe.sisol.cecom.dominio.Turnos;
import pe.sisol.cecom.excel.LibroExcel;
import pe.sisol.cecom.registro.Bitacora;
import pe.sisol.cecom.tareo.TareoRepositorio.Correccion;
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
 *   <li>Trabajado: su relevo fue validado. Ingreso = hora de la validación o, si no tiene celular,
 *       la que escribió quien lo registró a mano (D275). Salida = cuando llega su relevo, es decir,
 *       la primera llegada validada del turno siguiente en esa sede (D115); si hizo doble turno, el
 *       fin de su turno más las horas autorizadas; si nadie lo relevó, el fin de su turno (marcada
 *       como estimada).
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

  /** El primer mes del que hay tareo: no se arma ni se descarga nada anterior. */
  public static final YearMonth PRIMER_MES = YearMonth.of(2024, 1);

  private static final DateTimeFormatter HORA = DateTimeFormatter.ofPattern("HH:mm");
  private static final String[] LETRAS = {"L", "M", "M", "J", "V", "S", "D"};

  /** A quien no tiene celular y nadie le registró el ingreso, junto a su falta (D275). */
  public static final String SIN_REGISTRAR =
      "No tiene celular y nadie registró su ingreso: confirma si vino.";

  /**
   * Lo que pasó con una persona un día.
   *
   * @param aMano si su ingreso lo registró una persona, sin ubicación comprobada (D275)
   * @param sinRegistrar si es una falta de quien no tenía celular y nadie registró su ingreso
   * @param extraAMano si sus horas extras las registró una persona
   */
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
      String sedeExtra,
      boolean corregido,
      String correccion,
      boolean aMano,
      boolean sinRegistrar,
      boolean extraAMano) {

    /** Un día sin nada registrado a mano. */
    public Celda(
        String estado,
        String turno,
        String sede,
        String ingreso,
        String salida,
        boolean salidaEstimada,
        boolean feriado,
        Integer horasExtra,
        boolean cobertura,
        String sedeExtra,
        boolean corregido,
        String correccion) {
      this(
          estado,
          turno,
          sede,
          ingreso,
          salida,
          salidaEstimada,
          feriado,
          horasExtra,
          cobertura,
          sedeExtra,
          corregido,
          correccion,
          false,
          false,
          false);
    }
  }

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
      Totales totales,
      String repetido) {}

  public record DiaMes(
      int numero, String letra, String feriado, boolean futuro, boolean corregible) {}

  /** Lo que envía el administrador para corregir el día de un agente (D123). */
  public record CorreccionDatos(
      Long agenteId, String fecha, String estado, Short sedeId, String turno, String motivo) {}

  /** Una corrección tal como se muestra en el historial del día. */
  public record CorreccionVista(
      String estado,
      String sede,
      String turno,
      String antes,
      String motivo,
      String por,
      String cuando) {}

  public record Tareo(
      String mes,
      String hoy,
      List<DiaMes> dias,
      List<SedeOpcion> sedes,
      List<Fila> filas,
      boolean detalleCompleto,
      boolean puedoCorregir) {}

  private static final DateTimeFormatter DIA_MES_ANIO = DateTimeFormatter.ofPattern("dd/MM/yyyy");
  private static final DateTimeFormatter DIA_Y_HORA =
      DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
  private static final Set<String> CORREGIBLES =
      Set.of(
          "TRABAJADO",
          "FALTA",
          "DESCANSO",
          "PERMISO",
          "DESCANSO_MEDICO",
          "VACACIONES",
          "FERIADO_LIBRE",
          "ORIGINAL");

  private final TareoRepositorio repo;
  private final Bitacora bitacora;
  private final Turnos turnos;
  private final Clock reloj;

  public ServicioTareo(TareoRepositorio repo, Bitacora bitacora, Turnos turnos, Clock reloj) {
    this.repo = repo;
    this.bitacora = bitacora;
    this.turnos = turnos;
    this.reloj = reloj;
  }

  /** ¿Ya terminó ese día (acabó su turno de noche)? Recién entonces se corrige. */
  private boolean terminado(LocalDate f, Instant ahora) {
    return !ahora.isBefore(turnos.fin(new Turnos.TurnoOperativo(f, Turnos.Turno.NOCTURNO)));
  }

  /** Nombre de un estado del tareo. Con «junto», permiso y descanso médico no se distinguen. */
  private static String nombreEstado(String estado, boolean junto) {
    if (estado == null) {
      return "Sin registro";
    }
    return switch (estado) {
      case "TRABAJADO" -> "Trabajó";
      case "RETEN" -> "Retén";
      case "FALTA" -> "Falta";
      case "EN_CURSO" -> "Turno en curso";
      case "PROGRAMADO" -> "Programado";
      case "DESCANSO" -> "Descanso";
      case "PERMISO" -> junto ? "Permiso o descanso médico" : "Permiso";
      case "DESCANSO_MEDICO" -> junto ? "Permiso o descanso médico" : "Descanso médico";
      case "PERMISO_O_MEDICO" -> "Permiso o descanso médico";
      case "VACACIONES" -> "Vacaciones";
      case "FERIADO_LIBRE" -> "Feriado libre";
      case "DOBLE_TURNO" -> "Doble turno";
      case "ORIGINAL" -> "Lo que calcula el sistema";
      default -> estado;
    };
  }

  /** El cálculo de un mes: sus días y una fila por persona. */
  private record Calculo(List<DiaMes> dias, List<Fila> filas) {}

  /**
   * El mes de un agente para su app (F2.5, D46), con el mismo cálculo del tareo. Ve el nombre
   * exacto de su propio día (permiso o descanso médico), y si el centro de control lo corrigió,
   * pero no quién ni por qué.
   */
  public record MesDelAgente(String mes, LocalDate hoy, List<DiaMes> dias, Fila fila) {}

  /** Nombre del día para la app del agente: el suyo, con su nombre exacto. */
  public static String nombreDelDia(String estado) {
    return nombreEstado(estado, false);
  }

  @Transactional(readOnly = true)
  public Tareo tareo(UsuarioActual quien, String mesTexto, String sedeFiltro) {
    if (!quien.puede("TAREO_VER")) {
      throw new ErrorDeNegocio(403, "No tienes permiso para ver el tareo.");
    }
    Instant ahora = reloj.instant();
    LocalDate hoy = ahora.atZone(Turnos.LIMA).toLocalDate();
    YearMonth mes = mes(mesTexto, hoy);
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
    Calculo c = calcular(mes, ahora, detalle, sedeElegida, soloDescanseros, null);
    return new Tareo(
        mes.toString(), hoy.toString(), c.dias(), repo.sedes(null), c.filas(), detalle, detalle);
  }

  /** El mes en curso de un agente, del día 1 al último (su app muestra hasta hoy). */
  @Transactional(readOnly = true)
  public Optional<MesDelAgente> delAgente(long agenteId, Instant ahora) {
    LocalDate hoy = ahora.atZone(Turnos.LIMA).toLocalDate();
    YearMonth mes = YearMonth.from(hoy);
    Calculo c = calcular(mes, ahora, true, null, false, agenteId);
    return c.filas().stream()
        .filter(f -> f.id() == agenteId)
        .findFirst()
        .map(f -> new MesDelAgente(mes.toString(), hoy, c.dias(), sinQuienNiPorQue(f)));
  }

  /**
   * La fila sin el texto de las correcciones (quién y por qué): eso es del administrador. Tampoco
   * lleva qué se registró a mano (D275).
   */
  private static Fila sinQuienNiPorQue(Fila f) {
    List<Celda> dias = new ArrayList<>();
    for (Celda c : f.dias()) {
      dias.add(
          new Celda(
              c.estado(),
              c.turno(),
              c.sede(),
              c.ingreso(),
              c.salida(),
              c.salidaEstimada(),
              c.feriado(),
              c.horasExtra(),
              c.cobertura(),
              c.sedeExtra(),
              c.corregido(),
              null));
    }
    return new Fila(
        f.id(),
        f.nombre(),
        f.tipo(),
        f.sedeId(),
        f.sede(),
        f.turno(),
        f.zona(),
        f.activo(),
        List.copyOf(dias),
        f.totales(),
        null);
  }

  /**
   * Calcula el mes. Con soloAgente, lee solo lo de esa persona (las llegadas de los relevos se leen
   * de todas las sedes: dicen cuándo salió).
   */
  private Calculo calcular(
      YearMonth mes,
      Instant ahora,
      boolean detalle,
      Short sedeElegida,
      boolean soloDescanseros,
      Long soloAgente) {
    LocalDate hoy = ahora.atZone(Turnos.LIMA).toLocalDate();
    LocalDate desde = mes.atDay(1);
    LocalDate hasta = mes.atEndOfMonth();

    Map<LocalDate, String> feriados = repo.feriados(desde, hasta);
    Map<String, Turno> turnoDe = new HashMap<>();
    Map<Long, Boolean> enLaSede = new HashMap<>();
    // Doble turno para cubrir un puesto sin asignar (D121): horas extras cuando llegó al puesto.
    Map<String, Integer> horasDeCobertura = new HashMap<>();
    Map<String, String> sedeDeCobertura = new HashMap<>();
    // D275: horas extras que registró una persona: «agente|fecha|turno».
    Set<String> extraAMano = new HashSet<>();
    for (Turno t : repo.turnos(desde, hasta.plusDays(1), soloAgente)) {
      if (t.coberturaHoras() != null) {
        boolean llego =
            "VALIDADO".equals(t.relevoEstado())
                || "VALIDADO_CON_EXCEPCION".equals(t.relevoEstado());
        if (llego) {
          String clave = t.agenteId() + "|" + t.fecha() + "|" + t.turno();
          horasDeCobertura.merge(clave, t.coberturaHoras(), Integer::sum);
          if (t.aMano()) {
            extraAMano.add(clave);
          }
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
    for (Libre l : repo.libres(desde, hasta, soloAgente)) {
      libreDe.put(l.agenteId() + "|" + l.fecha(), l);
    }
    // Un día más: el doble turno o el relevo de quien trabajó la última noche del mes.
    Map<String, Integer> extraDe = new HashMap<>();
    for (Extra x : repo.extras(desde, hasta.plusDays(1), soloAgente)) {
      String clave = x.agenteId() + "|" + x.fecha() + "|" + x.turno();
      extraDe.merge(clave, x.horas(), Integer::sum);
      if (x.aMano()) {
        extraAMano.add(clave);
      }
    }
    horasDeCobertura.forEach((clave, horas) -> extraDe.merge(clave, horas, Integer::sum));
    Map<String, Instant> llegadas = repo.primerasLlegadas(desde, hasta.plusDays(1));
    Map<String, Correccion> correccionDe = new HashMap<>();
    for (Correccion c : repo.correccionesVigentes(desde, hasta, soloAgente)) {
      correccionDe.put(c.agenteId() + "|" + c.fecha(), c);
    }

    List<DiaMes> dias = new ArrayList<>();
    for (int d = 1; d <= mes.lengthOfMonth(); d++) {
      LocalDate f = mes.atDay(d);
      dias.add(
          new DiaMes(
              d,
              LETRAS[f.getDayOfWeek().getValue() - 1],
              feriados.get(f),
              f.isAfter(hoy),
              terminado(f, ahora)));
    }

    // D128: el tareo se VE completo (todas las sedes) también para el supervisor; solo lectura.
    List<Persona> personas = repo.personas(desde, hasta, null, soloAgente);
    // D129: una persona que aparece dos veces (mismo DNI o mismo nombre) se marca. El DNI se usa
    // aquí para comparar, pero no sale en la respuesta.
    Map<Long, String> dniDe = soloAgente == null ? repo.dnis() : Map.of();
    Map<String, Integer> vecesDni = new HashMap<>();
    Map<String, Integer> vecesNombre = new HashMap<>();
    for (Persona p : personas) {
      String dni = dniDe.get(p.id());
      if (dni != null) {
        vecesDni.merge(dni, 1, Integer::sum);
      }
      vecesNombre.merge(nombreLlano(p.nombre()), 1, Integer::sum);
    }

    List<Fila> filas = new ArrayList<>();
    for (Persona p : personas) {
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
        boolean registradasAMano = false;
        for (String tx : List.of("DIURNO", "NOCTURNO")) {
          String clave = p.id() + "|" + f + "|" + tx;
          Integer h = extraDe.get(clave);
          if (h != null) {
            horasExtra = horasExtra == null ? h : horasExtra + h;
            registradasAMano |= extraAMano.contains(clave);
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
          // D265: quien lo relevó, si se sabe cuál de los que llegaron fue; si no, el primero.
          Instant relevo =
              t.relevoLlego() != null
                  ? t.relevoLlego()
                  : llegadas.get(sedeDeTrabajo + "|" + f2 + "|" + t2);
          if (sigue != null) {
            salida = t.fin().plus(Duration.ofHours(sigue));
          } else if (relevo != null && relevo.isAfter(ingreso)) {
            salida = relevo;
          } else if (!ahora.isBefore(t.fin())) {
            salida = t.fin();
            estimada = true;
          }
        }
        // Corrección del administrador (D123): vale la última y no toca las horas del sistema.
        String tipoLibre = l != null && t == null ? l.tipo() : null;
        Correccion cx = correccionDe.get(p.id() + "|" + f);
        boolean corregido = cx != null && !"ORIGINAL".equals(cx.estado());
        String correccion = null;
        if (corregido) {
          tipoLibre = null;
          if ("TRABAJADO".equals(cx.estado())) {
            if (!"TRABAJADO".equals(estado)) {
              ingreso = null;
              salida = null;
              estimada = false;
            }
            estado = "TRABAJADO";
            sede = NombreCorto.deSede(cx.sedeNombre());
            turno = cx.turno();
          } else {
            ingreso = null;
            salida = null;
            estimada = false;
            if ("FALTA".equals(cx.estado())) {
              estado = "FALTA";
            } else {
              sede = null;
              turno = null;
              boolean reservado =
                  "PERMISO".equals(cx.estado()) || "DESCANSO_MEDICO".equals(cx.estado());
              tipoLibre = reservado ? cx.estado() : null;
              estado = reservado && !detalle ? "PERMISO_O_MEDICO" : cx.estado();
            }
          }
          if (detalle) {
            correccion =
                "Corregido por "
                    + cx.por()
                    + " el "
                    + DIA_Y_HORA.format(cx.cuando().atZone(Turnos.LIMA))
                    + ". Antes: "
                    + cx.antes()
                    + ". Motivo: "
                    + cx.motivo();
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
        if ("PERMISO".equals(tipoLibre)) {
          permisos++;
        } else if ("DESCANSO_MEDICO".equals(tipoLibre)) {
          medicos++;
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
                horasExtra == null ? null : sedeDeCobertura.get(p.id() + "|" + f),
                corregido,
                correccion,
                // Una corrección del día puede haberle quitado las horas de ingreso y salida.
                ingreso != null && t.aMano(),
                "FALTA".equals(estado) && !corregido && t.sinRegistrar(),
                registradasAMano));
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
                  trabajados + dobles),
              vecesDni.getOrDefault(dniDe.get(p.id()), 0) > 1
                  ? "DNI"
                  : vecesNombre.getOrDefault(nombreLlano(p.nombre()), 0) > 1 ? "NOMBRE" : null));
    }
    return new Calculo(dias, filas);
  }

  // ------------------------------------------------------------------ correcciones (D123)

  @Transactional
  public String corregir(UsuarioActual quien, CorreccionDatos d) {
    if (!quien.puede("TAREO_CORREGIR")) {
      throw new ErrorDeNegocio(403, "Solo el administrador corrige el tareo.");
    }
    if (d.agenteId() == null) {
      throw ErrorDeNegocio.invalido("Elige a la persona.");
    }
    String nombre =
        repo.agente(d.agenteId())
            .orElseThrow(() -> ErrorDeNegocio.noExiste("Ese agente no existe."));
    LocalDate f = fecha(d.fecha());
    Instant ahora = reloj.instant();
    if (f.getYear() < 2024) {
      throw ErrorDeNegocio.invalido("El tareo se corrige desde 2024.");
    }
    if (!terminado(f, ahora)) {
      throw ErrorDeNegocio.conflicto(
          "Ese día todavía no termina: se corrige cuando acabe su turno de noche.");
    }
    String estado = d.estado() == null ? "" : d.estado();
    if (!CORREGIBLES.contains(estado)) {
      throw ErrorDeNegocio.invalido("Elige qué pasó ese día.");
    }
    Short sedeId = null;
    String turno = null;
    String sedeCorta = null;
    if ("TRABAJADO".equals(estado)) {
      if (d.sedeId() == null) {
        throw ErrorDeNegocio.invalido("Elige la sede donde trabajó ese día.");
      }
      if (!"DIURNO".equals(d.turno()) && !"NOCTURNO".equals(d.turno())) {
        throw ErrorDeNegocio.invalido("Elige si trabajó de día o de noche.");
      }
      sedeId = d.sedeId();
      turno = d.turno();
      sedeCorta =
          NombreCorto.deSede(
              repo.sedeNombre(sedeId)
                  .orElseThrow(() -> ErrorDeNegocio.invalido("Esa sede no existe.")));
    }
    if ("FERIADO_LIBRE".equals(estado) && repo.feriados(f, f).isEmpty()) {
      throw ErrorDeNegocio.invalido(
          "El " + DIA_MES_ANIO.format(f) + " no está en la lista de feriados.");
    }
    String motivo = TextoSeguro.limpiar(d.motivo() == null ? "" : d.motivo(), 300);
    if (motivo.codePointCount(0, motivo.length()) < 10) {
      throw ErrorDeNegocio.invalido("Escribe el motivo de la corrección (mínimo 10 letras).");
    }
    // Cómo figura hoy ese día (con las correcciones anteriores).
    Celda actual = null;
    for (Fila x : tareo(quien, YearMonth.from(f).toString(), null).filas()) {
      if (x.id() == d.agenteId()) {
        actual = x.dias().get(f.getDayOfMonth() - 1);
      }
    }
    boolean yaCorregido = actual != null && actual.corregido();
    String estadoActual = actual == null ? null : actual.estado();
    String sedeActual = actual == null ? null : actual.sede();
    String turnoActual = actual == null ? null : actual.turno();
    if ("ORIGINAL".equals(estado)) {
      if (!yaCorregido) {
        throw ErrorDeNegocio.invalido("Ese día no tiene ninguna corrección que quitar.");
      }
    } else if (estado.equals(estadoActual)
        && (!"TRABAJADO".equals(estado)
            || (Objects.equals(sedeCorta, sedeActual) && Objects.equals(turno, turnoActual)))) {
      throw ErrorDeNegocio.invalido("Ese día ya figura así en el tareo.");
    }
    String antesExacto =
        nombreEstado(estadoActual, false)
            + ("TRABAJADO".equals(estadoActual) && sedeActual != null ? " en " + sedeActual : "");
    String ahoraExacto =
        nombreEstado(estado, false) + (sedeCorta == null ? "" : " en " + sedeCorta);
    long id =
        repo.corregir(d.agenteId(), f, estado, sedeId, turno, antesExacto, motivo, quien.id());
    // En la bitácora, permiso y descanso médico no se distinguen y no va el motivo (D107).
    Map<String, String> det = new LinkedHashMap<>();
    det.put("correccion", String.valueOf(id));
    det.put("agente", nombre);
    det.put("fecha", DIA_MES_ANIO.format(f));
    det.put("antes", nombreEstado(estadoActual, true));
    det.put("ahora", nombreEstado(estado, true) + (sedeCorta == null ? "" : " en " + sedeCorta));
    bitacora.deUsuario(quien, sedeId, "TAREO_CORREGIDO", det);
    return "Tareo corregido: "
        + nombre
        + " · "
        + DIA_MES_ANIO.format(f)
        + ": "
        + antesExacto
        + " → "
        + ahoraExacto
        + ".";
  }

  @Transactional(readOnly = true)
  public List<CorreccionVista> historial(UsuarioActual quien, long agenteId, String fechaTexto) {
    if (!quien.puede("TAREO_CORREGIR")) {
      throw new ErrorDeNegocio(403, "Solo el administrador ve las correcciones del tareo.");
    }
    List<CorreccionVista> r = new ArrayList<>();
    for (Correccion c : repo.historial(agenteId, fecha(fechaTexto))) {
      r.add(
          new CorreccionVista(
              nombreEstado(c.estado(), false),
              c.sedeNombre() == null ? null : NombreCorto.deSede(c.sedeNombre()),
              c.turno(),
              c.antes(),
              c.motivo(),
              c.por(),
              DIA_Y_HORA.format(c.cuando().atZone(Turnos.LIMA))));
    }
    return r;
  }

  // ------------------------------------------------------------------ Excel (D56, D42, D126)

  /** Un archivo para descargar. */
  public record Archivo(String nombre, byte[] contenido) {
    public Archivo {
      contenido = contenido.clone();
    }

    @Override
    public byte[] contenido() {
      return contenido.clone();
    }
  }

  private static final String[] MESES = {
    "enero",
    "febrero",
    "marzo",
    "abril",
    "mayo",
    "junio",
    "julio",
    "agosto",
    "septiembre",
    "octubre",
    "noviembre",
    "diciembre"
  };

  /** Lo que va en la celda de un día en la hoja «Tareo». */
  private static String codigo(Celda c) {
    if (c.estado() == null) {
      return null;
    }
    String base =
        switch (c.estado()) {
          case "TRABAJADO" -> "T";
          case "RETEN" -> "R";
          case "FALTA" -> "F";
          case "DESCANSO" -> "X";
          case "PERMISO" -> "P";
          case "DESCANSO_MEDICO" -> "M";
          case "PERMISO_O_MEDICO" -> "P/M";
          case "VACACIONES" -> "V";
          case "FERIADO_LIBRE" -> "FL";
          case "DOBLE_TURNO" -> "DT";
          case "EN_CURSO" -> "…";
          default -> "·";
        };
    return base
        + (c.horasExtra() == null ? "" : " +" + c.horasExtra() + "h")
        + (c.corregido() ? " *" : "");
  }

  private static String siNo(boolean valor) {
    return valor ? "Sí" : null;
  }

  private static String turnoCorto(String turno) {
    return turno == null ? null : "NOCTURNO".equals(turno) ? "Noche" : "Día";
  }

  /**
   * El Excel del tareo de un mes (D56): SIEMPRE todo el personal, con DNI, cada día y los totales;
   * más el detalle día por día, los dobles turnos (D33) y los cambios de sede (D42). Solo lo
   * descarga quien corrige el tareo y puede exportar (el administrador); queda en la bitácora.
   */
  @Transactional
  public Archivo excel(UsuarioActual quien, String mesTexto) {
    if (!quien.puede("TAREO_CORREGIR") || !quien.puede("EXPORTAR")) {
      throw new ErrorDeNegocio(403, "Solo el administrador descarga el Excel del tareo.");
    }
    Tareo t = tareo(quien, mesTexto, null);
    YearMonth mes = YearMonth.parse(t.mes());
    Map<Long, String> dnis = repo.dnis();
    String titulo = MESES[mes.getMonthValue() - 1] + " de " + mes.getYear();
    String generado =
        "Generado el "
            + DIA_Y_HORA.format(reloj.instant().atZone(Turnos.LIMA))
            + " por "
            + quien.nombre()
            + ". Contiene datos personales: úsalo solo para la planilla.";

    // ---- Hoja 1: el tareo, una fila por persona.
    List<List<Object>> tareo = new ArrayList<>();
    List<Object> cab =
        new ArrayList<>(
            List.of("N°", "Apellidos y nombres", "DNI / CE", "Tipo", "Sede", "Turno", "Aviso"));
    for (DiaMes d : t.dias()) {
      cab.add(d.letra() + " " + d.numero() + (d.feriado() == null ? "" : " (fer.)"));
    }
    cab.addAll(
        List.of(
            "Trabajados",
            "Descansos",
            "Faltas",
            "Permisos",
            "Desc. médicos",
            "Vacaciones",
            "Feriados libres",
            "Feriados trabajados",
            "Dobles turnos",
            "Horas extras",
            "Coberturas",
            "Total días"));
    tareo.add(cab);
    List<List<Object>> detalle = new ArrayList<>();
    detalle.add(
        List.of(
            "Apellidos y nombres",
            "DNI / CE",
            "Fecha",
            "Qué pasó",
            "Sede",
            "Turno",
            "Ingreso",
            "Salida",
            "Salida estimada",
            "Horas extras",
            "Sede del doble turno",
            "Cobertura autorizada",
            "Feriado",
            "Corrección",
            "Ingreso a mano"));
    List<List<Object>> dobles = new ArrayList<>();
    dobles.add(
        List.of("Apellidos y nombres", "DNI / CE", "Fecha", "Horas extras", "Sede", "A mano"));
    int numero = 0;
    for (Fila f : t.filas()) {
      String dni = dnis.get(f.id());
      List<Object> fila = new ArrayList<>();
      fila.add(++numero);
      fila.add(f.nombre() + (f.activo() ? "" : " (de baja)"));
      fila.add(dni);
      fila.add("DESCANSERO".equals(f.tipo()) ? "Descansero" : "Titular");
      fila.add(f.sede());
      fila.add(turnoCorto(f.turno()));
      fila.add(
          f.repetido() == null
              ? null
              : "DNI".equals(f.repetido())
                  ? "REPETIDO: mismo DNI que otra fila"
                  : "REPETIDO: mismo nombre que otra fila");
      int horas = 0;
      for (int i = 0; i < f.dias().size(); i++) {
        Celda c = f.dias().get(i);
        fila.add(codigo(c));
        String fecha = DIA_MES_ANIO.format(mes.atDay(i + 1));
        if (c.horasExtra() != null) {
          horas += c.horasExtra();
          dobles.add(
              Arrays.asList(
                  f.nombre(),
                  dni,
                  fecha,
                  c.horasExtra(),
                  c.sedeExtra() != null ? c.sedeExtra() : c.sede(),
                  siNo(c.extraAMano())));
        }
        if (c.estado() != null && !"PROGRAMADO".equals(c.estado())) {
          detalle.add(
              Arrays.asList(
                  f.nombre(),
                  dni,
                  fecha,
                  nombreEstado(c.estado(), false),
                  c.sede(),
                  turnoCorto(c.turno()),
                  c.ingreso(),
                  c.salida(),
                  siNo(c.salidaEstimada()),
                  c.horasExtra(),
                  c.sedeExtra(),
                  siNo(c.cobertura()),
                  siNo(c.feriado()),
                  c.correccion(),
                  c.sinRegistrar() ? SIN_REGISTRAR : siNo(c.aMano())));
        }
      }
      Totales x = f.totales();
      fila.addAll(
          Arrays.asList(
              x.trabajados(),
              x.descansos(),
              x.faltas(),
              x.permisos(),
              x.descansosMedicos(),
              x.vacaciones(),
              x.feriadosLibres(),
              x.feriadosTrabajados(),
              x.doblesTurnos(),
              horas,
              x.coberturas(),
              x.totalDias()));
      tareo.add(fila);
    }
    tareo.add(List.of());
    tareo.add(Arrays.asList(null, "Tareo de asistencia · " + titulo + " · " + generado));
    List<Integer> anchos = new ArrayList<>(List.of(5, 34, 14, 11, 22, 8, 32));
    for (int i = 0; i < t.dias().size(); i++) {
      anchos.add(9);
    }
    for (int i = 0; i < 12; i++) {
      anchos.add(12);
    }

    // ---- Hoja 4: cambios de sede (D42).
    List<List<Object>> cambios = new ArrayList<>();
    cambios.add(
        List.of(
            "Fecha",
            "Turno",
            "Registrado",
            "Agente",
            "DNI / CE",
            "Sale de",
            "Va a",
            "Motivo",
            "Solicitó",
            "Autorizó o rechazó",
            "Llegada",
            "Distancia (m)",
            "Estado"));
    for (TareoRepositorio.CambioSede c : repo.cambiosDeSede(mes.atDay(1), mes.atEndOfMonth())) {
      cambios.add(
          Arrays.asList(
              DIA_MES_ANIO.format(c.fecha()),
              turnoCorto(c.turno()),
              DIA_Y_HORA.format(c.registrado().atZone(Turnos.LIMA)),
              c.agente(),
              c.dni(),
              c.sedeSalida(),
              c.sedeDestino(),
              c.motivo(),
              c.solicito(),
              c.resolvio(),
              c.llegada() == null ? null : DIA_Y_HORA.format(c.llegada().atZone(Turnos.LIMA)),
              c.distanciaM(),
              switch (c.estado()) {
                case "PENDIENTE" -> "Pendiente";
                case "AUTORIZADA" -> "Autorizado";
                case "RECHAZADA" -> "Rechazado";
                default -> "Sin efecto";
              }));
    }

    // ---- Hoja 5: todas las correcciones del mes (historial completo).
    List<List<Object>> correcciones = new ArrayList<>();
    correcciones.add(
        List.of(
            "Fecha corregida",
            "Agente",
            "DNI / CE",
            "Antes figuraba",
            "Quedó como",
            "Sede",
            "Turno",
            "Motivo",
            "Corrigió",
            "Cuándo"));
    for (TareoRepositorio.CorreccionDelMes c :
        repo.correccionesDelMes(mes.atDay(1), mes.atEndOfMonth())) {
      correcciones.add(
          Arrays.asList(
              DIA_MES_ANIO.format(c.fecha()),
              c.agente(),
              c.dni(),
              c.antes(),
              nombreEstado(c.estado(), false),
              c.sedeNombre(),
              turnoCorto(c.turno()),
              c.motivo(),
              c.por(),
              DIA_Y_HORA.format(c.cuando().atZone(Turnos.LIMA))));
    }

    // ---- Hoja 6: pedidos de cobertura de puestos sin asignar (D113, D121).
    List<List<Object>> coberturas = new ArrayList<>();
    coberturas.add(
        List.of(
            "Fecha",
            "Turno",
            "Sede",
            "Agente",
            "DNI / CE",
            "Tipo",
            "Horas extras",
            "Motivo",
            "Pidió",
            "Cuándo",
            "Estado",
            "Autorizó o rechazó",
            "Cuándo",
            "Motivo de la decisión"));
    for (TareoRepositorio.CoberturaDelMes c :
        repo.coberturasDelMes(mes.atDay(1), mes.atEndOfMonth())) {
      coberturas.add(
          Arrays.asList(
              DIA_MES_ANIO.format(c.fecha()),
              turnoCorto(c.turno()),
              c.sede(),
              c.agente(),
              c.dni(),
              c.horas() == null ? "Turno completo" : "Doble turno",
              c.horas(),
              c.motivo(),
              c.pidio(),
              DIA_Y_HORA.format(c.pedido().atZone(Turnos.LIMA)),
              switch (c.estado()) {
                case "PENDIENTE" -> "Pendiente";
                case "AUTORIZADA" -> "Autorizada";
                case "RECHAZADA" -> "Rechazada";
                default -> "Sin efecto";
              },
              c.resolvio(),
              c.resuelto() == null ? null : DIA_Y_HORA.format(c.resuelto().atZone(Turnos.LIMA)),
              c.motivoResolucion()));
    }

    // ---- Hoja 7: todo lo que una persona registró a mano, con sus correcciones (D275).
    List<List<Object>> aMano = new ArrayList<>();
    aMano.add(
        List.of(
            "Fecha",
            "Turno",
            "Sede",
            "Agente",
            "DNI / CE",
            "Qué se registró",
            "Hora escrita",
            "Registrado",
            "Quién",
            "Motivo"));
    for (TareoRepositorio.IngresoDelMes i : repo.ingresosAMano(mes.atDay(1), mes.atEndOfMonth())) {
      aMano.add(
          Arrays.asList(
              DIA_MES_ANIO.format(i.fecha()),
              turnoCorto(i.turno()),
              i.sede(),
              i.agente(),
              i.dni(),
              i.doble()
                  ? "Doble turno"
                  : switch (i.accion()) {
                    case "REGISTRO" -> "Ingreso";
                    case "CORRECCION" -> "Corrección";
                    default -> "Anulación";
                  },
              i.llego() == null ? null : DIA_Y_HORA.format(i.llego().atZone(Turnos.LIMA)),
              DIA_Y_HORA.format(i.registrado().atZone(Turnos.LIMA)),
              i.por(),
              i.motivo()));
    }

    List<List<Object>> leyenda = new ArrayList<>();
    leyenda.add(List.of("Código", "Significado"));
    leyenda.add(List.of("T", "Trabajó (relevo validado)"));
    leyenda.add(List.of("F", "Falta"));
    leyenda.add(List.of("X", "Descanso"));
    leyenda.add(List.of("P", "Permiso"));
    leyenda.add(List.of("M", "Descanso médico"));
    leyenda.add(List.of("V", "Vacaciones"));
    leyenda.add(List.of("FL", "Feriado libre"));
    leyenda.add(List.of("R", "Retén"));
    leyenda.add(List.of("DT", "Solo doble turno ese día"));
    leyenda.add(List.of("+8h", "Horas extras de un doble turno"));
    leyenda.add(List.of("*", "Día corregido por el administrador (ver la hoja Detalle)"));
    leyenda.add(List.of("·  …", "Programado o turno en curso (aún sin resultado)"));
    leyenda.add(List.of("(fer.)", "Feriado"));
    leyenda.add(
        List.of(
            "REPETIDO",
            "La misma persona aparece en dos filas (mismo DNI o mismo nombre): revísalo antes de"
                + " pagar"));
    leyenda.add(List.of("Ingreso a mano", "Lo registró una persona; su ubicación no se comprobó"));
    leyenda.add(List.of("Total días", "Días trabajados + dobles turnos"));
    leyenda.add(List.of("", generado));

    byte[] bytes =
        new LibroExcel()
            .hoja("Tareo " + t.mes(), tareo, anchos, 1, 2)
            .hoja(
                "Detalle",
                detalle,
                List.of(34, 14, 12, 24, 22, 8, 9, 9, 10, 9, 22, 12, 9, 80, 30),
                1,
                1)
            .hoja("Dobles turnos", dobles, List.of(34, 14, 12, 12, 24, 9), 1, 0)
            .hoja(
                "Cambios de sede",
                cambios,
                List.of(12, 8, 17, 34, 14, 26, 26, 50, 24, 24, 17, 12, 12),
                1,
                0)
            .hoja(
                "Correcciones", correcciones, List.of(14, 34, 14, 28, 26, 26, 8, 60, 24, 17), 1, 0)
            .hoja(
                "Coberturas",
                coberturas,
                List.of(12, 8, 26, 34, 14, 15, 10, 50, 24, 17, 12, 24, 17, 40),
                1,
                0)
            .hoja("Ingresos a mano", aMano, List.of(12, 8, 26, 34, 14, 15, 17, 17, 24, 60), 1, 0)
            .hoja("Leyenda", leyenda, List.of(16, 110), 1, 0)
            .bytes();
    Map<String, String> det = new LinkedHashMap<>();
    det.put("mes", t.mes());
    det.put("personas", String.valueOf(t.filas().size()));
    bitacora.deUsuario(quien, "TAREO_EXPORTADO", det);
    return new Archivo("tareo-" + t.mes() + ".xlsx", bytes);
  }

  private static LocalDate fecha(String texto) {
    try {
      return LocalDate.parse(texto == null ? "" : texto);
    } catch (DateTimeParseException e) {
      throw ErrorDeNegocio.invalido("Fecha no válida.");
    }
  }

  /** Nombre sin tildes, en minúsculas y con espacios simples, para comparar personas. */
  private static String nombreLlano(String nombre) {
    return Normalizer.normalize(nombre == null ? "" : nombre, Normalizer.Form.NFD)
        .replaceAll("\\p{M}", "")
        .toLowerCase(Locale.ROOT)
        .replaceAll("\\s+", " ")
        .trim();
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
    if (m.isBefore(PRIMER_MES) || m.isAfter(actual.plusMonths(2))) {
      throw ErrorDeNegocio.invalido("El tareo se puede ver desde 2024 hasta dos meses adelante.");
    }
    return m;
  }
}
