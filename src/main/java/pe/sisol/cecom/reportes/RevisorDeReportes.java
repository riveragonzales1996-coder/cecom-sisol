package pe.sisol.cecom.reportes;

import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Revisor automático: cada medio minuto busca los reportes que no llegaron a tiempo y guarda su
 * alarma. En las pruebas automáticas está apagado (las pruebas llaman al servicio con una hora
 * fija).
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(
    prefix = "cecom.reportes",
    name = "revisor",
    havingValue = "true",
    matchIfMissing = true)
public class RevisorDeReportes {

  private static final Logger LOG = LoggerFactory.getLogger(RevisorDeReportes.class);

  private final ServicioReportes reportes;
  private final Clock reloj;

  public RevisorDeReportes(ServicioReportes reportes, Clock reloj) {
    this.reportes = reportes;
    this.reloj = reloj;
  }

  @Scheduled(initialDelay = 20_000, fixedDelay = 30_000)
  public void revisar() {
    try {
      int nuevas = reportes.revisarOmitidos(reloj.instant());
      if (nuevas > 0) {
        LOG.info("Reportes omitidos: {} alarmas nuevas", nuevas);
      }
    } catch (RuntimeException e) {
      // Un fallo pasajero (por ejemplo, la base reiniciándose) no debe detener al revisor.
      LOG.warn("No se pudo revisar los reportes omitidos: {}", e.getClass().getSimpleName());
    }
  }
}
