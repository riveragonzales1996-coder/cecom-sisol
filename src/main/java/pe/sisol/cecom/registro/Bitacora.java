package pe.sisol.cecom.registro;

import java.sql.Types;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import pe.sisol.cecom.acceso.UsuarioActual;

/**
 * Única puerta para escribir en la bitácora. Solo AGREGA: la base de datos pone el número, la hora
 * y la huella de cada registro, y rechaza cualquier intento de editar o borrar.
 */
@Service
public class Bitacora {

  private final JdbcClient jdbc;

  public Bitacora(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  /** Acción hecha por una persona con sesión. */
  public void deUsuario(UsuarioActual quien, String accion, Map<String, String> detalle) {
    insertar(
        quien.id(), quien.usuario(), quien.rol(), null, accion, detalle, "USUARIO", null, null);
  }

  /**
   * Acción de una persona sobre una sede (así el supervisor de esa zona la ve en su bitácora).
   *
   * @return número del registro
   */
  public long deUsuario(
      UsuarioActual quien, Short sedeId, String accion, Map<String, String> detalle) {
    return insertar(
        quien.id(), quien.usuario(), quien.rol(), sedeId, accion, detalle, "USUARIO", null, null);
  }

  /** Acción hecha por el propio sistema (por ejemplo, un bloqueo automático). */
  public void delSistema(String accion, Map<String, String> detalle) {
    insertar(null, "sistema", "SISTEMA", null, accion, detalle, "SISTEMA", null, null);
  }

  /** Algo que registró el propio sistema sobre una sede (por ejemplo, una emergencia). */
  public long delSistema(Short sedeId, String accion, Map<String, String> detalle) {
    return insertar(null, "sistema", "SISTEMA", sedeId, accion, detalle, "SISTEMA", null, null);
  }

  /**
   * Anula un registro: crea uno NUEVO que lo referencia, con el motivo. El original no cambia.
   *
   * @return número del registro de anulación
   */
  public long anular(UsuarioActual quien, long registro, Short sedeId, String motivo) {
    return insertar(
        quien.id(),
        quien.usuario(),
        quien.rol(),
        sedeId,
        "REGISTRO_ANULADO",
        Map.of("registro", String.valueOf(registro)),
        "USUARIO",
        registro,
        motivo);
  }

  private long insertar(
      Long usuarioId,
      String nombre,
      String rol,
      Short sedeId,
      String accion,
      Map<String, String> detalle,
      String origen,
      Long anulaA,
      String motivoAnulacion) {
    return jdbc.sql(
            "INSERT INTO bitacora (usuario_id, usuario_nombre, rol, sede_id, accion, detalle,"
                + " origen, anula_a, motivo_anulacion) VALUES (:uid, :nombre, :rol, :sede,"
                + " :accion, CAST(:detalle AS jsonb), :origen, :anula, :motivo) RETURNING id")
        .param("uid", usuarioId, Types.BIGINT)
        .param("nombre", nombre)
        .param("rol", rol)
        .param("sede", sedeId, Types.SMALLINT)
        .param("accion", accion)
        .param("detalle", Json.objeto(detalle))
        .param("origen", origen)
        .param("anula", anulaA, Types.BIGINT)
        .param("motivo", motivoAnulacion, Types.VARCHAR)
        .query(Long.class)
        .single();
  }
}
