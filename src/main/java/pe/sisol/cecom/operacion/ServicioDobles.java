package pe.sisol.cecom.operacion;

import java.time.Instant;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.registro.Bitacora;

/**
 * Lo que el sistema hace solo con los dobles turnos (D273): deja sin efecto el autorizado que nadie
 * marcó y ya no se puede marcar, y devuelve a «pendiente» el puesto cuando terminan las horas del
 * que sí se marcó. No borra nada: quién dobló, desde y hasta cuándo, y sus horas extras se
 * conservan.
 *
 * <p>Cada método es una sola operación sobre un solo puesto y siempre en el mismo orden: el puesto,
 * la solicitud y la bitácora. Si alguien está usando ese puesto en este instante no espera: queda
 * para la siguiente vuelta de {@link RevisorDeDobles}.
 */
@Service
public class ServicioDobles {

  private final OperacionRepositorio repo;
  private final Bitacora bitacora;

  public ServicioDobles(OperacionRepositorio repo, Bitacora bitacora) {
    this.repo = repo;
    this.bitacora = bitacora;
  }

  /** El doble turno autorizado que nadie marcó queda sin efecto. Falso si ya no era el caso. */
  @Transactional
  public boolean dejarSinEfecto(OperacionRepositorio.DoblePorCerrar d) {
    if (repo.bloquearSinEsperar(d.relevoId()).isEmpty()
        || repo.retirarSinMarcar(d.relevoId(), d.solicitudId()).isEmpty()) {
      return false;
    }
    String motivo =
        d.puestoCubierto()
            ? "El puesto ya se cubrió"
            : d.anulado() ? "La autorización se anuló" : "Pasaron sus horas sin que marcara";
    bitacora.delSistema(
        d.sedeId(),
        "DOBLE_TURNO_SIN_MARCAR",
        ServicioRelevos.detalle(
            "solicitud",
            String.valueOf(d.solicitudId()),
            "agente",
            d.agente(),
            "puesto_de",
            d.puestoDe(),
            "motivo",
            motivo));
    return true;
  }

  /**
   * Terminó un doble turno marcado y el turno sigue: el puesto vuelve a «pendiente» y se puede
   * cubrir otra vez. Falso si ya no era el caso.
   *
   * @param ahora cuándo termina uno anulado en la bitácora: en este momento, no a sus horas
   */
  @Transactional
  public boolean terminar(OperacionRepositorio.DoblePorCerrar d, Instant ahora) {
    Instant cuando = d.anulado() ? ahora : d.termina();
    if (!"CUBIERTO_DOBLE_TURNO".equals(repo.bloquearSinEsperar(d.relevoId()).orElse(null))
        || repo.terminarDoble(d.solicitudId(), cuando) != 1) {
      return false;
    }
    repo.reabrirPuesto(d.relevoId());
    bitacora.delSistema(
        d.sedeId(),
        "DOBLE_TURNO_TERMINADO",
        ServicioRelevos.detalle(
            "solicitud",
            String.valueOf(d.solicitudId()),
            "agente",
            d.agente(),
            "puesto_de",
            d.puestoDe(),
            "desde",
            DobleTurno.hora(d.marcadoEn()),
            "hasta",
            DobleTurno.hora(cuando),
            "horas",
            String.valueOf(d.horas()),
            "motivo",
            d.anulado() ? "La autorización se anuló" : "Terminaron las horas autorizadas"));
    return true;
  }

  /**
   * Terminó una cobertura por horas (D121) y el turno sigue: la plaza vuelve a quedar sin asignar.
   * Falso si ya no era el caso.
   */
  @Transactional
  public boolean terminarCobertura(OperacionRepositorio.CoberturaPorCerrar c) {
    if (repo.bloquearSinEsperar(c.relevoId()).isEmpty()
        || repo.terminarCobertura(c.asignacionId()) != 1) {
      return false;
    }
    bitacora.delSistema(
        c.sedeId(),
        "COBERTURA_TERMINADA",
        ServicioRelevos.detalle(
            "agente",
            c.agente(),
            "desde",
            DobleTurno.hora(c.desde()),
            "hasta",
            DobleTurno.hora(c.hasta()),
            "horas",
            String.valueOf(c.horas())));
    return true;
  }
}
