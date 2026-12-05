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
 *   <li>SIN_PUESTOS: la sede no tiene agentes programados en ese turno.
 * </ul>
 */
public enum EstadoSede {
  CUBIERTA,
  PARCIAL,
  PENDIENTE,
  SIN_RELEVO,
  SIN_PUESTOS;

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

  public static EstadoSede calcular(Turnos.Fase fase, int listos, int total) {
    if (listos < 0 || total < 0 || listos > total) {
      throw new IllegalArgumentException("Cuentas de puestos inválidas");
    }
    if (total == 0) {
      return SIN_PUESTOS;
    }
    if (listos == total) {
      return CUBIERTA;
    }
    if (fase == Turnos.Fase.FASE_3) {
      return SIN_RELEVO;
    }
    return listos > 0 ? PARCIAL : PENDIENTE;
  }
}
