package pe.sisol.cecom.app;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.dominio.TextoSeguro;
import pe.sisol.cecom.emergencia.EmergenciaRepositorio;
import pe.sisol.cecom.emergencia.ServicioEmergencias;

/**
 * La emergencia desde la app (F2.4). Usa el mismo servicio que el simulador: le llega a todos a la
 * vez y suena en la consola hasta que alguien la atiende (D150 a D154). Nunca se rechaza por estar
 * fuera de turno ni por no haber aceptado el aviso de ubicación (D173).
 *
 * <p>La ubicación de ese momento (D204): en turno, la app la envía siempre; fuera de turno, solo si
 * el agente lo elige al enviarla. Es una sola ubicación (o unas pocas mientras el GPS mejora),
 * nunca un rastreo, y se guarda aparte de las del turno: no valida llegadas ni reportes. El agente
 * ve en su celular cuando la reciben y cuando la atienden (D205). Un mismo agente no puede enviar
 * más de {@value #MAXIMO_EN_10_MIN} emergencias en 10 minutos (hallazgo 40).
 */
@Service
public class ServicioAppEmergencia {

  static final int MAXIMO_EN_10_MIN = 5;
  static final Duration VENTANA_LIMITE = Duration.ofMinutes(10);

  /** Ubicaciones que puede tener una misma emergencia (la primera y las que mejoran). */
  static final int UBICACIONES_MAX = 5;

  /** Hasta cuándo se le puede agregar una ubicación a una emergencia ya enviada. */
  static final Duration UBICACION_HASTA = Duration.ofMinutes(30);

  /** Cuánto tiempo la app sigue mostrando una emergencia atendida. */
  static final Duration MOSTRAR_ATENDIDA = Duration.ofHours(12);

  /** Una ubicación del celular, tal como la tomó (regla 2: no se corrige). */
  public record UbicacionApp(
      Double latitud,
      Double longitud,
      Double precisionM,
      String horaToma,
      String proveedor,
      Boolean simulada) {}

  /**
   * Lo que ve el agente de su emergencia (D205).
   *
   * @param estado RECIBIDA (el centro de control la tiene) o ATENDIDA
   * @param nota lo que escribió el centro de control al atenderla
   */
  public record EmergenciaVista(String estado, String recibida, String atendida, String nota) {}

  /**
   * @param codigo RECIBIDA, YA_LA_TIENEN (tenía otra sin atender), UBICACION_RECIBIDA o
   *     UBICACION_NO_GUARDADA (la emergencia ya tiene todas las ubicaciones que admite)
   */
  public record ResultadoEmergencia(String codigo, String mensaje, EmergenciaVista emergencia) {}

  private final ServicioEmergencias emergencias;
  private final EmergenciaRepositorio repo;
  private final AppRepositorio app;

  public ServicioAppEmergencia(
      ServicioEmergencias emergencias, EmergenciaRepositorio repo, AppRepositorio app) {
    this.emergencias = emergencias;
    this.repo = repo;
    this.app = app;
  }

  /** El agente confirmó «Enviar emergencia». */
  @Transactional
  public ResultadoEmergencia enviar(
      AgenteActual quien,
      String uuidTexto,
      String texto,
      String horaCelularTexto,
      UbicacionApp ubicacion,
      Instant ahora) {
    UUID uuid;
    Instant horaCelular;
    try {
      uuid = UUID.fromString(uuidTexto);
      horaCelular = Instant.parse(horaCelularTexto);
    } catch (RuntimeException e) {
      throw new ErrorDeApp(
          400, "DATOS_INCOMPLETOS", "Faltan datos de la emergencia. Actualiza la app.");
    }
    Optional<EmergenciaRepositorio.Aviso> antes = repo.aviso(quien.agenteId(), uuid);
    if (antes.isPresent()) {
      // Un reintento de la misma emergencia (se cortó la señal antes de la respuesta).
      agregar(quien, antes.get(), ubicacion, ahora);
      return new ResultadoEmergencia(
          "RECIBIDA",
          "El centro de control ya tiene tu emergencia.",
          vista(quien.agenteId(), ahora).orElse(null));
    }
    if (repo.emergenciasDesde(quien.agenteId(), ahora.minus(VENTANA_LIMITE)) >= MAXIMO_EN_10_MIN) {
      throw new ErrorDeApp(
          429,
          "DEMASIADAS_EMERGENCIAS",
          "Ya enviaste varias emergencias seguidas: el centro de control las tiene. Si sigues en"
              + " peligro, llama a la central.");
    }
    ServicioEmergencias.Resultado r =
        emergencias.recibir(quien.agenteId(), uuid, texto, horaCelular);
    if (r.avisoId() != null) {
      agregar(quien, new EmergenciaRepositorio.Aviso(r.avisoId(), ahora), ubicacion, ahora);
    }
    return new ResultadoEmergencia(
        r.nueva() ? "RECIBIDA" : "YA_LA_TIENEN",
        r.nueva()
            ? "El centro de control recibió tu emergencia. Te van a llamar."
            : "El centro de control ya tiene tu emergencia y la está atendiendo.",
        vista(quien.agenteId(), ahora).orElse(null));
  }

  /** Una ubicación mejor de la misma emergencia (el GPS tardó en encontrarla). */
  @Transactional
  public ResultadoEmergencia agregarUbicacion(
      AgenteActual quien, String uuidTexto, UbicacionApp ubicacion, Instant ahora) {
    UUID uuid;
    try {
      uuid = UUID.fromString(uuidTexto);
    } catch (RuntimeException e) {
      throw new ErrorDeApp(400, "DATOS_INCOMPLETOS", "Faltan datos de la ubicación.");
    }
    EmergenciaRepositorio.Aviso aviso =
        repo.aviso(quien.agenteId(), uuid)
            .orElseThrow(() -> new ErrorDeApp(404, "NO_EXISTE", "No se encontró esa emergencia."));
    if (aviso.recibido().plus(UBICACION_HASTA).isBefore(ahora)) {
      throw new ErrorDeApp(
          409, "EMERGENCIA_PASADA", "Esa emergencia ya pasó: envía una nueva si la necesitas.");
    }
    if (valida(ubicacion) == null) {
      throw new ErrorDeApp(400, "UBICACION_INVALIDA", "La ubicación llegó incompleta.");
    }
    if (!agregar(quien, aviso, ubicacion, ahora)) {
      // Hallazgo 157: si no se guardó, no se le dice «ya ve dónde estás».
      return new ResultadoEmergencia(
          "UBICACION_NO_GUARDADA",
          "El centro de control ya tiene varias ubicaciones de tu emergencia y esta no se guardó. Si"
              + " te moviste, llama a la central y di dónde estás.",
          vista(quien.agenteId(), ahora).orElse(null));
    }
    return new ResultadoEmergencia(
        "UBICACION_RECIBIDA",
        "El centro de control ya ve dónde estás.",
        vista(quien.agenteId(), ahora).orElse(null));
  }

  /** Lo que ve el agente de su emergencia más reciente (D205); vacío si no tiene. */
  @Transactional(readOnly = true)
  public Optional<EmergenciaVista> vista(long agenteId, Instant ahora) {
    return repo.ultimaDelAgente(agenteId, ahora.minus(MOSTRAR_ATENDIDA))
        .map(
            e ->
                new EmergenciaVista(
                    e.atendida() == null ? "RECIBIDA" : "ATENDIDA",
                    e.recibida().toString(),
                    e.atendida() == null ? null : e.atendida().toString(),
                    e.nota()));
  }

  /**
   * Guarda la ubicación si llegó bien y la emergencia todavía admite otra. Si el agente tiene una
   * emergencia sin atender, va a esa: es la que el centro de control tiene delante (pulsar otra vez
   * no crea otra alarma, D154).
   *
   * @return si el centro de control tiene esa ubicación (recién guardada o ya guardada antes);
   *     false si llegó incompleta o si la emergencia ya tiene todas las que admite
   */
  private boolean agregar(
      AgenteActual quien, EmergenciaRepositorio.Aviso enviada, UbicacionApp u, Instant ahora) {
    Instant horaToma = valida(u);
    if (horaToma == null) {
      return false;
    }
    EmergenciaRepositorio.Aviso aviso = repo.avisoActivo(quien.agenteId()).orElse(enviada);
    // Hallazgo 157: un reintento del celular (la respuesta no le llegó) trae la misma ubicación: no
    // se guarda otra vez ni gasta el tope de ubicaciones de la emergencia.
    if (repo.yaTieneUbicacion(aviso.id(), u.latitud(), u.longitud(), horaToma)) {
      return true;
    }
    if (repo.ubicacionesDe(aviso.id()) >= UBICACIONES_MAX) {
      return false;
    }
    String proveedor = u.proveedor() == null ? null : TextoSeguro.limpiar(u.proveedor(), 20);
    repo.guardarUbicacion(
        aviso.id(),
        u.latitud(),
        u.longitud(),
        u.precisionM(),
        horaToma,
        proveedor == null || proveedor.isEmpty() ? null : proveedor,
        Boolean.TRUE.equals(u.simulada()),
        enTurno(quien.agenteId(), ahora),
        ahora);
    return true;
  }

  /** La hora de la ubicación si está completa y es posible; null si no. */
  private static Instant valida(UbicacionApp u) {
    if (u == null || u.latitud() == null || u.longitud() == null || u.precisionM() == null) {
      return null;
    }
    double la = u.latitud();
    double lo = u.longitud();
    double p = u.precisionM();
    if (!(la >= -90 && la <= 90) || !(lo >= -180 && lo <= 180) || !(p >= 0 && p <= 100_000)) {
      return null;
    }
    try {
      return Instant.parse(u.horaToma());
    } catch (RuntimeException e) {
      return null;
    }
  }

  /**
   * Si su turno está en curso, o si marcó su llegada antes de la hora (D265): si no, la ubicación
   * la eligió enviar él (D204).
   */
  private boolean enTurno(long agenteId, Instant ahora) {
    return app.turno(agenteId, ahora)
        .map(t -> ahora.isBefore(t.fin()) && (!t.inicio().isAfter(ahora) || llego(t.relevo())))
        .orElse(false);
  }

  private static boolean llego(String relevo) {
    return "VALIDADO".equals(relevo) || "VALIDADO_CON_EXCEPCION".equals(relevo);
  }
}
