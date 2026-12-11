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
    Set<String> permisos,
    Set<Short> otrasZonas)
    implements Principal {

  /** Sin zonas adicionales (D217: solo un supervisor puede tener más de una zona). */
  public UsuarioActual(
      long id,
      String usuario,
      String nombre,
      String rol,
      Short zonaId,
      String zona,
      boolean debeCambiarClave,
      Set<String> permisos) {
    this(id, usuario, nombre, rol, zonaId, zona, debeCambiarClave, permisos, Set.of());
  }

  public UsuarioActual {
    otrasZonas = otrasZonas == null ? Set.of() : Set.copyOf(otrasZonas);
  }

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
    // Zona principal. Para decidir si una sede o solicitud es "de su zona" usar esDeSuZona: un
    // supervisor puede tener varias (D217; el de noche, las cuatro).
    if (!"SUPERVISOR".equals(rol)) {
      return null;
    }
    // Si por un error faltara la zona, no ve nada (nunca "todas").
    return zonaId == null ? Short.valueOf((short) -1) : zonaId;
  }

  /** ¿Está limitado a sus zonas? (solo el SUPERVISOR). */
  public boolean limitadoASusZonas() {
    return "SUPERVISOR".equals(rol);
  }

  /**
   * ¿La zona dada es de esta persona? Siempre sí para quien no es SUPERVISOR. Un supervisor tiene
   * su zona principal y, si el administrador se las dio, otras (D217). Sin zona: ninguna.
   */
  public boolean esDeSuZona(Short zonaId) {
    if (!limitadoASusZonas()) {
      return true;
    }
    if (zonaId == null) {
      return false;
    }
    return zonaId.equals(this.zonaId) || otrasZonas.contains(zonaId);
  }

  /** Todas las zonas de un supervisor (principal y adicionales). Vacío si no tiene ninguna. */
  public Set<Short> todasSusZonas() {
    java.util.Set<Short> t = new java.util.TreeSet<>(otrasZonas);
    if (zonaId != null) {
      t.add(zonaId);
    }
    return java.util.Collections.unmodifiableSet(t);
  }
}
