package pe.sisol.cecom.reportes;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import pe.sisol.cecom.operacion.DobleTurno;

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

  /**
   * Un reporte hecho a tiempo sin señal que llegó cuando la ronda ya se había cerrado (D198): lo
   * decide el operador.
   *
   * @param hecho cuándo lo hizo el agente (hora del servidor menos la demora medida por el celular)
   * @param recibido cuándo llegó al servidor
   */
  public record Tardio(long agenteId, LocalTime ronda, Instant hecho, Instant recibido) {}

  /** Lo que se sabe de la última lectura de ubicación de un agente (nunca se modifica). */
  public record UltimaLectura(
      long id, Instant hora, boolean confiable, boolean enPuesto, boolean simulada) {}

  /**
   * Una alarma por reporte omitido.
   *
   * @param tardioHecho si llegó después un reporte hecho a tiempo sin señal (D198), cuándo lo hizo
   * @param tardioRecibido y cuándo llegó
   */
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
      String nota,
      Instant tardioHecho,
      Instant tardioRecibido) {}

  /**
   * Quiénes están en servicio en un turno y desde cuándo: los titulares (y quienes cubren un puesto
   * sin asignar) con el relevo validado, los retenes cuya llegada se confirmó y los agentes que
   * marcaron su doble turno (desde que lo marcaron y por sus horas, ver {@link DobleTurno}). Quien
   * entregó el puesto a su relevo antes de la hora está en servicio hasta que se fue (D265).
   *
   * <p>D273: sale una fila por cada tramo. Quien dobló 4 horas, terminó y más tarde se quedó otras
   * 3 tiene dos: en el hueco no trabajó y no se le piden rondas ni se le espera su ubicación.
   */
  private static final String EN_SERVICIO =
      """
      SELECT DISTINCT ON (x.agente_id, x.desde)
             x.agente_id, ag.apellidos || ', ' || ag.nombres AS agente, s.id AS sede_id,
             s.codigo, s.nombre, z.codigo AS zona, x.desde,
             least(x.hasta, v.salida_en) AS hasta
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
              SELECT d.agente_id, d.sede_id, greatest(d.marcado_en, d.inicio), d.fin
                FROM (%s) d
             ) x
        JOIN agente ag ON ag.id = x.agente_id
        JOIN sede s ON s.id = x.sede_id
        JOIN zona z ON z.id = s.zona_id
        LEFT JOIN salida_por_relevo v ON v.agente_id = x.agente_id AND v.fecha_operativa = :f
                                     AND v.turno = :t
       ORDER BY x.agente_id, x.desde
      """
          .formatted(DobleTurno.DEL_TURNO);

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

  /**
   * D243: el interruptor de los reportes de ronda y desde cuándo vale lo que dice (la última vez
   * que se cambió). Sin la fila, activos desde siempre.
   */
  public record Interruptor(boolean activo, Instant desde) {
    /** ¿Cuenta esa ronda? Solo si están activos y la ronda empieza cuando ya lo estaban. */
    public boolean cuenta(Instant ronda) {
      return activo && !ronda.isBefore(desde);
    }
  }

  public Interruptor interruptor(String clave) {
    return jdbc.sql("SELECT valor, actualizado_en FROM configuracion WHERE clave = :c")
        .param("c", clave)
        .query(
            (rs, i) ->
                new Interruptor(
                    !"0".equals(rs.getString("valor")),
                    rs.getObject("actualizado_en", OffsetDateTime.class).toInstant()))
        .optional()
        .orElse(new Interruptor(true, Instant.EPOCH));
  }

  public int guardarInterruptor(String clave, boolean activo, long usuarioId, Instant cuando) {
    return jdbc.sql(
            """
            UPDATE configuracion SET valor = :v, actualizado_por = :u, actualizado_en = :h,
                   version = version + 1
             WHERE clave = :c
            """)
        .param("v", activo ? "1" : "0")
        .param("u", usuarioId)
        .param("h", OffsetDateTime.ofInstant(cuando, ZoneOffset.UTC))
        .param("c", clave)
        .update();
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

  /** Quiénes están en servicio en ese turno y desde cuándo (ver {@link #EN_SERVICIO}). */
  public List<EnServicio> enServicio(LocalDate fecha, String turno, Instant inicio, Instant fin) {
    return jdbc.sql(EN_SERVICIO)
        .param("f", fecha)
        .param("t", turno)
        .param("ini", utc(inicio))
        .param("fin", utc(fin))
        .query(ReporteRepositorio::leerEnServicio)
        .list();
  }

  /** Si ese agente está en servicio en ese turno, y desde cuándo (lo pide la app, F2.3). */
  public Optional<EnServicio> enServicioDe(
      long agenteId, LocalDate fecha, String turno, Instant inicio, Instant fin) {
    return enServicioDe(agenteId, fecha, turno, inicio, fin, fin);
  }

  /**
   * Lo mismo a esa hora: si tuvo dos tramos en el turno (D273), el que ya había empezado entonces.
   */
  public Optional<EnServicio> enServicioDe(
      long agenteId, LocalDate fecha, String turno, Instant inicio, Instant fin, Instant momento) {
    return jdbc.sql(
            "SELECT * FROM ("
                + EN_SERVICIO
                + ") q WHERE q.agente_id = :a"
                + " ORDER BY (q.desde <= CAST(:m AS timestamptz)) DESC, q.desde DESC LIMIT 1")
        .param("m", utc(momento))
        .param("f", fecha)
        .param("t", turno)
        .param("ini", utc(inicio))
        .param("fin", utc(fin))
        .param("a", agenteId)
        .query(ReporteRepositorio::leerEnServicio)
        .optional();
  }

  private static EnServicio leerEnServicio(java.sql.ResultSet rs, int n)
      throws java.sql.SQLException {
    return new EnServicio(
        rs.getLong("agente_id"),
        rs.getString("agente"),
        rs.getShort("sede_id"),
        rs.getString("codigo"),
        rs.getString("nombre"),
        rs.getString("zona"),
        instante(rs.getTimestamp("desde")),
        instante(rs.getTimestamp("hasta")));
  }

  /**
   * D275: hasta cuándo le vale la marca «No tiene celular» a cada agente que la tuvo en ese turno.
   * Las rondas de antes no se le piden. Sin fin ({@link Instant#MAX}) si la sigue teniendo.
   */
  public Map<Long, Instant> sinCelularHasta(Instant inicioDelTurno) {
    Map<Long, Instant> r = new HashMap<>();
    jdbc.sql(
            """
            SELECT agente_id, bool_or(hasta IS NULL) AS sigue, max(hasta) AS hasta
              FROM agente_sin_celular
             WHERE hasta > :i OR (hasta IS NULL AND sin_celular(agente_id))
             GROUP BY agente_id
            """)
        .param("i", utc(inicioDelTurno))
        .query(
            (rs, n) -> {
              r.put(
                  rs.getLong("agente_id"),
                  rs.getBoolean("sigue") ? Instant.MAX : instante(rs.getTimestamp("hasta")));
              return 0;
            })
        .list();
    return r;
  }

  /** Los reportes hechos a tiempo sin señal que llegaron tarde en ese turno (D198). */
  public List<Tardio> tardios(LocalDate fecha, String turno) {
    return jdbc.sql(
            """
            SELECT agente_id, ronda, hora_recepcion, edad_envio_ms FROM pulso
             WHERE fecha_operativa = :f AND turno = :t AND motivo_rechazo = 'LLEGO_TARDE'
             ORDER BY id
            """)
        .param("f", fecha)
        .param("t", turno)
        .query(
            (rs, n) -> {
              Instant recibido = instante(rs.getTimestamp("hora_recepcion"));
              return new Tardio(
                  rs.getLong("agente_id"),
                  rs.getObject("ronda", LocalTime.class),
                  recibido.minusMillis(rs.getLong("edad_envio_ms")),
                  recibido);
            })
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

  /**
   * La última lectura del agente tomada hasta ese momento (con un minuto de margen): la que vale
   * para un reporte hecho a esa hora, aunque haya llegado después sin señal (F2.3). Una que el
   * celular marcó como simulada nunca vale (D245), igual que en la llegada.
   */
  public Optional<UltimaLectura> lecturaHasta(long agenteId, Instant momento) {
    return jdbc.sql(
            """
            SELECT id, coalesce(hora_toma, hora_celular) AS momento,
                   NOT (baja_confianza OR salto_imposible OR hora_futura OR simulada) AS ok,
                   coalesce(estado = 'EN_PUESTO', false) AS en_puesto, simulada
              FROM lectura_ubicacion
             WHERE agente_id = :a
               AND coalesce(hora_toma, hora_celular) <= CAST(:m AS timestamptz)
                                                          + interval '1 minute'
             ORDER BY coalesce(hora_toma, hora_celular) DESC LIMIT 1
            """)
        .param("a", agenteId)
        .param("m", utc(momento))
        .query(
            (rs, n) ->
                new UltimaLectura(
                    rs.getLong("id"),
                    instante(rs.getTimestamp("momento")),
                    rs.getBoolean("ok"),
                    rs.getBoolean("en_puesto"),
                    rs.getBoolean("simulada")))
        .optional();
  }

  public Optional<UltimaLectura> ultimaLectura(long agenteId) {
    return jdbc.sql(
            """
            SELECT id, coalesce(hora_toma, hora_celular) AS momento,
                   NOT (baja_confianza OR salto_imposible OR hora_futura OR simulada) AS ok,
                   coalesce(estado = 'EN_PUESTO', false) AS en_puesto, simulada
              FROM lectura_ubicacion WHERE agente_id = :a
               AND NOT hora_futura -- hallazgo 151: no tapa a las lecturas reales
             ORDER BY coalesce(hora_toma, hora_celular) DESC LIMIT 1
            """)
        .param("a", agenteId)
        .query(
            (rs, n) ->
                new UltimaLectura(
                    rs.getLong("id"),
                    instante(rs.getTimestamp("momento")),
                    rs.getBoolean("ok"),
                    rs.getBoolean("en_puesto"),
                    rs.getBoolean("simulada")))
        .optional();
  }

  /** Cuántos reportes de un agente llegaron desde esa hora (aceptados o no). */
  public int reportesDesde(long agenteId, Instant desde) {
    return jdbc.sql("SELECT count(*) FROM pulso WHERE agente_id = :a AND hora_recepcion >= :d")
        .param("a", agenteId)
        .param("d", utc(desde))
        .query(Integer.class)
        .single();
  }

  /**
   * Guarda el reporte (aceptado o no). Un reintento con el mismo identificador no se duplica.
   *
   * @param edadMs cuánto tardó en llegar desde que se hizo (solo la app; null si no se sabe)
   */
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
      String origen,
      Integer edadMs) {
    return jdbc.sql(
            """
            INSERT INTO pulso (uuid, agente_id, sede_id, fecha_operativa, turno, ronda,
                               hora_celular, hora_recepcion, lectura_id, aceptado,
                               motivo_rechazo, origen, edad_envio_ms)
            VALUES (:u, :a, :s, :f, :t, :r, :hc, :hr, :l, :ok, :m, :o, :e)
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
        .param("e", edadMs, java.sql.Types.INTEGER)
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
                   al.silenciada_en, u.nombre AS por, al.nota,
                   t.hora_recepcion - make_interval(secs => t.edad_envio_ms / 1000.0)
                     AS tardio_hecho,
                   t.hora_recepcion AS tardio_recibido
              FROM alerta al
              JOIN agente ag ON ag.id = al.agente_id
              JOIN sede s ON s.id = al.sede_id
              JOIN zona z ON z.id = s.zona_id
              LEFT JOIN usuario u ON u.id = al.silenciada_por
              LEFT JOIN LATERAL (SELECT p.hora_recepcion, p.edad_envio_ms FROM pulso p
                                  WHERE p.agente_id = al.agente_id
                                    AND p.fecha_operativa = al.fecha_operativa
                                    AND p.turno = al.turno AND p.ronda = al.ronda
                                    AND p.motivo_rechazo = 'LLEGO_TARDE'
                                  ORDER BY p.id DESC LIMIT 1) t ON true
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
                   al.silenciada_en, u.nombre AS por, al.nota,
                   t.hora_recepcion - make_interval(secs => t.edad_envio_ms / 1000.0)
                     AS tardio_hecho,
                   t.hora_recepcion AS tardio_recibido
              FROM alerta al
              JOIN agente ag ON ag.id = al.agente_id
              JOIN sede s ON s.id = al.sede_id
              JOIN zona z ON z.id = s.zona_id
              LEFT JOIN usuario u ON u.id = al.silenciada_por
              LEFT JOIN LATERAL (SELECT p.hora_recepcion, p.edad_envio_ms FROM pulso p
                                  WHERE p.agente_id = al.agente_id
                                    AND p.fecha_operativa = al.fecha_operativa
                                    AND p.turno = al.turno AND p.ronda = al.ronda
                                    AND p.motivo_rechazo = 'LLEGO_TARDE'
                                  ORDER BY p.id DESC LIMIT 1) t ON true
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
        rs.getString("nota"),
        instante(rs.getTimestamp("tardio_hecho")),
        instante(rs.getTimestamp("tardio_recibido")));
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
