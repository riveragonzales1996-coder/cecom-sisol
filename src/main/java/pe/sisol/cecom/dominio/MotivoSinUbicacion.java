package pe.sisol.cecom.dominio;

import java.time.Instant;

/**
 * Hallazgo 300: por qué un agente con turno todavía no mandó su ubicación, según lo que el servidor
 * ya sabe de su app. Están en el orden en que hay que resolverlos: sin la app activada no importa
 * el aviso, y sin el aviso aceptado no importa el GPS.
 */
public enum MotivoSinUbicacion {
  SIN_APP,
  CODIGO_PENDIENTE,
  CODIGO_VENCIDO,
  AVISO_SIN_RESPUESTA,
  AVISO_NO_ACEPTADO,
  /** Para quien no gestiona al personal: no se le dice cuál de los dos anteriores es. */
  AVISO_POR_REVISAR,
  SIN_PERMISO_PRECISO,
  GPS_APAGADO,
  APP_SIN_ABRIR,
  ENVIO_SIN_EMPEZAR,
  CONECTADA_SIN_UBICACION;

  /**
   * Lo que el servidor sabe de la app de un agente.
   *
   * @param activa si tiene un celular registrado
   * @param codigoVence cuándo vence, o venció, su código sin usar ni anular (null si no tiene)
   * @param revocadoEn cuándo dejó de estar registrado su último celular (null si nunca)
   * @param aviso su respuesta al aviso de ubicación vigente (null si no respondió)
   * @param estadoEn cuándo informó su celular el GPS y el permiso (null si nunca)
   * @param contacto la última vez que su celular habló con el servidor (null si no tiene celular)
   * @param turnoDesde desde cuándo cuentan sus ubicaciones para este turno
   */
  public record SuApp(
      boolean activa,
      Instant codigoVence,
      Instant revocadoEn,
      Boolean aviso,
      Boolean gpsActivo,
      String permiso,
      Instant estadoEn,
      Instant contacto,
      Instant turnoDesde) {

    /**
     * Si su celular informó el GPS y el permiso en ESTE turno. Lo que informó en un turno anterior
     * ya no dice cómo están ahora.
     */
    public boolean informoEnEsteTurno() {
      return estadoEn != null && !estadoEn.isBefore(turnoDesde);
    }
  }

  public static MotivoSinUbicacion de(SuApp s, Instant ahora) {
    switch (EstadoDeLaApp.de(s.activa(), s.codigoVence(), s.revocadoEn(), ahora)) {
      case CODIGO:
        return CODIGO_PENDIENTE;
      case CODIGO_VENCIDO:
        return CODIGO_VENCIDO;
      case BLOQUEADA, SIN_ACTIVAR:
        return SIN_APP;
      default:
        break;
    }
    if (s.aviso() == null) {
      return AVISO_SIN_RESPUESTA;
    }
    if (!s.aviso()) {
      return AVISO_NO_ACEPTADO;
    }
    if (s.informoEnEsteTurno() && s.permiso() != null && !"PRECISA".equals(s.permiso())) {
      return SIN_PERMISO_PRECISO;
    }
    if (s.informoEnEsteTurno() && Boolean.FALSE.equals(s.gpsActivo())) {
      return GPS_APAGADO;
    }
    if (s.contacto() == null || s.contacto().isBefore(s.turnoDesde())) {
      return APP_SIN_ABRIR;
    }
    // El celular se conecta solo cada hora, también con la app cerrada: eso no quiere decir que la
    // abrió. El envío del turno informa el GPS y el permiso desde su primera vuelta, aunque no
    // tenga ubicación: si no los informó, el envío no empezó.
    return s.informoEnEsteTurno() ? CONECTADA_SIN_UBICACION : ENVIO_SIN_EMPEZAR;
  }

  /**
   * La respuesta al aviso de ubicación es una decisión personal del agente sobre sus datos (Ley
   * 29733) y solo la ve quien gestiona al personal, como en Personal. A los demás se les dice a
   * quién llamar, sin decir si no respondió o si no aceptó.
   */
  public MotivoSinUbicacion para(boolean gestionaPersonal) {
    boolean delAviso = this == AVISO_SIN_RESPUESTA || this == AVISO_NO_ACEPTADO;
    return delAviso && !gestionaPersonal ? AVISO_POR_REVISAR : this;
  }
}
