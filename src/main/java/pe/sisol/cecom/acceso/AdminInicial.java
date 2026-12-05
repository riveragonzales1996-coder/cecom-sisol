package pe.sisol.cecom.acceso;

import java.util.Map;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import pe.sisol.cecom.registro.Bitacora;

/**
 * Crea el primer administrador al arrancar, SOLO si no existe ninguno. Sus datos vienen de las
 * variables de entorno (las escribe el instalador). La clave es temporal: el sistema obliga a
 * cambiarla en el primer ingreso. Nunca se escribe en los registros.
 */
@Component
public class AdminInicial implements ApplicationRunner {

  private static final Logger LOG = LoggerFactory.getLogger(AdminInicial.class);
  private static final Pattern FORMATO_USUARIO = Pattern.compile("^[a-z0-9._-]{3,40}$");

  private final UsuarioRepositorio usuarios;
  private final ServicioIngreso ingreso;
  private final Bitacora bitacora;
  private final String usuario;
  private final String clave;

  public AdminInicial(
      UsuarioRepositorio usuarios,
      ServicioIngreso ingreso,
      Bitacora bitacora,
      @Value("${cecom.admin-inicial.usuario:}") String usuario,
      @Value("${cecom.admin-inicial.clave:}") String clave) {
    this.usuarios = usuarios;
    this.ingreso = ingreso;
    this.bitacora = bitacora;
    this.usuario = usuario == null ? "" : usuario.trim();
    this.clave = clave == null ? "" : clave;
  }

  @Override
  public void run(ApplicationArguments argumentos) {
    if (usuarios.administradoresNoDadosDeBaja() > 0) {
      return;
    }
    if (usuario.isEmpty() || clave.isEmpty()) {
      LOG.warn(
          "No existe ningún administrador y no se indicó el inicial"
              + " (CECOM_ADMIN_USUARIO y CECOM_ADMIN_CLAVE_INICIAL). Nadie podrá ingresar.");
      return;
    }
    if (!FORMATO_USUARIO.matcher(usuario).matches()
        || clave.length() < ServicioIngreso.CLAVE_MINIMA) {
      LOG.error(
          "Administrador inicial NO creado: el usuario debe tener de 3 a 40 letras minúsculas,"
              + " números, punto o guion, y la clave al menos {} caracteres.",
          ServicioIngreso.CLAVE_MINIMA);
      return;
    }
    usuarios.crear(usuario, "Administrador inicial", "ADMIN", null, ingreso.huella(clave), null);
    bitacora.delSistema("ADMIN_INICIAL_CREADO", Map.of("usuario", usuario));
    LOG.info("Administrador inicial '{}' creado. Debe cambiar su clave al ingresar.", usuario);
  }
}
