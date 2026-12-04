package pe.sisol.cecom.dominio;

/** Cálculos geográficos. La geocerca SIEMPRE se calcula en el servidor con esta clase. */
public final class Geo {

  /** Radio medio de la Tierra en metros (WGS-84, el mismo que usa el GPS). */
  public static final double RADIO_TIERRA_M = 6_371_008.8;

  private Geo() {}

  /** Distancia en metros entre dos puntos (fórmula de Haversine). */
  public static double distanciaMetros(double lat1, double lon1, double lat2, double lon2) {
    validar(lat1, lon1);
    validar(lat2, lon2);
    double dLat = Math.toRadians(lat2 - lat1);
    double dLon = Math.toRadians(lon2 - lon1);
    double a =
        Math.sin(dLat / 2) * Math.sin(dLat / 2)
            + Math.cos(Math.toRadians(lat1))
                * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2)
                * Math.sin(dLon / 2);
    return 2 * RADIO_TIERRA_M * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
  }

  /** Rechaza coordenadas imposibles o no numéricas (NaN, infinito). */
  public static void validar(double lat, double lon) {
    if (!Double.isFinite(lat)
        || !Double.isFinite(lon)
        || lat < -90
        || lat > 90
        || lon < -180
        || lon > 180) {
      throw new IllegalArgumentException("Coordenadas inválidas");
    }
  }

  /** Límites aceptados para sedes en Lima Metropolitana y alrededores (servidor). */
  public static boolean dentroDeLima(double lat, double lon) {
    return lat >= -12.60 && lat <= -11.55 && lon >= -77.25 && lon <= -76.55;
  }
}
