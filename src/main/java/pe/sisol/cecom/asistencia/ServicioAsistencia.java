package pe.sisol.cecom.asistencia;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.asistencia.AsistenciaRepositorio.AlertaFila;
import pe.sisol.cecom.asistencia.AsistenciaRepositorio.Programado;
import pe.sisol.cecom.dominio.TextoSeguro;
import pe.sisol.cecom.dominio.Turnos;
import pe.sisol.cecom.registro.Bitacora;
import pe.sisol.cecom.reportes.ReporteRepositorio;

/**
 * Confirmación de asistencia (F1.7, D62 y D63). Antes de su turno, cada agente programado confirma
 * si asistirá. Si avisa que no irá, o si no responde a tiempo, el centro de control tiene una
 * alerta. Todo se decide con la hora del SERVIDOR. Esto pasa fuera del turno: solo se guarda la
 * respuesta, nunca la ubicación del agente (regla 8).
 */
@Service
public class ServicioAsistencia {

  static final String CLAVE_CONFIRMAR = "asistencia.confirmar_antes_min";
  static final String CLAVE_ALERTA = "asistencia.alerta_antes_min";
  static final String SIN_CONFIRMAR = "SIN_CONFIRMAR";
  static final String NO_ASISTIRA = "NO_ASISTIRA";
  private static final DateTimeFormatter HORA = DateTimeFormatter.ofPattern("HH:mm");

  /** estado: CONFIRMO, NO_IRA, SIN_RESPONDER o SIN_CELULAR (no se le puede pedir, D275). */
  public record Persona(String agente, String estado, String hora, String motivo) {}

  public record Grupo(String puesto, String zona, List<Persona> personas) {}

  /** estado: SIN_ATENDER, ATENDIDA o RESUELTA (el agente respondió después, o el turno empezó). */
  public record Alerta(
      long id,
      String tipo,
      String agente,
      String puesto,
      String zona,
      long minutos,
      String detalle,
      String estado,
      String atendidaPor,
      String atendidaHora,
      String nota,
      boolean puedoAtender) {}

  /**
   * @param sinCelular los que no respondieron porque no tienen celular (D275): no están en
   *     «sinResponder»
   */
  public record Resumen(
      int programados,
      int confirmaron,
      int noIran,
      int sinResponder,
      int alertasSinAtender,
      int sinCelular) {}

  public record Panel(
      String fecha,
      String turno,
      String inicio,
      String abreA,
      String alertaA,
      boolean abierta,
      int confirmarAntes,
      int alertaAntes,
      Resumen resumen,
      List<Alerta> alertas,
      List<Grupo> grupos,
      boolean puedoConfigurar) {}

  public record Resultado(boolean registrado, String mensaje) {}

  /**
   * La confirmación del próximo turno de un agente, para su app (F2.3): cuándo se abre, cuándo
   * salta la alerta y lo que respondió. Sin ubicación (regla 8).
   *
   * @param abierta si ya puede responder (desde que se abre hasta que empieza el turno)
   * @param respuesta CONFIRMO, NO_IRA o null si todavía no respondió
   */
  public record DelAgente(
      String fecha,
      String turno,
      Instant inicio,
      String puesto,
      Instant abre,
      Instant alerta,
      boolean abierta,
      String respuesta,
      Instant respondida,
      String motivo) {}

  private final AsistenciaRepositorio repo;
  private final ReporteRepositorio config;
  private final Bitacora bitacora;
  private final Turnos turnos;
  private final Clock reloj;

  public ServicioAsistencia(
      AsistenciaRepositorio repo,
      ReporteRepositorio config,
      Bitacora bitacora,
      Turnos turnos,
      Clock reloj) {
    this.repo = repo;
    this.config = config;
    this.bitacora = bitacora;
    this.turnos = turnos;
    this.reloj = reloj;
  }

  private static String hora(Instant i) {
    return HORA.format(i.atZone(Turnos.LIMA));
  }

  /** El turno que viene después del que está en curso: el que hay que confirmar. */
  public Turnos.TurnoOperativo proximo(Instant ahora) {
    return Turnos.siguiente(turnos.de(ahora));
  }

  private int confirmarAntes() {
    return config.configEntero(CLAVE_CONFIRMAR, 120);
  }

  private int alertaAntes() {
    return config.configEntero(CLAVE_ALERTA, 50);
  }

  private static void exigirVer(UsuarioActual quien) {
    if (!quien.puede("PULSO_VER")) {
      throw new ErrorDeNegocio(403, "No tienes permiso para ver la asistencia.");
    }
  }

  // ------------------------------------------------------------------ panel

  @Transactional(readOnly = true)
  public Panel panel(UsuarioActual quien) {
    return panel(quien, reloj.instant());
  }

  @Transactional(readOnly = true)
  public Panel panel(UsuarioActual quien, Instant ahora) {
    exigirVer(quien);
    Turnos.TurnoOperativo t = proximo(ahora);
    Instant inicio = turnos.inicio(t);
    int antes = confirmarAntes();
    int alerta = alertaAntes();
    Instant abre = inicio.minus(Duration.ofMinutes(antes));
    int confirmaron = 0;
    int noIran = 0;
    int sinResponder = 0;
    int sinCelular = 0;
    Map<String, Grupo> grupos = new LinkedHashMap<>();
    List<Programado> programados = repo.programados(t.fechaOperativa(), t.turno().name());
    for (Programado p : programados) {
      String estado;
      if (p.asistira() == null && p.sinCelular()) {
        estado = "SIN_CELULAR";
        sinCelular++;
      } else if (p.asistira() == null) {
        estado = "SIN_RESPONDER";
        sinResponder++;
      } else if (p.asistira()) {
        estado = "CONFIRMO";
        confirmaron++;
      } else {
        estado = "NO_IRA";
        noIran++;
      }
      grupos
          .computeIfAbsent(
              p.puesto() + "|" + p.zona(), k -> new Grupo(p.puesto(), p.zona(), new ArrayList<>()))
          .personas()
          .add(
              new Persona(
                  p.agente(),
                  estado,
                  p.respondioEn() == null ? null : hora(p.respondioEn()),
                  p.asistira() != null && !p.asistira() ? p.motivo() : null));
    }
    List<Alerta> alertas = new ArrayList<>();
    int sinAtender = 0;
    for (AlertaFila a : repo.alertas(t.fechaOperativa(), t.turno().name())) {
      String estado =
          a.atendidaEn() != null ? "ATENDIDA" : a.fin() != null ? "RESUELTA" : "SIN_ATENDER";
      if ("SIN_ATENDER".equals(estado)) {
        sinAtender++;
      }
      alertas.add(
          new Alerta(
              a.id(),
              a.tipo(),
              a.agente(),
              a.puesto(),
              a.zona(),
              Math.max(0, Duration.between(a.inicio(), ahora).toMinutes()),
              a.detalle(),
              estado,
              a.atendidaPor(),
              a.atendidaEn() == null ? null : hora(a.atendidaEn()),
              a.nota(),
              "SIN_ATENDER".equals(estado) && quien.puede("ASISTENCIA_ATENDER")));
    }
    return new Panel(
        t.fechaOperativa().toString(),
        t.turno().name(),
        hora(inicio),
        hora(abre),
        hora(inicio.minus(Duration.ofMinutes(alerta))),
        !ahora.isBefore(abre),
        antes,
        alerta,
        new Resumen(programados.size(), confirmaron, noIran, sinResponder, sinAtender, sinCelular),
        alertas,
        new ArrayList<>(grupos.values()),
        quien.puede("CONFIG_EDITAR"));
  }

  @Transactional(readOnly = true)
  public int alertasSinAtender(UsuarioActual quien) {
    exigirVer(quien);
    return repo.sinAtender();
  }

  /** La confirmación del próximo turno del agente (null si no tiene ninguno programado). */
  @Transactional(readOnly = true)
  public Optional<DelAgente> delAgente(long agenteId, Instant ahora) {
    return repo.proximoDe(agenteId, ahora)
        .map(
            p -> {
              Instant abre = p.inicio().minus(Duration.ofMinutes(confirmarAntes()));
              return new DelAgente(
                  p.fecha().toString(),
                  p.turno(),
                  p.inicio(),
                  p.puesto(),
                  abre,
                  p.inicio().minus(Duration.ofMinutes(alertaAntes())),
                  !ahora.isBefore(abre) && ahora.isBefore(p.inicio()),
                  p.asistira() == null ? null : p.asistira() ? "CONFIRMO" : "NO_IRA",
                  p.respondioEn(),
                  p.asistira() != null && !p.asistira() ? p.motivo() : null);
            });
  }

  // ------------------------------------------------------------------ respuesta del agente

  /**
   * Registra la respuesta de un agente para su próximo turno. Vale desde que se abre la
   * confirmación hasta que empieza el turno. Puede cambiar de respuesta: vale la última.
   */
  @Transactional
  public Resultado responder(
      long agenteId,
      UUID uuid,
      boolean asistira,
      String texto,
      Instant horaCelular,
      String origen,
      Instant ahora) {
    Turnos.TurnoOperativo t = proximo(ahora);
    Instant inicio = turnos.inicio(t);
    Programado p =
        repo.programados(t.fechaOperativa(), t.turno().name()).stream()
            .filter(x -> x.agenteId() == agenteId)
            .findFirst()
            .orElseThrow(
                () ->
                    ErrorDeNegocio.conflicto(
                        "Ese agente no está programado en el próximo turno: no tiene nada que"
                            + " confirmar."));
    Instant abre = inicio.minus(Duration.ofMinutes(confirmarAntes()));
    if (ahora.isBefore(abre)) {
      throw ErrorDeNegocio.conflicto(
          "Todavía no toca confirmar: se abre a las " + hora(abre) + ".");
    }
    if (!asistira && p.llegoEn() != null) {
      throw ErrorDeNegocio.conflicto(
          "La llegada a ese turno ya está registrada (a las "
              + hora(p.llegoEn())
              + "). Si tiene que irse, avisen al operador.");
    }
    String motivo = null;
    if (!asistira) {
      motivo = TextoSeguro.limpiar(texto == null ? "" : texto, 300);
      if (motivo.codePointCount(0, motivo.length()) < 5) {
        throw ErrorDeNegocio.invalido("Escribe por qué no asistirás (al menos 5 letras).");
      }
    }
    if (asistira && Boolean.TRUE.equals(p.asistira())) {
      return new Resultado(true, "La asistencia ya estaba confirmada.");
    }
    repo.guardar(
        uuid,
        p,
        t.fechaOperativa(),
        t.turno().name(),
        asistira,
        motivo,
        horaCelular,
        ahora,
        origen);
    if (asistira) {
      repo.cerrarAlerta(SIN_CONFIRMAR, p.asignacionId(), ahora);
      repo.cerrarAlerta(NO_ASISTIRA, p.asignacionId(), ahora);
      return new Resultado(
          true, "Asistencia confirmada para el turno de las " + hora(inicio) + ".");
    }
    repo.cerrarAlerta(SIN_CONFIRMAR, p.asignacionId(), ahora);
    repo.abrirAlerta(NO_ASISTIRA, p, t.fechaOperativa(), t.turno().name(), ahora, motivo);
    return new Resultado(
        true,
        "Aviso registrado: no asistirá. El centro de control ya lo ve. No reemplaza el permiso formal.");
  }

  // ------------------------------------------------------------------ alertas

  /**
   * Guarda la alerta «sin confirmar» de quien no respondió cuando faltan los minutos configurados
   * para su turno. Lo llama el revisor automático. Devuelve cuántas alertas nuevas hubo. A quien no
   * tiene celular no se le puede pedir que confirme: no hay alerta (D275).
   */
  @Transactional
  public int revisar(Instant ahora) {
    Turnos.TurnoOperativo t = proximo(ahora);
    repo.cerrarDeOtrosTurnos(t.fechaOperativa(), t.turno().name(), ahora);
    repo.cerrarDeQuienesLlegaron(t.fechaOperativa(), t.turno().name(), ahora);
    Instant limite = turnos.inicio(t).minus(Duration.ofMinutes(alertaAntes()));
    if (ahora.isBefore(limite)) {
      return 0;
    }
    int nuevas = 0;
    for (Programado p : repo.programados(t.fechaOperativa(), t.turno().name())) {
      if (p.asistira() == null && !p.sinCelular()) {
        nuevas +=
            repo.abrirAlerta(SIN_CONFIRMAR, p, t.fechaOperativa(), t.turno().name(), limite, null);
      }
    }
    return nuevas;
  }

  /** Quien atiende una alerta escribe qué se hizo. La alerta no se borra: queda como atendida. */
  @Transactional
  public String atender(UsuarioActual quien, long id, String texto) {
    String nota = notaValida(quien, texto);
    if (!atenderUna(quien, id, nota, null)) {
      throw ErrorDeNegocio.conflicto(
          "Esa alerta ya no está activa: alguien la atendió o el agente ya respondió.");
    }
    return "Alerta atendida. Quedó anotado en la bitácora.";
  }

  /** D216: varias alertas marcadas, una sola nota (las que ya no están activas se saltan). */
  @Transactional
  public String atenderVarias(UsuarioActual quien, List<Long> ids, String texto) {
    String nota = notaValida(quien, texto);
    List<Long> lista = pe.sisol.cecom.reportes.ServicioReportes.idsValidos(ids);
    int hechas = 0;
    for (Long id : lista) {
      if (atenderUna(quien, id, nota, lista.size())) {
        hechas++;
      }
    }
    int saltadas = lista.size() - hechas;
    if (hechas == 0) {
      throw ErrorDeNegocio.conflicto(
          "Esas alertas ya no están activas: alguien las atendió o los agentes respondieron.");
    }
    return (hechas == 1 ? "1 alerta atendida" : hechas + " alertas atendidas")
        + (saltadas == 0 ? "" : " (" + saltadas + " ya no estaban activas)")
        + ". Quedó anotado en la bitácora.";
  }

  private String notaValida(UsuarioActual quien, String texto) {
    if (!quien.puede("ASISTENCIA_ATENDER")) {
      throw new ErrorDeNegocio(403, "No tienes permiso para atender alertas de asistencia.");
    }
    String nota = TextoSeguro.limpiar(texto == null ? "" : texto, 300);
    if (nota.codePointCount(0, nota.length()) < 5) {
      throw ErrorDeNegocio.invalido(
          "Escribe qué se hizo (al menos 5 letras): por ejemplo, «Se le llamó: confirma que"
              + " viene» o «Se pidió un retén».");
    }
    return nota;
  }

  private boolean atenderUna(UsuarioActual quien, long id, String nota, Integer grupo) {
    AlertaFila a =
        repo.alerta(id).orElseThrow(() -> ErrorDeNegocio.noExiste("Esa alerta no existe."));
    if (a.fin() != null || repo.atender(id, quien.id(), nota, reloj.instant()) == 0) {
      return false;
    }
    Map<String, String> d = new LinkedHashMap<>();
    d.put("alerta", NO_ASISTIRA.equals(a.tipo()) ? "avisó que no asistirá" : "no confirmó");
    d.put("agente", a.agente());
    d.put("puesto", a.puesto());
    d.put("nota", nota);
    if (grupo != null) {
      d.put("atendidas_juntas", String.valueOf(grupo));
    }
    if (a.sedeId() == null) {
      bitacora.deUsuario(quien, "ALERTA_ASISTENCIA_ATENDIDA", d);
    } else {
      bitacora.deUsuario(quien, a.sedeId(), "ALERTA_ASISTENCIA_ATENDIDA", d);
    }
    return true;
  }

  // ------------------------------------------------------------------ configuración

  @Transactional
  public String configurar(UsuarioActual quien, Integer confirmar, Integer alerta) {
    if (!quien.puede("CONFIG_EDITAR")) {
      throw new ErrorDeNegocio(403, "Solo el administrador cambia los tiempos de la asistencia.");
    }
    if (confirmar == null || confirmar < 30 || confirmar > 720) {
      throw ErrorDeNegocio.invalido(
          "Los minutos para confirmar deben ser un número entero entre 30 y 720.");
    }
    if (alerta == null || alerta < 10 || alerta > 690) {
      throw ErrorDeNegocio.invalido(
          "Los minutos de la alerta deben ser un número entero entre 10 y 690.");
    }
    if (alerta >= confirmar) {
      throw ErrorDeNegocio.invalido(
          "La alerta debe saltar después de que se abra la confirmación: sus minutos deben ser"
              + " menos que los de confirmar.");
    }
    int antesConfirmar = confirmarAntes();
    int antesAlerta = alertaAntes();
    if (antesConfirmar == confirmar && antesAlerta == alerta) {
      throw ErrorDeNegocio.invalido("Esos son los valores que ya están guardados.");
    }
    config.guardarConfig(CLAVE_CONFIRMAR, confirmar, quien.id());
    config.guardarConfig(CLAVE_ALERTA, alerta, quien.id());
    Map<String, String> d = new LinkedHashMap<>();
    d.put("confirmar", antesConfirmar + " > " + confirmar + " min antes");
    d.put("alerta", antesAlerta + " > " + alerta + " min antes");
    bitacora.deUsuario(quien, "ASISTENCIA_CONFIGURADA", d);
    return "Guardado: la confirmación se abre "
        + confirmar
        + " minutos antes del turno y la alerta salta a los "
        + alerta
        + " minutos antes. Vale desde ahora.";
  }
}
