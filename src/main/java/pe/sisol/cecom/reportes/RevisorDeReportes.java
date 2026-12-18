package pe.sisol.cecom.reportes;

import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import pe.sisol.cecom.asistencia.ServicioAsistencia;
import pe.sisol.cecom.fuerazona.ServicioFueraDeZona;
import pe.sisol.cecom.ocurrencias.ServicioOcurrencias;
import pe.sisol.cecom.retencion.ServicioRetencion;

/**
 * Revisor automático: cada medio minuto busca los reportes que no llegaron a tiempo y a los agentes
 * que no confirmaron su asistencia, y guarda sus alarmas. Una vez por hora borra las ubicaciones
 * que cumplieron su tiempo de retención (regla 8). En las pruebas automáticas está apagado (las
 * pruebas llaman a los servicios con una hora fija).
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

  /** Código de los candados de la base (p. ej. «VALIDACION_SISTEMA: …»). */
  private static final java.util.regex.Pattern CODIGO =
      java.util.regex.Pattern.compile("ERROR:\\s+([A-Z][A-Z_]{3,}):");

  private final ServicioReportes reportes;
  private final ServicioAsistencia asistencia;
  private final ServicioOcurrencias ocurrencias;
  private final ServicioRetencion retencion;
  private final ServicioFueraDeZona fueraDeZona;
  private final Clock reloj;

  public RevisorDeReportes(
      ServicioReportes reportes,
      ServicioAsistencia asistencia,
      ServicioOcurrencias ocurrencias,
      ServicioRetencion retencion,
      ServicioFueraDeZona fueraDeZona,
      Clock reloj) {
    this.reportes = reportes;
    this.asistencia = asistencia;
    this.ocurrencias = ocurrencias;
    this.retencion = retencion;
    this.fueraDeZona = fueraDeZona;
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
    try {
      // D249: agentes en servicio de los que dejó de llegar la ubicación.
      int nuevas = fueraDeZona.revisarSinUbicacion(reloj.instant());
      if (nuevas > 0) {
        LOG.info("Agentes sin señal: {} alertas nuevas", nuevas);
      }
    } catch (RuntimeException e) {
      LOG.warn("No se pudo revisar quién está sin señal: {}", e.getClass().getSimpleName());
    }
    try {
      int nuevas = asistencia.revisar(reloj.instant());
      if (nuevas > 0) {
        LOG.info("Asistencia sin confirmar: {} alertas nuevas", nuevas);
      }
    } catch (RuntimeException e) {
      LOG.warn("No se pudo revisar la asistencia: {}", e.getClass().getSimpleName());
    }
    try {
      int vaciadas = ocurrencias.vaciarFotosVencidas(reloj.instant());
      if (vaciadas > 0) {
        LOG.info("Fotos de ocurrencias vaciadas por retención: {}", vaciadas);
      }
    } catch (RuntimeException e) {
      LOG.warn("No se pudo revisar la retención de fotos: {}", e.getClass().getSimpleName());
    }
    try {
      int borradas = ocurrencias.borrarFotosSinOcurrencia(reloj.instant());
      if (borradas > 0) {
        LOG.info("Fotos de la app que nadie juntó en 24 horas, borradas: {}", borradas);
      }
    } catch (RuntimeException e) {
      LOG.warn("No se pudo borrar las fotos sin ocurrencia: {}", e.getClass().getSimpleName());
    }
  }

  /**
   * Borra las ubicaciones vencidas (más de 90 días). Corre a los 2 minutos de encender el servidor
   * y después cada hora: si la PC o el servidor estuvieron apagados, se pone al día sola.
   */
  @Scheduled(initialDelay = 120_000, fixedDelay = 3_600_000)
  public void borrarUbicacionesVencidas() {
    try {
      ServicioRetencion.Resultado r = retencion.borrarVencidas(reloj.instant());
      if (r.borradas() > 0) {
        LOG.info(
            "Ubicaciones borradas por retención ({} días): {}{}",
            r.dias(),
            r.borradas(),
            r.quedanPendientes() ? " (quedan más para la próxima hora)" : "");
      }
    } catch (RuntimeException e) {
      // Si la base rechaza un grupo, no se borra nada de ese grupo y se reintenta en una hora.
      // Hallazgo 152: se anota qué candado lo rechazó, para que no pase inadvertido.
      LOG.warn("No se pudo borrar las ubicaciones vencidas: {}", causa(e));
    }
    try {
      int borradas = retencion.borrarUbicacionesDeEmergenciaVencidas(reloj.instant());
      if (borradas > 0) {
        LOG.info("Ubicaciones de emergencias borradas por retención: {}", borradas);
      }
    } catch (RuntimeException e) {
      LOG.warn("No se pudo borrar las ubicaciones de emergencia vencidas: {}", causa(e));
    }
    try {
      int borrados = retencion.borrarIntentosDeActivacionVencidos(reloj.instant());
      if (borrados > 0) {
        LOG.info("Intentos de activación de la app borrados por retención: {}", borrados);
      }
    } catch (RuntimeException e) {
      LOG.warn("No se pudo borrar los intentos de activación vencidos: {}", causa(e));
    }
  }

  /**
   * Por qué falló, sin datos de nadie: el tipo de error, el código del candado de la base que lo
   * rechazó (si lo hay) y el código SQLState. El texto completo puede llevar valores de una fila, y
   * no se anota.
   */
  static String causa(RuntimeException e) {
    for (Throwable t = e; t != null; t = t.getCause()) {
      if (t instanceof java.sql.SQLException s) {
        java.util.regex.Matcher c = CODIGO.matcher(s.getMessage() == null ? "" : s.getMessage());
        return e.getClass().getSimpleName()
            + (c.find() ? " " + c.group(1) : "")
            + " (SQLState "
            + s.getSQLState()
            + ")";
      }
    }
    return e.getClass().getSimpleName();
  }
}
