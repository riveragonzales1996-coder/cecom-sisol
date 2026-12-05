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
}
