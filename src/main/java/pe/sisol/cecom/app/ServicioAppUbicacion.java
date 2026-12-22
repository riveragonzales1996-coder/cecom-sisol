package pe.sisol.cecom.app;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.dominio.EstadoCelular;
import pe.sisol.cecom.dominio.Turnos;
import pe.sisol.cecom.fuerazona.ServicioFueraDeZona;
import pe.sisol.cecom.operacion.OperacionRepositorio;
import pe.sisol.cecom.operacion.ServicioUbicacion;

/**
 * Ubicaciones que envía la app durante el turno (F2.2). Cada lectura se guarda tal como llegó
 * (regla 2); el servidor la clasifica con SU hora (D168). Solo se aceptan si el agente aceptó el
 * aviso de uso de la ubicación y solo durante su turno (regla 8).
 */
@Service
public class ServicioAppUbicacion {

  /** Como máximo se reciben estas lecturas por envío (la app guarda el resto para el siguiente). */
  public static final int MAX_POR_ENVIO = 50;

  /** Una lectura tal como la envía la app. */
  public record LecturaApp(
      String uuid,
      Double latitud,
      Double longitud,
      Double precision,
      Integer bateria,
      String horaCelular,
      Long edadMs,
      Integer secuencia,
      Boolean simulada,
      String proveedor) {}

  /**
   * Estado del celular que la app envía junto con sus ubicaciones (o solo, si no tiene ubicaciones
   * que enviar, por ejemplo con el GPS apagado).
   *
   * @param permiso PRECISA, APROXIMADA o NINGUNO
   */
  public record EstadoDelCelular(
      Boolean gpsActivo, String permiso, Boolean ahorroBateria, String version) {}

  /**
   * Qué pasó con el envío.
   *
   * @param seguir si la app debe seguir enviando (el agente está en su turno o por empezarlo)
   * @param intervaloSeg cada cuántos segundos enviar
   * @param finTurno cuándo termina su turno (hora del servidor), o null
   */
  public record Recibido(
      int aceptadas,
      int repetidas,
      int descartadas,
      boolean seguir,
      int intervaloSeg,
      String finTurno) {}

  private static final Pattern PROVEEDOR = Pattern.compile("^[a-z_]{1,20}$");
  private static final Pattern VERSION = Pattern.compile("^[0-9A-Za-z.+-]{1,20}$");
  private static final long EDAD_MAX_MS = 86_400_000L;

  private final ServicioUbicacion ubicacion;
  private final AppRepositorio repo;
  private final ServicioFueraDeZona fueraDeZona;
  private final Turnos turnos;
  private final Clock reloj;

  public ServicioAppUbicacion(
      ServicioUbicacion ubicacion,
      AppRepositorio repo,
      ServicioFueraDeZona fueraDeZona,
      Turnos turnos,
      Clock reloj) {
    this.ubicacion = ubicacion;
    this.repo = repo;
    this.fueraDeZona = fueraDeZona;
    this.turnos = turnos;
    this.reloj = reloj;
  }

  /** Regla 8: sin el aviso aceptado no se recibe ninguna ubicación. */
  public void exigirAviso(AgenteActual quien, Instant ahora) {
    boolean acepto =
        repo.avisoVigente(ahora)
            .flatMap(a -> repo.respuesta(quien.agenteId(), a.version()))
            .map(AppRepositorio.Respuesta::aceptado)
            .orElse(false);
    if (!acepto) {
      throw new ErrorDeApp(
          409,
          "AVISO_PENDIENTE",
          "Para enviar tu ubicación primero tienes que aceptar el aviso de uso de la ubicación.");
    }
  }

  @Transactional
  public Recibido recibir(
      AgenteActual quien, List<LecturaApp> lecturas, EstadoDelCelular celular, Instant ahora) {
    exigirAviso(quien, ahora);
    List<LecturaApp> lista = lecturas == null ? List.of() : lecturas;
    if ((lista.isEmpty() && celular == null) || lista.size() > MAX_POR_ENVIO) {
      throw new ErrorDeApp(
          400,
          "DATOS_INCOMPLETOS",
          "Envía hasta " + MAX_POR_ENVIO + " ubicaciones a la vez, o el estado del celular.");
    }
    if (celular != null) {
      repo.anotarEstadoCelular(
          quien.celularId(),
          celular.gpsActivo(),
          celular.permiso() != null && EstadoCelular.PERMISOS.contains(celular.permiso())
              ? celular.permiso()
              : null,
          celular.ahorroBateria(),
          celular.version() != null && VERSION.matcher(celular.version()).matches()
              ? celular.version()
              : null);
    }
    int aceptadas = 0;
    int repetidas = 0;
    int descartadas = 0;
    for (LecturaApp l : lista) {
      ServicioUbicacion.Recepcion r = guardar(quien, l);
      if (r == ServicioUbicacion.Recepcion.NUEVA) {
        aceptadas++;
      } else if (r == ServicioUbicacion.Recepcion.REPETIDA) {
        repetidas++;
      } else {
        descartadas++;
      }
    }
    // D265: se decide con la hora de después de guardar. Si una de estas lecturas prueba que ya
    // entregó su puesto y se fue, su celular deja de enviar desde esta misma respuesta (regla 8).
    Instant despues = reloj.instant();
    Optional<OperacionRepositorio.Objetivo> objetivo =
        ubicacion.objetivo(quien.agenteId(), despues);
    // D265: a quien ya marcó su llegada antes de tiempo se le dice cuándo termina ese turno, para
    // que su celular siga enviando; a quien todavía no llega, solo desde 10 minutos antes.
    Instant empiezaHasta =
        despues.plus(objetivo.isPresent() ? Turnos.LLEGADA_DESDE : Duration.ofMinutes(10));
    int normal = repo.entero("gps.intervalo_envio_seg", 120);
    // Hallazgo U2: quien cubre un puesto por un doble turno autorizado no tiene asignación en ese
    // turno, así que ninguna da la hora de fin. Se le sigue hasta que termina el turno en curso
    // (es la frontera de ServicioUbicacion.objetivo), y esa es la hora que recibe su celular: sin
    // ella no dejaría de tomar ubicaciones si se queda sin señal al terminar (regla 8).
    String finTurno =
        repo.turno(quien.agenteId(), despues)
            .filter(t -> !t.inicio().isAfter(empiezaHasta))
            .map(AppRepositorio.Turno::fin)
            .or(() -> objetivo.map(o -> turnos.fin(turnos.de(despues))))
            .map(Instant::toString)
            .orElse(null);
    return new Recibido(
        aceptadas,
        repetidas,
        descartadas,
        objetivo.isPresent(),
        // D228: si salió de su puesto, el celular envía más seguido hasta confirmar o volver.
        objetivo
            .map(o -> fueraDeZona.intervaloSeg(quien.agenteId(), o.sedeId(), despues, normal))
            .orElse(normal),
        finTurno);
  }

  /**
   * Una lectura mal formada no detiene el envío: se descarta (la app la quita de su cola), porque
   * reenviarla no la arreglaría.
   */
  private ServicioUbicacion.Recepcion guardar(AgenteActual quien, LecturaApp l) {
    if (l == null
        || l.uuid() == null
        || l.latitud() == null
        || l.longitud() == null
        || l.precision() == null
        || l.horaCelular() == null) {
      return ServicioUbicacion.Recepcion.FUERA_DE_TURNO;
    }
    UUID uuid;
    Instant horaCelular;
    try {
      uuid = UUID.fromString(l.uuid());
      horaCelular = Instant.parse(l.horaCelular());
    } catch (RuntimeException e) {
      return ServicioUbicacion.Recepcion.FUERA_DE_TURNO;
    }
    Integer edad =
        l.edadMs() == null || l.edadMs() < 0 || l.edadMs() > EDAD_MAX_MS
            ? null
            : Integer.valueOf(l.edadMs().intValue());
    Integer secuencia = l.secuencia() == null || l.secuencia() < 0 ? null : l.secuencia();
    String proveedor =
        l.proveedor() != null && PROVEEDOR.matcher(l.proveedor()).matches() ? l.proveedor() : null;
    try {
      // Se comprueba ANTES de entrar al servicio: un error adentro anularía todo el envío.
      ServicioUbicacion.validar(l.latitud(), l.longitud(), l.precision(), l.bateria());
    } catch (IllegalArgumentException e) {
      return ServicioUbicacion.Recepcion.FUERA_DE_TURNO;
    }
    return ubicacion.registrarDeApp(
        uuid,
        quien.agenteId(),
        l.latitud(),
        l.longitud(),
        l.precision(),
        l.bateria(),
        horaCelular,
        new OperacionRepositorio.DatosApp(
            edad, secuencia, Boolean.TRUE.equals(l.simulada()), proveedor, quien.celularId()));
  }
}
