package pe.sisol.cecom.programacion;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.dominio.TextoSeguro;
import pe.sisol.cecom.dominio.Turnos;
import pe.sisol.cecom.programacion.ProgramacionRepositorio.Libre;
import pe.sisol.cecom.programacion.ProgramacionRepositorio.Persona;
import pe.sisol.cecom.programacion.ProgramacionRepositorio.Sede;
import pe.sisol.cecom.programacion.ProgramacionRepositorio.Turno;
import pe.sisol.cecom.registro.Bitacora;

/**
 * Programación semanal (F1.5, segunda parte). Cada día de una persona es un turno (de día o de
 * noche, en una sede), un retén de su zona, un día libre (descanso, permiso, descanso médico,
 * vacaciones o feriado) o queda sin programar. De aquí sale el tablero de «Sedes y relevos» (D67).
 *
 * <p>Reglas que decide el SERVIDOR: una persona tiene un solo turno por día y no trabaja en su día
 * libre; una sede nunca tiene más agentes programados que los que pide (tope, D60); un turno que ya
 * empezó o está por empezar no se cambia desde aquí (eso se resuelve en «Sedes y relevos»). Solo
 * programa quien tiene ASIGNACIONES_EDITAR (hoy, el ADMIN). Todo cambio queda en la bitácora.
 */
@Service
public class ServicioProgramacion {

  /** Hasta cuántos días adelante se puede programar. */
  public static final int DIAS_ADELANTE = 62;

  private static final Set<String> LIBRES =
      Set.of("DESCANSO", "PERMISO", "DESCANSO_MEDICO", "VACACIONES", "FERIADO");
  private static final Set<String> TRABAJO =
      Set.of("DIURNO", "NOCTURNO", "RETEN_DIURNO", "RETEN_NOCTURNO");
  private static final String SIN_PROGRAMAR = "SIN_PROGRAMAR";
  private static final List<String> ZONAS = List.of("NORTE", "SUR", "ESTE", "CENTRO");
  private static final List<String> NOMBRE_ZONA = List.of("Norte", "Sur", "Este", "Centro");
  private static final DateTimeFormatter DIA_MES_ANIO = DateTimeFormatter.ofPattern("dd/MM/yyyy");
  private static final Duration VENTANA = Duration.ofMinutes(10);

  /** Lo que una persona tiene programado un día. */
  public record Celda(
      String tipo,
      Short sedeId,
      String sede,
      boolean otraSede,
      Long cubreA,
      String cubreANombre,
      String motivo,
      boolean feriadoTrabajado,
      boolean editable) {}

  /** La semana de una persona. */
  public record Fila(
      long id,
      String nombre,
      String tipo,
      Short sedeId,
      String turno,
      String zona,
      List<Short> descansos,
      List<Celda> dias) {}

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

  public record Semana(
      String lunes,
      String domingo,
      String hoy,
      List<Dia> dias,
      List<SedeSemana> sedes,
      List<Fila> filas,
      int sinProgramar) {}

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
      boolean editable) {}

  public record Disponible(long id, String nombre, String zona) {}

  public record DiaDescanseros(
      String fecha,
      String feriado,
      List<Puesto> puestos,
      List<Disponible> disponibles,
      int libres,
      int cubiertos,
      int sinProgramar) {}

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
    exigir(quien);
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
    Map<String, Turno> turnoDe = new HashMap<>();
    Map<String, Integer> ocupadas = new HashMap<>();
    for (Turno t : repo.turnos(lunes, domingo)) {
      turnoDe.putIfAbsent(t.agenteId() + "|" + t.fecha(), t);
      if ("TITULAR".equals(t.tipo())) {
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
      for (int i = 0; i < 7; i++) {
        LocalDate f = lunes.plusDays(i);
        Turno t = turnoDe.get(p.id() + "|" + f);
        Libre l = libreDe.get(p.id() + "|" + f);
        boolean libreEditable = !f.isBefore(hoy) && !abierto(f, "NOCTURNO", ahora);
        if (t != null) {
          boolean reten = "RETEN".equals(t.tipo());
          Persona cubierto = t.cubreA() == null ? null : porId.get(t.cubreA());
          celdas.add(
              new Celda(
                  reten ? "RETEN_" + t.turno() : t.turno(),
                  t.sedeId(),
                  t.sede(),
                  !reten && p.sedeId() != null && !p.sedeId().equals(t.sedeId()),
                  t.cubreA(),
                  cubierto == null ? null : cubierto.nombre(),
                  t.motivo(),
                  feriados.containsKey(f),
                  !abierto(f, t.turno(), ahora)));
        } else if (l != null) {
          celdas.add(
              new Celda(l.tipo(), null, null, false, null, null, null, false, libreEditable));
        } else {
          if (!f.isBefore(hoy) && "TITULAR".equals(p.tipo()) && p.sedeId() != null) {
            sinProgramar++;
          }
          celdas.add(new Celda(null, null, null, false, null, null, null, false, libreEditable));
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
              celdas));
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
        lunes.toString(), domingo.toString(), hoy.toString(), dias, sedes, filas, sinProgramar);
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
    LocalDate f = fechaProgramable(d.fecha(), ahora);
    String tipo = d.tipo() == null ? "" : d.tipo();
    if (!TRABAJO.contains(tipo) && !LIBRES.contains(tipo) && !SIN_PROGRAMAR.equals(tipo)) {
      throw ErrorDeNegocio.invalido("Elige qué tendrá esa persona ese día.");
    }
    return aplicar(quien, p, f, tipo, d.sedeId(), d.motivo(), d.cubreA(), ahora);
  }

  /** Aplica el cambio de un día ya validado en lo básico. Devuelve el mensaje para la pantalla. */
  private String aplicar(
      UsuarioActual quien,
      Persona p,
      LocalDate f,
      String tipo,
      Short sedePedida,
      String motivoTexto,
      Long cubrePedido,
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
          throw ErrorDeNegocio.invalido("Ese día ya está programado así.");
        }
      }
      if (abierto(f, turno, ahora)) {
        throw ErrorDeNegocio.conflicto(
            "Ese turno ya empezó o está por empezar: ya no se programa. Lo que pase ahora se"
                + " resuelve en «Sedes y relevos».");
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
        aviso = " Cubre a " + cubierto + ".";
      }
      if (!reten) {
        sedeBitacora = sede.id();
      }
    } else if (LIBRES.contains(tipo)) {
      if (libre != null && libre.tipo().equals(tipo) && actuales.isEmpty()) {
        throw ErrorDeNegocio.invalido("Ese día ya está programado así.");
      }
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
        throw ErrorDeNegocio.invalido("Ese día ya está sin programar.");
      }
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

  /** Quita los turnos vigentes de ese día; ninguno puede haber empezado. */
  private void quitarTurnos(UsuarioActual quien, List<Turno> actuales, LocalDate f, Instant ahora) {
    for (Turno t : actuales) {
      if (abierto(f, t.turno(), ahora)) {
        throw ErrorDeNegocio.conflicto(
            "El turno que tenía ese día ya empezó o está por empezar: ya no se cambia desde la"
                + " programación. Lo que pase ahora se resuelve en «Sedes y relevos».");
      }
      // Si el turno ya tiene actividad, la base lo rechaza con su propio mensaje.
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
        if (Objects.equals(x.cubreA(), t.id())) {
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
      throw ErrorDeNegocio.invalido("Solo se programa hasta " + DIAS_ADELANTE + " días adelante.");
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
      if ("TITULAR".equals(t.tipo())) {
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
    exigir(quien);
    Instant ahora = reloj.instant();
    LocalDate hoy = ahora.atZone(Turnos.LIMA).toLocalDate();
    LocalDate f = fechaTexto == null || fechaTexto.isBlank() ? hoy : fecha(fechaTexto);
    return armarDia(f, ahora);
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
      if (t.cubreA() != null) {
        cubreA.put(t.cubreA(), t);
      }
    }
    Map<Long, Libre> libreDe = new HashMap<>();
    for (Libre l : repo.libres(f, f)) {
      libreDe.put(l.agenteId(), l);
    }
    List<Puesto> puestos = new ArrayList<>();
    int libres = 0;
    int cubiertos = 0;
    int sinProgramar = 0;
    for (Sede s : repo.sedes()) {
      for (String turno : List.of("DIURNO", "NOCTURNO")) {
        boolean editable = !abierto(f, turno, ahora);
        int trabajando = 0;
        List<Turno> sinTitular = new ArrayList<>();
        for (Turno t : delDia) {
          if (!"TITULAR".equals(t.tipo())
              || !Objects.equals(t.sedeId(), s.id())
              || !t.turno().equals(turno)) {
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
                  editable));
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
                  editable));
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
                  editable));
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
    LocalDate f = fechaProgramable(fechaTexto, ahora);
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
        aplicar(quien, p, f, puesto.turno(), puesto.sedeId(), null, puesto.titularId(), ahora);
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

  // ------------------------------------------------------------------ apoyo

  private static void exigir(UsuarioActual quien) {
    if (!quien.puede("ASIGNACIONES_EDITAR")) {
      throw new ErrorDeNegocio(403, "Solo el administrador ve y cambia la programación.");
    }
  }

  /** ¿Ya se abrió la ventana de relevo de ese turno (10 minutos antes de su inicio)? */
  private boolean abierto(LocalDate fecha, String turno, Instant ahora) {
    Instant inicio = turnos.inicio(new Turnos.TurnoOperativo(fecha, Turnos.Turno.valueOf(turno)));
    return !ahora.isBefore(inicio.minus(VENTANA));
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

  private static LocalDate fechaProgramable(String texto, Instant ahora) {
    LocalDate f = fecha(texto);
    LocalDate hoy = ahora.atZone(Turnos.LIMA).toLocalDate();
    if (f.isBefore(hoy)) {
      throw ErrorDeNegocio.invalido(
          "Ese día ya pasó: su asistencia se corrige en el tareo, no en la programación.");
    }
    if (f.isAfter(hoy.plusDays(DIAS_ADELANTE))) {
      throw ErrorDeNegocio.invalido("Solo se programa hasta " + DIAS_ADELANTE + " días adelante.");
    }
    return f;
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
