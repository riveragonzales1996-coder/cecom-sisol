package pe.sisol.cecom.mapa;

import java.math.BigDecimal;
import java.sql.Types;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Sedes y su historial de geocerca. Siempre con parámetros: nunca se arma SQL con texto. */
@Repository
public class GeocercaRepositorio {

  /** Una sede con su geocerca actual y la original (la de la importación). */
  public record Sede(
      short id,
      String codigo,
      String nombre,
      short zonaId,
      String zona,
      BigDecimal latitud,
      BigDecimal longitud,
      int radioM,
      BigDecimal latitudOriginal,
      BigDecimal longitudOriginal,
      int radioOriginal,
      boolean verificadoEnCampo,
      int version) {}

  /** Un cambio del historial (solo se agregan, nunca se editan ni se borran). */
  public record Cambio(
      long id,
      String tipo,
      String hora,
      String usuario,
      BigDecimal latitudAntes,
      BigDecimal longitudAntes,
      int radioAntes,
      BigDecimal latitudNueva,
      BigDecimal longitudNueva,
      int radioNuevo,
      String motivo,
      Long restauraA) {}

  private static final String CAMPOS_SEDE =
      """
      SELECT s.id, s.codigo, s.nombre, s.zona_id, z.codigo AS zona, s.latitud, s.longitud,
             s.radio_m, s.latitud_original, s.longitud_original, s.radio_original,
             s.verificado_en_campo, s.version
        FROM sede s JOIN zona z ON z.id = s.zona_id
      """;

  private final JdbcClient jdbc;

  public GeocercaRepositorio(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  private static Sede leerSede(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
    return new Sede(
        rs.getShort("id"),
        rs.getString("codigo"),
        rs.getString("nombre"),
        rs.getShort("zona_id"),
        rs.getString("zona"),
        rs.getBigDecimal("latitud"),
        rs.getBigDecimal("longitud"),
        rs.getInt("radio_m"),
        rs.getBigDecimal("latitud_original"),
        rs.getBigDecimal("longitud_original"),
        rs.getInt("radio_original"),
        rs.getBoolean("verificado_en_campo"),
        rs.getInt("version"));
  }

  /** Sedes activas (de una zona, si zona no es null), por código. */
  public List<Sede> sedes(Short zona) {
    return jdbc.sql(
            CAMPOS_SEDE
                + " WHERE s.activa AND (CAST(:z AS smallint) IS NULL OR s.zona_id = CAST(:z AS"
                + " smallint)) ORDER BY s.codigo")
        .param("z", zona, Types.SMALLINT)
        .query(GeocercaRepositorio::leerSede)
        .list();
  }

  public Optional<Sede> sede(short id) {
    return jdbc.sql(CAMPOS_SEDE + " WHERE s.id = :id AND s.activa")
        .param("id", id)
        .query(GeocercaRepositorio::leerSede)
        .optional();
  }

  /** La sede bloqueada hasta el fin de la operación: dos personas no la cambian a la vez. */
  public Optional<Sede> sedeParaCambiar(short id) {
    return jdbc.sql(CAMPOS_SEDE + " WHERE s.id = :id AND s.activa FOR UPDATE OF s")
        .param("id", id)
        .query(GeocercaRepositorio::leerSede)
        .optional();
  }

  private static final String CAMPOS_CAMBIO =
      """
      SELECT h.id, h.tipo,
             to_char(h.hora AT TIME ZONE 'America/Lima', 'DD/MM/YYYY HH24:MI') AS hora,
             u.usuario, h.latitud_antes, h.longitud_antes, h.radio_antes, h.latitud_nueva,
             h.longitud_nueva, h.radio_nuevo, h.motivo, h.restaura_a
        FROM sede_geocerca_historial h JOIN usuario u ON u.id = h.usuario_id
      """;

  private static Cambio leerCambio(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
    long restaura = rs.getLong("restaura_a");
    Long restauraA = rs.wasNull() ? null : restaura;
    return new Cambio(
        rs.getLong("id"),
        rs.getString("tipo"),
        rs.getString("hora"),
        rs.getString("usuario"),
        rs.getBigDecimal("latitud_antes"),
        rs.getBigDecimal("longitud_antes"),
        rs.getInt("radio_antes"),
        rs.getBigDecimal("latitud_nueva"),
        rs.getBigDecimal("longitud_nueva"),
        rs.getInt("radio_nuevo"),
        rs.getString("motivo"),
        restauraA);
  }

  /** Los últimos cambios de la sede, del más reciente al más antiguo. */
  public List<Cambio> historial(short sedeId, int limite) {
    return jdbc.sql(CAMPOS_CAMBIO + " WHERE h.sede_id = :s ORDER BY h.id DESC LIMIT :n")
        .param("s", sedeId)
        .param("n", limite)
        .query(GeocercaRepositorio::leerCambio)
        .list();
  }

  /** Un cambio del historial, solo si es de esa sede. */
  public Optional<Cambio> cambio(long id, short sedeId) {
    return jdbc.sql(CAMPOS_CAMBIO + " WHERE h.id = :id AND h.sede_id = :s")
        .param("id", id)
        .param("s", sedeId)
        .query(GeocercaRepositorio::leerCambio)
        .optional();
  }

  /** Primero el historial (parte de lo que la sede tiene ahora) y luego el cambio en la sede. */
  public void registrar(
      Sede antes,
      BigDecimal latitud,
      BigDecimal longitud,
      int radio,
      String tipo,
      long usuarioId,
      String motivo,
      Long restauraA) {
    jdbc.sql(
            """
            INSERT INTO sede_geocerca_historial (sede_id, latitud_antes, longitud_antes,
                   radio_antes, latitud_nueva, longitud_nueva, radio_nuevo, tipo, usuario_id,
                   motivo, restaura_a)
            VALUES (:s, :la, :lo, :ra, :ln, :lon, :rn, :t, :u, :m, :r)
            """)
        .param("s", antes.id())
        .param("la", antes.latitud())
        .param("lo", antes.longitud())
        .param("ra", antes.radioM())
        .param("ln", latitud)
        .param("lon", longitud)
        .param("rn", radio)
        .param("t", tipo)
        .param("u", usuarioId)
        .param("m", motivo)
        .param("r", restauraA, Types.BIGINT)
        .update();
  }

  /** Cambia el punto y el radio solo si nadie lo cambió desde que se leyó (versión). */
  public int cambiarGeocerca(
      short sedeId, BigDecimal latitud, BigDecimal longitud, int radio, int version) {
    return jdbc.sql(
            """
            UPDATE sede SET latitud = :la, longitud = :lo, radio_m = :r, version = version + 1
             WHERE id = :id AND version = :v
            """)
        .param("la", latitud)
        .param("lo", longitud)
        .param("r", radio)
        .param("id", sedeId)
        .param("v", version)
        .update();
  }
}
