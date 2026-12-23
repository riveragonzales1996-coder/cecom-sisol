package pe.sisol.cecom.operacion;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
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
 *       administrador). El puesto sigue pendiente hasta que el agente toca «Reportar mi llegada»
 *       dentro de la sede; recién ahí queda cubierto y las horas pasan al tareo (D273). Si no lo
 *       marca, la autorización se puede retirar, o queda sin efecto al cubrirse con otro.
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

  /** A quien no tiene celular no se le pide ni se le autoriza un cambio de sede (D275). */
  private static final String SOLO_POR_FUERZA_MAYOR =
      "Elige a otro; para moverlo, el administrador usa «Cambio de sede por fuerza mayor».";

  private final OperacionRepositorio repo;
  private final Puestos puestos;
  private final Bitacora bitacora;

  public ServicioSolicitudes(OperacionRepositorio repo, Puestos puestos, Bitacora bitacora) {
    this.repo = repo;
    this.puestos = puestos;
    this.bitacora = bitacora;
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
    if (horas < 1 || horas > Puestos.HORAS_MAX) {
      throw ErrorDeNegocio.invalido("Las horas extras deben ser un número entero entre 1 y 12.");
    }
    OperacionRepositorio.Relevo r = puestos.cargar(quien, relevoId);
    Puestos.exigirPendiente(r);
    puestos.exigirTurnoAbierto(r);
    sinOtraPendiente(r.id());
    if (puestos.leTocaSuTurno(r, agenteId)) {
      throw DobleTurno.yaNoLoPuedeMarcar("Cubre el puesto con otro.");
    }
    // D273: si ya terminó otro doble turno de ese puesto o de ese agente, las horas se cuentan
    // desde ahora (al minuto, como las guarda la base) y no pasan de las que le quedan al turno.
    Instant cuentaDesde = null;
    if (yaTerminoOtro(r, agenteId)) {
      int quedan = puestos.horasQueQuedan(r);
      if (horas > quedan) {
        throw ErrorDeNegocio.conflicto(
            "Al turno le quedan " + quedan + " h: pide como máximo " + quedan + ".");
      }
      cuentaDesde = puestos.ahora().truncatedTo(ChronoUnit.MINUTES);
    }
    String hasta = puestos.finDelDoble(r, cuentaDesde, horas);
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

  /**
   * Si en ese turno ya terminó otro doble turno de ese puesto, o de ese agente en cualquier puesto:
   * entonces las horas del nuevo se cuentan desde que se pide, para no pagar dos veces las mismas
   * (D273). Lo mismo decide la base al guardar la solicitud.
   */
  private boolean yaTerminoOtro(OperacionRepositorio.Relevo r, long agenteId) {
    return repo.reabiertoTrasDoble(r.id())
        || repo.yaDoblo(agenteId, r.fechaOperativa(), r.turno(), puestos.ahora());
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
        List.of(),
        Puestos.HORAS_MAX,
        false);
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
    puestos.exigirConCelular(origen.titularId(), origen.titular(), SOLO_POR_FUERZA_MAYOR);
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
    // El puesto se reserva antes de tocar la solicitud: alguien puede estar marcando o cubriéndolo
    // en este instante (D273). Gana el primero y nadie se queda trabado.
    if (!repo.bloquearSiPendiente(r.id())) {
      // Si el agente acaba de marcar, el sistema ya la dejó sin efecto y ya lo anotó.
      if (!repo.dejarSinEfecto(r.id(), quien.id()).isEmpty()) {
        bitacora.deUsuario(
            quien,
            r.sedeId(),
            "SOLICITUD_SIN_EFECTO",
            ServicioRelevos.detalle("solicitud", String.valueOf(s.id())));
      }
      return new Decision(
          false, "El puesto ya se cubrió de otra forma: la solicitud quedó sin efecto.");
    }
    puestos.exigirTurnoAbierto(r);
    boolean doble = "DOBLE_TURNO".equals(s.tipo());
    if (!doble) {
      puestos.exigirConCelular(s.agenteId(), s.agente(), SOLO_POR_FUERZA_MAYOR);
    }
    if (doble && s.cuentaDesde() == null && yaTerminoOtro(r, s.agenteId())) {
      // Se pidió justo cuando otro marcaba el suyo: contaría desde que empezó el turno unas horas
      // que ya se pagaron. Pedida de nuevo, cuenta desde ese momento.
      throw ErrorDeNegocio.conflicto(
          "Después de esta solicitud terminó otro doble turno de ese puesto o de ese agente, y sus"
              + " horas ya se contaron. Recházala y pídela otra vez: contará desde que se pide.");
    }
    if (doble && puestos.leTocaSuTurno(r, s.agenteId())) {
      throw DobleTurno.yaNoLoPuedeMarcar("Rechaza esta solicitud y cubre el puesto con otro.");
    }
    String hasta = doble ? puestos.finDelDoble(r, s.cuentaDesde(), s.horas()) : null;
    // D273: el puesto espera a una sola persona. Si había otro doble turno autorizado que nadie
    // marcó, queda sin efecto.
    OperacionRepositorio.SinMarcar anterior = repo.retirarSinMarcar(r.id()).orElse(null);
    if (repo.resolver(s.id(), "AUTORIZADA", quien.id(), urgente, motivo) != 1) {
      throw ErrorDeNegocio.conflicto("Otra persona decidió esta solicitud un instante antes.");
    }
    String sufijo = urgente ? " (autorización urgente)" : "";
    String retirado = anotarSinMarcar(quien, r, anterior);
    if (doble) {
      long registro =
          bitacora.deUsuario(
              quien,
              r.sedeId(),
              "DOBLE_TURNO_AUTORIZADO",
              detalleDecision(s, urgente, motivo, "horas", String.valueOf(s.horas())));
      repo.anotarAutorizacion(s.id(), registro);
      return new Decision(
          true,
          "Doble turno autorizado"
              + sufijo
              + ": "
              + s.agente()
              + " puede quedarse hasta las "
              + hasta
              + ". El puesto sigue PENDIENTE: "
              + comoSeMarca(quien, r, s)
              + " Si no se queda, cúbrelo con otro."
              + (repo.retenEnCamino(r.id()).isPresent()
                  ? " También hay un retén en camino: cubre el puesto el primero que llegue."
                  : "")
              + retirado);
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
            + ". El puesto queda cubierto cuando su app confirme la llegada."
            + retirado);
  }

  /**
   * Qué falta para que un doble turno ya autorizado cubra el puesto: que lo marque el agente con su
   * app o, si no tiene celular, que lo registre el operador (D275). El supervisor autoriza, pero no
   * registra: no se le dice que lo haga él.
   */
  private String comoSeMarca(
      UsuarioActual quien, OperacionRepositorio.Relevo r, OperacionRepositorio.Solicitud s) {
    if (repo.sinCelular(s.agenteId())) {
      return "no tiene celular; "
          + (puestos.ahora().isBefore(puestos.inicio(r)) ? "cuando empiece el turno, " : "")
          + (quien.puede("RELEVO_VALIDAR") ? "registra" : "el operador registra")
          + " en «Sedes y relevos» que se quedó. Recién ahí cubre el puesto y entran sus "
          + s.horas()
          + " h extras.";
    }
    return "dile que abra su app y toque «Reportar mi llegada» dentro de la sede; recién ahí cubre"
        + " el puesto y entran sus "
        + s.horas()
        + " h extras."
        + puestos.cuandoSaleElBoton(r, s);
  }

  /** Anota que un doble turno autorizado quedó sin efecto porque se autorizó a otra persona. */
  private String anotarSinMarcar(
      UsuarioActual quien, OperacionRepositorio.Relevo r, OperacionRepositorio.SinMarcar anterior) {
    if (anterior == null) {
      return "";
    }
    bitacora.deUsuario(
        quien,
        r.sedeId(),
        "DOBLE_TURNO_SIN_MARCAR",
        ServicioRelevos.detalle(
            "solicitud",
            String.valueOf(anterior.solicitudId()),
            "agente",
            anterior.agente(),
            "puesto_de",
            r.titular(),
            "motivo",
            "Se autorizó a otra persona para ese puesto"));
    return " El doble turno autorizado de " + anterior.agente() + " quedó sin efecto.";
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

  /** Un doble turno ya autorizado que el agente todavía no marcó (D273). */
  private static boolean faltaQueMarque(OperacionRepositorio.Solicitud s) {
    return "DOBLE_TURNO".equals(s.tipo()) && "AUTORIZADA".equals(s.estado()) && !s.cubrio();
  }

  /**
   * ¿Puede retirarla? Mientras está pendiente, quien la pidió. Si es un doble turno autorizado que
   * nadie marcó, también quien puede autorizarlo en esa zona (D273).
   */
  static boolean puedeRetirar(UsuarioActual quien, OperacionRepositorio.Solicitud s) {
    if (faltaQueMarque(s)) {
      return s.solicitadoPorId() == quien.id() || decideNormal(quien, s);
    }
    return "PENDIENTE".equals(s.estado()) && s.solicitadoPorId() == quien.id();
  }

  @Transactional
  public String retirar(UsuarioActual quien, long id) {
    OperacionRepositorio.Solicitud a = repo.solicitud(id).orElse(null);
    if (a != null && faltaQueMarque(a)) {
      return retirarAutorizado(quien, a);
    }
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

  /** Retira un doble turno autorizado que nadie marcó: el agente ya no puede marcarlo (D273). */
  private String retirarAutorizado(UsuarioActual quien, OperacionRepositorio.Solicitud s) {
    if (!puedeRetirar(quien, s)) {
      throw new ErrorDeNegocio(
          403,
          "Un doble turno autorizado solo lo retira quien lo pidió o quien puede autorizarlo en esa"
              + " zona.");
    }
    if (!repo.bloquearSiPendiente(s.relevoId())
        || repo.retirarSinMarcar(s.relevoId()).filter(x -> x.solicitudId() == s.id()).isEmpty()) {
      throw ErrorDeNegocio.conflicto(
          "Esa autorización ya no se puede retirar: el agente ya marcó o alguien la resolvió."
              + " Actualiza la pantalla.");
    }
    bitacora.deUsuario(
        quien,
        s.sedeId(),
        "SOLICITUD_RETIRADA",
        ServicioRelevos.detalle("solicitud", String.valueOf(s.id()), "agente", s.agente()));
    return "Doble turno retirado. El puesto sigue pendiente y "
        + s.agente()
        + " ya no puede marcarlo.";
  }

  // ------------------------------------------------------------------ ver

  @Transactional(readOnly = true)
  public Bandeja bandeja(UsuarioActual quien) {
    List<Item> lista = new ArrayList<>();
    for (OperacionRepositorio.Solicitud s : repo.solicitudesRecientes(null)) {
      boolean pendiente = "PENDIENTE".equals(s.estado());
      lista.add(new Item(s, pendiente && decideNormal(quien, s), puedeRetirar(quien, s), false));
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
