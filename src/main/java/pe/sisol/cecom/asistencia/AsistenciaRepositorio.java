package pe.sisol.cecom.asistencia;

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
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Consultas de la confirmación de asistencia y de sus alertas (F1.7, segunda parte). */
@Repository
public class AsistenciaRepositorio {

  /**
   * Una persona programada en un turno, con su última respuesta (si respondió).
   *
   * @param llegoEn cuándo marcó su llegada a ese turno, o null; si ya llegó, cuenta como que
   *     confirmó (D265)
   * @param sinCelular si no tiene celular (D274): no se le puede pedir que confirme
   */
  public record Programado(
      long asignacionId,
      long agenteId,
      String agente,
      Short sedeId,
      String puesto,
      short zonaId,
      String zona,
      Boolean asistira,
      String motivo,
      Instant respondioEn,
      Instant llegoEn,
      boolean sinCelular) {}

  /** El próximo turno de un agente (el que tendrá que confirmar), con su última respuesta. */
  public record Proximo(
      LocalDate fecha,
      String turno,
      Instant inicio,
      String puesto,
      Boolean asistira,
      String motivo,
      Instant respondioEn) {}

  /** Una alerta de asistencia: SIN_CONFIRMAR o NO_ASISTIRA. */
  public record AlertaFila(
      long id,
      String tipo,
      String agente,
      Short sedeId,
      String puesto,
      Short zonaId,
      String zona,
      Instant inicio,
      Instant fin,
      String detalle,
      Instant atendidaEn,
      String atendidaPor,
      String nota) {}

  private static final String TIPOS = "('SIN_CONFIRMAR', 'NO_ASISTIRA')";

  private final JdbcClient jdbc;

  public AsistenciaRepositorio(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  private static OffsetDateTime utc(Instant i) {
    return OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
  }

  private static Instant instante(Timestamp t) {
    return t == null ? null : t.toInstant();
  }

  private static Short corto(ResultSet rs, String columna) throws SQLException {
    short v = rs.getShort(columna);
    return rs.wasNull() ? null : v;
  }

  /** Todos los programados en ese turno (titulares y retenes), con su última respuesta. */
  public List<Programado> programados(LocalDate fecha, String turno) {
    return jdbc.sql(
            """
            SELECT a.id, a.agente_id, ag.apellidos || ', ' || ag.nombres AS agente, a.sede_id,
                   CASE WHEN s.id IS NULL THEN 'Retén' ELSE s.codigo || ' · ' || s.nombre END
                     AS puesto,
                   a.zona_id, z.codigo AS zona, c.asistira, c.motivo, c.hora_recepcion,
                   llegada_a_su_turno(a.id) AS llego_en, sin_celular(a.agente_id) AS sin_celular
              FROM asignacion a
              JOIN agente ag ON ag.id = a.agente_id
              JOIN zona z ON z.id = a.zona_id
              LEFT JOIN sede s ON s.id = a.sede_id
              LEFT JOIN LATERAL (SELECT x.asistira, x.motivo, x.hora_recepcion
                                   FROM confirmacion_asistencia x
                                  WHERE x.asignacion_id = a.id
                                  ORDER BY x.id DESC LIMIT 1) c ON true
             WHERE a.fecha_operativa = :f AND a.turno = :t AND a.estado <> 'CANCELADA'
             ORDER BY s.codigo NULLS LAST, z.id, agente
            """)
        .param("f", fecha)
        .param("t", turno)
        .query(
            (rs, n) -> {
              boolean asistira = rs.getBoolean("asistira");
              Boolean respuesta = rs.wasNull() ? null : asistira;
              Instant llego = instante(rs.getTimestamp("llego_en"));
              // Ya está en su puesto: no tiene nada que confirmar, aunque no haya respondido.
              boolean llegoSinResponder = llego != null && !Boolean.TRUE.equals(respuesta);
              return new Programado(
                  rs.getLong("id"),
                  rs.getLong("agente_id"),
                  rs.getString("agente"),
                  corto(rs, "sede_id"),
                  rs.getString("puesto"),
                  rs.getShort("zona_id"),
                  rs.getString("zona"),
                  llegoSinResponder ? Boolean.TRUE : respuesta,
                  llegoSinResponder ? null : rs.getString("motivo"),
                  llegoSinResponder ? llego : instante(rs.getTimestamp("hora_recepcion")),
                  llego,
                  rs.getBoolean("sin_celular"));
            })
        .list();
  }

  /**
   * El próximo turno del agente que todavía no empieza (no el que está en curso), con su última
   * respuesta. Lo pide la app para sonar a tiempo aunque esté cerrada (F2.3). Un turno al que ya
   * llegó antes de la hora no se confirma (D265).
   */
  public Optional<Proximo> proximoDe(long agenteId, Instant ahora) {
    return jdbc.sql(
            """
            SELECT a.fecha_operativa, a.turno, a.inicio,
                   CASE WHEN s.id IS NULL THEN 'Retén' ELSE s.codigo || ' · ' || s.nombre END
                     AS puesto,
                   c.asistira, c.motivo, c.hora_recepcion
              FROM asignacion a
              LEFT JOIN sede s ON s.id = a.sede_id
              LEFT JOIN LATERAL (SELECT x.asistira, x.motivo, x.hora_recepcion
                                   FROM confirmacion_asistencia x
                                  WHERE x.asignacion_id = a.id
                                  ORDER BY x.id DESC LIMIT 1) c ON true
             WHERE a.agente_id = :a AND a.estado <> 'CANCELADA' AND a.inicio > :h
               AND llegada_a_su_turno(a.id) IS NULL
             ORDER BY a.inicio LIMIT 1
            """)
        .param("a", agenteId)
        .param("h", utc(ahora))
        .query(
            (rs, n) -> {
              boolean asistira = rs.getBoolean("asistira");
              Boolean respuesta = rs.wasNull() ? null : asistira;
              return new Proximo(
                  rs.getObject("fecha_operativa", LocalDate.class),
                  rs.getString("turno"),
                  instante(rs.getTimestamp("inicio")),
                  rs.getString("puesto"),
                  respuesta,
                  rs.getString("motivo"),
                  instante(rs.getTimestamp("hora_recepcion")));
            })
        .optional();
  }

  public int guardar(
      UUID uuid,
      Programado p,
      LocalDate fecha,
      String turno,
      boolean asistira,
      String motivo,
      Instant horaCelular,
      Instant horaRecepcion,
      String origen) {
    return jdbc.sql(
            """
            INSERT INTO confirmacion_asistencia (uuid, asignacion_id, agente_id, fecha_operativa,
                   turno, asistira, motivo, hora_celular, hora_recepcion, origen)
            VALUES (:u, :asg, :a, :f, :t, :si, :m, :hc, :hr, :o)
            ON CONFLICT (uuid) DO NOTHING
            """)
        .param("u", uuid)
        .param("asg", p.asignacionId())
        .param("a", p.agenteId())
        .param("f", fecha)
        .param("t", turno)
        .param("si", asistira)
        .param("m", motivo, Types.VARCHAR)
        .param("hc", utc(horaCelular))
        .param("hr", utc(horaRecepcion))
        .param("o", origen)
        .update();
  }

  // ------------------------------------------------------------------ alertas

  /**
   * Crea la alerta. Si ya existía y nadie la atendió, vuelve a quedar activa con el detalle nuevo
   * (por ejemplo, el agente confirmó y después avisó otra vez que no irá). Devuelve 1 si cambió
   * algo.
   */
  public int abrirAlerta(
      String tipo, Programado p, LocalDate fecha, String turno, Instant inicio, String detalle) {
    return jdbc.sql(
            """
            INSERT INTO alerta (tipo, clave_unica, sede_id, zona_id, agente_id, asignacion_id,
                                fecha_operativa, turno, inicio, detalle)
            VALUES (:tipo, :c, :s, :z, :a, :asg, :f, :t, :i, :d)
            ON CONFLICT (clave_unica) DO UPDATE SET fin = NULL, detalle = EXCLUDED.detalle
             WHERE alerta.silenciada_por IS NULL AND alerta.fin IS NOT NULL
            """)
        .param("tipo", tipo)
        .param("c", tipo + ":" + p.asignacionId())
        .param("s", p.sedeId(), Types.SMALLINT)
        .param("z", p.zonaId())
        .param("a", p.agenteId())
        .param("asg", p.asignacionId())
        .param("f", fecha)
        .param("t", turno)
        .param("i", utc(inicio))
        .param("d", detalle, Types.VARCHAR)
        .update();
  }

  /** Cierra sola una alerta que nadie atendió (el agente respondió después). */
  public int cerrarAlerta(String tipo, long asignacionId, Instant ahora) {
    return jdbc.sql(
            """
            UPDATE alerta SET fin = :h
             WHERE clave_unica = :c AND fin IS NULL AND silenciada_por IS NULL
            """)
        .param("h", utc(ahora))
        .param("c", tipo + ":" + asignacionId)
        .update();
  }

  /**
   * D265: cierra las alertas de ese turno de quienes ya marcaron su llegada antes de la hora (nadie
   * tiene que llamarlos).
   */
  public int cerrarDeQuienesLlegaron(LocalDate fecha, String turno, Instant ahora) {
    return jdbc.sql(
            "UPDATE alerta SET fin = :h WHERE tipo IN "
                + TIPOS
                + " AND fin IS NULL AND fecha_operativa = :f AND turno = :t"
                + " AND llegada_a_su_turno(asignacion_id) IS NOT NULL")
        .param("h", utc(ahora))
        .param("f", fecha)
        .param("t", turno)
        .update();
  }

  private static final String SELECCION =
      """
      SELECT al.id, al.tipo, ag.apellidos || ', ' || ag.nombres AS agente, al.sede_id,
             CASE WHEN s.id IS NULL THEN 'Retén' ELSE s.codigo || ' · ' || s.nombre END AS puesto,
             al.zona_id, z.codigo AS zona, al.inicio, al.fin, al.detalle, al.silenciada_en,
             u.nombre AS por, al.nota
        FROM alerta al
        JOIN agente ag ON ag.id = al.agente_id
        LEFT JOIN sede s ON s.id = al.sede_id
        LEFT JOIN zona z ON z.id = al.zona_id
        LEFT JOIN usuario u ON u.id = al.silenciada_por
      """;

  private static AlertaFila leer(ResultSet rs, int n) throws SQLException {
    return new AlertaFila(
        rs.getLong("id"),
        rs.getString("tipo"),
        rs.getString("agente"),
        corto(rs, "sede_id"),
        rs.getString("puesto"),
        corto(rs, "zona_id"),
        rs.getString("zona"),
        instante(rs.getTimestamp("inicio")),
        instante(rs.getTimestamp("fin")),
        rs.getString("detalle"),
        instante(rs.getTimestamp("silenciada_en")),
        rs.getString("por"),
        rs.getString("nota"));
  }

  public List<AlertaFila> alertas(LocalDate fecha, String turno) {
    return jdbc.sql(
            SELECCION
                + " WHERE al.tipo IN "
                + TIPOS
                + " AND al.fecha_operativa = :f AND al.turno = :t"
                + " ORDER BY (al.fin IS NOT NULL), al.inicio DESC, al.id DESC")
        .param("f", fecha)
        .param("t", turno)
        .query(AsistenciaRepositorio::leer)
        .list();
  }

  public Optional<AlertaFila> alerta(long id) {
    return jdbc.sql(SELECCION + " WHERE al.tipo IN " + TIPOS + " AND al.id = :id")
        .param("id", id)
        .query(AsistenciaRepositorio::leer)
        .optional();
  }

  /** Marca la alerta como atendida. Devuelve 0 si ya no estaba activa. */
  public int atender(long id, long usuarioId, String nota, Instant ahora) {
    return jdbc.sql(
            "UPDATE alerta SET silenciada_por = :u, silenciada_en = :h, fin = :h, nota = :n"
                + " WHERE id = :id AND tipo IN "
                + TIPOS
                + " AND silenciada_por IS NULL AND fin IS NULL")
        .param("u", usuarioId)
        .param("h", utc(ahora))
        .param("n", nota)
        .param("id", id)
        .update();
  }

  public int sinAtender() {
    return jdbc.sql(
            "SELECT count(*) FROM alerta WHERE tipo IN "
                + TIPOS
                + " AND silenciada_por IS NULL AND fin IS NULL")
        .query(Integer.class)
        .single();
  }

  /**
   * Las alertas de un turno que ya empezó dejan de estar activas: de ahí en adelante manda el
   * relevo.
   */
  public int cerrarDeOtrosTurnos(LocalDate fecha, String turno, Instant ahora) {
    return jdbc.sql(
            "UPDATE alerta SET fin = :h WHERE tipo IN "
                + TIPOS
                + " AND fin IS NULL AND NOT (fecha_operativa = :f AND turno = :t)")
        .param("h", utc(ahora))
        .param("f", fecha)
        .param("t", turno)
        .update();
  }
}
