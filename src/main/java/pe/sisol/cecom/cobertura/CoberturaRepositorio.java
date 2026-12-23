package pe.sisol.cecom.cobertura;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Lecturas y escrituras de las solicitudes para cubrir un puesto sin asignar (F1.6, D113). */
@Repository
public class CoberturaRepositorio {

  /** Una solicitud de cobertura, con los nombres que se muestran en pantalla. */
  public record Solicitud(
      long id,
      short sedeId,
      String sede,
      short zonaId,
      String zona,
      LocalDate fecha,
      String turno,
      long agenteId,
      String agente,
      String motivo,
      String estado,
      long solicitadoPorId,
      String solicitadoPor,
      Instant solicitadoEn,
      int minutos,
      String resueltoPor,
      Instant resueltoEn,
      String motivoResolucion,
      Integer horas) {}

  /**
   * Un agente que puede cubrir el puesto. situacion: LIBRE (no tiene nada programado ese día),
   * DESCANSO (está en su día de descanso), FERIADO (feriado libre) o DOBLE (sale del turno anterior
   * y se quedaría en doble turno; sedeAnterior dice dónde trabajó).
   */
  public record Candidato(
      long id,
      String nombre,
      String tipo,
      short zonaId,
      String zona,
      String situacion,
      String sedeAnterior,
      boolean turnoPropioDespues) {}

  private final JdbcClient jdbc;

  public CoberturaRepositorio(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  private static Instant instante(ResultSet rs, String columna) throws SQLException {
    Timestamp t = rs.getTimestamp(columna);
    return t == null ? null : t.toInstant();
  }

  private static final String SOLICITUD =
      """
      SELECT c.id, c.sede_id, s.codigo || ' · ' || s.nombre AS sede, c.zona_id, z.codigo AS zona,
             c.fecha_operativa, c.turno, c.agente_id, a.apellidos || ', ' || a.nombres AS agente,
             c.motivo, c.estado, c.solicitado_por, u.nombre AS solicitado_por_nombre,
             c.solicitado_en,
             floor(extract(epoch FROM now() - c.solicitado_en) / 60)::integer AS minutos,
             r.nombre AS resuelto_por_nombre, c.resuelto_en, c.motivo_resolucion, c.horas
        FROM cobertura c
        JOIN sede s ON s.id = c.sede_id
        JOIN zona z ON z.id = c.zona_id
        JOIN agente a ON a.id = c.agente_id
        JOIN usuario u ON u.id = c.solicitado_por
        LEFT JOIN usuario r ON r.id = c.resuelto_por
      """;

  private static Solicitud leer(ResultSet rs, int n) throws SQLException {
    return new Solicitud(
        rs.getLong("id"),
        rs.getShort("sede_id"),
        rs.getString("sede"),
        rs.getShort("zona_id"),
        rs.getString("zona"),
        rs.getObject("fecha_operativa", LocalDate.class),
        rs.getString("turno"),
        rs.getLong("agente_id"),
        rs.getString("agente"),
        rs.getString("motivo"),
        rs.getString("estado"),
        rs.getLong("solicitado_por"),
        rs.getString("solicitado_por_nombre"),
        instante(rs, "solicitado_en"),
        rs.getInt("minutos"),
        rs.getString("resuelto_por_nombre"),
        instante(rs, "resuelto_en"),
        rs.getString("motivo_resolucion"),
        rs.getObject("horas", Integer.class));
  }

  public Optional<Solicitud> solicitud(long id) {
    return jdbc.sql(SOLICITUD + " WHERE c.id = :id")
        .param("id", id)
        .query(CoberturaRepositorio::leer)
        .optional();
  }

  /** Pendientes y resueltas en las últimas 24 horas; de una zona, o de todas si zona es null. */
  public List<Solicitud> recientes(Short zona) {
    return jdbc.sql(
            SOLICITUD
                + """
                 WHERE (c.estado = 'PENDIENTE' OR c.resuelto_en > now() - interval '24 hours')
                   AND (CAST(:z AS smallint) IS NULL OR c.zona_id = CAST(:z AS smallint))
                 ORDER BY (c.estado = 'PENDIENTE') DESC, c.solicitado_en DESC, c.id DESC
                 LIMIT 200
                """)
        .param("z", zona, Types.SMALLINT)
        .query(CoberturaRepositorio::leer)
        .list();
  }

  /** Solicitudes pendientes para una sede en un turno. */
  public int pendientes(short sedeId, LocalDate fecha, String turno) {
    return jdbc.sql(
            """
            SELECT count(*) FROM cobertura
             WHERE estado = 'PENDIENTE' AND sede_id = :s AND fecha_operativa = :f AND turno = :t
            """)
        .param("s", sedeId)
        .param("f", fecha)
        .param("t", turno)
        .query(Integer.class)
        .single();
  }

  /**
   * Agentes que pueden cubrir un puesto en ese turno (D118, D119): vigentes, sin turno ese día, sin
   * permiso, descanso médico ni vacaciones, que no trabajan el turno pegado (el anterior al diurno
   * o el siguiente al nocturno) y sin otra solicitud pendiente ese día. Primero los de la zona.
   *
   * @param soloAgente si no es null, comprueba solo a ese agente
   * @param exceptoSolicitud solicitud pendiente que no cuenta (la que se está autorizando)
   */
  public List<Candidato> candidatos(
      LocalDate fecha, String turno, short zonaSede, Long soloAgente, Long exceptoSolicitud) {
    boolean diurno = "DIURNO".equals(turno);
    return jdbc.sql(
            """
            SELECT a.id, a.apellidos || ', ' || a.nombres AS nombre, a.tipo, a.zona_id,
                   z.codigo AS zona, coalesce(d.tipo, 'LIBRE') AS situacion
              FROM agente a
              JOIN zona z ON z.id = a.zona_id
              LEFT JOIN dia_libre d ON d.agente_id = a.id AND d.fecha = :f AND d.activo
             WHERE a.activo
               AND (CAST(:solo AS bigint) IS NULL OR a.id = CAST(:solo AS bigint))
               AND (d.id IS NULL OR d.tipo IN ('DESCANSO', 'FERIADO'))
               AND NOT EXISTS (
                     SELECT 1 FROM asignacion x
                      WHERE x.agente_id = a.id AND x.estado <> 'CANCELADA'
                        AND (x.fecha_operativa = :f
                             OR (x.fecha_operativa = :fp AND x.turno = :tp)))
               AND NOT EXISTS (
                     SELECT 1 FROM cobertura c
                      WHERE c.agente_id = a.id AND c.fecha_operativa = :f
                        AND c.estado = 'PENDIENTE'
                        AND (CAST(:exc AS bigint) IS NULL OR c.id <> CAST(:exc AS bigint)))
             ORDER BY (a.zona_id = :z) DESC, a.apellidos, a.nombres, a.id
             LIMIT 300
            """)
        .param("f", fecha)
        .param("fp", diurno ? fecha.minusDays(1) : fecha.plusDays(1))
        .param("tp", diurno ? "NOCTURNO" : "DIURNO")
        .param("z", zonaSede)
        .param("solo", soloAgente, Types.BIGINT)
        .param("exc", exceptoSolicitud, Types.BIGINT)
        .query(
            (rs, n) ->
                new Candidato(
                    rs.getLong("id"),
                    rs.getString("nombre"),
                    rs.getString("tipo"),
                    rs.getShort("zona_id"),
                    rs.getString("zona"),
                    rs.getString("situacion"),
                    null,
                    false))
        .list();
  }

  /**
   * Agentes que pueden cubrir el puesto en DOBLE TURNO (D121): trabajaron el turno anterior con su
   * relevo validado (en cualquier sede), no tienen puesto en el turno que se cubre, no están de
   * permiso, descanso médico ni vacaciones ese día, y no tienen otra solicitud en curso para ese
   * turno. Primero los que salen de la misma sede y luego los de la zona. Quien ya se quedó unas
   * horas de ese turno y las terminó puede volver a quedarse (D273).
   */
  public List<Candidato> candidatosDoble(
      LocalDate fecha,
      String turno,
      short sedeId,
      short zonaSede,
      Long soloAgente,
      Long exceptoSolicitud) {
    boolean diurno = "DIURNO".equals(turno);
    return jdbc.sql(
            """
            SELECT a.id, a.apellidos || ', ' || a.nombres AS nombre, a.tipo, a.zona_id,
                   z.codigo AS zona, sa.nombre AS sede_anterior,
                   EXISTS (SELECT 1 FROM asignacion d
                            WHERE d.agente_id = a.id AND d.estado <> 'CANCELADA'
                              AND d.fecha_operativa = :fd AND d.turno = :ta) AS turno_despues
              FROM agente a
              JOIN zona z ON z.id = a.zona_id
              JOIN asignacion p ON p.agente_id = a.id AND p.tipo = 'TITULAR'
                   AND p.estado <> 'CANCELADA' AND p.fecha_operativa = :fa AND p.turno = :ta
              JOIN relevo rp ON rp.asignacion_id = p.id
                   AND rp.estado IN ('VALIDADO', 'VALIDADO_CON_EXCEPCION')
              JOIN sede sa ON sa.id = p.sede_id
             WHERE a.activo
               AND (CAST(:solo AS bigint) IS NULL OR a.id = CAST(:solo AS bigint))
               AND NOT EXISTS (
                     SELECT 1 FROM asignacion x
                      WHERE x.agente_id = a.id AND x.estado <> 'CANCELADA'
                        AND x.termino_en IS NULL
                        AND x.fecha_operativa = :f AND x.turno = :t)
               AND NOT EXISTS (
                     SELECT 1 FROM dia_libre d
                      WHERE d.agente_id = a.id AND d.fecha = :f AND d.activo
                        AND d.tipo NOT IN ('DESCANSO', 'FERIADO'))
               AND NOT EXISTS (
                     SELECT 1 FROM cobertura c
                      WHERE c.agente_id = a.id AND c.fecha_operativa = :f
                        AND c.estado = 'PENDIENTE'
                        AND (CAST(:exc AS bigint) IS NULL OR c.id <> CAST(:exc AS bigint)))
               AND NOT EXISTS (
                     SELECT 1 FROM solicitud s
                      WHERE s.agente_id = a.id AND s.fecha_operativa = :f AND s.turno = :t
                        AND s.estado IN ('PENDIENTE', 'AUTORIZADA') AND s.termino_en IS NULL)
             ORDER BY (p.sede_id = :s) DESC, (a.zona_id = :z) DESC, a.apellidos, a.nombres, a.id
             LIMIT 300
            """)
        .param("f", fecha)
        .param("t", turno)
        .param("fa", diurno ? fecha.minusDays(1) : fecha)
        .param("ta", diurno ? "NOCTURNO" : "DIURNO")
        .param("fd", diurno ? fecha : fecha.plusDays(1))
        .param("s", sedeId)
        .param("z", zonaSede)
        .param("solo", soloAgente, Types.BIGINT)
        .param("exc", exceptoSolicitud, Types.BIGINT)
        .query(
            (rs, n) ->
                new Candidato(
                    rs.getLong("id"),
                    rs.getString("nombre"),
                    rs.getString("tipo"),
                    rs.getShort("zona_id"),
                    rs.getString("zona"),
                    "DOBLE",
                    rs.getString("sede_anterior"),
                    rs.getBoolean("turno_despues")))
        .list();
  }

  /**
   * Si a esa hora ya había terminado una cobertura por horas de esa sede en ese turno: entonces las
   * horas de la siguiente se cuentan desde que se pide, porque las de en medio no las trabajó nadie
   * (D273).
   */
  public boolean terminoUna(short sedeId, LocalDate fecha, String turno, Instant antesDe) {
    return jdbc.sql(
            """
            SELECT EXISTS (SELECT 1 FROM asignacion
                            WHERE sede_id = :s AND fecha_operativa = :f AND turno = :t
                              AND termino_en <= CAST(:h AS timestamptz))
            """)
        .param("s", sedeId)
        .param("f", fecha)
        .param("t", turno)
        .param("h", OffsetDateTime.ofInstant(antesDe, ZoneOffset.UTC))
        .query(Boolean.class)
        .single();
  }

  public long crear(
      short sedeId,
      short zonaId,
      LocalDate fecha,
      String turno,
      long agenteId,
      String motivo,
      Integer horas,
      long usuarioId) {
    return jdbc.sql(
            """
            INSERT INTO cobertura (sede_id, zona_id, fecha_operativa, turno, agente_id, motivo,
                   horas, solicitado_por)
            VALUES (:s, :z, :f, :t, :a, :m, :h, :u) RETURNING id
            """)
        .param("s", sedeId)
        .param("z", zonaId)
        .param("f", fecha)
        .param("t", turno)
        .param("a", agenteId)
        .param("m", motivo)
        .param("h", horas, Types.SMALLINT)
        .param("u", usuarioId)
        .query(Long.class)
        .single();
  }

  /** Decide una solicitud que sigue pendiente. Devuelve 0 si otra persona se adelantó. */
  public int resolver(long id, String estado, long usuarioId, String motivo, Long asignacionId) {
    return jdbc.sql(
            """
            UPDATE cobertura SET estado = :e, resuelto_por = :u, motivo_resolucion = :m,
                   asignacion_id = :a
             WHERE id = :id AND estado = 'PENDIENTE'
            """)
        .param("e", estado)
        .param("u", usuarioId)
        .param("m", motivo, Types.VARCHAR)
        .param("a", asignacionId, Types.BIGINT)
        .param("id", id)
        .update();
  }
}
