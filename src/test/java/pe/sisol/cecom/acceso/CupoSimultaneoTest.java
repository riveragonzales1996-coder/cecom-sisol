package pe.sisol.cecom.acceso;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Hallazgo 142: tope de comprobaciones de clave (o de código) que corren a la vez. */
class CupoSimultaneoTest {

  @Test
  @DisplayName("Nunca corren más operaciones a la vez que el cupo; las que no caben se rechazan")
  void respetaElCupo() throws Exception {
    CupoSimultaneo cupo = new CupoSimultaneo(3, Duration.ofMillis(50));
    AtomicInteger corriendo = new AtomicInteger();
    AtomicInteger maximo = new AtomicInteger();
    CountDownLatch soltar = new CountDownLatch(1);
    ExecutorService hilos = Executors.newFixedThreadPool(12);
    try {
      List<Future<String>> pedidos = new ArrayList<>();
      for (int i = 0; i < 12; i++) {
        pedidos.add(
            hilos.submit(
                () ->
                    cupo.ejecutar(
                        () -> {
                          int ahora = corriendo.incrementAndGet();
                          maximo.accumulateAndGet(ahora, Math::max);
                          try {
                            soltar.await(10, TimeUnit.SECONDS);
                          } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                          }
                          corriendo.decrementAndGet();
                          return "atendido";
                        },
                        () -> "ocupado")));
      }
      // Las que no caben responden «ocupado» sin esperar a que terminen las otras.
      int ocupados = 0;
      List<Future<String>> atendidos = new ArrayList<>();
      long limite = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
      while (ocupados + atendidos.size() < 12 && System.nanoTime() < limite) {
        for (Future<String> p : new ArrayList<>(pedidos)) {
          if (p.isDone()) {
            assertThat(p.get()).isEqualTo("ocupado");
            ocupados++;
            pedidos.remove(p);
          }
        }
        if (ocupados == 9) {
          atendidos.addAll(pedidos);
          pedidos.clear();
        }
        Thread.sleep(10);
      }
      assertThat(ocupados).isEqualTo(9);
      assertThat(cupo.libres()).isZero();
      soltar.countDown();
      for (Future<String> p : atendidos) {
        assertThat(p.get(5, TimeUnit.SECONDS)).isEqualTo("atendido");
      }
      assertThat(maximo.get()).isEqualTo(3);
      assertThat(cupo.libres()).isEqualTo(3);
    } finally {
      soltar.countDown();
      hilos.shutdownNow();
    }
  }

  @Test
  @DisplayName("El turno se devuelve aunque la operación falle; un cupo de cero no se acepta")
  void devuelveElTurno() {
    CupoSimultaneo cupo = new CupoSimultaneo(1, Duration.ofMillis(10));
    assertThatThrownBy(
            () ->
                cupo.ejecutar(
                    () -> {
                      throw new IllegalStateException("falla de prueba");
                    },
                    () -> "ocupado"))
        .isInstanceOf(IllegalStateException.class);
    assertThat(cupo.libres()).isEqualTo(1);
    assertThat(cupo.<String>ejecutar(() -> "atendido", () -> "ocupado")).isEqualTo("atendido");
    assertThatThrownBy(() -> new CupoSimultaneo(0, Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
    // A mano: quien toma un turno lo devuelve; sin turnos libres, «tomar» responde que no.
    assertThat(cupo.tomar()).isTrue();
    assertThat(cupo.tomar()).isFalse();
    // También con una espera propia (la copia liviana de una foto espera menos que la subida).
    assertThat(cupo.tomar(Duration.ofMillis(1))).isFalse();
    cupo.soltar();
    assertThat(cupo.tomar(Duration.ofMillis(1))).isTrue();
    cupo.soltar();
    assertThat(cupo.libres()).isEqualTo(1);
  }
}
