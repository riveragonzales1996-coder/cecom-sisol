package pe.sisol.cecom.operacion;

import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.dominio.EstadoGps;
import pe.sisol.cecom.dominio.Geo;
import pe.sisol.cecom.dominio.ReglasGps;
import pe.sisol.cecom.dominio.Turnos;

/**
 * Los agentes en el mapa de la consola (F2.2): dónde está cada agente con turno según la última
 * ubicación que mandó su celular EN ESE TURNO (regla 8: nada de turnos anteriores ni de fuera del
 * turno). La ubicación se muestra tal como llegó: nunca se mueve ni se corrige (regla 2). Cada
 * consulta queda en el registro de accesos a ubicaciones (regla 8).
 */
@Service
public class ServicioMapaAgentes {

  /** Retén con turno pero todavía sin puesto al que ir: no hay sede contra la cual medir. */
  public static final String EN_ESPERA = "EN_ESPERA";

  static final String RECURSO = "MAPA_AGENTES";

  private static final DateTimeFormatter HORA = DateTimeFormatter.ofPattern("HH:mm:ss");

  /**
   * Un agente en el mapa.
   *
   * @param estado EN_PUESTO, EN_TRANSITO, FUERA_RANGO, SIN_SENAL (su última ubicación es vieja) o
   *     EN_ESPERA
   * @param minutos cuánto hace que se tomó la ubicación
   * @param distanciaM a cuántos metros está del punto de su sede (null si no aplica)
   */
  public record AgenteVista(
      String agente,
      String tipo,
      String zona,
      String sede,
      String estado,
      double latitud,
      double longitud,
      double precisionM,
      long minutos,
      Double distanciaM,
      boolean confiable,
      boolean simulada,
      boolean aproximada) {}

  /**
   * @param sinUbicacion agentes con turno ahora que todavía no mandaron ninguna ubicación en este
   *     turno
   */
  public record MapaAgentes(String hora, List<AgenteVista> agentes, int sinUbicacion) {}

  private final OperacionRepositorio repo;
  private final Clock reloj;

  public ServicioMapaAgentes(OperacionRepositorio repo, Clock reloj) {
    this.repo = repo;
    this.reloj = reloj;
  }

  @Transactional
  public MapaAgentes agentes(UsuarioActual quien) {
    if (!quien.puede("TELEMETRIA_VER")) {
      throw new ErrorDeNegocio(403, "No tienes permiso para ver la ubicación de los agentes.");
    }
    Instant ahora = reloj.instant();
    repo.registrarAccesoUbicacion(quien.id(), RECURSO, null);
    ReglasGps.Parametros parametros = repo.parametrosGps();
    ReglasGps reglas = new ReglasGps(parametros);
    double factor = parametros.factorTransito();
    Map<Short, List<Geo.Punto>> pines = repo.pinesAdicionalesPorSede();

    List<AgenteVista> agentes = new ArrayList<>();
    int sinUbicacion = 0;
    for (OperacionRepositorio.AgenteEnTurno a : repo.agentesEnTurno(ahora)) {
      OperacionRepositorio.Lectura l = a.lectura();
      if (l == null) {
        sinUbicacion++;
        continue;
      }
      String estado;
      Double distancia = null;
      if (a.sedeId() == null) {
        boolean vieja =
            reglas.estadoVisible(EstadoGps.EN_PUESTO, l.horaCelular(), ahora)
                == EstadoGps.SIN_SENAL;
        estado = vieja ? EstadoGps.SIN_SENAL.name() : EN_ESPERA;
      } else {
        ServicioTablero.Gps g =
            ServicioTablero.calcularGps(
                l,
                a.sedeLatitud(),
                a.sedeLongitud(),
                a.radioM(),
                pines.get(a.sedeId()),
                reglas,
                factor,
                ahora);
        estado = g.estado();
        distancia = g.distanciaM();
      }
      agentes.add(
          new AgenteVista(
              a.agente(),
              a.tipo(),
              a.zona(),
              a.sedeId() == null ? null : a.sedeCodigo() + " · " + a.sedeNombre(),
              estado,
              l.latitud(),
              l.longitud(),
              l.precisionM(),
              Math.max(0, l.edadSegundos() / 60),
              distancia,
              l.confiable(),
              l.simulada(),
              l.aproximada()));
    }
    agentes.sort(Comparator.comparing(AgenteVista::agente));
    return new MapaAgentes(HORA.format(ahora.atZone(Turnos.LIMA)), agentes, sinUbicacion);
  }
}
