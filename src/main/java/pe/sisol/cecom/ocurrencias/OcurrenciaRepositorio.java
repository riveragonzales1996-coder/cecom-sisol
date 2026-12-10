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

  // ------------------------------------------------------------------ desde la app (F2.4)

  /** Una foto que llegó sola y espera a su ocurrencia (hallazgo 47). */
  public record Subida(int orden, Fotos.Imagen imagen) {}

  /** Una ocurrencia reciente del agente, tal como la ve en su celular (D205). */
  public record DelAgente(
      UUID uuid, Instant recibida, String texto, int fotos, Instant atendida, String respuesta) {}

  /** Si ya existe una ocurrencia con ese número (la app la envió antes). */
  /** Cuántas ocurrencias de un agente llegaron desde esa hora (en la base, tipo NOVEDAD). */
  public int ocurrenciasDesde(long agenteId, Instant desde) {
    return jdbc.sql(
            "SELECT count(*) FROM novedad WHERE agente_id = :a AND tipo = 'NOVEDAD'"
                + " AND hora_recepcion >= :d")
        .param("a", agenteId)
        .param("d", utc(desde))
        .query(Integer.class)
        .single();
  }

  public boolean existe(UUID uuid) {
    return jdbc.sql("SELECT EXISTS (SELECT 1 FROM novedad WHERE uuid = :u)")
        .param("u", uuid)
        .query(Boolean.class)
        .single();
  }

  /**
   * Guarda una foto subida para la ocurrencia [uuid] del agente; si es un reintento, la reemplaza.
   * false si ese número y orden son de otro agente.
   */
  public boolean guardarSubida(
      long agenteId, UUID uuid, int orden, Fotos.Imagen foto, Instant ahora) {
    byte[] jpeg = foto.jpeg();
    return jdbc.sql(
                """
                INSERT INTO ocurrencia_foto_subida (agente_id, uuid, orden, imagen, bytes, ancho,
                                                    alto, subida_en)
                VALUES (:a, :u, :o, :i, :b, :w, :h, :t)
                ON CONFLICT (uuid, orden) DO UPDATE
                   SET imagen = EXCLUDED.imagen, bytes = EXCLUDED.bytes, ancho = EXCLUDED.ancho,
                       alto = EXCLUDED.alto, subida_en = EXCLUDED.subida_en
                 WHERE ocurrencia_foto_subida.agente_id = EXCLUDED.agente_id
                """)
            .param("a", agenteId)
            .param("u", uuid)
            .param("o", orden)
            .param("i", jpeg)
            .param("b", jpeg.length)
            .param("w", foto.ancho())
            .param("h", foto.alto())
            .param("t", utc(ahora))
            .update()
        == 1;
  }

  /** Cuántas fotos de OTRAS ocurrencias tiene esperando ese agente. */
  public int subidasEsperando(long agenteId, UUID excepto) {
    return jdbc.sql(
            "SELECT count(*) FROM ocurrencia_foto_subida WHERE agente_id = :a AND uuid <> :u")
        .param("a", agenteId)
        .param("u", excepto)
        .query(Integer.class)
        .single();
  }

  /** Las fotos que subió ese agente para esa ocurrencia, en orden. */
  public List<Subida> subidas(long agenteId, UUID uuid) {
    return jdbc.sql(
            """
            SELECT orden, imagen, ancho, alto FROM ocurrencia_foto_subida
             WHERE agente_id = :a AND uuid = :u ORDER BY orden
            """)
        .param("a", agenteId)
        .param("u", uuid)
        .query(
            (rs, n) ->
                new Subida(
                    rs.getInt("orden"),
                    new Fotos.Imagen(rs.getBytes("imagen"), rs.getInt("ancho"), rs.getInt("alto"))))
        .list();
  }

  /** Quita las fotos que esperaban a esa ocurrencia (ya se juntaron). */
  public int borrarSubidas(long agenteId, UUID uuid) {
    return jdbc.sql("DELETE FROM ocurrencia_foto_subida WHERE agente_id = :a AND uuid = :u")
        .param("a", agenteId)
        .param("u", uuid)
        .update();
  }

  /** Quita las fotos que nadie juntó a tiempo. */
  public int borrarSubidasAnterioresA(Instant limite) {
    return jdbc.sql("DELETE FROM ocurrencia_foto_subida WHERE subida_en < :l")
        .param("l", utc(limite))
        .update();
  }

  /** Las ocurrencias del agente desde esa hora, la más nueva primero, con su respuesta. */
  public List<DelAgente> delAgente(long agenteId, Instant desde, int maximo) {
    return jdbc.sql(
            """
            SELECT n.uuid, n.hora_recepcion, n.texto,
                   (SELECT count(*) FROM ocurrencia_foto f WHERE f.novedad_id = n.id) AS fotos,
                   t.atendida_en, t.respuesta
              FROM novedad n
              LEFT JOIN ocurrencia_atencion t ON t.novedad_id = n.id
             WHERE n.agente_id = :a AND n.tipo = 'NOVEDAD' AND n.hora_recepcion >= :d
             ORDER BY n.hora_recepcion DESC, n.id DESC
             LIMIT :m
            """)
        .param("a", agenteId)
        .param("d", utc(desde))
        .param("m", maximo)
        .query(
            (rs, n) ->
                new DelAgente(
                    rs.getObject("uuid", UUID.class),
                    instante(rs.getTimestamp("hora_recepcion")),
                    rs.getString("texto"),
                    rs.getInt("fotos"),
                    instante(rs.getTimestamp("atendida_en")),
                    rs.getString("respuesta")))
        .list();
  }
}
