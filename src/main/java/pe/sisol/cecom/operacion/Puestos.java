package pe.sisol.cecom.operacion;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.dominio.Geo;
import pe.sisol.cecom.dominio.TextoSeguro;
import pe.sisol.cecom.dominio.Turnos;

/** Reglas comunes a toda acción sobre un puesto. Toda hora sale del reloj del SERVIDOR. */
@Component
public class Puestos {

  /** Las horas extras que se pueden autorizar como máximo en un doble turno (D35). */
  public static final int HORAS_MAX = 12;

  private final OperacionRepositorio repo;
  private final Turnos turnos;
  private final Clock reloj;

  public Puestos(OperacionRepositorio repo, Turnos turnos, Clock reloj) {
    this.repo = repo;
    this.turnos = turnos;
    this.reloj = reloj;
  }

  /** El puesto, si existe y es de la zona de quien lo pide (el supervisor solo ve la suya). */
  public OperacionRepositorio.Relevo cargar(UsuarioActual quien, long relevoId) {
    OperacionRepositorio.Relevo r =
        repo.relevo(relevoId).orElseThrow(() -> ErrorDeNegocio.noExiste("Ese puesto no existe."));
    verificarZona(quien, r.zonaId());
    return r;
  }

  public static void verificarZona(UsuarioActual quien, short zonaId) {
    if (!quien.esDeSuZona(zonaId)) {
      throw new ErrorDeNegocio(403, "Ese puesto no es de tu zona.");
    }
  }

  public static void exigirPendiente(OperacionRepositorio.Relevo r) {
    if (!"PENDIENTE".equals(r.estado())) {
      throw yaResuelto();
    }
  }

  private static ErrorDeNegocio yaResuelto() {
    return ErrorDeNegocio.conflicto(
        "Este puesto ya está validado o cubierto. Si hubo un error, anótalo en la bitácora.");
  }

  /**
   * Lo mismo, y además reserva el puesto hasta el final de la operación: nadie más lo resuelve
   * mientras tanto. Va SIEMPRE antes de cambiar una solicitud o de escribir en la bitácora (relevo,
   * solicitud, bitácora): en otro orden, dos operaciones a la vez se trabarían entre ellas.
   */
  public void bloquearPendiente(OperacionRepositorio.Relevo r) {
    if (!repo.bloquearSiPendiente(r.id())) {
      throw yaResuelto();
    }
  }

  public static Turnos.TurnoOperativo turnoDe(OperacionRepositorio.Relevo r) {
    return new Turnos.TurnoOperativo(r.fechaOperativa(), Turnos.Turno.valueOf(r.turno()));
  }

  /**
   * Hasta qué hora valdría un doble turno de esas horas en ese puesto, en palabras. Falla si ya
   * pasó.
   *
   * @param cuentaDesde desde cuándo se cuentan las horas; null = desde que empezó el turno (D115)
   */
  public String finDelDoble(OperacionRepositorio.Relevo r, Instant cuentaDesde, int horas) {
    Instant inicio = cuentaDesde == null ? inicio(r) : cuentaDesde;
    return DobleTurno.hastaCuando(
        inicio, DobleTurno.fin(inicio, horas, turnos.fin(turnoDe(r))), reloj.instant());
  }

  /** A qué hora empieza el turno de ese puesto. */
  public Instant inicio(OperacionRepositorio.Relevo r) {
    return turnos.inicio(turnoDe(r));
  }

  /**
   * Si, cuando ese agente pudiera marcar un doble turno en ese puesto, le toca tan pronto su propio
   * turno que ya no se le ofrece. Se cuenta desde que empieza el turno del puesto: quien trabaja
   * esta noche sí puede quedarse mañana de día.
   */
  boolean leTocaSuTurno(OperacionRepositorio.Relevo r, long agenteId) {
    Instant ahora = reloj.instant();
    Instant inicio = inicio(r);
    return repo.leTocaSuTurno(agenteId, inicio.isAfter(ahora) ? inicio : ahora);
  }

  /**
   * Cuándo le sale a ese agente el botón para marcar su doble turno, si no es ahora mismo y hasta
   * que terminen sus horas (D273).
   */
  String cuandoSaleElBoton(OperacionRepositorio.Relevo r, OperacionRepositorio.Solicitud s) {
    Instant ahora = reloj.instant();
    Instant inicio = inicio(r);
    Instant desde = s.cuentaDesde() == null ? inicio : s.cuentaDesde();
    return DobleTurno.desdeCuandoSaleElBoton(inicio, ahora)
        + DobleTurno.hastaCuandoSaleElBoton(
            repo.proximoTurno(s.agenteId(), inicio.isAfter(ahora) ? inicio : ahora).orElse(null),
            DobleTurno.fin(desde, s.horas(), turnos.fin(turnoDe(r))));
  }

  /** Cuántas horas le quedan al turno de ese puesto ({@link DobleTurno#horasQueQuedan}). */
  public int horasQueQuedan(OperacionRepositorio.Relevo r) {
    return DobleTurno.horasQueQuedan(reloj.instant(), turnos.fin(turnoDe(r)));
  }

  public Turnos.Fase fase(OperacionRepositorio.Relevo r) {
    return turnos.fase(turnoDe(r), reloj.instant());
  }

  /** Número de fase para guardar (1, 2 o 3), o null antes de la ventana. */
  public static Integer numero(Turnos.Fase f) {
    return switch (f) {
      case FASE_1 -> 1;
      case FASE_2 -> 2;
      case FASE_3 -> 3;
      case ANTES_DE_VENTANA -> null;
    };
  }

  /** El turno no terminó. Cubrir un puesto (retén, doble turno) se puede antes de la ventana. */
  public void exigirTurnoAbierto(OperacionRepositorio.Relevo r) {
    if (!reloj.instant().isBefore(turnos.fin(turnoDe(r)))) {
      throw ErrorDeNegocio.conflicto("Ese turno ya terminó.");
    }
  }

  /** Para validar con el celular: la ventana de relevo ya se abrió (una hora antes, D265). */
  public Turnos.Fase exigirVentana(OperacionRepositorio.Relevo r) {
    exigirTurnoAbierto(r);
    Turnos.Fase f = fase(r);
    if (f == Turnos.Fase.ANTES_DE_VENTANA) {
      throw ErrorDeNegocio.conflicto(
          "Aún no empieza la ventana de relevo: se abre una hora antes del turno.");
    }
    return f;
  }

  /**
   * Última lectura del celular del agente, si es reciente y confiable (regla 3). Si no lo es, se
   * explica por qué: el sistema nunca valida con una lectura dudosa.
   */
  public OperacionRepositorio.Lectura lecturaValida(long agenteId, String agente) {
    int edadMax = repo.configEntero("relevo.lectura_max_edad_min", 5);
    OperacionRepositorio.Lectura l = repo.ultimaLectura(agenteId).orElse(null);
    if (l == null || l.edadSegundos() > edadMax * 60L) {
      throw ErrorDeNegocio.conflicto(
          "No hay una lectura reciente del celular de "
              + agente
              + " (últimos "
              + edadMax
              + " minutos). Espera a que su app envíe la ubicación, o cubre el puesto con doble"
              + " turno, retén o cambio de sede.");
    }
    if (!l.confiable()) {
      throw ErrorDeNegocio.conflicto(
          "La última lectura de "
              + agente
              + " no es confiable"
              + (l.simulada()
                  ? " (el celular indica una ubicación simulada)"
                  : l.bajaConfianza()
                      ? " (precisión de ±" + metros(l.precisionM()) + ")"
                      : l.horaFutura()
                          ? " (la hora del celular está adelantada)"
                          : " (salto imposible)")
              + ". Espera una lectura nueva antes de validar.");
    }
    return l;
  }

  /** Todos los puntos de geocerca de una sede: el principal primero y luego sus pines. */
  public static List<Geo.Punto> puntos(
      double latitud, double longitud, int radioM, List<Geo.Punto> adicionales) {
    List<Geo.Punto> todos = new ArrayList<>();
    todos.add(new Geo.Punto(latitud, longitud, radioM, "Punto principal"));
    if (adicionales != null) {
      todos.addAll(adicionales);
    }
    return todos;
  }

  /**
   * El mismo puesto, mirado desde el punto de geocerca que más favorece a esa lectura (el principal
   * o un pin adicional de la sede, D91). Así la distancia y el radio que se comparan y se muestran
   * son los de ese punto.
   */
  public OperacionRepositorio.Relevo enfocar(
      OperacionRepositorio.Relevo r, OperacionRepositorio.Lectura l) {
    List<Geo.Punto> adicionales = repo.pinesAdicionales(r.sedeId());
    if (adicionales.isEmpty()) {
      return r;
    }
    Geo.Punto p =
        Geo.medir(
                puntos(r.sedeLatitud(), r.sedeLongitud(), r.radioM(), adicionales),
                l.latitud(),
                l.longitud())
            .punto();
    return new OperacionRepositorio.Relevo(
        r.id(),
        r.asignacionId(),
        r.estado(),
        r.fechaOperativa(),
        r.turno(),
        r.sedeId(),
        r.sedeCodigo(),
        r.sedeNombre(),
        r.zonaId(),
        p.latitud(),
        p.longitud(),
        p.radioM(),
        r.titularId(),
        r.titular());
  }

  /** Nombre del pin adicional desde el que se midió, o null si fue el punto principal. */
  public String pinUsado(OperacionRepositorio.Relevo r, OperacionRepositorio.Relevo foco) {
    if (Double.compare(foco.sedeLatitud(), r.sedeLatitud()) == 0
        && Double.compare(foco.sedeLongitud(), r.sedeLongitud()) == 0) {
      return null;
    }
    return repo.pinesAdicionales(r.sedeId()).stream()
        .filter(
            p ->
                Double.compare(p.latitud(), foco.sedeLatitud()) == 0
                    && Double.compare(p.longitud(), foco.sedeLongitud()) == 0)
        .map(Geo.Punto::nombre)
        .findFirst()
        .orElse(null);
  }

  /** Distancia del agente al punto de la sede, en metros, redondeada a decímetros. */
  public static double distancia(OperacionRepositorio.Relevo r, OperacionRepositorio.Lectura l) {
    double d = Geo.distanciaMetros(r.sedeLatitud(), r.sedeLongitud(), l.latitud(), l.longitud());
    return Math.round(d * 10) / 10.0;
  }

  public static String metros(double m) {
    return String.format(Locale.ROOT, "%.1f m", m);
  }

  /** Motivo escrito por una persona: limpio, entre 10 y 500 caracteres. */
  public static String motivo(String texto, String queFalta) {
    String m = TextoSeguro.limpiar(texto == null ? "" : texto, 500);
    if (m.codePointCount(0, m.length()) < 10) {
      throw ErrorDeNegocio.invalido(queFalta);
    }
    return m;
  }

  /** Motivo opcional: vacío = sin motivo; si se escribe, al menos 10 caracteres. */
  public static String motivoOpcional(String texto) {
    String m = TextoSeguro.limpiar(texto == null ? "" : texto, 500);
    if (m.isEmpty()) {
      return null;
    }
    if (m.codePointCount(0, m.length()) < 10) {
      throw ErrorDeNegocio.invalido("Si escribes un motivo, que tenga al menos 10 letras.");
    }
    return m;
  }

  /**
   * A quien no tiene celular no se le envía a cubrir otra sede, como retén o por un cambio de sede:
   * nadie podría confirmar su llegada, porque se mide con su celular (D275).
   *
   * @param queHacer cómo seguir
   */
  void exigirConCelular(long agenteId, String agente, String queHacer) {
    if (repo.sinCelular(agenteId)) {
      throw ErrorDeNegocio.conflicto(
          agente + " no tiene celular: no se podría confirmar su llegada. " + queHacer);
    }
  }

  /** Cierra el puesto si sigue pendiente; si otra persona se adelantó, avisa. */
  public void cerrar(
      OperacionRepositorio.Relevo r,
      String estado,
      Long lecturaId,
      Double distanciaM,
      Turnos.Fase fase,
      UsuarioActual quien) {
    if (repo.cerrarPuesto(r.id(), estado, lecturaId, distanciaM, numero(fase), quien.id()) != 1) {
      throw ErrorDeNegocio.conflicto(
          "Otra persona resolvió este puesto un instante antes. Actualiza la pantalla.");
    }
  }

  public Instant ahora() {
    return reloj.instant();
  }
}
