package pe.sisol.cecom.fuerazona;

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

/**
 * Alertas «salió de su puesto» (D227, tipo FUERA_GEOCERCA de la tabla alerta) y «ubicación
 * simulada» (D247, tipo UBICACION_SIMULADA): se ven y se atienden en el mismo panel.
 */
@Repository
public class FueraDeZonaRepositorio {

  static final String TIPO = "FUERA_GEOCERCA";
  static final String TIPO_SIMULADA = "UBICACION_SIMULADA";

  /** Los dos tipos de este panel. */
  private static final String DE_ESTE_PANEL = "('FUERA_GEOCERCA', 'UBICACION_SIMULADA')";

  /** Una alerta tal como la muestra la consola. */
  public record AlertaFila(
      long id,
      String tipo,
      long agenteId,
      String agente,
      Short sedeId,
      String sede,
      String zona,
      Instant inicio,
      Instant fin,
      Instant regresoEn,
      String detalle,
      Instant atendidaEn,
      String atendidaPor,
      String nota) {}

  /** Dónde estuvo el agente dentro de su geocerca por última vez. */
  public record EnPuesto(short sedeId, Instant hora) {}

  private final JdbcClient jdbc;

  public FueraDeZonaRepositorio(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  private static OffsetDateTime utc(Instant i) {
    return OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
  }

  private static Instant instante(Timestamp t) {
    return t == null ? null : t.toInstant();
  }

  // ------------------------------------------------------------------ estado del agente

  public Optional<EnPuesto> enPuesto(long agenteId) {
    return jdbc.sql(
            """
            SELECT en_puesto_sede_id, en_puesto_en FROM estado_agente_actual
             WHERE agente_id = :a AND en_puesto_sede_id IS NOT NULL
            """)
        .param("a", agenteId)
        .query(
            (rs, n) -> new EnPuesto(rs.getShort("en_puesto_sede_id"), instante(rs.getTimestamp(2))))
        .optional();
  }

  /** Anota que el agente estuvo dentro de la geocerca de esa sede (nunca retrocede la hora). */
  public void anotarEnPuesto(long agenteId, short sedeId, Instant hora) {
    jdbc.sql(
            """
            UPDATE estado_agente_actual SET en_puesto_sede_id = :s, en_puesto_en = :h
             WHERE agente_id = :a AND (en_puesto_en IS NULL OR en_puesto_en <= :h)
            """)
        .param("a", agenteId)
        .param("s", sedeId)
        .param("h", utc(hora))
        .update();
  }

  /**
   * D228: el agente está fuera de la geocerca (al menos una lectura confiable fuera, seguida)
   * después de haber estado dentro de ESA sede desde esa hora.
   */
  public boolean fueraTrasEstarEnPuesto(long agenteId, short sedeId, Instant desde) {
    return jdbc.sql(
                """
            SELECT count(*) FROM estado_agente_actual
             WHERE agente_id = :a AND lecturas_fuera_consecutivas >= 1
               AND en_puesto_sede_id = :s AND en_puesto_en >= :d
            """)
            .param("a", agenteId)
            .param("s", sedeId)
            .param("d", utc(desde))
            .query(Integer.class)
            .single()
        > 0;
  }

  // ------------------------------------------------------------------ alertas

  /** Número de la alerta del agente que sigue abierta (no volvió) en ese turno, si hay. */
  public Optional<Long> abierta(long agenteId, LocalDate fecha, String turno) {
    return jdbc.sql(
            """
            SELECT id FROM alerta
             WHERE tipo = 'FUERA_GEOCERCA' AND agente_id = :a AND regreso_en IS NULL
               AND fecha_operativa = :f AND turno = :t
             ORDER BY id DESC LIMIT 1
            """)
        .param("a", agenteId)
        .param("f", fecha)
        .param("t", turno)
        .query(Long.class)
        .optional();
  }

  /** Crea la alerta. La clave lleva la lectura que la disparó: un reintento no la duplica. */
  public Optional<Long> abrir(
      String tipo,
      long agenteId,
      short sedeId,
      short zonaId,
      LocalDate fecha,
      String turno,
      Instant inicio,
      long lecturaId,
      String detalle) {
    return jdbc.sql(
            """
            INSERT INTO alerta (tipo, clave_unica, sede_id, zona_id, agente_id, fecha_operativa,
                                turno, inicio, detalle)
            VALUES (:tipo, :c, :s, :z, :a, :f, :t, :i, :d)
            ON CONFLICT (clave_unica) DO NOTHING RETURNING id
            """)
        .param("tipo", tipo)
        .param("c", tipo + ":" + lecturaId)
        .param("s", sedeId)
        .param("z", zonaId)
        .param("a", agenteId)
        .param("f", fecha)
        .param("t", turno)
        .param("i", utc(inicio))
        .param("d", detalle, Types.VARCHAR)
        .query(Long.class)
        .optional();
  }

  /**
   * El agente volvió: se anota la hora. Si nadie la había atendido, se cierra sola (ya no hace
   * falta llamar). Devuelve cuántas cambiaron.
   */
  public int anotarRegreso(long agenteId, LocalDate fecha, String turno, Instant hora) {
    return jdbc.sql(
            """
            UPDATE alerta SET regreso_en = :h,
                   fin = CASE WHEN silenciada_por IS NULL THEN :h ELSE fin END
             WHERE tipo = 'FUERA_GEOCERCA' AND agente_id = :a AND regreso_en IS NULL
               AND fecha_operativa = :f AND turno = :t
            """)
        .param("a", agenteId)
        .param("f", fecha)
        .param("t", turno)
        .param("h", utc(hora))
        .update();
  }

  /**
   * D247: ¿el agente ya tiene una alerta de ubicación simulada que cubre este momento? Una sin
   * atender (de cualquier turno), o una atendida después de esa hora (el plazo para que la quite).
   */
  public boolean simuladaVigente(long agenteId, Instant atendidaDesde) {
    return jdbc.sql(
            """
            SELECT EXISTS (SELECT 1 FROM alerta
                            WHERE tipo = 'UBICACION_SIMULADA' AND agente_id = :a
                              AND (fin IS NULL OR silenciada_en > :d))
            """)
        .param("a", agenteId)
        .param("d", utc(atendidaDesde))
        .query(Boolean.class)
        .single();
  }

  private static final String SELECCION =
      """
      SELECT al.id, al.tipo, al.agente_id, ag.apellidos || ', ' || ag.nombres AS agente, al.sede_id,
             s.codigo || ' · ' || s.nombre AS sede, z.codigo AS zona, al.inicio, al.fin,
             al.regreso_en, al.detalle, al.silenciada_en, u.nombre AS por, al.nota
        FROM alerta al
        JOIN agente ag ON ag.id = al.agente_id
        LEFT JOIN sede s ON s.id = al.sede_id
        LEFT JOIN zona z ON z.id = al.zona_id
        LEFT JOIN usuario u ON u.id = al.silenciada_por
      """;

  private static Short corto(ResultSet rs, String columna) throws SQLException {
    short v = rs.getShort(columna);
    return rs.wasNull() ? null : v;
  }

  private static AlertaFila leer(ResultSet rs, int n) throws SQLException {
    return new AlertaFila(
        rs.getLong("id"),
        rs.getString("tipo"),
        rs.getLong("agente_id"),
        rs.getString("agente"),
        corto(rs, "sede_id"),
        rs.getString("sede"),
        rs.getString("zona"),
        instante(rs.getTimestamp("inicio")),
        instante(rs.getTimestamp("fin")),
        instante(rs.getTimestamp("regreso_en")),
        rs.getString("detalle"),
        instante(rs.getTimestamp("silenciada_en")),
        rs.getString("por"),
        rs.getString("nota"));
  }

  /**
   * Las del turno y, además, las de ubicación simulada que nadie atendió, sean del turno que sean
   * (D247: esas no se cierran solas).
   */
  public List<AlertaFila> alertas(LocalDate fecha, String turno) {
    return jdbc.sql(
            SELECCION
                + " WHERE al.tipo IN "
                + DE_ESTE_PANEL
                + " AND ((al.fecha_operativa = :f AND al.turno = :t)"
                + " OR (al.tipo = 'UBICACION_SIMULADA' AND al.fin IS NULL))"
                + " ORDER BY (al.fin IS NOT NULL), al.inicio DESC, al.id DESC")
        .param("f", fecha)
        .param("t", turno)
        .query(FueraDeZonaRepositorio::leer)
        .list();
  }

  public Optional<AlertaFila> alerta(long id) {
    return jdbc.sql(SELECCION + " WHERE al.tipo IN " + DE_ESTE_PANEL + " AND al.id = :id")
        .param("id", id)
        .query(FueraDeZonaRepositorio::leer)
        .optional();
  }

  /** Marca la alerta como atendida. Devuelve 0 si ya no estaba activa. */
  public int atender(long id, long usuarioId, String nota, Instant ahora) {
    return jdbc.sql(
            """
            UPDATE alerta SET silenciada_por = :u, silenciada_en = :h, fin = :h, nota = :n
             WHERE id = :id AND tipo IN ('FUERA_GEOCERCA', 'UBICACION_SIMULADA')
               AND silenciada_por IS NULL AND fin IS NULL
            """)
        .param("u", usuarioId)
        .param("h", utc(ahora))
        .param("n", nota)
        .param("id", id)
        .update();
  }

  public int sinAtender() {
    return jdbc.sql(
            "SELECT count(*) FROM alerta WHERE tipo IN "
                + DE_ESTE_PANEL
                + " AND silenciada_por IS NULL AND fin IS NULL")
        .query(Integer.class)
        .single();
  }

  /**
   * Al terminar el turno, las de «salió de su puesto» que nadie atendió dejan de estar activas (las
   * del turno siguiente empiezan de cero). Quedan en la lista de su turno. Las de ubicación
   * simulada no se cierran así (D247): siguen hasta que alguien las atienda.
   */
  public int cerrarDeOtrosTurnos(LocalDate fecha, String turno, Instant ahora) {
    return jdbc.sql(
            """
            UPDATE alerta SET fin = :h
             WHERE tipo = 'FUERA_GEOCERCA' AND fin IS NULL
               AND NOT (fecha_operativa = :f AND turno = :t)
            """)
        .param("h", utc(ahora))
        .param("f", fecha)
        .param("t", turno)
        .update();
  }

  public short zonaDeSede(short sedeId) {
    return jdbc.sql("SELECT zona_id FROM sede WHERE id = :s")
        .param("s", sedeId)
        .query(Short.class)
        .single();
  }

  public String codigoSede(short sedeId) {
    return jdbc.sql("SELECT codigo || ' · ' || nombre FROM sede WHERE id = :s")
        .param("s", sedeId)
        .query(String.class)
        .single();
  }

  /** Lecturas confiables seguidas fuera antes de alertar (Configuración). */
  public int lecturasParaAlertar() {
    return jdbc.sql("SELECT valor FROM configuracion WHERE clave = 'gps.lecturas_fuera_alerta'")
        .query(String.class)
        .optional()
        .map(Integer::valueOf)
        .orElse(2);
  }
}
