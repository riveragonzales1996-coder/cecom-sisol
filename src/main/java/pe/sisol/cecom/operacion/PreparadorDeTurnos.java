package pe.sisol.cecom.operacion;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import pe.sisol.cecom.dominio.Turnos;

/**
 * Crea solo los puestos del turno en curso y del que está por empezar (D264). Sin su puesto, la app
 * no le muestra al agente «Reportar mi llegada» ni el sistema valida su llegada. Antes solo se
 * creaban al abrir «Sedes y relevos» en la consola: si nadie la tenía abierta, nadie podía marcar.
 */
@Component
public class PreparadorDeTurnos {

  private static final Logger LOG = LoggerFactory.getLogger(PreparadorDeTurnos.class);

  /** La llegada se puede marcar desde una hora antes del turno (D265): para entonces ya están. */
  static final Duration ANTES_DEL_TURNO = Turnos.LLEGADA_DESDE.plusMinutes(15);

  private final OperacionRepositorio repo;
  private final Turnos turnos;
  private final Clock reloj;

  public PreparadorDeTurnos(OperacionRepositorio repo, Turnos turnos, Clock reloj) {
    this.repo = repo;
    this.turnos = turnos;
    this.reloj = reloj;
  }

  /** Cada medio minuto, para que entre también quien se agrega a un turno ya empezado. */
  @Scheduled(initialDelay = 10_000, fixedDelay = 30_000)
  public void revisar() {
    try {
      int nuevos = preparar(reloj.instant());
      if (nuevos > 0) {
        LOG.info("Puestos del turno creados: {}", nuevos);
      }
    } catch (RuntimeException e) {
      // Un fallo pasajero (por ejemplo, la base reiniciándose) se reintenta en medio minuto.
      LOG.warn("No se pudo crear los puestos del turno: {}", e.getClass().getSimpleName());
    }
  }

  /** Crea los puestos que falten y devuelve cuántos creó. Los que ya existen no cambian. */
  int preparar(Instant ahora) {
    Turnos.TurnoOperativo actual = turnos.de(ahora);
    Turnos.TurnoOperativo siguiente = turnos.de(ahora.plus(ANTES_DEL_TURNO));
    int nuevos = repo.crearRelevosDelTurno(actual.fechaOperativa(), actual.turno().name());
    if (!siguiente.equals(actual)) {
      nuevos += repo.crearRelevosDelTurno(siguiente.fechaOperativa(), siguiente.turno().name());
    }
    return nuevos;
  }
}
