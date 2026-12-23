package pe.sisol.cecom.operacion;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.function.BooleanSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import pe.sisol.cecom.dominio.Turnos;

/**
 * Mira cada medio minuto los dobles turnos (D273): los autorizados que nadie marcó y ya no se
 * pueden marcar quedan sin efecto; los que terminaron sus horas antes que el turno devuelven el
 * puesto a «pendiente» (o a «sin asignar», si era una cobertura por horas), para que se vea y se
 * pueda cubrir otra vez.
 *
 * <p>Va aparte de {@link PreparadorDeTurnos}, que crea los puestos del ingreso normal: un problema
 * con un doble turno nunca debe impedir que alguien marque su llegada.
 */
@Component
public class RevisorDeDobles {

  private static final Logger LOG = LoggerFactory.getLogger(RevisorDeDobles.class);

  private final OperacionRepositorio repo;
  private final ServicioDobles dobles;
  private final Turnos turnos;
  private final Clock reloj;

  public RevisorDeDobles(
      OperacionRepositorio repo, ServicioDobles dobles, Turnos turnos, Clock reloj) {
    this.repo = repo;
    this.dobles = dobles;
    this.turnos = turnos;
    this.reloj = reloj;
  }

  @Scheduled(initialDelay = 25_000, fixedDelay = 30_000)
  public void revisar() {
    try {
      int cerrados = revisar(reloj.instant());
      if (cerrados > 0) {
        LOG.info("Dobles turnos cerrados: {}", cerrados);
      }
    } catch (RuntimeException e) {
      // Un fallo pasajero (por ejemplo, la base reiniciándose) se reintenta en medio minuto.
      LOG.warn("No se pudo revisar los dobles turnos: {}", e.getClass().getSimpleName());
    }
  }

  /**
   * Cierra los que ya terminaron a esa hora y devuelve cuántos cerró. Los puestos solo se vuelven a
   * abrir en el turno en curso: los del anterior ya no se pueden cubrir y quedan como estaban.
   */
  public int revisar(Instant ahora) {
    Turnos.TurnoOperativo actual = turnos.de(ahora);
    int cerrados = 0;
    for (Turnos.TurnoOperativo t : List.of(Turnos.anterior(actual), actual)) {
      for (OperacionRepositorio.DoblePorCerrar d : repo.sinMarcarQueYaNoSirven(t, ahora)) {
        cerrados += intentar(() -> dobles.dejarSinEfecto(d));
      }
    }
    for (OperacionRepositorio.DoblePorCerrar d : repo.doblesQueTerminaron(actual, ahora)) {
      cerrados += intentar(() -> dobles.terminar(d, ahora));
    }
    for (OperacionRepositorio.CoberturaPorCerrar c : repo.coberturasQueTerminaron(actual, ahora)) {
      cerrados += intentar(() -> dobles.terminarCobertura(c));
    }
    return cerrados;
  }

  /** Cada puesto por su lado: uno que falle no frena a los demás. */
  private static int intentar(BooleanSupplier que) {
    try {
      return que.getAsBoolean() ? 1 : 0;
    } catch (RuntimeException e) {
      LOG.warn("No se pudo cerrar un doble turno: {}", e.getClass().getSimpleName());
      return 0;
    }
  }
}
