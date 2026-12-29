package pe.sisol.cecom.programacion;

import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.excel.LibroExcel;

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
  private final ExcelProgramacion excel;

  public ProgramacionController(ServicioProgramacion programacion, ExcelProgramacion excel) {
    this.programacion = programacion;
    this.excel = excel;
  }

  /** Excel de la programación del mes (D242). Solo el administrador; queda en la bitácora. */
  @GetMapping("/api/v1/programacion/excel")
  @PreAuthorize("hasAuthority('ASIGNACIONES_EDITAR') and hasAuthority('EXPORTAR')")
  public ResponseEntity<byte[]> excel(
      @AuthenticationPrincipal UsuarioActual quien, @RequestParam(required = false) String mes) {
    ExcelProgramacion.Archivo a = excel.excel(quien, mes);
    return ResponseEntity.ok()
        .header("Content-Type", LibroExcel.TIPO_MIME)
        .header("Content-Disposition", "attachment; filename=\"" + a.nombre() + "\"")
        .header("Cache-Control", "no-store")
        .header("X-Content-Type-Options", "nosniff")
        .body(a.contenido());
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

  /** Varios días de la semana de una persona de una vez: todos o ninguno (D278). */
  @PostMapping("/api/v1/programacion/semana/persona")
  @PreAuthorize("hasAuthority('ASIGNACIONES_EDITAR')")
  public ServicioProgramacion.SemanaCambiada semanaDePersona(
      @AuthenticationPrincipal UsuarioActual quien,
      @RequestBody ServicioProgramacion.SemanaDatos d) {
    return programacion.cambiarSemana(quien, d);
  }

  /** Vacaciones, permiso o descanso médico de varios días seguidos (D277). */
  @PostMapping("/api/v1/programacion/ausencia")
  @PreAuthorize("hasAuthority('ASIGNACIONES_EDITAR')")
  public ServicioProgramacion.Ausencia ausencia(
      @AuthenticationPrincipal UsuarioActual quien,
      @RequestBody ServicioProgramacion.AusenciaDatos d) {
    return programacion.ponerAusencia(quien, d);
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
