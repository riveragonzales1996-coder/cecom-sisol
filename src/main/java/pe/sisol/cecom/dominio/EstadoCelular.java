package pe.sisol.cecom.dominio;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Cómo se describe en la consola el estado del celular de un agente (F2.2): lo informa su app con
 * cada envío. Un problema (GPS apagado, ubicación aproximada o sin permiso, ahorro de batería) se
 * resalta, porque puede cortar el envío de la ubicación durante el turno.
 */
public final class EstadoCelular {

  /** Permisos de ubicación que puede informar la app. */
  public static final Set<String> PERMISOS = Set.of("PRECISA", "APROXIMADA", "NINGUNO");

  private EstadoCelular() {}

  /**
   * Texto para la consola, o null si la app todavía no informó nada.
   *
   * @param minutos hace cuántos minutos lo informó
   */
  public static String describir(
      Boolean gpsActivo, String permiso, Boolean ahorroBateria, String version, Integer minutos) {
    List<String> partes = new ArrayList<>();
    if (gpsActivo != null) {
      partes.add(gpsActivo ? "GPS encendido" : "GPS APAGADO");
    }
    if (permiso != null) {
      partes.add(
          switch (permiso) {
            case "PRECISA" -> "ubicación precisa";
            case "APROXIMADA" -> "ubicación solo APROXIMADA (debe ser precisa)";
            default -> "SIN permiso de ubicación";
          });
    }
    if (ahorroBateria != null) {
      partes.add(
          ahorroBateria
              ? "ahorro de batería ACTIVO (puede cortar el envío)"
              : "sin ahorro de batería");
    }
    if (partes.isEmpty()) {
      return null;
    }
    if (version != null) {
      partes.add("app " + version);
    }
    String texto = String.join(" · ", partes);
    if (minutos != null) {
      texto += " (informado hace " + Math.max(0, minutos) + " min)";
    }
    return texto;
  }

  /** Si algo del celular puede impedir que la ubicación llegue durante el turno. */
  public static boolean conProblema(Boolean gpsActivo, String permiso, Boolean ahorroBateria) {
    return Boolean.FALSE.equals(gpsActivo)
        || (permiso != null && !"PRECISA".equals(permiso))
        || Boolean.TRUE.equals(ahorroBateria);
  }
}
