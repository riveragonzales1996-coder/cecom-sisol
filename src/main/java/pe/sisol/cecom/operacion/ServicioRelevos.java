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
 * una excepción y motivo escrito, cubrirlo con un retén o registrar la llegada de un agente en
 * cambio de sede. Cada acción queda en la bitácora con la sede, para que el supervisor de esa zona
 * la vea.
 */
@Service
public class ServicioRelevos {

  /** Qué agentes pueden cubrir un puesto, según lo que la persona tiene permitido hacer. */
  public record Opciones(
      List<OperacionRepositorio.Opcion> salientes,
      List<OperacionRepositorio.Opcion> retenes,
      List<OperacionRepositorio.Opcion> cambios) {}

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
    double d = Puestos.distancia(r, l);
    if (d > r.radioM()) {
      throw ErrorDeNegocio.conflicto(
          r.titular()
              + " está a "
              + Puestos.metros(d)
              + " y la geocerca es de "
              + r.radioM()
              + " m. Solo se valida con una excepción y un motivo escrito.");
    }
    OperacionRepositorio.Solicitud enCamino = repo.cambioEnCamino(r.id()).orElse(null);
    puestos.cerrar(r, "VALIDADO", l.id(), d, fase, quien);
    bitacora.deUsuario(
        quien,
        r.sedeId(),
        "RELEVO_VALIDADO",
        detalle(
            "agente",
            r.titular(),
            "distancia",
            Puestos.metros(d),
            "fase",
            String.valueOf(Puestos.numero(fase))));
    repo.dejarSinEfecto(r.id(), quien.id());
    return "Relevo validado: "
        + r.titular()
        + " a "
        + Puestos.metros(d)
        + " del punto."
        + devolverCambioEnCamino(quien, r, enCamino);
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
    double d = Puestos.distancia(r, l);
    if (d <= r.radioM()) {
      throw ErrorDeNegocio.conflicto(
          r.titular() + " está dentro de la geocerca: valida el relevo normalmente.");
    }
    OperacionRepositorio.Solicitud enCamino = repo.cambioEnCamino(r.id()).orElse(null);
    repo.registrarExcepcion(r.id(), motivo, quien.id(), d, l.id());
    puestos.cerrar(r, "VALIDADO_CON_EXCEPCION", l.id(), d, fase, quien);
    bitacora.deUsuario(
        quien,
        r.sedeId(),
        "RELEVO_EXCEPCION",
        detalle(
            "agente",
            r.titular(),
            "distancia",
            Puestos.metros(d),
            "radio",
            r.radioM() + " m",
            "motivo",
            motivo));
    repo.dejarSinEfecto(r.id(), quien.id());
    return "Relevo validado con excepción: "
        + r.titular()
        + " a "
        + Puestos.metros(d)
        + ". El motivo quedó en la bitácora."
        + devolverCambioEnCamino(quien, r, enCamino);
  }

  @Transactional
  public String despacharReten(UsuarioActual quien, long relevoId, long asignacionReten) {
    OperacionRepositorio.Relevo r = puestos.cargar(quien, relevoId);
    Puestos.exigirPendiente(r);
    puestos.exigirTurnoAbierto(r);
    OperacionRepositorio.Opcion reten =
        repo.retenDisponible(asignacionReten, r.zonaId(), r.fechaOperativa(), r.turno())
            .orElseThrow(
                () ->
                    ErrorDeNegocio.conflicto(
                        "Ese retén no está disponible: debe ser de la misma zona y del mismo turno,"
                            + " y no haber salido ya a otra sede."));
    long registro =
        bitacora.deUsuario(
            quien,
            r.sedeId(),
            "RETEN_DESPACHADO",
            detalle(
                "reten",
                reten.agente(),
                "puesto_de",
                r.titular(),
                "aviso",
                "Se avisa al supervisor de la zona"));
    repo.registrarContingencia(
        "DESPACHO_RETEN", r, reten.agenteId(), reten.id(), null, registro, null, quien.id());
    if (repo.marcarRetenDespachado(reten.id(), r.sedeId()) != 1) {
      throw ErrorDeNegocio.conflicto("Ese retén acaba de salir a otra sede. Elige otro.");
    }
    OperacionRepositorio.Solicitud enCamino = repo.cambioEnCamino(r.id()).orElse(null);
    puestos.cerrar(r, "CUBIERTO_RETEN", null, null, puestos.fase(r), quien);
    repo.dejarSinEfecto(r.id(), quien.id());
    return "Retén "
        + reten.agente()
        + " enviado al puesto de "
        + r.titular()
        + "."
        + devolverCambioEnCamino(quien, r, enCamino);
  }

  @Transactional
  public String confirmarLlegada(UsuarioActual quien, long relevoId) {
    OperacionRepositorio.Relevo r = puestos.cargar(quien, relevoId);
    Puestos.exigirPendiente(r);
    puestos.exigirTurnoAbierto(r);
    OperacionRepositorio.Solicitud c =
        repo.cambioEnCamino(r.id())
            .orElseThrow(
                () ->
                    ErrorDeNegocio.conflicto(
                        "Este puesto no tiene un cambio de sede autorizado en camino."));
    OperacionRepositorio.Lectura l = puestos.lecturaValida(c.agenteId(), c.agente());
    double d = Puestos.distancia(r, l);
    if (d > r.radioM()) {
      throw ErrorDeNegocio.conflicto(
          c.agente()
              + " aún no llega: está a "
              + Puestos.metros(d)
              + " y la geocerca es de "
              + r.radioM()
              + " m.");
    }
    repo.registrarLlegada(c.id(), d, l.id());
    puestos.cerrar(r, "CUBIERTO_CAMBIO_SEDE", l.id(), d, puestos.fase(r), quien);
    bitacora.deUsuario(
        quien,
        r.sedeId(),
        "CAMBIO_SEDE_LLEGADA",
        detalle(
            "agente",
            c.agente(),
            "desde",
            c.sedeOrigen(),
            "distancia",
            Puestos.metros(d),
            "solicitud",
            String.valueOf(c.id())));
    return c.agente() + " llegó: está a " + Puestos.metros(d) + " del punto. Puesto cubierto.";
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
    return new Opciones(salientes, retenes, cambios);
  }

  /** De qué zona pueden venir los agentes en cambio de sede (D41: por defecto, la misma). */
  Short zonaDeCandidatos(UsuarioActual quien, OperacionRepositorio.Relevo r) {
    if (quien.zonaLimitada() != null || repo.configEntero("cambio_sede.otra_zona", 0) != 1) {
      return r.zonaId();
    }
    return null;
  }
}
