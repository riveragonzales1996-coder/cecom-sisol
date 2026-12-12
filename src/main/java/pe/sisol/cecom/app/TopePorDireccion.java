package pe.sisol.cecom.app;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tope de secretos falsos por dirección de red (hallazgo 131, D225). Un celular de verdad casi
 * nunca manda un secreto que no existe (si pasa, la app borra su registro y deja de mandarlo), así
 * que muchos desde la misma dirección son un abuso: cada uno obliga a buscar su huella en la base.
 * Al pasar el tope, esa dirección espera a que termine la ventana de 10 minutos. Vive en la memoria
 * de este servidor (hay uno solo).
 */
public class TopePorDireccion {

  static final Duration VENTANA = Duration.ofMinutes(10);
  private static final int MAXIMO_DIRECCIONES = 50_000;

  private record Cuenta(long ventana, int fallos) {}

  private final int maximo;
  private final ConcurrentHashMap<String, Cuenta> cuentas = new ConcurrentHashMap<>();

  public TopePorDireccion(int maximo) {
    this.maximo = maximo;
  }

  /** ¿Esa dirección ya llegó al tope en esta ventana? */
  public boolean bloqueada(String direccion, Instant ahora) {
    Cuenta c = cuentas.get(clave(direccion));
    return c != null && c.ventana() == ventana(ahora) && c.fallos() >= maximo;
  }

  /** Anota un secreto falso que llegó desde esa dirección. */
  public void fallo(String direccion, Instant ahora) {
    long v = ventana(ahora);
    cuentas.merge(
        clave(direccion),
        new Cuenta(v, 1),
        (vieja, nueva) -> vieja.ventana() == v ? new Cuenta(v, vieja.fallos() + 1) : nueva);
    if (cuentas.size() > MAXIMO_DIRECCIONES) {
      // Muchas direcciones a la vez: se olvidan las de ventanas anteriores, que ya no cuentan.
      cuentas.entrySet().removeIf(e -> e.getValue().ventana() != v);
    }
  }

  private static long ventana(Instant ahora) {
    return ahora.getEpochSecond() / VENTANA.toSeconds();
  }

  private static String clave(String direccion) {
    return direccion == null ? "" : direccion;
  }
}
