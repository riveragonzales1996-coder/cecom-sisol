package pe.sisol.cecom.emergencia;

import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.dominio.Turnos;

/**
 * Simulador de emergencias (SOLO en la PC de pruebas, mientras no existe la app): envía la
 * emergencia de un agente ficticio del turno en curso. Pasa por el mismo servicio que usará la app.
 */
@RestController
@ConditionalOnProperty(prefix = "cecom.simulador", name = "habilitado", havingValue = "true")
@PreAuthorize("hasAuthority('ASIGNACIONES_EDITAR')")
public class SimuladorDeEmergenciaController {

  public record Pedido(Long agenteId, String texto) {}

  private final ServicioEmergencias emergencias;
  private final JdbcClient jdbc;
  private final Turnos turnos;
  private final Clock reloj;

  public SimuladorDeEmergenciaController(
      ServicioEmergencias emergencias, JdbcClient jdbc, Turnos turnos, Clock reloj) {
    this.emergencias = emergencias;
    this.jdbc = jdbc;
    this.turnos = turnos;
    this.reloj = reloj;
  }

  @PostMapping("/api/v1/simulador/emergencia")
  public Map<String, String> enviar(@RequestBody Pedido p) {
    Long agente = p.agenteId();
    if (agente == null) {
      Turnos.TurnoOperativo t = turnos.de(reloj.instant());
      agente =
          jdbc.sql(
                  """
                  SELECT agente_id FROM asignacion
                   WHERE fecha_operativa = :f AND turno = :t AND tipo = 'TITULAR'
                     AND estado <> 'CANCELADA'
                   ORDER BY id LIMIT 1
                  """)
              .param("f", t.fechaOperativa())
              .param("t", t.turno().name())
              .query(Long.class)
              .optional()
              .orElseThrow(
                  () ->
                      ErrorDeNegocio.conflicto(
                          "No hay agentes en este turno: primero pulsa «Crear turno de prueba»."));
    }
    String texto =
        p.texto() == null || p.texto().isBlank()
            ? "PRUEBA del simulador: emergencia ficticia"
            : p.texto();
    ServicioEmergencias.Resultado r =
        emergencias.recibir(agente, UUID.randomUUID(), texto, reloj.instant());
    return Map.of("mensaje", r.mensaje());
  }
}
