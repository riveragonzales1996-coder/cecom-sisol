package pe.sisol.cecom.reportes;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Consultas del reporte periódico de los agentes y de sus alarmas (F1.7). */
@Repository
public class ReporteRepositorio {

  /** Un agente que está en servicio en el turno: debe reportarse entre «desde» y «hasta». */
  public record EnServicio(
      long agenteId,
      String agente,
      short sedeId,
      String sedeCodigo,
      String sedeNombre,
      String zona,
      Instant desde,
      Instant hasta) {}

  /** Un reporte aceptado. */
  public record Hecho(long agenteId, LocalTime ronda, Instant hora) {}

  /** Lo que se sabe de la última lectura de ubicación de un agente (nunca se modifica). */
  public record UltimaLectura(long id, Instant hora, boolean confiable, boolean enPuesto) {}

  /** Una alarma por reporte omitido. */
  public record AlarmaFila(
      long id,
      String agente,
      short sedeId,
      String sede,
      String zona,
      LocalTime ronda,
      Instant inicio,
      Instant atendidaEn,
      String atendidaPor,
      String nota) {}

  private final JdbcClient jdbc;

  public ReporteRepositorio(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  private static OffsetDateTime utc(Instant i) {
    return OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
  }

  private static Instant instante(Timestamp t) {
    return t == null ? null : t.toInstant();
  }

  public int configEntero(String clave, int porDefecto) {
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

  /**
   * Quiénes están en servicio en ese turno y desde cuándo: los titulares (y quienes cubren un
   * puesto sin asignar) con el relevo validado, los retenes cuya llegada se confirmó y los agentes
   * con un doble turno autorizado (por sus horas). Cada agente sale una sola vez.
   */
  public List<EnServicio> enServicio(LocalDate fecha, String turno, Instant inicio, Instant fin) {
    return jdbc.sql(
            """
            SELECT DISTINCT ON (x.agente_id)
                   x.agente_id, ag.apellidos || ', ' || ag.nombres AS agente, s.id AS sede_id,
                   s.codigo, s.nombre, z.codigo AS zona, x.desde, x.hasta
              FROM (
                    SELECT a.agente_id, a.sede_id, r.validado_en AS desde, a.fin AS hasta
                      FROM asignacion a JOIN relevo r ON r.asignacion_id = a.id
                     WHERE a.fecha_operativa = :f AND a.turno = :t AND a.estado <> 'CANCELADA'
                       AND a.tipo = 'TITULAR'
                       AND r.estado IN ('VALIDADO', 'VALIDADO_CON_EXCEPCION')
                    UNION ALL
                    SELECT e.agente_id, e.sede_id, e.llegada_en, a.fin
                      FROM envio_reten e JOIN asignacion a ON a.id = e.asignacion_reten_id
                     WHERE a.fecha_operativa = :f AND a.turno = :t AND e.estado = 'LLEGO'
                    UNION ALL
                    SELECT d.agente_id, d.sede_id,
                           greatest(d.resuelto_en, CAST(:ini AS timestamptz)),
                           least(CAST(:ini AS timestamptz) + d.horas * interval '1 hour',
                                 CAST(:fin AS timestamptz))
                      FROM solicitud d
                     WHERE d.tipo = 'DOBLE_TURNO' AND d.estado = 'AUTORIZADA'
                       AND d.fecha_operativa = :f AND d.turno = :t AND d.horas IS NOT NULL
                   ) x
              JOIN agente ag ON ag.id = x.agente_id
              JOIN sede s ON s.id = x.sede_id
              JOIN zona z ON z.id = s.zona_id
             ORDER BY x.agente_id, x.desde
            """)
        .param("f", fecha)
        .param("t", turno)
        .param("ini", utc(inicio))
        .param("fin", utc(fin))
        .query(
            (rs, n) ->
                new EnServicio(
                    rs.getLong("agente_id"),
                    rs.getString("agente"),
                    rs.getShort("sede_id"),
                    rs.getString("codigo"),
                    rs.getString("nombre"),
                    rs.getString("zona"),
                    instante(rs.getTimestamp("desde")),
                    instante(rs.getTimestamp("hasta"))))
        .list();
  }

  public List<Hecho> hechos(LocalDate fecha, String turno) {
    return jdbc.sql(
            """
            SELECT agente_id, ronda, hora_recepcion FROM pulso
             WHERE fecha_operativa = :f AND turno = :t AND aceptado
            """)
        .param("f", fecha)
        .param("t", turno)
        .query(
            (rs, n) ->
                new Hecho(
                    rs.getLong("agente_id"),
                    rs.getObject("ronda", LocalTime.class),
                    instante(rs.getTimestamp("hora_recepcion"))))
        .list();
  }

  public boolean yaAceptado(long agenteId, LocalDate fecha, LocalTime ronda) {
    return jdbc.sql(
            """
            SELECT EXISTS (SELECT 1 FROM pulso WHERE agente_id = :a AND fecha_operativa = :f
                              AND ronda = :r AND aceptado)
            """)
        .param("a", agenteId)
        .param("f", fecha)
        .param("r", ronda)
        .query(Boolean.class)
        .single();
  }

  public Optional<UltimaLectura> ultimaLectura(long agenteId) {
    return jdbc.sql(
            """
            SELECT id, coalesce(hora_toma, hora_celular) AS momento,
                   NOT (baja_confianza OR salto_imposible OR hora_futura) AS ok,
                   coalesce(estado = 'EN_PUESTO', false) AS en_puesto
              FROM lectura_ubicacion WHERE agente_id = :a
             ORDER BY coalesce(hora_toma, hora_celular) DESC LIMIT 1
            """)
        .param("a", agenteId)
        .query(
            (rs, n) ->
                new UltimaLectura(
                    rs.getLong("id"),
                    instante(rs.getTimestamp("momento")),
                    rs.getBoolean("ok"),
                    rs.getBoolean("en_puesto")))
        .optional();
  }

  /** Guarda el reporte (aceptado o no). Un reintento con el mismo identificador no se duplica. */
  public int guardar(
      UUID uuid,
      long agenteId,
      short sedeId,
      LocalDate fecha,
      String turno,
      LocalTime ronda,
      Instant horaCelular,
      Instant horaRecepcion,
      Long lecturaId,
      String motivoRechazo,
      String origen) {
    return jdbc.sql(
            """
            INSERT INTO pulso (uuid, agente_id, sede_id, fecha_operativa, turno, ronda,
                               hora_celular, hora_recepcion, lectura_id, aceptado,
                               motivo_rechazo, origen)
            VALUES (:u, :a, :s, :f, :t, :r, :hc, :hr, :l, :ok, :m, :o)
            ON CONFLICT (uuid) DO NOTHING
            """)
        .param("u", uuid)
        .param("a", agenteId)
        .param("s", sedeId)
        .param("f", fecha)
        .param("t", turno)
        .param("r", ronda)
        .param("hc", utc(horaCelular))
        .param("hr", utc(horaRecepcion))
        .param("l", lecturaId, java.sql.Types.BIGINT)
        .param("ok", motivoRechazo == null)
        .param("m", motivoRechazo, java.sql.Types.VARCHAR)
        .param("o", origen)
        .update();
  }

  // ------------------------------------------------------------------ alarmas

  /** Crea la alarma si no existía (la clave única evita duplicarla). Devuelve 1 si es nueva. */
  public int crearAlarma(
      String clave,
      short sedeId,
      long agenteId,
      LocalDate fecha,
      String turno,
      LocalTime ronda,
      Instant inicio) {
    return jdbc.sql(
            """
            INSERT INTO alerta (tipo, clave_unica, sede_id, agente_id, fecha_operativa, turno,
                                ronda, inicio)
            VALUES ('PULSO_OMITIDO', :c, :s, :a, :f, :t, :r, :i)
            ON CONFLICT (clave_unica) DO NOTHING
            """)
        .param("c", clave)
        .param("s", sedeId)
        .param("a", agenteId)
        .param("f", fecha)
        .param("t", turno)
        .param("r", ronda)
        .param("i", utc(inicio))
        .update();
  }

  public List<AlarmaFila> alarmas(LocalDate fecha, String turno) {
    return jdbc.sql(
            """
            SELECT al.id, ag.apellidos || ', ' || ag.nombres AS agente, s.id AS sede_id,
                   s.codigo || ' · ' || s.nombre AS sede, z.codigo AS zona, al.ronda, al.inicio,
                   al.silenciada_en, u.nombre AS por, al.nota
              FROM alerta al
              JOIN agente ag ON ag.id = al.agente_id
              JOIN sede s ON s.id = al.sede_id
              JOIN zona z ON z.id = s.zona_id
              LEFT JOIN usuario u ON u.id = al.silenciada_por
             WHERE al.tipo = 'PULSO_OMITIDO' AND al.fecha_operativa = :f AND al.turno = :t
             ORDER BY (al.silenciada_en IS NOT NULL), al.inicio DESC, al.id DESC
            """)
        .param("f", fecha)
        .param("t", turno)
        .query(ReporteRepositorio::leerAlarma)
        .list();
  }

  public Optional<AlarmaFila> alarma(long id) {
    return jdbc.sql(
            """
            SELECT al.id, ag.apellidos || ', ' || ag.nombres AS agente, s.id AS sede_id,
                   s.codigo || ' · ' || s.nombre AS sede, z.codigo AS zona, al.ronda, al.inicio,
                   al.silenciada_en, u.nombre AS por, al.nota
              FROM alerta al
              JOIN agente ag ON ag.id = al.agente_id
              JOIN sede s ON s.id = al.sede_id
              JOIN zona z ON z.id = s.zona_id
              LEFT JOIN usuario u ON u.id = al.silenciada_por
             WHERE al.tipo = 'PULSO_OMITIDO' AND al.id = :id
            """)
        .param("id", id)
        .query(ReporteRepositorio::leerAlarma)
        .optional();
  }

  private static AlarmaFila leerAlarma(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
    return new AlarmaFila(
        rs.getLong("id"),
        rs.getString("agente"),
        rs.getShort("sede_id"),
        rs.getString("sede"),
        rs.getString("zona"),
        rs.getObject("ronda", LocalTime.class),
        instante(rs.getTimestamp("inicio")),
        instante(rs.getTimestamp("silenciada_en")),
        rs.getString("por"),
        rs.getString("nota"));
  }

  /** Marca la alarma como atendida. Devuelve 0 si otra persona ya la había atendido. */
  public int atender(long id, long usuarioId, String nota, Instant ahora) {
    return jdbc.sql(
            """
            UPDATE alerta SET silenciada_por = :u, silenciada_en = :h, fin = :h, nota = :n
             WHERE id = :id AND tipo = 'PULSO_OMITIDO' AND silenciada_por IS NULL
            """)
        .param("u", usuarioId)
        .param("h", utc(ahora))
        .param("n", nota)
        .param("id", id)
        .update();
  }

  public int sinAtender() {
    return jdbc.sql(
            """
            SELECT count(*) FROM alerta
             WHERE tipo = 'PULSO_OMITIDO' AND silenciada_por IS NULL AND fin IS NULL
            """)
        .query(Integer.class)
        .single();
  }

  /** Las alarmas de turnos que ya terminaron dejan de estar activas (quedan como no atendidas). */
  public int cerrarDeTurnosAnteriores(Instant inicioDelTurnoActual, Instant ahora) {
    return jdbc.sql(
            """
            UPDATE alerta SET fin = :h
             WHERE tipo = 'PULSO_OMITIDO' AND fin IS NULL AND inicio < :i
            """)
        .param("h", utc(ahora))
        .param("i", utc(inicioDelTurnoActual))
        .update();
  }
}
