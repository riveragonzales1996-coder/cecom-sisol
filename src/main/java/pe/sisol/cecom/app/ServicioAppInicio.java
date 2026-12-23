package pe.sisol.cecom.app;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.operacion.ServicioLlegada;
import pe.sisol.cecom.registro.Bitacora;

/**
 * Lo que la app muestra al abrirse: quién es el agente, el aviso de uso de la ubicación y su
 * respuesta, y el turno que le toca. También registra esa respuesta (regla 8: consentimiento con
 * fecha y versión del texto).
 */
@Service
public class ServicioAppInicio {

  static final String CLAVE_TELEFONO = "app.telefono_central";
  static final String CLAVE_FOTOS = "ocurrencia.fotos_max";

  /** Versión más antigua de la app que el servidor acepta (número interno de la app). */
  public static final int VERSION_MINIMA = 1;

  public record AgenteVista(String nombres, String apellidos) {}

  /**
   * Aviso de uso de la ubicación.
   *
   * @param respuesta ACEPTO, NO_ACEPTO o PENDIENTE
   */
  public record AvisoVista(
      String version, String texto, boolean borrador, String respuesta, String respondido) {}

  /**
   * Turno en curso o próximo.
   *
   * @param tipo TITULAR, RETEN o DOBLE_TURNO (autorizado: en curso, o por marcar si la llegada está
   *     PENDIENTE; hallazgo 301 y D273)
   * @param estado EN_CURSO o PROXIMO
   * @param relevo estado del relevo de ese puesto (null si es retén en espera o doble turno)
   * @param llegada PENDIENTE (tiene un puesto al que llegar), REGISTRADA (ya llegó a su puesto o al
   *     que cubre) o null (nada que reportar: por ejemplo, retén en espera, puesto cubierto por
   *     otro o doble turno ya marcado). La app muestra «Reportar mi llegada» solo si está
   *     PENDIENTE.
   * @param equiposPendientes si ya llegó y todavía no registró el relevo de equipos de ese puesto
   */
  public record TurnoVista(
      String tipo,
      String fecha,
      String turno,
      String inicio,
      String fin,
      String estado,
      String sede,
      String direccion,
      String zona,
      String relevo,
      String llegada,
      boolean equiposPendientes) {}

  /**
   * @param telefonoCentral el número para «Llamar a la central» (null si no está puesto, D208)
   * @param fotosMax cuántas fotos puede llevar una ocurrencia
   */
  public record Parametros(int versionMinima, String telefonoCentral, int fotosMax) {}

  /**
   * Lo que muestra la app al abrirse.
   *
   * @param reportes las rondas que le tocan (solo en servicio y con el aviso aceptado, F2.3)
   * @param asistencia la confirmación de su próximo turno (F2.3; no usa la ubicación)
   * @param emergencia su emergencia más reciente: recibida o atendida (F2.4, D205)
   * @param ocurrencias sus ocurrencias recientes, con la respuesta (F2.4, D205)
   */
  public record Inicio(
      String ahora,
      AgenteVista agente,
      AvisoVista aviso,
      TurnoVista turno,
      ServicioAppReportes.ReportesVista reportes,
      ServicioAppReportes.AsistenciaVista asistencia,
      ServicioAppEmergencia.EmergenciaVista emergencia,
      List<ServicioAppOcurrencias.OcurrenciaVista> ocurrencias,
      Parametros parametros) {}

  private final AppRepositorio repo;
  private final Bitacora bitacora;
  private final ServicioLlegada llegada;
  private final ServicioAppReportes reportes;
  private final ServicioAppEmergencia emergencia;
  private final ServicioAppOcurrencias ocurrencias;

  public ServicioAppInicio(
      AppRepositorio repo,
      Bitacora bitacora,
      ServicioLlegada llegada,
      ServicioAppReportes reportes,
      ServicioAppEmergencia emergencia,
      ServicioAppOcurrencias ocurrencias) {
    this.repo = repo;
    this.bitacora = bitacora;
    this.llegada = llegada;
    this.reportes = reportes;
    this.emergencia = emergencia;
    this.ocurrencias = ocurrencias;
  }

  @Transactional(readOnly = true)
  public Inicio inicio(AgenteActual quien, Instant ahora) {
    Optional<AppRepositorio.Turno> suyo = repo.turno(quien.agenteId(), ahora);
    TurnoVista turno =
        suyo.map(
                t -> {
                  // Hallazgo 301: quien se quedó en doble turno ya está en el puesto. No tiene que
                  // llegar otra vez ni recibir los equipos. Lo que haya registrado o pendiente es
                  // de su turno siguiente, si también lo tiene.
                  boolean doble = AppRepositorio.DOBLE_TURNO.equals(t.tipo());
                  // Lo decide el servidor: la app solo muestra u oculta sus botones con esto.
                  Optional<Long> puesto =
                      doble ? Optional.empty() : llegada.puestoConLlegada(quien.agenteId(), ahora);
                  String estadoLlegada =
                      puesto.isPresent()
                          ? "REGISTRADA"
                          : !doble && llegada.llegadaPendiente(quien.agenteId(), ahora)
                              ? "PENDIENTE"
                              : null;
                  boolean equipos =
                      puesto.isPresent()
                          && !repo.equiposRegistrados(puesto.get(), quien.agenteId());
                  return new TurnoVista(
                      t.tipo(),
                      t.fecha(),
                      t.turno(),
                      t.inicio().toString(),
                      t.fin().toString(),
                      t.inicio().isAfter(ahora) ? "PROXIMO" : "EN_CURSO",
                      t.sede(),
                      t.direccion(),
                      t.zona(),
                      t.relevo(),
                      estadoLlegada,
                      equipos);
                })
            .orElse(null);
    if (suyo.filter(t -> !t.inicio().isAfter(ahora)).isEmpty()) {
      turno = doblePorMarcar(quien.agenteId(), ahora).orElse(turno);
    }
    AvisoVista aviso = aviso(quien.agenteId(), ahora);
    // Sin el aviso aceptado no hay reportes (D173); la confirmación de asistencia sí.
    boolean acepto = aviso != null && "ACEPTO".equals(aviso.respuesta());
    return new Inicio(
        ahora.toString(),
        new AgenteVista(quien.nombres(), quien.apellidos()),
        aviso,
        turno,
        acepto ? reportes.reportes(quien.agenteId(), ahora).orElse(null) : null,
        reportes.asistencia(quien.agenteId(), ahora).orElse(null),
        emergencia.vista(quien.agenteId(), ahora).orElse(null),
        ocurrencias.vistas(quien.agenteId(), ahora),
        new Parametros(
            VERSION_MINIMA,
            repo.texto(CLAVE_TELEFONO).filter(x -> !x.isBlank()).orElse(null),
            repo.entero(CLAVE_FOTOS, 3)));
  }

  /**
   * D273: el doble turno que le autorizaron y todavía no marca, también si es una cobertura por
   * horas en la sede donde acaba de trabajar. La app le muestra «Reportar mi llegada»; mientras no
   * lo toque dentro de la sede, no está de turno.
   */
  private Optional<TurnoVista> doblePorMarcar(long agenteId, Instant ahora) {
    if (llegada.faltaMarcarHasta(agenteId, ahora).isEmpty()) {
      return Optional.empty();
    }
    return repo.dobleTurnoPorMarcar(agenteId, ahora)
        .map(
            t ->
                new TurnoVista(
                    AppRepositorio.DOBLE_TURNO,
                    t.fecha(),
                    t.turno(),
                    t.inicio().toString(),
                    t.fin().toString(),
                    "EN_CURSO",
                    t.sede(),
                    t.direccion(),
                    t.zona(),
                    null,
                    "PENDIENTE",
                    false));
  }

  private AvisoVista aviso(long agenteId, Instant ahora) {
    Optional<AppRepositorio.Aviso> vigente = repo.avisoVigente(ahora);
    if (vigente.isEmpty()) {
      return null;
    }
    AppRepositorio.Aviso a = vigente.get();
    Optional<AppRepositorio.Respuesta> r = repo.respuesta(agenteId, a.version());
    return new AvisoVista(
        a.version(),
        a.texto(),
        a.borrador(),
        r.map(x -> x.aceptado() ? "ACEPTO" : "NO_ACEPTO").orElse("PENDIENTE"),
        r.map(x -> x.hora().toString()).orElse(null));
  }

  /**
   * El agente acepta o no acepta el aviso de uso de la ubicación. Cada respuesta se guarda (vale la
   * última); ninguna se borra.
   */
  @Transactional
  public AvisoVista responderAviso(
      AgenteActual quien, String version, Boolean aceptado, Instant ahora) {
    if (aceptado == null || version == null) {
      throw new ErrorDeApp(400, "DATOS_INCOMPLETOS", "Falta la respuesta al aviso.");
    }
    AppRepositorio.Aviso vigente =
        repo.avisoVigente(ahora)
            .orElseThrow(() -> ErrorDeNegocio.conflicto("No hay un aviso vigente."));
    if (!vigente.version().equals(version)) {
      throw new ErrorDeApp(
          409, "AVISO_DESACTUALIZADO", "El aviso cambió. Vuelve a leerlo y responde de nuevo.");
    }
    repo.guardarRespuesta(quien.agenteId(), version, aceptado);
    Map<String, String> d = new LinkedHashMap<>();
    d.put("agente", quien.nombre());
    d.put("version", version);
    d.put("respuesta", aceptado ? "Acepta" : "No acepta");
    bitacora.delSistema("APP_AVISO_UBICACION", d);
    return aviso(quien.agenteId(), ahora);
  }
}
