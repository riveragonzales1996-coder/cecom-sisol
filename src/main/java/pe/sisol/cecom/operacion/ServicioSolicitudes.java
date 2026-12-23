package pe.sisol.cecom.operacion;

import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.registro.Bitacora;

/**
 * Solicitudes que alguien debe autorizar:
 *
 * <ul>
 *   <li>Doble turno (D35): lo pide el operador y lo autoriza el supervisor de la zona (o el
 *       administrador). Recién autorizado, el puesto queda cubierto y las horas pasan al tareo.
 *   <li>Cambio de sede (D41, D84): lo pide el supervisor o el operador, con motivo, y lo autoriza
 *       el administrador o el supervisor de la zona (puede ser la misma persona que lo pidió: queda
 *       en la bitácora quién pidió y quién autorizó). El puesto queda cubierto cuando el servidor
 *       confirma la llegada.
 *   <li>Urgencia (D69): si nadie responde en N minutos, puede autorizar un supervisor de otra zona,
 *       con motivo. Queda marcado en la bitácora.
 * </ul>
 */
@Service
public class ServicioSolicitudes {

  /** Una solicitud tal como la ve una persona, con lo que ella puede hacer. */
  public record Item(
      OperacionRepositorio.Solicitud solicitud,
      boolean puedoDecidir,
      boolean puedoRetirar,
      boolean urgente) {}

  public record Bandeja(List<Item> solicitudes, List<Item> urgentes, int esperaUrgenteMin) {}

  /** Resultado de decidir: si la solicitud quedó sin efecto, hecho = false. */
  public record Decision(boolean hecho, String mensaje) {}

  private final OperacionRepositorio repo;
  private final Puestos puestos;
  private final Bitacora bitacora;
  private final ServicioRelevos relevos;

  public ServicioSolicitudes(
      OperacionRepositorio repo, Puestos puestos, Bitacora bitacora, ServicioRelevos relevos) {
    this.repo = repo;
    this.puestos = puestos;
    this.bitacora = bitacora;
    this.relevos = relevos;
  }

  private static String nombreZona(String codigo) {
    return switch (codigo) {
      case "NORTE" -> "Norte";
      case "SUR" -> "Sur";
      case "ESTE" -> "Este";
      case "CENTRO" -> "Centro";
      default -> codigo;
    };
  }

  private void sinOtraPendiente(long relevoId) {
    if (repo.tienePendiente(relevoId)) {
      throw ErrorDeNegocio.conflicto(
          "Este puesto ya tiene una solicitud pendiente: espera la decisión o retírala.");
    }
    if (repo.cambioEnCamino(relevoId).isPresent()) {
      throw ErrorDeNegocio.conflicto(
          "Ya hay un cambio de sede autorizado hacia este puesto: confirma su llegada.");
    }
    if (repo.retenEnCamino(relevoId).isPresent()) {
      throw ErrorDeNegocio.conflicto(
          "Ya hay un retén en camino a este puesto: confirma su llegada o cancela el envío.");
    }
  }

  // ------------------------------------------------------------------ pedir

  @Transactional
  public String pedirDobleTurno(UsuarioActual quien, long relevoId, long agenteId, int horas) {
    if (horas < 1 || horas > 12) {
      throw ErrorDeNegocio.invalido("Las horas extras deben ser un número entero entre 1 y 12.");
    }
    OperacionRepositorio.Relevo r = puestos.cargar(quien, relevoId);
    Puestos.exigirPendiente(r);
    puestos.exigirTurnoAbierto(r);
    sinOtraPendiente(r.id());
    String hasta = puestos.finDelDoble(r, horas);
    ServicioRelevos.Opciones o = opcionesParaDoble(r);
    OperacionRepositorio.Opcion saliente =
        o.salientes().stream()
            .filter(x -> x.agenteId() == agenteId)
            .findFirst()
            .orElseThrow(
                () ->
                    ErrorDeNegocio.conflicto(
                        "Solo puede quedarse en doble turno un agente que trabajó en esta sede el"
                            + " turno anterior y que no tiene otro puesto ahora."));
    long id = repo.crearDobleTurno(r, agenteId, horas, quien.id());
    bitacora.deUsuario(
        quien,
        r.sedeId(),
        "DOBLE_TURNO_SOLICITADO",
        ServicioRelevos.detalle(
            "solicitud",
            String.valueOf(id),
            "agente",
            saliente.agente(),
            "horas",
            String.valueOf(horas),
            "puesto_de",
            r.titular()));
    return "Doble turno solicitado hasta las "
        + hasta
        + ". Debe autorizarlo el supervisor de la zona (o el administrador).";
  }

  private ServicioRelevos.Opciones opcionesParaDoble(OperacionRepositorio.Relevo r) {
    var antes = pe.sisol.cecom.dominio.Turnos.anterior(Puestos.turnoDe(r));
    return new ServicioRelevos.Opciones(
        repo.salientes(
            r.sedeId(),
            antes.fechaOperativa(),
            antes.turno().name(),
            r.fechaOperativa(),
            r.turno()),
        List.of(),
        List.of());
  }

  @Transactional
  public String pedirCambioSede(
      UsuarioActual quien, long relevoId, long relevoOrigenId, String texto) {
    String motivo =
        Puestos.motivo(texto, "Escribe un motivo breve del cambio de sede (mínimo 10 letras).");
    OperacionRepositorio.Relevo destino = puestos.cargar(quien, relevoId);
    Puestos.exigirPendiente(destino);
    puestos.exigirTurnoAbierto(destino);
    sinOtraPendiente(destino.id());
    Short zona = zonaDeCandidatos(quien, destino);
    boolean valido =
        repo
            .candidatosCambio(
                destino.id(), destino.fechaOperativa(), destino.turno(), destino.sedeId(), zona)
            .stream()
            .anyMatch(c -> c.id() == relevoOrigenId);
    if (!valido) {
      throw ErrorDeNegocio.conflicto(
          "Ese agente no puede salir en apoyo: debe estar validado en otra sede de la zona, que se"
              + " quede con al menos otro agente, y no estar ya en otro cambio de sede.");
    }
    OperacionRepositorio.Relevo origen =
        repo.relevo(relevoOrigenId)
            .orElseThrow(() -> ErrorDeNegocio.noExiste("El puesto de origen no existe."));
    long id = repo.crearCambioSede(destino, origen, motivo, quien.id());
    bitacora.deUsuario(
        quien,
        destino.sedeId(),
        "CAMBIO_SEDE_SOLICITADO",
        ServicioRelevos.detalle(
            "solicitud",
            String.valueOf(id),
            "agente",
            origen.titular(),
            "desde",
            origen.sedeNombre(),
            "puesto_de",
            destino.titular(),
            "motivo",
            motivo));
    return "Cambio de sede solicitado. Debe autorizarlo el administrador o el supervisor de la"
        + " zona.";
  }

  private Short zonaDeCandidatos(UsuarioActual quien, OperacionRepositorio.Relevo r) {
    if (quien.zonaLimitada() != null || repo.configEntero("cambio_sede.otra_zona", 0) != 1) {
      return r.zonaId();
    }
    return null;
  }

  // ------------------------------------------------------------------ decidir

  private static String permisoNormal(OperacionRepositorio.Solicitud s) {
    return "DOBLE_TURNO".equals(s.tipo()) ? "DOBLE_TURNO_AUTORIZAR" : "CAMBIO_SEDE_AUTORIZAR";
  }

  /** ¿Puede decidirla como responsable (sin urgencia)? */
  static boolean decideNormal(UsuarioActual quien, OperacionRepositorio.Solicitud s) {
    return quien.puede(permisoNormal(s)) && quien.esDeSuZona(s.zonaId());
  }

  /** ¿Puede autorizarla por urgencia (supervisor de otra zona, D69)? */
  static boolean decideUrgente(UsuarioActual quien, OperacionRepositorio.Solicitud s) {
    return quien.puede("AUTORIZACION_URGENTE")
        && "SUPERVISOR".equals(quien.rol())
        && !quien.todasSusZonas().isEmpty()
        && !quien.esDeSuZona(s.zonaId());
  }

  private OperacionRepositorio.Solicitud pendiente(long id) {
    OperacionRepositorio.Solicitud s =
        repo.solicitud(id).orElseThrow(() -> ErrorDeNegocio.noExiste("Esa solicitud no existe."));
    if (!"PENDIENTE".equals(s.estado())) {
      throw ErrorDeNegocio.conflicto("Esta solicitud ya fue resuelta. Actualiza la pantalla.");
    }
    return s;
  }

  @Transactional
  public Decision autorizar(UsuarioActual quien, long id, String texto) {
    OperacionRepositorio.Solicitud s = pendiente(id);
    boolean urgente = false;
    String motivo = null;
    if (!decideNormal(quien, s)) {
      if (!decideUrgente(quien, s)) {
        throw new ErrorDeNegocio(403, "No te corresponde decidir esta solicitud.");
      }
      int espera = repo.configEntero("autorizacion.urgente_min", 10);
      if (s.minutos() < espera) {
        throw ErrorDeNegocio.conflicto(
            "Aún no puedes autorizarla: la autorización urgente se habilita cuando pasan "
                + espera
                + " minutos sin respuesta (faltan "
                + (espera - s.minutos())
                + ").");
      }
      motivo =
          Puestos.motivo(
              texto,
              "Escribe por qué autorizas en lugar del responsable (mínimo 10 letras). Por"
                  + " ejemplo: «el supervisor de la zona no contesta».");
      urgente = true;
    } else {
      motivo = Puestos.motivoOpcional(texto);
    }
    OperacionRepositorio.Relevo r =
        repo.relevo(s.relevoId())
            .orElseThrow(() -> ErrorDeNegocio.noExiste("El puesto no existe."));
    if (!"PENDIENTE".equals(r.estado())) {
      repo.dejarSinEfecto(r.id(), quien.id());
      bitacora.deUsuario(
          quien,
          r.sedeId(),
          "SOLICITUD_SIN_EFECTO",
          ServicioRelevos.detalle("solicitud", String.valueOf(s.id())));
      return new Decision(
          false, "El puesto ya se cubrió de otra forma: la solicitud quedó sin efecto.");
    }
    puestos.exigirTurnoAbierto(r);
    String hasta = "DOBLE_TURNO".equals(s.tipo()) ? puestos.finDelDoble(r, s.horas()) : null;
    if (repo.resolver(s.id(), "AUTORIZADA", quien.id(), urgente, motivo) != 1) {
      throw ErrorDeNegocio.conflicto("Otra persona decidió esta solicitud un instante antes.");
    }
    String sufijo = urgente ? " (autorización urgente)" : "";
    if ("DOBLE_TURNO".equals(s.tipo())) {
      long registro =
          bitacora.deUsuario(
              quien,
              r.sedeId(),
              "DOBLE_TURNO_AUTORIZADO",
              detalleDecision(s, urgente, motivo, "horas", String.valueOf(s.horas())));
      long contingencia =
          repo.registrarContingencia(
              "DOBLE_TURNO", r, s.agenteId(), null, s.id(), registro, null, quien.id());
      repo.registrarHorasExtra(s.agenteId(), r, s.horas(), contingencia, quien.id());
      OperacionRepositorio.EnvioReten reten = repo.retenEnCamino(r.id()).orElse(null);
      puestos.cerrar(r, "CUBIERTO_DOBLE_TURNO", null, null, puestos.fase(r), quien);
      return new Decision(
          true,
          "Doble turno autorizado"
              + sufijo
              + ": "
              + s.agente()
              + " cubre el puesto hasta las "
              + hasta
              + ", "
              + s.horas()
              + " h extras al tareo. Dile que abra su app para que se vea su ubicación."
              + relevos.devolverRetenEnCamino(quien, r, reten));
    }
    bitacora.deUsuario(
        quien,
        r.sedeId(),
        "CAMBIO_SEDE_AUTORIZADO",
        detalleDecision(s, urgente, motivo, "desde", s.sedeOrigen()));
    bitacora.deUsuario(
        quien,
        s.sedeOrigenId(),
        "CAMBIO_SEDE_SALIDA",
        ServicioRelevos.detalle(
            "solicitud", String.valueOf(s.id()), "agente", s.agente(), "hacia", s.sedeNombre()));
    return new Decision(
        true,
        "Cambio de sede autorizado"
            + sufijo
            + ": "
            + s.agente()
            + " sale de "
            + s.sedeOrigen()
            + ". El puesto queda cubierto cuando su app confirme la llegada.");
  }

  private static java.util.Map<String, String> detalleDecision(
      OperacionRepositorio.Solicitud s,
      boolean urgente,
      String motivo,
      String clave2,
      String valor2) {
    java.util.Map<String, String> d =
        ServicioRelevos.detalle(
            "solicitud",
            String.valueOf(s.id()),
            "agente",
            s.agente(),
            clave2,
            valor2,
            "pidio",
            s.solicitadoPor());
    if (urgente) {
      d.put("urgente", "Sí: nadie de la zona respondió a tiempo");
    }
    if (motivo != null) {
      d.put("motivo", motivo);
    }
    return d;
  }

  @Transactional
  public String rechazar(UsuarioActual quien, long id, String texto) {
    OperacionRepositorio.Solicitud s = pendiente(id);
    if (!decideNormal(quien, s)) {
      throw new ErrorDeNegocio(
          403, "No te corresponde decidir esta solicitud (la urgencia solo sirve para autorizar).");
    }
    String motivo = Puestos.motivoOpcional(texto);
    if (repo.resolver(s.id(), "RECHAZADA", quien.id(), false, motivo) != 1) {
      throw ErrorDeNegocio.conflicto("Otra persona decidió esta solicitud un instante antes.");
    }
    bitacora.deUsuario(
        quien,
        s.sedeId(),
        "DOBLE_TURNO".equals(s.tipo()) ? "DOBLE_TURNO_RECHAZADO" : "CAMBIO_SEDE_RECHAZADO",
        detalleDecision(s, false, motivo, "zona", nombreZona(s.zona())));
    return "Solicitud rechazada. El puesto sigue pendiente.";
  }

  @Transactional
  public String retirar(UsuarioActual quien, long id) {
    OperacionRepositorio.Solicitud s = pendiente(id);
    if (s.solicitadoPorId() != quien.id()) {
      throw new ErrorDeNegocio(403, "Solo quien hizo la solicitud puede retirarla.");
    }
    if (repo.resolver(s.id(), "SIN_EFECTO", quien.id(), false, null) != 1) {
      throw ErrorDeNegocio.conflicto("Otra persona decidió esta solicitud un instante antes.");
    }
    bitacora.deUsuario(
        quien,
        s.sedeId(),
        "SOLICITUD_RETIRADA",
        ServicioRelevos.detalle("solicitud", String.valueOf(s.id()), "agente", s.agente()));
    return "Solicitud retirada.";
  }

  // ------------------------------------------------------------------ ver

  @Transactional(readOnly = true)
  public Bandeja bandeja(UsuarioActual quien) {
    List<Item> lista = new ArrayList<>();
    for (OperacionRepositorio.Solicitud s : repo.solicitudesRecientes(null)) {
      boolean pendiente = "PENDIENTE".equals(s.estado());
      lista.add(
          new Item(
              s,
              pendiente && decideNormal(quien, s),
              pendiente && s.solicitadoPorId() == quien.id(),
              false));
    }
    int espera = repo.configEntero("autorizacion.urgente_min", 10);
    List<Item> urgentes = new ArrayList<>();
    if (quien.limitadoASusZonas()
        && !quien.todasSusZonas().isEmpty()
        && quien.puede("AUTORIZACION_URGENTE")) {
      // D69: solo ve estas solicitudes, no el resto de la otra zona.
      for (OperacionRepositorio.Solicitud s :
          repo.urgentesDeOtrasZonas(quien.todasSusZonas(), espera)) {
        urgentes.add(new Item(s, decideUrgente(quien, s), false, true));
      }
    }
    return new Bandeja(lista, urgentes, espera);
  }
}
