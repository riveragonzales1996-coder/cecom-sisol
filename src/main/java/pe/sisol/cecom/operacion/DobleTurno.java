package pe.sisol.cecom.operacion;

import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.dominio.Turnos;

/**
 * La única regla de cuándo empieza y cuándo termina un doble turno (hallazgos 301, 302 y 303). El
 * doble turno no crea una asignación: solo consta en la solicitud. La usan por igual lo que muestra
 * la app, hasta cuándo se sigue la ubicación del agente (regla 8), el Mapa y quiénes están en
 * servicio (rondas y alertas).
 *
 * <p>D273: autorizarlo no cubre el puesto. Cuenta desde que el agente lo MARCA (toca «Reportar mi
 * llegada» dentro de la sede): recién ahí la solicitud tiene su contingencia. Los autorizados antes
 * de la migración V42 ya la tenían: cuentan como marcados.
 */
public final class DobleTurno {

  private static final DateTimeFormatter HORA =
      DateTimeFormatter.ofPattern("HH:mm").withZone(Turnos.LIMA);

  /**
   * Los dobles turnos autorizados de un turno, marcados o no, con su inicio y su fin. Empieza con
   * el turno (o desde que se pidió, si ese puesto ya lo cubrió otro doble turno que terminó) y
   * termina a las horas autorizadas o al final del turno, lo que pase primero («termina»); si el
   * agente ya entregó el puesto a su relevo, cuando se fue («fin», D265). A la hora de fin ya no
   * está de turno. «anulado»: el registro de la autorización se anuló en la bitácora (se autorizó
   * por error).
   *
   * <p>Va dentro de otra consulta, con estos parámetros: «f» y «t», la fecha operativa y el turno;
   * «ini» y «fin», cuándo empieza y termina ese turno según el horario vigente (clase Turnos).
   */
  private static final String BASE =
      """
      SELECT dt.id, dt.agente_id, dt.sede_id, dt.zona_id, dt.relevo_id, dt.fecha_operativa, dt.turno,
             dt.horas, dt.resuelto_por, dt.resuelto_en, dt.bitacora_id, dt.termino_en,
             ct.hora AS marcado_en, an.id IS NOT NULL AS anulado, h.inicio, h.termina,
             least(h.termina, sr.salida_en) AS fin
        FROM solicitud dt
        LEFT JOIN contingencia ct ON ct.solicitud_id = dt.id
        LEFT JOIN bitacora an ON an.anula_a = coalesce(ct.bitacora_id, dt.bitacora_id)
        LEFT JOIN salida_por_relevo sr ON sr.agente_id = dt.agente_id AND sr.turno = dt.turno
                                      AND sr.fecha_operativa = dt.fecha_operativa
        CROSS JOIN LATERAL (
          SELECT x.inicio, least(x.inicio + dt.horas * interval '1 hour',
                                 CAST(:fin AS timestamptz)) AS termina
            FROM (SELECT coalesce(dt.cuenta_desde, CAST(:ini AS timestamptz)) AS inicio) x) h
       WHERE dt.tipo = 'DOBLE_TURNO' AND dt.estado = 'AUTORIZADA'
         AND dt.fecha_operativa = :f AND dt.turno = :t
      """;

  /** Los que el agente ya marcó, también los anulados después en la bitácora. */
  static final String MARCADOS = BASE + " AND ct.id IS NOT NULL";

  /** Los que cubren de verdad: marcados y sin anular. A los demás no se les sigue (regla 8). */
  public static final String DEL_TURNO = MARCADOS + " AND an.id IS NULL";

  /** Los autorizados que nadie marcó todavía, también los que ya no se pueden marcar. */
  static final String SIN_MARCAR = BASE + " AND ct.id IS NULL";

  /** Los que el agente puede marcar: sin anular y con el puesto todavía pendiente. */
  public static final String POR_MARCAR =
      SIN_MARCAR
          + " AND an.id IS NULL AND dt.bitacora_id IS NOT NULL AND EXISTS (SELECT 1 FROM relevo r"
          + " WHERE r.id = dt.relevo_id AND r.estado = 'PENDIENTE')";

  /**
   * Cuando al propio turno del agente le falta menos que esto, ya no se le ofrece marcar un doble
   * turno que no marcó (D273). Quien vuelve para SU ingreso lo tocaría por error: cobraría horas
   * que no trabajó y atrasaría su llegada.
   */
  static final Duration SU_TURNO_VA_PRIMERO = Duration.ofHours(2);

  /**
   * Para la asignación «a» de otra consulta: si es una cobertura por horas (D121) en la misma sede
   * donde el agente acaba de trabajar (la de su puesto o la del cambio de sede que hizo esa noche)
   * y todavía no la marca. Vale lo mismo que en un doble turno autorizado: hasta que toque
   * «Reportar mi llegada» no está de turno, porque estar ahí no dice que se queda (D273). Tampoco
   * si al final su puesto lo cubrió otro. Para cualquier otro turno es siempre falso.
   */
  public static final String COBERTURA_SIN_MARCAR =
      enSuMismaSede("kr.estado NOT IN ('VALIDADO', 'VALIDADO_CON_EXCEPCION')");

  /** Lo mismo, también si ya la marcó o se la registraron a mano (D275). */
  static final String COBERTURA_EN_SU_SEDE = enSuMismaSede("true");

  private static String enSuMismaSede(String suPuesto) {
    return """
      EXISTS (SELECT 1 FROM cobertura k
                JOIN relevo kr ON kr.asignacion_id = k.asignacion_id AND %s
                JOIN asignacion kp ON kp.agente_id = a.agente_id AND kp.id <> a.id
               WHERE k.asignacion_id = a.id AND k.horas IS NOT NULL
                 AND kp.tipo = 'TITULAR' AND kp.estado <> 'CANCELADA'
                 AND kp.inicio < a.inicio AND kp.fin > a.inicio - interval '12 hours'
                 AND a.sede_id = coalesce(
                       (SELECT ks.sede_id FROM solicitud ks
                         WHERE ks.agente_id = kp.agente_id AND ks.turno = kp.turno
                           AND ks.fecha_operativa = kp.fecha_operativa AND ks.tipo = 'CAMBIO_SEDE'
                           AND ks.estado = 'AUTORIZADA' AND ks.llegada_en IS NOT NULL
                         ORDER BY ks.id DESC LIMIT 1), kp.sede_id))
      """
        .formatted(suPuesto);
  }

  /**
   * Para otra consulta: si al agente de esa columna le empieza otro turno suyo tan pronto que ya no
   * se le ofrece marcar un doble turno (SU_TURNO_VA_PRIMERO).
   */
  static String leTocaSuTurno(String agente) {
    return "EXISTS (SELECT 1 FROM asignacion st WHERE st.agente_id = "
        + agente
        + " AND st.estado <> 'CANCELADA' AND st.inicio > now() AND st.inicio < now() + interval '"
        + SU_TURNO_VA_PRIMERO.toHours()
        + " hours')";
  }

  /** La hora de un instante, como se le dice a una persona. */
  static String hora(Instant i) {
    return HORA.format(i);
  }

  /**
   * Hasta cuándo vale un doble turno de esas horas: la misma cuenta de {@link #DEL_TURNO}, para
   * quien lo pide o lo autoriza y para la cobertura de un puesto sin asignar (D121), que sí crea
   * una asignación.
   */
  public static Instant fin(Instant inicioDelTurno, int horas, Instant finDelTurno) {
    Instant fin = inicioDelTurno.plus(Duration.ofHours(horas));
    return fin.isBefore(finDelTurno) ? fin : finDelTurno;
  }

  /**
   * Cuántas horas le quedan a un turno, redondeadas hacia arriba y como máximo 12: a las 11:03 de
   * un turno que termina a las 19:00 son 8 (y se cortan a las 19:00, no a las 19:03). Es lo más que
   * se puede pedir para un puesto que ya cubrió otro doble turno (D273).
   */
  public static int horasQueQuedan(Instant ahora, Instant finDelTurno) {
    long segundos = Duration.between(ahora, finDelTurno).getSeconds();
    return Math.clamp(Math.ceilDiv(segundos, 3600L), 0, Puestos.HORAS_MAX);
  }

  /**
   * La hora de fin en palabras, después de comprobar que todavía no pasó. Las horas se cuentan
   * desde que empezó el turno (D115), no desde que se piden, salvo que el puesto ya lo haya
   * cubierto otro doble turno que terminó (D273).
   */
  public static String hastaCuando(Instant inicio, Instant fin, Instant ahora) {
    if (!fin.isAfter(ahora)) {
      throw ErrorDeNegocio.conflicto(
          "Esas horas se cuentan desde las "
              + HORA.format(inicio)
              + " y ya terminaron a las "
              + HORA.format(fin)
              + ": pide más horas.");
    }
    return HORA.format(fin);
  }

  /**
   * Lo que se le dice a quien autoriza antes de que empiece el turno: el agente todavía no tiene el
   * botón y, si se va antes, no lo marca. Vacío con el turno ya empezado.
   */
  public static String desdeCuandoSaleElBoton(Instant inicioDelTurno, Instant ahora) {
    return ahora.isBefore(inicioDelTurno)
        ? " El botón le sale a las "
            + HORA.format(inicioDelTurno)
            + ", cuando empieza el turno: que no se vaya sin tocarlo."
        : "";
  }

  /**
   * Lo que se dice al pedirlo o autorizarlo si ya no lo podría marcar (SU_TURNO_VA_PRIMERO).
   *
   * @param queHacer cómo seguir
   */
  public static ErrorDeNegocio yaNoLoPuedeMarcar(String queHacer) {
    return ErrorDeNegocio.conflicto(
        "A ese agente le toca su propio turno en menos de "
            + SU_TURNO_VA_PRIMERO.toHours()
            + " horas: ya no puede marcar un doble turno. "
            + queHacer);
  }

  /**
   * Hasta qué hora le sale el botón a quien tiene otro turno suyo después, si es antes de que
   * terminen las horas de su doble turno; si no, null.
   *
   * @param suTurno cuándo empieza ese otro turno, o null
   */
  static Instant botonHasta(Instant suTurno, Instant finDelDoble) {
    if (suTurno == null) {
      return null;
    }
    Instant hasta = suTurno.minus(SU_TURNO_VA_PRIMERO);
    return hasta.isBefore(finDelDoble) ? hasta : null;
  }

  /** Lo mismo en palabras, para quien autoriza; vacío si puede marcar todas sus horas. */
  public static String hastaCuandoSaleElBoton(Instant suTurno, Instant finDelDoble) {
    return hastaCuando("El botón le sale", suTurno, finDelDoble);
  }

  /** Igual, de quien no tiene celular: hasta cuándo se registra a mano que se quedó (D275). */
  public static String hastaCuandoSeRegistra(Instant suTurno, Instant finDelDoble) {
    return hastaCuando("Se puede", suTurno, finDelDoble);
  }

  private static String hastaCuando(String que, Instant suTurno, Instant finDelDoble) {
    Instant hasta = botonHasta(suTurno, finDelDoble);
    return hasta == null
        ? ""
        : " "
            + que
            + " hasta las "
            + HORA.format(hasta)
            + ", porque su propio turno empieza a las "
            + HORA.format(suTurno)
            + ".";
  }

  private DobleTurno() {}
}
