package pe.sisol.cecom.emergencia;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Consultas de las emergencias (F1.8). */
@Repository
public class EmergenciaRepositorio {

  /** Lo necesario de un agente para registrar su emergencia. */
  public record Agente(long id, String nombre, Short sedeId, short zonaId) {}

  /**
   * Dónde estaba el agente: la ubicación que envió con su emergencia (F2.4, D204) o, si no envió
   * ninguna, la última de su turno enlazada al aviso (D154).
   *
   * @param enTurno false si la envió fuera de su turno porque él lo eligió
   * @param fuente ENVIADA (con la emergencia) o TURNO (la última del turno)
   */
  public record Ubicacion(
      double latitud,
      double longitud,
      double precisionM,
      Instant hora,
      boolean enTurno,
      String fuente) {}

  public record Fila(
      long id,
      String agente,
      Short sedeId,
      String sede,
      String zona,
      String texto,
      Instant inicio,
      Instant atendidaEn,
      String atendidaPor,
      String nota,
      Double sedeLatitud,
      Double sedeLongitud,
      Ubicacion ubicacion,
      Instant pulsada) {}

  /** Un aviso de emergencia ya guardado. */
  public record Aviso(long id, Instant recibido) {}

  /** La emergencia más reciente de un agente, tal como la ve en su celular (D205). */
  public record DelAgente(Instant recibida, Instant atendida, String nota) {}

  private final JdbcClient jdbc;

  public EmergenciaRepositorio(JdbcClient jdbc) {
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

  private static Double decimal(ResultSet rs, String columna) throws SQLException {
    BigDecimal v = rs.getBigDecimal(columna);
    return v == null ? null : v.doubleValue();
  }

  public Optional<Agente> agente(long id) {
    return jdbc.sql(
            """
            SELECT id, apellidos || ', ' || nombres AS nombre, sede_id, zona_id
              FROM agente WHERE id = :id AND activo
            """)
        .param("id", id)
        .query(
            (rs, n) ->
                new Agente(
                    rs.getLong("id"),
                    rs.getString("nombre"),
                    corto(rs, "sede_id"),
                    rs.getShort("zona_id")))
        .optional();
  }

  public short zonaDeSede(short sedeId) {
    return jdbc.sql("SELECT zona_id FROM sede WHERE id = :s")
        .param("s", sedeId)
        .query(Short.class)
        .single();
  }

  /** La lectura más reciente del agente, si es de los últimos minutos (está en su turno). */
  public Optional<Long> lecturaReciente(long agenteId, Instant desde) {
    return jdbc.sql(
            """
            SELECT id FROM lectura_ubicacion
             WHERE agente_id = :a AND coalesce(hora_toma, hora_celular) >= :d
               AND NOT hora_futura -- hallazgo 151: con la hora adelantada puede ser vieja
             ORDER BY coalesce(hora_toma, hora_celular) DESC LIMIT 1
            """)
        .param("a", agenteId)
        .param("d", utc(desde))
        .query(Long.class)
        .optional();
  }

  /** Guarda el aviso tal como llegó. Devuelve su número, o vacío si era un reintento repetido. */
  public Optional<Long> guardarAviso(
      UUID uuid,
      long agenteId,
      Short sedeId,
      String texto,
      Long lecturaId,
      Instant horaCelular,
      Instant horaRecepcion) {
    return jdbc.sql(
            """
            INSERT INTO novedad (uuid, agente_id, sede_id, tipo, texto, lectura_id, hora_celular,
                                 hora_recepcion)
            VALUES (:u, :a, :s, 'EMERGENCIA', :t, :l, :hc, :hr)
            ON CONFLICT (uuid) DO NOTHING
            RETURNING id
            """)
        .param("u", uuid)
        .param("a", agenteId)
        .param("s", sedeId, Types.SMALLINT)
        .param("t", texto)
        .param("l", lecturaId, Types.BIGINT)
        .param("hc", utc(horaCelular))
        .param("hr", utc(horaRecepcion))
        .query(Long.class)
        .optional();
  }

  public boolean tieneActiva(long agenteId) {
    return jdbc.sql(
            """
            SELECT EXISTS (SELECT 1 FROM alerta WHERE tipo = 'EMERGENCIA' AND agente_id = :a
                              AND fin IS NULL)
            """)
        .param("a", agenteId)
        .query(Boolean.class)
        .single();
  }

  public int crearAlerta(
      long avisoId, long agenteId, Short sedeId, short zonaId, String texto, Instant inicio) {
    return jdbc.sql(
            """
            INSERT INTO alerta (tipo, clave_unica, sede_id, zona_id, agente_id, inicio, detalle)
            VALUES ('EMERGENCIA', :c, :s, :z, :a, :i, :d)
            ON CONFLICT (clave_unica) DO NOTHING
            """)
        .param("c", "EMERGENCIA:" + avisoId)
        .param("s", sedeId, Types.SMALLINT)
        .param("z", zonaId)
        .param("a", agenteId)
        .param("i", utc(inicio))
        .param("d", texto)
        .update();
  }

  private static final String SELECCION =
      """
      SELECT al.id, ag.apellidos || ', ' || ag.nombres AS agente, al.sede_id,
             CASE WHEN s.id IS NULL THEN 'Sin sede asignada en este momento'
                  ELSE s.codigo || ' · ' || s.nombre END AS sede,
             z.codigo AS zona, al.detalle, al.inicio, al.silenciada_en, u.nombre AS por, al.nota,
             s.latitud AS sede_lat, s.longitud AS sede_lon,
             ub.latitud AS ub_lat, ub.longitud AS ub_lon, ub.precision_m AS ub_prec,
             ub.hora AS ub_hora, ub.en_turno AS ub_turno, ub.fuente AS ub_fuente,
             n.hora_celular AS pulsada
        FROM alerta al
        JOIN agente ag ON ag.id = al.agente_id
        LEFT JOIN sede s ON s.id = al.sede_id
        LEFT JOIN zona z ON z.id = al.zona_id
        LEFT JOIN usuario u ON u.id = al.silenciada_por
        LEFT JOIN novedad n
               ON n.id = CASE WHEN al.clave_unica LIKE 'EMERGENCIA:%'
                              THEN substring(al.clave_unica FROM 12)::bigint END
        -- Hallazgo 281: la última que LLEGÓ (el id), no la de hora más alta. Esa hora es la del
        -- reloj del celular: si está mal puesto, la ubicación vieja tapaba a la nueva. Se muestra
        -- tal como llegó (regla 4).
        LEFT JOIN LATERAL (
              SELECT x.latitud, x.longitud, x.precision_m, x.hora, x.en_turno, x.fuente
                FROM (SELECT eu.latitud, eu.longitud, eu.precision_m, eu.hora_toma AS hora,
                             eu.en_turno, 'ENVIADA' AS fuente, 1 AS prioridad, eu.id AS orden
                        FROM emergencia_ubicacion eu WHERE eu.novedad_id = n.id
                      UNION ALL
                      SELECT l.latitud, l.longitud, l.precision_m,
                             coalesce(l.hora_toma, l.hora_celular), true, 'TURNO', 2, l.id
                        FROM lectura_ubicacion l WHERE l.id = n.lectura_id) x
               ORDER BY x.prioridad, x.orden DESC
               LIMIT 1) ub ON true
       WHERE al.tipo = 'EMERGENCIA'
      """;

  private static Fila leer(ResultSet rs, int n) throws SQLException {
    return new Fila(
        rs.getLong("id"),
        rs.getString("agente"),
        corto(rs, "sede_id"),
        rs.getString("sede"),
        rs.getString("zona"),
        rs.getString("detalle"),
        instante(rs.getTimestamp("inicio")),
        instante(rs.getTimestamp("silenciada_en")),
        rs.getString("por"),
        rs.getString("nota"),
        decimal(rs, "sede_lat"),
        decimal(rs, "sede_lon"),
        rs.getBigDecimal("ub_lat") == null
            ? null
            : new Ubicacion(
                rs.getBigDecimal("ub_lat").doubleValue(),
                rs.getBigDecimal("ub_lon").doubleValue(),
                rs.getBigDecimal("ub_prec").doubleValue(),
                instante(rs.getTimestamp("ub_hora")),
                rs.getBoolean("ub_turno"),
                rs.getString("ub_fuente")),
        instante(rs.getTimestamp("pulsada")));
  }

  /** Las que nadie ha atendido (todas, sin importar su fecha) y las atendidas desde esa hora. */
  public List<Fila> recientes(Instant desde) {
    return jdbc.sql(
            SELECCION
                + " AND (al.fin IS NULL OR al.inicio >= :d)"
                + " ORDER BY (al.fin IS NOT NULL), al.inicio DESC, al.id DESC LIMIT 100")
        .param("d", utc(desde))
        .query(EmergenciaRepositorio::leer)
        .list();
  }

  public Optional<Fila> emergencia(long id) {
    return jdbc.sql(SELECCION + " AND al.id = :id")
        .param("id", id)
        .query(EmergenciaRepositorio::leer)
        .optional();
  }

  /** Marca la emergencia como atendida. Devuelve 0 si otra persona ya la había atendido. */
  public int atender(long id, long usuarioId, String nota, Instant ahora) {
    return jdbc.sql(
            """
            UPDATE alerta SET silenciada_por = :u, silenciada_en = :h, fin = :h, nota = :n
             WHERE id = :id AND tipo = 'EMERGENCIA' AND fin IS NULL
            """)
        .param("u", usuarioId)
        .param("h", utc(ahora))
        .param("n", nota)
        .param("id", id)
        .update();
  }

  // ------------------------------------------------------------------ desde la app (F2.4)

  /** Cuántas emergencias envió el agente desde esa hora (límite de envíos, hallazgo 40). */
  public int emergenciasDesde(long agenteId, Instant desde) {
    return jdbc.sql(
            """
            SELECT count(*) FROM novedad
             WHERE agente_id = :a AND tipo = 'EMERGENCIA' AND hora_recepcion >= :d
            """)
        .param("a", agenteId)
        .param("d", utc(desde))
        .query(Integer.class)
        .single();
  }

  /** El aviso de emergencia de ese agente con ese número, si existe. */
  public Optional<Aviso> aviso(long agenteId, UUID uuid) {
    return jdbc.sql(
            """
            SELECT id, hora_recepcion FROM novedad
             WHERE uuid = :u AND agente_id = :a AND tipo = 'EMERGENCIA'
            """)
        .param("u", uuid)
        .param("a", agenteId)
        .query((rs, n) -> new Aviso(rs.getLong("id"), instante(rs.getTimestamp("hora_recepcion"))))
        .optional();
  }

  /** El aviso de la emergencia sin atender del agente (la que suena en la consola), si tiene. */
  public Optional<Aviso> avisoActivo(long agenteId) {
    return jdbc.sql(
            """
            SELECT n.id, n.hora_recepcion
              FROM alerta al
              JOIN novedad n
                ON n.id = CASE WHEN al.clave_unica LIKE 'EMERGENCIA:%'
                               THEN substring(al.clave_unica FROM 12)::bigint END
             WHERE al.tipo = 'EMERGENCIA' AND al.agente_id = :a AND al.fin IS NULL
             ORDER BY al.inicio DESC, al.id DESC
             LIMIT 1
            """)
        .param("a", agenteId)
        .query((rs, n) -> new Aviso(rs.getLong("id"), instante(rs.getTimestamp("hora_recepcion"))))
        .optional();
  }

  public int ubicacionesDe(long avisoId) {
    return jdbc.sql("SELECT count(*) FROM emergencia_ubicacion WHERE novedad_id = :n")
        .param("n", avisoId)
        .query(Integer.class)
        .single();
  }

  /**
   * Si esa misma ubicación (lugar y hora de la toma) ya está guardada en el aviso: un reintento del
   * celular, que no se guarda otra vez (hallazgo 157).
   */
  public boolean yaTieneUbicacion(long avisoId, double latitud, double longitud, Instant horaToma) {
    return jdbc.sql(
            """
            SELECT EXISTS (SELECT 1 FROM emergencia_ubicacion
                            WHERE novedad_id = :n AND hora_toma = :ht
                              AND latitud = :la AND longitud = :lo)
            """)
        .param("n", avisoId)
        .param("ht", utc(horaToma))
        .param("la", BigDecimal.valueOf(latitud).setScale(6, RoundingMode.HALF_UP))
        .param("lo", BigDecimal.valueOf(longitud).setScale(6, RoundingMode.HALF_UP))
        .query(Boolean.class)
        .single();
  }

  /** Guarda tal como llegó la ubicación que el celular envió con la emergencia (regla 2). */
  public void guardarUbicacion(
      long avisoId,
      double latitud,
      double longitud,
      double precisionM,
      Instant horaToma,
      String proveedor,
      boolean simulada,
      boolean enTurno,
      Instant ahora) {
    jdbc.sql(
            """
            INSERT INTO emergencia_ubicacion (novedad_id, latitud, longitud, precision_m, hora_toma,
                                              hora_recepcion, proveedor, simulada, en_turno)
            VALUES (:n, :la, :lo, :p, :ht, :hr, :pr, :s, :t)
            """)
        .param("n", avisoId)
        .param("la", BigDecimal.valueOf(latitud).setScale(6, RoundingMode.HALF_UP))
        .param("lo", BigDecimal.valueOf(longitud).setScale(6, RoundingMode.HALF_UP))
        .param("p", BigDecimal.valueOf(precisionM).setScale(1, RoundingMode.HALF_UP))
        .param("ht", utc(horaToma))
        .param("hr", utc(ahora))
        .param("pr", proveedor, Types.VARCHAR)
        .param("s", simulada)
        .param("t", enTurno)
        .update();
  }

  /** La emergencia sin atender del agente o, si no tiene, la última atendida desde esa hora. */
  public Optional<DelAgente> ultimaDelAgente(long agenteId, Instant desde) {
    return jdbc.sql(
            """
            SELECT al.inicio, al.silenciada_en, al.nota FROM alerta al
             WHERE al.tipo = 'EMERGENCIA' AND al.agente_id = :a
               AND (al.fin IS NULL OR al.inicio >= :d)
             ORDER BY (al.fin IS NULL) DESC, al.inicio DESC, al.id DESC
             LIMIT 1
            """)
        .param("a", agenteId)
        .param("d", utc(desde))
        .query(
            (rs, n) ->
                new DelAgente(
                    instante(rs.getTimestamp("inicio")),
                    instante(rs.getTimestamp("silenciada_en")),
                    rs.getString("nota")))
        .optional();
  }
}
