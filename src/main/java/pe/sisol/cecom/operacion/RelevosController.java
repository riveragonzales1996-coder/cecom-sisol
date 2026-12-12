package pe.sisol.cecom.operacion;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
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
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.acceso.UsuarioActual;

/**
 * Tablero de sedes y acciones sobre un puesto. Cada ruta exige su permiso; el servicio revisa
 * además la zona (el supervisor solo actúa en la suya).
 */
@RestController
public class RelevosController {

  public record Motivo(String motivo) {}

  public record DobleTurno(Long agenteId, Integer horas) {}

  public record Reten(Long asignacionId) {}

  public record CambioSede(Long relevoOrigenId, String motivo) {}

  public record FuerzaMayor(Short sedeId, String motivo) {}

  private final ServicioTablero tablero;
  private final ServicioRelevos relevos;
  private final ServicioSolicitudes solicitudes;
  private final ServicioFuerzaMayor fuerzaMayor;

  public RelevosController(
      ServicioTablero tablero,
      ServicioRelevos relevos,
      ServicioSolicitudes solicitudes,
      ServicioFuerzaMayor fuerzaMayor) {
    this.tablero = tablero;
    this.relevos = relevos;
    this.solicitudes = solicitudes;
    this.fuerzaMayor = fuerzaMayor;
  }

  static Map<String, String> listo(String mensaje) {
    return Map.of("mensaje", mensaje);
  }

  static long requerido(Long valor, String falta) {
    if (valor == null) {
      throw ErrorDeNegocio.invalido(falta);
    }
    return valor;
  }

  @GetMapping("/api/v1/tablero")
  @PreAuthorize("hasAuthority('SEDES_VER')")
  public ServicioTablero.Tablero ver(
      @AuthenticationPrincipal UsuarioActual quien,
      @RequestParam(required = false) String fecha,
      @RequestParam(required = false) String turno) {
    LocalDate f = null;
    if (fecha != null && !fecha.isBlank()) {
      try {
        f = LocalDate.parse(fecha);
      } catch (DateTimeParseException e) {
        throw ErrorDeNegocio.invalido("La fecha debe tener el formato AAAA-MM-DD.");
      }
    }
    String t = turno == null || turno.isBlank() ? null : turno;
    if (t != null && !"DIURNO".equals(t) && !"NOCTURNO".equals(t)) {
      throw ErrorDeNegocio.invalido("El turno debe ser DIURNO o NOCTURNO.");
    }
    if ((f == null) != (t == null)) {
      throw ErrorDeNegocio.invalido("Indica la fecha y el turno, o ninguno de los dos.");
    }
    return tablero.tablero(quien, tablero.turno(f, t));
  }

  @GetMapping("/api/v1/relevos/{id}/opciones")
  @PreAuthorize(
      "hasAnyAuthority('CONTINGENCIA_REGISTRAR','RETEN_DESPACHAR','CAMBIO_SEDE_SOLICITAR')")
  public ServicioRelevos.Opciones opciones(
      @AuthenticationPrincipal UsuarioActual quien, @PathVariable long id) {
    return relevos.opciones(quien, id);
  }

  @PostMapping("/api/v1/relevos/{id}/validar")
  @PreAuthorize("hasAuthority('RELEVO_VALIDAR')")
  public Map<String, String> validar(
      @AuthenticationPrincipal UsuarioActual quien, @PathVariable long id) {
    return listo(relevos.validar(quien, id));
  }

  @PostMapping("/api/v1/relevos/{id}/excepcion")
  @PreAuthorize("hasAuthority('RELEVO_EXCEPCION')")
  public Map<String, String> excepcion(
      @AuthenticationPrincipal UsuarioActual quien, @PathVariable long id, @RequestBody Motivo m) {
    return listo(relevos.excepcion(quien, id, m.motivo()));
  }

  @PostMapping("/api/v1/relevos/{id}/doble-turno")
  @PreAuthorize("hasAuthority('CONTINGENCIA_REGISTRAR')")
  public Map<String, String> dobleTurno(
      @AuthenticationPrincipal UsuarioActual quien,
      @PathVariable long id,
      @RequestBody DobleTurno d) {
    long agente = requerido(d.agenteId(), "Elige al agente que se queda en doble turno.");
    if (d.horas() == null) {
      throw ErrorDeNegocio.invalido("Indica las horas extras (de 1 a 12).");
    }
    return listo(solicitudes.pedirDobleTurno(quien, id, agente, d.horas()));
  }

  @PostMapping("/api/v1/relevos/{id}/reten")
  @PreAuthorize("hasAuthority('RETEN_DESPACHAR')")
  public Map<String, String> reten(
      @AuthenticationPrincipal UsuarioActual quien, @PathVariable long id, @RequestBody Reten r) {
    long asignacion = requerido(r.asignacionId(), "Elige el retén que va al puesto.");
    return listo(relevos.despacharReten(quien, id, asignacion));
  }

  @PostMapping("/api/v1/relevos/{id}/reten/cancelar")
  @PreAuthorize("hasAuthority('RETEN_DESPACHAR')")
  public Map<String, String> cancelarReten(
      @AuthenticationPrincipal UsuarioActual quien, @PathVariable long id, @RequestBody Motivo m) {
    return listo(relevos.cancelarReten(quien, id, m.motivo()));
  }

  @PostMapping("/api/v1/relevos/{id}/cambio-sede")
  @PreAuthorize("hasAuthority('CAMBIO_SEDE_SOLICITAR')")
  public Map<String, String> cambioSede(
      @AuthenticationPrincipal UsuarioActual quien,
      @PathVariable long id,
      @RequestBody CambioSede c) {
    long origen = requerido(c.relevoOrigenId(), "Elige al agente que cambiará de sede.");
    return listo(solicitudes.pedirCambioSede(quien, id, origen, c.motivo()));
  }

  /** Cambio de sede por fuerza mayor con el turno empezado: solo el administrador (D226). */
  @PostMapping("/api/v1/relevos/{id}/fuerza-mayor")
  @PreAuthorize("hasAuthority('SEDES_GESTIONAR')")
  public Map<String, String> fuerzaMayor(
      @AuthenticationPrincipal UsuarioActual quien,
      @PathVariable long id,
      @RequestBody FuerzaMayor f) {
    return listo(fuerzaMayor.cambiar(quien, id, f.sedeId(), f.motivo()));
  }

  @PostMapping("/api/v1/relevos/{id}/llegada")
  @PreAuthorize("hasAuthority('RELEVO_VALIDAR')")
  public Map<String, String> llegada(
      @AuthenticationPrincipal UsuarioActual quien, @PathVariable long id) {
    return listo(relevos.confirmarLlegada(quien, id));
  }

  // ------------------------------------------------------------------ solicitudes

  @GetMapping("/api/v1/solicitudes")
  @PreAuthorize("hasAuthority('SEDES_VER')")
  public ServicioSolicitudes.Bandeja bandeja(@AuthenticationPrincipal UsuarioActual quien) {
    return solicitudes.bandeja(quien);
  }

  @PostMapping("/api/v1/solicitudes/{id}/autorizar")
  @PreAuthorize(
      "hasAnyAuthority('DOBLE_TURNO_AUTORIZAR','CAMBIO_SEDE_AUTORIZAR','AUTORIZACION_URGENTE')")
  public ResponseEntity<Map<String, String>> autorizar(
      @AuthenticationPrincipal UsuarioActual quien,
      @PathVariable long id,
      @RequestBody(required = false) Motivo m) {
    ServicioSolicitudes.Decision d =
        solicitudes.autorizar(quien, id, m == null ? null : m.motivo());
    return ResponseEntity.status(d.hecho() ? 200 : 409).body(listo(d.mensaje()));
  }

  @PostMapping("/api/v1/solicitudes/{id}/rechazar")
  @PreAuthorize("hasAnyAuthority('DOBLE_TURNO_AUTORIZAR','CAMBIO_SEDE_AUTORIZAR')")
  public Map<String, String> rechazar(
      @AuthenticationPrincipal UsuarioActual quien,
      @PathVariable long id,
      @RequestBody(required = false) Motivo m) {
    return listo(solicitudes.rechazar(quien, id, m == null ? null : m.motivo()));
  }

  @PostMapping("/api/v1/solicitudes/{id}/retirar")
  @PreAuthorize("hasAnyAuthority('CONTINGENCIA_REGISTRAR','CAMBIO_SEDE_SOLICITAR')")
  public Map<String, String> retirar(
      @AuthenticationPrincipal UsuarioActual quien, @PathVariable long id) {
    return listo(solicitudes.retirar(quien, id));
  }
}
