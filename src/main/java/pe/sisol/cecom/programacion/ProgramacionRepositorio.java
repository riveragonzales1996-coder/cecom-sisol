package pe.sisol.cecom.programacion;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Programación semanal (F1.5): turnos programados (tabla asignacion) y días libres. Siempre con
 * parámetros: nunca se arma SQL con texto de una persona.
 */
@Repository
public class ProgramacionRepositorio {

  /** Un agente vigente, sin datos personales: solo lo necesario para programarlo. */
  public record Persona(
      long id,
      String nombre,
      String tipo,
      Short sedeId,
      String turno,
      short zonaId,
      String zona,
      List<Short> descansos) {}

  /**
   * Un turno programado y vigente. tipo: TITULAR (puesto en una sede) o RETEN (de una zona).
   *
   * @param terminado si era una cobertura por horas y ya terminó, aunque el turno siga: esa plaza
   *     vuelve a estar sin asignar (D273)
   */
  public record Turno(
      long id,
      long agenteId,
      LocalDate fecha,
      String turno,
      String tipo,
      Short sedeId,
      String sede,
      short zonaId,
      Long cubreA,
      String motivo,
      Instant inicio,
      boolean terminado) {}

  /** Un día libre (vigente o no) de una persona. */
  public record Libre(long agenteId, LocalDate fecha, String tipo, boolean activo) {}

  /** Una sede vigente con los agentes que pide en cada turno. */
  public record Sede(
      short id, String codigo, String nombre, short zonaId, String zona, int diurno, int nocturno) {

    public int pide(String turno) {
      return "NOCTURNO".equals(turno) ? nocturno : diurno;
    }

    public String texto() {
      return codigo + " · " + nombre;
    }
  }

  private final JdbcClient jdbc;

  public ProgramacionRepositorio(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  // ------------------------------------------------------------------ personas y sedes

  private static final String PERSONA =
      """
      SELECT a.id, a.apellidos || ', ' || a.nombres AS nombre, a.tipo, a.sede_id, a.turno,
             a.zona_id, z.codigo AS zona, array_to_string(a.descansos, ',') AS descansos
        FROM agente a JOIN zona z ON z.id = a.zona_id WHERE a.activo
      """;

  private static List<Short> numeros(String lista) {
    List<Short> r = new ArrayList<>();
    if (lista != null && !lista.isEmpty()) {
      for (String x : lista.split(",")) {
        r.add(Short.valueOf(x));
      }
    }
    return List.copyOf(r);
  }

  private static Persona leerPersona(ResultSet rs, int n) throws SQLException {
    short sede = rs.getShort("sede_id");
    Short sedeId = rs.wasNull() ? null : sede;
    return new Persona(
        rs.getLong("id"),
        rs.getString("nombre"),
        rs.getString("tipo"),
        sedeId,
        rs.getString("turno"),
        rs.getShort("zona_id"),
        rs.getString("zona"),
        numeros(rs.getString("descansos")));
  }

  /** Agentes vigentes, por apellidos. */
  public List<Persona> personas() {
    return jdbc.sql(PERSONA + " ORDER BY a.apellidos, a.nombres, a.id")
        .query(ProgramacionRepositorio::leerPersona)
        .list();
  }

  /** Agentes por id, vigentes o no (para el Excel de un mes pasado, D242). Por apellidos. */
  public List<Persona> personasPorId(Collection<Long> ids) {
    if (ids.isEmpty()) {
      return List.of();
    }
    return jdbc.sql(
            """
            SELECT a.id, a.apellidos || ', ' || a.nombres AS nombre, a.tipo, a.sede_id, a.turno,
                   a.zona_id, z.codigo AS zona, array_to_string(a.descansos, ',') AS descansos
              FROM agente a JOIN zona z ON z.id = a.zona_id
             WHERE a.id IN (:ids)
             ORDER BY a.apellidos, a.nombres, a.id
            """)
        .param("ids", List.copyOf(ids))
        .query(ProgramacionRepositorio::leerPersona)
        .list();
  }

  public Optional<Persona> persona(long id) {
    return jdbc.sql(PERSONA + " AND a.id = :id")
        .param("id", id)
        .query(ProgramacionRepositorio::leerPersona)
        .optional();
  }

  private static final String SEDE =
      """
      SELECT s.id, s.codigo, s.nombre, s.zona_id, z.codigo AS zona,
             s.dot_diurno_con_arma + s.dot_diurno_sin_arma AS diurno,
             s.dot_nocturno_con_arma + s.dot_nocturno_sin_arma AS nocturno
        FROM sede s JOIN zona z ON z.id = s.zona_id WHERE s.activa
      """;

  private static Sede leerSede(ResultSet rs, int n) throws SQLException {
    return new Sede(
        rs.getShort("id"),
        rs.getString("codigo"),
        rs.getString("nombre"),
        rs.getShort("zona_id"),
        rs.getString("zona"),
        rs.getInt("diurno"),
        rs.getInt("nocturno"));
  }

  /** Sedes vigentes, por código. */
  public List<Sede> sedes() {
    return jdbc.sql(SEDE + " ORDER BY s.codigo").query(ProgramacionRepositorio::leerSede).list();
  }

  public Optional<Sede> sede(short id) {
    return jdbc.sql(SEDE + " AND s.id = :id")
        .param("id", id)
        .query(ProgramacionRepositorio::leerSede)
        .optional();
  }

  /** Feriados vigentes entre dos fechas: fecha → nombre. */
  public Map<LocalDate, String> feriados(LocalDate desde, LocalDate hasta) {
    Map<LocalDate, String> r = new LinkedHashMap<>();
    jdbc.sql(
            "SELECT fecha, nombre FROM feriado WHERE activo AND fecha BETWEEN :d AND :h"
                + " ORDER BY fecha")
        .param("d", desde)
        .param("h", hasta)
        .query(
            (rs, n) -> {
              r.put(rs.getObject("fecha", LocalDate.class), rs.getString("nombre"));
              return 0;
            })
        .list();
    return r;
  }

  // ------------------------------------------------------------------ turnos programados

  private static final String TURNO =
      """
      SELECT a.id, a.agente_id, a.fecha_operativa, a.turno, a.tipo, a.sede_id,
             s.codigo || ' · ' || s.nombre AS sede, a.zona_id, a.cubre_a, a.motivo, a.inicio,
             a.termino_en IS NOT NULL AS terminado
        FROM asignacion a LEFT JOIN sede s ON s.id = a.sede_id WHERE a.estado <> 'CANCELADA'
      """;

  private static Turno leerTurno(ResultSet rs, int n) throws SQLException {
    short sede = rs.getShort("sede_id");
    Short sedeId = rs.wasNull() ? null : sede;
    long cubre = rs.getLong("cubre_a");
    Long cubreA = rs.wasNull() ? null : cubre;
    return new Turno(
        rs.getLong("id"),
        rs.getLong("agente_id"),
        rs.getObject("fecha_operativa", LocalDate.class),
        rs.getString("turno"),
        rs.getString("tipo"),
        sedeId,
        rs.getString("sede"),
        rs.getShort("zona_id"),
        cubreA,
        rs.getString("motivo"),
        rs.getTimestamp("inicio").toInstant(),
        rs.getBoolean("terminado"));
  }

  /** Turnos vigentes entre dos fechas operativas. */
  public List<Turno> turnos(LocalDate desde, LocalDate hasta) {
    return jdbc.sql(TURNO + " AND a.fecha_operativa BETWEEN :d AND :h ORDER BY a.id")
        .param("d", desde)
        .param("h", hasta)
        .query(ProgramacionRepositorio::leerTurno)
        .list();
  }

  /** Turnos vigentes de una persona en un día (lo normal es uno o ninguno). */
  public List<Turno> turnosDe(long agenteId, LocalDate fecha) {
    return jdbc.sql(TURNO + " AND a.agente_id = :a AND a.fecha_operativa = :f ORDER BY a.id")
        .param("a", agenteId)
        .param("f", fecha)
        .query(ProgramacionRepositorio::leerTurno)
        .list();
  }

  /** Turnos vigentes de una persona entre dos fechas, por fecha. */
  public List<Turno> turnosDe(long agenteId, LocalDate desde, LocalDate hasta) {
    return jdbc.sql(
            TURNO
                + " AND a.agente_id = :a AND a.fecha_operativa BETWEEN :d AND :h"
                + " ORDER BY a.fecha_operativa, a.inicio, a.id")
        .param("a", agenteId)
        .param("d", desde)
        .param("h", hasta)
        .query(ProgramacionRepositorio::leerTurno)
        .list();
  }

  /**
   * Turnos de una persona que la base no deja quitar porque ya tienen actividad: relevo validado,
   * solicitud o retén en camino (las mismas condiciones del candado de la V11).
   */
  public Set<Long> turnosConActividad(long agenteId, LocalDate desde, LocalDate hasta) {
    return Set.copyOf(
        jdbc.sql(
                """
                SELECT a.id FROM asignacion a
                 WHERE a.agente_id = :a AND a.estado <> 'CANCELADA'
                   AND a.fecha_operativa BETWEEN :d AND :h
                   AND (a.estado = 'DESPACHADO'
                        OR EXISTS (SELECT 1 FROM relevo r
                                    WHERE r.asignacion_id = a.id
                                      AND (r.estado <> 'PENDIENTE'
                                           OR EXISTS (SELECT 1 FROM solicitud s
                                                WHERE (s.relevo_id = r.id OR s.relevo_origen_id = r.id)
                                                  AND s.estado IN ('PENDIENTE', 'AUTORIZADA'))
                                           OR EXISTS (SELECT 1 FROM envio_reten e
                                                WHERE e.relevo_id = r.id
                                                  AND e.estado = 'EN_CAMINO'))))
                """)
            .param("a", agenteId)
            .param("d", desde)
            .param("h", hasta)
            .query(Long.class)
            .list());
  }

  /**
   * Hace esperar a cualquier otra persona que quiera programar en la misma sede, día y turno, hasta
   * que termine esta operación: así dos personas a la vez no pasan el tope.
   */
  public void bloquearPlaza(short sedeId, LocalDate fecha, String turno) {
    jdbc.sql("SELECT pg_advisory_xact_lock(7412, hashtext(:k))")
        .param("k", sedeId + "|" + fecha + "|" + turno)
        .query((rs, n) -> 0)
        .single();
  }

  /**
   * Agentes programados y vigentes en una sede, un día y un turno. No cuenta la cobertura por horas
   * que ya terminó (D273).
   */
  public int ocupadas(short sedeId, LocalDate fecha, String turno) {
    return jdbc.sql(
            """
            SELECT count(*) FROM asignacion
             WHERE tipo = 'TITULAR' AND estado <> 'CANCELADA' AND termino_en IS NULL
               AND sede_id = :s AND fecha_operativa = :f AND turno = :t
            """)
        .param("s", sedeId)
        .param("f", fecha)
        .param("t", turno)
        .query(Integer.class)
        .single();
  }

  /** Una plaza: una sede en un turno. */
  public record Plaza(short sedeId, String turno) {}

  /**
   * Plazas con al menos un agente programado, por fecha. Cuenta lo mismo que «ocupadas»: no entra
   * la cobertura por horas que ya terminó (D273).
   */
  public Map<LocalDate, Set<Plaza>> plazasProgramadas(LocalDate desde, LocalDate hasta) {
    Map<LocalDate, Set<Plaza>> r = new HashMap<>();
    jdbc.sql(
            """
            SELECT DISTINCT fecha_operativa, sede_id, turno FROM asignacion
             WHERE tipo = 'TITULAR' AND estado <> 'CANCELADA' AND termino_en IS NULL
               AND fecha_operativa BETWEEN :d AND :h
            """)
        .param("d", desde)
        .param("h", hasta)
        .query(
            (rs, n) ->
                r.computeIfAbsent(
                        rs.getObject("fecha_operativa", LocalDate.class), k -> new HashSet<>())
                    .add(new Plaza(rs.getShort("sede_id"), rs.getString("turno"))))
        .list();
    return r;
  }

  /** Plazas que tienen al menos un titular propio vigente. */
  public Set<Plaza> plazasConTitular() {
    return Set.copyOf(
        jdbc.sql(
                """
                SELECT DISTINCT sede_id, turno FROM agente
                 WHERE activo AND tipo = 'TITULAR' AND sede_id IS NOT NULL AND turno IS NOT NULL
                """)
            .query((rs, n) -> new Plaza(rs.getShort("sede_id"), rs.getString("turno")))
            .list());
  }

  /**
   * Plazas donde todos los titulares vigentes ya tienen algo decidido ese día: día libre, o un
   * turno suyo o de retén, en su sede o en otra (la misma cuenta de «sin programar» de la Semana).
   * El «Feriado libre» de un feriado que después se quitó no cuenta: ese día se trabaja. El valor
   * dice si alguno tiene «Feriado libre» (D283).
   */
  public Map<LocalDate, Map<Plaza, Boolean>> plazasDecididas(LocalDate desde, LocalDate hasta) {
    Map<LocalDate, Map<Plaza, Boolean>> r = new HashMap<>();
    jdbc.sql(
            """
            SELECT f.fecha, a.sede_id, a.turno, coalesce(bool_or(l.tipo = 'FERIADO'), false) AS feriado
              FROM agente a
             CROSS JOIN (SELECT CAST(:d AS date) + n AS fecha
                           FROM generate_series(0, CAST(:h AS date) - CAST(:d AS date)) n) f
              LEFT JOIN dia_libre l ON l.agente_id = a.id AND l.fecha = f.fecha AND l.activo
                   AND (l.tipo <> 'FERIADO' OR EXISTS (
                        SELECT 1 FROM feriado x WHERE x.fecha = f.fecha AND x.activo))
             WHERE a.activo AND a.tipo = 'TITULAR' AND a.sede_id IS NOT NULL AND a.turno IS NOT NULL
             GROUP BY f.fecha, a.sede_id, a.turno
            HAVING bool_and(l.id IS NOT NULL OR EXISTS (
                     SELECT 1 FROM asignacion t
                      WHERE t.agente_id = a.id AND t.fecha_operativa = f.fecha
                        AND t.estado <> 'CANCELADA'))
            """)
        .param("d", desde)
        .param("h", hasta)
        .query(
            (rs, n) ->
                r.computeIfAbsent(rs.getObject("fecha", LocalDate.class), k -> new HashMap<>())
                    .put(
                        new Plaza(rs.getShort("sede_id"), rs.getString("turno")),
                        rs.getBoolean("feriado")))
        .list();
    return r;
  }

  public long crearTurno(
      long agenteId,
      String tipo,
      Short sedeId,
      short zonaId,
      LocalDate fecha,
      String turno,
      Instant inicio,
      Instant fin,
      Long cubreA,
      String motivo,
      long usuarioId) {
    return jdbc.sql(
            """
            INSERT INTO asignacion (agente_id, tipo, sede_id, zona_id, fecha_operativa, turno,
                   inicio, fin, cubre_a, motivo, creado_por)
            VALUES (:a, :tipo, :s, :z, :f, :t, :ini, :fin, :c, :m, :u) RETURNING id
            """)
        .param("a", agenteId)
        .param("tipo", tipo)
        .param("s", sedeId, Types.SMALLINT)
        .param("z", zonaId)
        .param("f", fecha)
        .param("t", turno)
        .param("ini", OffsetDateTime.ofInstant(inicio, ZoneOffset.UTC))
        .param("fin", OffsetDateTime.ofInstant(fin, ZoneOffset.UTC))
        .param("c", cubreA, Types.BIGINT)
        .param("m", motivo, Types.VARCHAR)
        .param("u", usuarioId)
        .query(Long.class)
        .single();
  }

  /** Quita un turno de la programación: queda como historia (CANCELADA), no se borra. */
  public int cancelarTurno(long id, long usuarioId) {
    return jdbc.sql(
            """
            UPDATE asignacion SET estado = 'CANCELADA', actualizado_por = :u, version = version + 1
             WHERE id = :id AND estado <> 'CANCELADA'
            """)
        .param("u", usuarioId)
        .param("id", id)
        .update();
  }

  /** El titular vuelve a trabajar ese día: quien lo cubría deja de figurar como su reemplazo. */
  public int soltarCobertura(long titularId, LocalDate fecha, long usuarioId) {
    return jdbc.sql(
            """
            UPDATE asignacion SET cubre_a = NULL, actualizado_por = :u, version = version + 1
             WHERE cubre_a = :t AND fecha_operativa = :f AND estado <> 'CANCELADA'
            """)
        .param("u", usuarioId)
        .param("t", titularId)
        .param("f", fecha)
        .update();
  }

  /**
   * El titular cambió de puesto habitual (otra sede, otro turno o ya no es titular): quien cubría
   * su puesto anterior en turnos que todavía no empiezan sigue trabajando ahí, pero deja de figurar
   * como su reemplazo. Si no, su puesto nuevo parecería cubierto.
   */
  public int soltarCoberturasFuturas(long titularId, Instant despuesDe, long usuarioId) {
    return jdbc.sql(
            """
            UPDATE asignacion SET cubre_a = NULL, actualizado_por = :u, version = version + 1
             WHERE cubre_a = :t AND inicio > :i AND estado <> 'CANCELADA'
            """)
        .param("u", usuarioId)
        .param("t", titularId)
        .param("i", OffsetDateTime.ofInstant(despuesDe, ZoneOffset.UTC))
        .update();
  }

  // ------------------------------------------------------------------ días libres

  /** Días libres vigentes entre dos fechas. */
  public List<Libre> libres(LocalDate desde, LocalDate hasta) {
    return jdbc.sql(
            """
            SELECT agente_id, fecha, tipo, activo FROM dia_libre
             WHERE activo AND fecha BETWEEN :d AND :h
            """)
        .param("d", desde)
        .param("h", hasta)
        .query(
            (rs, n) ->
                new Libre(
                    rs.getLong("agente_id"),
                    rs.getObject("fecha", LocalDate.class),
                    rs.getString("tipo"),
                    rs.getBoolean("activo")))
        .list();
  }

  /** Días libres vigentes de una persona entre dos fechas. */
  public List<Libre> libresDe(long agenteId, LocalDate desde, LocalDate hasta) {
    return jdbc.sql(
            """
            SELECT agente_id, fecha, tipo, activo FROM dia_libre
             WHERE activo AND agente_id = :a AND fecha BETWEEN :d AND :h ORDER BY fecha
            """)
        .param("a", agenteId)
        .param("d", desde)
        .param("h", hasta)
        .query(
            (rs, n) ->
                new Libre(
                    rs.getLong("agente_id"),
                    rs.getObject("fecha", LocalDate.class),
                    rs.getString("tipo"),
                    rs.getBoolean("activo")))
        .list();
  }

  /**
   * Las semanas (su lunes) que ya se armaron entre un lunes y un domingo: las que tienen a alguien
   * trabajando en un puesto o en su descanso. Una ausencia puesta con anticipación no cuenta.
   */
  public Set<LocalDate> semanasArmadas(LocalDate desde, LocalDate hasta) {
    return Set.copyOf(
        jdbc.sql(
                """
                SELECT DISTINCT date_trunc('week', x.f::timestamp)::date
                  FROM (SELECT fecha_operativa AS f FROM asignacion
                         WHERE tipo = 'TITULAR' AND estado <> 'CANCELADA'
                           AND fecha_operativa BETWEEN :d AND :h
                        UNION
                        SELECT fecha FROM dia_libre
                         WHERE activo AND tipo = 'DESCANSO' AND fecha BETWEEN :d AND :h) x
                """)
            .param("d", desde)
            .param("h", hasta)
            .query(LocalDate.class)
            .list());
  }

  public Optional<Libre> libreVigente(long agenteId, LocalDate fecha) {
    return jdbc.sql(
            """
            SELECT agente_id, fecha, tipo, activo FROM dia_libre
             WHERE activo AND agente_id = :a AND fecha = :f
            """)
        .param("a", agenteId)
        .param("f", fecha)
        .query(
            (rs, n) ->
                new Libre(
                    rs.getLong("agente_id"),
                    rs.getObject("fecha", LocalDate.class),
                    rs.getString("tipo"),
                    rs.getBoolean("activo")))
        .optional();
  }

  /**
   * Marca el día como libre. Si ese día ya tuvo un registro, se actualiza (uno por persona y día).
   */
  public void ponerLibre(long agenteId, LocalDate fecha, String tipo, long usuarioId) {
    jdbc.sql(
            """
            INSERT INTO dia_libre (agente_id, fecha, tipo, creado_por) VALUES (:a, :f, :t, :u)
            ON CONFLICT (agente_id, fecha) DO UPDATE
               SET tipo = EXCLUDED.tipo, activo = true, actualizado_por = EXCLUDED.creado_por,
                   version = dia_libre.version + 1
            """)
        .param("a", agenteId)
        .param("f", fecha)
        .param("t", tipo)
        .param("u", usuarioId)
        .update();
  }

  public int quitarLibre(long agenteId, LocalDate fecha, long usuarioId) {
    return jdbc.sql(
            """
            UPDATE dia_libre SET activo = false, actualizado_por = :u, version = version + 1
             WHERE agente_id = :a AND fecha = :f AND activo
            """)
        .param("u", usuarioId)
        .param("a", agenteId)
        .param("f", fecha)
        .update();
  }

  // ------------------------------------------------------------------ supervisores

  /** Un supervisor vigente de la lista, sin datos personales. */
  public record Sup(
      long id, String nombre, String turno, List<Short> zonas, List<Short> descansos) {}

  /** Lo anotado para un supervisor en un día: trabaja o descansa. */
  public record SupDia(long supervisorId, LocalDate fecha, boolean trabaja) {}

  private static final String SUP =
      """
      SELECT p.id, p.apellidos || ', ' || p.nombres AS nombre, p.turno,
             array_to_string(p.zonas, ',') AS zonas, array_to_string(p.descansos, ',') AS descansos
        FROM supervisor p WHERE p.activo
      """;

  private static Sup leerSup(ResultSet rs, int n) throws SQLException {
    return new Sup(
        rs.getLong("id"),
        rs.getString("nombre"),
        rs.getString("turno"),
        numeros(rs.getString("zonas")),
        numeros(rs.getString("descansos")));
  }

  /** Supervisores vigentes: primero los de día, por apellidos. */
  public List<Sup> supervisores() {
    return jdbc.sql(SUP + " ORDER BY p.turno, p.apellidos, p.nombres, p.id")
        .query(ProgramacionRepositorio::leerSup)
        .list();
  }

  public Optional<Sup> supervisor(long id) {
    return jdbc.sql(SUP + " AND p.id = :id")
        .param("id", id)
        .query(ProgramacionRepositorio::leerSup)
        .optional();
  }

  /** Lo anotado en la semana de los supervisores entre dos fechas. */
  public List<SupDia> supervisorDias(LocalDate desde, LocalDate hasta) {
    return jdbc.sql(
            "SELECT supervisor_id, fecha, trabaja FROM supervisor_dia WHERE fecha BETWEEN :d AND :h")
        .param("d", desde)
        .param("h", hasta)
        .query(
            (rs, n) ->
                new SupDia(
                    rs.getLong("supervisor_id"),
                    rs.getObject("fecha", LocalDate.class),
                    rs.getBoolean("trabaja")))
        .list();
  }

  /** Anota si un supervisor trabaja o descansa un día (uno por supervisor y día). */
  public void ponerSupervisorDia(
      long supervisorId, LocalDate fecha, boolean trabaja, long usuario) {
    jdbc.sql(
            """
            INSERT INTO supervisor_dia (supervisor_id, fecha, trabaja, creado_por)
            VALUES (:s, :f, :t, :u)
            ON CONFLICT (supervisor_id, fecha) DO UPDATE
               SET trabaja = EXCLUDED.trabaja, actualizado_por = EXCLUDED.creado_por,
                   version = supervisor_dia.version + 1
            """)
        .param("s", supervisorId)
        .param("f", fecha)
        .param("t", trabaja)
        .param("u", usuario)
        .update();
  }

  // ------------------------------------------------------------------ configuración

  public int config(String clave, int porDefecto) {
    return jdbc.sql("SELECT valor FROM configuracion WHERE clave = :c")
        .param("c", clave)
        .query(String.class)
        .optional()
        .map(Integer::parseInt)
        .orElse(porDefecto);
  }

  public int guardarConfig(String clave, int valor, long usuarioId) {
    return jdbc.sql(
            """
            UPDATE configuracion SET valor = :v, actualizado_por = :u, actualizado_en = now(),
                   version = version + 1
             WHERE clave = :c
            """)
        .param("v", String.valueOf(valor))
        .param("u", usuarioId)
        .param("c", clave)
        .update();
  }
}
