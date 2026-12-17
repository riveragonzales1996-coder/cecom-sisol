package pe.sisol.cecom.fuerazona;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.dominio.ReglasGps;
import pe.sisol.cecom.dominio.TextoSeguro;
import pe.sisol.cecom.dominio.Turnos;
import pe.sisol.cecom.registro.Bitacora;

/**
 * Alerta «salió de su puesto» (D227). Durante su turno, si un agente que ya estuvo dentro de la
 * geocerca de su sede queda fuera con varias lecturas confiables seguidas, se abre una alerta para
 * el operador, los supervisores y el administrador: solo el centro de control la ve, el agente no
 * (D229). Si vuelve, la alerta anota la hora y, si nadie la había atendido, se cierra sola.
 *
 * <p>Todo lo decide el servidor con la lectura tal como llegó (reglas 1 y 2). Las lecturas dudosas
 * no abren ni cierran nada (regla 3). En los últimos minutos del turno (cuando ya puede llegar el
 * relevo) no se abren alertas nuevas.
 *
 * <p>D246: «fuera» cuenta solo cuando es seguro (la distancia menos el margen de error del celular
 * supera el radio), y con la ubicación de la red (sin GPS) hace falta el doble de lecturas.
 *
 * <p>D247: si el celular envía una ubicación simulada (GPS falso), se abre otra alerta en el mismo
 * panel. Esa no se cierra sola ni al cambiar el turno: queda hasta que alguien la atienda.
 */
@Service
public class ServicioFueraDeZona {

  /** Desde estos minutos antes del fin del turno ya no se abren alertas (se abre el relevo). */
  static final int SIN_ALERTA_ANTES_DEL_FIN_MIN = 10;

  /**
   * D228: cada cuántos segundos envía el celular mientras se confirma una salida (ya tiene una
   * lectura fuera y falta la segunda): así la alerta llega en segundos, no en minutos.
   */
  public static final int INTERVALO_CONFIRMANDO_SEG = 30;

  /** D228: mientras la alerta sigue abierta (para saber pronto si volvió). */
  public static final int INTERVALO_ALERTA_ABIERTA_SEG = 60;

  /**
   * D247: después de atendida una alerta de ubicación simulada, si el celular sigue enviándola
   * pasado este tiempo, salta otra.
   */
  static final int SIMULADA_GRACIA_MIN = 15;

  private static final DateTimeFormatter DIA_Y_HORA = DateTimeFormatter.ofPattern("dd/MM HH:mm");

  private static final DateTimeFormatter HORA = DateTimeFormatter.ofPattern("HH:mm");

  public record Alerta(
      long id,
      String tipo,
      String agente,
      String sede,
      String zona,
      long minutos,
      String desde,
      String detalle,
      String estado,
      String volvio,
      String atendidaPor,
      String atendidaHora,
      String nota,
      boolean puedoAtender) {}

  public record Panel(
      String fecha, String turno, int lecturasParaAlertar, int sinAtender, List<Alerta> alertas) {}

  private final FueraDeZonaRepositorio repo;
  private final Bitacora bitacora;
  private final Turnos turnos;
  private final Clock reloj;

  public ServicioFueraDeZona(
      FueraDeZonaRepositorio repo, Bitacora bitacora, Turnos turnos, Clock reloj) {
    this.repo = repo;
    this.bitacora = bitacora;
    this.turnos = turnos;
    this.reloj = reloj;
  }

  private static String hora(Instant i) {
    return HORA.format(i.atZone(Turnos.LIMA));
  }

  // ------------------------------------------------------------------ cada lectura

  /**
   * Revisa una lectura recién guardada (la llama ServicioUbicacion en la misma transacción).
   *
   * @param evidencia lo que prueba esta lectura (D246)
   * @param fueraSeguidas lecturas que prueban que está fuera, seguidas, contando esta
   * @param delGps si la tomó el GPS (la de la red necesita el doble de lecturas, D246)
   * @return true si se abrió una alerta nueva
   */
  @Transactional
  public boolean revisar(
      long agenteId,
      short sedeId,
      int radioM,
      long lecturaId,
      Instant hora,
      ReglasGps.Resultado r,
      ReglasGps.Evidencia evidencia,
      int fueraSeguidas,
      boolean delGps,
      ReglasGps reglas) {
    if (evidencia == ReglasGps.Evidencia.NINGUNA) {
      return false; // regla 3: una lectura que no prueba nada no abre ni cierra nada
    }
    Turnos.TurnoOperativo t = turnos.de(hora);
    if (evidencia == ReglasGps.Evidencia.EN_PUESTO) {
      repo.anotarEnPuesto(agenteId, sedeId, hora);
      if (repo.anotarRegreso(agenteId, t.fechaOperativa(), t.turno().name(), hora) > 0) {
        Map<String, String> d = new LinkedHashMap<>();
        d.put("agente_id", String.valueOf(agenteId));
        d.put("volvio", hora(hora));
        bitacora.delSistema(sedeId, "AGENTE_VOLVIO_A_SU_PUESTO", d);
      }
      return false;
    }
    if (!reglas.debeAlertarFuera(fueraSeguidas, delGps)) {
      return false;
    }
    // Solo si ya estuvo en ESTE puesto en este turno: antes de llegar no «salió», todavía no llega
    // (eso lo ve el relevo). Un cambio de sede empieza de cero en la sede nueva.
    Instant inicio = turnos.inicio(t).minus(Duration.ofMinutes(10));
    Optional<FueraDeZonaRepositorio.EnPuesto> estuvo = repo.enPuesto(agenteId);
    if (estuvo.isEmpty()
        || estuvo.get().sedeId() != sedeId
        || estuvo.get().hora().isBefore(inicio)
        || estuvo.get().hora().isAfter(hora)) {
      return false;
    }
    Instant fin = turnos.fin(t);
    if (!hora.isBefore(fin.minus(Duration.ofMinutes(SIN_ALERTA_ANTES_DEL_FIN_MIN)))) {
      return false;
    }
    if (repo.abierta(agenteId, t.fechaOperativa(), t.turno().name()).isPresent()) {
      return false; // sigue fuera: es la misma salida
    }
    String detalle =
        "A "
            + Math.round(r.distanciaM())
            + " m de su sede (radio "
            + radioM
            + " m). Estuvo en su puesto hasta las "
            + hora(estuvo.get().hora())
            + "."
            + (delGps ? "" : " Ubicación aproximada (Wi-Fi o antenas, sin GPS).");
    Optional<Long> id =
        repo.abrir(
            FueraDeZonaRepositorio.TIPO,
            agenteId,
            sedeId,
            repo.zonaDeSede(sedeId),
            t.fechaOperativa(),
            t.turno().name(),
            hora,
            lecturaId,
            detalle);
    if (id.isEmpty()) {
      return false;
    }
    Map<String, String> d = new LinkedHashMap<>();
    d.put("alerta", String.valueOf(id.get()));
    d.put("agente_id", String.valueOf(agenteId));
    d.put("distancia_m", String.valueOf(Math.round(r.distanciaM())));
    d.put("radio_m", String.valueOf(radioM));
    bitacora.delSistema(sedeId, "AGENTE_FUERA_DE_SU_PUESTO", d);
    return true;
  }

  /**
   * D247: el celular envió una ubicación que él mismo marca como simulada (una app de «GPS falso»).
   * Se avisa al centro de control: una alerta por agente mientras nadie la atienda; atendida, si el
   * celular sigue igual pasados {@link #SIMULADA_GRACIA_MIN} minutos, salta otra. La lectura se
   * guarda tal como llegó (regla 2) y no vale para la llegada, el reporte ni la alerta de salida.
   *
   * @return true si se abrió una alerta nueva
   */
  @Transactional
  public boolean revisarSimulada(long agenteId, short sedeId, long lecturaId, Instant hora) {
    if (repo.simuladaVigente(agenteId, hora.minus(Duration.ofMinutes(SIMULADA_GRACIA_MIN)))) {
      return false;
    }
    Turnos.TurnoOperativo t = turnos.de(hora);
    Optional<Long> id =
        repo.abrir(
            FueraDeZonaRepositorio.TIPO_SIMULADA,
            agenteId,
            sedeId,
            repo.zonaDeSede(sedeId),
            t.fechaOperativa(),
            t.turno().name(),
            hora,
            lecturaId,
            "Su celular envía una ubicación simulada (GPS falso). Mientras siga así, su llegada y"
                + " sus reportes no valen.");
    if (id.isEmpty()) {
      return false;
    }
    Map<String, String> d = new LinkedHashMap<>();
    d.put("alerta", String.valueOf(id.get()));
    d.put("agente_id", String.valueOf(agenteId));
    bitacora.delSistema(sedeId, "UBICACION_SIMULADA_DETECTADA", d);
    return true;
  }

  /**
   * D228: cada cuántos segundos debe enviar el celular. Si el agente ya estuvo en su puesto y
   * salió, más seguido: 30 s hasta confirmar la salida (la segunda lectura fuera) y 60 s mientras
   * la alerta siga abierta. En su puesto (o antes de llegar) vale el intervalo normal.
   *
   * @param sedeId la sede contra la que se mide al agente ahora
   * @param normal el intervalo de Configuración
   */
  @Transactional(readOnly = true)
  public int intervaloSeg(long agenteId, short sedeId, Instant ahora, int normal) {
    Turnos.TurnoOperativo t = turnos.de(ahora);
    if (repo.abierta(agenteId, t.fechaOperativa(), t.turno().name()).isPresent()) {
      return Math.min(normal, INTERVALO_ALERTA_ABIERTA_SEG);
    }
    Instant fin = turnos.fin(t);
    if (ahora.isBefore(fin.minus(Duration.ofMinutes(SIN_ALERTA_ANTES_DEL_FIN_MIN)))
        && repo.fueraTrasEstarEnPuesto(
            agenteId, sedeId, turnos.inicio(t).minus(Duration.ofMinutes(10)))) {
      return Math.min(normal, INTERVALO_CONFIRMANDO_SEG);
    }
    return normal;
  }

  // ------------------------------------------------------------------ consola

  private static void exigirVer(UsuarioActual quien) {
    if (!quien.puede("PULSO_VER")) {
      throw new ErrorDeNegocio(403, "No tienes permiso para ver estas alertas.");
    }
  }

  /** La hora; con el día delante si no es de hoy (una ubicación simulada sin atender de ayer). */
  private static String desde(Instant inicio, Instant ahora) {
    boolean hoy =
        inicio.atZone(Turnos.LIMA).toLocalDate().equals(ahora.atZone(Turnos.LIMA).toLocalDate());
    return hoy ? hora(inicio) : DIA_Y_HORA.format(inicio.atZone(Turnos.LIMA));
  }

  @Transactional
  public Panel panel(UsuarioActual quien) {
    exigirVer(quien);
    Instant ahora = reloj.instant();
    Turnos.TurnoOperativo t = turnos.de(ahora);
    repo.cerrarDeOtrosTurnos(t.fechaOperativa(), t.turno().name(), ahora);
    List<Alerta> lista = new ArrayList<>();
    int sinAtender = 0;
    boolean puede = quien.puede("ALERTA_SILENCIAR");
    for (FueraDeZonaRepositorio.AlertaFila a : repo.alertas(t.fechaOperativa(), t.turno().name())) {
      String estado =
          a.atendidaEn() != null ? "ATENDIDA" : a.fin() != null ? "VOLVIO" : "SIN_ATENDER";
      if ("SIN_ATENDER".equals(estado)) {
        sinAtender++;
      }
      lista.add(
          new Alerta(
              a.id(),
              a.tipo(),
              a.agente(),
              a.sede(),
              a.zona(),
              Math.max(0, Duration.between(a.inicio(), ahora).toMinutes()),
              desde(a.inicio(), ahora),
              a.detalle(),
              estado,
              a.regresoEn() == null ? null : hora(a.regresoEn()),
              a.atendidaPor(),
              a.atendidaEn() == null ? null : hora(a.atendidaEn()),
              a.nota(),
              "SIN_ATENDER".equals(estado) && puede));
    }
    return new Panel(
        t.fechaOperativa().toString(),
        t.turno().name(),
        repo.lecturasParaAlertar(),
        sinAtender,
        lista);
  }

  @Transactional
  public int sinAtender(UsuarioActual quien) {
    exigirVer(quien);
    Instant ahora = reloj.instant();
    Turnos.TurnoOperativo t = turnos.de(ahora);
    repo.cerrarDeOtrosTurnos(t.fechaOperativa(), t.turno().name(), ahora);
    return repo.sinAtender();
  }

  @Transactional
  public String atender(UsuarioActual quien, long id, String texto) {
    String nota = notaValida(quien, texto);
    if (!atenderUna(quien, id, nota, null)) {
      throw ErrorDeNegocio.conflicto(
          "Esa alerta ya no está activa: alguien la atendió o el agente ya volvió a su puesto.");
    }
    return "Alerta atendida. Quedó anotado en la bitácora.";
  }

  /** D216: varias marcadas, una sola nota (las que ya no están activas se saltan). */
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
          "Esas alertas ya no están activas: alguien las atendió o los agentes ya volvieron.");
    }
    return (hechas == 1 ? "1 alerta atendida" : hechas + " alertas atendidas")
        + (saltadas == 0 ? "" : " (" + saltadas + " ya no estaban activas)")
        + ". Quedó anotado en la bitácora.";
  }

  private static String notaValida(UsuarioActual quien, String texto) {
    if (!quien.puede("ALERTA_SILENCIAR")) {
      throw new ErrorDeNegocio(403, "No tienes permiso para atender alertas.");
    }
    String nota = TextoSeguro.limpiar(texto == null ? "" : texto, 300);
    if (nota.codePointCount(0, nota.length()) < 5) {
      throw ErrorDeNegocio.invalido(
          "Escribe qué se hizo (al menos 5 letras): por ejemplo, «Se le llamó: fue a comprar"
              + " agua, ya regresa».");
    }
    return nota;
  }

  private boolean atenderUna(UsuarioActual quien, long id, String nota, Integer grupo) {
    FueraDeZonaRepositorio.AlertaFila a =
        repo.alerta(id).orElseThrow(() -> ErrorDeNegocio.noExiste("Esa alerta no existe."));
    if (a.fin() != null || repo.atender(id, quien.id(), nota, reloj.instant()) == 0) {
      return false;
    }
    boolean simulada = FueraDeZonaRepositorio.TIPO_SIMULADA.equals(a.tipo());
    Map<String, String> d = new LinkedHashMap<>();
    d.put("alerta", simulada ? "ubicación simulada" : "salió de su puesto");
    d.put("agente", a.agente());
    d.put("sede", a.sede());
    d.put("nota", nota);
    if (grupo != null) {
      d.put("atendidas_juntas", String.valueOf(grupo));
    }
    bitacora.deUsuario(
        quien,
        a.sedeId(),
        simulada ? "ALERTA_UBICACION_SIMULADA_ATENDIDA" : "ALERTA_FUERA_DE_PUESTO_ATENDIDA",
        d);
    return true;
  }
}
