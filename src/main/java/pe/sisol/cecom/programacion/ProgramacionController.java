package pe.sisol.cecom.programacion;

import java.util.Map;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.sisol.cecom.acceso.UsuarioActual;

/**
 * Programación semanal (F1.5). Ver y cambiar exige ASIGNACIONES_EDITAR (hoy, solo el ADMIN): la
 * semana muestra los días libres de las personas (permisos, descansos médicos, vacaciones).
 */
@RestController
@PreAuthorize("hasAuthority('ASIGNACIONES_EDITAR')")
public class ProgramacionController {

  public record Armado(String desde, String feriados) {}

  public record Reparto(String fecha) {}

  private final ServicioProgramacion programacion;

  public ProgramacionController(ServicioProgramacion programacion) {
    this.programacion = programacion;
  }

  @GetMapping("/api/v1/programacion/semana")
  public ServicioProgramacion.Semana semana(
      @AuthenticationPrincipal UsuarioActual quien, @RequestParam(required = false) String desde) {
    return programacion.semana(quien, desde);
  }

  @PostMapping("/api/v1/programacion/semana/armar")
  public Map<String, String> armar(
      @AuthenticationPrincipal UsuarioActual quien, @RequestBody Armado a) {
    return Map.of("mensaje", programacion.generar(quien, a.desde(), a.feriados()));
  }

  @PostMapping("/api/v1/programacion/dia")
  public Map<String, String> dia(
      @AuthenticationPrincipal UsuarioActual quien, @RequestBody ServicioProgramacion.DiaDatos d) {
    return Map.of("mensaje", programacion.cambiarDia(quien, d));
  }

  @GetMapping("/api/v1/programacion/descanseros")
  public ServicioProgramacion.DiaDescanseros descanseros(
      @AuthenticationPrincipal UsuarioActual quien, @RequestParam(required = false) String fecha) {
    return programacion.descanseros(quien, fecha);
  }

  @PostMapping("/api/v1/programacion/descanseros/repartir")
  public Map<String, String> repartir(
      @AuthenticationPrincipal UsuarioActual quien, @RequestBody Reparto r) {
    return Map.of("mensaje", programacion.repartir(quien, r.fecha()));
  }

  // ------------------------------------------------------------------ supervisores

  public record Requeridos(Integer dia, Integer noche) {}

  @GetMapping("/api/v1/programacion/supervisores")
  public ServicioProgramacion.SemanaSupervisores supervisores(
      @AuthenticationPrincipal UsuarioActual quien, @RequestParam(required = false) String desde) {
    return programacion.semanaSupervisores(quien, desde);
  }

  @PostMapping("/api/v1/programacion/supervisores/dia")
  public Map<String, String> supervisorDia(
      @AuthenticationPrincipal UsuarioActual quien,
      @RequestBody ServicioProgramacion.SupDiaDatos d) {
    return Map.of("mensaje", programacion.cambiarSupervisorDia(quien, d));
  }

  @PostMapping("/api/v1/programacion/supervisores/requeridos")
  public Map<String, String> requeridos(
      @AuthenticationPrincipal UsuarioActual quien, @RequestBody Requeridos r) {
    return Map.of("mensaje", programacion.cambiarRequeridos(quien, r.dia(), r.noche()));
  }
}
