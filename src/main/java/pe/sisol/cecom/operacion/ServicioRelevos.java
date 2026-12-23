package pe.sisol.cecom.operacion;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.dominio.Turnos;
import pe.sisol.cecom.registro.Bitacora;

/**
 * Lo que la base hace con un puesto del turno: validarlo con el celular del agente, validarlo con
 * una excepción y motivo escrito, enviarle un retén o confirmar la llegada de quien viene a
 * cubrirlo (retén o agente en cambio de sede). El retén cubre el puesto recién cuando el servidor
 * comprueba que llegó (D76). Cada acción queda en la bitácora con la sede, para que el supervisor
 * de esa zona la vea.
 */
@Service
public class ServicioRelevos {

  /**
   * Qué agentes pueden cubrir un puesto, según lo que la persona tiene permitido hacer.
   *
   * @param horasMax cuántas horas extras se pueden pedir como máximo en un doble turno
   * @param desdeAhora si esas horas se cuentan desde ahora y no desde que empezó el turno, porque
   *     el puesto ya lo cubrió otro doble turno que terminó (D273)
   */
  public record Opciones(
      List<OperacionRepositorio.Opcion> salientes,
      List<OperacionRepositorio.Opcion> retenes,
      List<OperacionRepositorio.Opcion> cambios,
      int horasMax,
      boolean desdeAhora) {}

  private final OperacionRepositorio repo;
  private final Puestos puestos;
  private final Bitacora bitacora;

  public ServicioRelevos(OperacionRepositorio repo, Puestos puestos, Bitacora bitacora) {
    this.repo = repo;
    this.puestos = puestos;
    this.bitacora = bitacora;
  }

  /**
   * Si el puesto tenía un cambio de sede autorizado y el agente aún no llegaba, al cubrirse de otra
   * forma ese agente vuelve a su sede. Queda en la bitácora de las dos sedes.
   */
  private String devolverCambioEnCamino(
      UsuarioActual quien, OperacionRepositorio.Relevo r, OperacionRepositorio.Solicitud c) {
    if (c == null) {
      return "";
    }
    Map<String, String> d =
        detalle(
            "solicitud",
            String.valueOf(c.id()),
            "agente",
            c.agente(),
            "vuelve_a",
            c.sedeOrigen(),
            "motivo",
            "El puesto de destino se cubrió antes de que llegara");
    bitacora.deUsuario(quien, r.sedeId(), "CAMBIO_SEDE_SIN_LLEGADA", d);
    bitacora.deUsuario(quien, c.sedeOrigenId(), "CAMBIO_SEDE_SIN_LLEGADA", d);
    return " " + c.agente() + " ya no viene: vuelve a " + c.sedeOrigen() + ".";
  }

  /**
   * Si el puesto tenía un retén en camino y se cubrió de otra forma, el envío queda sin efecto y el
   * retén vuelve a estar disponible en su zona. Llamar DESPUÉS de cerrar el puesto.
   */
  String devolverRetenEnCamino(
      UsuarioActual quien, OperacionRepositorio.Relevo r, OperacionRepositorio.EnvioReten e) {
    if (e == null || repo.cerrarEnvioReten(e.id(), "SIN_EFECTO", quien.id(), null) != 1) {
      return "";
    }
    bitacora.deUsuario(
        quien,
        r.sedeId(),
        "RETEN_SIN_LLEGADA",
        detalle(
            "reten",
            e.agente(),
            "puesto_de",
            r.titular(),
            "motivo",
            "El puesto se cubrió antes de que llegara: el retén queda libre en su zona"));
    return " El retén " + e.agente() + " ya no hace falta: queda libre en su zona.";
  }

  /** Lo que estaba en camino o por decidir para un puesto que ya se cerró. */
  String liberarPendientes(
      UsuarioActual quien,
      OperacionRepositorio.Relevo r,
      OperacionRepositorio.Solicitud cambio,
      OperacionRepositorio.EnvioReten reten) {
    repo.dejarSinEfecto(r.id(), quien.id());
    return devolverCambioEnCamino(quien, r, cambio) + devolverRetenEnCamino(quien, r, reten);
  }

  /** Igual que detalle(), y anota desde qué pin adicional se midió (si no fue el principal). */
  static Map<String, String> detalleConPin(String pin, String... claveValor) {
    Map<String, String> m = detalle(claveValor);
    if (pin != null) {
      m.put("pin", pin);
    }
    return m;
  }

  static Map<String, String> detalle(String... claveValor) {
    Map<String, String> m = new LinkedHashMap<>();
    for (int i = 0; i + 1 < claveValor.length; i += 2) {
      m.put(claveValor[i], claveValor[i + 1]);
    }
    return m;
  }

  @Transactional
  public String validar(UsuarioActual quien, long relevoId) {
    OperacionRepositorio.Relevo r = puestos.cargar(quien, relevoId);
    Puestos.exigirPendiente(r);
    Turnos.Fase fase = puestos.exigirVentana(r);
    OperacionRepositorio.Lectura l = puestos.lecturaValida(r.titularId(), r.titular());
    OperacionRepositorio.Relevo foco = puestos.enfocar(r, l);
    double d = Puestos.distancia(foco, l);
    if (d > foco.radioM()) {
      throw ErrorDeNegocio.conflicto(
          r.titular()
              + " está a "
              + Puestos.metros(d)
              + " y la geocerca es de "
              + foco.radioM()
              + " m. Solo se valida con una excepción y un motivo escrito.");
    }
    OperacionRepositorio.Solicitud enCamino = repo.cambioEnCamino(r.id()).orElse(null);
    OperacionRepositorio.EnvioReten reten = repo.retenEnCamino(r.id()).orElse(null);
    puestos.cerrar(r, "VALIDADO", l.id(), d, fase, quien);
    bitacora.deUsuario(
        quien,
        r.sedeId(),
        "RELEVO_VALIDADO",
        detalleConPin(
            puestos.pinUsado(r, foco),
            "agente",
            r.titular(),
            "distancia",
            Puestos.metros(d),
            "fase",
            String.valueOf(Puestos.numero(fase))));
    return "Relevo validado: "
        + r.titular()
        + " a "
        + Puestos.metros(d)
        + " del punto."
        + liberarPendientes(quien, r, enCamino, reten);
  }

  @Transactional
  public String excepcion(UsuarioActual quien, long relevoId, String texto) {
    String motivo =
        Puestos.motivo(
            texto, "El motivo debe tener al menos 10 letras. Sin motivo escrito no hay excepción.");
    OperacionRepositorio.Relevo r = puestos.cargar(quien, relevoId);
    Puestos.exigirPendiente(r);
    Turnos.Fase fase = puestos.exigirVentana(r);
    OperacionRepositorio.Lectura l = puestos.lecturaValida(r.titularId(), r.titular());
    OperacionRepositorio.Relevo foco = puestos.enfocar(r, l);
    double d = Puestos.distancia(foco, l);
    if (d <= foco.radioM()) {
      throw ErrorDeNegocio.conflicto(
          r.titular() + " está dentro de la geocerca: valida el relevo normalmente.");
    }
    OperacionRepositorio.Solicitud enCamino = repo.cambioEnCamino(r.id()).orElse(null);
    OperacionRepositorio.EnvioReten reten = repo.retenEnCamino(r.id()).orElse(null);
    repo.registrarExcepcion(r.id(), motivo, quien.id(), d, l.id());
    puestos.cerrar(r, "VALIDADO_CON_EXCEPCION", l.id(), d, fase, quien);
    bitacora.deUsuario(
        quien,
        r.sedeId(),
        "RELEVO_EXCEPCION",
        detalleConPin(
            puestos.pinUsado(r, foco),
            "agente",
            r.titular(),
            "distancia",
            Puestos.metros(d),
            "radio",
            foco.radioM() + " m",
            "motivo",
            motivo));
    return "Relevo validado con excepción: "
        + r.titular()
        + " a "
        + Puestos.metros(d)
        + ". El motivo quedó en la bitácora."
        + liberarPendientes(quien, r, enCamino, reten);
  }

  @Transactional
  public String despacharReten(UsuarioActual quien, long relevoId, long asignacionReten) {
    OperacionRepositorio.Relevo r = puestos.cargar(quien, relevoId);
    Puestos.exigirPendiente(r);
    puestos.exigirTurnoAbierto(r);
    if (repo.retenEnCamino(r.id()).isPresent()) {
      throw ErrorDeNegocio.conflicto(
          "Ya hay un retén en camino a este puesto: confirma su llegada o cancela el envío.");
    }
    if (repo.cambioEnCamino(r.id()).isPresent()) {
      throw ErrorDeNegocio.conflicto(
          "Ya hay un agente en cambio de sede en camino a este puesto: confirma su llegada.");
    }
    OperacionRepositorio.Opcion reten =
        repo.retenDisponible(asignacionReten, r.zonaId(), r.fechaOperativa(), r.turno())
            .orElseThrow(
                () ->
                    ErrorDeNegocio.conflicto(
                        "Ese retén no está disponible: debe ser de la misma zona y del mismo turno,"
                            + " y no haber salido ya a otra sede."));
    // Un retén no tiene puesto propio: el cambio por fuerza mayor no sirve para moverlo.
    puestos.exigirConCelular(
        reten.agenteId(),
        reten.agente(),
        "Elige a otro retén, un doble turno o un cambio de sede.");
    if (repo.marcarRetenDespachado(reten.id(), r.sedeId()) != 1) {
      throw ErrorDeNegocio.conflicto("Ese retén acaba de salir a otra sede. Elige otro.");
    }
    long envio = repo.crearEnvioReten(r, reten, quien.id());
    bitacora.deUsuario(
        quien,
        r.sedeId(),
        "RETEN_DESPACHADO",
        detalle(
            "reten",
            reten.agente(),
            "puesto_de",
            r.titular(),
            "envio",
            String.valueOf(envio),
            "aviso",
            "Se avisa al supervisor de la zona. Cubre el puesto cuando se confirme su llegada"));
    return "Retén "
        + reten.agente()
        + " enviado al puesto de "
        + r.titular()
        + ". El puesto queda cubierto cuando se confirme su llegada (el servidor mide su"
        + " ubicación).";
  }

  @Transactional
  public String cancelarReten(UsuarioActual quien, long relevoId, String texto) {
    String motivo =
        Puestos.motivo(texto, "Escribe por qué se cancela el envío del retén (mínimo 10 letras).");
    OperacionRepositorio.Relevo r = puestos.cargar(quien, relevoId);
    Puestos.exigirPendiente(r);
    OperacionRepositorio.EnvioReten e =
        repo.retenEnCamino(r.id())
            .orElseThrow(
                () -> ErrorDeNegocio.conflicto("Este puesto no tiene un retén en camino."));
    if (repo.cerrarEnvioReten(e.id(), "CANCELADO", quien.id(), motivo) != 1) {
      throw ErrorDeNegocio.conflicto(
          "Otra persona resolvió este envío un instante antes. Actualiza la pantalla.");
    }
    bitacora.deUsuario(
        quien,
        r.sedeId(),
        "RETEN_CANCELADO",
        detalle("reten", e.agente(), "puesto_de", r.titular(), "motivo", motivo));
    return "Envío cancelado: el retén "
        + e.agente()
        + " queda libre en su zona y el puesto sigue pendiente.";
  }

  /**
   * Confirma la llegada de quien viene a cubrir el puesto: un retén enviado o un agente en cambio
   * de sede autorizado. El servidor mide la distancia con la última lectura confiable de SU
   * celular; si vienen los dos, cubre el puesto el primero que esté dentro de la geocerca.
   */
  @Transactional
  public String confirmarLlegada(UsuarioActual quien, long relevoId) {
    OperacionRepositorio.Relevo r = puestos.cargar(quien, relevoId);
    puestos.bloquearPendiente(r); // D273: quien dobla puede estar marcando en este instante
    puestos.exigirTurnoAbierto(r);
    OperacionRepositorio.EnvioReten reten = repo.retenEnCamino(r.id()).orElse(null);
    OperacionRepositorio.Solicitud cambio = repo.cambioEnCamino(r.id()).orElse(null);
    if (reten == null && cambio == null) {
      throw ErrorDeNegocio.conflicto(
          "Este puesto no tiene un retén ni un cambio de sede en camino.");
    }
    StringBuilder porQue = new StringBuilder();
    if (reten != null) {
      try {
        return llegaReten(quien, r, reten, cambio);
      } catch (ErrorDeNegocio e) {
        if (cambio == null) {
          throw e;
        }
        porQue.append(e.getMessage()).append(' ');
      }
    }
    try {
      return llegaCambio(quien, r, cambio, reten);
    } catch (ErrorDeNegocio e) {
      if (porQue.length() == 0) {
        throw e;
      }
      throw ErrorDeNegocio.conflicto(porQue.append(e.getMessage()).toString());
    }
  }

  private String llegaReten(
      UsuarioActual quien,
      OperacionRepositorio.Relevo r,
      OperacionRepositorio.EnvioReten e,
      OperacionRepositorio.Solicitud cambio) {
    OperacionRepositorio.Lectura l = puestos.lecturaValida(e.agenteId(), e.agente() + " (retén)");
    if (!repo.lecturaPosteriorAlEnvio(l.id(), e.id())) {
      throw ErrorDeNegocio.conflicto(
          "Aún no llega una ubicación del retén "
              + e.agente()
              + " enviada después de su salida. Espera la siguiente lectura de su celular.");
    }
    OperacionRepositorio.Relevo foco = puestos.enfocar(r, l);
    double d = Puestos.distancia(foco, l);
    if (d > foco.radioM()) {
      throw ErrorDeNegocio.conflicto(
          "El retén "
              + e.agente()
              + " aún no llega: está a "
              + Puestos.metros(d)
              + " y la geocerca es de "
              + foco.radioM()
              + " m.");
    }
    if (repo.registrarLlegadaReten(e.id(), d, l.id(), quien.id()) != 1) {
      throw ErrorDeNegocio.conflicto(
          "Otra persona resolvió este envío un instante antes. Actualiza la pantalla.");
    }
    long registro =
        bitacora.deUsuario(
            quien,
            r.sedeId(),
            "RETEN_LLEGADA",
            detalleConPin(
                puestos.pinUsado(r, foco),
                "reten",
                e.agente(),
                "puesto_de",
                r.titular(),
                "distancia",
                Puestos.metros(d),
                "envio",
                String.valueOf(e.id())));
    repo.registrarContingencia(
        "DESPACHO_RETEN", r, e.agenteId(), e.asignacionId(), null, registro, null, quien.id());
    puestos.cerrar(r, "CUBIERTO_RETEN", l.id(), d, puestos.fase(r), quien);
    return "El retén "
        + e.agente()
        + " llegó: está a "
        + Puestos.metros(d)
        + " del punto. Puesto cubierto."
        + liberarPendientes(quien, r, cambio, null);
  }

  private String llegaCambio(
      UsuarioActual quien,
      OperacionRepositorio.Relevo r,
      OperacionRepositorio.Solicitud c,
      OperacionRepositorio.EnvioReten reten) {
    OperacionRepositorio.Lectura l = puestos.lecturaValida(c.agenteId(), c.agente());
    OperacionRepositorio.Relevo foco = puestos.enfocar(r, l);
    double d = Puestos.distancia(foco, l);
    if (d > foco.radioM()) {
      throw ErrorDeNegocio.conflicto(
          c.agente()
              + " aún no llega: está a "
              + Puestos.metros(d)
              + " y la geocerca es de "
              + foco.radioM()
              + " m.");
    }
    repo.registrarLlegada(c.id(), d, l.id());
    puestos.cerrar(r, "CUBIERTO_CAMBIO_SEDE", l.id(), d, puestos.fase(r), quien);
    bitacora.deUsuario(
        quien,
        r.sedeId(),
        "CAMBIO_SEDE_LLEGADA",
        detalleConPin(
            puestos.pinUsado(r, foco),
            "agente",
            c.agente(),
            "desde",
            c.sedeOrigen(),
            "distancia",
            Puestos.metros(d),
            "solicitud",
            String.valueOf(c.id())));
    return c.agente()
        + " llegó: está a "
        + Puestos.metros(d)
        + " del punto. Puesto cubierto."
        + liberarPendientes(quien, r, null, reten);
  }

  /** Agentes que podrían cubrir el puesto, filtrados por lo que la persona puede hacer. */
  @Transactional(readOnly = true)
  public Opciones opciones(UsuarioActual quien, long relevoId) {
    OperacionRepositorio.Relevo r = puestos.cargar(quien, relevoId);
    Turnos.TurnoOperativo t = Puestos.turnoDe(r);
    Turnos.TurnoOperativo antes = Turnos.anterior(t);
    List<OperacionRepositorio.Opcion> salientes =
        quien.puede("CONTINGENCIA_REGISTRAR")
            ? repo.salientes(
                r.sedeId(),
                antes.fechaOperativa(),
                antes.turno().name(),
                r.fechaOperativa(),
                r.turno())
            : List.of();
    List<OperacionRepositorio.Opcion> retenes =
        quien.puede("RETEN_DESPACHAR")
            ? repo.retenesDisponibles(r.zonaId(), r.fechaOperativa(), r.turno())
            : List.of();
    List<OperacionRepositorio.Opcion> cambios =
        quien.puede("CAMBIO_SEDE_SOLICITAR")
            ? repo.candidatosCambio(
                r.id(), r.fechaOperativa(), r.turno(), r.sedeId(), zonaDeCandidatos(quien, r))
            : List.of();
    boolean desdeAhora = repo.reabiertoTrasDoble(r.id());
    return new Opciones(
        salientes,
        retenes,
        cambios,
        desdeAhora ? puestos.horasQueQuedan(r) : Puestos.HORAS_MAX,
        desdeAhora);
  }

  /** De qué zona pueden venir los agentes en cambio de sede (D41: por defecto, la misma). */
  Short zonaDeCandidatos(UsuarioActual quien, OperacionRepositorio.Relevo r) {
    if (quien.zonaLimitada() != null || repo.configEntero("cambio_sede.otra_zona", 0) != 1) {
      return r.zonaId();
    }
    return null;
  }
}
