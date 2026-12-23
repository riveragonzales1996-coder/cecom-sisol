package pe.sisol.cecom.operacion;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.dominio.Turnos;
import pe.sisol.cecom.registro.Bitacora;

/**
 * El ingreso de quien no tiene celular (D275). Solo a quien está marcado «No tiene celular», una
 * persona le registra la hora en que llegó y el motivo; después se puede corregir o anular, siempre
 * con otro motivo, y lo anterior queda a la vista. El puesto queda validado, pero sin ubicación
 * comprobada: nunca se le pone una lectura ni una distancia.
 *
 * <p>También sirve para registrar que se quedó en un doble turno ya autorizado (D273).
 *
 * <p>Todo va en el mismo orden: el puesto, el registro a mano, la solicitud, las horas extras, el
 * retén y la bitácora. La base repite cada regla (V43).
 */
@Service
public class ServicioIngresoAMano {

  /** Hasta cuándo, terminado el turno, lo registra o corrige el operador. Lo mismo dice V43. */
  static final Duration PLAZO = Duration.ofDays(2);

  private static final DateTimeFormatter HORA_ESCRITA =
      DateTimeFormatter.ofPattern("HH:mm").withResolverStyle(ResolverStyle.STRICT);

  private static final DateTimeFormatter EL_DIA_A_LAS =
      DateTimeFormatter.ofPattern("'el' dd/MM 'a las' HH:mm").withZone(Turnos.LIMA);

  private static final DateTimeFormatter DIA_Y_HORA =
      DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(Turnos.LIMA);

  private static final String SIN_COMPROBAR = "sin comprobar";

  private final OperacionRepositorio repo;
  private final IngresoAManoRepositorio ingresos;
  private final Puestos puestos;
  private final ServicioRelevos relevos;
  private final ServicioLlegada llegada;
  private final Turnos turnos;
  private final Bitacora bitacora;

  public ServicioIngresoAMano(
      OperacionRepositorio repo,
      IngresoAManoRepositorio ingresos,
      Puestos puestos,
      ServicioRelevos relevos,
      ServicioLlegada llegada,
      Turnos turnos,
      Bitacora bitacora) {
    this.repo = repo;
    this.ingresos = ingresos;
    this.puestos = puestos;
    this.relevos = relevos;
    this.llegada = llegada;
    this.turnos = turnos;
    this.bitacora = bitacora;
  }

  // ------------------------------------------------------------------ reglas

  private static void exigir(UsuarioActual quien) {
    if (!quien.puede("RELEVO_VALIDAR")) {
      throw new ErrorDeNegocio(403, "No tienes permiso para registrar ingresos.");
    }
  }

  /** Terminado el turno, el operador tiene 2 días; quien corrige el tareo, siempre. */
  private static void exigirPlazo(UsuarioActual quien, Instant fin, Instant ahora) {
    if (!ahora.isBefore(fin.plus(PLAZO)) && !quien.puede("TAREO_CORREGIR")) {
      throw new ErrorDeNegocio(
          403,
          "Ese turno terminó hace más de 2 días: solo el administrador registra o corrige ese"
              + " ingreso.");
    }
  }

  private static ErrorDeNegocio sinLaMarca(String agente) {
    return ErrorDeNegocio.conflicto(
        agente
            + " no está marcado «No tiene celular». Lo marca el administrador en Programación →"
            + " Personal.");
  }

  private static ErrorDeNegocio otroSeAdelanto() {
    return ErrorDeNegocio.conflicto(
        "Otra persona ya corrigió este ingreso. Actualiza la pantalla.");
  }

  /**
   * La persona escribe solo la hora y el servidor le pone el día: el que la deja desde «desde» y
   * antes de «hasta». Entre las dos hay como mucho 13 horas, así que cada hora cae una sola vez,
   * también en el turno de noche.
   *
   * @return ese momento, o null si esa hora no cae entre las dos
   */
  static Instant horaEscrita(String texto, Instant desde, Instant hasta) {
    LocalTime hora;
    try {
      hora = LocalTime.parse(texto == null ? "" : texto.strip(), HORA_ESCRITA);
    } catch (DateTimeParseException e) {
      throw ErrorDeNegocio.invalido("Escribe la hora en que llegó. Por ejemplo: 06:58.");
    }
    LocalDate ultimo = hasta.atZone(Turnos.LIMA).toLocalDate();
    for (LocalDate dia = desde.atZone(Turnos.LIMA).toLocalDate();
        !dia.isAfter(ultimo);
        dia = dia.plusDays(1)) {
      Instant momento = dia.atTime(hora).atZone(Turnos.LIMA).toInstant();
      if (!momento.isBefore(desde) && momento.isBefore(hasta)) {
        return momento;
      }
    }
    return null;
  }

  /**
   * La hora en que llegó, comprobada: ni futura, ni de más de una hora antes del turno (o de antes
   * de que lo cambiaran de sede, si ya había llegado a la otra), ni de después de su fin.
   */
  static Instant horaDeLlegada(String texto, IngresoAManoRepositorio.Limites l, Instant ahora) {
    // El minuto en curso todavía vale: a las 07:20:30 se puede escribir 07:20, pero no 07:21.
    Instant siguienteMinuto = ahora.truncatedTo(ChronoUnit.MINUTES).plus(1, ChronoUnit.MINUTES);
    boolean enCurso = siguienteMinuto.isBefore(l.fin());
    Instant momento = horaEscrita(texto, l.desde(), enCurso ? siguienteMinuto : l.fin());
    if (momento == null) {
      boolean cambioDeSede = l.desde().isAfter(l.inicio().minus(Turnos.LLEGADA_DESDE));
      throw ErrorDeNegocio.invalido(
          "La hora "
              + texto.strip()
              + " no vale: escribe una entre las "
              + DobleTurno.hora(l.desde())
              + (cambioDeSede ? " (cuando cambió de sede)" : " (una hora antes del turno)")
              + (enCurso
                  ? " y ahora (" + DobleTurno.hora(ahora) + ")."
                  : " y las "
                      + DobleTurno.hora(l.fin().minus(1, ChronoUnit.MINUTES))
                      + " (el turno terminó a las "
                      + DobleTurno.hora(l.fin())
                      + ")."));
    }
    return momento;
  }

  // ------------------------------------------------------------------ registrar

  /**
   * Registra a qué hora llegó el titular a su puesto. A diferencia de lo que se valida con el
   * celular, también con el turno ya terminado.
   */
  @Transactional
  public String registrar(UsuarioActual quien, long relevoId, String hora, String texto) {
    exigir(quien);
    String motivo = Puestos.motivo(texto, "Escribe cómo sabes que llegó (mínimo 10 letras).");
    OperacionRepositorio.Relevo r = puestos.cargar(quien, relevoId);
    IngresoAManoRepositorio.Limites l = ingresos.limites(r.id());
    if (!l.sinCelular()) {
      throw sinLaMarca(r.titular());
    }
    Instant ahora = puestos.ahora();
    exigirPlazo(quien, l.fin(), ahora);
    if (l.horasExtra() && (ahora.isBefore(l.inicio()) || !ahora.isBefore(l.fin()))) {
      throw ErrorDeNegocio.conflicto(
          "Esas horas van de "
              + DobleTurno.hora(l.inicio())
              + " a "
              + DobleTurno.hora(l.fin())
              + ": se registran solo mientras duran.");
    }
    if (l.horasExtra()
        && repo.tieneQueMarcar(r.asignacionId())
        && repo.leTocaSuTurno(r.titularId(), ahora)) {
      // Vuelve a esa sede para SU ingreso: igual que con celular, ese va primero (D273).
      throw ErrorDeNegocio.conflicto(
          "A esta hora ya le toca su propio turno: registra su ingreso en ese turno, no en estas"
              + " horas extras.");
    }
    if (ahora.isBefore(l.desde())) {
      throw ErrorDeNegocio.conflicto(
          "Todavía es temprano: su ingreso se registra desde las "
              + DobleTurno.hora(l.desde())
              + ", una hora antes del turno.");
    }
    Instant llego = horaDeLlegada(hora, l, ahora);
    puestos.bloquearPendiente(r);
    OperacionRepositorio.Solicitud cambio = repo.cambioEnCamino(r.id()).orElse(null);
    OperacionRepositorio.EnvioReten reten = repo.retenEnCamino(r.id()).orElse(null);
    long ingreso =
        ingresos.agregar(r.id(), r.titularId(), null, "REGISTRO", null, llego, motivo, quien.id());
    if (ingresos.cerrar(r.id(), ingreso) != 1) {
      throw otroSeAdelanto();
    }
    String liberados = relevos.liberarPendientes(quien, r, cambio, reten);
    String loCubria = ingresos.quienLoCubria(r.id(), llego).orElse(null);
    Map<String, String> d =
        ServicioRelevos.detalle(
            "agente",
            r.titular(),
            "llego",
            DIA_Y_HORA.format(llego),
            "ubicacion",
            SIN_COMPROBAR,
            "motivo",
            motivo,
            "ingreso",
            String.valueOf(ingreso));
    if (loCubria != null) {
      d.put("lo_cubria", loCubria);
    }
    bitacora.deUsuario(quien, r.sedeId(), "INGRESO_A_MANO", d);
    return "Ingreso registrado a mano: "
        + r.titular()
        + " llegó "
        + EL_DIA_A_LAS.format(llego)
        + ". Queda sin ubicación comprobada."
        + (loCubria == null
            ? ""
            : " A esa hora lo cubría " + loCubria + ": si la hora está mal, corrígela.")
        + liberados;
  }

  // ------------------------------------------------------------------ corregir y anular

  /** El ingreso que la persona tiene a la vista, si todavía es el que vale y es de su zona. */
  private IngresoAManoRepositorio.Vigente vigente(UsuarioActual quien, long ingresoId) {
    IngresoAManoRepositorio.Vigente v = ingresos.vigente(ingresoId).orElse(null);
    if (v == null) {
      boolean corregido =
          ingresos
              .yaCorregido(ingresoId)
              .orElseThrow(() -> ErrorDeNegocio.noExiste("Ese ingreso a mano no existe."));
      throw corregido
          ? otroSeAdelanto()
          : ErrorDeNegocio.conflicto(
              "Ese ingreso ya no se corrige aquí: después cambió de sede por fuerza mayor. El"
                  + " administrador corrige el día en el Tareo.");
    }
    Puestos.verificarZona(quien, v.zonaId());
    return v;
  }

  @Transactional
  public String corregir(UsuarioActual quien, long ingresoId, String hora, String texto) {
    exigir(quien);
    String motivo = Puestos.motivo(texto, "Escribe por qué se corrige (mínimo 10 letras).");
    IngresoAManoRepositorio.Vigente v = vigente(quien, ingresoId);
    IngresoAManoRepositorio.Limites l = ingresos.limites(v.relevoId());
    Instant ahora = puestos.ahora();
    exigirPlazo(quien, l.fin(), ahora);
    Instant llego = horaDeLlegada(hora, l, ahora);
    if (!ingresos.bloquearVigente(v.relevoId(), v.id())) {
      throw otroSeAdelanto();
    }
    long nuevo =
        ingresos.agregar(
            v.relevoId(), v.agenteId(), null, "CORRECCION", v.id(), llego, motivo, quien.id());
    if (ingresos.cambiarHora(v.relevoId(), nuevo, v.id()) != 1) {
      throw otroSeAdelanto();
    }
    bitacora.deUsuario(
        quien,
        v.sedeId(),
        "INGRESO_A_MANO_CORREGIDO",
        ServicioRelevos.detalle(
            "agente",
            v.agente(),
            "decia",
            DIA_Y_HORA.format(v.llegoEn()),
            "dice",
            DIA_Y_HORA.format(llego),
            "motivo",
            motivo,
            "ingreso",
            String.valueOf(nuevo)));
    return "Hora corregida: "
        + v.agente()
        + " llegó "
        + EL_DIA_A_LAS.format(llego)
        + " (antes decía "
        + DobleTurno.hora(v.llegoEn())
        + ").";
  }

  /**
   * El puesto vuelve a «pendiente». El registro no se borra. Unas horas extras que ya pasaron, o de
   * quien ya va a su propio turno, dejan de sumar y no se registran otra vez: la respuesta lo dice.
   */
  @Transactional
  public String anular(UsuarioActual quien, long ingresoId, String texto) {
    exigir(quien);
    String motivo = Puestos.motivo(texto, "Escribe por qué se anula (mínimo 10 letras).");
    IngresoAManoRepositorio.Vigente v = vigente(quien, ingresoId);
    IngresoAManoRepositorio.Limites l = ingresos.limites(v.relevoId());
    Instant fin = l.fin();
    Instant ahora = puestos.ahora();
    exigirPlazo(quien, fin, ahora);
    if (!ingresos.bloquearVigente(v.relevoId(), v.id())) {
      throw otroSeAdelanto();
    }
    if (ingresos.conCambioDeSede(v.relevoId())) {
      throw ErrorDeNegocio.conflicto(
          "No se puede anular: ese agente tiene un cambio de sede en curso desde ese puesto.");
    }
    long anulacion =
        ingresos.agregar(
            v.relevoId(), v.agenteId(), null, "ANULACION", v.id(), null, motivo, quien.id());
    OperacionRepositorio.Solicitud cambio = repo.cambioEnCamino(v.relevoId()).orElse(null);
    if (cambio != null && ingresos.soltarCambio(cambio.id()) != 1) {
      throw otroSeAdelanto();
    }
    if (ingresos.reabrir(v.relevoId(), v.id()) != 1) {
      throw otroSeAdelanto();
    }
    bitacora.deUsuario(
        quien,
        v.sedeId(),
        "INGRESO_A_MANO_ANULADO",
        ServicioRelevos.detalle(
            "agente",
            v.agente(),
            "decia",
            DIA_Y_HORA.format(v.llegoEn()),
            "motivo",
            motivo,
            "ingreso",
            String.valueOf(anulacion)));
    if (cambio != null) {
      bitacora.deUsuario(
          quien,
          v.sedeId(),
          "SOLICITUD_SIN_EFECTO",
          ServicioRelevos.detalle(
              "solicitud",
              String.valueOf(cambio.id()),
              "agente",
              cambio.agente(),
              "motivo",
              "Ya no venía: al titular se le había registrado el ingreso, que ahora se anuló"));
    }
    // De un turno que ya terminó no se dice que «no queda nadie»: eso solo importa ahora.
    String sola =
        ahora.isBefore(fin)
            ? ingresos
                .salioYNoQuedaNadie(v.relevoId())
                .map(x -> " En esta sede no queda nadie: " + x + " salió por un cambio de sede.")
                .orElse("")
            : "";
    boolean pasaron = l.horasExtra() && !ahora.isBefore(fin);
    boolean suTurnoVaPrimero =
        l.horasExtra()
            && !pasaron
            && repo.leTocaSuTurno(v.agenteId(), ahora)
            && repo.relevo(v.relevoId())
                .filter(r -> repo.tieneQueMarcar(r.asignacionId()))
                .isPresent();
    return (pasaron || suTurnoVaPrimero
            ? "Ingreso anulado: esas horas de "
                + v.agente()
                + " ya no suman en el tareo"
                + (suTurnoVaPrimero
                    ? " y no se pueden registrar otra vez, porque ya le toca su propio turno. Si"
                        + " hace falta, cubre el puesto con otro."
                    : ".")
            : "Ingreso anulado: el puesto de "
                + v.agente()
                + " vuelve a quedar pendiente. Si hace falta, cúbrelo con otro.")
        + (cambio == null
            ? ""
            : " El cambio de sede de " + cambio.agente() + " hacia este puesto queda sin efecto.")
        + ingresos
            .quienSeFueCon(v.relevoId())
            .map(
                x ->
                    " Con esa llegada figura que ya se fue "
                        + x
                        + ": revisa si su puesto quedó solo.")
            .orElse("")
        + sola;
  }

  // ------------------------------------------------------------------ doble turno

  /**
   * Registra que se quedó en un doble turno ya autorizado quien no tiene celular para tocar
   * «Reportar mi llegada». Vale en los mismos momentos en que le saldría ese botón (D273): el turno
   * ya empezó, sus horas no pasaron, nadie anuló la autorización y no le toca su propio turno.
   * Cuenta desde ahora; lo que se paga son las horas autorizadas.
   */
  @Transactional
  public String registrarDoble(UsuarioActual quien, long solicitudId, String texto) {
    exigir(quien);
    String motivo = Puestos.motivo(texto, "Escribe cómo sabes que se quedó (mínimo 10 letras).");
    OperacionRepositorio.Solicitud s =
        repo.solicitud(solicitudId)
            .filter(x -> "DOBLE_TURNO".equals(x.tipo()))
            .orElseThrow(() -> ErrorDeNegocio.noExiste("Ese doble turno no existe."));
    OperacionRepositorio.Relevo r = puestos.cargar(quien, s.relevoId());
    Puestos.exigirPendiente(r);
    if (!repo.sinCelular(s.agenteId())) {
      throw sinLaMarca(s.agente());
    }
    Instant ahora = puestos.ahora();
    OperacionRepositorio.DoblePorMarcar doble =
        repo.doblePorMarcar(s.agenteId(), turnos.de(ahora), ahora)
            .filter(x -> x.solicitudId() == s.id())
            .filter(x -> llegada.faltaMarcarHasta(s.agenteId(), ahora).isPresent())
            .orElseThrow(
                () ->
                    ErrorDeNegocio.conflicto(
                        "Ahora no se puede registrar ese doble turno: el turno no empezó, sus horas"
                            + " ya pasaron o le toca su propio turno."));
    puestos.bloquearPendiente(r);
    long ingreso =
        ingresos.agregar(r.id(), s.agenteId(), s.id(), "REGISTRO", null, ahora, motivo, quien.id());
    if (ingresos.marcarDoble(s.id(), ingreso) != 1) {
      throw ErrorDeNegocio.conflicto("Ese doble turno ya no está vigente. Actualiza la pantalla.");
    }
    // Las horas quedan a nombre de quien las autorizó, igual que cuando lo marca el agente.
    long contingencia =
        repo.registrarContingencia(
            "DOBLE_TURNO",
            r,
            s.agenteId(),
            null,
            s.id(),
            doble.bitacoraId(),
            null,
            doble.autorizoId());
    repo.registrarHorasExtra(s.agenteId(), r, doble.horas(), contingencia, doble.autorizoId());
    if (repo.cerrarPuesto(r.id(), "CUBIERTO_DOBLE_TURNO", null, null, null, quien.id()) != 1) {
      throw ErrorDeNegocio.conflicto(
          "Otra persona resolvió este puesto un instante antes. Actualiza la pantalla.");
    }
    // Lo que se hubiera pedido para otro ya no vale, y el retén en camino queda libre.
    List<Long> otras = repo.dejarSinEfecto(r.id(), quien.id());
    String retenLibre =
        relevos.devolverRetenEnCamino(quien, r, repo.retenEnCamino(r.id()).orElse(null));
    String horas = String.valueOf(doble.horas());
    String hasta = DobleTurno.hora(doble.fin());
    bitacora.deUsuario(
        quien,
        r.sedeId(),
        "DOBLE_TURNO_A_MANO",
        ServicioRelevos.detalle(
            "agente",
            s.agente(),
            "puesto_de",
            r.titular(),
            "horas",
            horas,
            "hasta",
            hasta,
            "ubicacion",
            SIN_COMPROBAR,
            "motivo",
            motivo,
            "solicitud",
            String.valueOf(s.id())));
    for (long otra : otras) {
      bitacora.deUsuario(
          quien,
          r.sedeId(),
          "SOLICITUD_SIN_EFECTO",
          ServicioRelevos.detalle(
              "solicitud",
              String.valueOf(otra),
              "motivo",
              "El puesto se cubrió con el doble turno de " + s.agente()));
    }
    return "Doble turno registrado a mano: "
        + s.agente()
        + " se queda hasta las "
        + hasta
        + ". El puesto queda cubierto y entran sus "
        + horas
        + " h extras. Queda sin ubicación comprobada."
        + retenLibre;
  }
}
