package pe.sisol.cecom.registro;

import java.util.Map;

/** Arma un objeto JSON plano (texto → texto) escapando todo carácter peligroso. */
public final class Json {

  private Json() {}

  public static String objeto(Map<String, String> datos) {
    StringBuilder sb = new StringBuilder("{");
    boolean primero = true;
    for (Map.Entry<String, String> e : datos.entrySet()) {
      if (e.getValue() == null) {
        continue;
      }
      if (!primero) {
        sb.append(',');
      }
      primero = false;
      sb.append('"').append(escapar(e.getKey())).append("\":\"").append(escapar(e.getValue()));
      sb.append('"');
    }
    return sb.append('}').toString();
  }

  static String escapar(String texto) {
    StringBuilder sb = new StringBuilder(texto.length() + 8);
    for (int i = 0; i < texto.length(); i++) {
      char c = texto.charAt(i);
      switch (c) {
        case '"' -> sb.append("\\\"");
        case '\\' -> sb.append("\\\\");
        case '\n' -> sb.append("\\n");
        case '\r' -> sb.append("\\r");
        case '\t' -> sb.append("\\t");
        default -> {
          if (c < 0x20 || c == '<' || c == '>' || c == '&' || c == ' ' || c == ' ') {
            sb.append(String.format("\\u%04x", (int) c));
          } else {
            sb.append(c);
          }
        }
      }
    }
    return sb.toString();
  }
}
