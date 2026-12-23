package pe.sisol.cecom.operacion;

import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.dominio.Turnos;

/**
 * La única regla de cuándo empieza y cuándo termina un doble turno autorizado (hallazgos 301, 302 y
 * 303). El doble turno no crea una asignación: solo consta en la solicitud. La usan por igual lo
 * que muestra la app, hasta cuándo se sigue la ubicación del agente (regla 8), el Mapa y quiénes
 * están en servicio (rondas y alertas).
 */
public final class DobleTurno {

  private static final DateTimeFormatter HORA =
      DateTimeFormatter.ofPattern("HH:mm").withZone(Turnos.LIMA);

  /**
   * Los dobles turnos autorizados de un turno, con su inicio y su fin. Empieza con el turno y
   * termina a las horas autorizadas o al final del turno, lo que pase primero; si el agente ya
   * entregó el puesto a su relevo, cuando se fue (D265). A la hora de fin ya no está de turno. Si
   * el registro de la autorización se anuló en la bitácora (se autorizó por error), no cuenta: una
   * solicitud autorizada no se puede retirar, y si no se le seguiría en su casa.
   *
   * <p>Va dentro de otra consulta, con estos parámetros: «f» y «t», la fecha operativa y el turno;
   * «ini» y «fin», cuándo empieza y termina ese turno según el horario vigente (clase Turnos).
   */
  public static final String DEL_TURNO =
      """
      SELECT dt.id, dt.agente_id, dt.sede_id, dt.zona_id, dt.fecha_operativa, dt.turno,
             dt.resuelto_en, CAST(:ini AS timestamptz) AS inicio,
             least(CAST(:ini AS timestamptz) + dt.horas * interval '1 hour',
                   CAST(:fin AS timestamptz), sr.salida_en) AS fin
        FROM solicitud dt
        LEFT JOIN salida_por_relevo sr ON sr.agente_id = dt.agente_id AND sr.turno = dt.turno
                                      AND sr.fecha_operativa = dt.fecha_operativa
       WHERE dt.tipo = 'DOBLE_TURNO' AND dt.estado = 'AUTORIZADA' AND dt.horas IS NOT NULL
         AND dt.fecha_operativa = :f AND dt.turno = :t
         AND NOT EXISTS (SELECT 1 FROM contingencia ct JOIN bitacora an ON an.anula_a = ct.bitacora_id
                          WHERE ct.solicitud_id = dt.id)
      """;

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
   * La hora de fin en palabras, después de comprobar que todavía no pasó. Las horas se cuentan
   * desde que empezó el turno (D115), no desde que se piden: si ya pasaron, el puesto quedaba
   * «cubierto» y nadie estaba siguiendo a nadie.
   */
  public static String hastaCuando(Instant inicio, Instant fin, Instant ahora) {
    if (!fin.isAfter(ahora)) {
      throw ErrorDeNegocio.conflicto(
          "Esas horas se cuentan desde que empezó el turno ("
              + HORA.format(inicio)
              + ") y ya terminaron a las "
              + HORA.format(fin)
              + ": pide más horas.");
    }
    return HORA.format(fin);
  }

  private DobleTurno() {}
}
