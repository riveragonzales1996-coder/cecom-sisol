package pe.sisol.cecom.programacion;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.dominio.TextoSeguro;
import pe.sisol.cecom.dominio.Turnos;
import pe.sisol.cecom.programacion.ProgramacionRepositorio.Libre;
import pe.sisol.cecom.programacion.ProgramacionRepositorio.Persona;
import pe.sisol.cecom.programacion.ProgramacionRepositorio.Sede;
import pe.sisol.cecom.programacion.ProgramacionRepositorio.Sup;
import pe.sisol.cecom.programacion.ProgramacionRepositorio.SupDia;
import pe.sisol.cecom.programacion.ProgramacionRepositorio.Turno;
import pe.sisol.cecom.registro.Bitacora;

/**
 * Programación semanal (F1.5, segunda parte). Cada día de una persona es un turno (de día o de
 * noche, en una sede), un retén de su zona, un día libre (descanso, permiso, descanso médico,
 * vacaciones o feriado) o queda sin programar. De aquí sale el tablero de «Sedes y relevos» (D67).
 *
 * <p>Reglas que decide el SERVIDOR: una persona tiene un solo turno por día y no trabaja en su día
 * libre; una sede nunca tiene más agentes programados que los que pide (tope, D60); un turno que ya
 * empezó o está por empezar no se quita ni se cambia desde aquí (eso se resuelve en «Sedes y
 * relevos»), pero sí se puede AGREGAR a alguien a un turno en curso para cubrir un puesto que quedó
 * sin asignar (D109). Solo programa quien tiene ASIGNACIONES_EDITAR (hoy, el ADMIN). Todo cambio
 * queda en la bitácora.
 *
 * <p>También lleva la semana de los supervisores (D59): cada día, trabaja o descansa.
 */
@Service
public class ServicioProgramacion {

  /** Hasta cuántos días adelante se puede programar. */
  public static final int DIAS_ADELANTE = 62;

  private static final Set<String> LIBRES =
      Set.of("DESCANSO", "PERMISO", "DESCANSO_MEDICO", "VACACIONES", "FERIADO");

  /** Las ausencias que se ponen de una vez para varios días (D277). */
  private static final Set<String> AUSENCIAS = Set.of("VACACIONES", "PERMISO", "DESCANSO_MEDICO");

  private static final Set<String> TRABAJO =
      Set.of("DIURNO", "NOCTURNO", "RETEN_DIURNO", "RETEN_NOCTURNO");
  private static final String SIN_PROGRAMAR = "SIN_PROGRAMAR";
  private static final List<String> ZONAS = List.of("NORTE", "SUR", "ESTE", "CENTRO");
  private static final List<String> NOMBRE_ZONA = List.of("Norte", "Sur", "Este", "Centro");
  private static final DateTimeFormatter DIA_MES_ANIO = DateTimeFormatter.ofPattern("dd/MM/yyyy");
  private static final Duration VENTANA = Duration.ofMinutes(10);
  private static final List<String> NOMBRE_DIA =
      List.of("Lunes", "Martes", "Miércoles", "Jueves", "Viernes", "Sábado", "Domingo");

  /** Lo que se responde cuando el día ya está como se pide; al guardar la semana no es un error. */
  private static final String YA_ASI = "Ese día ya está programado así.";

  private static final String YA_SIN = "Ese día ya está sin programar.";

  /**
   * Lo que una persona tiene programado un día.
   *
   * @param ademas D251: su otro turno de ese mismo día, si tiene dos (por ejemplo «N · S05»), o los
   *     demás, si tiene más; la casilla los muestra todos, primero el que empieza antes
   * @param ademasTitulo lo mismo, en palabras («Turno de noche en S05 · COMAS»)
   */
  public record Celda(
      String tipo,
      Short sedeId,
      String sede,
      boolean otraSede,
      Long cubreA,
      String cubreANombre,
      String motivo,
      boolean feriadoTrabajado,
      boolean editable,
      String ademas,
      String ademasTitulo) {}

  /**
   * La semana de una persona.
   *
   * @param huellas una por día: identifica lo que tiene ese día. «Editar su semana» la devuelve al
   *     guardar y así se nota si otra persona cambió ese día entretanto (D287). Null para quien
   *     solo mira.
   */
  public record Fila(
      long id,
      String nombre,
      String tipo,
      Short sedeId,
      String turno,
      String zona,
      List<Short> descansos,
      List<Celda> dias,
      List<String> huellas) {}

  /** Un día de la semana. */
  public record Dia(String fecha, String feriado, boolean pasado) {}

  /** Una sede con lo que pide y lo que tiene programado cada día de la semana. */
  public record SedeSemana(
      short id,
      String codigo,
      String nombre,
      String zona,
      int diurno,
      int nocturno,
      List<Integer> programadosDiurno,
      List<Integer> programadosNocturno) {}

  /**
   * La semana que se muestra.
   *
   * @param ultimoDia hasta qué día se puede programar (D104)
   */
  public record Semana(
      String lunes,
      String domingo,
      String hoy,
      List<Dia> dias,
      List<SedeSemana> sedes,
      List<Fila> filas,
      int sinProgramar,
      String ultimoDia) {}

  /** Cambio de un día, tal como llega de la pantalla. */
  public record DiaDatos(
      Long agenteId, String fecha, String tipo, Short sedeId, String motivo, Long cubreA) {}

  /** Un puesto que queda libre un día y, si lo tiene, quién lo cubre. */
  public record Puesto(
      short sedeId,
      String sede,
      String zona,
      String turno,
      Long titularId,
      String titular,
      String ausencia,
      Long cubreId,
      String cubre,
      boolean editable,
      boolean puedeQuitar) {}

  public record Disponible(long id, String nombre, String zona) {}

  public record DiaDescanseros(
      String fecha,
      String feriado,
      List<Puesto> puestos,
      List<Disponible> disponibles,
      int libres,
      int cubiertos,
      int sinProgramar) {}

  /**
   * Un día de un supervisor: si trabaja, y si eso es un cambio respecto de su descanso habitual.
   */
  public record SupCelda(boolean trabaja, boolean cambiado, boolean editable) {}

  public record SupFila(
      long id, String nombre, String turno, List<String> zonas, List<SupCelda> dias) {}

  public record SemanaSupervisores(
      String lunes,
      String domingo,
      String hoy,
      List<Dia> dias,
      int requeridosDia,
      int requeridosNoche,
      List<SupFila> filas,
      List<Integer> enServicioDia,
      List<Integer> enServicioNoche,
      boolean puedoCambiarRequeridos,
      String ultimoDia) {}

  public record SupDiaDatos(Long supervisorId, String fecha, Boolean trabaja) {}

  /** Una ausencia de uno o varios días seguidos, tal como llega de la pantalla (D277). */
  public record AusenciaDatos(Long agenteId, String tipo, String desde, String hasta) {}

  /** Un puesto que deja libre la ausencia: qué día y cuál. */
  public record PuestoQueQueda(String fecha, String puesto) {}

  public record Ausencia(String mensaje, List<PuestoQueQueda> libres) {}

  /** La semana de una persona, tal como llega de la pantalla (D278): solo los días que cambian. */
  public record SemanaDatos(Long agenteId, List<DiaDeSemana> dias) {}

  /**
   * Un día de esa semana: qué tendrá y, si trabaja en una sede que no es la suya, cuál.
   *
   * @param huella la que tenía ese día en la pantalla (D287); null no se compara: es una consola
   *     abierta desde antes de esta versión
   */
  public record DiaDeSemana(
      String fecha, String tipo, Short sedeId, String motivo, String huella) {}

  /**
   * Lo que se guardó.
   *
   * @param cambios cada día que cambió, en palabras y con su aviso, si tiene
   */
  public record SemanaCambiada(String mensaje, List<String> cambios) {}

  /** Un día ya programado que cambia porque cambió lo habitual de la persona (D277). */
  public record DiaCambia(String fecha, String hoy, String quedara) {}

  /** Un día ya programado que no sigue lo habitual y se queda como está, con el porqué. */
  public record DiaIgual(String fecha, String hoy, String porQue) {}

  /**
   * Qué pasa con la semana si se guarda el cambio de sede, turno, tipo o descansos de una persona.
   *
   * @param huella identifica exactamente estos cambios: al aceptar se devuelve, y si la
   *     programación cambió entretanto no se aplica nada
   */
  public record Ajuste(
      List<DiaCambia> cambian, List<DiaIgual> seQuedan, List<String> avisos, String huella) {}

  /** Días que se cambiaron y días que habrían cambiado, pero se dejaron como estaban. */
  public record AjusteHecho(int cambiados, int sinTocar) {}

  private record Paso(LocalDate fecha, String tipo, Short sedeId) {}

  private record Plan(List<Paso> pasos, Ajuste ajuste) {}

  private final ProgramacionRepositorio repo;
  private final Bitacora bitacora;
  private final Turnos turnos;
  private final Clock reloj;

  public ServicioProgramacion(
      ProgramacionRepositorio repo, Bitacora bitacora, Turnos turnos, Clock reloj) {
    this.repo = repo;
    this.bitacora = bitacora;
    this.turnos = turnos;
    this.reloj = reloj;
  }

  // ------------------------------------------------------------------ ver la semana

  @Transactional(readOnly = true)
  public Semana semana(UsuarioActual quien, String desde) {
    boolean edita = exigirVer(quien);
    Instant ahora = reloj.instant();
    LocalDate hoy = ahora.atZone(Turnos.LIMA).toLocalDate();
    LocalDate lunes = lunes(desde == null || desde.isBlank() ? hoy : fecha(desde));
    LocalDate domingo = lunes.plusDays(6);
    Map<LocalDate, String> feriados = repo.feriados(lunes, domingo);
    List<Persona> personas = repo.personas();
    Map<Long, Persona> porId = new HashMap<>();
    for (Persona p : personas) {
      porId.put(p.id(), p);
    }
    // D251: una persona puede tener dos turnos el mismo día (uno de día y otro de noche, por
    // ejemplo al cubrir un puesto sin asignar). La casilla muestra los dos: primero el que empieza
    // antes (como «Mi semana» de la app) y, además, el otro. D273: si cubrió por horas dos veces,
    // puede tener más de dos; se ven todos.
    Map<String, List<Turno>> turnosDe = new HashMap<>();
    Map<String, Integer> ocupadas = new HashMap<>();
    for (Turno t : repo.turnos(lunes, domingo)) {
      turnosDe.computeIfAbsent(t.agenteId() + "|" + t.fecha(), k -> new ArrayList<>()).add(t);
      if ("TITULAR".equals(t.tipo()) && !t.terminado()) {
        ocupadas.merge(t.sedeId() + "|" + t.fecha() + "|" + t.turno(), 1, Integer::sum);
      }
    }
    Map<String, Libre> libreDe = new HashMap<>();
    for (Libre l : repo.libres(lunes, domingo)) {
      libreDe.put(l.agenteId() + "|" + l.fecha(), l);
    }
    List<Dia> dias = new ArrayList<>();
    for (int i = 0; i < 7; i++) {
      LocalDate f = lunes.plusDays(i);
      dias.add(new Dia(f.toString(), feriados.get(f), f.isBefore(hoy)));
    }
    int sinProgramar = 0;
    List<Fila> filas = new ArrayList<>();
    for (Persona p : personas) {
      List<Celda> celdas = new ArrayList<>();
      List<String> huellas = edita ? new ArrayList<>() : null;
      for (int i = 0; i < 7; i++) {
        LocalDate f = lunes.plusDays(i);
        List<Turno> suyos =
            turnosDe.getOrDefault(p.id() + "|" + f, List.of()).stream()
                .sorted(Comparator.comparing(Turno::inicio))
                .toList();
        Turno t = suyos.isEmpty() ? null : suyos.get(0);
        Libre l = libreDe.get(p.id() + "|" + f);
        if (edita) {
          huellas.add(huella(suyos, l));
        }
        // Un día sin turno se puede programar mientras quede algún turno suyo sin terminar.
        // Más allá del límite de días no se puede nada: no se ofrece (D288).
        boolean enPlazo = !f.isAfter(hoy.plusDays(DIAS_ADELANTE));
        boolean libreEditable = enPlazo && !terminado(f, "NOCTURNO", ahora);
        if (t != null) {
          boolean reten = "RETEN".equals(t.tipo());
          Persona cubierto = t.cubreA() == null ? null : porId.get(t.cubreA());
          List<Turno> otros = suyos.subList(1, suyos.size());
          celdas.add(
              new Celda(
                  reten ? "RETEN_" + t.turno() : t.turno(),
                  t.sedeId(),
                  t.sede(),
                  !reten && p.sedeId() != null && !p.sedeId().equals(t.sedeId()),
                  t.cubreA(),
                  cubierto == null ? null : cubierto.nombre(),
                  edita ? t.motivo() : null,
                  feriados.containsKey(f),
                  edita && enPlazo && !abierto(f, t.turno(), ahora),
                  juntos(otros, ServicioProgramacion::corto),
                  juntos(otros, x -> describir(x, null, p))));
        } else if (l != null) {
          celdas.add(
              new Celda(
                  edita ? l.tipo() : sinDetalle(l.tipo()),
                  null,
                  null,
                  false,
                  null,
                  null,
                  null,
                  false,
                  edita && libreEditable,
                  null,
                  null));
        } else {
          if (!f.isBefore(hoy) && "TITULAR".equals(p.tipo()) && p.sedeId() != null) {
            sinProgramar++;
          }
          celdas.add(
              new Celda(
                  null,
                  null,
                  null,
                  false,
                  null,
                  null,
                  null,
                  false,
                  edita && libreEditable,
                  null,
                  null));
        }
      }
      filas.add(
          new Fila(
              p.id(),
              p.nombre(),
              p.tipo(),
              p.sedeId(),
              p.turno(),
              p.zona(),
              p.descansos(),
              celdas,
              huellas));
    }
    List<SedeSemana> sedes = new ArrayList<>();
    for (Sede s : repo.sedes()) {
      List<Integer> dia = new ArrayList<>();
      List<Integer> noche = new ArrayList<>();
      for (int i = 0; i < 7; i++) {
        LocalDate f = lunes.plusDays(i);
        dia.add(ocupadas.getOrDefault(s.id() + "|" + f + "|DIURNO", 0));
        noche.add(ocupadas.getOrDefault(s.id() + "|" + f + "|NOCTURNO", 0));
      }
      sedes.add(
          new SedeSemana(
              s.id(), s.codigo(), s.nombre(), s.zona(), s.diurno(), s.nocturno(), dia, noche));
    }
    return new Semana(
        lunes.toString(),
        domingo.toString(),
        hoy.toString(),
        dias,
        sedes,
        filas,
        sinProgramar,
        hoy.plusDays(DIAS_ADELANTE).toString());
  }

  // ------------------------------------------------------------------ cambiar un día

  @Transactional
  public String cambiarDia(UsuarioActual quien, DiaDatos d) {
    exigir(quien);
    if (d.agenteId() == null) {
      throw ErrorDeNegocio.invalido("Elige a la persona.");
    }
    Persona p =
        repo.persona(d.agenteId())
            .orElseThrow(
                () -> ErrorDeNegocio.noExiste("Ese agente no existe o está dado de baja."));
    Instant ahora = reloj.instant();
    String tipo = d.tipo() == null ? "" : d.tipo();
    LocalDate f = fechaProgramable(d.fecha(), ahora, tipo.endsWith("NOCTURNO"));
    if (!TRABAJO.contains(tipo) && !LIBRES.contains(tipo) && !SIN_PROGRAMAR.equals(tipo)) {
      throw ErrorDeNegocio.invalido("Elige qué tendrá esa persona ese día.");
    }
    bloquearSemanaDe(p, f);
    return aplicar(quien, p, f, tipo, d.sedeId(), d.motivo(), d.cubreA(), null, ahora);
  }

  /**
   * Varios días de una misma semana de una persona en un solo paso (D278). Cada día sigue las
   * reglas de {@link #cambiarDia} y queda en la bitácora. O se guardan todos o ninguno: si uno no
   * se puede, se dice cuál. Un día que ya estaba así no cuenta como error. Si otra persona cambió
   * uno de esos días mientras se elegía, tampoco se guarda: no se borra lo que acaba de poner
   * (D287).
   */
  @Transactional
  public SemanaCambiada cambiarSemana(UsuarioActual quien, SemanaDatos d) {
    exigir(quien);
    if (d.agenteId() == null) {
      throw ErrorDeNegocio.invalido("Elige a la persona.");
    }
    if (d.dias() == null || d.dias().isEmpty()) {
      throw ErrorDeNegocio.invalido("No cambiaste ningún día.");
    }
    if (d.dias().size() > 7) {
      throw ErrorDeNegocio.invalido("Se guarda una semana a la vez: como máximo 7 días.");
    }
    Persona p =
        repo.persona(d.agenteId())
            .orElseThrow(
                () -> ErrorDeNegocio.noExiste("Ese agente no existe o está dado de baja."));
    Instant ahora = reloj.instant();
    Map<LocalDate, DiaDeSemana> porDia = new TreeMap<>();
    LocalDate semana = null;
    for (DiaDeSemana x : d.dias()) {
      if (x == null) {
        throw ErrorDeNegocio.invalido("Falta un día.");
      }
      String tipo = x.tipo() == null ? "" : x.tipo();
      LocalDate f = fecha(x.fecha());
      if (semana == null) {
        semana = lunes(f);
      } else if (!semana.equals(lunes(f))) {
        throw ErrorDeNegocio.invalido("Los días deben ser de una misma semana.");
      }
      if (porDia.put(f, x) != null) {
        throw ErrorDeNegocio.invalido("El " + diaTexto(f) + " viene dos veces.");
      }
      try {
        fechaProgramable(x.fecha(), ahora, tipo.endsWith("NOCTURNO"));
      } catch (ErrorDeNegocio e) {
        throw enElDia(f, e);
      }
      if (!TRABAJO.contains(tipo) && !LIBRES.contains(tipo) && !SIN_PROGRAMAR.equals(tipo)) {
        throw ErrorDeNegocio.invalido("Elige qué tendrá esa persona el " + diaTexto(f) + ".");
      }
    }
    bloquearSemanaDe(p, semana);
    List<String> cambios = new ArrayList<>();
    int iguales = 0;
    for (Map.Entry<LocalDate, DiaDeSemana> e : porDia.entrySet()) {
      DiaDeSemana x = e.getValue();
      String hecho;
      try {
        hecho =
            aplicar(
                quien, p, e.getKey(), x.tipo(), x.sedeId(), x.motivo(), null, x.huella(), ahora);
      } catch (ErrorDeNegocio error) {
        // Antes de esos dos avisos no se escribió nada: ese día se deja como está.
        if (YA_ASI.equals(error.getMessage()) || YA_SIN.equals(error.getMessage())) {
          iguales++;
          continue;
        }
        throw enElDia(e.getKey(), error);
      }
      // Sin el nombre adelante: la pantalla ya dice de quién es.
      String prefijo = p.nombre() + " · ";
      cambios.add(hecho.startsWith(prefijo) ? hecho.substring(prefijo.length()) : hecho);
    }
    if (cambios.isEmpty()) {
      throw ErrorDeNegocio.invalido("Esos días ya están así.");
    }
    StringBuilder m = new StringBuilder(p.nombre()).append(": ");
    int n = cambios.size();
    m.append(n == 1 ? "se cambió 1 día." : "se cambiaron " + n + " días.");
    if (iguales > 0) {
      m.append(iguales == 1 ? " 1 ya estaba así." : " " + iguales + " ya estaban así.");
    }
    return new SemanaCambiada(m.toString(), cambios);
  }

  /**
   * Un guardado a la vez en la semana de una persona: así, lo que se compara con la huella no
   * cambia antes de escribir (D287). Va antes que los bloqueos de sede, para que no se traben entre
   * sí.
   */
  private void bloquearSemanaDe(Persona p, LocalDate f) {
    repo.bloquearPlaza((short) 0, lunes(f), "PERSONA_" + p.id());
  }

  /** Ese día tiene lo mismo que cuando se abrió «Editar su semana»; si no, no se guarda (D287). */
  private void exigirSinCambios(Persona p, LocalDate f, String huella) {
    if (huella == null) {
      return;
    }
    List<Turno> turnosDelDia = repo.turnosDe(p.id(), f, f);
    Libre libre = repo.libreVigente(p.id(), f).orElse(null);
    if (!huella.equals(huella(turnosDelDia, libre))) {
      String tiene = juntos(turnosDelDia, t -> describir(t, null, p));
      if (tiene == null) {
        tiene = libre == null ? "Sin programar" : libreExacto(libre.tipo());
      }
      throw ErrorDeNegocio.conflicto(
          "Ese día cambió mientras lo editabas; ahora tiene: " + tiene + ".");
    }
  }

  /** Identifica lo que una persona tiene un día: si eso cambia, la huella también (D287). */
  private static String huella(List<Turno> turnosDelDia, Libre libre) {
    StringBuilder x = new StringBuilder(libre == null ? "" : libre.tipo());
    for (Turno t : turnosDelDia) {
      x.append('|').append(t.tipo()).append(':').append(t.turno()).append(':').append(t.sedeId());
      x.append(':').append(t.cubreA()).append(':').append(t.motivo());
    }
    return Integer.toHexString(x.toString().hashCode());
  }

  /** El mismo error, diciendo de qué día es y que no se guardó nada. */
  private static ErrorDeNegocio enElDia(LocalDate f, ErrorDeNegocio e) {
    return new ErrorDeNegocio(
        e.estadoHttp(), diaTexto(f) + ": " + e.getMessage() + " No se guardó ningún día.");
  }

  /** «Martes 29/12/2026». */
  private static String diaTexto(LocalDate f) {
    return NOMBRE_DIA.get(f.getDayOfWeek().getValue() - 1) + " " + DIA_MES_ANIO.format(f);
  }

  /**
   * Aplica el cambio de un día ya validado en lo básico. Devuelve el mensaje para la pantalla. Con
   * «huella», el día no se toca si otra persona lo cambió; si ya tiene justo lo que se pide (por
   * ejemplo, se repite un guardado cuya respuesta se perdió), no hay choque: ya está así (D289).
   */
  private String aplicar(
      UsuarioActual quien,
      Persona p,
      LocalDate f,
      String tipo,
      Short sedePedida,
      String motivoTexto,
      Long cubrePedido,
      String huella,
      Instant ahora) {
    List<Turno> actuales = repo.turnosDe(p.id(), f);
    Libre libre = repo.libreVigente(p.id(), f).orElse(null);
    String antes = describir(actuales.isEmpty() ? null : actuales.get(0), libre, p);
    Short sedeBitacora = actuales.isEmpty() ? null : actuales.get(0).sedeId();
    String ahoraTexto;
    String aviso = "";
    Map<String, String> det = new LinkedHashMap<>();
    det.put("agente", p.nombre());
    det.put("fecha", DIA_MES_ANIO.format(f));

    if (TRABAJO.contains(tipo)) {
      boolean reten = tipo.startsWith("RETEN_");
      String turno = reten ? tipo.substring("RETEN_".length()) : tipo;
      Sede sede = null;
      String motivo = null;
      Long cubreA = null;
      if (!reten) {
        Short sedeId = sedePedida != null ? sedePedida : p.sedeId();
        if (sedeId == null) {
          throw ErrorDeNegocio.invalido("Elige la sede donde trabajará ese día.");
        }
        sede =
            repo.sede(sedeId)
                .orElseThrow(
                    () -> ErrorDeNegocio.invalido("Esa sede no existe o está dada de baja."));
        if ("TITULAR".equals(p.tipo()) && p.sedeId() != null && !p.sedeId().equals(sede.id())) {
          // Cambio de sede programado (D43): siempre con un motivo breve.
          motivo = TextoSeguro.limpiar(motivoTexto == null ? "" : motivoTexto, 300);
          if (motivo.codePointCount(0, motivo.length()) < 10) {
            throw ErrorDeNegocio.invalido(
                "Ese día trabajará en otra sede: escribe el motivo del cambio (mínimo 10"
                    + " letras).");
          }
        }
      }
      // ¿Ya está exactamente así?
      if (actuales.size() == 1) {
        Turno t = actuales.get(0);
        boolean mismoTipo = reten == "RETEN".equals(t.tipo()) && t.turno().equals(turno);
        boolean mismaSede = reten || Objects.equals(t.sedeId(), sede.id());
        if (mismoTipo
            && mismaSede
            && Objects.equals(t.motivo(), motivo)
            && (cubrePedido == null || Objects.equals(t.cubreA(), cubrePedido))) {
          throw ErrorDeNegocio.invalido(YA_ASI);
        }
      }
      exigirSinCambios(p, f, huella);
      if (terminado(f, turno, ahora)) {
        throw ErrorDeNegocio.conflicto("Ese turno ya terminó: ya no se programa.");
      }
      if (abierto(f, turno, ahora)) {
        // Agregar a alguien a un turno en curso sirve para cubrir un puesto sin asignar (D109).
        aviso =
            " Ese turno ya empezó: aparecerá como pendiente en «Sedes y relevos» hasta que llegue.";
      }
      quitarTurnos(quien, actuales, f, ahora);
      if (libre != null) {
        repo.quitarLibre(p.id(), f, quien.id());
      }
      if (!reten) {
        repo.bloquearPlaza(sede.id(), f, turno);
        int pide = sede.pide(turno);
        if (repo.ocupadas(sede.id(), f, turno) >= pide) {
          throw ErrorDeNegocio.conflicto(
              sede.texto()
                  + " pide "
                  + agentes(pide)
                  + " en el turno de "
                  + turnoTexto(turno)
                  + (pide == 1
                      ? " y ya lo tiene programado el "
                      : " y ya los tiene programados el ")
                  + DIA_MES_ANIO.format(f)
                  + ". Libera un puesto ese día o cambia el número en «Agentes por sede».");
        }
        cubreA = aQuienCubre(p, sede, f, turno, cubrePedido);
        // Si esta persona vuelve a su propio puesto, quien la cubría deja de ser su reemplazo.
        if (Objects.equals(p.sedeId(), sede.id()) && turno.equals(p.turno())) {
          repo.soltarCobertura(p.id(), f, quien.id());
        }
      }
      Turnos.TurnoOperativo to = new Turnos.TurnoOperativo(f, Turnos.Turno.valueOf(turno));
      repo.crearTurno(
          p.id(),
          reten ? "RETEN" : "TITULAR",
          reten ? null : sede.id(),
          reten ? p.zonaId() : sede.zonaId(),
          f,
          turno,
          turnos.inicio(to),
          turnos.fin(to),
          cubreA,
          motivo,
          quien.id());
      ahoraTexto =
          reten
              ? "Retén de " + turnoTexto(turno) + " (zona " + zona(p.zona()) + ")"
              : "Turno de " + turnoTexto(turno) + " en " + sede.texto();
      if (motivo != null) {
        det.put("motivo", motivo);
      }
      if (cubreA != null) {
        String cubierto = repo.persona(cubreA).map(Persona::nombre).orElse("otro agente");
        det.put("cubre_a", cubierto);
        aviso = " Cubre a " + cubierto + "." + aviso;
      }
      if (!reten) {
        sedeBitacora = sede.id();
      }
    } else if (LIBRES.contains(tipo)) {
      if (libre != null && libre.tipo().equals(tipo) && actuales.isEmpty()) {
        throw ErrorDeNegocio.invalido(YA_ASI);
      }
      exigirSinCambios(p, f, huella);
      if (abierto(f, "NOCTURNO", ahora)) {
        throw ErrorDeNegocio.conflicto(
            "Ese día ya está terminando: su asistencia se corrige en el tareo, no en la"
                + " programación.");
      }
      if ("FERIADO".equals(tipo) && repo.feriados(f, f).isEmpty()) {
        throw ErrorDeNegocio.invalido(
            "El "
                + DIA_MES_ANIO.format(f)
                + " no está en la lista de feriados. Agrégalo primero en «Feriados».");
      }
      quitarTurnos(quien, actuales, f, ahora);
      repo.ponerLibre(p.id(), f, tipo, quien.id());
      ahoraTexto = libreTexto(tipo);
      if ("TITULAR".equals(p.tipo()) && p.sedeId() != null && !actuales.isEmpty()) {
        aviso = " Su puesto queda libre ese día: puedes cubrirlo en «Descanseros».";
      }
    } else {
      if (actuales.isEmpty() && libre == null) {
        throw ErrorDeNegocio.invalido(YA_SIN);
      }
      exigirSinCambios(p, f, huella);
      if (actuales.isEmpty() && abierto(f, "NOCTURNO", ahora)) {
        throw ErrorDeNegocio.conflicto(
            "Ese día ya está terminando: su asistencia se corrige en el tareo, no en la"
                + " programación.");
      }
      quitarTurnos(quien, actuales, f, ahora);
      if (libre != null) {
        repo.quitarLibre(p.id(), f, quien.id());
      }
      ahoraTexto = "Sin programar";
    }
    det.put("antes", antes);
    det.put("ahora", ahoraTexto);
    bitacora.deUsuario(quien, sedeBitacora, "PROGRAMACION_CAMBIADA", det);
    // En la pantalla de quien programa sí va el tipo exacto del día libre.
    String enPantalla = LIBRES.contains(tipo) ? libreExacto(tipo) : ahoraTexto;
    return p.nombre() + " · " + DIA_MES_ANIO.format(f) + ": " + enPantalla + "." + aviso;
  }

  /** Quita los turnos vigentes de ese día; ninguno puede haber empezado ni tener actividad. */
  private void quitarTurnos(UsuarioActual quien, List<Turno> actuales, LocalDate f, Instant ahora) {
    if (actuales.isEmpty()) {
      return;
    }
    // Lo mismo que el candado de la V11, revisado aquí y antes de quitar nada: así el aviso de
    // «Editar su semana» puede decir de qué día es (D278).
    Set<Long> conActividad = repo.turnosConActividad(actuales.get(0).agenteId(), f, f);
    for (Turno t : actuales) {
      if (abierto(f, t.turno(), ahora)) {
        throw ErrorDeNegocio.conflicto(
            "El turno que tenía ese día ya empezó o está por empezar: ya no se cambia desde la"
                + " programación. Lo que pase ahora se resuelve en «Sedes y relevos».");
      }
      if (conActividad.contains(t.id())) {
        throw ErrorDeNegocio.conflicto(
            "Ese turno ya tiene un relevo validado, una solicitud o un retén en camino; no se"
                + " quita de la programación.");
      }
    }
    for (Turno t : actuales) {
      repo.cancelarTurno(t.id(), quien.id());
    }
  }

  /**
   * A qué titular cubre quien entra a trabajar en una sede que no es la suya. Si la pantalla lo
   * indica, se comprueba; si no, se toma al primer titular de ese puesto que no trabaja ese día y
   * todavía no tiene reemplazo. Puede no cubrir a nadie (una plaza sin titular).
   */
  private Long aQuienCubre(Persona p, Sede sede, LocalDate f, String turno, Long pedido) {
    if (Objects.equals(p.sedeId(), sede.id()) && turno.equals(p.turno())) {
      return null; // trabaja en su propio puesto
    }
    List<Turno> delDia = repo.turnos(f, f);
    List<Long> ausentes = new ArrayList<>();
    for (Persona t : repo.personas()) {
      if (t.id() == p.id() || !"TITULAR".equals(t.tipo())) {
        continue;
      }
      if (!Objects.equals(t.sedeId(), sede.id()) || !turno.equals(t.turno())) {
        continue;
      }
      boolean trabajaAhi = false;
      boolean cubierto = false;
      boolean programado = repo.libreVigente(t.id(), f).isPresent();
      for (Turno x : delDia) {
        if (x.agenteId() == t.id()) {
          programado = true;
          if (Objects.equals(x.sedeId(), sede.id()) && x.turno().equals(turno)) {
            trabajaAhi = true;
          }
        }
        if (Objects.equals(x.cubreA(), t.id()) && !x.terminado()) {
          cubierto = true;
        }
      }
      if (programado && !trabajaAhi && !cubierto) {
        ausentes.add(t.id());
      }
    }
    if (pedido != null) {
      if (!ausentes.contains(pedido)) {
        throw ErrorDeNegocio.conflicto(
            "Ese puesto ya no está libre o ya tiene quien lo cubra. Actualiza la pantalla.");
      }
      return pedido;
    }
    return ausentes.isEmpty() ? null : ausentes.get(0);
  }

  /**
   * Para una cobertura autorizada (D113): a qué titular ausente reemplaza quien entra a cubrir un
   * puesto de esa sede, o null si la plaza no tiene titular.
   */
  @Transactional(readOnly = true)
  public Long titularAusente(long agenteId, short sedeId, LocalDate f, String turno) {
    Persona p = repo.persona(agenteId).orElse(null);
    Sede sede = repo.sede(sedeId).orElse(null);
    if (p == null || sede == null) {
      return null;
    }
    return aQuienCubre(p, sede, f, turno, null);
  }

  // ------------------------------------------------------------------ ausencia de varios días

  /**
   * Vacaciones, permiso o descanso médico de uno o varios días seguidos (D277), en un solo paso.
   * Cuentan todos los días del rango, también los de descanso. O se ponen todos o ninguno: si uno
   * no se puede cambiar, se dice cuál. Cada día sigue las reglas de {@link #cambiarDia} y queda en
   * la bitácora.
   */
  @Transactional
  public Ausencia ponerAusencia(UsuarioActual quien, AusenciaDatos d) {
    exigir(quien);
    if (d.agenteId() == null) {
      throw ErrorDeNegocio.invalido("Elige a la persona.");
    }
    if (d.tipo() == null || !AUSENCIAS.contains(d.tipo())) {
      throw ErrorDeNegocio.invalido("Elige el motivo: vacaciones, permiso o descanso médico.");
    }
    Persona p =
        repo.persona(d.agenteId())
            .orElseThrow(
                () -> ErrorDeNegocio.noExiste("Ese agente no existe o está dado de baja."));
    Instant ahora = reloj.instant();
    LocalDate desde = fechaProgramable(d.desde(), ahora, false);
    LocalDate hasta = fechaProgramable(d.hasta(), ahora, false);
    if (hasta.isBefore(desde)) {
      throw ErrorDeNegocio.invalido("«Hasta» no puede ser antes que «Desde».");
    }
    // Uno detrás de otro con «Guardar la semana» y el toque de un día: si no, el que termina al
    // último borraría esta ausencia sin avisar (D289).
    for (LocalDate l = lunes(desde); !l.isAfter(hasta); l = l.plusDays(7)) {
      bloquearSemanaDe(p, l);
    }
    Map<LocalDate, List<Turno>> turnosDe = porFecha(repo.turnosDe(p.id(), desde, hasta));
    Map<LocalDate, Libre> libreDe = new HashMap<>();
    for (Libre l : repo.libresDe(p.id(), desde, hasta)) {
      libreDe.put(l.fecha(), l);
    }
    Sede suSede =
        "TITULAR".equals(p.tipo()) && p.sedeId() != null
            ? repo.sede(p.sedeId()).orElse(null)
            : null;
    List<PuestoQueQueda> quedan = new ArrayList<>();
    int dias = 0;
    int yaEstaban = 0;
    for (LocalDate f = desde; !f.isAfter(hasta); f = f.plusDays(1)) {
      dias++;
      List<Turno> suyos = turnosDe.getOrDefault(f, List.of());
      Libre libre = libreDe.get(f);
      if (suyos.isEmpty() && libre != null && libre.tipo().equals(d.tipo())) {
        yaEstaban++;
        continue;
      }
      for (Turno t : suyos) {
        if (abierto(f, t.turno(), ahora)) {
          throw ErrorDeNegocio.conflicto(
              "El turno del "
                  + DIA_MES_ANIO.format(f)
                  + " ya empezó o está por empezar: pon la ausencia desde el día siguiente. Lo que"
                  + " pase ahora se resuelve en «Sedes y relevos». No se guardó ningún día.");
        }
        if ("TITULAR".equals(t.tipo())) {
          quedan.add(
              new PuestoQueQueda(f.toString(), t.sede() + " · turno de " + turnoTexto(t.turno())));
        }
      }
      if (suyos.isEmpty()
          && libre == null
          && suSede != null
          && repo.ocupadas(suSede.id(), f, p.turno()) < suSede.pide(p.turno())) {
        // Todavía no estaba programado: su puesto habitual queda libre ese día.
        quedan.add(
            new PuestoQueQueda(
                f.toString(), suSede.texto() + " · turno de " + turnoTexto(p.turno())));
      }
      try {
        aplicar(quien, p, f, d.tipo(), null, null, null, null, ahora);
      } catch (ErrorDeNegocio e) {
        throw enElDia(f, e); // de varios días, cuál es el que no se puede (D279)
      }
    }
    if (yaEstaban == dias) {
      throw ErrorDeNegocio.invalido("Esos días ya están así.");
    }
    StringBuilder m = new StringBuilder(p.nombre()).append(" · ").append(libreExacto(d.tipo()));
    if (dias == 1) {
      m.append(" el ").append(DIA_MES_ANIO.format(desde)).append(".");
    } else {
      m.append(" del ").append(DIA_MES_ANIO.format(desde));
      m.append(" al ").append(DIA_MES_ANIO.format(hasta));
      m.append(" (").append(dias).append(" días).");
    }
    if (yaEstaban > 0) {
      m.append(
          yaEstaban == 1 ? " 1 día ya estaba así." : " " + yaEstaban + " días ya estaban así.");
    }
    if (!quedan.isEmpty()) {
      m.append(
          quedan.size() == 1
              ? " Queda 1 puesto libre: puedes cubrirlo en «Descanseros»."
              : " Quedan "
                  + quedan.size()
                  + " puestos libres, uno por día: puedes cubrirlos en «Descanseros».");
    }
    return new Ausencia(m.toString(), quedan);
  }

  private static Map<LocalDate, List<Turno>> porFecha(List<Turno> turnos) {
    Map<LocalDate, List<Turno>> r = new HashMap<>();
    for (Turno t : turnos) {
      r.computeIfAbsent(t.fecha(), k -> new ArrayList<>()).add(t);
    }
    return r;
  }

  // ------------------------------------------------------------------ cambió lo habitual

  /**
   * Muestra, sin guardar nada, qué días ya programados cambiarían si la persona pasa de {@code
   * antes} a {@code despues} (sede, turno, tipo o descansos habituales, D277).
   */
  @Transactional(readOnly = true)
  public Ajuste revisarAjuste(UsuarioActual quien, Persona antes, Persona despues) {
    if (!quien.puede("ASIGNACIONES_EDITAR") || mismoHabitual(antes, despues)) {
      return new Ajuste(List.of(), List.of(), List.of(), "");
    }
    return planear(antes, despues, reloj.instant()).ajuste();
  }

  /**
   * La persona ya se guardó con sus datos nuevos: lleva el cambio a los días ya programados.
   *
   * @param huella la de la revisión que se aceptó; null si se prefirió no tocar la semana
   */
  @Transactional
  public AjusteHecho ajustar(UsuarioActual quien, Persona antes, Persona despues, String huella) {
    if (huella != null) {
      exigir(quien);
    }
    if (!quien.puede("ASIGNACIONES_EDITAR") || mismoHabitual(antes, despues)) {
      return new AjusteHecho(0, 0);
    }
    Instant ahora = reloj.instant();
    Plan plan = planear(antes, despues, ahora);
    if (huella != null && !huella.equals(plan.ajuste().huella())) {
      throw ErrorDeNegocio.conflicto(
          "La programación de esta persona cambió mientras revisabas. No se guardó nada: vuelve a"
              + " pulsar «Guardar cambios» para ver los días de nuevo.");
    }
    if (!mismoPuesto(antes, despues)) {
      repo.soltarCoberturasFuturas(antes.id(), ahora.plus(VENTANA), quien.id());
    }
    if (huella == null) {
      return new AjusteHecho(0, plan.pasos().size());
    }
    for (Paso x : plan.pasos()) {
      aplicar(quien, despues, x.fecha(), x.tipo(), x.sedeId(), null, null, null, ahora);
    }
    return new AjusteHecho(plan.pasos().size(), 0);
  }

  private static boolean mismoPuesto(Persona a, Persona b) {
    return Objects.equals(a.tipo(), b.tipo())
        && Objects.equals(a.sedeId(), b.sedeId())
        && Objects.equals(a.turno(), b.turno());
  }

  private static boolean mismoHabitual(Persona a, Persona b) {
    return mismoPuesto(a, b) && Set.copyOf(a.descansos()).equals(Set.copyOf(b.descansos()));
  }

  /** Lo que le toca a una persona ese día según lo habitual, igual que al armar la semana. */
  private static Paso habitual(Persona p, LocalDate f) {
    if (p.descansos().contains((short) f.getDayOfWeek().getValue())) {
      return new Paso(f, "DESCANSO", null);
    }
    if ("TITULAR".equals(p.tipo()) && p.sedeId() != null && p.turno() != null) {
      return new Paso(f, p.turno(), p.sedeId());
    }
    return new Paso(f, SIN_PROGRAMAR, null);
  }

  /**
   * Lo programado ese día, si puede venir de lo habitual: su turno en un puesto, su descanso o, en
   * quien no tiene puesto fijo, nada. Null si es otra cosa (dos turnos, retén o cobertura).
   */
  private static Paso programado(LocalDate f, List<Turno> turnosDelDia, Libre libre) {
    if (turnosDelDia.isEmpty()) {
      return new Paso(f, libre == null ? SIN_PROGRAMAR : libre.tipo(), null);
    }
    Turno t = turnosDelDia.get(0);
    boolean propio =
        turnosDelDia.size() == 1
            && "TITULAR".equals(t.tipo())
            && t.cubreA() == null
            && !t.terminado();
    return propio ? new Paso(f, t.turno(), t.sedeId()) : null;
  }

  /**
   * Compara, día por día, lo programado con lo habitual de antes y de después. Solo cambia un día
   * que seguía lo habitual de antes. No toca vacaciones, permisos, descansos médicos ni feriados
   * libres; ni lo que se programó aparte (retén, coberturas, cambios de sede, dobles turnos); ni lo
   * que ya empezó; ni los días sin programar. Si el puesto nuevo está completo, el día se queda
   * como estaba: nadie pierde su turno sin que se vea.
   *
   * <p>Un descansero disponible está justamente «sin programar»: a él sí se le pone su descanso
   * nuevo, pero solo en las semanas que ya se armaron (D279). En las demás lo pondrá {@link
   * #generar}.
   */
  private Plan planear(Persona antes, Persona despues, Instant ahora) {
    LocalDate hoy = ahora.atZone(Turnos.LIMA).toLocalDate();
    // Hasta el domingo: la última semana que se puede armar se arma completa (D279).
    LocalDate hasta = lunes(hoy.plusDays(DIAS_ADELANTE)).plusDays(6);
    // Desde ayer: la noche de ayer sirve para avisar de dos turnos seguidos.
    Map<LocalDate, List<Turno>> turnosDe =
        porFecha(repo.turnosDe(antes.id(), hoy.minusDays(1), hasta));
    Map<LocalDate, Libre> libreDe = new HashMap<>();
    for (Libre l : repo.libresDe(antes.id(), hoy, hasta)) {
      libreDe.put(l.fecha(), l);
    }
    Set<Long> conActividad = repo.turnosConActividad(antes.id(), hoy, hasta);
    Map<LocalDate, String> feriados = repo.feriados(hoy, hasta);
    Sede sede = despues.sedeId() == null ? null : repo.sede(despues.sedeId()).orElse(null);
    Set<LocalDate> armadas = repo.semanasArmadas(lunes(hoy), hasta);

    List<Paso> pasos = new ArrayList<>();
    List<DiaCambia> cambian = new ArrayList<>();
    List<DiaIgual> seQuedan = new ArrayList<>();
    StringBuilder huella = new StringBuilder();
    Map<LocalDate, Set<String>> quedaran = new HashMap<>(); // turnos de cada día, ya con el cambio
    turnosDe.forEach(
        (f, ts) -> quedaran.put(f, ts.stream().map(Turno::turno).collect(Collectors.toSet())));
    for (LocalDate f = hoy; !f.isAfter(hasta); f = f.plusDays(1)) {
      List<Turno> suyos = turnosDe.getOrDefault(f, List.of());
      Libre libre = libreDe.get(f);
      Paso tocaba = habitual(antes, f);
      Paso toca = habitual(despues, f);
      if (suyos.isEmpty() && libre == null) {
        if (!"TITULAR".equals(despues.tipo()) && TRABAJO.contains(tocaba.tipo())) {
          // Deja de ser titular: ese día vacío ya es el de un descansero disponible.
          tocaba = new Paso(f, SIN_PROGRAMAR, null);
        }
        boolean descansoNuevo =
            SIN_PROGRAMAR.equals(tocaba.tipo())
                && "DESCANSO".equals(toca.tipo())
                && armadas.contains(lunes(f));
        if (!descansoNuevo) {
          continue; // sin programar
        }
      } else if (suyos.isEmpty() && !"DESCANSO".equals(libre.tipo())) {
        continue; // una ausencia que se puso a propósito
      }
      Paso es = programado(f, suyos, libre);
      if (toca.equals(es)) {
        continue;
      }
      if (!suyos.isEmpty() && suyos.get(0).motivo() != null) {
        es = null; // un cambio de sede con su motivo: se puso a propósito
      }
      String texto =
          suyos.isEmpty()
              ? describir(null, libre, antes)
              : juntos(suyos, t -> describir(t, null, antes));
      String porQue = porQueNo(es, tocaba, toca, suyos, conActividad, feriados, sede, ahora);
      if (porQue != null) {
        seQuedan.add(new DiaIgual(f.toString(), texto, porQue));
        continue;
      }
      boolean trabaja = TRABAJO.contains(toca.tipo());
      String nuevo =
          trabaja
              ? "Turno de " + turnoTexto(toca.tipo()) + " en " + sede.texto()
              : "DESCANSO".equals(toca.tipo()) ? "Descanso" : "Sin programar (queda disponible)";
      pasos.add(toca);
      cambian.add(new DiaCambia(f.toString(), texto, nuevo));
      quedaran.put(f, trabaja ? Set.of(toca.tipo()) : Set.of());
      huella.append(es).append('>').append(toca).append(';');
    }
    return new Plan(
        pasos,
        new Ajuste(
            cambian,
            seQuedan,
            turnosSeguidos(pasos, quedaran),
            pasos.isEmpty() ? "" : Integer.toHexString(huella.toString().hashCode())));
  }

  /** Por qué ese día no se cambia, o null si se puede. */
  private String porQueNo(
      Paso es,
      Paso tocaba,
      Paso toca,
      List<Turno> suyos,
      Set<Long> conActividad,
      Map<LocalDate, String> feriados,
      Sede sede,
      Instant ahora) {
    LocalDate f = toca.fecha();
    if (!tocaba.equals(es)) {
      return "se programó aparte de lo habitual";
    }
    for (Turno t : suyos) {
      if (abierto(f, t.turno(), ahora) || conActividad.contains(t.id())) {
        return "ese turno ya empezó o ya tiene actividad";
      }
    }
    if (!TRABAJO.contains(toca.tipo())) {
      return abierto(f, "NOCTURNO", ahora) ? "ese día ya está terminando" : null;
    }
    if (sede == null) {
      return "la sede está dada de baja";
    }
    if (abierto(f, toca.tipo(), ahora)) {
      return "el turno de " + turnoTexto(toca.tipo()) + " de ese día ya empezó";
    }
    if (suyos.isEmpty() && feriados.containsKey(f)) {
      return "es feriado: decide tú si trabaja";
    }
    if (repo.ocupadas(sede.id(), f, toca.tipo()) >= sede.pide(toca.tipo())) {
      return sede.texto() + " ya tiene todos los agentes que pide de " + turnoTexto(toca.tipo());
    }
    return null;
  }

  /** Días en que, con el cambio, entraría de día justo después de trabajar la noche (D125). */
  private static List<String> turnosSeguidos(
      List<Paso> pasos, Map<LocalDate, Set<String>> quedaran) {
    Set<LocalDate> dias = new TreeSet<>();
    for (Paso x : pasos) {
      LocalDate entra = "NOCTURNO".equals(x.tipo()) ? x.fecha().plusDays(1) : x.fecha();
      if (quedaran.getOrDefault(entra, Set.of()).contains("DIURNO")
          && quedaran.getOrDefault(entra.minusDays(1), Set.of()).contains("NOCTURNO")) {
        dias.add(entra);
      }
    }
    return dias.stream()
        .map(
            f ->
                "El "
                    + DIA_MES_ANIO.format(f)
                    + " entraría de día justo después de trabajar la noche: son dos turnos"
                    + " seguidos, sin descanso.")
        .toList();
  }

  // ------------------------------------------------------------------ armar la semana

  @Transactional
  public String generar(UsuarioActual quien, String desde, String feriadosModo) {
    exigir(quien);
    boolean feriadosLibres = "LIBRES".equals(feriadosModo);
    if (!feriadosLibres && !"TRABAJAN".equals(feriadosModo)) {
      throw ErrorDeNegocio.invalido("Elige qué pasa en los feriados: trabajan o quedan libres.");
    }
    Instant ahora = reloj.instant();
    LocalDate hoy = ahora.atZone(Turnos.LIMA).toLocalDate();
    LocalDate lunes = lunes(fecha(desde));
    LocalDate domingo = lunes.plusDays(6);
    if (domingo.isBefore(hoy)) {
      throw ErrorDeNegocio.invalido("Esa semana ya pasó: no se programa.");
    }
    if (lunes.isAfter(hoy.plusDays(DIAS_ADELANTE))) {
      throw pasaDelLimite(hoy);
    }
    // Una sola persona arma semanas a la vez.
    repo.bloquearPlaza((short) 0, lunes, "SEMANA");
    Map<LocalDate, String> feriados = repo.feriados(lunes, domingo);
    Map<Short, Sede> sedes = new HashMap<>();
    for (Sede s : repo.sedes()) {
      sedes.put(s.id(), s);
    }
    Map<String, Integer> ocupadas = new HashMap<>();
    Set<String> yaProgramado = new java.util.HashSet<>();
    for (Turno t : repo.turnos(lunes, domingo)) {
      yaProgramado.add(t.agenteId() + "|" + t.fecha());
      if ("TITULAR".equals(t.tipo()) && !t.terminado()) {
        ocupadas.merge(t.sedeId() + "|" + t.fecha() + "|" + t.turno(), 1, Integer::sum);
      }
    }
    for (Libre l : repo.libres(lunes, domingo)) {
      yaProgramado.add(l.agenteId() + "|" + l.fecha());
    }
    int nTurnos = 0;
    int nDescansos = 0;
    int nFeriados = 0;
    int sinPlaza = 0;
    int sinSede = 0;
    List<Persona> personas = repo.personas();
    for (int i = 0; i < 7; i++) {
      LocalDate f = lunes.plusDays(i);
      if (f.isBefore(hoy) || abierto(f, "NOCTURNO", ahora)) {
        continue;
      }
      short diaSemana = (short) f.getDayOfWeek().getValue();
      for (Persona p : personas) {
        if (yaProgramado.contains(p.id() + "|" + f)) {
          continue;
        }
        if (p.descansos().contains(diaSemana)) {
          repo.ponerLibre(p.id(), f, "DESCANSO", quien.id());
          nDescansos++;
          continue;
        }
        if (!"TITULAR".equals(p.tipo()) || p.sedeId() == null || p.turno() == null) {
          continue; // el descansero queda disponible para cubrir puestos
        }
        Sede s = sedes.get(p.sedeId());
        if (s == null) {
          sinSede++;
          continue;
        }
        if (abierto(f, p.turno(), ahora)) {
          continue;
        }
        if (feriadosLibres && feriados.containsKey(f)) {
          repo.ponerLibre(p.id(), f, "FERIADO", quien.id());
          nFeriados++;
          continue;
        }
        String plaza = s.id() + "|" + f + "|" + p.turno();
        int ya = ocupadas.getOrDefault(plaza, 0);
        if (ya >= s.pide(p.turno())) {
          sinPlaza++;
          continue;
        }
        Turnos.TurnoOperativo to = new Turnos.TurnoOperativo(f, Turnos.Turno.valueOf(p.turno()));
        repo.crearTurno(
            p.id(),
            "TITULAR",
            s.id(),
            s.zonaId(),
            f,
            p.turno(),
            turnos.inicio(to),
            turnos.fin(to),
            null,
            null,
            quien.id());
        ocupadas.put(plaza, ya + 1);
        nTurnos++;
      }
    }
    if (nTurnos + nDescansos + nFeriados == 0 && sinPlaza + sinSede == 0) {
      throw ErrorDeNegocio.invalido(
          "No había nada por programar: todos los días de esa semana ya están programados.");
    }
    String semana = DIA_MES_ANIO.format(lunes) + " al " + DIA_MES_ANIO.format(domingo);
    Map<String, String> det = new LinkedHashMap<>();
    det.put("semana", semana);
    det.put("turnos", String.valueOf(nTurnos));
    det.put("descansos", String.valueOf(nDescansos));
    det.put("feriados_libres", String.valueOf(nFeriados));
    det.put("sin_plaza", String.valueOf(sinPlaza));
    det.put("en_feriados", feriadosLibres ? "quedan libres" : "trabajan");
    bitacora.deUsuario(quien, "PROGRAMACION_SEMANA_ARMADA", det);
    StringBuilder m =
        new StringBuilder("Semana del " + semana + ": " + nTurnos + " turnos programados");
    m.append(", ").append(nDescansos).append(" descansos");
    if (nFeriados > 0) {
      m.append(", ").append(nFeriados).append(" feriados libres");
    }
    m.append(". Los días que ya estaban programados no se tocaron.");
    if (sinPlaza > 0) {
      m.append(" Ojo: ")
          .append(sinPlaza)
          .append(
              " turnos no entraron porque su sede ya tenía todos los agentes que pide (revisa"
                  + " «Agentes por sede»).");
    }
    if (sinSede > 0) {
      m.append(" ")
          .append(sinSede)
          .append(" turnos no se programaron porque la sede del agente está dada de baja.");
    }
    return m.toString();
  }

  // ------------------------------------------------------------------ descanseros

  @Transactional(readOnly = true)
  public DiaDescanseros descanseros(UsuarioActual quien, String fechaTexto) {
    boolean edita = exigirVer(quien);
    Instant ahora = reloj.instant();
    LocalDate hoy = ahora.atZone(Turnos.LIMA).toLocalDate();
    LocalDate f = fechaTexto == null || fechaTexto.isBlank() ? hoy : fecha(fechaTexto);
    DiaDescanseros dia = armarDia(f, ahora);
    if (edita) {
      return dia;
    }
    // Quien solo mira (D136): nada se puede cambiar y el motivo de la ausencia va sin detalle.
    List<Puesto> puestos = new ArrayList<>();
    for (Puesto p : dia.puestos()) {
      String ausencia =
          "Permiso".equals(p.ausencia()) || "Descanso médico".equals(p.ausencia())
              ? "Permiso o descanso médico"
              : p.ausencia();
      puestos.add(
          new Puesto(
              p.sedeId(),
              p.sede(),
              p.zona(),
              p.turno(),
              p.titularId(),
              p.titular(),
              ausencia,
              p.cubreId(),
              p.cubre(),
              false,
              false));
    }
    return new DiaDescanseros(
        dia.fecha(),
        dia.feriado(),
        puestos,
        dia.disponibles(),
        dia.libres(),
        dia.cubiertos(),
        dia.sinProgramar());
  }

  private DiaDescanseros armarDia(LocalDate f, Instant ahora) {
    List<Persona> personas = repo.personas();
    Map<Long, Persona> porId = new HashMap<>();
    for (Persona p : personas) {
      porId.put(p.id(), p);
    }
    List<Turno> delDia = repo.turnos(f, f);
    Map<Long, Turno> turnoDe = new HashMap<>();
    Map<Long, Turno> cubreA = new HashMap<>();
    for (Turno t : delDia) {
      turnoDe.putIfAbsent(t.agenteId(), t);
      if (t.cubreA() != null && !volvioAFaltar(t, ahora)) {
        cubreA.put(t.cubreA(), t);
      }
    }
    Map<Long, Libre> libreDe = new HashMap<>();
    for (Libre l : repo.libres(f, f)) {
      libreDe.put(l.agenteId(), l);
    }
    boolean enPlazo = !f.isAfter(ahora.atZone(Turnos.LIMA).toLocalDate().plusDays(DIAS_ADELANTE));
    List<Puesto> puestos = new ArrayList<>();
    int libres = 0;
    int cubiertos = 0;
    int sinProgramar = 0;
    for (Sede s : repo.sedes()) {
      for (String turno : List.of("DIURNO", "NOCTURNO")) {
        boolean editable = enPlazo && !terminado(f, turno, ahora);
        boolean puedeQuitar = enPlazo && !abierto(f, turno, ahora);
        int trabajando = 0;
        List<Turno> sinTitular = new ArrayList<>();
        for (Turno t : delDia) {
          if (!"TITULAR".equals(t.tipo())
              || !Objects.equals(t.sedeId(), s.id())
              || !t.turno().equals(turno)
              || volvioAFaltar(t, ahora)) {
            continue;
          }
          trabajando++;
          Persona quienTrabaja = porId.get(t.agenteId());
          boolean enSuPuesto =
              quienTrabaja != null
                  && Objects.equals(quienTrabaja.sedeId(), s.id())
                  && turno.equals(quienTrabaja.turno());
          if (!enSuPuesto && t.cubreA() == null) {
            sinTitular.add(t);
          }
        }
        int ausentesSinCubrir = 0;
        int pendientes = 0;
        for (Persona p : personas) {
          if (!"TITULAR".equals(p.tipo())
              || !Objects.equals(p.sedeId(), s.id())
              || !turno.equals(p.turno())) {
            continue;
          }
          Turno t = turnoDe.get(p.id());
          Libre l = libreDe.get(p.id());
          if (t != null && Objects.equals(t.sedeId(), s.id()) && t.turno().equals(turno)) {
            continue; // trabaja en su puesto
          }
          if (t == null && l == null) {
            pendientes++;
            continue; // todavía sin programar ese día
          }
          String ausencia = l != null ? libreExacto(l.tipo()) : "Trabaja en otro puesto ese día";
          Turno c = cubreA.get(p.id());
          Persona reemplazo = c == null ? null : porId.get(c.agenteId());
          if (c == null) {
            ausentesSinCubrir++;
            libres++;
          } else {
            cubiertos++;
          }
          puestos.add(
              new Puesto(
                  s.id(),
                  s.texto(),
                  s.zona(),
                  turno,
                  p.id(),
                  p.nombre(),
                  ausencia,
                  c == null ? null : c.agenteId(),
                  reemplazo == null ? null : reemplazo.nombre(),
                  editable,
                  puedeQuitar));
        }
        sinProgramar += pendientes;
        // Plazas sin titular: las que alguien ya cubre y las que siguen vacías.
        for (Turno t : sinTitular) {
          Persona reemplazo = porId.get(t.agenteId());
          cubiertos++;
          puestos.add(
              new Puesto(
                  s.id(),
                  s.texto(),
                  s.zona(),
                  turno,
                  null,
                  null,
                  "Plaza sin titular",
                  t.agenteId(),
                  reemplazo == null ? null : reemplazo.nombre(),
                  editable,
                  puedeQuitar));
        }
        int vacias = s.pide(turno) - trabajando - pendientes - ausentesSinCubrir;
        for (int i = 0; i < vacias; i++) {
          libres++;
          puestos.add(
              new Puesto(
                  s.id(),
                  s.texto(),
                  s.zona(),
                  turno,
                  null,
                  null,
                  "Plaza sin titular",
                  null,
                  null,
                  editable,
                  puedeQuitar));
        }
      }
    }
    List<Disponible> disponibles = new ArrayList<>();
    for (Persona p : personas) {
      if ("DESCANSERO".equals(p.tipo())
          && !turnoDe.containsKey(p.id())
          && !libreDe.containsKey(p.id())) {
        disponibles.add(new Disponible(p.id(), p.nombre(), p.zona()));
      }
    }
    return new DiaDescanseros(
        f.toString(),
        repo.feriados(f, f).get(f),
        puestos,
        disponibles,
        libres,
        cubiertos,
        sinProgramar);
  }

  /**
   * Reparte a los descanseros disponibles en los puestos libres del día (primero los de la zona).
   */
  @Transactional
  public String repartir(UsuarioActual quien, String fechaTexto) {
    exigir(quien);
    Instant ahora = reloj.instant();
    LocalDate f = fechaProgramable(fechaTexto, ahora, true);
    DiaDescanseros dia = armarDia(f, ahora);
    List<Disponible> disponibles = new ArrayList<>(dia.disponibles());
    int n = 0;
    for (Puesto puesto : dia.puestos()) {
      if (puesto.cubreId() != null || !puesto.editable() || disponibles.isEmpty()) {
        continue;
      }
      Disponible elegido = null;
      for (Disponible d : disponibles) {
        if (d.zona().equals(puesto.zona())) {
          elegido = d;
          break;
        }
      }
      if (elegido == null) {
        elegido = disponibles.get(0);
      }
      Persona p =
          repo.persona(elegido.id())
              .orElseThrow(() -> ErrorDeNegocio.conflicto("Actualiza la pantalla."));
      try {
        aplicar(
            quien, p, f, puesto.turno(), puesto.sedeId(), null, puesto.titularId(), null, ahora);
      } catch (ErrorDeNegocio e) {
        continue; // ese puesto no se pudo cubrir (por ejemplo, la sede ya está completa): sigue
      }
      disponibles.remove(elegido);
      n++;
    }
    if (n == 0) {
      throw ErrorDeNegocio.invalido(
          "No hay nada que repartir: o todo está cubierto o no quedan descanseros disponibles"
              + " ese día.");
    }
    return (n == 1 ? "1 puesto cubierto" : n + " puestos cubiertos")
        + " con los descanseros disponibles el "
        + DIA_MES_ANIO.format(f)
        + ".";
  }

  // ------------------------------------------------------------------ supervisores

  @Transactional(readOnly = true)
  public SemanaSupervisores semanaSupervisores(UsuarioActual quien, String desde) {
    exigir(quien);
    Instant ahora = reloj.instant();
    LocalDate hoy = ahora.atZone(Turnos.LIMA).toLocalDate();
    LocalDate lunes = lunes(desde == null || desde.isBlank() ? hoy : fecha(desde));
    LocalDate domingo = lunes.plusDays(6);
    Map<LocalDate, String> feriados = repo.feriados(lunes, domingo);
    Map<String, Boolean> anotado = new HashMap<>();
    for (SupDia d : repo.supervisorDias(lunes, domingo)) {
      anotado.put(d.supervisorId() + "|" + d.fecha(), d.trabaja());
    }
    List<Dia> dias = new ArrayList<>();
    List<Integer> deDia = new ArrayList<>();
    List<Integer> deNoche = new ArrayList<>();
    for (int i = 0; i < 7; i++) {
      LocalDate f = lunes.plusDays(i);
      dias.add(new Dia(f.toString(), feriados.get(f), f.isBefore(hoy)));
      deDia.add(0);
      deNoche.add(0);
    }
    List<SupFila> filas = new ArrayList<>();
    for (Sup s : repo.supervisores()) {
      List<SupCelda> celdas = new ArrayList<>();
      for (int i = 0; i < 7; i++) {
        LocalDate f = lunes.plusDays(i);
        boolean habitual = !s.descansos().contains((short) f.getDayOfWeek().getValue());
        Boolean a = anotado.get(s.id() + "|" + f);
        boolean trabaja = a == null ? habitual : a;
        if (trabaja) {
          List<Integer> cuenta = "NOCTURNO".equals(s.turno()) ? deNoche : deDia;
          cuenta.set(i, cuenta.get(i) + 1);
        }
        boolean enPlazo = !f.isBefore(hoy) && !f.isAfter(hoy.plusDays(DIAS_ADELANTE));
        celdas.add(
            new SupCelda(trabaja, trabaja != habitual, enPlazo && !abierto(f, s.turno(), ahora)));
      }
      List<String> zonas = new ArrayList<>();
      for (Short z : s.zonas()) {
        zonas.add(ZONAS.get(z - 1));
      }
      filas.add(new SupFila(s.id(), s.nombre(), s.turno(), zonas, celdas));
    }
    return new SemanaSupervisores(
        lunes.toString(),
        domingo.toString(),
        hoy.toString(),
        dias,
        repo.config("servicios.supervisores_dia", 2),
        repo.config("servicios.supervisores_noche", 1),
        filas,
        deDia,
        deNoche,
        quien.puede("CONFIG_EDITAR"),
        hoy.plusDays(DIAS_ADELANTE).toString());
  }

  /** Anota que un supervisor trabaja o descansa un día. Nunca se pasa de los requeridos (D60). */
  @Transactional
  public String cambiarSupervisorDia(UsuarioActual quien, SupDiaDatos d) {
    exigir(quien);
    if (d.supervisorId() == null || d.trabaja() == null) {
      throw ErrorDeNegocio.invalido("Elige al supervisor y si ese día trabaja o descansa.");
    }
    Sup s =
        repo.supervisor(d.supervisorId())
            .orElseThrow(
                () ->
                    ErrorDeNegocio.noExiste("Ese supervisor no existe o ya no está en la lista."));
    Instant ahora = reloj.instant();
    LocalDate f = fechaProgramable(d.fecha(), ahora, false);
    if (abierto(f, s.turno(), ahora)) {
      throw ErrorDeNegocio.conflicto("Ese turno ya empezó o está por empezar: ya no se cambia.");
    }
    boolean nocturno = "NOCTURNO".equals(s.turno());
    repo.bloquearPlaza((short) 0, f, "SUP_" + s.turno());
    Map<Long, Boolean> anotado = new HashMap<>();
    for (SupDia x : repo.supervisorDias(f, f)) {
      anotado.put(x.supervisorId(), x.trabaja());
    }
    short diaSemana = (short) f.getDayOfWeek().getValue();
    boolean actual = anotado.getOrDefault(s.id(), !s.descansos().contains(diaSemana));
    if (actual == d.trabaja()) {
      throw ErrorDeNegocio.invalido("Ese día ya está así.");
    }
    if (d.trabaja()) {
      int requeridos =
          repo.config(
              nocturno ? "servicios.supervisores_noche" : "servicios.supervisores_dia",
              nocturno ? 1 : 2);
      int otros = 0;
      for (Sup x : repo.supervisores()) {
        if (x.id() != s.id()
            && x.turno().equals(s.turno())
            && anotado.getOrDefault(x.id(), !x.descansos().contains(diaSemana))) {
          otros++;
        }
      }
      if (otros >= requeridos) {
        throw ErrorDeNegocio.conflicto(
            "El "
                + DIA_MES_ANIO.format(f)
                + " ya están en servicio los "
                + requeridos
                + " supervisores de "
                + turnoTexto(s.turno())
                + " que se requieren. Pon a descansar a otro ese día o cambia el número"
                + " requerido.");
      }
    }
    repo.ponerSupervisorDia(s.id(), f, d.trabaja(), quien.id());
    String ahoraTexto = d.trabaja() ? "Trabaja" : "Descansa";
    Map<String, String> det = new LinkedHashMap<>();
    det.put("supervisor", s.nombre());
    det.put("fecha", DIA_MES_ANIO.format(f));
    det.put("ahora", ahoraTexto);
    bitacora.deUsuario(quien, "SUPERVISOR_DIA_CAMBIADO", det);
    return s.nombre()
        + " · "
        + DIA_MES_ANIO.format(f)
        + ": "
        + ahoraTexto.toLowerCase(java.util.Locale.ROOT)
        + ".";
  }

  /** Cuántos supervisores deben estar en servicio de día y de noche (D57, D88). */
  @Transactional
  public String cambiarRequeridos(UsuarioActual quien, Integer dia, Integer noche) {
    exigir(quien);
    if (!quien.puede("CONFIG_EDITAR")) {
      throw new ErrorDeNegocio(403, "Solo el administrador cambia los supervisores requeridos.");
    }
    if (dia == null || noche == null || dia < 0 || dia > 20 || noche < 0 || noche > 20) {
      throw ErrorDeNegocio.invalido("Los supervisores requeridos van de 0 a 20 por turno.");
    }
    int antesDia = repo.config("servicios.supervisores_dia", 2);
    int antesNoche = repo.config("servicios.supervisores_noche", 1);
    if (antesDia == dia && antesNoche == noche) {
      throw ErrorDeNegocio.invalido("Ya se requieren esos supervisores.");
    }
    repo.guardarConfig("servicios.supervisores_dia", dia, quien.id());
    repo.guardarConfig("servicios.supervisores_noche", noche, quien.id());
    Map<String, String> det = new LinkedHashMap<>();
    det.put("de_dia", antesDia + " → " + dia);
    det.put("de_noche", antesNoche + " → " + noche);
    bitacora.deUsuario(quien, "SUPERVISORES_REQUERIDOS_CAMBIADOS", det);
    return "Ahora se requieren " + dia + " supervisores de día y " + noche + " de noche.";
  }

  // ------------------------------------------------------------------ apoyo

  private static void exigir(UsuarioActual quien) {
    if (!quien.puede("ASIGNACIONES_EDITAR")) {
      throw new ErrorDeNegocio(403, "Solo el administrador cambia la programación.");
    }
  }

  /** Para mirar la semana (D136). Devuelve si además la puede cambiar. */
  private static boolean exigirVer(UsuarioActual quien) {
    boolean edita = quien.puede("ASIGNACIONES_EDITAR");
    if (!edita && !quien.puede("PROGRAMACION_VER")) {
      throw new ErrorDeNegocio(403, "No tienes permiso para ver la programación.");
    }
    return edita;
  }

  /** A quien solo mira no se le distingue el permiso del descanso médico. */
  private static String sinDetalle(String tipoLibre) {
    return "PERMISO".equals(tipoLibre) || "DESCANSO_MEDICO".equals(tipoLibre)
        ? "PERMISO_O_MEDICO"
        : tipoLibre;
  }

  /** ¿Ya se abrió la ventana de relevo de ese turno (10 minutos antes de su inicio)? */
  private boolean abierto(LocalDate fecha, String turno, Instant ahora) {
    Instant inicio = turnos.inicio(new Turnos.TurnoOperativo(fecha, Turnos.Turno.valueOf(turno)));
    return !ahora.isBefore(inicio.minus(VENTANA));
  }

  /** ¿Ya terminó ese turno? */
  private boolean terminado(LocalDate fecha, String turno, Instant ahora) {
    Instant fin = turnos.fin(new Turnos.TurnoOperativo(fecha, Turnos.Turno.valueOf(turno)));
    return !ahora.isBefore(fin);
  }

  /**
   * D273: la cubrió alguien por horas, ya las terminó y el turno sigue: hay que cubrirla otra vez.
   * Terminado el turno, queda quién la cubrió.
   */
  private boolean volvioAFaltar(Turno t, Instant ahora) {
    return t.terminado() && !terminado(t.fecha(), t.turno(), ahora);
  }

  private static LocalDate fecha(String texto) {
    try {
      return LocalDate.parse(texto == null ? "" : texto.strip());
    } catch (DateTimeParseException e) {
      throw ErrorDeNegocio.invalido("Elige una fecha válida.");
    }
  }

  private static LocalDate lunes(LocalDate f) {
    if (f.getYear() < 2020 || f.getYear() > 2100) {
      throw ErrorDeNegocio.invalido("Elige una fecha válida.");
    }
    return f.with(TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY));
  }

  /** El aviso dice la fecha límite, para no tener que contar los días (D288). */
  private static ErrorDeNegocio pasaDelLimite(LocalDate hoy) {
    LocalDate ultimo = hoy.plusDays(DIAS_ADELANTE);
    return ErrorDeNegocio.invalido(
        "Hoy solo se programa hasta el "
            + diaTexto(ultimo).toLowerCase(Locale.ROOT)
            + " ("
            + DIAS_ADELANTE
            + " días adelante).");
  }

  /**
   * Fecha en la que se puede programar: de hoy a 62 días adelante. De madrugada también vale «ayer»
   * para el turno de noche que todavía no termina.
   */
  private LocalDate fechaProgramable(String texto, Instant ahora, boolean nocturno) {
    LocalDate f = fecha(texto);
    LocalDate hoy = ahora.atZone(Turnos.LIMA).toLocalDate();
    boolean anocheEnCurso =
        nocturno && f.equals(hoy.minusDays(1)) && !terminado(f, "NOCTURNO", ahora);
    if (f.isBefore(hoy) && !anocheEnCurso) {
      throw ErrorDeNegocio.invalido(
          "Ese día ya pasó: su asistencia se corrige en el tareo, no en la programación.");
    }
    if (f.isAfter(hoy.plusDays(DIAS_ADELANTE))) {
      throw pasaDelLimite(hoy);
    }
    return f;
  }

  /** Esos turnos en palabras, unidos con «+»; null si no hay ninguno. */
  private static String juntos(List<Turno> ts, Function<Turno, String> enPalabras) {
    return ts.isEmpty() ? null : ts.stream().map(enPalabras).collect(Collectors.joining(" + "));
  }

  /** Un turno en corto, para la casilla: «N · S05», «D» (sin sede) o «RN» (retén de noche). */
  private static String corto(Turno t) {
    boolean reten = "RETEN".equals(t.tipo());
    String letra = (reten ? "R" : "") + ("NOCTURNO".equals(t.turno()) ? "N" : "D");
    return reten || t.sede() == null ? letra : letra + " · " + t.sede().split(" · ")[0];
  }

  private static String describir(Turno t, Libre l, Persona p) {
    if (t != null) {
      return "RETEN".equals(t.tipo())
          ? "Retén de " + turnoTexto(t.turno()) + " (zona " + zona(p.zona()) + ")"
          : "Turno de " + turnoTexto(t.turno()) + " en " + t.sede();
    }
    return l != null ? libreTexto(l.tipo()) : "Sin programar";
  }

  /**
   * Nombre del día libre para la bitácora y los avisos. Permiso y descanso médico se escriben igual
   * a propósito: la bitácora la leen también los operadores y no necesitan saber cuál de los dos.
   */
  static String libreTexto(String tipo) {
    return switch (tipo) {
      case "DESCANSO" -> "Descanso";
      case "VACACIONES" -> "Vacaciones";
      case "FERIADO" -> "Feriado libre";
      default -> "Permiso o descanso médico";
    };
  }

  /** Nombre exacto del día libre: solo para las pantallas de quien programa. */
  static String libreExacto(String tipo) {
    return switch (tipo) {
      case "PERMISO" -> "Permiso";
      case "DESCANSO_MEDICO" -> "Descanso médico";
      default -> libreTexto(tipo);
    };
  }

  private static String turnoTexto(String turno) {
    return "NOCTURNO".equals(turno) ? "noche" : "día";
  }

  private static String zona(String codigo) {
    return NOMBRE_ZONA.get(Math.max(0, ZONAS.indexOf(codigo)));
  }

  private static String agentes(int n) {
    return n == 1 ? "1 agente" : n + " agentes";
  }
}
