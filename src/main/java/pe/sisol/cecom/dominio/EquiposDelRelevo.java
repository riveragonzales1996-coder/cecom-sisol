package pe.sisol.cecom.dominio;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Equipos que el agente recibe al llegar a su puesto (D51): los mismos en las 32 sedes (respuesta
 * del usuario, 2026-12-10). Si recibe arma, también sus accesorios. Lo que no marca es faltante:
 * solo avisa, el relevo sigue su curso (D70). La base guarda los mismos códigos (V27).
 */
public final class EquiposDelRelevo {

  public static final List<String> EQUIPOS =
      List.of("CELULAR", "LINTERNA", "RADIO", "CUADERNO", "GARRET");

  public static final List<String> DEL_ARMA = List.of("MUNICION", "CORREA", "FUNDA");

  private static final Map<String, String> NOMBRES =
      Map.of(
          "CELULAR", "celular",
          "LINTERNA", "linterna",
          "RADIO", "radio",
          "CUADERNO", "cuaderno de ocurrencias",
          "GARRET", "Garret",
          "MUNICION", "munición",
          "CORREA", "correa",
          "FUNDA", "funda");

  private EquiposDelRelevo() {}

  /** Nombre para la persona («cuaderno de ocurrencias»), o el mismo código si no se conoce. */
  public static String nombre(String codigo) {
    return NOMBRES.getOrDefault(codigo, codigo);
  }

  /** Lista para la persona («radio, Garret»), o null si está vacía. */
  public static String nombres(List<String> codigos) {
    if (codigos == null || codigos.isEmpty()) {
      return null;
    }
    return codigos.stream().map(EquiposDelRelevo::nombre).collect(Collectors.joining(", "));
  }
}
