package pe.sisol.cecom.cobertura;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.cobertura.CoberturaRepositorio.Candidato;
import pe.sisol.cecom.cobertura.CoberturaRepositorio.Solicitud;
import pe.sisol.cecom.dominio.TextoSeguro;
import pe.sisol.cecom.dominio.Turnos;
import pe.sisol.cecom.operacion.DobleTurno;
import pe.sisol.cecom.operacion.OperacionRepositorio;
import pe.sisol.cecom.operacion.Puestos;
import pe.sisol.cecom.programacion.ProgramacionRepositorio;
import pe.sisol.cecom.programacion.ServicioProgramacion;
import pe.sisol.cecom.registro.Bitacora;

/**
 * Cubrir un puesto sin asignar (F1.6, D113). Un puesto «sin asignar» es una plaza que la sede pide
 * en el turno y que nadie tiene programada. El operador registra la solicitud (sede, agente y
 * motivo) y la autoriza el supervisor de la zona o el administrador. Recién autorizada, el agente
 * queda programado en ese puesto: aparece como pendiente en «Sedes y relevos» y, cuando se valida
 * su relevo, el día entra a su tareo. Todo queda en la bitácora: quién pidió y quién autorizó.
 *
 * <p>El retén no pasa por aquí: se sigue enviando como siempre.
 */
@Service
public class ServicioCoberturas {

  private static final DateTimeFormatter DIA_MES_ANIO = DateTimeFormatter.ofPattern("dd/MM/yyyy");

  /**
   * Lo que ve quien va a pedir una cobertura para una sede en el turno actual.
   *
   * @param horasMax cuántas horas extras se pueden pedir como máximo en un doble turno
   * @param desdeAhora si esas horas se cuentan desde ahora y no desde que empezó el turno, porque
   *     en esa sede ya terminó otra cobertura por horas (D273)
   */
  public record Opciones(
      short sedeId,
      String sede,
      String fecha,
      String turno,
      int pide,
      int programados,
      int faltan,
      int pendientes,
      List<Candidato> candidatos,
      List<Candidato> candidatosDoble,
      int horasMax,
      boolean desdeAhora) {}

  /** Una solicitud tal como la ve una persona, con lo que ella puede hacer. */
  public record Item(
      Solicitud solicitud,
      boolean puedoDecidir,
      boolean puedoRetirar,
      boolean vencida,
      String aviso) {}

  /** Aviso para quien autoriza un doble turno seguido del turno propio del agente (D125). */
  static final String AVISO_TURNO_SEGUIDO =
      "Ojo: después de este apoyo le toca su turno propio. Serían más de 24 horas seguidas.";

  public record Bandeja(List<Item> solicitudes, boolean puedoPedir, boolean puedoAutorizar) {}

  /** Resultado de autorizar: si la solicitud quedó sin efecto, hecho = false. */
  public record Decision(boolean hecho, String mensaje) {}

  private final CoberturaRepositorio repo;
  private final ProgramacionRepositorio programacion;
  private final ServicioProgramacion servicioProgramacion;
  private final OperacionRepositorio operacion;
  private final Bitacora bitacora;
  private final Turnos turnos;
  private final Clock reloj;

  public ServicioCoberturas(
      CoberturaRepositorio repo,
      ProgramacionRepositorio programacion,
      ServicioProgramacion servicioProgramacion,
      OperacionRepositorio operacion,
      Bitacora bitacora,
      Turnos turnos,
      Clock reloj) {
    this.repo = repo;
    this.programacion = programacion;
    this.servicioProgramacion = servicioProgramacion;
    this.operacion = operacion;
    this.bitacora = bitacora;
    this.turnos = turnos;
    this.reloj = reloj;
  }

  private static String turnoTexto(String turno) {
    return "NOCTURNO".equals(turno) ? "noche" : "día";
  }

  private static String situacionTexto(String situacion) {
    return switch (situacion) {
      case "DESCANSO" -> "Trabaja en su día de descanso";
      case "FERIADO" -> "Trabaja en su feriado libre";
      case "DOBLE" -> "Doble turno: sale del turno anterior";
      default -> "No tenía nada programado ese día";
    };
  }

  private boolean terminado(LocalDate fecha, String turno, Instant ahora) {
    Instant fin = turnos.fin(new Turnos.TurnoOperativo(fecha, Turnos.Turno.valueOf(turno)));
    return !ahora.isBefore(fin);
  }

  private ProgramacionRepositorio.Sede sedeVisible(UsuarioActual quien, Short sedeId) {
    if (sedeId == null) {
      throw ErrorDeNegocio.invalido("Elige la sede.");
    }
    ProgramacionRepositorio.Sede sede =
        programacion
            .sede(sedeId)
            .orElseThrow(() -> ErrorDeNegocio.noExiste("Esa sede no existe o está dada de baja."));
    if (!quien.esDeSuZona(sede.zonaId())) {
      throw new ErrorDeNegocio(403, "Esa sede no es de tu zona.");
    }
    return sede;
  }

  // ------------------------------------------------------------------ pedir

  @Transactional(readOnly = true)
  public Opciones opciones(UsuarioActual quien, Short sedeId) {
    ProgramacionRepositorio.Sede sede = sedeVisible(quien, sedeId);
    Instant ahora = reloj.instant();
    Turnos.TurnoOperativo t = turnos.propuesto(ahora);
    String turno = t.turno().name();
    boolean desdeAhora = repo.terminoUna(sede.id(), t.fechaOperativa(), turno, ahora);
    int pide = sede.pide(turno);
    int programados = programacion.ocupadas(sede.id(), t.fechaOperativa(), turno);
    int faltan = Math.max(0, pide - programados);
    return new Opciones(
        sede.id(),
        sede.texto(),
        t.fechaOperativa().toString(),
        turno,
        pide,
        programados,
        faltan,
        repo.pendientes(sede.id(), t.fechaOperativa(), turno),
        faltan == 0
            ? List.of()
            : repo.candidatos(t.fechaOperativa(), turno, sede.zonaId(), null, null),
        faltan == 0
            ? List.of()
            : repo.candidatosDoble(t.fechaOperativa(), turno, sede.id(), sede.zonaId(), null, null),
        desdeAhora ? DobleTurno.horasQueQuedan(ahora, turnos.fin(t)) : Puestos.HORAS_MAX,
        desdeAhora);
  }

  @Transactional
  public String pedir(
      UsuarioActual quien, Short sedeId, Long agenteId, String texto, Integer horas) {
    if (horas != null && (horas < 1 || horas > Puestos.HORAS_MAX)) {
      throw ErrorDeNegocio.invalido("Las horas extras deben ser un número entero entre 1 y 12.");
    }
    ProgramacionRepositorio.Sede sede = sedeVisible(quien, sedeId);
    if (agenteId == null) {
      throw ErrorDeNegocio.invalido("Elige al agente que cubrirá el puesto.");
    }
    String motivo = TextoSeguro.limpiar(texto == null ? "" : texto, 300);
    if (motivo.codePointCount(0, motivo.length()) < 10) {
      throw ErrorDeNegocio.invalido(
          "Escribe el motivo de la cobertura (mínimo 10 letras). Por ejemplo: «el titular"
              + " renunció y aún no hay reemplazo».");
    }
    Instant ahora = reloj.instant();
    Turnos.TurnoOperativo t = turnos.propuesto(ahora);
    LocalDate f = t.fechaOperativa();
    String turno = t.turno().name();
    if (horas != null && desdeQueSePide(sede.id(), t, agenteId, ahora)) {
      int quedan = DobleTurno.horasQueQuedan(ahora, turnos.fin(t));
      if (horas > quedan) {
        throw ErrorDeNegocio.conflicto(
            "Al turno le quedan " + quedan + " h: pide como máximo " + quedan + ".");
      }
    }
    // Si esas horas ya pasaron, se avisa al pedirla.
    String hasta = horas == null ? "" : hasta(t, desdeCuando(sede.id(), t, agenteId, ahora), horas);
    programacion.bloquearPlaza(sede.id(), f, turno);
    int faltan = sede.pide(turno) - programacion.ocupadas(sede.id(), f, turno);
    if (faltan <= 0) {
      throw ErrorDeNegocio.conflicto(
          "Esta sede ya no tiene puestos sin asignar en este turno. Actualiza la pantalla.");
    }
    if (repo.pendientes(sede.id(), f, turno) >= faltan) {
      throw ErrorDeNegocio.conflicto(
          "Ya hay una solicitud pendiente por cada puesto sin asignar de esta sede: espera la"
              + " decisión o retírala.");
    }
    List<Candidato> validos =
        horas == null
            ? repo.candidatos(f, turno, sede.zonaId(), agenteId, null)
            : repo.candidatosDoble(f, turno, sede.id(), sede.zonaId(), agenteId, null);
    if (validos.isEmpty()) {
      throw ErrorDeNegocio.conflicto(
          horas == null
              ? "Ese agente no puede cubrir el puesto: ya tiene turno ese día, trabaja el turno"
                  + " pegado, está de permiso, descanso médico o vacaciones, o ya tiene otra"
                  + " solicitud pendiente."
              : "Ese agente no puede quedarse en doble turno: debe haber trabajado el turno"
                  + " anterior con su relevo validado, no tener puesto en este turno ni otra"
                  + " solicitud en curso.");
    }
    Candidato c = validos.get(0);
    long id = repo.crear(sede.id(), sede.zonaId(), f, turno, c.id(), motivo, horas, quien.id());
    Map<String, String> det = new LinkedHashMap<>();
    det.put("solicitud", String.valueOf(id));
    det.put("agente", c.nombre());
    det.put("turno", turnoTexto(turno) + " del " + DIA_MES_ANIO.format(f));
    det.put("situacion", situacionTexto(c.situacion()));
    if (horas != null) {
      det.put("horas", String.valueOf(horas));
      det.put("viene_de", c.sedeAnterior());
    }
    det.put("motivo", motivo);
    bitacora.deUsuario(quien, sede.id(), "COBERTURA_SOLICITADA", det);
    return (horas == null ? "Cobertura solicitada para " : "Doble turno solicitado para ")
        + c.nombre()
        + hasta
        + ". Debe autorizarla el supervisor de la zona (o el administrador).";
  }

  /**
   * Si las horas de un doble turno pedido a esa hora se cuentan desde que se pide: ya terminó otra
   * cobertura por horas en esa sede, u otro doble turno de ese mismo agente en cualquier puesto
   * (D273). Si no, se le pagarían dos veces las mismas horas.
   */
  private boolean desdeQueSePide(
      short sedeId, Turnos.TurnoOperativo t, long agenteId, Instant pedido) {
    String turno = t.turno().name();
    return repo.terminoUna(sedeId, t.fechaOperativa(), turno, pedido)
        || operacion.yaDoblo(agenteId, t.fechaOperativa(), turno, pedido);
  }

  /** Desde cuándo se cuentan esas horas: si no es desde que se piden, desde que empezó el turno. */
  private Instant desdeCuando(
      short sedeId, Turnos.TurnoOperativo t, long agenteId, Instant pedido) {
    return desdeQueSePide(sedeId, t, agenteId, pedido)
        ? pedido.truncatedTo(ChronoUnit.MINUTES)
        : turnos.inicio(t);
  }

  /** « hasta las 11:00», o falla si esas horas ya pasaron. */
  private String hasta(Turnos.TurnoOperativo t, Instant inicio, int horas) {
    return " hasta las "
        + DobleTurno.hastaCuando(
            inicio, DobleTurno.fin(inicio, horas, turnos.fin(t)), reloj.instant());
  }

  // ------------------------------------------------------------------ decidir

  private static boolean decide(UsuarioActual quien, Solicitud s) {
    return quien.puede("COBERTURA_AUTORIZAR") && quien.esDeSuZona(s.zonaId());
  }

  private Solicitud pendiente(long id) {
    Solicitud s =
        repo.solicitud(id).orElseThrow(() -> ErrorDeNegocio.noExiste("Esa solicitud no existe."));
    if (!"PENDIENTE".equals(s.estado())) {
      throw ErrorDeNegocio.conflicto("Esta solicitud ya fue resuelta. Actualiza la pantalla.");
    }
    return s;
  }

  private static String motivoOpcional(String texto) {
    String m = TextoSeguro.limpiar(texto == null ? "" : texto, 500);
    if (m.isEmpty()) {
      return null;
    }
    if (m.codePointCount(0, m.length()) < 10) {
      throw ErrorDeNegocio.invalido("Si escribes un motivo, que tenga al menos 10 letras.");
    }
    return m;
  }

  private Map<String, String> detalle(Solicitud s, String motivo) {
    Map<String, String> det = new LinkedHashMap<>();
    det.put("solicitud", String.valueOf(s.id()));
    det.put("agente", s.agente());
    det.put("turno", turnoTexto(s.turno()) + " del " + DIA_MES_ANIO.format(s.fecha()));
    det.put("pidio", s.solicitadoPor());
    if (s.horas() != null) {
      det.put("horas", String.valueOf(s.horas()));
    }
    if (motivo != null) {
      det.put("motivo", motivo);
    }
    return det;
  }

  private Decision sinEfecto(UsuarioActual quien, Solicitud s, String razon) {
    if (repo.resolver(s.id(), "SIN_EFECTO", quien.id(), null, null) != 1) {
      throw ErrorDeNegocio.conflicto("Otra persona decidió esta solicitud un instante antes.");
    }
    Map<String, String> det = detalle(s, null);
    det.put("razon", razon);
    bitacora.deUsuario(quien, s.sedeId(), "COBERTURA_SIN_EFECTO", det);
    return new Decision(false, razon + " La solicitud quedó sin efecto.");
  }

  @Transactional
  public Decision autorizar(UsuarioActual quien, long id, String texto) {
    Solicitud s = pendiente(id);
    if (!decide(quien, s)) {
      throw new ErrorDeNegocio(403, "No te corresponde decidir esta solicitud.");
    }
    String motivo = motivoOpcional(texto);
    Instant ahora = reloj.instant();
    if (terminado(s.fecha(), s.turno(), ahora)) {
      return sinEfecto(quien, s, "Ese turno ya terminó.");
    }
    ProgramacionRepositorio.Sede sede = programacion.sede(s.sedeId()).orElse(null);
    if (sede == null) {
      return sinEfecto(quien, s, "La sede fue dada de baja.");
    }
    programacion.bloquearPlaza(sede.id(), s.fecha(), s.turno());
    if (programacion.ocupadas(sede.id(), s.fecha(), s.turno()) >= sede.pide(s.turno())) {
      return sinEfecto(quien, s, "La sede ya no tiene puestos sin asignar en ese turno.");
    }
    List<Candidato> validos =
        s.horas() == null
            ? repo.candidatos(s.fecha(), s.turno(), sede.zonaId(), s.agenteId(), s.id())
            : repo.candidatosDoble(
                s.fecha(), s.turno(), sede.id(), sede.zonaId(), s.agenteId(), s.id());
    if (validos.isEmpty()) {
      return sinEfecto(
          quien, s, "El agente ya no está disponible (se le programó un turno o un día libre).");
    }
    if (s.horas() != null
        && operacion.yaDoblo(s.agenteId(), s.fecha(), s.turno(), ahora)
        && !operacion.yaDoblo(s.agenteId(), s.fecha(), s.turno(), s.solicitadoEn())) {
      // D273: contaría desde que empezó el turno unas horas que ya se le pagaron en otro puesto.
      throw ErrorDeNegocio.conflicto(
          "Después de esta solicitud terminó otro doble turno de ese agente, y sus horas ya se"
              + " contaron. Recházala y pídela otra vez: contará desde que se pide.");
    }
    Candidato c = validos.get(0);
    // D118: el descanso o el feriado libre de quien cubre deja de valer ese día.
    programacion.quitarLibre(c.id(), s.fecha(), quien.id());
    Long cubreA = servicioProgramacion.titularAusente(c.id(), sede.id(), s.fecha(), s.turno());
    Turnos.TurnoOperativo to =
        new Turnos.TurnoOperativo(s.fecha(), Turnos.Turno.valueOf(s.turno()));
    // Hallazgo 306: en un doble turno (D121) la asignación termina a las horas autorizadas. Antes
    // duraba el turno completo: con 4 horas se le seguía la ubicación 12 (regla 8).
    Instant inicio =
        s.horas() == null
            ? turnos.inicio(to)
            : desdeCuando(sede.id(), to, s.agenteId(), s.solicitadoEn());
    Instant fin =
        s.horas() == null ? turnos.fin(to) : DobleTurno.fin(inicio, s.horas(), turnos.fin(to));
    String hasta = s.horas() == null ? "" : hasta(to, inicio, s.horas());
    // Se mira antes de crear esta cobertura: después, ella misma sería «su próximo turno».
    Instant puedeMarcar = inicio.isAfter(ahora) ? inicio : ahora;
    boolean leTocaSuTurno = operacion.leTocaSuTurno(c.id(), puedeMarcar);
    Instant suTurno = operacion.proximoTurno(c.id(), puedeMarcar).orElse(null);
    long asignacion =
        programacion.crearTurno(
            c.id(),
            "TITULAR",
            sede.id(),
            sede.zonaId(),
            s.fecha(),
            s.turno(),
            inicio,
            fin,
            cubreA,
            s.motivo(),
            quien.id());
    operacion.crearRelevosDelTurno(s.fecha(), s.turno());
    if (repo.resolver(s.id(), "AUTORIZADA", quien.id(), motivo, asignacion) != 1) {
      throw ErrorDeNegocio.conflicto("Otra persona decidió esta solicitud un instante antes.");
    }
    boolean tieneQueMarcar = operacion.tieneQueMarcar(asignacion);
    if (tieneQueMarcar && leTocaSuTurno) {
      throw DobleTurno.yaNoLoPuedeMarcar("Rechaza esta solicitud y cubre el puesto con otro.");
    }
    // D275: sus horas las registra el operador, mientras duran.
    boolean aMano = s.horas() != null && operacion.sinCelular(c.id());
    Map<String, String> det = detalle(s, motivo);
    det.put("situacion", situacionTexto(c.situacion()));
    if (c.turnoPropioDespues()) {
      det.put("aviso", "Autorizado con su turno propio a continuación");
    }
    det.put("motivo_solicitud", s.motivo());
    bitacora.deUsuario(quien, sede.id(), "COBERTURA_AUTORIZADA", det);
    return new Decision(
        true,
        (s.horas() == null ? "Cobertura autorizada: " : "Doble turno autorizado: ")
            + s.agente()
            + " cubre un puesto en "
            + sede.texto()
            + " (turno de "
            + turnoTexto(s.turno())
            + ")"
            + hasta
            + ". Aparece como pendiente en «Sedes y relevos» hasta que llegue; "
            + (s.horas() == null
                ? "el día entra a su tareo"
                : "las " + s.horas() + " h extras entran a su tareo")
            + " cuando se valide su relevo."
            // D273: quien acaba de trabajar ahí no se valida solo; estar en la sede no dice nada.
            + (aMano
                ? " Como no tiene celular, "
                    + (quien.puede("RELEVO_VALIDAR") ? "registra" : "el operador registra")
                    + " su ingreso a mano en «Sedes y relevos» cuando empiecen sus horas."
                    + (tieneQueMarcar ? DobleTurno.hastaCuandoSeRegistra(suTurno, fin) : "")
                : "")
            + (tieneQueMarcar && !aMano
                ? " Como ya está en esa sede, tiene que tocar «Reportar mi llegada» en su celular."
                    + DobleTurno.desdeCuandoSaleElBoton(turnos.inicio(to), ahora)
                    + DobleTurno.hastaCuandoSaleElBoton(suTurno, fin)
                : ""));
  }

  @Transactional
  public String rechazar(UsuarioActual quien, long id, String texto) {
    Solicitud s = pendiente(id);
    if (!decide(quien, s)) {
      throw new ErrorDeNegocio(403, "No te corresponde decidir esta solicitud.");
    }
    String motivo = motivoOpcional(texto);
    if (repo.resolver(s.id(), "RECHAZADA", quien.id(), motivo, null) != 1) {
      throw ErrorDeNegocio.conflicto("Otra persona decidió esta solicitud un instante antes.");
    }
    bitacora.deUsuario(quien, s.sedeId(), "COBERTURA_RECHAZADA", detalle(s, motivo));
    return "Solicitud rechazada. El puesto sigue sin asignar.";
  }

  @Transactional
  public String retirar(UsuarioActual quien, long id) {
    Solicitud s = pendiente(id);
    if (s.solicitadoPorId() != quien.id()) {
      throw new ErrorDeNegocio(403, "Solo quien hizo la solicitud puede retirarla.");
    }
    if (repo.resolver(s.id(), "SIN_EFECTO", quien.id(), null, null) != 1) {
      throw ErrorDeNegocio.conflicto("Otra persona decidió esta solicitud un instante antes.");
    }
    bitacora.deUsuario(quien, s.sedeId(), "COBERTURA_RETIRADA", detalle(s, null));
    return "Solicitud retirada.";
  }

  // ------------------------------------------------------------------ ver

  @Transactional(readOnly = true)
  public Bandeja bandeja(UsuarioActual quien) {
    Instant ahora = reloj.instant();
    List<Item> lista = new ArrayList<>();
    for (Solicitud s : repo.recientes(null)) {
      boolean pendiente = "PENDIENTE".equals(s.estado());
      boolean seguido =
          pendiente
              && s.horas() != null
              && repo
                  .candidatosDoble(
                      s.fecha(), s.turno(), s.sedeId(), s.zonaId(), s.agenteId(), s.id())
                  .stream()
                  .anyMatch(Candidato::turnoPropioDespues);
      lista.add(
          new Item(
              s,
              pendiente && decide(quien, s),
              pendiente && s.solicitadoPorId() == quien.id(),
              pendiente && terminado(s.fecha(), s.turno(), ahora),
              seguido ? AVISO_TURNO_SEGUIDO : null));
    }
    return new Bandeja(
        lista, quien.puede("COBERTURA_SOLICITAR"), quien.puede("COBERTURA_AUTORIZAR"));
  }
}
