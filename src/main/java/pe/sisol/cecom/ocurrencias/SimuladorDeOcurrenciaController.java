package pe.sisol.cecom.ocurrencias;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.dominio.Turnos;

/**
 * Simulador de ocurrencias (SOLO en la PC de pruebas, mientras no existe la app): envía la
 * ocurrencia de un agente ficticio del turno en curso, con fotos de mentira (franjas de colores
 * dibujadas por el servidor). Pasa por el mismo servicio que usará la app.
 */
@RestController
@ConditionalOnProperty(prefix = "cecom.simulador", name = "habilitado", havingValue = "true")
@PreAuthorize("hasAuthority('ASIGNACIONES_EDITAR')")
public class SimuladorDeOcurrenciaController {

  public record Pedido(Long agenteId, String texto, Integer fotos) {}

  private final ServicioOcurrencias ocurrencias;
  private final JdbcClient jdbc;
  private final Turnos turnos;
  private final Clock reloj;

  public SimuladorDeOcurrenciaController(
      ServicioOcurrencias ocurrencias, JdbcClient jdbc, Turnos turnos, Clock reloj) {
    this.ocurrencias = ocurrencias;
    this.jdbc = jdbc;
    this.turnos = turnos;
    this.reloj = reloj;
  }

  /** Una foto de mentira: franjas de colores. No usa letras (el servidor no necesita fuentes). */
  public static byte[] fotoDePrueba(int numero) {
    BufferedImage imagen = new BufferedImage(640, 480, BufferedImage.TYPE_INT_RGB);
    int[] colores = {0x1F6FB2, 0xE0A030, 0x2E8B57, 0xB03060, 0x666666};
    for (int y = 0; y < 480; y++) {
      for (int x = 0; x < 640; x++) {
        int franja = ((x + y * numero) / 64 + numero) % colores.length;
        imagen.setRGB(x, y, colores[franja]);
      }
    }
    try {
      ByteArrayOutputStream salida = new ByteArrayOutputStream();
      ImageIO.write(imagen, "png", salida);
      return salida.toByteArray();
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  @PostMapping("/api/v1/simulador/ocurrencia")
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
                   ORDER BY id DESC LIMIT 1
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
    int cuantas = p.fotos() == null ? 2 : Math.max(0, Math.min(5, p.fotos()));
    List<byte[]> fotos = new ArrayList<>();
    for (int i = 1; i <= cuantas; i++) {
      fotos.add(fotoDePrueba(i));
    }
    String texto =
        p.texto() == null || p.texto().isBlank()
            ? "PRUEBA del simulador: una persona dejó un paquete sin dueño en la puerta"
            : p.texto();
    ServicioOcurrencias.Resultado r =
        ocurrencias.registrar(agente, UUID.randomUUID(), texto, fotos, reloj.instant());
    return Map.of("mensaje", r.mensaje() + " Fotos de prueba: " + cuantas + ".");
  }
}
