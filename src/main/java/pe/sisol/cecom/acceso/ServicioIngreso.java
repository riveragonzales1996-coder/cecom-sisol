package pe.sisol.cecom.acceso;

import java.security.SecureRandom;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.dominio.TextoSeguro;
import pe.sisol.cecom.registro.Bitacora;

/**
 * Decide si alguien entra. Reglas:
 *
 * <ul>
 *   <li>La respuesta a un intento fallido es SIEMPRE la misma: no revela si el usuario existe, si
 *       está bloqueado o si falló la clave.
 *   <li>A los N intentos fallidos el usuario se bloquea unos minutos (ambos números están en la
 *       configuración).
 *   <li>Demasiados fallos desde una misma conexión detienen los intentos de esa conexión.
 *   <li>Todo intento queda en el historial de ingresos.
 * </ul>
 */
@Service
public class ServicioIngreso {

  public static final String MENSAJE_RECHAZO =
      "Usuario o clave incorrectos. Tras varios intentos fallidos el acceso se bloquea unos"
          + " minutos.";

  /** Fallos permitidos desde una misma conexión en 10 minutos. */
  static final int LIMITE_POR_CONEXION = 30;

  static final int CLAVE_MINIMA = 12;
  static final int CLAVE_MAXIMA = 128;

  private static final Pattern FORMATO_USUARIO = Pattern.compile("^[a-z0-9._-]{3,40}$");
  private static final String LETRAS = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";

  /** Resultado de un intento. Si no hay éxito, no se dice por qué. */
  public record Resultado(boolean exito, boolean limiteDeConexion, UsuarioActual usuario) {}

  private final UsuarioRepositorio usuarios;
  private final PasswordEncoder codificador;
  private final Bitacora bitacora;
  private final SecureRandom azar = new SecureRandom();
  private final String huellaSenuelo;

  public ServicioIngreso(
      UsuarioRepositorio usuarios, PasswordEncoder codificador, Bitacora bitacora) {
    this.usuarios = usuarios;
    this.codificador = codificador;
    this.bitacora = bitacora;
    // Se compara contra esta huella cuando el usuario no existe, para que el servidor tarde lo
    // mismo y no se pueda adivinar qué usuarios existen midiendo el tiempo de respuesta.
    this.huellaSenuelo = codificador.encode(generar(azar, 24));
  }

  @Transactional
  public Resultado ingresar(String usuarioEscrito, String clave, String ip, String navegador) {
    String u = usuarioEscrito == null ? "" : usuarioEscrito.trim().toLowerCase(Locale.ROOT);
    String intentado = TextoSeguro.limpiar(u, 60);
    String nav = TextoSeguro.limpiar(navegador, 300);
    if (usuarios.fallosRecientesDe(ip) >= LIMITE_POR_CONEXION) {
      return new Resultado(false, true, null);
    }
    boolean claveUsable = clave != null && !clave.isEmpty() && clave.length() <= CLAVE_MAXIMA;
    Optional<UsuarioRepositorio.ParaIngresar> fila =
        FORMATO_USUARIO.matcher(u).matches() && claveUsable
            ? usuarios.porUsuarioParaIngresar(u)
            : Optional.empty();
    if (fila.isEmpty()) {
      codificador.matches(claveUsable ? clave : "x", huellaSenuelo);
      usuarios.historial(null, intentado, ip, nav, "USUARIO_INEXISTENTE");
      return rechazo();
    }
    UsuarioRepositorio.ParaIngresar f = fila.get();
    UsuarioActual quien = f.usuario();
    boolean entraALaConsola = quien.puede("CONSOLA_VER") || quien.puede("TV_VER");
    if (!"ACTIVO".equals(f.estado()) || f.bloqueadoAhora() || !entraALaConsola) {
      codificador.matches(clave, huellaSenuelo);
      String motivo =
          "BAJA".equals(f.estado())
              ? "BAJA"
              : entraALaConsola ? "BLOQUEADO" : "USUARIO_INEXISTENTE";
      usuarios.historial(quien.id(), intentado, ip, nav, motivo);
      return rechazo();
    }
    if (!codificador.matches(clave, f.huellaClave())) {
      boolean quedoBloqueado =
          usuarios.registrarFallo(
              quien.id(),
              usuarios.entero("seguridad.intentos_bloqueo", 5),
              usuarios.entero("seguridad.bloqueo_min", 15));
      usuarios.historial(quien.id(), intentado, ip, nav, "CLAVE_INCORRECTA");
      if (quedoBloqueado) {
        bitacora.delSistema("INGRESO_BLOQUEADO_POR_INTENTOS", Map.of("usuario", quien.usuario()));
      }
      return rechazo();
    }
    if (f.temporalVencida()) {
      usuarios.historial(quien.id(), intentado, ip, nav, "VENCIMIENTO");
      return rechazo();
    }
    usuarios.registrarExito(quien.id());
    usuarios.historial(quien.id(), intentado, ip, nav, "EXITO");
    return new Resultado(true, false, quien);
  }

  private static Resultado rechazo() {
    return new Resultado(false, false, null);
  }

  /**
   * La persona cambia su propia clave. Debe saber la actual.
   *
   * <p>Hallazgo 164: cada clave actual equivocada cuenta como un intento fallido de ingreso (queda
   * en el historial y, a los N seguidos, bloquea unos minutos), así que quien encuentre una consola
   * abierta no puede probar claves sin límite. Lo que se anota no se deshace al rechazar el cambio.
   */
  @Transactional(noRollbackFor = ErrorDeNegocio.class)
  public void cambiarClavePropia(
      UsuarioActual quien, String actual, String nueva, String ip, String navegador) {
    UsuarioRepositorio.ParaIngresar f =
        usuarios
            .porIdReservado(quien.id())
            .orElseThrow(() -> ErrorDeNegocio.noExiste("El usuario ya no existe."));
    if (f.bloqueadoAhora()) {
      throw ErrorDeNegocio.conflicto(
          "Demasiados intentos con la clave actual equivocada. Espera unos minutos e intenta de"
              + " nuevo.");
    }
    if (actual == null
        || actual.length() > CLAVE_MAXIMA
        || !codificador.matches(actual, f.huellaClave())) {
      boolean quedoBloqueado =
          usuarios.registrarFallo(
              quien.id(),
              usuarios.entero("seguridad.intentos_bloqueo", 5),
              usuarios.entero("seguridad.bloqueo_min", 15));
      usuarios.historial(
          quien.id(),
          TextoSeguro.limpiar(quien.usuario(), 60),
          ip,
          TextoSeguro.limpiar(navegador, 300),
          "CLAVE_INCORRECTA");
      if (quedoBloqueado) {
        bitacora.delSistema("INGRESO_BLOQUEADO_POR_INTENTOS", Map.of("usuario", quien.usuario()));
      }
      throw ErrorDeNegocio.invalido("La clave actual no es correcta.");
    }
    validarClaveNueva(nueva, quien.usuario());
    if (codificador.matches(nueva, f.huellaClave())) {
      throw ErrorDeNegocio.invalido("La clave nueva debe ser distinta de la actual.");
    }
    usuarios.guardarClavePropia(quien.id(), codificador.encode(nueva));
    bitacora.deUsuario(quien, "CLAVE_CAMBIADA", Map.of("usuario", quien.usuario()));
  }

  /** Reglas de una clave elegida por una persona. */
  static void validarClaveNueva(String clave, String usuario) {
    if (clave == null || clave.length() < CLAVE_MINIMA) {
      throw ErrorDeNegocio.invalido(
          "La clave nueva debe tener al menos " + CLAVE_MINIMA + " caracteres.");
    }
    if (clave.length() > CLAVE_MAXIMA) {
      throw ErrorDeNegocio.invalido("La clave nueva es demasiado larga.");
    }
    if (clave.toLowerCase(Locale.ROOT).contains(usuario.toLowerCase(Locale.ROOT))) {
      throw ErrorDeNegocio.invalido("La clave no puede contener tu nombre de usuario.");
    }
    if (clave.chars().distinct().count() < 5) {
      throw ErrorDeNegocio.invalido("La clave es demasiado simple: usa letras y números variados.");
    }
  }

  /** Clave al azar sin caracteres que se confunden (0/O, 1/l). */
  public String claveAlAzar(int largo) {
    return generar(azar, largo);
  }

  private static String generar(SecureRandom azar, int largo) {
    StringBuilder sb = new StringBuilder(largo);
    for (int i = 0; i < largo; i++) {
      sb.append(LETRAS.charAt(azar.nextInt(LETRAS.length())));
    }
    return sb.toString();
  }

  public String huella(String clave) {
    return codificador.encode(clave);
  }
}
