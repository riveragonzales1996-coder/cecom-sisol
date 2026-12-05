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
    insertar(quien.id(), quien.usuario(), quien.rol(), accion, detalle, "USUARIO");
  }

  /** Acción hecha por el propio sistema (por ejemplo, un bloqueo automático). */
  public void delSistema(String accion, Map<String, String> detalle) {
    insertar(null, "sistema", "SISTEMA", accion, detalle, "SISTEMA");
  }

  private void insertar(
      Long usuarioId,
      String nombre,
      String rol,
      String accion,
      Map<String, String> detalle,
      String origen) {
    jdbc.sql(
            "INSERT INTO bitacora (usuario_id, usuario_nombre, rol, accion, detalle, origen) "
                + "VALUES (:uid, :nombre, :rol, :accion, CAST(:detalle AS jsonb), :origen)")
        .param("uid", usuarioId, Types.BIGINT)
        .param("nombre", nombre)
        .param("rol", rol)
        .param("accion", accion)
        .param("detalle", Json.objeto(detalle))
        .param("origen", origen)
        .update();
  }
}
