package pe.sisol.cecom.tareo;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Lecturas para el tareo de asistencia (F1.6). El tareo no guarda nada: se calcula con los turnos
 * programados, los relevos, los días libres, los dobles turnos y los feriados. Solo lectura y
 * siempre con parámetros.
 */
@Repository
public class TareoRepositorio {

  /** Una persona del tareo (sin DNI ni celular). */
  public record Persona(
      long id,
      String nombre,
      String tipo,
      Short sedeId,
      String sede,
      String turno,
      String zona,
      boolean activo) {}

  /**
   * Un turno programado y vigente, con lo que pasó en su relevo.
   *
   * @param relevoLlego cuándo llegó quien lo relevó (D265); null si el sistema no sabe quién fue
   * @param aMano si la llegada que cuenta la registró una persona (D274)
   * @param sinRegistrar si no tenía celular en ese turno y nadie registró (ni anuló) su ingreso
   */
  public record Turno(
      long agenteId,
      LocalDate fecha,
      String turno,
      String tipo,
      Short sedeId,
      String sede,
      String relevoEstado,
      Instant validadoEn,
      Instant inicio,
      Instant fin,
      String sedeDespacho,
      Short sedeDespachoId,
      Instant llegadaReten,
      boolean cobertura,
      Integer coberturaHoras,
      String sedeNombre,
      String sedeDespachoNombre,
      Instant relevoLlego,
      boolean aMano,
      boolean sinRegistrar) {}

  public record Libre(long agenteId, LocalDate fecha, String tipo) {}

  /**
   * @param aMano si una persona registró que se quedó en ese doble turno (D274)
   */
  public record Extra(long agenteId, LocalDate fecha, String turno, int horas, boolean aMano) {}

  public record SedeOpcion(short id, String codigo, String nombre, String zona) {}

  private final JdbcClient jdbc;

  public TareoRepositorio(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  private static Instant instante(ResultSet rs, String columna) throws SQLException {
    Timestamp t = rs.getTimestamp(columna);
    return t == null ? null : t.toInstant();
  }

  private static Short corto(ResultSet rs, String columna) throws SQLException {
    short v = rs.getShort(columna);
    return rs.wasNull() ? null : v;
  }

  /**
   * Personas del tareo de un mes: las vigentes y las que, ya de baja, tuvieron turnos ese mes. Con
   * zona, solo las de esa zona (el supervisor ve solo la suya).
   *
   * <p>Hallazgo 181: ya de baja, también quien ese mes solo tuvo días libres (vacaciones, descanso
   * médico, feriado libre…), horas extras o correcciones del tareo: esos días también se pagan o se
   * descuentan, y sin la fila no aparecían.
   */
  public List<Persona> personas(LocalDate desde, LocalDate hasta, Short zona) {
    return personas(desde, hasta, zona, null);
  }

  /** Igual, y con agente, solo esa persona (su app, F2.5). */
  public List<Persona> personas(LocalDate desde, LocalDate hasta, Short zona, Long agente) {
    return jdbc.sql(
            """
            SELECT a.id, a.apellidos || ', ' || a.nombres AS nombre, a.tipo, a.sede_id,
                   s.nombre AS sede, a.turno, z.codigo AS zona, a.activo
              FROM agente a JOIN zona z ON z.id = a.zona_id LEFT JOIN sede s ON s.id = a.sede_id
             WHERE (a.activo
                    OR EXISTS (SELECT 1 FROM asignacion x
                                WHERE x.agente_id = a.id AND x.estado <> 'CANCELADA'
                                  AND x.fecha_operativa BETWEEN :d AND :h)
                    OR EXISTS (SELECT 1 FROM dia_libre l
                                WHERE l.agente_id = a.id AND l.activo
                                  AND l.fecha BETWEEN :d AND :h)
                    OR EXISTS (SELECT 1 FROM hora_extra e
                                WHERE e.agente_id = a.id
                                  AND e.fecha_operativa BETWEEN :d AND :h)
                    OR EXISTS (SELECT 1 FROM tareo_correccion c
                                WHERE c.agente_id = a.id AND c.fecha BETWEEN :d AND :h))
               AND (CAST(:z AS smallint) IS NULL OR a.zona_id = CAST(:z AS smallint))
               AND (CAST(:ag AS bigint) IS NULL OR a.id = CAST(:ag AS bigint))
             ORDER BY a.apellidos, a.nombres, a.id
            """)
        .param("d", desde)
        .param("h", hasta)
        .param("z", zona, Types.SMALLINT)
        .param("ag", agente, Types.BIGINT)
        .query(
            (rs, n) ->
                new Persona(
                    rs.getLong("id"),
                    rs.getString("nombre"),
                    rs.getString("tipo"),
                    corto(rs, "sede_id"),
                    rs.getString("sede"),
                    rs.getString("turno"),
                    rs.getString("zona"),
                    rs.getBoolean("activo")))
        .list();
  }

  /** Turnos vigentes entre dos fechas operativas, con el estado de su relevo. */
  public List<Turno> turnos(LocalDate desde, LocalDate hasta) {
    return turnos(desde, hasta, null);
  }

  /** Igual, y con agente, solo los suyos (también los puestos que cubrió). */
  public List<Turno> turnos(LocalDate desde, LocalDate hasta, Long agente) {
    return jdbc.sql(
            """
            SELECT a.agente_id, a.fecha_operativa, a.turno, a.tipo, a.sede_id, s.codigo AS sede,
                   CASE WHEN r.estado = 'PENDIENTE' AND fm.llegada IS NOT NULL THEN 'VALIDADO'
                        ELSE r.estado END AS relevo_estado,
                   coalesce(fm.llegada, r.validado_en) AS validado_en, a.inicio, a.fin,
                   sd.codigo AS sede_despacho, a.sede_despacho_id, e.llegada_en,
                   c.id IS NOT NULL AS cobertura,
                   -- D273: si antes de que llegara, otro cubrió ese puesto en doble turno y terminó,
                   -- esas horas ya se pagaron: a él se le cuentan las que quedaban.
                   CASE WHEN c.horas IS NOT NULL THEN greatest(0, least(c.horas, (
                     SELECT ceil(extract(epoch FROM a.fin - max(x.termino_en)) / 3600)::integer
                       FROM solicitud x JOIN contingencia k ON k.solicitud_id = x.id
                      WHERE x.relevo_id = r.id AND x.termino_en IS NOT NULL
                        AND NOT EXISTS (SELECT 1 FROM bitacora an
                                         WHERE an.anula_a = k.bitacora_id)))) END AS cobertura_horas,
                   s.nombre AS sede_nombre, sd.nombre AS sede_despacho_nombre,
                   -- D274: si la llegada de quien lo relevó se registró a mano y se corrigió, su
                   -- salida la sigue, sin pasar de la hora en que se fue de verdad.
                   CASE WHEN re.id IS NOT NULL THEN least(re.validado_en, v.salida_en)
                        ELSE v.relevo_llego_en END AS relevo_llego_en,
                   am.la_que_cuenta AS a_mano,
                   r.estado = 'PENDIENTE' AND am.registros = 0
                     AND estuvo_sin_celular(a.agente_id, a.inicio, a.fin) AS sin_registrar
              FROM asignacion a
              LEFT JOIN sede s ON s.id = a.sede_id
              LEFT JOIN relevo r ON r.asignacion_id = a.id
              -- Cambio por fuerza mayor (D226): el turno cuenta completo en la sede nueva, desde
              -- la llegada original, aunque todavía no haya marcado su llegada en la nueva.
              LEFT JOIN LATERAL (SELECT min(c.validado_en_antes) AS llegada
                                   FROM cambio_fuerza_mayor c WHERE c.relevo_id = r.id) fm ON true
              LEFT JOIN sede sd ON sd.id = a.sede_despacho_id
              LEFT JOIN envio_reten e ON e.asignacion_reten_id = a.id AND e.estado = 'LLEGO'
              LEFT JOIN cobertura c ON c.asignacion_id = a.id
              LEFT JOIN salida_por_relevo v ON v.agente_id = a.agente_id AND v.turno = a.turno
                                           AND v.fecha_operativa = a.fecha_operativa
              LEFT JOIN relevo re ON re.id = v.entrante_id AND re.sede_id = v.sede_id
                                 AND EXISTS (SELECT 1 FROM ingreso_a_mano m
                                              WHERE m.relevo_id = re.id AND m.solicitud_id IS NULL)
              -- D274: lo que se registró a mano en su puesto, y si la llegada que se usa como
              -- ingreso es una de esas.
              LEFT JOIN LATERAL (SELECT count(*) AS registros,
                                        bool_or(m.accion <> 'ANULACION' AND m.llego_en
                                                = coalesce(fm.llegada, r.validado_en))
                                          AS la_que_cuenta
                                   FROM ingreso_a_mano m
                                  WHERE m.relevo_id = r.id AND m.solicitud_id IS NULL) am ON true
             WHERE a.estado <> 'CANCELADA' AND a.fecha_operativa BETWEEN :d AND :h
               AND (CAST(:ag AS bigint) IS NULL OR a.agente_id = CAST(:ag AS bigint))
             ORDER BY a.id
            """)
        .param("d", desde)
        .param("h", hasta)
        .param("ag", agente, Types.BIGINT)
        .query(
            (rs, n) ->
                new Turno(
                    rs.getLong("agente_id"),
                    rs.getObject("fecha_operativa", LocalDate.class),
                    rs.getString("turno"),
                    rs.getString("tipo"),
                    corto(rs, "sede_id"),
                    rs.getString("sede"),
                    rs.getString("relevo_estado"),
                    instante(rs, "validado_en"),
                    instante(rs, "inicio"),
                    instante(rs, "fin"),
                    rs.getString("sede_despacho"),
                    corto(rs, "sede_despacho_id"),
                    instante(rs, "llegada_en"),
                    rs.getBoolean("cobertura"),
                    rs.getObject("cobertura_horas", Integer.class),
                    rs.getString("sede_nombre"),
                    rs.getString("sede_despacho_nombre"),
                    instante(rs, "relevo_llego_en"),
                    rs.getBoolean("a_mano"),
                    rs.getBoolean("sin_registrar")))
        .list();
  }

  /** Días libres vigentes entre dos fechas. */
  public List<Libre> libres(LocalDate desde, LocalDate hasta) {
    return libres(desde, hasta, null);
  }

  /** Igual, y con agente, solo los suyos. */
  public List<Libre> libres(LocalDate desde, LocalDate hasta, Long agente) {
    return jdbc.sql(
            """
            SELECT agente_id, fecha, tipo FROM dia_libre WHERE activo AND fecha BETWEEN :d AND :h
               AND (CAST(:ag AS bigint) IS NULL OR agente_id = CAST(:ag AS bigint))
            """)
        .param("d", desde)
        .param("h", hasta)
        .param("ag", agente, Types.BIGINT)
        .query(
            (rs, n) ->
                new Libre(
                    rs.getLong("agente_id"),
                    rs.getObject("fecha", LocalDate.class),
                    rs.getString("tipo")))
        .list();
  }

  /**
   * Dobles turnos (horas extras autorizadas) entre dos fechas operativas. No están los que se
   * anularon en la bitácora (D33): si se anulan 4 horas y luego se autorizan 6, suman 6.
   */
  public List<Extra> extras(LocalDate desde, LocalDate hasta) {
    return extras(desde, hasta, null);
  }

  /** Igual, y con agente, solo los suyos. */
  public List<Extra> extras(LocalDate desde, LocalDate hasta, Long agente) {
    return jdbc.sql(
            """
            SELECT e.agente_id, e.fecha_operativa, e.turno, e.horas,
                   EXISTS (SELECT 1 FROM contingencia k
                             JOIN ingreso_a_mano m ON m.solicitud_id = k.solicitud_id
                            WHERE k.id = e.contingencia_id) AS a_mano
              FROM hora_extra e
             WHERE e.fecha_operativa BETWEEN :d AND :h
               AND (CAST(:ag AS bigint) IS NULL OR e.agente_id = CAST(:ag AS bigint))
               AND NOT EXISTS (SELECT 1 FROM contingencia c JOIN bitacora an ON an.anula_a = c.bitacora_id
                                WHERE c.id = e.contingencia_id)
            """)
        .param("d", desde)
        .param("h", hasta)
        .param("ag", agente, Types.BIGINT)
        .query(
            (rs, n) ->
                new Extra(
                    rs.getLong("agente_id"),
                    rs.getObject("fecha_operativa", LocalDate.class),
                    rs.getString("turno"),
                    rs.getInt("horas"),
                    rs.getBoolean("a_mano")))
        .list();
  }

  /** Feriados vigentes entre dos fechas: fecha → nombre. */
  public Map<LocalDate, String> feriados(LocalDate desde, LocalDate hasta) {
    Map<LocalDate, String> r = new LinkedHashMap<>();
    jdbc.sql("SELECT fecha, nombre FROM feriado WHERE activo AND fecha BETWEEN :d AND :h")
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

  /**
   * Primera llegada validada de cada sede en cada turno: «sede|fecha|turno» → hora. Sirve para la
   * hora de salida de quien sale (D115: sale cuando llega su relevo). La llegada que ya liberó a
   * otro de los que salían no cuenta (D265).
   *
   * <p>D273: tampoco la de quien llega a un puesto que volvió a quedar libre porque terminó un
   * doble turno o una cobertura por horas. Ese puesto ya lo había recibido otro: si el titular
   * llega a las 13:00, los que salieron a las 07:00 siguen saliendo a las 07:00.
   */
  public Map<String, Instant> primerasLlegadas(LocalDate desde, LocalDate hasta) {
    Map<String, Instant> r = new HashMap<>();
    jdbc.sql(
            """
            SELECT sede_id, fecha_operativa, turno, min(llegada) AS primera
              FROM (SELECT r.id, r.sede_id, r.fecha_operativa, r.turno, r.validado_en AS llegada
                      FROM relevo r
                     WHERE r.estado IN ('VALIDADO', 'VALIDADO_CON_EXCEPCION')
                       -- Lo cubría un doble turno (los anulados no cuentan).
                       AND NOT EXISTS (
                             SELECT 1 FROM contingencia c
                              WHERE c.relevo_id = r.id AND c.tipo = 'DOBLE_TURNO'
                                AND NOT EXISTS (SELECT 1 FROM bitacora an
                                                 WHERE an.anula_a = c.bitacora_id))
                       -- Es una cobertura pedida después de que otra por horas terminó en la sede.
                       AND NOT EXISTS (
                             SELECT 1 FROM cobertura k
                               JOIN asignacion x ON x.sede_id = k.sede_id AND x.turno = k.turno
                                                AND x.fecha_operativa = k.fecha_operativa
                                                AND x.termino_en <= k.solicitado_en
                              WHERE k.asignacion_id = r.asignacion_id)
                    UNION ALL
                    -- Quien llegó y luego se fue por fuerza mayor igual relevó al que salía (D226).
                    SELECT relevo_id, sede_origen_id, fecha_operativa, turno, validado_en_antes
                      FROM cambio_fuerza_mayor WHERE validado_en_antes IS NOT NULL) l
             WHERE fecha_operativa BETWEEN :d AND :h
               AND NOT EXISTS (SELECT 1 FROM salida_por_relevo v WHERE v.entrante_id = l.id)
             GROUP BY sede_id, fecha_operativa, turno
            """)
        .param("d", desde)
        .param("h", hasta)
        .query(
            (rs, n) -> {
              r.put(
                  rs.getShort("sede_id")
                      + "|"
                      + rs.getObject("fecha_operativa", LocalDate.class)
                      + "|"
                      + rs.getString("turno"),
                  instante(rs, "primera"));
              return 0;
            })
        .list();
    return r;
  }

  /** Sedes vigentes (de una zona, si zona no es null), para el filtro de la pantalla. */
  public List<SedeOpcion> sedes(Short zona) {
    return jdbc.sql(
            """
            SELECT s.id, s.codigo, s.nombre, z.codigo AS zona FROM sede s
              JOIN zona z ON z.id = s.zona_id
             WHERE s.activa AND (CAST(:z AS smallint) IS NULL OR s.zona_id = CAST(:z AS smallint))
             ORDER BY s.codigo
            """)
        .param("z", zona, Types.SMALLINT)
        .query(
            (rs, n) ->
                new SedeOpcion(
                    rs.getShort("id"),
                    rs.getString("codigo"),
                    rs.getString("nombre"),
                    rs.getString("zona")))
        .list();
  }

  // ------------------------------------------------------------------ correcciones (D123)

  /** Una corrección del administrador sobre el día de un agente. */
  public record Correccion(
      long id,
      long agenteId,
      LocalDate fecha,
      String estado,
      String sedeNombre,
      String turno,
      String antes,
      String motivo,
      String por,
      Instant cuando) {}

  private static final String CORRECCION =
      """
      SELECT c.id, c.agente_id, c.fecha, c.estado, s.nombre AS sede_nombre, c.turno, c.antes,
             c.motivo, u.nombre AS por, c.creado_en
        FROM tareo_correccion c
        LEFT JOIN sede s ON s.id = c.sede_id
        JOIN usuario u ON u.id = c.creado_por
      """;

  private static Correccion leerCorreccion(ResultSet rs, int n) throws SQLException {
    return new Correccion(
        rs.getLong("id"),
        rs.getLong("agente_id"),
        rs.getObject("fecha", LocalDate.class),
        rs.getString("estado"),
        rs.getString("sede_nombre"),
        rs.getString("turno"),
        rs.getString("antes"),
        rs.getString("motivo"),
        rs.getString("por"),
        instante(rs, "creado_en"));
  }

  /** La última corrección de cada agente y día, entre dos fechas. */
  public List<Correccion> correccionesVigentes(LocalDate desde, LocalDate hasta) {
    return correccionesVigentes(desde, hasta, null);
  }

  /** Igual, y con agente, solo las suyas. */
  public List<Correccion> correccionesVigentes(LocalDate desde, LocalDate hasta, Long agente) {
    return jdbc.sql(
            CORRECCION
                + """
                 WHERE c.id IN (SELECT DISTINCT ON (x.agente_id, x.fecha) x.id
                                  FROM tareo_correccion x WHERE x.fecha BETWEEN :d AND :h
                                   AND (CAST(:ag AS bigint) IS NULL
                                        OR x.agente_id = CAST(:ag AS bigint))
                                 ORDER BY x.agente_id, x.fecha, x.id DESC)
                """)
        .param("d", desde)
        .param("h", hasta)
        .param("ag", agente, Types.BIGINT)
        .query(TareoRepositorio::leerCorreccion)
        .list();
  }

  /** Todas las correcciones de un agente en un día, la más reciente primero. */
  public List<Correccion> historial(long agenteId, LocalDate fecha) {
    return jdbc.sql(CORRECCION + " WHERE c.agente_id = :a AND c.fecha = :f ORDER BY c.id DESC")
        .param("a", agenteId)
        .param("f", fecha)
        .query(TareoRepositorio::leerCorreccion)
        .list();
  }

  public long corregir(
      long agenteId,
      LocalDate fecha,
      String estado,
      Short sedeId,
      String turno,
      String antes,
      String motivo,
      long usuarioId) {
    return jdbc.sql(
            """
            INSERT INTO tareo_correccion (agente_id, fecha, estado, sede_id, turno, antes, motivo,
                   creado_por)
            VALUES (:a, :f, :e, :s, :t, :antes, :m, :u) RETURNING id
            """)
        .param("a", agenteId)
        .param("f", fecha)
        .param("e", estado)
        .param("s", sedeId, Types.SMALLINT)
        .param("t", turno, Types.VARCHAR)
        .param("antes", antes)
        .param("m", motivo)
        .param("u", usuarioId)
        .query(Long.class)
        .single();
  }

  /** Apellidos y nombres de un agente (vigente o de baja), si existe. */
  public Optional<String> agente(long id) {
    return jdbc.sql("SELECT apellidos || ', ' || nombres FROM agente WHERE id = :id")
        .param("id", id)
        .query(String.class)
        .optional();
  }

  /** Nombre de una sede, si existe. */
  public Optional<String> sedeNombre(short id) {
    return jdbc.sql("SELECT nombre FROM sede WHERE id = :id")
        .param("id", id)
        .query(String.class)
        .optional();
  }

  // ------------------------------------------------------------------ Excel (D56, D42)

  /** DNI de cada agente. Solo para el Excel del tareo, que descarga el administrador. */
  public Map<Long, String> dnis() {
    Map<Long, String> r = new HashMap<>();
    jdbc.sql("SELECT id, dni FROM agente")
        .query(
            (rs, n) -> {
              r.put(rs.getLong("id"), rs.getString("dni"));
              return 0;
            })
        .list();
    return r;
  }

  /** Un cambio de sede en apoyo, para su hoja del Excel (D42). */
  public record CambioSede(
      LocalDate fecha,
      String turno,
      Instant registrado,
      String agente,
      String dni,
      String sedeSalida,
      String sedeDestino,
      String motivo,
      String solicito,
      String resolvio,
      Instant llegada,
      String distanciaM,
      String estado) {}

  public List<CambioSede> cambiosDeSede(LocalDate desde, LocalDate hasta) {
    return jdbc.sql(
            """
            SELECT s.fecha_operativa, s.turno, s.solicitado_en,
                   a.apellidos || ', ' || a.nombres AS agente, a.dni, so.nombre AS sede_salida,
                   sd.nombre AS sede_destino, s.motivo, u.nombre AS solicito,
                   r.nombre AS resolvio, s.llegada_en, s.llegada_distancia_m::text AS distancia,
                   s.estado
              FROM solicitud s
              JOIN agente a ON a.id = s.agente_id
              JOIN sede sd ON sd.id = s.sede_id
              LEFT JOIN sede so ON so.id = s.sede_origen_id
              JOIN usuario u ON u.id = s.solicitado_por
              LEFT JOIN usuario r ON r.id = s.resuelto_por
             WHERE s.tipo = 'CAMBIO_SEDE' AND s.fecha_operativa BETWEEN :d AND :h
             ORDER BY s.fecha_operativa, s.solicitado_en, s.id
            """)
        .param("d", desde)
        .param("h", hasta)
        .query(
            (rs, n) ->
                new CambioSede(
                    rs.getObject("fecha_operativa", LocalDate.class),
                    rs.getString("turno"),
                    instante(rs, "solicitado_en"),
                    rs.getString("agente"),
                    rs.getString("dni"),
                    rs.getString("sede_salida"),
                    rs.getString("sede_destino"),
                    rs.getString("motivo"),
                    rs.getString("solicito"),
                    rs.getString("resolvio"),
                    instante(rs, "llegada_en"),
                    rs.getString("distancia"),
                    rs.getString("estado")))
        .list();
  }

  /** Una corrección del mes con el agente y su DNI, para la hoja «Correcciones» del Excel. */
  public record CorreccionDelMes(
      LocalDate fecha,
      String agente,
      String dni,
      String antes,
      String estado,
      String sedeNombre,
      String turno,
      String motivo,
      String por,
      Instant cuando) {}

  /** Todas las correcciones de un mes (el historial completo, no solo la última). */
  public List<CorreccionDelMes> correccionesDelMes(LocalDate desde, LocalDate hasta) {
    return jdbc.sql(
            """
            SELECT c.fecha, a.apellidos || ', ' || a.nombres AS agente, a.dni, c.antes, c.estado,
                   s.nombre AS sede_nombre, c.turno, c.motivo, u.nombre AS por, c.creado_en
              FROM tareo_correccion c
              JOIN agente a ON a.id = c.agente_id
              LEFT JOIN sede s ON s.id = c.sede_id
              JOIN usuario u ON u.id = c.creado_por
             WHERE c.fecha BETWEEN :d AND :h
             ORDER BY c.fecha, a.apellidos, a.nombres, c.id
            """)
        .param("d", desde)
        .param("h", hasta)
        .query(
            (rs, n) ->
                new CorreccionDelMes(
                    rs.getObject("fecha", LocalDate.class),
                    rs.getString("agente"),
                    rs.getString("dni"),
                    rs.getString("antes"),
                    rs.getString("estado"),
                    rs.getString("sede_nombre"),
                    rs.getString("turno"),
                    rs.getString("motivo"),
                    rs.getString("por"),
                    instante(rs, "creado_en")))
        .list();
  }

  /** Un pedido de cobertura de un puesto sin asignar, para su hoja del Excel (D113, D121). */
  public record CoberturaDelMes(
      LocalDate fecha,
      String turno,
      String sede,
      String agente,
      String dni,
      Integer horas,
      String motivo,
      String pidio,
      Instant pedido,
      String estado,
      String resolvio,
      Instant resuelto,
      String motivoResolucion) {}

  public List<CoberturaDelMes> coberturasDelMes(LocalDate desde, LocalDate hasta) {
    return jdbc.sql(
            """
            SELECT c.fecha_operativa, c.turno, s.nombre AS sede,
                   a.apellidos || ', ' || a.nombres AS agente, a.dni, c.horas, c.motivo,
                   u.nombre AS pidio, c.solicitado_en, c.estado, r.nombre AS resolvio,
                   c.resuelto_en, c.motivo_resolucion
              FROM cobertura c
              JOIN sede s ON s.id = c.sede_id
              JOIN agente a ON a.id = c.agente_id
              JOIN usuario u ON u.id = c.solicitado_por
              LEFT JOIN usuario r ON r.id = c.resuelto_por
             WHERE c.fecha_operativa BETWEEN :d AND :h
             ORDER BY c.fecha_operativa, c.solicitado_en, c.id
            """)
        .param("d", desde)
        .param("h", hasta)
        .query(
            (rs, n) ->
                new CoberturaDelMes(
                    rs.getObject("fecha_operativa", LocalDate.class),
                    rs.getString("turno"),
                    rs.getString("sede"),
                    rs.getString("agente"),
                    rs.getString("dni"),
                    rs.getObject("horas", Integer.class),
                    rs.getString("motivo"),
                    rs.getString("pidio"),
                    instante(rs, "solicitado_en"),
                    rs.getString("estado"),
                    rs.getString("resolvio"),
                    instante(rs, "resuelto_en"),
                    rs.getString("motivo_resolucion")))
        .list();
  }

  /**
   * Algo que una persona registró a mano, para la hoja «Ingresos a mano» del Excel (D274).
   *
   * @param doble si es de quien se quedó en doble turno
   * @param accion REGISTRO, CORRECCION o ANULACION
   * @param llego la hora que se escribió (null en una anulación)
   */
  public record IngresoDelMes(
      LocalDate fecha,
      String turno,
      String sede,
      String agente,
      String dni,
      boolean doble,
      String accion,
      Instant llego,
      Instant registrado,
      String por,
      String motivo) {}

  /**
   * Todo lo registrado a mano en los turnos de un mes, con sus correcciones y anulaciones. La sede
   * es la de ese momento, aunque después lo cambiaran por fuerza mayor (D226).
   */
  public List<IngresoDelMes> ingresosAMano(LocalDate desde, LocalDate hasta) {
    return jdbc.sql(
            """
            SELECT r.fecha_operativa, r.turno, s.nombre AS sede,
                   a.apellidos || ', ' || a.nombres AS agente, a.dni,
                   m.solicitud_id IS NOT NULL AS doble, m.accion, m.llego_en, m.registrado_en,
                   u.nombre AS por, m.motivo
              FROM ingreso_a_mano m
              JOIN relevo r ON r.id = m.relevo_id
              JOIN sede s ON s.id = coalesce((SELECT c.sede_origen_id FROM cambio_fuerza_mayor c
                                               WHERE c.relevo_id = r.id AND c.hora > m.registrado_en
                                               ORDER BY c.hora LIMIT 1), r.sede_id)
              JOIN agente a ON a.id = m.agente_id
              JOIN usuario u ON u.id = m.registrado_por
             WHERE r.fecha_operativa BETWEEN :d AND :h
             ORDER BY r.fecha_operativa, m.id
            """)
        .param("d", desde)
        .param("h", hasta)
        .query(
            (rs, n) ->
                new IngresoDelMes(
                    rs.getObject("fecha_operativa", LocalDate.class),
                    rs.getString("turno"),
                    rs.getString("sede"),
                    rs.getString("agente"),
                    rs.getString("dni"),
                    rs.getBoolean("doble"),
                    rs.getString("accion"),
                    instante(rs, "llego_en"),
                    instante(rs, "registrado_en"),
                    rs.getString("por"),
                    rs.getString("motivo")))
        .list();
  }
}
