package pe.sisol.cecom.operacion;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.acceso.ManejoDeErrores;
import pe.sisol.cecom.dominio.Turnos;
import pe.sisol.cecom.registro.Bitacora;

/**
 * Llegada del titular validada por el sistema con la ubicación de su app (F2.2, D164).
 *
 * <p>Solo se valida sola si TODO se cumple: la ventana de relevo está abierta, el puesto sigue
 * pendiente, no hay un retén ni un cambio de sede en camino, y la última lectura de su app es de su
 * celular registrado, confiable, no simulada, llegó a tiempo, es reciente según la hora del
 * servidor y está dentro de la geocerca. Si algo falta, no se valida: decide el operador (D177) y
 * la app le dice al agente qué pasa. La base lo comprueba otra vez con su candado (V26).
 */
@Service
public class ServicioLlegada {

  private static final Logger LOG = LoggerFactory.getLogger(ServicioLlegada.class);

  /** Respuesta para la app: un código fijo y un mensaje para el agente. */
  public record Resultado(String codigo, String mensaje, Double distanciaM) {
    static Resultado de(String codigo, String mensaje) {
      return new Resultado(codigo, mensaje, null);
    }

    public boolean validada() {
      return "DENTRO".equals(codigo);
    }
  }

  private final OperacionRepositorio repo;
  private final Puestos puestos;
  private final Turnos turnos;
  private final Bitacora bitacora;

  public ServicioLlegada(
      OperacionRepositorio repo, Puestos puestos, Turnos turnos, Bitacora bitacora) {
    this.repo = repo;
    this.puestos = puestos;
    this.turnos = turnos;
    this.bitacora = bitacora;
  }

  /**
   * El agente tocó «Reportar mi llegada», o la app acaba de enviar ubicaciones. Nunca lanza error
   * por una regla del negocio: devuelve qué pasó.
   *
   * @param celularId su celular registrado (solo valen las lecturas de ese celular)
   */
  @Transactional
  public Resultado reportar(long agenteId, long celularId, String agente, Instant ahora) {
    Optional<OperacionRepositorio.Relevo> puesto = puestoQueToca(agenteId, ahora);
    if (puesto.isEmpty()) {
      return Resultado.de(
          "SIN_PUESTO",
          "No tienes un puesto de titular en este turno. Si vas como retén o por un cambio de sede,"
              + " el operador confirma tu llegada.");
    }
    OperacionRepositorio.Relevo r = puesto.get();
    if (!"PENDIENTE".equals(r.estado())) {
      return Resultado.de("YA_VALIDADO", "Tu puesto ya está validado. No tienes que hacer nada.");
    }
    Turnos.TurnoOperativo t = Puestos.turnoDe(r);
    if (!ahora.isBefore(turnos.fin(t))) {
      return Resultado.de("FUERA_DE_VENTANA", "Ese turno ya terminó.");
    }
    Turnos.Fase fase = turnos.fase(t, ahora);
    if (fase == Turnos.Fase.ANTES_DE_VENTANA) {
      return Resultado.de(
          "FUERA_DE_VENTANA",
          "Todavía es temprano: tu llegada se puede validar desde 10 minutos antes del turno.");
    }
    if (repo.retenEnCamino(r.id()).isPresent() || repo.cambioEnCamino(r.id()).isPresent()) {
      return Resultado.de(
          "LO_DECIDE_EL_OPERADOR",
          "Ya enviaron a otra persona a cubrir tu puesto. Avisa al operador que llegaste: él lo"
              + " resuelve.");
    }
    int edadMax = repo.configEntero("relevo.lectura_max_edad_min", 5);
    OperacionRepositorio.LecturaDeApp la = repo.ultimaLecturaDeApp(agenteId).orElse(null);
    if (la == null
        || la.dispositivoId() == null
        || la.dispositivoId() != celularId
        || !la.conHoraDeToma()
        || la.lectura().edadSegundos() > edadMax * 60L) {
      return Resultado.de(
          "SIN_LECTURA",
          "Todavía no llega tu ubicación. Ten el GPS activado, espera un momento y vuelve a"
              + " tocar.");
    }
    OperacionRepositorio.Lectura l = la.lectura();
    if (la.simulada()) {
      return Resultado.de(
          "UBICACION_SIMULADA",
          "Tu celular indica una ubicación simulada. Desactívala en los ajustes: así no se puede"
              + " validar tu llegada.");
    }
    if (la.tardia()) {
      return Resultado.de(
          "LECTURA_TARDIA",
          "Tu ubicación llegó con retraso por falta de señal. Espera la siguiente o avisa al"
              + " operador.");
    }
    if (!l.confiable()) {
      return Resultado.de(
          "GPS_DEBIL",
          "Tu GPS no está preciso en este momento. Sal a un lugar abierto, espera un momento y"
              + " vuelve a tocar.");
    }
    OperacionRepositorio.Relevo foco = puestos.enfocar(r, l);
    double d = Puestos.distancia(foco, l);
    if (d > foco.radioM()) {
      return new Resultado(
          "FUERA",
          "Estás a "
              + Puestos.metros(d)
              + " del punto de tu sede y la zona permitida es de "
              + foco.radioM()
              + " m. Acércate y vuelve a tocar. Si estás en la sede, avisa al operador.",
          d);
    }
    int cambiados;
    try {
      cambiados = repo.validarPorSistema(r.id(), l.id(), d, Puestos.numero(fase));
    } catch (DataAccessException e) {
      // El candado de la base no lo aceptó (por ejemplo, la lectura dejó de ser reciente justo en
      // ese instante). No se valida: lo decide el operador.
      LOG.warn("La base no aceptó validar la llegada: {}", ManejoDeErrores.notaParaElRegistro(e));
      throw e;
    }
    if (cambiados != 1) {
      return Resultado.de("YA_VALIDADO", "Tu puesto ya está validado. No tienes que hacer nada.");
    }
    bitacora.delSistema(
        r.sedeId(),
        "RELEVO_VALIDADO_APP",
        ServicioRelevos.detalleConPin(
            puestos.pinUsado(r, foco),
            "agente",
            agente,
            "distancia",
            Puestos.metros(d),
            "fase",
            String.valueOf(Puestos.numero(fase)),
            "precision",
            "±" + Puestos.metros(l.precisionM())));
    return new Resultado(
        "DENTRO", "Llegada validada: estás a " + Puestos.metros(d) + " del punto. Buen turno.", d);
  }

  /**
   * Puesto de titular que toca ahora: el del turno en curso o, si falta poco, el que empieza. Se
   * prefiere uno pendiente.
   */
  private Optional<OperacionRepositorio.Relevo> puestoQueToca(long agenteId, Instant ahora) {
    List<Turnos.TurnoOperativo> candidatos = new ArrayList<>();
    candidatos.add(turnos.de(ahora));
    Turnos.TurnoOperativo siguiente = turnos.propuesto(ahora);
    if (!candidatos.contains(siguiente)) {
      candidatos.add(siguiente);
    }
    OperacionRepositorio.Relevo primero = null;
    for (Turnos.TurnoOperativo t : candidatos) {
      Optional<OperacionRepositorio.Relevo> r =
          repo.puestoDelTitular(agenteId, t.fechaOperativa(), t.turno().name())
              .flatMap(repo::relevo);
      if (r.isPresent()) {
        if ("PENDIENTE".equals(r.get().estado())) {
          return r;
        }
        if (primero == null) {
          primero = r.get();
        }
      }
    }
    return Optional.ofNullable(primero);
  }
}
