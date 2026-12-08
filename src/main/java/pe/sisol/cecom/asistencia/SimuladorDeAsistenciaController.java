package pe.sisol.cecom.asistencia;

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
 * Simulador de la confirmación de asistencia (SOLO en la PC de pruebas, mientras no existe la app):
 * envía la respuesta de un agente ficticio del próximo turno, confirma a todos los que faltan menos
 * a algunos (para ver la alerta), o hace que uno avise que no irá. Pasa por las mismas reglas que
 * pasará la app.
 */
@RestController
@ConditionalOnProperty(prefix = "cecom.simulador", name = "habilitado", havingValue = "true")
@PreAuthorize("hasAuthority('ASIGNACIONES_EDITAR')")
public class SimuladorDeAsistenciaController {

  public record Pedido(Long agenteId, Boolean asistira, String motivo, Integer dejarSinResponder) {}

  private final ServicioAsistencia asistencia;
  private final AsistenciaRepositorio repo;
  private final Clock reloj;

  public SimuladorDeAsistenciaController(
      ServicioAsistencia asistencia, AsistenciaRepositorio repo, Clock reloj) {
    this.asistencia = asistencia;
    this.repo = repo;
    this.reloj = reloj;
  }

  @PostMapping("/api/v1/simulador/asistencia")
  public Map<String, String> enviar(@RequestBody Pedido p) {
    Instant ahora = reloj.instant();
    boolean asistira = p.asistira() == null || p.asistira();
    if (p.agenteId() != null) {
      ServicioAsistencia.Resultado r =
          asistencia.responder(
              p.agenteId(), UUID.randomUUID(), asistira, p.motivo(), ahora, "SIMULADOR", ahora);
      return Map.of("mensaje", r.mensaje());
    }
    Turnos.TurnoOperativo t = asistencia.proximo(ahora);
    List<AsistenciaRepositorio.Programado> faltan =
        repo.programados(t.fechaOperativa(), t.turno().name()).stream()
            .filter(x -> x.asistira() == null)
            .toList();
    if (faltan.isEmpty()) {
      throw ErrorDeNegocio.conflicto(
          "No queda nadie por responder en el próximo turno (o no hay nadie programado: pulsa"
              + " «Crear turno de prueba»).");
    }
    if (!asistira) {
      // Sin agente indicado: el primero que falta avisa que no irá.
      String motivo =
          p.motivo() == null || p.motivo().isBlank()
              ? "Motivo de prueba del simulador: asunto familiar"
              : p.motivo();
      ServicioAsistencia.Resultado r =
          asistencia.responder(
              faltan.get(0).agenteId(),
              UUID.randomUUID(),
              false,
              motivo,
              ahora,
              "SIMULADOR",
              ahora);
      return Map.of("mensaje", faltan.get(0).agente() + ": " + r.mensaje());
    }
    int dejar = p.dejarSinResponder() == null ? 0 : Math.max(0, p.dejarSinResponder());
    int enviados = 0;
    for (int i = dejar; i < faltan.size(); i++) {
      asistencia.responder(
          faltan.get(i).agenteId(), UUID.randomUUID(), true, null, ahora, "SIMULADOR", ahora);
      enviados++;
    }
    return Map.of(
        "mensaje",
        "Confirmaron su asistencia "
            + enviados
            + " agentes ficticios del próximo turno. Quedaron sin responder: "
            + Math.min(dejar, faltan.size())
            + ".");
  }
}
