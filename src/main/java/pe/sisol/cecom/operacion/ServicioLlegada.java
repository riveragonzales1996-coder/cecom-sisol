package pe.sisol.cecom.operacion;

import java.time.Duration;
import java.time.Instant;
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
 * Llegada validada por el sistema con la ubicación de la app (F2.2, D164): la del titular a su
 * puesto y, desde la segunda parte, la del retén enviado y la del agente con cambio de sede
 * autorizado (D179).
 *
 * <p>D273: también la de quien se queda en doble turno, pero esa NO se valida sola: al terminar su
 * turno todavía está en la sede, y estar ahí no dice que se queda. Cuenta cuando él toca el botón.
 *
 * <p>Solo se valida sola si TODO se cumple: el puesto sigue pendiente, el turno no terminó, no hay
 * otra cobertura en camino para el mismo puesto, y la última lectura de la app es de su celular
 * registrado, confiable, no simulada, llegó a tiempo, es reciente según la hora del servidor y está
 * dentro de la geocerca. Si algo falta, no se valida: decide el operador (D177, D182) y la app le
 * dice al agente qué pasa. La base lo comprueba otra vez con sus candados (V26, V27).
 */
@Service
public class ServicioLlegada {

  private static final Logger LOG = LoggerFactory.getLogger(ServicioLlegada.class);

  private static final String YA_VALIDADO = "YA_VALIDADO";
  private static final String YA_VALIDADO_TEXTO =
      "Tu llegada ya está registrada y el puesto está cubierto. No tienes que hacer nada.";

  /**
   * D273: cuando a su propio turno le falta menos que esto, ya no se le ofrece marcar un doble
   * turno que no marcó. Quien vuelve para SU ingreso lo tocaría por error: cobraría horas que no
   * trabajó y atrasaría su llegada.
   */
  private static final Duration SU_TURNO_VA_PRIMERO = Duration.ofHours(2);

  /** Respuesta para la app: un código fijo y un mensaje para el agente. */
  public record Resultado(String codigo, String mensaje, Double distanciaM) {
    static Resultado de(String codigo, String mensaje) {
      return new Resultado(codigo, mensaje, null);
    }

    public boolean validada() {
      return "DENTRO".equals(codigo);
    }
  }

  /** Por qué va el agente a ese puesto. */
  private enum Tipo {
    TITULAR,
    RETEN,
    CAMBIO,
    DOBLE
  }

  private record Mision(
      Tipo tipo,
      OperacionRepositorio.Relevo relevo,
      OperacionRepositorio.EnvioReten envio,
      OperacionRepositorio.Solicitud cambio,
      OperacionRepositorio.DoblePorMarcar doble) {}

  /** El doble turno que el agente tiene que marcar tocando el botón, y hasta cuándo vale (D273). */
  private record PorMarcar(Mision mision, Instant fin) {}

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
   * @param toco si el agente tocó el botón; false si solo llegó una ubicación. Quien se queda en la
   *     sede donde acaba de trabajar tiene que tocarlo (D273)
   */
  @Transactional
  public Resultado reportar(
      long agenteId, long celularId, String agente, Instant ahora, boolean toco) {
    List<Turnos.TurnoOperativo> candidatos = candidatos(agenteId, ahora);
    Mision m = misionQueToca(agenteId, candidatos, ahora).orElse(null);
    if (m == null && toco) {
      m = porMarcar(agenteId, ahora).map(PorMarcar::mision).orElse(null);
    }
    if (m == null) {
      for (Turnos.TurnoOperativo t : candidatos) {
        if (repo.llegoComoCobertura(agenteId, t.fechaOperativa(), t.turno().name())) {
          return Resultado.de(YA_VALIDADO, YA_VALIDADO_TEXTO);
        }
      }
      return Resultado.de(
          "SIN_PUESTO",
          "No tienes un puesto en este turno, ni te enviaron a cubrir otro. Si crees que es un"
              + " error, avisa al operador.");
    }
    OperacionRepositorio.Relevo r = m.relevo();
    if (!"PENDIENTE".equals(r.estado())) {
      return yaResuelto(m, agenteId);
    }
    Turnos.TurnoOperativo t = Puestos.turnoDe(r);
    if (!ahora.isBefore(turnos.fin(t))) {
      return Resultado.de("FUERA_DE_VENTANA", "Ese turno ya terminó.");
    }
    Turnos.Fase fase = turnos.fase(t, ahora);
    if (m.tipo() == Tipo.TITULAR && fase == Turnos.Fase.ANTES_DE_VENTANA) {
      return Resultado.de(
          "FUERA_DE_VENTANA",
          "Todavía es temprano: tu llegada se puede validar desde una hora antes del turno.");
    }
    if (otraCoberturaEnCamino(m)) {
      return Resultado.de(
          "LO_DECIDE_EL_OPERADOR",
          m.tipo() == Tipo.TITULAR
              ? "Ya enviaron a otra persona a cubrir tu puesto. Avisa al operador que llegaste:"
                  + " él lo resuelve."
              : "Hay otra persona en camino a ese puesto. Avisa al operador que llegaste: él lo"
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
          "Tu GPS no está preciso ("
              + medidoHace(l.edadSegundos())
              + "). Sal a un lugar abierto, espera un momento y vuelve a tocar.");
    }
    if (m.tipo() == Tipo.RETEN && !repo.lecturaPosteriorAlEnvio(l.id(), m.envio().id())) {
      return Resultado.de(
          "SIN_LECTURA",
          "Todavía no llega una ubicación tuya de después de que te enviaron. Espera un momento y"
              + " vuelve a tocar.");
    }
    if (m.tipo() == Tipo.DOBLE && !repo.lecturaRecibidaDesde(l.id(), m.doble().autorizadoEn())) {
      return Resultado.de(
          "SIN_LECTURA",
          "Todavía no llega una ubicación tuya de después de que te autorizaron. Espera un momento"
              + " y vuelve a tocar.");
    }
    OperacionRepositorio.Relevo foco = puestos.enfocar(r, l);
    double d = Puestos.distancia(foco, l);
    if (d > foco.radioM()) {
      return new Resultado(
          "FUERA",
          "Estás a "
              + Puestos.metros(d)
              + " del punto de "
              + (m.tipo() == Tipo.TITULAR ? "tu sede" : r.sedeNombre())
              + " y la zona permitida es de "
              + foco.radioM()
              + " m ("
              + medidoHace(l.edadSegundos())
              + "). Acércate y vuelve a tocar. Si estás en la sede, avisa al operador.",
          d);
    }
    // Nadie más lo valida mientras tanto: si otra persona lo resolvió un instante antes, ya está.
    if (!repo.bloquearSiPendiente(r.id())) {
      return yaResuelto(m, agenteId);
    }
    // Hallazgo 297: está dentro de la geocerca ya corregida, pero su última ubicación se midió con
    // la anterior y el candado de la base (V27, V39) no la acepta. La regla es la misma: no se
    // valida. Solo cambia lo que se le dice, porque con su siguiente ubicación se arregla solo.
    if (repo.medidaFueraAntesDeCorregirLaGeocerca(l.id(), r.sedeId())) {
      return Resultado.de(
          "SIN_LECTURA", // todas las apps lo conocen: «Esperando tu ubicación» e «Intentar de
          // nuevo»
          "Tu última ubicación es de antes de que se corrigiera la zona de la sede. Espera 2"
              + " minutos y vuelve a tocar; si sigue igual, avisa al operador.");
    }
    try {
      return switch (m.tipo()) {
        case TITULAR -> cerrarTitular(r, foco, l, d, fase, agente);
        case RETEN -> cerrarReten(r, m.envio(), foco, l, d, fase, agente);
        case CAMBIO -> cerrarCambio(r, m.cambio(), foco, l, d, fase, agente);
        case DOBLE -> cerrarDoble(m, agenteId, foco, l, d, fase, agente);
      };
    } catch (DataAccessException e) {
      // El candado de la base no lo aceptó (por ejemplo, la lectura dejó de ser reciente justo en
      // ese instante). No se valida: lo decide el operador.
      LOG.warn("La base no aceptó validar la llegada: {}", ManejoDeErrores.notaParaElRegistro(e));
      throw e;
    }
  }

  /**
   * El puesto ya no está pendiente. Quien venía a marcar un doble turno puede haberlo marcado él
   * mismo un instante antes (tocó dos veces) o haber perdido la autorización: son mensajes
   * distintos (D273).
   */
  private Resultado yaResuelto(Mision m, long agenteId) {
    OperacionRepositorio.Relevo r = m.relevo();
    if (m.tipo() != Tipo.DOBLE
        || repo.llegoComoCobertura(agenteId, r.fechaOperativa(), r.turno())) {
      return Resultado.de(YA_VALIDADO, YA_VALIDADO_TEXTO);
    }
    return Resultado.de(
        "SIN_PUESTO", // lo conocen todas las apps instaladas
        "Ese doble turno ya no está vigente: el puesto lo cubrió otra persona o se retiró la"
            + " autorización. Si crees que es un error, avisa al operador.");
  }

  /**
   * Hallazgo 213: de hace cuánto es la ubicación con la que se midió. La llegada se mide con la
   * última ubicación que envió el celular, que puede tener unos minutos: si el agente caminó desde
   * entonces, así entiende por qué el sistema todavía lo ve lejos y que basta con esperar la
   * siguiente.
   */
  static String medidoHace(long edadSegundos) {
    long minutos = Math.max(0, edadSegundos) / 60;
    return "medido con tu ubicación de hace "
        + (minutos == 0 ? "menos de 1 min" : minutos + " min");
  }

  private Resultado cerrarTitular(
      OperacionRepositorio.Relevo r,
      OperacionRepositorio.Relevo foco,
      OperacionRepositorio.Lectura l,
      double d,
      Turnos.Fase fase,
      String agente) {
    if (repo.cerrarPorSistema(r.id(), "VALIDADO", l.id(), d, Puestos.numero(fase)) != 1) {
      return Resultado.de(YA_VALIDADO, YA_VALIDADO_TEXTO);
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

  private Resultado cerrarReten(
      OperacionRepositorio.Relevo r,
      OperacionRepositorio.EnvioReten e,
      OperacionRepositorio.Relevo foco,
      OperacionRepositorio.Lectura l,
      double d,
      Turnos.Fase fase,
      String agente) {
    if (repo.registrarLlegadaRetenPorSistema(e.id(), d, l.id()) != 1) {
      return Resultado.de(YA_VALIDADO, YA_VALIDADO_TEXTO);
    }
    long registro =
        bitacora.delSistema(
            r.sedeId(),
            "RETEN_LLEGADA_APP",
            ServicioRelevos.detalleConPin(
                puestos.pinUsado(r, foco),
                "reten",
                agente,
                "puesto_de",
                r.titular(),
                "distancia",
                Puestos.metros(d),
                "precision",
                "±" + Puestos.metros(l.precisionM()),
                "envio",
                String.valueOf(e.id())));
    repo.registrarContingenciaPorSistema(r, e.agenteId(), e.asignacionId(), registro);
    repo.cerrarPorSistema(r.id(), "CUBIERTO_RETEN", l.id(), d, Puestos.numero(fase));
    return new Resultado(
        "DENTRO",
        "Llegada validada: estás a "
            + Puestos.metros(d)
            + " del punto. Cubres el puesto de "
            + r.titular()
            + " en "
            + r.sedeNombre()
            + ".",
        d);
  }

  private Resultado cerrarCambio(
      OperacionRepositorio.Relevo r,
      OperacionRepositorio.Solicitud c,
      OperacionRepositorio.Relevo foco,
      OperacionRepositorio.Lectura l,
      double d,
      Turnos.Fase fase,
      String agente) {
    repo.registrarLlegada(c.id(), d, l.id());
    repo.cerrarPorSistema(r.id(), "CUBIERTO_CAMBIO_SEDE", l.id(), d, Puestos.numero(fase));
    bitacora.delSistema(
        r.sedeId(),
        "CAMBIO_SEDE_LLEGADA_APP",
        ServicioRelevos.detalleConPin(
            puestos.pinUsado(r, foco),
            "agente",
            agente,
            "desde",
            c.sedeOrigen(),
            "distancia",
            Puestos.metros(d),
            "precision",
            "±" + Puestos.metros(l.precisionM()),
            "solicitud",
            String.valueOf(c.id())));
    return new Resultado(
        "DENTRO",
        "Llegada validada: estás a "
            + Puestos.metros(d)
            + " del punto. Cubres el puesto de "
            + r.titular()
            + " en "
            + r.sedeNombre()
            + ".",
        d);
  }

  /**
   * D273: el agente marcó su doble turno. Recién aquí el puesto queda cubierto y nacen la
   * contingencia y las horas extras, a nombre de quien lo autorizó. El puesto ya está bloqueado.
   */
  private Resultado cerrarDoble(
      Mision m,
      long agenteId,
      OperacionRepositorio.Relevo foco,
      OperacionRepositorio.Lectura l,
      double d,
      Turnos.Fase fase,
      String agente) {
    OperacionRepositorio.Relevo r = m.relevo();
    OperacionRepositorio.DoblePorMarcar doble = m.doble();
    OperacionRepositorio.EnvioReten reten = repo.retenEnCamino(r.id()).orElse(null);
    if (repo.marcarDoble(doble.solicitudId(), d, l.id()) != 1) {
      return yaResuelto(m, agenteId);
    }
    long contingencia =
        repo.registrarContingencia(
            "DOBLE_TURNO",
            r,
            agenteId,
            null,
            doble.solicitudId(),
            doble.bitacoraId(),
            null,
            doble.autorizoId());
    repo.registrarHorasExtra(agenteId, r, doble.horas(), contingencia, doble.autorizoId());
    repo.cerrarPorSistema(r.id(), "CUBIERTO_DOBLE_TURNO", l.id(), d, Puestos.numero(fase));
    // Cubre el primero que llega: el retén que venía en camino queda libre en su zona.
    boolean retenLibre =
        reten != null
            && repo.cerrarEnvioReten(reten.id(), "SIN_EFECTO", doble.autorizoId(), null) == 1;
    // Si mientras tanto pidieron a otro para este puesto, eso ya no vale: al terminar estas horas
    // se podría autorizar y se pagarían otra vez las mismas.
    List<Long> otras = repo.dejarSinEfecto(r.id(), doble.autorizoId());
    // La bitácora va al final: quien cancela un envío o decide una solicitud primero toca eso y
    // después la bitácora. En otro orden, los dos a la vez se trabarían.
    String horas = String.valueOf(doble.horas());
    String hasta = DobleTurno.hora(doble.fin());
    bitacora.delSistema(
        r.sedeId(),
        "DOBLE_TURNO_LLEGADA_APP",
        ServicioRelevos.detalleConPin(
            puestos.pinUsado(r, foco),
            "agente",
            agente,
            "puesto_de",
            r.titular(),
            "distancia",
            Puestos.metros(d),
            "precision",
            "±" + Puestos.metros(l.precisionM()),
            "horas",
            horas,
            "hasta",
            hasta,
            "solicitud",
            String.valueOf(doble.solicitudId())));
    if (retenLibre) {
      bitacora.delSistema(
          r.sedeId(),
          "RETEN_SIN_LLEGADA",
          ServicioRelevos.detalle(
              "reten",
              reten.agente(),
              "puesto_de",
              r.titular(),
              "motivo",
              "El puesto se cubrió antes de que llegara: el retén queda libre en su zona"));
    }
    for (long otra : otras) {
      bitacora.delSistema(
          r.sedeId(),
          "SOLICITUD_SIN_EFECTO",
          ServicioRelevos.detalle(
              "solicitud",
              String.valueOf(otra),
              "motivo",
              "El puesto se cubrió con el doble turno de " + agente));
    }
    return new Resultado(
        "DENTRO",
        "Llegada validada: estás a "
            + Puestos.metros(d)
            + " del punto. Te quedas en doble turno en "
            + r.sedeNombre()
            + " hasta las "
            + hasta
            + " y tus "
            + horas
            + " h extras ya quedaron registradas.",
        d);
  }

  /**
   * Hasta cuándo valen las horas del doble turno que el agente todavía no marca, si lo puede marcar
   * ahora (D273): uno autorizado en «Sedes y relevos», o una cobertura por horas (D121) en la misma
   * sede donde acaba de trabajar.
   */
  @Transactional(readOnly = true)
  public Optional<Instant> faltaMarcarHasta(long agenteId, Instant ahora) {
    return porMarcar(agenteId, ahora).map(PorMarcar::fin);
  }

  /**
   * Su propio ingreso va siempre primero: si tiene un puesto al que llegar, o su turno empieza en
   * menos de dos horas, no se le ofrece.
   */
  private Optional<PorMarcar> porMarcar(long agenteId, Instant ahora) {
    Optional<PorMarcar> p =
        repo.doblePorMarcar(agenteId, turnos.de(ahora), ahora)
            .flatMap(d -> porMarcar(Tipo.DOBLE, d.relevoId(), d, d.fin()))
            .or(
                () ->
                    repo.coberturaPorMarcar(agenteId, ahora)
                        .flatMap(c -> porMarcar(Tipo.TITULAR, c.relevoId(), null, c.fin())));
    if (p.isEmpty()
        || repo.leTocaTurnoEn(agenteId, ahora, SU_TURNO_VA_PRIMERO)
        || misionQueToca(agenteId, candidatos(agenteId, ahora), ahora).isPresent()) {
      return Optional.empty();
    }
    return p;
  }

  private Optional<PorMarcar> porMarcar(
      Tipo tipo, long relevoId, OperacionRepositorio.DoblePorMarcar doble, Instant fin) {
    return repo.relevo(relevoId)
        .map(r -> new PorMarcar(new Mision(tipo, r, null, null, doble), fin));
  }

  /**
   * Si el agente tiene ahora un puesto al que llegar: su puesto de titular pendiente, o el que va a
   * cubrir (retén enviado o cambio de sede autorizado). Solo lee: con esto la app muestra o esconde
   * «Reportar mi llegada» (la app nunca lo decide).
   */
  @Transactional(readOnly = true)
  public boolean llegadaPendiente(long agenteId, Instant ahora) {
    return misionQueToca(agenteId, candidatos(agenteId, ahora), ahora)
        .map(m -> "PENDIENTE".equals(m.relevo().estado()))
        .orElse(false);
  }

  /**
   * El puesto donde la llegada del agente ya está registrada, en el turno en curso o en el que
   * empieza: el suyo validado, o el que cubrió como retén o por cambio de sede. Vacío si todavía no
   * llegó a ninguno.
   */
  @Transactional(readOnly = true)
  public Optional<Long> puestoConLlegada(long agenteId, Instant ahora) {
    for (Turnos.TurnoOperativo t : candidatos(agenteId, ahora)) {
      Optional<Long> id = repo.puestoOcupado(agenteId, t.fechaOperativa(), t.turno().name(), ahora);
      if (id.isPresent()) {
        return id;
      }
    }
    return Optional.empty();
  }

  /** Si hay otra cobertura en camino al mismo puesto: entonces decide el operador (D182). */
  private boolean otraCoberturaEnCamino(Mision m) {
    long id = m.relevo().id();
    return switch (m.tipo()) {
      case TITULAR -> repo.retenEnCamino(id).isPresent() || repo.cambioEnCamino(id).isPresent();
      case RETEN -> repo.cambioEnCamino(id).isPresent();
      case CAMBIO -> repo.retenEnCamino(id).isPresent();
      case DOBLE -> false; // ya está en la sede: cubre el primero que llega (D273)
    };
  }

  /**
   * El turno en curso y, si falta poco, el que empieza: desde una hora antes (D265). Quien todavía
   * está trabajando el turno en curso no puede llegar tan temprano al siguiente (está en su puesto,
   * y el sistema lo daría por llegado solo): para él vale desde 10 minutos antes. Si ya entregó el
   * puesto a su relevo, el turno en curso terminó para él.
   */
  private List<Turnos.TurnoOperativo> candidatos(long agenteId, Instant ahora) {
    Turnos.TurnoOperativo actual = turnos.de(ahora);
    String turno = actual.turno().name();
    if (repo.salioPorRelevo(agenteId, actual.fechaOperativa(), turno)) {
      return List.of(turnos.porEmpezar(ahora));
    }
    Turnos.TurnoOperativo siguiente =
        repo.trabajaEn(agenteId, actual, ahora)
            ? turnos.propuesto(ahora)
            : turnos.porEmpezar(ahora);
    return siguiente.equals(actual) ? List.of(actual) : List.of(actual, siguiente);
  }

  /**
   * A qué puesto va el agente ahora: primero el que va a cubrir (retén enviado o cambio de sede
   * autorizado), después el suyo de titular, prefiriendo uno pendiente.
   */
  private Optional<Mision> misionQueToca(
      long agenteId, List<Turnos.TurnoOperativo> candidatos, Instant ahora) {
    for (Turnos.TurnoOperativo t : candidatos) {
      String turno = t.turno().name();
      Optional<Long> reten = repo.puestoDelRetenEnCamino(agenteId, t.fechaOperativa(), turno);
      if (reten.isPresent()) {
        Optional<OperacionRepositorio.Relevo> r = repo.relevo(reten.get());
        Optional<OperacionRepositorio.EnvioReten> e = repo.retenEnCamino(reten.get());
        if (r.isPresent() && e.isPresent() && e.get().agenteId() == agenteId) {
          return Optional.of(new Mision(Tipo.RETEN, r.get(), e.get(), null, null));
        }
      }
      Optional<Long> cambio = repo.puestoDelCambioEnCamino(agenteId, t.fechaOperativa(), turno);
      if (cambio.isPresent()) {
        Optional<OperacionRepositorio.Relevo> r = repo.relevo(cambio.get());
        Optional<OperacionRepositorio.Solicitud> c = repo.cambioEnCamino(cambio.get());
        if (r.isPresent() && c.isPresent() && c.get().agenteId() == agenteId) {
          return Optional.of(new Mision(Tipo.CAMBIO, r.get(), null, c.get(), null));
        }
      }
    }
    OperacionRepositorio.Relevo primero = null;
    for (Turnos.TurnoOperativo t : candidatos) {
      Optional<OperacionRepositorio.Relevo> r =
          repo.puestoDelTitular(agenteId, t.fechaOperativa(), t.turno().name(), ahora)
              .flatMap(repo::relevo);
      if (r.isPresent()) {
        if ("PENDIENTE".equals(r.get().estado())) {
          return Optional.of(new Mision(Tipo.TITULAR, r.get(), null, null, null));
        }
        if (primero == null) {
          primero = r.get();
        }
      }
    }
    return Optional.ofNullable(primero).map(r -> new Mision(Tipo.TITULAR, r, null, null, null));
  }
}
