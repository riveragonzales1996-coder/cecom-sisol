package pe.sisol.cecom.acceso;

/**
 * Una regla del sistema impide la operación. El mensaje está escrito para la persona que la pidió.
 */
public class ErrorDeNegocio extends RuntimeException {

  private static final long serialVersionUID = 1L;

  private final int estadoHttp;

  public ErrorDeNegocio(int estadoHttp, String mensaje) {
    super(mensaje);
    this.estadoHttp = estadoHttp;
  }

  public static ErrorDeNegocio invalido(String mensaje) {
    return new ErrorDeNegocio(400, mensaje);
  }

  public static ErrorDeNegocio conflicto(String mensaje) {
    return new ErrorDeNegocio(409, mensaje);
  }

  public static ErrorDeNegocio noExiste(String mensaje) {
    return new ErrorDeNegocio(404, mensaje);
  }

  public int estadoHttp() {
    return estadoHttp;
  }
}
