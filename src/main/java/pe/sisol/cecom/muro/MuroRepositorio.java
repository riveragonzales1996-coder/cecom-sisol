package pe.sisol.cecom.muro;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Lo que mandan los agentes, para el muro de Inicio (D231): ocurrencias (con cuántas fotos tienen),
 * emergencias y reportes de ronda. Solo lectura.
 */
@Repository
public class MuroRepositorio {

  /** Una ocurrencia o una emergencia. sede* son null si el agente no tenía sede en ese momento. */
  public record Mensaje(
      long id,
      String agente,
      String sedeCodigo,
      String sedeNombre,
      String zona,
      Instant hora,
      String texto,
      int fotos,
      int fotosVigentes,
      Instant atendidaEn,
      String atendidaPor,
      String respuesta) {}

  /** Un reporte de ronda (aceptado o no, con su motivo). */
  public record Reporte(
      long id,
      String agente,
      String sedeCodigo,
      String sedeNombre,
      String zona,
      Instant hora,
      LocalTime ronda,
      boolean aceptado,
      String motivo,
      boolean simulador) {}

  private final JdbcClient jdbc;

  public MuroRepositorio(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  private static OffsetDateTime utc(Instant i) {
    return OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
  }

  private static Instant instante(Timestamp t) {
    return t == null ? null : t.toInstant();
  }

  /** Ocurrencias desde esa hora, y las que nadie atendió aunque sean anteriores. */
  public List<Mensaje> ocurrencias(Instant desde, int limite) {
    return jdbc.sql(
            """
            SELECT n.id, ag.apellidos || ', ' || ag.nombres AS agente, s.codigo, s.nombre,
                   z.codigo AS zona, n.hora_recepcion AS hora, n.texto,
                   (SELECT count(*) FROM ocurrencia_foto f WHERE f.novedad_id = n.id) AS fotos,
                   (SELECT count(*) FROM ocurrencia_foto f
                     WHERE f.novedad_id = n.id AND f.imagen IS NOT NULL) AS vigentes,
                   t.atendida_en, u.nombre AS por, t.respuesta
              FROM novedad n
              JOIN agente ag ON ag.id = n.agente_id
              LEFT JOIN sede s ON s.id = n.sede_id
              JOIN zona z ON z.id = coalesce(s.zona_id, ag.zona_id)
              LEFT JOIN ocurrencia_atencion t ON t.novedad_id = n.id
              LEFT JOIN usuario u ON u.id = t.atendida_por
             WHERE n.tipo = 'NOVEDAD' AND (n.hora_recepcion >= :d OR t.novedad_id IS NULL)
             ORDER BY n.hora_recepcion DESC, n.id DESC
             LIMIT :l
            """)
        .param("d", utc(desde))
        .param("l", limite)
        .query(
            (rs, n) ->
                new Mensaje(
                    rs.getLong("id"),
                    rs.getString("agente"),
                    rs.getString("codigo"),
                    rs.getString("nombre"),
                    rs.getString("zona"),
                    instante(rs.getTimestamp("hora")),
                    rs.getString("texto"),
                    rs.getInt("fotos"),
                    rs.getInt("vigentes"),
                    instante(rs.getTimestamp("atendida_en")),
                    rs.getString("por"),
                    rs.getString("respuesta")))
        .list();
  }

  /** Emergencias desde esa hora, y las que nadie atendió aunque sean anteriores. */
  public List<Mensaje> emergencias(Instant desde, int limite) {
    return jdbc.sql(
            """
            SELECT al.id, ag.apellidos || ', ' || ag.nombres AS agente, s.codigo, s.nombre,
                   z.codigo AS zona, al.inicio AS hora, al.detalle AS texto,
                   al.silenciada_en AS atendida_en, u.nombre AS por, al.nota AS respuesta
              FROM alerta al
              JOIN agente ag ON ag.id = al.agente_id
              LEFT JOIN sede s ON s.id = al.sede_id
              LEFT JOIN zona z ON z.id = coalesce(al.zona_id, s.zona_id, ag.zona_id)
              LEFT JOIN usuario u ON u.id = al.silenciada_por
             WHERE al.tipo = 'EMERGENCIA' AND (al.inicio >= :d OR al.silenciada_en IS NULL)
             ORDER BY al.inicio DESC, al.id DESC
             LIMIT :l
            """)
        .param("d", utc(desde))
        .param("l", limite)
        .query(MuroRepositorio::emergencia)
        .list();
  }

  private static Mensaje emergencia(ResultSet rs, int n) throws SQLException {
    return new Mensaje(
        rs.getLong("id"),
        rs.getString("agente"),
        rs.getString("codigo"),
        rs.getString("nombre"),
        rs.getString("zona"),
        instante(rs.getTimestamp("hora")),
        rs.getString("texto"),
        0,
        0,
        instante(rs.getTimestamp("atendida_en")),
        rs.getString("por"),
        rs.getString("respuesta"));
  }

  /** Reportes de ronda desde esa hora (los más nuevos primero). */
  public List<Reporte> reportes(Instant desde, int limite) {
    return jdbc.sql(
            """
            SELECT p.id, ag.apellidos || ', ' || ag.nombres AS agente, s.codigo, s.nombre,
                   z.codigo AS zona, p.hora_recepcion AS hora, p.ronda, p.aceptado,
                   p.motivo_rechazo, p.origen
              FROM pulso p
              JOIN agente ag ON ag.id = p.agente_id
              JOIN sede s ON s.id = p.sede_id
              JOIN zona z ON z.id = s.zona_id
             WHERE p.hora_recepcion >= :d
             ORDER BY p.hora_recepcion DESC, p.id DESC
             LIMIT :l
            """)
        .param("d", utc(desde))
        .param("l", limite)
        .query(
            (rs, n) ->
                new Reporte(
                    rs.getLong("id"),
                    rs.getString("agente"),
                    rs.getString("codigo"),
                    rs.getString("nombre"),
                    rs.getString("zona"),
                    instante(rs.getTimestamp("hora")),
                    rs.getObject("ronda", LocalTime.class),
                    rs.getBoolean("aceptado"),
                    rs.getString("motivo_rechazo"),
                    "SIMULADOR".equals(rs.getString("origen"))))
        .list();
  }
}
