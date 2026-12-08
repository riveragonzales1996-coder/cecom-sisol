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
 * Programación semanal (F1.5). Cambiarla exige ASIGNACIONES_EDITAR (hoy, solo el ADMIN). Mirar la
 * Semana y los Descanseros también lo puede quien tenga PROGRAMACION_VER (el supervisor, D136): a
 * ese, el servicio no le distingue permiso de descanso médico ni le envía los motivos.
 */
@RestController
public class ProgramacionController {

  public record Armado(String desde, String feriados) {}

  public record Reparto(String fecha) {}

  private final ServicioProgramacion programacion;

  public ProgramacionController(ServicioProgramacion programacion) {
    this.programacion = programacion;
  }

  @GetMapping("/api/v1/programacion/semana")
  @PreAuthorize("hasAnyAuthority('ASIGNACIONES_EDITAR', 'PROGRAMACION_VER')")
  public ServicioProgramacion.Semana semana(
      @AuthenticationPrincipal UsuarioActual quien, @RequestParam(required = false) String desde) {
    return programacion.semana(quien, desde);
  }

  @PostMapping("/api/v1/programacion/semana/armar")
  @PreAuthorize("hasAuthority('ASIGNACIONES_EDITAR')")
  public Map<String, String> armar(
      @AuthenticationPrincipal UsuarioActual quien, @RequestBody Armado a) {
    return Map.of("mensaje", programacion.generar(quien, a.desde(), a.feriados()));
  }

  @PostMapping("/api/v1/programacion/dia")
  @PreAuthorize("hasAuthority('ASIGNACIONES_EDITAR')")
  public Map<String, String> dia(
      @AuthenticationPrincipal UsuarioActual quien, @RequestBody ServicioProgramacion.DiaDatos d) {
    return Map.of("mensaje", programacion.cambiarDia(quien, d));
  }

  @GetMapping("/api/v1/programacion/descanseros")
  @PreAuthorize("hasAnyAuthority('ASIGNACIONES_EDITAR', 'PROGRAMACION_VER')")
  public ServicioProgramacion.DiaDescanseros descanseros(
      @AuthenticationPrincipal UsuarioActual quien, @RequestParam(required = false) String fecha) {
    return programacion.descanseros(quien, fecha);
  }

  @PostMapping("/api/v1/programacion/descanseros/repartir")
  @PreAuthorize("hasAuthority('ASIGNACIONES_EDITAR')")
  public Map<String, String> repartir(
      @AuthenticationPrincipal UsuarioActual quien, @RequestBody Reparto r) {
    return Map.of("mensaje", programacion.repartir(quien, r.fecha()));
  }

  // ------------------------------------------------------------------ supervisores

  public record Requeridos(Integer dia, Integer noche) {}

  @GetMapping("/api/v1/programacion/supervisores")
  @PreAuthorize("hasAuthority('ASIGNACIONES_EDITAR')")
  public ServicioProgramacion.SemanaSupervisores supervisores(
      @AuthenticationPrincipal UsuarioActual quien, @RequestParam(required = false) String desde) {
    return programacion.semanaSupervisores(quien, desde);
  }

  @PostMapping("/api/v1/programacion/supervisores/dia")
  @PreAuthorize("hasAuthority('ASIGNACIONES_EDITAR')")
  public Map<String, String> supervisorDia(
      @AuthenticationPrincipal UsuarioActual quien,
      @RequestBody ServicioProgramacion.SupDiaDatos d) {
    return Map.of("mensaje", programacion.cambiarSupervisorDia(quien, d));
  }

  @PostMapping("/api/v1/programacion/supervisores/requeridos")
  @PreAuthorize("hasAuthority('ASIGNACIONES_EDITAR')")
  public Map<String, String> requeridos(
      @AuthenticationPrincipal UsuarioActual quien, @RequestBody Requeridos r) {
    return Map.of("mensaje", programacion.cambiarRequeridos(quien, r.dia(), r.noche()));
  }
}
