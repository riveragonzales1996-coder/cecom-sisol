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

  /** Un pin adicional de geocerca de una sede (otra puerta, otro acceso). */
  public record Pin(
      long id,
      short sedeId,
      String nombre,
      BigDecimal latitud,
      BigDecimal longitud,
      int radioM,
      String creadoPor,
      String creadoHora) {}

  /** Una sede dada de baja (no se borra: conserva su historia y se puede reactivar). */
  public record SedeDeBaja(
      short id,
      String codigo,
      String nombre,
      String zona,
      String bajaHora,
      String bajaPor,
      String bajaMotivo) {}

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

  /** La sede aunque esté de baja, bloqueada (para darla de baja o reactivarla). */
  public Optional<Sede> sedeCualquiera(short id) {
    return jdbc.sql(CAMPOS_SEDE + " WHERE s.id = :id FOR UPDATE OF s")
        .param("id", id)
        .query(GeocercaRepositorio::leerSede)
        .optional();
  }

  public boolean estaActiva(short id) {
    return jdbc.sql("SELECT activa FROM sede WHERE id = :id")
        .param("id", id)
        .query(Boolean.class)
        .optional()
        .orElse(false);
  }

  // ------------------------------------------------------------------ alta y baja de sedes

  public Optional<Short> zonaId(String codigo) {
    return jdbc.sql("SELECT id FROM zona WHERE codigo = :c")
        .param("c", codigo)
        .query(Short.class)
        .optional();
  }

  public boolean nombreEnUso(String nombre) {
    return jdbc.sql("SELECT EXISTS (SELECT 1 FROM sede WHERE activa AND upper(nombre) = upper(:n))")
        .param("n", nombre)
        .query(Boolean.class)
        .single();
  }

  /** Código que sigue al mayor existente: S33, S34… (hasta S999). */
  public String siguienteCodigo() {
    int n =
        jdbc.sql("SELECT coalesce(max(CAST(substr(codigo, 2) AS integer)), 0) + 1 FROM sede")
            .query(Integer.class)
            .single();
    return String.format(java.util.Locale.ROOT, "S%02d", n);
  }

  public short crearSede(
      String codigo,
      String nombre,
      short zonaId,
      String direccion,
      BigDecimal latitud,
      BigDecimal longitud,
      int radio,
      long usuarioId) {
    return jdbc.sql(
            """
            INSERT INTO sede (codigo, nombre, zona_id, direccion, latitud, longitud, radio_m,
                   latitud_original, longitud_original, radio_original, creado_por)
            VALUES (:c, :n, :z, :d, :la, :lo, :r, :la, :lo, :r, :u) RETURNING id
            """)
        .param("c", codigo)
        .param("n", nombre)
        .param("z", zonaId)
        .param("d", direccion, Types.VARCHAR)
        .param("la", latitud)
        .param("lo", longitud)
        .param("r", radio)
        .param("u", usuarioId)
        .query(Short.class)
        .single();
  }

  /** ¿Tiene agentes programados en un turno en curso o por empezar (a 10 minutos o menos)? */
  public boolean tienePuestosVigentes(short sedeId) {
    return jdbc.sql(
            """
            SELECT EXISTS (SELECT 1 FROM asignacion a
                            WHERE (a.sede_id = :s OR a.sede_despacho_id = :s)
                              AND a.estado <> 'CANCELADA' AND a.fin > now()
                              AND a.inicio <= now() + interval '10 minutes')
            """)
        .param("s", sedeId)
        .query(Boolean.class)
        .single();
  }

  /** Sedes con agentes programados en un turno en curso o por empezar. */
  public java.util.Set<Short> sedesConPuestosVigentes() {
    return new java.util.HashSet<>(
        jdbc.sql(
                """
                SELECT a.sede_id FROM asignacion a
                 WHERE a.sede_id IS NOT NULL AND a.estado <> 'CANCELADA' AND a.fin > now()
                   AND a.inicio <= now() + interval '10 minutes'
                UNION
                SELECT a.sede_despacho_id FROM asignacion a
                 WHERE a.sede_despacho_id IS NOT NULL AND a.estado <> 'CANCELADA' AND a.fin > now()
                   AND a.inicio <= now() + interval '10 minutes'
                """)
            .query(Short.class)
            .list());
  }

  /** Cuántos turnos futuros (que aún no empiezan) tiene programados cada sede. */
  public java.util.Map<Short, Integer> turnosFuturosPorSede() {
    java.util.Map<Short, Integer> r = new java.util.HashMap<>();
    jdbc.sql(
            """
            SELECT a.sede_id, count(*) AS n FROM asignacion a
             WHERE a.sede_id IS NOT NULL AND a.estado <> 'CANCELADA'
               AND a.inicio > now() + interval '10 minutes'
             GROUP BY a.sede_id
            """)
        .query(
            (rs, n) -> {
              r.put(rs.getShort("sede_id"), rs.getInt("n"));
              return 0;
            })
        .list();
    return r;
  }

  /**
   * Quita de la programación los turnos de la sede que todavía no empiezan (quedan como historia).
   * Devuelve cuántos quitó.
   */
  public int quitarTurnosFuturos(short sedeId, long usuarioId) {
    return jdbc.sql(
            """
            UPDATE asignacion SET estado = 'CANCELADA', actualizado_por = :u, version = version + 1
             WHERE sede_id = :s AND estado <> 'CANCELADA'
               AND inicio > now() + interval '10 minutes'
            """)
        .param("u", usuarioId)
        .param("s", sedeId)
        .update();
  }

  public int darDeBaja(short sedeId, long usuarioId, String motivo) {
    return jdbc.sql(
            """
            UPDATE sede SET activa = false, baja_por = :u, baja_motivo = :m, version = version + 1
             WHERE id = :id AND activa
            """)
        .param("u", usuarioId)
        .param("m", motivo)
        .param("id", sedeId)
        .update();
  }

  public int reactivar(short sedeId) {
    return jdbc.sql(
            """
            UPDATE sede SET activa = true, baja_por = NULL, baja_en = NULL, baja_motivo = NULL,
                   version = version + 1
             WHERE id = :id AND NOT activa
            """)
        .param("id", sedeId)
        .update();
  }

  /** Sedes dadas de baja, la más reciente primero. */
  public List<SedeDeBaja> sedesDeBaja() {
    return jdbc.sql(
            """
            SELECT s.id, s.codigo, s.nombre, z.codigo AS zona,
                   to_char(s.baja_en AT TIME ZONE 'America/Lima', 'DD/MM/YYYY HH24:MI') AS hora,
                   u.usuario, s.baja_motivo
              FROM sede s JOIN zona z ON z.id = s.zona_id LEFT JOIN usuario u ON u.id = s.baja_por
             WHERE NOT s.activa ORDER BY s.baja_en DESC
            """)
        .query(
            (rs, n) ->
                new SedeDeBaja(
                    rs.getShort("id"),
                    rs.getString("codigo"),
                    rs.getString("nombre"),
                    rs.getString("zona"),
                    rs.getString("hora"),
                    rs.getString("usuario"),
                    rs.getString("baja_motivo")))
        .list();
  }

  // ------------------------------------------------------------------ pines adicionales

  private static final String CAMPOS_PIN =
      """
      SELECT p.id, p.sede_id, p.nombre, p.latitud, p.longitud, p.radio_m, u.usuario,
             to_char(p.creado_en AT TIME ZONE 'America/Lima', 'DD/MM/YYYY HH24:MI') AS hora
        FROM sede_punto p JOIN usuario u ON u.id = p.creado_por
      """;

  private static Pin leerPin(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
    return new Pin(
        rs.getLong("id"),
        rs.getShort("sede_id"),
        rs.getString("nombre"),
        rs.getBigDecimal("latitud"),
        rs.getBigDecimal("longitud"),
        rs.getInt("radio_m"),
        rs.getString("usuario"),
        rs.getString("hora"));
  }

  /** Pines adicionales vigentes (de una zona, si zona no es null), por sede y orden de creación. */
  public List<Pin> pines(Short zona) {
    return jdbc.sql(
            CAMPOS_PIN
                + " JOIN sede s ON s.id = p.sede_id WHERE p.activo AND s.activa AND (CAST(:z AS"
                + " smallint) IS NULL OR s.zona_id = CAST(:z AS smallint)) ORDER BY p.sede_id, p.id")
        .param("z", zona, Types.SMALLINT)
        .query(GeocercaRepositorio::leerPin)
        .list();
  }

  public List<Pin> pinesDeSede(short sedeId) {
    return jdbc.sql(CAMPOS_PIN + " WHERE p.activo AND p.sede_id = :s ORDER BY p.id")
        .param("s", sedeId)
        .query(GeocercaRepositorio::leerPin)
        .list();
  }

  public long agregarPin(
      short sedeId,
      String nombre,
      BigDecimal latitud,
      BigDecimal longitud,
      int radio,
      String motivo,
      long usuarioId) {
    return jdbc.sql(
            """
            INSERT INTO sede_punto (sede_id, nombre, latitud, longitud, radio_m, motivo, creado_por)
            VALUES (:s, :n, :la, :lo, :r, :m, :u) RETURNING id
            """)
        .param("s", sedeId)
        .param("n", nombre)
        .param("la", latitud)
        .param("lo", longitud)
        .param("r", radio)
        .param("m", motivo)
        .param("u", usuarioId)
        .query(Long.class)
        .single();
  }

  public int eliminarPin(long pinId, short sedeId, long usuarioId, String motivo) {
    return jdbc.sql(
            """
            UPDATE sede_punto SET activo = false, baja_por = :u, baja_motivo = :m
             WHERE id = :id AND sede_id = :s AND activo
            """)
        .param("u", usuarioId)
        .param("m", motivo)
        .param("id", pinId)
        .param("s", sedeId)
        .update();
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
