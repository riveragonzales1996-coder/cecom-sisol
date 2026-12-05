package pe.sisol.cecom.acceso;

import java.security.Principal;
import java.util.Set;

/**
 * La persona que hace la petición, tal como está AHORA en la base de datos. Se vuelve a leer en
 * cada petición: si el administrador bloquea a alguien o le cambia el rol, surte efecto al
 * instante.
 */
public record UsuarioActual(
    long id,
    String usuario,
    String nombre,
    String rol,
    Short zonaId,
    String zona,
    boolean debeCambiarClave,
    Set<String> permisos)
    implements Principal {

  @Override
  public String getName() {
    return usuario;
  }

  public boolean puede(String permiso) {
    return permisos.contains(permiso);
  }

  /**
   * Zona a la que se limita lo que esta persona ve y hace, o null si ve todas. Un SUPERVISOR
   * siempre trabaja "solo en su zona" (la base lo garantiza: su alcance en la matriz es ZONA y
   * siempre tiene zona asignada).
   */
  public Short zonaLimitada() {
    if (!"SUPERVISOR".equals(rol)) {
      return null;
    }
    // Si por un error faltara la zona, no ve nada (nunca "todas").
    return zonaId == null ? Short.valueOf((short) -1) : zonaId;
  }
}
