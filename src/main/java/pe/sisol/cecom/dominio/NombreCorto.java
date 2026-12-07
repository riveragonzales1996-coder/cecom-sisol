package pe.sisol.cecom.dominio;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Nombre abreviado de una sede para el tareo (D122): «S. Mirones», «S. V. Salvador». De cada parte
 * del nombre queda entera la última palabra y las anteriores van por su inicial; las siglas (SJL,
 * UNI, II…) se respetan y «Anexo», «Ambulancia» y «Archivo» se acortan.
 */
public final class NombreCorto {

  private static final Set<String> CONECTORES = Set.of("DE", "DEL", "EL", "LA", "LOS", "LAS", "Y");
  private static final Set<String> SIGLAS =
      Set.of("UNI", "SJL", "SJM", "CM", "SDJ", "SECT", "I", "II", "III", "IV");
  private static final Map<String, String> CALIFICADORES =
      Map.of("ANEXO", "Anx.", "AMBULANCIA", "Amb.", "ARCHIVO", "Arch.");

  private NombreCorto() {}

  public static String deSede(String nombre) {
    if (nombre == null || nombre.isBlank()) {
      return "";
    }
    StringBuilder r = new StringBuilder("S.");
    for (String parte : nombre.trim().toUpperCase(Locale.ROOT).split("\\s*-\\s*")) {
      List<String> fichas = new ArrayList<>();
      List<Integer> palabras = new ArrayList<>();
      for (String w : parte.trim().split("\\s+")) {
        if (w.isEmpty() || (CONECTORES.contains(w) && !fichas.isEmpty())) {
          continue;
        }
        if (CALIFICADORES.containsKey(w)) {
          fichas.add(CALIFICADORES.get(w));
        } else if (esSigla(w)) {
          fichas.add(w);
        } else {
          palabras.add(fichas.size());
          fichas.add(w);
        }
      }
      int n = palabras.size();
      // Si la última palabra es muy corta («Mar»), la anterior también queda entera.
      boolean ultimaCorta = n > 0 && fichas.get(palabras.get(n - 1)).length() <= 3;
      for (int k = 0; k < n; k++) {
        int i = palabras.get(k);
        String w = fichas.get(i);
        boolean entera = k == n - 1 || (k == n - 2 && ultimaCorta);
        fichas.set(i, entera ? titulo(w) : w.substring(0, 1) + ".");
      }
      for (String f : fichas) {
        r.append(' ').append(f);
      }
    }
    return r.toString();
  }

  private static boolean esSigla(String w) {
    if (SIGLAS.contains(w)) {
      return true;
    }
    for (int i = 0; i < w.length(); i++) {
      char c = w.charAt(i);
      if (!Character.isLetter(c) || "AEIOUÁÉÍÓÚÜ".indexOf(c) >= 0) {
        return false;
      }
    }
    return true;
  }

  private static String titulo(String w) {
    return w.substring(0, 1) + w.substring(1).toLowerCase(Locale.ROOT);
  }
}
