package pe.sisol.cecom.app;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Lecturas de «Mi semana» (F2.5, D38): la programación de UN agente. Solo lo suyo: nunca a quién
 * cubre ni el motivo que escribió quien programa. Todas las consultas van con parámetros.
 */
@Repository
public class SemanaRepositorio {

  /**
   * Un turno programado: de día o de noche en una sede, o retén de su zona (con la sede a la que lo
   * enviaron, si ya lo enviaron).
   */
  public record Programado(
      LocalDate fecha,
      String tipo,
      String turno,
      Instant inicio,
      Instant fin,
      String sede,
      String direccion,
      String zona) {}

  /** Un día libre vigente: descanso, permiso, descanso médico, vacaciones o feriado libre. */
  public record Libre(LocalDate fecha, String tipo) {}

  private final JdbcClient jdbc;

  public SemanaRepositorio(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  private static Instant instante(Timestamp t) {
    return t == null ? null : t.toInstant();
  }

  /** Sus turnos vigentes entre dos fechas operativas, en orden. */
  public List<Programado> programados(long agenteId, LocalDate desde, LocalDate hasta) {
    return jdbc.sql(
            """
            SELECT a.fecha_operativa, a.tipo, a.turno, a.inicio, a.fin, s.nombre AS sede,
                   s.direccion, z.codigo AS zona
              FROM asignacion a
              JOIN zona z ON z.id = a.zona_id
              LEFT JOIN sede s ON s.id = coalesce(a.sede_despacho_id, a.sede_id)
             WHERE a.agente_id = :a AND a.estado <> 'CANCELADA'
               AND a.fecha_operativa BETWEEN :d AND :h
             ORDER BY a.fecha_operativa, a.inicio, a.id
            """)
        .param("a", agenteId)
        .param("d", desde)
        .param("h", hasta)
        .query(
            (rs, n) ->
                new Programado(
                    rs.getObject("fecha_operativa", LocalDate.class),
                    rs.getString("tipo"),
                    rs.getString("turno"),
                    instante(rs.getTimestamp("inicio")),
                    instante(rs.getTimestamp("fin")),
                    rs.getString("sede"),
                    rs.getString("direccion"),
                    rs.getString("zona")))
        .list();
  }

  /** Sus días libres vigentes entre dos fechas. */
  public List<Libre> libres(long agenteId, LocalDate desde, LocalDate hasta) {
    return jdbc.sql(
            """
            SELECT fecha, tipo FROM dia_libre
             WHERE agente_id = :a AND activo AND fecha BETWEEN :d AND :h
             ORDER BY fecha
            """)
        .param("a", agenteId)
        .param("d", desde)
        .param("h", hasta)
        .query((rs, n) -> new Libre(rs.getObject("fecha", LocalDate.class), rs.getString("tipo")))
        .list();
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
}
