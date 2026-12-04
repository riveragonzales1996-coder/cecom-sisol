package pe.sisol.cecom.web;

import java.time.Clock;
import java.time.Instant;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import pe.sisol.cecom.dominio.Turnos;

/** Hora del SERVIDOR para el reloj de la barra superior y el modo televisor. */
@RestController
public class HoraController {

  public record Hora(
      Instant ahora, String zona, String fechaOperativa, String turno, String fase) {}

  private final Clock reloj;
  private final Turnos turnos;

  public HoraController(Clock reloj, Turnos turnos) {
    this.reloj = reloj;
    this.turnos = turnos;
  }

  @GetMapping("/api/v1/hora")
  public Hora hora() {
    Instant ahora = reloj.instant();
    Turnos.TurnoOperativo t = turnos.propuesto(ahora);
    return new Hora(
        ahora,
        Turnos.LIMA.getId(),
        t.fechaOperativa().toString(),
        t.turno().name(),
        turnos.fase(t, ahora).name());
  }
}
