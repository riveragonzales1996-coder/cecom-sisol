package pe.sisol.cecom.app;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.dominio.EstadoCelular;
import pe.sisol.cecom.dominio.EstadoDeLaApp;
import pe.sisol.cecom.dominio.TextoSeguro;
import pe.sisol.cecom.dominio.Turnos;
import pe.sisol.cecom.registro.Bitacora;

/**
 * Ingreso del agente a la app (D163, D172). El agente no tiene contraseña: el administrador genera
 * un código de un solo uso y, al escribirlo con su DNI, su celular queda registrado a su nombre. Un
 * agente tiene un solo celular vigente: activar otro bloquea el anterior.
 *
 * <p>El código y el secreto del celular nunca se guardan ni se escriben en la bitácora: solo sus
 * huellas.
 */
@Service
public class ServicioAppIngreso {

  /** El mismo mensaje para todo fallo: no revela si el DNI existe ni qué estuvo mal. */
  public static final String MENSAJE_RECHAZO =
      "El DNI (o carnet de extranjería) o el código no son correctos, o el código ya venció."
          + " Revisa lo que escribiste o pide un código nuevo al administrador.";

  /** Fallos permitidos desde una misma conexión en 10 minutos. */
  static final int LIMITE_POR_CONEXION = 30;

  private static final DateTimeFormatter HORA =
      DateTimeFormatter.ofPattern("dd/MM HH:mm").withZone(Turnos.LIMA);

  private static final DateTimeFormatter DIA_Y_HORA =
      DateTimeFormatter.ofPattern("dd/MM 'a las' HH:mm").withZone(Turnos.LIMA);

  /** Lo que la consola muestra UNA sola vez al generar un código. */
  public record CodigoEntregado(String agente, String codigo, int vigenciaMin, String vence) {}

  /**
   * Estado de la app de un agente, para la pantalla Personal.
   *
   * @param estado ACTIVA, CODIGO (pendiente), CODIGO_VENCIDO, BLOQUEADA o SIN_ACTIVAR
   * @param codigoVence cuándo vence su código pendiente (null si no tiene uno que todavía valga)
   * @param codigoVencido cuándo venció el código que no usó (solo en CODIGO_VENCIDO)
   * @param sinCelularDesde desde cuándo está marcado «No tiene celular» (D275); null si no lo está
   */
  public record EstadoApp(
      long agenteId,
      String estado,
      String codigoVence,
      String codigoVencido,
      String celular,
      String appVersion,
      String registrado,
      String ultimoContacto,
      String bloqueo,
      String aviso,
      String estadoCelular,
      boolean celularConProblema,
      String sinCelularDesde,
      String sinCelularMotivo) {}

  /** Resultado de un intento de activar. Si no hay éxito, no se dice por qué. */
  public record Activacion(
      boolean exito, boolean limiteDeConexion, String secreto, String nombres, String apellidos) {}

  private final AppRepositorio repo;
  private final PasswordEncoder codificador;
  private final Bitacora bitacora;
  private final Clock reloj;
  private final SecureRandom azar = new SecureRandom();
  private final String huellaSenuelo;

  public ServicioAppIngreso(
      AppRepositorio repo, PasswordEncoder codificador, Bitacora bitacora, Clock reloj) {
    this.repo = repo;
    this.codificador = codificador;
    this.bitacora = bitacora;
    this.reloj = reloj;
    // Se compara contra esta huella cuando no hay código que comprobar, para que el servidor tarde
    // lo mismo y no se pueda saber, midiendo el tiempo, qué DNI tienen un código pendiente.
    this.huellaSenuelo = codificador.encode(Secretos.codigo(azar));
  }

  private static void exigir(UsuarioActual quien) {
    if (!quien.puede("PERSONAL_GESTIONAR")) {
      throw new ErrorDeNegocio(403, "Solo el administrador gestiona la app de los agentes.");
    }
  }

  private static String nombre(AppRepositorio.Agente a) {
    return a.apellidos() + ", " + a.nombres();
  }

  private AppRepositorio.Agente agente(long id) {
    return repo.agenteVigente(id)
        .orElseThrow(() -> ErrorDeNegocio.noExiste("Ese agente no existe o está dado de baja."));
  }

  // ------------------------------------------------------------------ consola

  /**
   * Genera un código nuevo para un agente. Si tenía otro sin usar, queda anulado. El celular que ya
   * tuviera registrado sigue funcionando hasta que se active uno nuevo con este código.
   */
  @Transactional
  public CodigoEntregado generarCodigo(UsuarioActual quien, long agenteId) {
    exigir(quien);
    AppRepositorio.Agente a = agente(agenteId);
    boolean habiaOtro = repo.anularCodigoAbierto(agenteId, "NUEVO_CODIGO") > 0;
    int minutos = repo.entero("app.codigo_vigencia_min", 1440);
    String codigo = Secretos.codigo(azar);
    Instant vence = repo.crearCodigo(agenteId, codificador.encode(codigo), quien.id(), minutos);
    Map<String, String> d = new LinkedHashMap<>();
    d.put("agente", nombre(a));
    d.put("vigencia_min", String.valueOf(minutos));
    if (habiaOtro) {
      d.put("codigo_anterior", "anulado");
    }
    bitacora.deUsuario(quien, a.sedeId(), "APP_CODIGO_GENERADO", d);
    return new CodigoEntregado(nombre(a), Secretos.conGuion(codigo), minutos, HORA.format(vence));
  }

  /** Bloquea la app de un agente: su celular deja de estar registrado y su código se anula. */
  @Transactional
  public String bloquear(UsuarioActual quien, long agenteId, String texto) {
    exigir(quien);
    AppRepositorio.Agente a = agente(agenteId);
    String motivo = TextoSeguro.limpiar(texto == null ? "" : texto, 500);
    if (motivo.codePointCount(0, motivo.length()) < 10) {
      throw ErrorDeNegocio.invalido("Escribe por qué bloqueas la app (mínimo 10 letras).");
    }
    int celulares = repo.revocarVigente(agenteId, "BLOQUEO", quien.id());
    int codigos = repo.anularCodigoAbierto(agenteId, "BLOQUEO");
    if (celulares == 0 && codigos == 0) {
      throw ErrorDeNegocio.conflicto(
          nombre(a) + " no tiene la app activa ni un código pendiente: no hay nada que bloquear.");
    }
    Map<String, String> d = new LinkedHashMap<>();
    d.put("agente", nombre(a));
    d.put("motivo", motivo);
    d.put("celular", celulares > 0 ? "bloqueado" : "no tenía");
    d.put("codigo", codigos > 0 ? "anulado" : "no tenía");
    bitacora.deUsuario(quien, a.sedeId(), "APP_BLOQUEADA", d);
    return "La app de "
        + nombre(a)
        + " quedó bloqueada. Para que vuelva a entrar, genera un código nuevo.";
  }

  /**
   * Marca que un agente no tiene celular donde usar la app (D275): desde ahora su ingreso lo
   * registra a mano el operador. Quien tiene la marca no tiene la app activa: el celular que
   * tuviera se bloquea en esta misma operación. El código va primero, igual que al activar, para
   * que no se cruce con una activación en ese instante.
   */
  @Transactional
  public String marcarSinCelular(UsuarioActual quien, long agenteId, String texto) {
    exigir(quien);
    AppRepositorio.Agente a = agente(agenteId);
    String motivo = TextoSeguro.limpiar(texto == null ? "" : texto, 500);
    if (motivo.codePointCount(0, motivo.length()) < 10) {
      throw ErrorDeNegocio.invalido("Escribe por qué no tiene celular (mínimo 10 letras).");
    }
    repo.anularCodigoAbierto(agenteId, "BLOQUEO");
    boolean teniaApp = repo.revocarVigente(agenteId, "BLOQUEO", quien.id()) > 0;
    if (repo.ponerSinCelular(agenteId, motivo, quien.id()) != 1) {
      throw ErrorDeNegocio.conflicto(
          nombre(a) + " ya está marcado «No tiene celular». Actualiza la pantalla.");
    }
    Map<String, String> d = new LinkedHashMap<>();
    d.put("agente", nombre(a));
    d.put("motivo", motivo);
    d.put("celular", teniaApp ? "bloqueado" : "no tenía");
    bitacora.deUsuario(quien, a.sedeId(), "AGENTE_SIN_CELULAR", d);
    return nombre(a)
        + " quedó marcado «No tiene celular»."
        + (teniaApp ? " Su app se desconectó." : "")
        + " Su ingreso lo registra a mano el operador en «Sedes y relevos».";
  }

  /**
   * Quita la marca «No tiene celular» que se puso por error. Cuando el agente activa su app no hace
   * falta: se quita sola.
   */
  @Transactional
  public String quitarSinCelular(UsuarioActual quien, long agenteId) {
    exigir(quien);
    AppRepositorio.Agente a = agente(agenteId);
    Instant desde =
        repo.quitarSinCelular(agenteId, quien.id())
            .orElseThrow(
                () ->
                    ErrorDeNegocio.conflicto(
                        nombre(a)
                            + " no está marcado «No tiene celular»: no hay nada que quitar."));
    Map<String, String> d = new LinkedHashMap<>();
    d.put("agente", nombre(a));
    d.put("desde", HORA.format(desde));
    bitacora.deUsuario(quien, a.sedeId(), "AGENTE_CON_CELULAR", d);
    return nombre(a)
        + " ya no está marcado «No tiene celular». Genera su código para que active la app: hasta"
        + " entonces nadie podrá registrar su ingreso.";
  }

  /** Estado de la app de todos los agentes vigentes. */
  @Transactional(readOnly = true)
  public List<EstadoApp> estados(UsuarioActual quien) {
    exigir(quien);
    Instant ahora = reloj.instant();
    String version = repo.avisoVigente(ahora).map(AppRepositorio.Aviso::version).orElse(null);
    List<EstadoApp> lista = new ArrayList<>();
    for (AppRepositorio.Estado e : repo.estados(version)) {
      EstadoDeLaApp estado =
          EstadoDeLaApp.de(e.modelo() != null, e.codigoVence(), e.revocadoEn(), ahora);
      boolean activa = estado == EstadoDeLaApp.ACTIVA;
      boolean pendiente = e.codigoVence() != null && e.codigoVence().isAfter(ahora);
      boolean vencido = estado == EstadoDeLaApp.CODIGO_VENCIDO;
      lista.add(
          new EstadoApp(
              e.agenteId(),
              estado.name(),
              pendiente ? HORA.format(e.codigoVence()) : null,
              vencido ? DIA_Y_HORA.format(e.codigoVence()) : null,
              activa ? e.modelo() + " · Android " + e.android() : null,
              activa ? e.appVersion() : null,
              activa ? HORA.format(e.registradoEn()) : null,
              activa ? HORA.format(e.ultimoContacto()) : null,
              activa || e.revocadoEn() == null
                  ? null
                  : motivoDeBloqueo(e.revocadoMotivo()) + " el " + HORA.format(e.revocadoEn()),
              !activa ? null : e.aviso() == null ? "PENDIENTE" : e.aviso() ? "ACEPTO" : "NO_ACEPTO",
              activa
                  ? EstadoCelular.describir(
                      e.gpsActivo(),
                      e.permiso(),
                      e.ahorroBateria(),
                      null,
                      e.estadoEn() == null
                          ? null
                          : (int) Duration.between(e.estadoEn(), ahora).toMinutes())
                  : null,
              activa && EstadoCelular.conProblema(e.gpsActivo(), e.permiso(), e.ahorroBateria()),
              e.sinCelularDesde() == null ? null : HORA.format(e.sinCelularDesde()),
              e.sinCelularMotivo()));
    }
    return lista;
  }

  private static String motivoDeBloqueo(String motivo) {
    return switch (motivo == null ? "" : motivo) {
      case "BLOQUEO" -> "Bloqueada por el administrador";
      case "SALIDA" -> "El agente quitó su cuenta del celular";
      case "INACTIVIDAD" -> "Venció por falta de conexión";
      default -> "Dejó de estar registrada";
    };
  }

  // ------------------------------------------------------------------ app

  /**
   * El agente escribe su DNI y su código en la app. Nunca lanza un error por un dato equivocado:
   * así el intento fallido queda guardado aunque la respuesta sea un rechazo.
   *
   * @param ahora hora del servidor
   */
  @Transactional
  public Activacion activar(
      String dniEscrito,
      String codigoEscrito,
      String modelo,
      String android,
      String appVersion,
      String ip,
      Instant ahora) {
    if (repo.fallosRecientesDe(ip) >= LIMITE_POR_CONEXION) {
      repo.intento(ip, null, "LIMITE");
      return new Activacion(false, true, null, null, null);
    }
    String dni = Secretos.dniEscrito(dniEscrito);
    String codigo = Secretos.codigoEscrito(codigoEscrito);
    Optional<AppRepositorio.Agente> ag =
        dni == null ? Optional.empty() : repo.agenteVigentePorDni(dni);
    Optional<AppRepositorio.CodigoAbierto> abierto =
        ag.flatMap(a -> repo.codigoAbierto(a.id())).filter(c -> c.venceEn().isAfter(ahora));
    Long agenteId = ag.map(AppRepositorio.Agente::id).orElse(null);
    if (abierto.isEmpty()) {
      codificador.matches(codigo == null ? "x" : codigo, huellaSenuelo);
      repo.intento(ip, agenteId, "FALLO");
      return rechazo();
    }
    AppRepositorio.Agente a = ag.get();
    AppRepositorio.CodigoAbierto c = abierto.get();
    boolean coincide = codificador.matches(codigo == null ? "x" : codigo, c.huella());
    if (codigo == null || !coincide) {
      if (repo.registrarFallo(c.id())) {
        Map<String, String> d = new LinkedHashMap<>();
        d.put("agente", nombre(a));
        d.put("motivo", "Cinco intentos fallidos");
        bitacora.delSistema(a.sedeId(), "APP_CODIGO_ANULADO", d);
      }
      repo.intento(ip, agenteId, "FALLO");
      return rechazo();
    }
    if (repo.marcarUsado(c.id()) != 1) {
      repo.intento(ip, agenteId, "FALLO");
      return rechazo();
    }
    boolean teniaOtro = repo.revocarVigente(a.id(), "NUEVO_CELULAR", null) > 0;
    String secreto = Secretos.secreto(azar);
    String m = dato(modelo, 80);
    String n = dato(android, 20);
    repo.registrarCelular(a.id(), c.id(), Secretos.huella(secreto), m, n, dato(appVersion, 20));
    boolean estabaSinCelular = repo.quitarSinCelular(a.id(), null).isPresent(); // D275
    Map<String, String> d = new LinkedHashMap<>();
    d.put("agente", nombre(a));
    d.put("celular", m + " · Android " + n);
    if (teniaOtro) {
      d.put("celular_anterior", "bloqueado");
    }
    if (estabaSinCelular) {
      d.put("marca_sin_celular", "quitada");
    }
    bitacora.delSistema(a.sedeId(), "APP_ACTIVADA", d);
    repo.intento(ip, agenteId, "EXITO");
    return new Activacion(true, false, secreto, a.nombres(), a.apellidos());
  }

  private static Activacion rechazo() {
    return new Activacion(false, false, null, null, null);
  }

  /** Dato del celular que envía la app (modelo, versión): limpio, corto y nunca vacío. */
  private static String dato(String texto, int maximo) {
    String limpio = TextoSeguro.limpiar(texto == null ? "" : texto, maximo);
    return limpio.isEmpty() ? "Sin dato" : limpio;
  }
}
