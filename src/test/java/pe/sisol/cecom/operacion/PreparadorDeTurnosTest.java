package pe.sisol.cecom.operacion;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.Scheduled;
import pe.sisol.cecom.dominio.Turnos;

/** D264: los puestos de cada turno los crea el servidor, no la persona que abre la consola. */
class PreparadorDeTurnosTest {

  /** En vez de ir a la base, anota qué turnos se le piden. */
  static class RepoDePrueba extends OperacionRepositorio {
    final List<String> pedidos = new ArrayList<>();
    boolean caida;

    RepoDePrueba() {
      super(null, null);
    }

    @Override
    public int crearRelevosDelTurno(LocalDate fecha, String turno) {
      if (caida) {
        throw new IllegalStateException("La base se está reiniciando");
      }
      pedidos.add(fecha + " " + turno);
      return 2;
    }
  }

  static List<String> preparadosALas(String horaDeLima) {
    RepoDePrueba repo = new RepoDePrueba();
    Instant ahora = LocalDateTime.parse(horaDeLima).atZone(Turnos.LIMA).toInstant();
    PreparadorDeTurnos p =
        new PreparadorDeTurnos(repo, Turnos.porDefecto(), Clock.fixed(ahora, Turnos.LIMA));
    int nuevos = p.preparar(ahora);
    assertEquals(2 * repo.pedidos.size(), nuevos);
    return repo.pedidos;
  }

  @Test
  @DisplayName("Los puestos de día ya están antes de las 06:00, cuando se puede marcar (D265)")
  void antesDelTurnoDeDia() {
    assertEquals(List.of("2026-12-18 NOCTURNO"), preparadosALas("2026-12-19T05:44:59"));
    assertEquals(
        List.of("2026-12-18 NOCTURNO", "2026-12-19 DIURNO"), preparadosALas("2026-12-19T05:45:00"));
  }

  @Test
  @DisplayName("Los puestos de noche ya están antes de las 18:00 (D265)")
  void antesDelTurnoDeNoche() {
    assertEquals(List.of("2026-12-19 DIURNO"), preparadosALas("2026-12-19T17:44:59"));
    assertEquals(
        List.of("2026-12-19 DIURNO", "2026-12-19 NOCTURNO"), preparadosALas("2026-12-19T17:45:00"));
  }

  @Test
  @DisplayName("Con el turno ya empezado sigue revisando ese turno, por si agregan a alguien")
  void turnoEmpezado() {
    assertEquals(List.of("2026-12-19 DIURNO"), preparadosALas("2026-12-19T09:30:00"));
    assertEquals(List.of("2026-12-19 NOCTURNO"), preparadosALas("2026-12-20T00:30:00"));
  }

  @Test
  @DisplayName("Corre solo cada minuto o menos y no se detiene si la base falla una vez")
  void correSolo() throws Exception {
    Scheduled cada = PreparadorDeTurnos.class.getMethod("revisar").getAnnotation(Scheduled.class);
    assertNotNull(cada, "Nadie crearía los puestos sin abrir la consola");
    assertTrue(cada.fixedDelay() > 0 && cada.fixedDelay() <= 60_000);

    RepoDePrueba repo = new RepoDePrueba();
    PreparadorDeTurnos p = new PreparadorDeTurnos(repo, Turnos.porDefecto(), Clock.systemUTC());
    repo.caida = true;
    assertDoesNotThrow(p::revisar);
    repo.caida = false;
    p.revisar();
    assertFalse(repo.pedidos.isEmpty(), "En la vuelta siguiente ya los crea");
  }
}
