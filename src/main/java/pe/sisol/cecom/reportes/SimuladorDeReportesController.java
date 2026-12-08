package pe.sisol.cecom.reportes;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.dominio.Turnos;

/**
 * Simulador de reportes (SOLO en la PC de pruebas, mientras no existe la app): envía el reporte de
 * un agente ficticio, o de todos los que están en servicio. El reporte pasa por las mismas reglas
 * que pasará el de la app: para que se acepte, antes hay que simular una lectura «dentro».
 */
@RestController
@ConditionalOnProperty(prefix = "cecom.simulador", name = "habilitado", havingValue = "true")
@PreAuthorize("hasAuthority('ASIGNACIONES_EDITAR')")
public class SimuladorDeReportesController {

  public record Pedido(Long agenteId) {}

  private final ServicioReportes reportes;
  private final ReporteRepositorio repo;
  private final Turnos turnos;
  private final Clock reloj;

  public SimuladorDeReportesController(
      ServicioReportes reportes, ReporteRepositorio repo, Turnos turnos, Clock reloj) {
    this.reportes = reportes;
    this.repo = repo;
    this.turnos = turnos;
    this.reloj = reloj;
  }

  @PostMapping("/api/v1/simulador/reportes")
  public Map<String, String> enviar(@RequestBody Pedido p) {
    Instant ahora = reloj.instant();
    if (p.agenteId() != null) {
      ServicioReportes.Resultado r =
          reportes.registrar(p.agenteId(), UUID.randomUUID(), ahora, "SIMULADOR", ahora);
      return Map.of("mensaje", r.mensaje());
    }
    Turnos.TurnoOperativo t = turnos.de(ahora);
    List<ReporteRepositorio.EnServicio> todos =
        repo.enServicio(
            t.fechaOperativa(), t.turno().name(), turnos.inicio(t), turnos.fin(t));
    if (todos.isEmpty()) {
      throw ErrorDeNegocio.conflicto(
          "No hay ningún agente en servicio: primero valida relevos en «Sedes y relevos».");
    }
    int aceptados = 0;
    int rechazados = 0;
    String motivo = null;
    for (ReporteRepositorio.EnServicio e : todos) {
      // Si no hay ronda abierta, el servicio lo dice con un error: es igual para todos.
      ServicioReportes.Resultado r =
          reportes.registrar(e.agenteId(), UUID.randomUUID(), ahora, "SIMULADOR", ahora);
      if (r.aceptado()) {
        aceptados++;
      } else {
        rechazados++;
        motivo = r.mensaje();
      }
    }
    return Map.of(
        "mensaje",
        "Reportes enviados: "
            + aceptados
            + " aceptados y "
            + rechazados
            + " rechazados."
            + (motivo == null ? "" : " Último rechazo: " + motivo));
  }
}
