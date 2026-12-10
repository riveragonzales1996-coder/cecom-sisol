package pe.sisol.cecom.emergencia;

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
      String nota) {}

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
             z.codigo AS zona, al.detalle, al.inicio, al.silenciada_en, u.nombre AS por, al.nota
        FROM alerta al
        JOIN agente ag ON ag.id = al.agente_id
        LEFT JOIN sede s ON s.id = al.sede_id
        LEFT JOIN zona z ON z.id = al.zona_id
        LEFT JOIN usuario u ON u.id = al.silenciada_por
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
        rs.getString("nota"));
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
}
