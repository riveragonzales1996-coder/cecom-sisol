package pe.sisol.cecom.emergencia;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.dominio.Geo;
import pe.sisol.cecom.dominio.TextoSeguro;
import pe.sisol.cecom.dominio.Turnos;
import pe.sisol.cecom.emergencia.EmergenciaRepositorio.Agente;
import pe.sisol.cecom.emergencia.EmergenciaRepositorio.Fila;
import pe.sisol.cecom.operacion.OperacionRepositorio;
import pe.sisol.cecom.operacion.ServicioUbicacion;
import pe.sisol.cecom.registro.Bitacora;

/**
 * Emergencias (F1.8, D150 a D153). Cuando un agente pulsa «emergencia», el aviso le llega a todos a
 * la vez (administrador, supervisores y operador) y suena en la consola hasta que alguien lo
 * atiende escribiendo qué se hizo. Una emergencia nunca se rechaza por estar fuera de turno. Se
 * enlaza la última lectura que el celular ya había enviado en su turno, si la hay (D154); desde la
 * app, además, la ubicación de ese momento: en turno siempre, fuera de turno solo si el agente lo
 * elige (D204). Ninguna ubicación se mueve ni se corrige (regla 2).
 */
@Service
public class ServicioEmergencias {

  static final int TEXTO_MAX = 300;
  private static final Duration LECTURA_RECIENTE = Duration.ofMinutes(10);
  private static final Duration HISTORIA = Duration.ofHours(24);
  private static final DateTimeFormatter HORA = DateTimeFormatter.ofPattern("dd/MM HH:mm");

  /**
   * Una emergencia que salió tarde (sin señal, D208) muestra cuándo la pulsó el agente, según su
   * celular (hallazgo 115): si llegó al menos 2 minutos después. Con más de 40 minutos de
   * diferencia la hora de su celular no es creíble (la app deja de enviarla a los 30) y no se
   * muestra.
   */
  private static final Duration PULSADA_DESDE = Duration.ofMinutes(2);

  private static final Duration PULSADA_HASTA = Duration.ofMinutes(40);

  public record Emergencia(
      long id,
      String agente,
      String sede,
      String zona,
      String texto,
      String hora,
      long minutos,
      boolean atendida,
      String atendidaPor,
      String atendidaHora,
      String nota,
      UbicacionVista ubicacion,
      String pulsada) {}

  /**
   * Dónde estaba el agente (solo para quien puede ver ubicaciones; cada consulta queda en el
   * registro de accesos).
   *
   * @param distanciaSedeM a cuántos metros de su sede (null si no tiene sede)
   * @param enTurno false si la envió fuera de su turno porque él lo eligió (D204)
   * @param fuente ENVIADA (con la emergencia) o TURNO (la última de su turno, D154)
   */
  public record UbicacionVista(
      double latitud,
      double longitud,
      double precisionM,
      String hora,
      long minutos,
      Long distanciaSedeM,
      boolean enTurno,
      String fuente) {}

  public record Panel(List<Emergencia> activas, List<Emergencia> atendidas, boolean puedoAtender) {}

  /**
   * @param avisoId el aviso guardado (null si era un reintento ya registrado)
   */
  public record Resultado(boolean nueva, String mensaje, Long avisoId) {}

  /** Recurso del registro de accesos a ubicaciones (regla 8). */
  static final String RECURSO_UBICACION = "EMERGENCIAS";

  private final EmergenciaRepositorio repo;
  private final ServicioUbicacion ubicacion;
  private final OperacionRepositorio operacion;
  private final Bitacora bitacora;
  private final Clock reloj;

  public ServicioEmergencias(
      EmergenciaRepositorio repo,
      ServicioUbicacion ubicacion,
      OperacionRepositorio operacion,
      Bitacora bitacora,
      Clock reloj) {
    this.repo = repo;
    this.ubicacion = ubicacion;
    this.operacion = operacion;
    this.bitacora = bitacora;
    this.reloj = reloj;
  }

  private static String hora(Instant i) {
    return HORA.format(i.atZone(Turnos.LIMA));
  }

  /**
   * Recibe la emergencia de un agente. Si ya tiene una sin atender, el aviso nuevo se guarda pero
   * no se crea otra alarma (el centro de control ya la tiene delante).
   */
  @Transactional
  public Resultado recibir(long agenteId, UUID uuid, String texto, Instant horaCelular) {
    Instant ahora = reloj.instant();
    Agente a =
        repo.agente(agenteId).orElseThrow(() -> ErrorDeNegocio.noExiste("Ese agente no existe."));
    String t = TextoSeguro.limpiar(texto == null ? "" : texto, TEXTO_MAX);
    if (t.isEmpty()) {
      t = "Emergencia (sin texto)";
    }
    // La sede: donde le toca estar ahora, también si se queda en doble turno y todavía no lo marca
    // (D273); si está fuera de turno, la de su puesto habitual.
    Short sedeId =
        ubicacion
            .objetivo(agenteId, ahora)
            .or(() -> ubicacion.doblePorMarcar(agenteId, ahora))
            .map(OperacionRepositorio.Objetivo::sedeId)
            .orElse(a.sedeId());
    short zonaId = sedeId == null ? a.zonaId() : repo.zonaDeSede(sedeId);
    Long lectura = repo.lecturaReciente(agenteId, ahora.minus(LECTURA_RECIENTE)).orElse(null);
    Long aviso =
        repo.guardarAviso(uuid, agenteId, sedeId, t, lectura, horaCelular, ahora).orElse(null);
    if (aviso == null) {
      return new Resultado(false, "Ese aviso ya estaba registrado.", null);
    }
    if (repo.tieneActiva(agenteId)) {
      return new Resultado(
          false, "El centro de control ya tiene tu emergencia y la está atendiendo.", aviso);
    }
    repo.crearAlerta(aviso, agenteId, sedeId, zonaId, t, ahora);
    Map<String, String> d = new LinkedHashMap<>();
    d.put("agente", a.nombre());
    d.put("texto", t);
    bitacora.delSistema(sedeId, "EMERGENCIA_RECIBIDA", d);
    return new Resultado(true, "Emergencia enviada al centro de control.", aviso);
  }

  /**
   * Las emergencias sin atender (todas) y las atendidas en las últimas 24 horas. La ubicación solo
   * la ve quien puede ver ubicaciones (D134), y su consulta queda registrada (regla 8).
   */
  @Transactional
  public Panel panel(UsuarioActual quien) {
    if (!quien.puede("PULSO_VER")) {
      throw new ErrorDeNegocio(403, "No tienes permiso para ver las emergencias.");
    }
    Instant ahora = reloj.instant();
    boolean veUbicaciones = quien.puede("TELEMETRIA_VER");
    boolean mostroUbicacion = false;
    List<Emergencia> activas = new ArrayList<>();
    List<Emergencia> atendidas = new ArrayList<>();
    for (Fila f : repo.recientes(ahora.minus(HISTORIA))) {
      boolean atendida = f.atendidaEn() != null;
      UbicacionVista u = veUbicaciones ? ubicacionVista(f, ahora) : null;
      mostroUbicacion |= u != null;
      Emergencia e =
          new Emergencia(
              f.id(),
              f.agente(),
              f.sede(),
              f.zona(),
              f.texto(),
              hora(f.inicio()),
              Math.max(0, Duration.between(f.inicio(), ahora).toMinutes()),
              atendida,
              f.atendidaPor(),
              atendida ? hora(f.atendidaEn()) : null,
              f.nota(),
              u,
              pulsada(f.pulsada(), f.inicio()));
      (atendida ? atendidas : activas).add(e);
    }
    if (mostroUbicacion) {
      operacion.registrarAccesoUbicacion(quien.id(), RECURSO_UBICACION, null);
    }
    return new Panel(activas, atendidas, quien.puede("EMERGENCIA_ATENDER"));
  }

  /** «dd/MM HH:mm» si la pulsó bastante antes de que llegara (hallazgo 115); si no, null. */
  static String pulsada(Instant pulsada, Instant recibida) {
    if (pulsada == null || recibida == null) {
      return null;
    }
    Duration antes = Duration.between(pulsada, recibida);
    if (antes.compareTo(PULSADA_DESDE) < 0 || antes.compareTo(PULSADA_HASTA) > 0) {
      return null;
    }
    return hora(pulsada);
  }

  private static UbicacionVista ubicacionVista(Fila f, Instant ahora) {
    EmergenciaRepositorio.Ubicacion u = f.ubicacion();
    if (u == null) {
      return null;
    }
    Long distancia =
        f.sedeLatitud() == null || f.sedeLongitud() == null
            ? null
            : Math.round(
                Geo.distanciaMetros(u.latitud(), u.longitud(), f.sedeLatitud(), f.sedeLongitud()));
    return new UbicacionVista(
        u.latitud(),
        u.longitud(),
        u.precisionM(),
        hora(u.hora()),
        Math.max(0, Duration.between(u.hora(), ahora).toMinutes()),
        distancia,
        u.enTurno(),
        u.fuente());
  }

  /** Quien atiende escribe qué se hizo. La emergencia no se borra: queda como atendida. */
  @Transactional
  public String atender(UsuarioActual quien, long id, String texto) {
    if (!quien.puede("EMERGENCIA_ATENDER")) {
      throw new ErrorDeNegocio(403, "No tienes permiso para atender emergencias.");
    }
    String nota = TextoSeguro.limpiar(texto == null ? "" : texto, 300);
    if (nota.codePointCount(0, nota.length()) < 5) {
      throw ErrorDeNegocio.invalido(
          "Escribe qué se hizo (al menos 5 letras): por ejemplo, «Se llamó a la policía y al"
              + " supervisor; el agente está bien».");
    }
    Fila f =
        repo.emergencia(id).orElseThrow(() -> ErrorDeNegocio.noExiste("Esa emergencia no existe."));
    if (f.atendidaEn() != null || repo.atender(id, quien.id(), nota, reloj.instant()) == 0) {
      throw ErrorDeNegocio.conflicto("Esa emergencia ya fue atendida.");
    }
    Map<String, String> d = new LinkedHashMap<>();
    d.put("agente", f.agente());
    d.put("nota", nota);
    if (f.sedeId() == null) {
      bitacora.deUsuario(quien, "EMERGENCIA_ATENDIDA", d);
    } else {
      bitacora.deUsuario(quien, f.sedeId(), "EMERGENCIA_ATENDIDA", d);
    }
    return "Emergencia atendida. Quedó anotado en la bitácora.";
  }
}
