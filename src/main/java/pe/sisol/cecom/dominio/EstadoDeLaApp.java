package pe.sisol.cecom.dominio;

import java.time.Instant;

/**
 * En qué punto está la app de un agente: con un celular registrado, con un código por usar o sin
 * ninguno. Lo usan la columna «App» de Personal y la lista «todavía no mandaron su ubicación» del
 * Mapa (hallazgo 300), para que las dos digan siempre lo mismo.
 */
public enum EstadoDeLaApp {
  ACTIVA,
  CODIGO,
  CODIGO_VENCIDO,
  BLOQUEADA,
  SIN_ACTIVAR;

  /**
   * @param activa si tiene un celular registrado
   * @param codigoVence cuándo vence, o venció, su código sin usar ni anular (null si no tiene)
   * @param revocadoEn cuándo dejó de estar registrado su último celular (null si nunca)
   */
  public static EstadoDeLaApp de(
      boolean activa, Instant codigoVence, Instant revocadoEn, Instant ahora) {
    if (activa) {
      return ACTIVA;
    }
    if (codigoVence != null && codigoVence.isAfter(ahora)) {
      return CODIGO;
    }
    // Hallazgo 296: un código que venció sin usarse se veía igual que «todavía no tiene un
    // código», y nadie notaba que había que darle otro. Si después de vencer pasó algo más nuevo
    // con su celular (salió, lo bloquearon), se muestra eso, como siempre.
    if (codigoVence != null && (revocadoEn == null || codigoVence.isAfter(revocadoEn))) {
      return CODIGO_VENCIDO;
    }
    return revocadoEn != null ? BLOQUEADA : SIN_ACTIVAR;
  }
}
