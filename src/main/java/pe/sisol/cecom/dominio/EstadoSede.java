package pe.sisol.cecom.dominio;

import java.util.Set;

/**
 * Estado de una sede en un turno, según sus puestos (decisión D20: el relevo es por puesto).
 *
 * <ul>
 *   <li>CUBIERTA: todos sus puestos están listos (validados o cubiertos).
 *   <li>SIN_RELEVO: ya es Fase 3 (+21 min) y falta al menos un puesto.
 *   <li>PARCIAL: hay puestos listos y otros no, antes de la Fase 3.
 *   <li>PENDIENTE: ningún puesto listo todavía, antes de la Fase 3.
 *   <li>SIN_PUESTOS: la sede no pide agentes ni tiene a nadie programado en ese turno.
 *   <li>SIN_ASIGNAR: la sede pide agentes en ese turno y no tiene a nadie programado.
 * </ul>
 *
 * <p>Desde la F1.5 una sede también cuenta los puestos que pide y nadie tiene asignados: mientras
 * falte alguno no está cubierta.
 */
public enum EstadoSede {
  CUBIERTA,
  PARCIAL,
  PENDIENTE,
  SIN_RELEVO,
  SIN_PUESTOS,
  SIN_ASIGNAR;

  /** Estados de un puesto que cuentan como "listo". */
  public static final Set<String> LISTOS =
      Set.of(
          "VALIDADO",
          "VALIDADO_CON_EXCEPCION",
          "CUBIERTO_DOBLE_TURNO",
          "CUBIERTO_RETEN",
          "CUBIERTO_CAMBIO_SEDE");

  public static boolean listo(String estadoPuesto) {
    return LISTOS.contains(estadoPuesto);
  }

  /** Estado de una sede que no pide más puestos que los que tiene programados. */
  public static EstadoSede calcular(Turnos.Fase fase, int listos, int total) {
    return calcular(fase, listos, total, 0);
  }

  /**
   * Estado de una sede.
   *
   * @param listos puestos validados o cubiertos
   * @param total puestos con un agente programado
   * @param pide agentes que la sede pide en ese turno
   */
  public static EstadoSede calcular(Turnos.Fase fase, int listos, int total, int pide) {
    if (listos < 0 || total < 0 || listos > total || pide < 0) {
      throw new IllegalArgumentException("Cuentas de puestos inválidas");
    }
    if (total == 0) {
      return pide > 0 ? SIN_ASIGNAR : SIN_PUESTOS;
    }
    if (listos == total && total >= pide) {
      return CUBIERTA;
    }
    if (fase == Turnos.Fase.FASE_3) {
      return SIN_RELEVO;
    }
    return listos > 0 ? PARCIAL : PENDIENTE;
  }
}
