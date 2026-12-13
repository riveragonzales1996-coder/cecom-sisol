package pe.sisol.cecom.acceso;

import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Tope de operaciones costosas que se atienden a la vez (auditoría del 13/12, hallazgo 142).
 *
 * <p>Comprobar una clave o un código de activación es caro a propósito (Argon2id: 19 MiB de memoria
 * y bastante procesador), y mientras dura ocupa una de las 20 conexiones a la base. Esas rutas son
 * públicas: sin un tope, quien enviara cientos de intentos a la vez dejaría sin conexiones al resto
 * del sistema (las consolas abiertas y los celulares de los agentes). Con el tope, lo que no cabe
 * se rechaza enseguida con «servidor ocupado», sin tocar la base, y lo demás sigue funcionando.
 *
 * <p>También limita cuántas fotos se abren a la vez (hallazgo 148): abrir una imagen ocupa decenas
 * de megas de memoria por unos instantes.
 */
public final class CupoSimultaneo {

  private final Semaphore turnos;
  private final long esperaMs;

  /**
   * @param maximo cuántas operaciones pueden correr a la vez
   * @param espera cuánto espera una petición por su turno antes de darse por rechazada
   */
  public CupoSimultaneo(int maximo, Duration espera) {
    if (maximo < 1) {
      throw new IllegalArgumentException("El cupo debe ser de al menos 1");
    }
    this.turnos = new Semaphore(maximo, true);
    this.esperaMs = espera.toMillis();
  }

  /**
   * Ejecuta la operación si hay turno (esperando un momento si hace falta); si no lo hay, devuelve
   * lo que entregue {@code ocupado} sin ejecutarla.
   */
  public <T> T ejecutar(Supplier<T> operacion, Supplier<T> ocupado) {
    if (!tomar()) {
      return ocupado.get();
    }
    try {
      return operacion.get();
    } finally {
      soltar();
    }
  }

  /**
   * Pide un turno, esperando un momento si hace falta. Quien lo recibe DEBE devolverlo con {@link
   * #soltar()} al terminar, pase lo que pase (en un bloque finally).
   *
   * @return false si no hubo turno a tiempo
   */
  public boolean tomar() {
    return tomar(Duration.ofMillis(esperaMs));
  }

  /** Igual que {@link #tomar()}, pero esperando como mucho lo que diga {@code espera}. */
  public boolean tomar(Duration espera) {
    try {
      return turnos.tryAcquire(espera.toMillis(), TimeUnit.MILLISECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return false;
    }
  }

  /** Devuelve el turno recibido con {@link #tomar()}. */
  public void soltar() {
    turnos.release();
  }

  /** Turnos libres en este momento (para las pruebas). */
  public int libres() {
    return turnos.availablePermits();
  }
}
