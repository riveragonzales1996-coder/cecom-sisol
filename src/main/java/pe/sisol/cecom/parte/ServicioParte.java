package pe.sisol.cecom.parte;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.dominio.Turnos;

/**
 * Parte diario (F1.8): el resumen de un día de operación, turno de día y turno de noche, armado
 * solo con lo que ya está guardado. No cambia nada: es para leer e imprimir. Lleva nombres de
 * agentes, pero no DNI, celulares ni ubicaciones.
 */
@Service
public class ServicioParte {

  private static final DateTimeFormatter HORA = DateTimeFormatter.ofPattern("HH:mm");

  /**
   * Los números de un turno.
   *
   * @param doblesTurnos los que el agente marcó, no los que solo se autorizaron (D273)
   */
  public record Turno(
      String turno,
      int puestos,
      int validados,
      int conExcepcion,
      int cubiertos,
      int pendientes,
      int doblesTurnos,
      int cambiosDeSede,
      int retenes,
      int coberturas,
      int reportesAceptados,
      int reportesRechazados,
      int alarmasReporte,
      int alarmasReporteAtendidas,
      int confirmaron,
      int avisaronQueNo,
      int sinConfirmar) {}

  /** Una línea de detalle (excepción, puesto sin relevo, emergencia...). */
  public record Linea(String hora, String turno, String sede, String agente, String detalle) {}

  public record Parte(
      String fecha,
      String generado,
      boolean esHoy,
      List<Turno> turnos,
      List<Linea> excepciones,
      List<Linea> sinRelevo,
      List<Linea> emergencias,
      int ocurrencias,
      int ocurrenciasSinAtender) {}

  private final JdbcClient jdbc;
  private final Turnos turnos;
  private final Clock reloj;

  public ServicioParte(JdbcClient jdbc, Turnos turnos, Clock reloj) {
    this.jdbc = jdbc;
    this.turnos = turnos;
    this.reloj = reloj;
  }

  private static String hora(Instant i) {
    return HORA.format(i.atZone(Turnos.LIMA));
  }

  private static OffsetDateTime utc(Instant i) {
    return OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
  }

  /** Cuenta filas agrupadas por turno y otra columna: devuelve «TURNO|valor» → cantidad. */
  private Map<String, Integer> cuenta(String sql, LocalDate fecha) {
    Map<String, Integer> r = new HashMap<>();
    jdbc.sql(sql)
        .param("f", fecha)
        .query(
            (rs, n) -> {
              r.merge(rs.getString(1) + "|" + rs.getString(2), rs.getInt(3), Integer::sum);
              return 0;
            })
        .list();
    return r;
  }

  @Transactional(readOnly = true)
  public Parte parte(UsuarioActual quien, String fechaTexto) {
    if (!quien.puede("PARTE_VER")) {
      throw new ErrorDeNegocio(403, "No tienes permiso para ver el parte diario.");
    }
    Instant ahora = reloj.instant();
    LocalDate hoy = turnos.de(ahora).fechaOperativa();
    LocalDate fecha;
    try {
      fecha = fechaTexto == null || fechaTexto.isBlank() ? hoy : LocalDate.parse(fechaTexto);
    } catch (DateTimeParseException e) {
      throw ErrorDeNegocio.invalido("La fecha debe tener el formato AAAA-MM-DD.");
    }
    if (fecha.isAfter(hoy)) {
      throw ErrorDeNegocio.invalido("Todavía no hay parte de un día que no ha llegado.");
    }
    Map<String, Integer> relevos =
        cuenta(
            // Un puesto quitado de la programación (turno cancelado) no cuenta.
            "SELECT r.turno, r.estado, count(*) FROM relevo r"
                + " JOIN asignacion a ON a.id = r.asignacion_id"
                + " WHERE r.fecha_operativa = :f AND a.estado <> 'CANCELADA' GROUP BY 1, 2",
            fecha);
    Map<String, Integer> solicitudes =
        cuenta(
            "SELECT s.turno, s.tipo, count(*) FROM solicitud s WHERE s.fecha_operativa = :f"
                + " AND s.estado = 'AUTORIZADA' AND (s.tipo <> 'DOBLE_TURNO' OR EXISTS"
                + " (SELECT 1 FROM contingencia c WHERE c.solicitud_id = s.id)) GROUP BY 1, 2",
            fecha);
    Map<String, Integer> otros =
        cuenta(
            """
            SELECT turno, 'COBERTURA', count(*) FROM cobertura
             WHERE fecha_operativa = :f AND estado = 'AUTORIZADA' GROUP BY 1
            UNION ALL
            SELECT a.turno, 'RETEN', count(*) FROM envio_reten e
              JOIN asignacion a ON a.id = e.asignacion_reten_id
             WHERE a.fecha_operativa = :f AND e.estado = 'LLEGO' GROUP BY 1
            UNION ALL
            SELECT turno, CASE WHEN aceptado THEN 'REPORTE_SI' ELSE 'REPORTE_NO' END, count(*)
              FROM pulso WHERE fecha_operativa = :f GROUP BY 1, 2
            UNION ALL
            SELECT turno, tipo, count(*) FROM alerta
             WHERE fecha_operativa = :f AND tipo IN ('PULSO_OMITIDO', 'SIN_CONFIRMAR') GROUP BY 1, 2
            UNION ALL
            SELECT turno, 'PULSO_ATENDIDA', count(*) FROM alerta
             WHERE fecha_operativa = :f AND tipo = 'PULSO_OMITIDO' AND silenciada_por IS NOT NULL
             GROUP BY 1
            UNION ALL
            SELECT x.turno, CASE WHEN x.asistira THEN 'CONFIRMO' ELSE 'NO_IRA' END, count(*)
              FROM (SELECT DISTINCT ON (asignacion_id) turno, asistira
                      FROM confirmacion_asistencia WHERE fecha_operativa = :f
                     ORDER BY asignacion_id, id DESC) x
             GROUP BY 1, 2
            """,
            fecha);
    List<Turno> resumen = new ArrayList<>();
    for (String t : List.of("DIURNO", "NOCTURNO")) {
      int validados = relevos.getOrDefault(t + "|VALIDADO", 0);
      int excepcion = relevos.getOrDefault(t + "|VALIDADO_CON_EXCEPCION", 0);
      int pendientes = relevos.getOrDefault(t + "|PENDIENTE", 0);
      int total = 0;
      for (Map.Entry<String, Integer> e : relevos.entrySet()) {
        if (e.getKey().startsWith(t + "|")) {
          total += e.getValue();
        }
      }
      resumen.add(
          new Turno(
              t,
              total,
              validados,
              excepcion,
              total - validados - excepcion - pendientes,
              pendientes,
              solicitudes.getOrDefault(t + "|DOBLE_TURNO", 0),
              solicitudes.getOrDefault(t + "|CAMBIO_SEDE", 0),
              otros.getOrDefault(t + "|RETEN", 0),
              otros.getOrDefault(t + "|COBERTURA", 0),
              otros.getOrDefault(t + "|REPORTE_SI", 0),
              otros.getOrDefault(t + "|REPORTE_NO", 0),
              otros.getOrDefault(t + "|PULSO_OMITIDO", 0),
              otros.getOrDefault(t + "|PULSO_ATENDIDA", 0),
              otros.getOrDefault(t + "|CONFIRMO", 0),
              otros.getOrDefault(t + "|NO_IRA", 0),
              otros.getOrDefault(t + "|SIN_CONFIRMAR", 0)));
    }
    List<Linea> excepciones =
        jdbc.sql(
                """
                SELECT r.validado_en, r.turno, s.codigo || ' · ' || s.nombre AS sede,
                       ag.apellidos || ', ' || ag.nombres AS agente, e.motivo
                  FROM excepcion_relevo e
                  JOIN relevo r ON r.id = e.relevo_id
                  JOIN asignacion a ON a.id = r.asignacion_id
                  JOIN agente ag ON ag.id = a.agente_id
                  JOIN sede s ON s.id = r.sede_id
                 WHERE r.fecha_operativa = :f
                 ORDER BY r.turno, s.codigo LIMIT 200
                """)
            .param("f", fecha)
            .query(
                (rs, n) ->
                    new Linea(
                        rs.getTimestamp(1) == null ? "" : hora(rs.getTimestamp(1).toInstant()),
                        rs.getString("turno"),
                        rs.getString("sede"),
                        rs.getString("agente"),
                        rs.getString("motivo")))
            .list();
    // Puestos sin relevo: solo de los turnos que ya pasaron su ventana (inicio + 21 minutos). Si
    // un doble turno lo cubrió unas horas, se dice quién y hasta cuándo (D273).
    List<Linea> sinRelevo =
        jdbc.sql(
                """
                SELECT r.turno, s.codigo || ' · ' || s.nombre AS sede,
                       ag.apellidos || ', ' || ag.nombres AS agente,
                       (SELECT string_agg('Lo cubrió ' || g.apellidos || ', ' || g.nombres
                                 || ' en doble turno hasta las '
                                 || to_char(x.termino_en AT TIME ZONE 'America/Lima', 'HH24:MI'),
                                 '. ' ORDER BY x.termino_en, x.id)
                          FROM solicitud x
                          JOIN contingencia c ON c.solicitud_id = x.id
                          JOIN agente g ON g.id = x.agente_id
                         WHERE x.relevo_id = r.id AND x.termino_en IS NOT NULL
                           AND NOT EXISTS (SELECT 1 FROM bitacora an
                                            WHERE an.anula_a = c.bitacora_id)) AS doblo
                  FROM relevo r
                  JOIN asignacion a ON a.id = r.asignacion_id
                  JOIN agente ag ON ag.id = a.agente_id
                  JOIN sede s ON s.id = r.sede_id
                 WHERE r.fecha_operativa = :f AND r.estado = 'PENDIENTE'
                   AND a.estado <> 'CANCELADA' AND a.inicio + interval '21 minutes' <= :ahora
                 ORDER BY r.turno, s.codigo, agente LIMIT 300
                """)
            .param("f", fecha)
            .param("ahora", utc(ahora))
            .query(
                (rs, n) ->
                    new Linea(
                        "",
                        rs.getString("turno"),
                        rs.getString("sede"),
                        rs.getString("agente"),
                        rs.getString("doblo") == null ? "" : rs.getString("doblo")))
            .list();
    // Emergencias y ocurrencias: las del día de calendario (hora de Lima).
    Instant desde = fecha.atStartOfDay(Turnos.LIMA).toInstant();
    Instant hasta = fecha.plusDays(1).atStartOfDay(Turnos.LIMA).toInstant();
    List<Linea> emergencias =
        jdbc.sql(
                """
                SELECT al.inicio, coalesce(s.codigo || ' · ' || s.nombre, 'Sin sede') AS sede,
                       ag.apellidos || ', ' || ag.nombres AS agente,
                       coalesce(al.detalle, '') AS texto, u.nombre AS por, al.nota
                  FROM alerta al
                  JOIN agente ag ON ag.id = al.agente_id
                  LEFT JOIN sede s ON s.id = al.sede_id
                  LEFT JOIN usuario u ON u.id = al.silenciada_por
                 WHERE al.tipo = 'EMERGENCIA' AND al.inicio >= :d AND al.inicio < :h
                 ORDER BY al.inicio LIMIT 100
                """)
            .param("d", utc(desde))
            .param("h", utc(hasta))
            .query(
                (rs, n) ->
                    new Linea(
                        hora(rs.getTimestamp("inicio").toInstant()),
                        "",
                        rs.getString("sede"),
                        rs.getString("agente"),
                        rs.getString("texto")
                            + (rs.getString("por") == null
                                ? " · SIN ATENDER"
                                : " · Atendida por "
                                    + rs.getString("por")
                                    + ": "
                                    + rs.getString("nota"))))
            .list();
    int[] ocurrencias =
        jdbc.sql(
                """
                SELECT count(*), count(*) FILTER (WHERE NOT EXISTS
                         (SELECT 1 FROM ocurrencia_atencion t WHERE t.novedad_id = n.id))
                  FROM novedad n
                 WHERE n.tipo = 'NOVEDAD' AND n.hora_recepcion >= :d AND n.hora_recepcion < :h
                """)
            .param("d", utc(desde))
            .param("h", utc(hasta))
            .query((rs, n) -> new int[] {rs.getInt(1), rs.getInt(2)})
            .single();
    return new Parte(
        fecha.toString(),
        hora(ahora),
        fecha.equals(hoy),
        resumen,
        excepciones,
        sinRelevo,
        emergencias,
        ocurrencias[0],
        ocurrencias[1]);
  }
}
