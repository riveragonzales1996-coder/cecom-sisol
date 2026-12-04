package pe.sisol.cecom.dominio;

/** Neutraliza texto de usuarios para exportaciones y valida largos. */
public final class TextoSeguro {

  private TextoSeguro() {}

  /**
   * Inyección de fórmulas en Excel: si un texto empieza con = + - @ (o tabulación / retorno, que
   * Excel ignora al inicio), se antepone un apóstrofo para que se lea como texto.
   */
  public static String celdaExcel(String valor) {
    if (valor == null || valor.isEmpty()) {
      return valor;
    }
    char c = valor.charAt(0);
    if (c == '=' || c == '+' || c == '-' || c == '@' || c == '\t' || c == '\r' || c == '＝'
        || c == '＋' || c == '－' || c == '＠') {
      return "'" + valor;
    }
    return valor;
  }

  /** Quita caracteres de control (excepto salto de línea) y recorta a un largo máximo. */
  public static String limpiar(String valor, int maximo) {
    if (valor == null) {
      return null;
    }
    StringBuilder sb = new StringBuilder(Math.min(valor.length(), maximo));
    valor
        .codePoints()
        .filter(cp -> cp == '\n' || !Character.isISOControl(cp))
        .filter(cp -> Character.getType(cp) != Character.FORMAT) // invisibles como U+202E
        .forEach(sb::appendCodePoint);
    String r = sb.toString().strip();
    // Corta por caracteres completos (no parte un emoji ni una letra compuesta en dos).
    return r.codePointCount(0, r.length()) > maximo
        ? r.substring(0, r.offsetByCodePoints(0, maximo))
        : r;
  }

  /** Horas extras válidas para planilla. */
  public static int horasExtras(int horas) {
    if (horas < 1 || horas > 12) {
      throw new IllegalArgumentException("Las horas extras deben estar entre 1 y 12");
    }
    return horas;
  }
}
