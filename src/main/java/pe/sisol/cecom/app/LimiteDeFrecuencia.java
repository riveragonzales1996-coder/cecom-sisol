package pe.sisol.cecom.app;

import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tope de peticiones por celular y por minuto. Una app sana hace una o dos por minuto: el tope solo
 * frena a un celular que falla en bucle o a alguien que abusa de un secreto robado. Vive en la
 * memoria de este servidor (hay uno solo).
 */
public class LimiteDeFrecuencia {

  private record Ventana(long minuto, int cuenta) {}

  private final int maximoPorMinuto;
  private final ConcurrentHashMap<Long, Ventana> ventanas = new ConcurrentHashMap<>();

  public LimiteDeFrecuencia(int maximoPorMinuto) {
    this.maximoPorMinuto = maximoPorMinuto;
  }

  /**
   * Cuenta una petición.
   *
   * @return false si ese celular ya pasó el tope en este minuto
   */
  public boolean permitir(long celularId, Instant ahora) {
    long minuto = ahora.getEpochSecond() / 60;
    Ventana v =
        ventanas.merge(
            celularId,
            new Ventana(minuto, 1),
            (vieja, nueva) ->
                vieja.minuto() == minuto ? new Ventana(minuto, vieja.cuenta() + 1) : nueva);
    if (ventanas.size() > 10_000) {
      // No debería pasar (hay unos 150 celulares); por si acaso, no crece sin límite.
      ventanas.entrySet().removeIf(e -> e.getValue().minuto() != minuto);
    }
    return v.cuenta() <= maximoPorMinuto;
  }
}
