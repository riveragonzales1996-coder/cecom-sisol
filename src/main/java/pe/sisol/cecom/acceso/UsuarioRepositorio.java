package pe.sisol.cecom.acceso;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Todas las consultas sobre usuarios. Siempre con parámetros: nunca se arma SQL con texto. */
@Repository
public class UsuarioRepositorio {

  /** Lo que se necesita para decidir un ingreso. Incluye la huella de la clave: no sale de aquí. */
  public record ParaIngresar(
      UsuarioActual usuario,
      String estado,
      String huellaClave,
      boolean bloqueadoAhora,
      boolean temporalVencida) {}

  /** Lo que ve el administrador en la lista. Sin huellas de claves. */
  public record Vista(
      long id,
      String usuario,
      String nombre,
      String rol,
      String zona,
      List<String> otrasZonas,
      String estado,
      boolean debeCambiarClave,
      boolean bloqueadoPorIntentos,
      String ultimoIngreso) {}

  private static final String CAMPOS =
      "u.id, u.usuario, u.nombre, r.codigo AS rol, u.zona_id, z.codigo AS zona, u.estado, "
          + "u.hash_clave, u.debe_cambiar_clave, "
          + "(u.bloqueado_hasta IS NOT NULL AND u.bloqueado_hasta > now()) AS bloqueado_ahora, "
          + "(u.clave_temporal_vence IS NOT NULL AND u.clave_temporal_vence < now()) "
          + "AS temporal_vencida, "
          + "(SELECT string_agg(p.codigo, ',') FROM rol_permiso rp "
          + "JOIN permiso p ON p.id = rp.permiso_id WHERE rp.rol_id = u.rol_id) AS permisos, "
          + "(SELECT string_agg(uz.zona_id::text, ',') FROM usuario_zona uz "
          + "WHERE uz.usuario_id = u.id) AS otras_zonas "
          + "FROM usuario u JOIN rol r ON r.id = u.rol_id LEFT JOIN zona z ON z.id = u.zona_id ";

  private final JdbcClient jdbc;

  public UsuarioRepositorio(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  private static ParaIngresar leer(ResultSet rs) throws SQLException {
    short zonaId = rs.getShort("zona_id");
    Short zona = rs.wasNull() ? null : zonaId;
    String permisos = rs.getString("permisos");
    String otras = rs.getString("otras_zonas");
    Set<Short> otrasZonas =
        otras == null || otras.isEmpty()
            ? Set.of()
            : java.util.Arrays.stream(otras.split(","))
                .map(Short::valueOf)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    UsuarioActual u =
        new UsuarioActual(
            rs.getLong("id"),
            rs.getString("usuario"),
            rs.getString("nombre"),
            rs.getString("rol"),
            zona,
            rs.getString("zona"),
            rs.getBoolean("debe_cambiar_clave"),
            permisos == null || permisos.isEmpty() ? Set.of() : Set.of(permisos.split(",")),
            otrasZonas);
    return new ParaIngresar(
        u,
        rs.getString("estado"),
        rs.getString("hash_clave"),
        rs.getBoolean("bloqueado_ahora"),
        rs.getBoolean("temporal_vencida"));
  }

  /**
   * La persona que intenta ingresar. Deja la fila del usuario reservada hasta que termine la
   * transacción: los intentos de ingreso de una misma persona se comprueban de uno en uno.
   *
   * <p>Auditoría del 13/12 (hallazgo 142): sin esto, varios intentos enviados a la vez leían
   * «todavía no está bloqueado» antes de que el primero anotara su fallo, y se probaban más claves
   * que las que permite el bloqueo (23 en vez de 5 en la prueba). Debe llamarse dentro de una
   * transacción.
   */
  public Optional<ParaIngresar> porUsuarioParaIngresar(String usuario) {
    return jdbc.sql("SELECT " + CAMPOS + "WHERE lower(u.usuario) = :u FOR UPDATE OF u")
        .param("u", usuario)
        .query((rs, n) -> leer(rs))
        .optional();
  }

  public Optional<ParaIngresar> porId(long id) {
    return jdbc.sql("SELECT " + CAMPOS + "WHERE u.id = :id")
        .param("id", id)
        .query((rs, n) -> leer(rs))
        .optional();
  }

  /**
   * Como {@link #porId}, pero deja la fila reservada hasta que termine la transacción (hallazgo
   * 164, como el 142 del ingreso): los cambios de clave de una misma persona se comprueban de uno
   * en uno y no se prueban más claves que las que permite el bloqueo.
   */
  public Optional<ParaIngresar> porIdReservado(long id) {
    return jdbc.sql("SELECT " + CAMPOS + "WHERE u.id = :id FOR UPDATE OF u")
        .param("id", id)
        .query((rs, n) -> leer(rs))
        .optional();
  }

  /** Códigos de las zonas dadas (NORTE, SUR, ESTE, CENTRO), en el orden de la tabla. */
  public List<String> codigosDeZonas(java.util.Collection<Short> ids) {
    if (ids.isEmpty()) {
      return List.of();
    }
    return jdbc.sql("SELECT codigo FROM zona WHERE id IN (:ids) ORDER BY id")
        .param("ids", ids)
        .query(String.class)
        .list();
  }

  /** El usuario solo si sigue ACTIVO. Se consulta en cada petición. */
  public Optional<UsuarioActual> vigente(String usuario) {
    return jdbc.sql("SELECT " + CAMPOS + "WHERE lower(u.usuario) = :u AND u.estado = 'ACTIVO'")
        .param("u", usuario)
        .query((rs, n) -> leer(rs).usuario())
        .optional();
  }

  /** Suma un intento fallido; al llegar al máximo bloquea. Devuelve si quedó bloqueado. */
  public boolean registrarFallo(long id, int maximo, int minutosDeBloqueo) {
    return jdbc.sql(
            "UPDATE usuario SET "
                + "bloqueado_hasta = CASE WHEN intentos_fallidos + 1 >= :max "
                + "THEN now() + make_interval(mins => CAST(:min AS integer)) "
                + "ELSE bloqueado_hasta END, "
                + "intentos_fallidos = CASE WHEN intentos_fallidos + 1 >= :max THEN 0 "
                + "ELSE intentos_fallidos + 1 END, "
                + "actualizado_en = now() WHERE id = :id "
                + "RETURNING (bloqueado_hasta IS NOT NULL AND bloqueado_hasta > now())")
        .param("max", maximo)
        .param("min", minutosDeBloqueo)
        .param("id", id)
        .query(Boolean.class)
        .single();
  }

  public void registrarExito(long id) {
    jdbc.sql(
            "UPDATE usuario SET intentos_fallidos = 0, bloqueado_hasta = NULL, "
                + "actualizado_en = now() WHERE id = :id")
        .param("id", id)
        .update();
  }

  /** Historial de ingresos (solo se agrega). */
  public void historial(Long usuarioId, String intentado, String ip, String navegador, String res) {
    jdbc.sql(
            "INSERT INTO ingreso_historial "
                + "(usuario_id, usuario_intentado, ip, agente_navegador, resultado) "
                + "VALUES (:uid, :intentado, CAST(:ip AS inet), :nav, :res)")
        .param("uid", usuarioId, Types.BIGINT)
        .param("intentado", intentado)
        .param("ip", ip, Types.VARCHAR)
        .param("nav", navegador, Types.VARCHAR)
        .param("res", res)
        .update();
  }

  /** Intentos fallidos desde una misma conexión en los últimos 10 minutos. */
  public long fallosRecientesDe(String ip) {
    return jdbc.sql(
            "SELECT count(*) FROM ingreso_historial WHERE ip = CAST(:ip AS inet) "
                + "AND hora > now() - interval '10 minutes' AND resultado IN "
                + "('CLAVE_INCORRECTA','USUARIO_INEXISTENTE','BLOQUEADO','BAJA','VENCIMIENTO')")
        .param("ip", ip, Types.VARCHAR)
        .query(Long.class)
        .single();
  }

  /** Clave definitiva elegida por la propia persona. */
  public void guardarClavePropia(long id, String huella) {
    jdbc.sql(
            "UPDATE usuario SET hash_clave = :h, debe_cambiar_clave = false, "
                + "clave_temporal_vence = NULL, intentos_fallidos = 0, bloqueado_hasta = NULL, "
                + "actualizado_en = now(), version = version + 1 WHERE id = :id")
        .param("h", huella)
        .param("id", id)
        .update();
  }

  /** Clave temporal puesta por el administrador: obliga a cambiarla y vence. */
  public void guardarClaveTemporal(long id, String huella, int minutos) {
    jdbc.sql(
            "UPDATE usuario SET hash_clave = :h, debe_cambiar_clave = true, "
                + "clave_temporal_vence = now() + make_interval(mins => CAST(:min AS integer)), "
                + "intentos_fallidos = 0, bloqueado_hasta = NULL, actualizado_en = now(), "
                + "version = version + 1 WHERE id = :id")
        .param("h", huella)
        .param("min", minutos)
        .param("id", id)
        .update();
  }

  public long crear(
      String usuario, String nombre, String rol, String zona, String huella, Integer minutos) {
    return jdbc.sql(
            "INSERT INTO usuario "
                + "(usuario, nombre, rol_id, zona_id, hash_clave, debe_cambiar_clave, "
                + "clave_temporal_vence) VALUES (:u, :n, "
                + "(SELECT id FROM rol WHERE codigo = :rol), "
                + "(SELECT id FROM zona WHERE codigo = :zona), :h, true, "
                + "CASE WHEN CAST(:min AS integer) IS NULL THEN NULL "
                + "ELSE now() + make_interval(mins => CAST(:min AS integer)) END) RETURNING id")
        .param("u", usuario)
        .param("n", nombre)
        .param("rol", rol)
        .param("zona", zona, Types.VARCHAR)
        .param("h", huella)
        .param("min", minutos, Types.INTEGER)
        .query(Long.class)
        .single();
  }

  public void cambiarEstado(long id, String estado) {
    jdbc.sql(
            "UPDATE usuario SET estado = :e, intentos_fallidos = 0, bloqueado_hasta = NULL, "
                + "baja_en = CASE WHEN :e = 'BAJA' THEN now() ELSE NULL END, "
                + "actualizado_en = now(), version = version + 1 WHERE id = :id")
        .param("e", estado)
        .param("id", id)
        .update();
  }

  public void cambiarRol(long id, String rol, String zona) {
    jdbc.sql(
            "UPDATE usuario SET rol_id = (SELECT id FROM rol WHERE codigo = :rol), "
                + "zona_id = (SELECT id FROM zona WHERE codigo = :zona), "
                + "actualizado_en = now(), version = version + 1 WHERE id = :id")
        .param("rol", rol)
        .param("zona", zona, Types.VARCHAR)
        .param("id", id)
        .update();
  }

  /**
   * D217: zonas adicionales de un supervisor (además de la principal). Reemplaza las anteriores;
   * con una lista vacía no le queda ninguna adicional.
   */
  public void reemplazarOtrasZonas(long id, List<String> zonas) {
    jdbc.sql("DELETE FROM usuario_zona WHERE usuario_id = :id").param("id", id).update();
    for (String z : zonas) {
      jdbc.sql(
              "INSERT INTO usuario_zona (usuario_id, zona_id) "
                  + "SELECT :id, id FROM zona WHERE codigo = :z")
          .param("id", id)
          .param("z", z)
          .update();
    }
  }

  /**
   * Hallazgo 166: hace esperar a cualquier otra operación que quite acceso a un administrador hasta
   * que termine esta (se libera al terminar la transacción).
   */
  public void esperarTurnoDeAdministradores() {
    jdbc.sql("SELECT pg_advisory_xact_lock(7413, 0)").query((rs, n) -> 0).single();
  }

  /** Administradores activos distintos de la persona indicada. */
  public long otrosAdministradoresActivos(long exceptoId) {
    return jdbc.sql(
            "SELECT count(*) FROM usuario u JOIN rol r ON r.id = u.rol_id "
                + "WHERE r.codigo = 'ADMIN' AND u.estado = 'ACTIVO' AND u.id <> :id")
        .param("id", exceptoId)
        .query(Long.class)
        .single();
  }

  public long administradoresNoDadosDeBaja() {
    return jdbc.sql(
            "SELECT count(*) FROM usuario u JOIN rol r ON r.id = u.rol_id "
                + "WHERE r.codigo = 'ADMIN' AND u.estado <> 'BAJA'")
        .query(Long.class)
        .single();
  }

  public List<Vista> listar() {
    return jdbc.sql(
            "SELECT u.id, u.usuario, u.nombre, r.codigo AS rol, z.codigo AS zona, u.estado, "
                + "u.debe_cambiar_clave, "
                + "(u.bloqueado_hasta IS NOT NULL AND u.bloqueado_hasta > now()) AS bloqueado, "
                + "(SELECT to_char(max(h.hora) AT TIME ZONE 'America/Lima', 'DD/MM/YYYY HH24:MI') "
                + "FROM ingreso_historial h WHERE h.usuario_id = u.id AND h.resultado = 'EXITO') "
                + "AS ultimo, (SELECT string_agg(z2.codigo, ',' ORDER BY z2.id) FROM usuario_zona uz "
                + "JOIN zona z2 ON z2.id = uz.zona_id WHERE uz.usuario_id = u.id) AS otras "
                + "FROM usuario u JOIN rol r ON r.id = u.rol_id "
                + "LEFT JOIN zona z ON z.id = u.zona_id "
                + "WHERE r.codigo <> 'AGENTE' ORDER BY u.estado, lower(u.usuario)")
        .query(
            (rs, n) ->
                new Vista(
                    rs.getLong("id"),
                    rs.getString("usuario"),
                    rs.getString("nombre"),
                    rs.getString("rol"),
                    rs.getString("zona"),
                    rs.getString("otras") == null
                        ? List.of()
                        : List.of(rs.getString("otras").split(",")),
                    rs.getString("estado"),
                    rs.getBoolean("debe_cambiar_clave"),
                    rs.getBoolean("bloqueado"),
                    rs.getString("ultimo")))
        .list();
  }

  public int entero(String clave, int porDefecto) {
    return jdbc.sql("SELECT valor FROM configuracion WHERE clave = :c")
        .param("c", clave)
        .query(String.class)
        .optional()
        .map(Integer::parseInt)
        .orElse(porDefecto);
  }
}
