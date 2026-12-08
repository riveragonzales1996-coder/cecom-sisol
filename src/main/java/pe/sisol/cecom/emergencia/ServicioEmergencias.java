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
 * atiende escribiendo qué se hizo. Una emergencia nunca se rechaza por estar fuera de turno. No se
 * pide ni se mueve ninguna ubicación: solo se enlaza la última lectura que el celular ya había
 * enviado en su turno, si la hay.
 */
@Service
public class ServicioEmergencias {

  static final int TEXTO_MAX = 300;
  private static final Duration LECTURA_RECIENTE = Duration.ofMinutes(10);
  private static final Duration HISTORIA = Duration.ofHours(24);
  private static final DateTimeFormatter HORA = DateTimeFormatter.ofPattern("dd/MM HH:mm");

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
      String nota) {}

  public record Panel(List<Emergencia> activas, List<Emergencia> atendidas, boolean puedoAtender) {}

  public record Resultado(boolean nueva, String mensaje) {}

  private final EmergenciaRepositorio repo;
  private final ServicioUbicacion ubicacion;
  private final Bitacora bitacora;
  private final Clock reloj;

  public ServicioEmergencias(
      EmergenciaRepositorio repo, ServicioUbicacion ubicacion, Bitacora bitacora, Clock reloj) {
    this.repo = repo;
    this.ubicacion = ubicacion;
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
    // La sede: donde le toca estar ahora; si está fuera de turno, la de su puesto habitual.
    Short sedeId =
        ubicacion
            .objetivo(agenteId, ahora)
            .map(OperacionRepositorio.Objetivo::sedeId)
            .orElse(a.sedeId());
    short zonaId = sedeId == null ? a.zonaId() : repo.zonaDeSede(sedeId);
    Long lectura = repo.lecturaReciente(agenteId, ahora.minus(LECTURA_RECIENTE)).orElse(null);
    Long aviso =
        repo.guardarAviso(uuid, agenteId, sedeId, t, lectura, horaCelular, ahora).orElse(null);
    if (aviso == null) {
      return new Resultado(false, "Ese aviso ya estaba registrado.");
    }
    if (repo.tieneActiva(agenteId)) {
      return new Resultado(
          false, "El centro de control ya tiene tu emergencia y la está atendiendo.");
    }
    repo.crearAlerta(aviso, agenteId, sedeId, zonaId, t, ahora);
    Map<String, String> d = new LinkedHashMap<>();
    d.put("agente", a.nombre());
    d.put("texto", t);
    bitacora.delSistema(sedeId, "EMERGENCIA_RECIBIDA", d);
    return new Resultado(true, "Emergencia enviada al centro de control.");
  }

  /** Las emergencias sin atender (todas) y las atendidas en las últimas 24 horas. */
  @Transactional(readOnly = true)
  public Panel panel(UsuarioActual quien) {
    if (!quien.puede("PULSO_VER")) {
      throw new ErrorDeNegocio(403, "No tienes permiso para ver las emergencias.");
    }
    Instant ahora = reloj.instant();
    List<Emergencia> activas = new ArrayList<>();
    List<Emergencia> atendidas = new ArrayList<>();
    for (Fila f : repo.recientes(ahora.minus(HISTORIA))) {
      boolean atendida = f.atendidaEn() != null;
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
              f.nota());
      (atendida ? atendidas : activas).add(e);
    }
    return new Panel(activas, atendidas, quien.puede("EMERGENCIA_ATENDER"));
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
