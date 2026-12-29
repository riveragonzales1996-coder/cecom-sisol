package pe.sisol.cecom.personal;

import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.excel.LibroExcel;
import pe.sisol.cecom.programacion.ServicioProgramacion;

/**
 * Personal y datos de la programación (F1.5). Todo exige PERSONAL_GESTIONAR (solo el ADMIN), tanto
 * para ver como para cambiar: aquí están el DNI y el celular de las personas.
 */
@RestController
@PreAuthorize("hasAuthority('PERSONAL_GESTIONAR')")
public class PersonalController {

  public record Motivo(String motivo) {}

  public record DotacionNueva(Integer diurno, Integer nocturno, Integer version) {}

  public record FeriadoNuevo(String fecha, String nombre) {}

  public record FeriadoCambio(String nombre, Integer version) {}

  private final ServicioPersonal personal;
  private final ServicioImportacion importacion;

  public PersonalController(ServicioPersonal personal, ServicioImportacion importacion) {
    this.personal = personal;
    this.importacion = importacion;
  }

  @GetMapping("/api/v1/personal")
  public ServicioPersonal.Panel panel(@AuthenticationPrincipal UsuarioActual quien) {
    return personal.panel(quien);
  }

  // ------------------------------------------------------------------ agentes

  @PostMapping("/api/v1/personal/agentes")
  public Map<String, String> crearAgente(
      @AuthenticationPrincipal UsuarioActual quien, @RequestBody ServicioPersonal.AgenteDatos d) {
    return Map.of("mensaje", personal.crearAgente(quien, d));
  }

  @PostMapping("/api/v1/personal/agentes/{id}")
  public Map<String, String> editarAgente(
      @AuthenticationPrincipal UsuarioActual quien,
      @PathVariable long id,
      @RequestParam(required = false) String semana,
      @RequestBody ServicioPersonal.AgenteDatos d) {
    return Map.of("mensaje", personal.editarAgente(quien, id, d, semana));
  }

  /** Antes de guardar: qué días ya programados cambiarían (D277). No guarda nada. */
  @PostMapping("/api/v1/personal/agentes/{id}/semana/revisar")
  public ServicioProgramacion.Ajuste revisarSemana(
      @AuthenticationPrincipal UsuarioActual quien,
      @PathVariable long id,
      @RequestBody ServicioPersonal.AgenteDatos d) {
    return personal.revisarProgramacion(quien, id, d);
  }

  @PostMapping("/api/v1/personal/agentes/{id}/baja")
  public Map<String, String> bajaAgente(
      @AuthenticationPrincipal UsuarioActual quien, @PathVariable long id, @RequestBody Motivo m) {
    return Map.of("mensaje", personal.darDeBajaAgente(quien, id, m.motivo()));
  }

  @PostMapping("/api/v1/personal/agentes/{id}/reactivar")
  public Map<String, String> reactivarAgente(
      @AuthenticationPrincipal UsuarioActual quien, @PathVariable long id) {
    return Map.of("mensaje", personal.reactivarAgente(quien, id));
  }

  // ------------------------------------------------------------------ agentes por sede y turno

  @PostMapping("/api/v1/personal/sedes/{id}/dotacion")
  public Map<String, String> dotacion(
      @AuthenticationPrincipal UsuarioActual quien,
      @PathVariable short id,
      @RequestBody DotacionNueva d) {
    return Map.of(
        "mensaje", personal.cambiarDotacion(quien, id, d.diurno(), d.nocturno(), d.version()));
  }

  // ------------------------------------------------------------------ importar desde Excel

  @GetMapping("/api/v1/personal/importar/agentes/plantilla")
  public ResponseEntity<byte[]> plantilla(@AuthenticationPrincipal UsuarioActual quien) {
    ServicioImportacion.Plantilla p = importacion.plantilla(quien);
    return ResponseEntity.ok()
        .header("Content-Type", LibroExcel.TIPO_MIME)
        .header("Content-Disposition", "attachment; filename=\"" + p.nombre() + "\"")
        .header("Cache-Control", "no-store")
        .header("X-Content-Type-Options", "nosniff")
        .body(p.contenido());
  }

  @PostMapping("/api/v1/personal/importar/agentes/revisar")
  public ServicioImportacion.Vista revisarImportacion(
      @AuthenticationPrincipal UsuarioActual quien, @RequestBody ServicioImportacion.Subida s) {
    return importacion.revisar(quien, s);
  }

  @PostMapping("/api/v1/personal/importar/agentes/cargar")
  public Map<String, String> cargarImportacion(
      @AuthenticationPrincipal UsuarioActual quien, @RequestBody ServicioImportacion.Subida s) {
    return Map.of("mensaje", importacion.cargar(quien, s));
  }

  // ------------------------------------------------------------------ supervisores

  @PostMapping("/api/v1/personal/supervisores")
  public Map<String, String> crearSupervisor(
      @AuthenticationPrincipal UsuarioActual quien,
      @RequestBody ServicioPersonal.SupervisorDatos d) {
    return Map.of("mensaje", personal.crearSupervisor(quien, d));
  }

  @PostMapping("/api/v1/personal/supervisores/{id}")
  public Map<String, String> editarSupervisor(
      @AuthenticationPrincipal UsuarioActual quien,
      @PathVariable long id,
      @RequestBody ServicioPersonal.SupervisorDatos d) {
    return Map.of("mensaje", personal.editarSupervisor(quien, id, d));
  }

  @PostMapping("/api/v1/personal/supervisores/{id}/baja")
  public Map<String, String> bajaSupervisor(
      @AuthenticationPrincipal UsuarioActual quien, @PathVariable long id, @RequestBody Motivo m) {
    return Map.of("mensaje", personal.darDeBajaSupervisor(quien, id, m.motivo()));
  }

  // ------------------------------------------------------------------ feriados

  @PostMapping("/api/v1/personal/feriados")
  public Map<String, String> crearFeriado(
      @AuthenticationPrincipal UsuarioActual quien, @RequestBody FeriadoNuevo f) {
    return Map.of("mensaje", personal.crearFeriado(quien, f.fecha(), f.nombre()));
  }

  @PostMapping("/api/v1/personal/feriados/{id}")
  public Map<String, String> renombrarFeriado(
      @AuthenticationPrincipal UsuarioActual quien,
      @PathVariable long id,
      @RequestBody FeriadoCambio f) {
    return Map.of("mensaje", personal.renombrarFeriado(quien, id, f.nombre(), f.version()));
  }

  @PostMapping("/api/v1/personal/feriados/{id}/quitar")
  public Map<String, String> quitarFeriado(
      @AuthenticationPrincipal UsuarioActual quien,
      @PathVariable long id,
      @RequestBody FeriadoCambio f) {
    return Map.of("mensaje", personal.quitarFeriado(quien, id, f.version()));
  }
}
