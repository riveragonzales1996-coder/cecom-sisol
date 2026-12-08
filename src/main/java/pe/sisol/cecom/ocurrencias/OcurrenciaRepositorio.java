package pe.sisol.cecom.ocurrencias;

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

/** Consultas de las ocurrencias con foto (F1.8). */
@Repository
public class OcurrenciaRepositorio {

  public record Fila(
      long id,
      String agente,
      Short sedeId,
      String sede,
      String zona,
      String texto,
      Instant hora,
      int fotos,
      int fotosVigentes,
      Instant atendidaEn,
      String atendidaPor,
      String respuesta) {}

  /** Una foto guardada (la imagen puede estar vacía si ya cumplió su tiempo). */
  public record Foto(long id, int orden, byte[] jpeg) {
    public Foto {
      jpeg = jpeg == null ? null : jpeg.clone();
    }

    @Override
    public byte[] jpeg() {
      return jpeg == null ? null : jpeg.clone();
    }
  }

  private final JdbcClient jdbc;

  public OcurrenciaRepositorio(JdbcClient jdbc) {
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

  /** Guarda el texto tal como llegó. Vacío si era un reintento repetido. */
  public Optional<Long> guardar(
      UUID uuid,
      long agenteId,
      Short sedeId,
      String texto,
      Instant horaCelular,
      Instant horaRecepcion) {
    return jdbc.sql(
            """
            INSERT INTO novedad (uuid, agente_id, sede_id, tipo, texto, hora_celular,
                                 hora_recepcion)
            VALUES (:u, :a, :s, 'NOVEDAD', :t, :hc, :hr)
            ON CONFLICT (uuid) DO NOTHING
            RETURNING id
            """)
        .param("u", uuid)
        .param("a", agenteId)
        .param("s", sedeId, Types.SMALLINT)
        .param("t", texto)
        .param("hc", utc(horaCelular))
        .param("hr", utc(horaRecepcion))
        .query(Long.class)
        .optional();
  }

  public void guardarFoto(long novedadId, int orden, Fotos.Imagen foto, Instant ahora) {
    byte[] jpeg = foto.jpeg();
    jdbc.sql(
            """
            INSERT INTO ocurrencia_foto (novedad_id, orden, imagen, bytes, ancho, alto, creado_en)
            VALUES (:n, :o, :i, :b, :w, :h, :c)
            """)
        .param("n", novedadId)
        .param("o", orden)
        .param("i", jpeg)
        .param("b", jpeg.length)
        .param("w", foto.ancho())
        .param("h", foto.alto())
        .param("c", utc(ahora))
        .update();
  }

  private static final String SELECCION =
      """
      SELECT n.id, ag.apellidos || ', ' || ag.nombres AS agente, n.sede_id,
             CASE WHEN s.id IS NULL THEN 'Sin sede asignada en este momento'
                  ELSE s.codigo || ' · ' || s.nombre END AS sede,
             z.codigo AS zona, n.texto, n.hora_recepcion,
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
       WHERE n.tipo = 'NOVEDAD'
      """;

  private static Fila leer(ResultSet rs, int n) throws SQLException {
    short sede = rs.getShort("sede_id");
    Short sedeId = rs.wasNull() ? null : sede;
    return new Fila(
        rs.getLong("id"),
        rs.getString("agente"),
        sedeId,
        rs.getString("sede"),
        rs.getString("zona"),
        rs.getString("texto"),
        instante(rs.getTimestamp("hora_recepcion")),
        rs.getInt("fotos"),
        rs.getInt("vigentes"),
        instante(rs.getTimestamp("atendida_en")),
        rs.getString("por"),
        rs.getString("respuesta"));
  }

  /** Las que nadie ha atendido (todas) y las atendidas desde esa hora. */
  public List<Fila> recientes(Instant desde) {
    return jdbc.sql(
            SELECCION
                + " AND (t.novedad_id IS NULL OR n.hora_recepcion >= :d)"
                + " ORDER BY (t.novedad_id IS NOT NULL), n.hora_recepcion DESC, n.id DESC"
                + " LIMIT 200")
        .param("d", utc(desde))
        .query(OcurrenciaRepositorio::leer)
        .list();
  }

  public Optional<Fila> ocurrencia(long id) {
    return jdbc.sql(SELECCION + " AND n.id = :id")
        .param("id", id)
        .query(OcurrenciaRepositorio::leer)
        .optional();
  }

  public List<Foto> fotos(long novedadId) {
    return jdbc.sql(
            "SELECT id, orden, imagen FROM ocurrencia_foto WHERE novedad_id = :n ORDER BY orden")
        .param("n", novedadId)
        .query((rs, n) -> new Foto(rs.getLong("id"), rs.getInt("orden"), rs.getBytes("imagen")))
        .list();
  }

  /** Anota la respuesta. Devuelve 0 si otra persona ya la había atendido. */
  public int atender(long novedadId, long usuarioId, String respuesta, Instant ahora) {
    return jdbc.sql(
            """
            INSERT INTO ocurrencia_atencion (novedad_id, atendida_por, atendida_en, respuesta)
            VALUES (:n, :u, :h, :r)
            ON CONFLICT (novedad_id) DO NOTHING
            """)
        .param("n", novedadId)
        .param("u", usuarioId)
        .param("h", utc(ahora))
        .param("r", respuesta)
        .update();
  }

  public int sinAtender() {
    return jdbc.sql(
            """
            SELECT count(*) FROM novedad n
             WHERE n.tipo = 'NOVEDAD'
               AND NOT EXISTS (SELECT 1 FROM ocurrencia_atencion t WHERE t.novedad_id = n.id)
            """)
        .query(Integer.class)
        .single();
  }

  /** Vacía la imagen de las fotos que ya cumplieron su tiempo. La base vuelve a comprobarlo. */
  public int vaciarFotosAnterioresA(Instant limite, Instant ahora) {
    return jdbc.sql(
            """
            UPDATE ocurrencia_foto SET imagen = NULL, borrada_en = :h
             WHERE imagen IS NOT NULL AND creado_en < :l
            """)
        .param("h", utc(ahora))
        .param("l", utc(limite))
        .update();
  }
}
