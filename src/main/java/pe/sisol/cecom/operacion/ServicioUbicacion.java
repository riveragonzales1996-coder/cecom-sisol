package pe.sisol.cecom.operacion;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.dominio.Geo;
import pe.sisol.cecom.dominio.ReglasGps;
import pe.sisol.cecom.dominio.Turnos;

/**
 * Recibe lecturas de ubicación y las CLASIFICA contra la geocerca que corresponde (regla 1: el
 * cálculo es siempre del servidor). Nunca modifica una lectura ni "acerca" a un agente (regla 2):
 * cada lectura se guarda tal como llegó, con la hora del celular y la hora de recepción (regla 4).
 *
 * <p>Hoy la usa el simulador de la PC de pruebas; la app Android (fase F2) usará esta misma puerta.
 */
@Service
public class ServicioUbicacion {

  /** Resultado de registrar una lectura. */
  public record Registro(
      long lecturaId, String sede, Double distanciaM, String estado, boolean confiable) {}

  private final OperacionRepositorio repo;
  private final Turnos turnos;
  private final Clock reloj;

  public ServicioUbicacion(OperacionRepositorio repo, Turnos turnos, Clock reloj) {
    this.repo = repo;
    this.turnos = turnos;
    this.reloj = reloj;
  }

  /** Geocerca donde debe estar el agente en ese instante (si tiene un puesto en ese turno). */
  public Optional<OperacionRepositorio.Objetivo> objetivo(long agenteId, Instant hora) {
    Turnos.TurnoOperativo t = turnos.de(hora);
    Optional<OperacionRepositorio.Objetivo> o =
        repo.objetivo(agenteId, hora, t.fechaOperativa(), t.turno().name());
    if (o.isEmpty()) {
      // 10 minutos antes del turno ya vale la geocerca del turno que empieza.
      Turnos.TurnoOperativo siguiente = turnos.propuesto(hora);
      o = repo.objetivo(agenteId, hora, siguiente.fechaOperativa(), siguiente.turno().name());
    }
    return o;
  }

  @Transactional
  public Optional<Registro> registrar(
      UUID uuid,
      long agenteId,
      double latitud,
      double longitud,
      double precisionM,
      Integer bateria,
      Instant horaCelular,
      String origen) {
    Geo.validar(latitud, longitud);
    if (!Double.isFinite(precisionM) || precisionM < 0 || precisionM > 100_000) {
      throw new IllegalArgumentException("Precisión inválida");
    }
    if (bateria != null && (bateria < 0 || bateria > 100)) {
      throw new IllegalArgumentException("Batería inválida");
    }
    Instant recepcion = reloj.instant();
    ReglasGps reglas = new ReglasGps(repo.parametrosGps());
    Optional<OperacionRepositorio.Objetivo> objetivo = objetivo(agenteId, horaCelular);
    if (objetivo.isEmpty()) {
      // Regla 8 (Ley 29733): solo se rastrea durante el turno asignado. Fuera de él, nada se
      // guarda.
      throw ErrorDeNegocio.conflicto(
          "El agente no tiene un turno asignado a esa hora: la ubicación no se guarda.");
    }
    OperacionRepositorio.Objetivo g = objetivo.get();
    ReglasGps.Lectura anterior =
        repo.anteriorConfiable(agenteId, horaCelular)
            .map(
                a ->
                    new ReglasGps.Lectura(
                        a.latitud(), a.longitud(), a.precisionM(), a.horaCelular()))
            .orElse(null);
    // Si la sede tiene pines adicionales, vale el punto que más favorece a la lectura (D91).
    Geo.Punto punto =
        Geo.medir(
                Puestos.puntos(
                    g.latitud(), g.longitud(), g.radioM(), repo.pinesAdicionales(g.sedeId())),
                latitud,
                longitud)
            .punto();
    ReglasGps.Resultado r =
        reglas.clasificar(
            new ReglasGps.Geocerca(punto.latitud(), punto.longitud(), punto.radioM()),
            new ReglasGps.Lectura(latitud, longitud, precisionM, horaCelular),
            anterior,
            recepcion);
    Optional<Long> id =
        repo.guardarLectura(
            uuid, agenteId, latitud, longitud, precisionM, bateria, horaCelular, r, origen);
    if (id.isEmpty()) {
      return Optional.empty(); // el mismo envío ya había llegado: no se duplica
    }
    int fuera = reglas.actualizarContadorFuera(repo.fueraConsecutivas(agenteId), r);
    repo.actualizarEstadoAgente(
        agenteId,
        id.get(),
        horaCelular,
        r.estado().name(),
        r.distanciaM(),
        precisionM,
        bateria,
        fuera);
    return Optional.of(
        new Registro(id.get(), g.sedeNombre(), r.distanciaM(), r.estado().name(), r.confiable()));
  }
}
