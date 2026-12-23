package pe.sisol.cecom.reportes;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.dominio.ReglasPulso;
import pe.sisol.cecom.dominio.TextoSeguro;
import pe.sisol.cecom.dominio.Turnos;
import pe.sisol.cecom.registro.Bitacora;
import pe.sisol.cecom.reportes.ReporteRepositorio.AlarmaFila;
import pe.sisol.cecom.reportes.ReporteRepositorio.EnServicio;
import pe.sisol.cecom.reportes.ReporteRepositorio.Hecho;
import pe.sisol.cecom.reportes.ReporteRepositorio.UltimaLectura;

/**
 * Reportes periódicos de los agentes (F1.7, D61): todos los agentes en servicio, de día y de noche,
 * se reportan cada cierto tiempo. El SERVIDOR calcula las rondas con su propia hora, decide si un
 * reporte vale (lectura reciente, confiable y dentro de la geocerca) y guarda una alarma cuando un
 * reporte no llega a tiempo. Nunca se mueve ni se corrige una ubicación.
 */
@Service
public class ServicioReportes {

  static final String CLAVE_DIA = "reporte.intervalo_dia_min";
  static final String CLAVE_NOCHE = "reporte.intervalo_noche_min";
  static final String CLAVE_TOLERANCIA = "pulso.tolerancia_min";
  static final String CLAVE_EDAD = "pulso.lectura_max_edad_min";
  static final String CLAVE_ACTIVO = "reporte.activo";
  private static final DateTimeFormatter HORA = DateTimeFormatter.ofPattern("HH:mm");

  /** Una ronda del turno. estado: PASADA, EN_CURSO o FUTURA. */
  public record RondaVista(String hora, String estado) {}

  /**
   * El reporte de un agente en una ronda: CUMPLIDA, EN_CURSO, OMITIDA, TARDIO (lo hizo a tiempo sin
   * señal y llegó tarde: decide el operador, D198), NO_INICIADA, NO_TOCA o SIN_CELULAR (no tenía
   * celular en esa ronda: no se le pide, D275).
   */
  public record Celda(String estado, String hora) {}

  public record AgenteVista(long agenteId, String agente, List<Celda> rondas) {}

  public record SedeVista(String codigo, String nombre, String zona, List<AgenteVista> agentes) {}

  /**
   * Una alarma por reporte omitido.
   *
   * @param tardio si después llegó un reporte hecho a tiempo sin señal (D198): cuándo lo hizo y
   *     cuándo llegó, para que decida quien atiende
   */
  public record Alarma(
      long id,
      String agente,
      String sede,
      String zona,
      String ronda,
      long minutos,
      boolean atendida,
      String atendidaPor,
      String atendidaHora,
      String nota,
      String tardio) {}

  public record Resumen(
      int enServicio, int cumplidos, int enCurso, int omitidos, int alarmasSinAtender) {}

  public record Panel(
      String fecha,
      String turno,
      int intervaloDia,
      int intervaloNoche,
      int tolerancia,
      String proxima,
      List<RondaVista> rondas,
      List<SedeVista> sedes,
      List<Alarma> alarmas,
      Resumen resumen,
      boolean puedoAtender,
      boolean puedoConfigurar,
      boolean activos,
      String activosDesde) {}

  /** Lo que se le responde a quien envía un reporte. */
  public record Resultado(boolean aceptado, String mensaje) {}

  private final ReporteRepositorio repo;
  private final Bitacora bitacora;
  private final Turnos turnos;
  private final Clock reloj;

  public ServicioReportes(ReporteRepositorio repo, Bitacora bitacora, Turnos turnos, Clock reloj) {
    this.repo = repo;
    this.bitacora = bitacora;
    this.turnos = turnos;
    this.reloj = reloj;
  }

  private static String hora(Instant i) {
    return HORA.format(i.atZone(Turnos.LIMA));
  }

  private static LocalTime local(Instant i) {
    return i.atZone(Turnos.LIMA).toLocalTime().withSecond(0).withNano(0);
  }

  private int intervalo(Turnos.Turno turno) {
    return turno == Turnos.Turno.DIURNO
        ? repo.configEntero(CLAVE_DIA, 180)
        : repo.configEntero(CLAVE_NOCHE, 150);
  }

  private ReglasPulso reglas() {
    return new ReglasPulso(
        repo.configEntero(CLAVE_TOLERANCIA, 10), repo.configEntero(CLAVE_EDAD, 3));
  }

  /** ¿Le toca esa ronda a ese agente? Solo si ya estaba en servicio y su servicio no terminó. */
  private static boolean leToca(EnServicio e, Instant ronda) {
    return !ronda.isBefore(e.desde()) && ronda.isBefore(e.hasta());
  }

  /**
   * D275: ¿en esa ronda todavía no tenía celular? Entonces no se le pide el reporte: no hay alarma
   * ni cuenta como omitido. Desde que se le quita la marca, las rondas que siguen sí cuentan.
   */
  private static boolean sinCelular(Map<Long, Instant> hasta, EnServicio e, Instant ronda) {
    Instant fin = hasta.get(e.agenteId());
    return fin != null && ronda.isBefore(fin);
  }

  // ------------------------------------------------------------------ panel

  @Transactional(readOnly = true)
  public Panel panel(UsuarioActual quien) {
    return panel(quien, reloj.instant());
  }

  /** El panel a una hora dada (las pruebas automáticas fijan la hora). */
  @Transactional(readOnly = true)
  public Panel panel(UsuarioActual quien, Instant ahora) {
    if (!quien.puede("PULSO_VER")) {
      throw new ErrorDeNegocio(403, "No tienes permiso para ver los reportes.");
    }
    Turnos.TurnoOperativo t = turnos.de(ahora);
    Instant inicio = turnos.inicio(t);
    Instant fin = turnos.fin(t);
    ReglasPulso reglas = reglas();
    ReporteRepositorio.Interruptor interruptor = repo.interruptor(CLAVE_ACTIVO);
    int tolerancia = repo.configEntero(CLAVE_TOLERANCIA, 10);
    List<Instant> rondas = ReglasPulso.rondas(inicio, fin, intervalo(t.turno()));
    Map<String, Instant> hecho = new HashMap<>();
    for (Hecho h : repo.hechos(t.fechaOperativa(), t.turno().name())) {
      hecho.put(h.agenteId() + "|" + h.ronda(), h.hora());
    }
    Map<String, Instant> tardio = new HashMap<>();
    for (ReporteRepositorio.Tardio x : repo.tardios(t.fechaOperativa(), t.turno().name())) {
      tardio.put(x.agenteId() + "|" + x.ronda(), x.hecho());
    }
    Map<Long, Instant> sinCelularHasta = repo.sinCelularHasta(inicio);
    List<RondaVista> vistaRondas = new ArrayList<>();
    String proxima = null;
    for (Instant r : rondas) {
      String estado =
          ahora.isBefore(r)
              ? "FUTURA"
              : ahora.isBefore(r.plus(Duration.ofMinutes(tolerancia))) ? "EN_CURSO" : "PASADA";
      if (proxima == null && "FUTURA".equals(estado) && interruptor.cuenta(r)) {
        proxima = hora(r);
      }
      vistaRondas.add(new RondaVista(hora(r), estado));
    }
    int cumplidos = 0;
    int enCurso = 0;
    int omitidos = 0;
    Map<String, SedeVista> sedes = new LinkedHashMap<>();
    List<EnServicio> personas =
        new ArrayList<>(repo.enServicio(t.fechaOperativa(), t.turno().name(), inicio, fin));
    personas.sort(
        java.util.Comparator.comparing(EnServicio::sedeCodigo).thenComparing(EnServicio::agente));
    for (EnServicio e : personas) {
      List<Celda> celdas = new ArrayList<>();
      for (Instant r : rondas) {
        if (!leToca(e, r) || !interruptor.cuenta(r)) {
          celdas.add(new Celda("NO_TOCA", null));
          continue;
        }
        Instant h = hecho.get(e.agenteId() + "|" + local(r));
        if (h == null && sinCelular(sinCelularHasta, e, r)) {
          celdas.add(new Celda("SIN_CELULAR", null));
          continue;
        }
        ReglasPulso.EstadoRonda estado = reglas.estado(r, ahora, h != null);
        switch (estado) {
          case CUMPLIDA -> cumplidos++;
          case EN_CURSO -> enCurso++;
          case OMITIDA -> omitidos++;
          default -> {}
        }
        Instant tarde = tardio.get(e.agenteId() + "|" + local(r));
        if (estado == ReglasPulso.EstadoRonda.OMITIDA && tarde != null) {
          // Sigue siendo una omisión para el sistema: la alarma la decide quien la atiende.
          celdas.add(new Celda("TARDIO", hora(tarde)));
          continue;
        }
        celdas.add(new Celda(estado.name(), h == null ? null : hora(h)));
      }
      sedes
          .computeIfAbsent(
              e.sedeCodigo(),
              k -> new SedeVista(e.sedeCodigo(), e.sedeNombre(), e.zona(), new ArrayList<>()))
          .agentes()
          .add(new AgenteVista(e.agenteId(), e.agente(), celdas));
    }
    List<Alarma> alarmas = new ArrayList<>();
    int sinAtender = 0;
    for (AlarmaFila a : repo.alarmas(t.fechaOperativa(), t.turno().name())) {
      boolean atendida = a.atendidaEn() != null;
      if (!atendida) {
        sinAtender++;
      }
      alarmas.add(
          new Alarma(
              a.id(),
              a.agente(),
              a.sede(),
              a.zona(),
              a.ronda().toString(),
              Math.max(0, Duration.between(a.inicio(), ahora).toMinutes()),
              atendida,
              a.atendidaPor(),
              atendida ? hora(a.atendidaEn()) : null,
              a.nota(),
              a.tardioHecho() == null
                  ? null
                  : "lo hizo a las "
                      + hora(a.tardioHecho())
                      + " sin señal; llegó a las "
                      + hora(a.tardioRecibido())));
    }
    return new Panel(
        t.fechaOperativa().toString(),
        t.turno().name(),
        repo.configEntero(CLAVE_DIA, 180),
        repo.configEntero(CLAVE_NOCHE, 150),
        tolerancia,
        proxima,
        vistaRondas,
        new ArrayList<>(sedes.values()),
        alarmas,
        // Quien tuvo dos tramos en el turno (D273) es una sola persona.
        new Resumen(
            (int) personas.stream().map(EnServicio::agenteId).distinct().count(),
            cumplidos,
            enCurso,
            omitidos,
            sinAtender),
        quien.puede("ALERTA_SILENCIAR"),
        quien.puede("CONFIG_EDITAR"),
        interruptor.activo(),
        interruptor.activo() && interruptor.desde().isAfter(inicio)
            ? hora(interruptor.desde())
            : null);
  }

  @Transactional(readOnly = true)
  public int alarmasSinAtender(UsuarioActual quien) {
    if (!quien.puede("PULSO_VER")) {
      throw new ErrorDeNegocio(403, "No tienes permiso para ver los reportes.");
    }
    return repo.sinAtender();
  }

  // ------------------------------------------------------------------ recibir un reporte

  /** Qué pasó con un reporte. */
  public enum Desenlace {
    /** Se aceptó: en su ronda, con una lectura reciente, confiable y dentro de la geocerca. */
    ACEPTADO,
    /** Esa ronda ya tenía un reporte aceptado. */
    YA_REGISTRADO,
    /** No se aceptó (ver el motivo); puede intentarlo de nuevo mientras la ronda siga abierta. */
    RECHAZADO,
    /** Lo hizo a tiempo sin señal y llegó con la ronda ya cerrada: lo decide el operador (D198). */
    LLEGO_TARDE,
    /** No está en servicio en este turno: no le toca reportarse (D141). */
    SIN_SERVICIO,
    /** No hay una ronda abierta que le toque. */
    SIN_RONDA
  }

  /**
   * Resultado de un reporte.
   *
   * @param ronda la ronda en la que se registró (null si no había ninguna)
   * @param hecho cuándo lo hizo el agente (hora del servidor menos la demora medida por el celular)
   * @param siguiente la próxima ronda del turno, si queda alguna
   */
  public record Evaluacion(
      Desenlace desenlace,
      ReglasPulso.Motivo motivo,
      LocalTime ronda,
      Instant hecho,
      Instant siguiente) {}

  /**
   * Registra el reporte de un agente desde el Simulador. La hora que decide es la del SERVIDOR
   * (ahora); la del celular solo se guarda. El reporte vale si hay una ronda abierta que le toca y
   * su última lectura es reciente, confiable y dentro de la geocerca.
   */
  @Transactional
  public Resultado registrar(
      long agenteId, UUID uuid, Instant horaCelular, String origen, Instant ahora) {
    Evaluacion e = procesar(agenteId, uuid, horaCelular, null, origen, ahora);
    return switch (e.desenlace()) {
      case SIN_SERVICIO ->
          throw ErrorDeNegocio.conflicto(
              "Ese agente no está en servicio en este turno: no le toca reportarse.");
      case SIN_RONDA ->
          throw ErrorDeNegocio.conflicto(
              !repo.interruptor(CLAVE_ACTIVO).activo()
                  ? "Los reportes de ronda están desactivados: no hace falta reportarse."
                  : e.siguiente() == null
                      ? "No hay ninguna ronda abierta y ya no quedan rondas en este turno."
                      : "Todavía no toca reportarse: la próxima ronda es a las "
                          + hora(e.siguiente())
                          + ".");
      case YA_REGISTRADO ->
          new Resultado(true, "El reporte de las " + e.ronda() + " ya estaba registrado.");
      case ACEPTADO -> new Resultado(true, "Reporte de las " + e.ronda() + " registrado.");
      case RECHAZADO, LLEGO_TARDE -> new Resultado(false, textoRechazo(e));
    };
  }

  /** Por qué no se aceptó, en palabras sencillas. */
  public static String textoRechazo(Evaluacion e) {
    if (e.desenlace() == Desenlace.LLEGO_TARDE) {
      return "Tu reporte de las "
          + e.ronda()
          + " lo hiciste a las "
          + hora(e.hecho())
          + " sin señal y llegó con la ronda ya cerrada: lo revisa el centro de control.";
    }
    return "El reporte de las "
        + e.ronda()
        + " no se aceptó: "
        + switch (e.motivo()) {
          case FUERA_GEOCERCA -> "la ubicación del celular está fuera de la geocerca.";
          case LECTURA_ANTIGUA -> "la última ubicación del celular es de hace varios minutos.";
          case BAJA_PRECISION ->
              "la ubicación del celular no es confiable (mala precisión o ubicación simulada).";
          case SIN_LECTURA -> "el celular no ha enviado ninguna ubicación.";
          case FUERA_DE_VENTANA -> "llegó fuera de la hora de la ronda.";
        };
  }

  /** Cuántos reportes de un agente llegaron desde esa hora (para el tope de la app). */
  @Transactional(readOnly = true)
  public int reportesDesde(long agenteId, Instant desde) {
    return repo.reportesDesde(agenteId, desde);
  }

  /**
   * Registra el reporte que envía la app del agente (F2.3). Igual que el del Simulador, pero el
   * celular dice cuánto tardó en llegar (su reloj interno, D168): si lo hizo a tiempo sin señal y
   * llegó con la ronda ya cerrada, se guarda y lo decide el operador (D198). Nunca se mueve ni se
   * corrige una ubicación.
   *
   * @param edadMs cuánto tardó desde que el agente lo hizo (null si el celular se reinició)
   */
  @Transactional
  public Evaluacion registrarDesdeApp(
      long agenteId, UUID uuid, Instant horaCelular, Integer edadMs, Instant ahora) {
    return procesar(agenteId, uuid, horaCelular, edadMs, "APP", ahora);
  }

  private Evaluacion procesar(
      long agenteId, UUID uuid, Instant horaCelular, Integer edadMs, String origen, Instant ahora) {
    // Cuándo lo hizo: la hora del servidor menos la demora que midió el celular con su reloj
    // interno. Sin esa demora (celular reiniciado), vale la hora en que llegó.
    Instant hecho = edadMs == null ? ahora : ahora.minusMillis(edadMs);
    Turnos.TurnoOperativo t = turnos.de(hecho);
    Instant inicio = turnos.inicio(t);
    Instant fin = turnos.fin(t);
    EnServicio e =
        repo.enServicioDe(agenteId, t.fechaOperativa(), t.turno().name(), inicio, fin, hecho)
            .orElse(null);
    if (e == null) {
      return new Evaluacion(Desenlace.SIN_SERVICIO, null, null, hecho, null);
    }
    Duration tolerancia = Duration.ofMinutes(repo.configEntero(CLAVE_TOLERANCIA, 10));
    ReporteRepositorio.Interruptor interruptor = repo.interruptor(CLAVE_ACTIVO);
    Instant abierta = null;
    Instant siguiente = null;
    for (Instant r : ReglasPulso.rondas(inicio, fin, intervalo(t.turno()))) {
      if (!interruptor.cuenta(r)) {
        continue; // D243: con los reportes desactivados, esa ronda no existe
      }
      if (!hecho.isBefore(r) && hecho.isBefore(r.plus(tolerancia))) {
        abierta = r;
      } else if (siguiente == null && hecho.isBefore(r) && leToca(e, r)) {
        // Hallazgo 305: solo una que le toque; a quien dobla hasta las 23:00 le decía la de las
        // 00:00.
        siguiente = r;
      }
    }
    if (abierta == null || !leToca(e, abierta)) {
      return new Evaluacion(Desenlace.SIN_RONDA, null, null, hecho, siguiente);
    }
    LocalTime ronda = local(abierta);
    if (repo.yaAceptado(agenteId, t.fechaOperativa(), ronda)) {
      return new Evaluacion(Desenlace.YA_REGISTRADO, null, ronda, hecho, siguiente);
    }
    UltimaLectura l = repo.lecturaHasta(agenteId, hecho).orElse(null);
    if (!ahora.isBefore(abierta.plus(tolerancia))) {
      // Lo hizo a tiempo, pero llegó con la ronda ya cerrada: no se acepta solo (D198).
      repo.guardar(
          uuid,
          agenteId,
          e.sedeId(),
          t.fechaOperativa(),
          t.turno().name(),
          ronda,
          horaCelular,
          ahora,
          l == null ? null : l.id(),
          Desenlace.LLEGO_TARDE.name(),
          origen,
          edadMs);
      return new Evaluacion(Desenlace.LLEGO_TARDE, null, ronda, hecho, siguiente);
    }
    ReglasPulso.Motivo motivo =
        reglas()
            .evaluar(
                abierta,
                hecho,
                l == null ? null : l.hora(),
                l != null && l.confiable(),
                l != null && l.enPuesto());
    repo.guardar(
        uuid,
        agenteId,
        e.sedeId(),
        t.fechaOperativa(),
        t.turno().name(),
        ronda,
        horaCelular,
        ahora,
        l == null ? null : l.id(),
        motivo == null ? null : motivo.name(),
        origen,
        edadMs);
    return new Evaluacion(
        motivo == null ? Desenlace.ACEPTADO : Desenlace.RECHAZADO, motivo, ronda, hecho, siguiente);
  }

  /**
   * D247: ¿la ubicación con la que se evaluó un reporte hecho a esa hora estaba marcada como
   * simulada? Sirve para decírselo claro al agente («desactívala») en vez de «tu GPS no está
   * preciso».
   */
  @Transactional(readOnly = true)
  public boolean conUbicacionSimulada(long agenteId, Instant hecho) {
    return repo.lecturaHasta(agenteId, hecho).map(UltimaLectura::simulada).orElse(false);
  }

  /**
   * Las rondas del turno en curso que le tocan a un agente, para que su celular suene a tiempo
   * (F2.3). Solo si está en servicio (D141): antes de su llegada no le toca ninguna.
   *
   * @param abierta la ronda abierta ahora, si le toca (null si no hay)
   * @param cierra hasta cuándo puede reportarse en la ronda abierta
   * @param hecha si ya tiene su reporte aceptado en la ronda abierta
   * @param proximas las rondas que faltan en su turno
   */
  public record RondasDelAgente(
      Instant abierta, Instant cierra, boolean hecha, List<Instant> proximas, int toleranciaMin) {}

  @Transactional(readOnly = true)
  public Optional<RondasDelAgente> rondasDe(long agenteId, Instant ahora) {
    Turnos.TurnoOperativo t = turnos.de(ahora);
    Instant inicio = turnos.inicio(t);
    Instant fin = turnos.fin(t);
    EnServicio e =
        repo.enServicioDe(agenteId, t.fechaOperativa(), t.turno().name(), inicio, fin, ahora)
            .orElse(null);
    if (e == null) {
      return Optional.empty();
    }
    int tolerancia = repo.configEntero(CLAVE_TOLERANCIA, 10);
    ReporteRepositorio.Interruptor interruptor = repo.interruptor(CLAVE_ACTIVO);
    Instant abierta = null;
    List<Instant> proximas = new ArrayList<>();
    for (Instant r : ReglasPulso.rondas(inicio, fin, intervalo(t.turno()))) {
      // D243: con los reportes desactivados no le toca ninguna (el celular deja de sonar).
      if (!leToca(e, r) || !interruptor.cuenta(r)) {
        continue;
      }
      if (ahora.isBefore(r)) {
        proximas.add(r);
      } else if (ahora.isBefore(r.plus(Duration.ofMinutes(tolerancia)))) {
        abierta = r;
      }
    }
    boolean hecha =
        abierta != null && repo.yaAceptado(agenteId, t.fechaOperativa(), local(abierta));
    return Optional.of(
        new RondasDelAgente(
            abierta,
            abierta == null ? null : abierta.plus(Duration.ofMinutes(tolerancia)),
            hecha,
            List.copyOf(proximas),
            tolerancia));
  }

  // ------------------------------------------------------------------ alarmas

  /**
   * Revisa las rondas vencidas del turno en curso y guarda una alarma por cada reporte que no
   * llegó. Lo llama el revisor automático cada medio minuto. Devuelve cuántas alarmas nuevas hubo.
   *
   * <p>D275: a quien no tenía celular en esa ronda no se le pide el reporte y no hay alarma, aunque
   * se le registre su ingreso tarde o se le quite la marca a mitad del turno.
   */
  @Transactional
  public int revisarOmitidos(Instant ahora) {
    Turnos.TurnoOperativo t = turnos.de(ahora);
    Instant inicio = turnos.inicio(t);
    Instant fin = turnos.fin(t);
    repo.cerrarDeTurnosAnteriores(inicio, ahora);
    int tolerancia = repo.configEntero(CLAVE_TOLERANCIA, 10);
    ReporteRepositorio.Interruptor interruptor = repo.interruptor(CLAVE_ACTIVO);
    List<Instant> vencidas = new ArrayList<>();
    for (Instant r : ReglasPulso.rondas(inicio, fin, intervalo(t.turno()))) {
      // D243: una ronda de cuando los reportes estaban desactivados no da alarma.
      if (!ahora.isBefore(r.plus(Duration.ofMinutes(tolerancia))) && interruptor.cuenta(r)) {
        vencidas.add(r);
      }
    }
    if (vencidas.isEmpty()) {
      return 0;
    }
    java.util.Set<String> hecho = new java.util.HashSet<>();
    for (Hecho h : repo.hechos(t.fechaOperativa(), t.turno().name())) {
      hecho.add(h.agenteId() + "|" + h.ronda());
    }
    Map<Long, Instant> sinCelularHasta = repo.sinCelularHasta(inicio);
    int nuevas = 0;
    for (EnServicio e : repo.enServicio(t.fechaOperativa(), t.turno().name(), inicio, fin)) {
      for (Instant r : vencidas) {
        LocalTime ronda = local(r);
        if (leToca(e, r)
            && !hecho.contains(e.agenteId() + "|" + ronda)
            && !sinCelular(sinCelularHasta, e, r)) {
          nuevas +=
              repo.crearAlarma(
                  "PULSO_OMITIDO:" + e.agenteId() + ":" + t.fechaOperativa() + ":" + ronda,
                  e.sedeId(),
                  e.agenteId(),
                  t.fechaOperativa(),
                  t.turno().name(),
                  ronda,
                  r.plus(Duration.ofMinutes(tolerancia)));
        }
      }
    }
    return nuevas;
  }

  /** Quien atiende una alarma escribe qué pasó. La alarma no se borra: queda como atendida. */
  @Transactional
  public String atender(UsuarioActual quien, long id, String texto) {
    String nota = notaValida(quien, texto);
    if (!atenderUna(quien, id, nota, null)) {
      throw ErrorDeNegocio.conflicto("Esa alarma ya fue atendida.");
    }
    return "Alarma atendida. Quedó anotado en la bitácora.";
  }

  /**
   * D216: varias alarmas marcadas, una sola nota. Cada una queda en la bitácora con esa nota. Las
   * que alguien atendió mientras tanto se saltan y se cuentan en el mensaje.
   */
  @Transactional
  public String atenderVarias(UsuarioActual quien, List<Long> ids, String texto) {
    String nota = notaValida(quien, texto);
    List<Long> lista = idsValidos(ids);
    int hechas = 0;
    for (Long id : lista) {
      if (atenderUna(quien, id, nota, lista.size())) {
        hechas++;
      }
    }
    int saltadas = lista.size() - hechas;
    if (hechas == 0) {
      throw ErrorDeNegocio.conflicto("Esas alarmas ya fueron atendidas.");
    }
    return (hechas == 1 ? "1 alarma atendida" : hechas + " alarmas atendidas")
        + (saltadas == 0
            ? ""
            : " ("
                + saltadas
                + (saltadas == 1 ? " ya estaba atendida" : " ya estaban atendidas")
                + ")")
        + ". Quedó anotado en la bitácora.";
  }

  /** Máximo de alarmas que se atienden de una vez (todas las de un turno caben con holgura). */
  static final int MAX_VARIAS = 300;

  public static List<Long> idsValidos(List<Long> ids) {
    if (ids == null || ids.isEmpty()) {
      throw ErrorDeNegocio.invalido("Marca al menos una.");
    }
    List<Long> lista = ids.stream().filter(java.util.Objects::nonNull).distinct().toList();
    if (lista.isEmpty()) {
      throw ErrorDeNegocio.invalido("Marca al menos una.");
    }
    if (lista.size() > MAX_VARIAS) {
      throw ErrorDeNegocio.invalido("Se pueden atender hasta " + MAX_VARIAS + " de una vez.");
    }
    return lista;
  }

  private String notaValida(UsuarioActual quien, String texto) {
    if (!quien.puede("ALERTA_SILENCIAR")) {
      throw new ErrorDeNegocio(403, "No tienes permiso para atender alarmas.");
    }
    String nota = TextoSeguro.limpiar(texto == null ? "" : texto, 300);
    if (nota.codePointCount(0, nota.length()) < 5) {
      throw ErrorDeNegocio.invalido(
          "Escribe qué pasó con el agente (al menos 5 letras): por ejemplo, «Se le llamó y"
              + " contestó, está en su puesto».");
    }
    return nota;
  }

  /**
   * Atiende una alarma; falso si ya estaba atendida. {@code grupo}: cuántas se atendieron juntas.
   */
  private boolean atenderUna(UsuarioActual quien, long id, String nota, Integer grupo) {
    AlarmaFila a =
        repo.alarma(id).orElseThrow(() -> ErrorDeNegocio.noExiste("Esa alarma no existe."));
    if (a.atendidaEn() != null || repo.atender(id, quien.id(), nota, reloj.instant()) == 0) {
      return false;
    }
    Map<String, String> d = new LinkedHashMap<>();
    d.put("agente", a.agente());
    d.put("ronda", a.ronda().toString());
    d.put("nota", nota);
    if (grupo != null) {
      d.put("atendidas_juntas", String.valueOf(grupo));
    }
    bitacora.deUsuario(quien, a.sedeId(), "ALARMA_REPORTE_ATENDIDA", d);
    return true;
  }

  // ------------------------------------------------------------------ configuración

  /**
   * D243: activa o desactiva los reportes de ronda en todo el sistema (solo el administrador).
   * Desactivados, los celulares dejan de pedir el reporte y no salta la alarma de reporte omitido;
   * las alarmas que ya estaban siguen para atender. Al activarlos, cuentan las rondas que empiezan
   * desde ese momento. Queda en la bitácora.
   */
  @Transactional
  public String activar(UsuarioActual quien, Boolean activo) {
    return activar(quien, activo, reloj.instant());
  }

  /** Lo mismo a una hora dada (las pruebas automáticas fijan la hora). */
  @Transactional
  public String activar(UsuarioActual quien, Boolean activo, Instant ahora) {
    if (!quien.puede("CONFIG_EDITAR")) {
      throw new ErrorDeNegocio(
          403, "Solo el administrador activa o desactiva los reportes de ronda.");
    }
    if (activo == null) {
      throw ErrorDeNegocio.invalido("Indica si los reportes quedan activados o desactivados.");
    }
    if (repo.interruptor(CLAVE_ACTIVO).activo() == activo) {
      throw ErrorDeNegocio.invalido(
          activo ? "Los reportes ya están activados." : "Los reportes ya están desactivados.");
    }
    repo.guardarInterruptor(CLAVE_ACTIVO, activo, quien.id(), ahora);
    Map<String, String> d = new LinkedHashMap<>();
    d.put("desde", hora(ahora));
    bitacora.deUsuario(quien, activo ? "REPORTES_ACTIVADOS" : "REPORTES_DESACTIVADOS", d);
    return activo
        ? "Reportes de ronda activados desde las "
            + hora(ahora)
            + ": cuentan las rondas que empiezan desde ahora y los celulares vuelven a pedir el"
            + " reporte."
        : "Reportes de ronda desactivados: los celulares dejan de pedir el reporte y no saltan"
            + " alarmas de reporte omitido. Las alarmas que ya estaban siguen para atender.";
  }

  /** Cada cuántos minutos se reportan y cuánto se espera antes de la alarma (solo el ADMIN). */
  @Transactional
  public String configurar(UsuarioActual quien, Integer dia, Integer noche, Integer tolerancia) {
    if (!quien.puede("CONFIG_EDITAR")) {
      throw new ErrorDeNegocio(403, "Solo el administrador cambia los minutos de los reportes.");
    }
    if (dia == null || dia < 30 || dia > 360 || noche == null || noche < 30 || noche > 360) {
      throw ErrorDeNegocio.invalido(
          "Los minutos entre reportes deben ser un número entero entre 30 y 360.");
    }
    if (tolerancia == null || tolerancia < 1 || tolerancia > 60) {
      throw ErrorDeNegocio.invalido(
          "La espera antes de la alarma debe estar entre 1 y 60 minutos.");
    }
    if (tolerancia >= dia || tolerancia >= noche) {
      throw ErrorDeNegocio.invalido(
          "La espera antes de la alarma debe ser menor que los minutos entre reportes.");
    }
    int antesDia = repo.configEntero(CLAVE_DIA, 180);
    int antesNoche = repo.configEntero(CLAVE_NOCHE, 150);
    int antesTol = repo.configEntero(CLAVE_TOLERANCIA, 10);
    if (antesDia == dia && antesNoche == noche && antesTol == tolerancia) {
      throw ErrorDeNegocio.invalido("Esos son los valores que ya están guardados.");
    }
    repo.guardarConfig(CLAVE_DIA, dia, quien.id());
    repo.guardarConfig(CLAVE_NOCHE, noche, quien.id());
    repo.guardarConfig(CLAVE_TOLERANCIA, tolerancia, quien.id());
    Map<String, String> d = new LinkedHashMap<>();
    d.put("de_dia", antesDia + " > " + dia + " min");
    d.put("de_noche", antesNoche + " > " + noche + " min");
    d.put("espera", antesTol + " > " + tolerancia + " min");
    bitacora.deUsuario(quien, "REPORTES_CONFIGURADOS", d);
    return "Guardado: reportes cada "
        + dia
        + " minutos de día y cada "
        + noche
        + " de noche; la alarma salta a los "
        + tolerancia
        + " minutos sin reporte. Vale desde ahora.";
  }
}
