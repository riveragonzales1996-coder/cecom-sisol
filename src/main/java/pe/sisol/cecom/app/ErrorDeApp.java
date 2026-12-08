package pe.sisol.cecom.app;

import pe.sisol.cecom.acceso.ErrorDeNegocio;

/**
 * Una regla impide lo que pidió la app. Además del mensaje para la persona lleva un código fijo,
 * para que la app sepa qué pantalla mostrar sin depender del texto.
 */
public class ErrorDeApp extends ErrorDeNegocio {

  private static final long serialVersionUID = 1L;

  private final String codigo;

  public ErrorDeApp(int estadoHttp, String codigo, String mensaje) {
    super(estadoHttp, mensaje);
    this.codigo = codigo;
  }

  public String codigo() {
    return codigo;
  }
}
