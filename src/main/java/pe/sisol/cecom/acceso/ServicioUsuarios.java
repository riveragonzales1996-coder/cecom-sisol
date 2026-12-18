package pe.sisol.cecom.acceso;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.dominio.TextoSeguro;
import pe.sisol.cecom.registro.Bitacora;

/**
 * Lo que el administrador puede hacer con los usuarios de la consola. Cada acción queda en la
 * bitácora y, cuando quita acceso, cierra al instante las sesiones abiertas de esa persona.
 */
@Service
public class ServicioUsuarios {

  /** Roles que entran a la consola. Los agentes se crean en Personal (fase F1.5). */
  static final Set<String> ROLES = Set.of("ADMIN", "OPERADOR", "SUPERVISOR", "PANTALLA");

  static final Set<String> ZONAS = Set.of("NORTE", "SUR", "ESTE", "CENTRO");
  private static final Pattern FORMATO_USUARIO = Pattern.compile("^[a-z0-9._-]{3,40}$");

  /** Clave temporal recién creada. Se muestra UNA sola vez; el sistema no la guarda legible. */
  public record ClaveEntregada(String usuario, String claveTemporal, int venceEnMinutos) {}

  private final UsuarioRepositorio usuarios;
  private final ServicioIngreso ingreso;
  private final Bitacora bitacora;
  private final FindByIndexNameSessionRepository<? extends Session> sesiones;

  public ServicioUsuarios(
      UsuarioRepositorio usuarios,
      ServicioIngreso ingreso,
      Bitacora bitacora,
      FindByIndexNameSessionRepository<? extends Session> sesiones) {
    this.usuarios = usuarios;
    this.ingreso = ingreso;
    this.bitacora = bitacora;
    this.sesiones = sesiones;
  }

  public List<UsuarioRepositorio.Vista> listar() {
    return usuarios.listar();
  }

  /**
   * Hallazgo 172: los códigos de todas las zonas de la persona (la principal y las adicionales de
   * D217), para que la consola le muestre sus botones en cada una. Vacío si no tiene zona.
   */
  public List<String> zonasDe(UsuarioActual u) {
    return usuarios.codigosDeZonas(u.todasSusZonas());
  }

  @Transactional
  public ClaveEntregada crear(
      UsuarioActual quien, String usuario, String nombre, String rol, String zona) {
    return crear(quien, usuario, nombre, rol, zona, List.of());
  }

  @Transactional
  public ClaveEntregada crear(
      UsuarioActual quien,
      String usuario,
      String nombre,
      String rol,
      String zona,
      List<String> otrasZonas) {
    String u = usuario == null ? "" : usuario.trim().toLowerCase(Locale.ROOT);
    if (!FORMATO_USUARIO.matcher(u).matches()) {
      throw ErrorDeNegocio.invalido(
          "El usuario debe tener de 3 a 40 letras minúsculas, números, punto, guion o guion"
              + " bajo.");
    }
    String n = TextoSeguro.limpiar(nombre == null ? "" : nombre.trim(), 120);
    if (n.length() < 3) {
      throw ErrorDeNegocio.invalido("Escribe el nombre completo de la persona.");
    }
    String z = validarRolYZona(rol, zona);
    List<String> otras = validarOtrasZonas(z, otrasZonas);
    int minutos = usuarios.entero("seguridad.clave_temporal_min", 60);
    String temporal = ingreso.claveAlAzar(14);
    long nuevo;
    try {
      nuevo = usuarios.crear(u, n, rol, z, ingreso.huella(temporal), minutos);
    } catch (DuplicateKeyException e) {
      throw ErrorDeNegocio.conflicto("Ya existe un usuario con ese nombre.");
    }
    usuarios.reemplazarOtrasZonas(nuevo, otras);
    bitacora.deUsuario(
        quien,
        "USUARIO_CREADO",
        Map.of(
            "usuario",
            u,
            "rol",
            rol,
            "zona",
            z == null ? "" : z,
            "otras_zonas",
            String.join(",", otras)));
    return new ClaveEntregada(u, temporal, minutos);
  }

  @Transactional
  public void bloquear(UsuarioActual quien, long id) {
    UsuarioActual otro = noDadoDeBaja(id);
    protegerAccesoPropioYUltimoAdmin(quien, otro, "bloquear");
    usuarios.cambiarEstado(id, "BLOQUEADO");
    cerrarSesiones(otro.usuario());
    bitacora.deUsuario(quien, "USUARIO_BLOQUEADO", Map.of("usuario", otro.usuario()));
  }

  @Transactional
  public void desbloquear(UsuarioActual quien, long id) {
    UsuarioActual otro = noDadoDeBaja(id);
    usuarios.cambiarEstado(id, "ACTIVO");
    bitacora.deUsuario(quien, "USUARIO_DESBLOQUEADO", Map.of("usuario", otro.usuario()));
  }

  @Transactional
  public void darDeBaja(UsuarioActual quien, long id) {
    UsuarioActual otro = buscar(id);
    protegerAccesoPropioYUltimoAdmin(quien, otro, "dar de baja");
    usuarios.cambiarEstado(id, "BAJA");
    cerrarSesiones(otro.usuario());
    bitacora.deUsuario(quien, "USUARIO_BAJA", Map.of("usuario", otro.usuario()));
  }

  @Transactional
  public ClaveEntregada claveTemporal(UsuarioActual quien, long id) {
    UsuarioRepositorio.ParaIngresar f =
        usuarios.porId(id).orElseThrow(() -> ErrorDeNegocio.noExiste("Ese usuario no existe."));
    if ("BAJA".equals(f.estado())) {
      throw ErrorDeNegocio.conflicto("Ese usuario está dado de baja.");
    }
    int minutos = usuarios.entero("seguridad.clave_temporal_min", 60);
    String temporal = ingreso.claveAlAzar(14);
    usuarios.guardarClaveTemporal(id, ingreso.huella(temporal), minutos);
    cerrarSesiones(f.usuario().usuario());
    // La clave NO se escribe en la bitácora: solo el hecho de que se restableció.
    bitacora.deUsuario(quien, "CLAVE_RESTABLECIDA", Map.of("usuario", f.usuario().usuario()));
    return new ClaveEntregada(f.usuario().usuario(), temporal, minutos);
  }

  @Transactional
  public void cambiarRol(UsuarioActual quien, long id, String rol, String zona) {
    cambiarRol(quien, id, rol, zona, List.of());
  }

  @Transactional
  public void cambiarRol(
      UsuarioActual quien, long id, String rol, String zona, List<String> otrasZonas) {
    UsuarioActual otro = buscar(id);
    String z = validarRolYZona(rol, zona);
    List<String> otras = validarOtrasZonas(z, otrasZonas);
    if (!"ADMIN".equals(rol)) {
      protegerAccesoPropioYUltimoAdmin(quien, otro, "quitar el rol de administrador a");
    }
    usuarios.cambiarRol(id, rol, z);
    usuarios.reemplazarOtrasZonas(id, otras);
    cerrarSesiones(otro.usuario());
    bitacora.deUsuario(
        quien,
        "USUARIO_ROL_CAMBIADO",
        Map.of(
            "usuario",
            otro.usuario(),
            "rol",
            rol,
            "zona",
            z == null ? "" : z,
            "otras_zonas",
            String.join(",", otras)));
  }

  /** Cierra todas las sesiones abiertas de una persona, salvo (si se indica) la actual. */
  public void cerrarSesiones(String usuario, String exceptoSesion) {
    for (String id : sesiones.findByPrincipalName(usuario).keySet()) {
      if (!id.equals(exceptoSesion)) {
        sesiones.deleteById(id);
      }
    }
  }

  public void cerrarSesiones(String usuario) {
    cerrarSesiones(usuario, null);
  }

  private UsuarioActual buscar(long id) {
    return usuarios
        .porId(id)
        .orElseThrow(() -> ErrorDeNegocio.noExiste("Ese usuario no existe."))
        .usuario();
  }

  /**
   * Hallazgo 165: bloquear o desbloquear no le devuelve el acceso a quien fue dado de baja. La baja
   * es definitiva, como al pedir una clave temporal para él.
   */
  private UsuarioActual noDadoDeBaja(long id) {
    UsuarioRepositorio.ParaIngresar f =
        usuarios.porId(id).orElseThrow(() -> ErrorDeNegocio.noExiste("Ese usuario no existe."));
    if ("BAJA".equals(f.estado())) {
      throw ErrorDeNegocio.conflicto("Ese usuario está dado de baja.");
    }
    return f.usuario();
  }

  /**
   * D217: zonas adicionales de un supervisor (el de noche, las otras tres). Sin repetir ni incluir
   * la principal. Quien no es supervisor (zona principal null) no lleva ninguna.
   */
  private static List<String> validarOtrasZonas(String principal, List<String> otras) {
    if (principal == null || otras == null) {
      return List.of();
    }
    List<String> r = new java.util.ArrayList<>();
    for (String o : otras) {
      if (o == null || !ZONAS.contains(o)) {
        throw ErrorDeNegocio.invalido("Elige zonas válidas.");
      }
      if (!o.equals(principal) && !r.contains(o)) {
        r.add(o);
      }
    }
    return List.copyOf(r);
  }

  /** Devuelve la zona validada (o null si el rol no lleva zona). */
  private static String validarRolYZona(String rol, String zona) {
    if (rol == null || !ROLES.contains(rol)) {
      throw ErrorDeNegocio.invalido("Elige un rol válido.");
    }
    if (!"SUPERVISOR".equals(rol)) {
      return null;
    }
    if (zona == null || !ZONAS.contains(zona)) {
      throw ErrorDeNegocio.invalido("Un supervisor debe tener una zona.");
    }
    return zona;
  }

  private void protegerAccesoPropioYUltimoAdmin(
      UsuarioActual quien, UsuarioActual otro, String verbo) {
    if (otro.id() == quien.id()) {
      throw ErrorDeNegocio.conflicto("No puedes " + verbo + " tu propio usuario.");
    }
    if ("ADMIN".equals(otro.rol())) {
      // Hallazgo 166: si dos administradores se quitan el acceso el uno al otro a la vez, el
      // segundo espera al primero y cuenta de nuevo: el sistema no se queda sin ninguno.
      usuarios.esperarTurnoDeAdministradores();
    }
    if ("ADMIN".equals(otro.rol()) && usuarios.otrosAdministradoresActivos(otro.id()) == 0) {
      throw ErrorDeNegocio.conflicto(
          "No se puede: el sistema se quedaría sin ningún administrador activo.");
    }
  }
}
