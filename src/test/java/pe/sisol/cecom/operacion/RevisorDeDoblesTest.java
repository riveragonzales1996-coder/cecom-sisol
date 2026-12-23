package pe.sisol.cecom.operacion;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.Scheduled;
import pe.sisol.cecom.dominio.Turnos;

/** D273: el revisor de los dobles turnos mira cada puesto por su lado. */
class RevisorDeDoblesTest {

  private static final Instant AHORA = Instant.parse("2026-12-23T11:05:00-05:00");

  private static OperacionRepositorio.DoblePorCerrar doble(long solicitud) {
    return new OperacionRepositorio.DoblePorCerrar(
        solicitud,
        solicitud,
        (short) 1,
        "Uno, Prueba",
        "Dos, Prueba",
        4,
        AHORA,
        AHORA,
        false,
        true);
  }

  /** En vez de ir a la base, da siempre los mismos y anota qué turnos se le piden. */
  static class RepoDePrueba extends OperacionRepositorio {
    final List<String> pedidos = new ArrayList<>();
    boolean caida;

    RepoDePrueba() {
      super(null, null);
    }

    @Override
    public List<DoblePorCerrar> sinMarcarQueYaNoSirven(Turnos.TurnoOperativo t, Instant ahora) {
      if (caida) {
        throw new IllegalStateException("La base se está reiniciando");
      }
      pedidos.add("sin marcar " + t.fechaOperativa() + " " + t.turno());
      return t.turno() == Turnos.Turno.DIURNO ? List.of(doble(1), doble(2)) : List.of();
    }

    @Override
    public List<DoblePorCerrar> doblesQueTerminaron(Turnos.TurnoOperativo t, Instant ahora) {
      pedidos.add("terminados " + t.fechaOperativa() + " " + t.turno());
      return List.of(doble(3), doble(4));
    }

    @Override
    public List<CoberturaPorCerrar> coberturasQueTerminaron(
        Turnos.TurnoOperativo t, Instant ahora) {
      pedidos.add("coberturas " + t.fechaOperativa() + " " + t.turno());
      return List.of(new CoberturaPorCerrar(5, 5, (short) 1, "Tres, Prueba", 4, AHORA, AHORA));
    }
  }

  /** El primero de cada clase falla. */
  static class DoblesDePrueba extends ServicioDobles {
    final List<Long> cerrados = new ArrayList<>();

    DoblesDePrueba() {
      super(null, null);
    }

    @Override
    public boolean dejarSinEfecto(OperacionRepositorio.DoblePorCerrar d) {
      return cerrar(d.solicitudId());
    }

    @Override
    public boolean terminar(OperacionRepositorio.DoblePorCerrar d, Instant ahora) {
      return cerrar(d.solicitudId());
    }

    @Override
    public boolean terminarCobertura(OperacionRepositorio.CoberturaPorCerrar c) {
      return cerrar(c.asignacionId());
    }

    private boolean cerrar(long cual) {
      if (cual == 1 || cual == 3) {
        throw new IllegalStateException("El candado de la base no lo aceptó");
      }
      return cerrados.add(cual);
    }
  }

  private final RepoDePrueba repo = new RepoDePrueba();
  private final DoblesDePrueba dobles = new DoblesDePrueba();
  private final RevisorDeDobles revisor =
      new RevisorDeDobles(repo, dobles, Turnos.porDefecto(), Clock.systemUTC());

  @Test
  @DisplayName(
      "Un puesto que falla no frena a los demás. Los que nadie marcó se miran también en el turno"
          + " anterior; los puestos solo se vuelven a abrir en el turno en curso")
  void unoQueFallaNoFrenaALosDemas() {
    assertEquals(3, revisor.revisar(AHORA));
    assertEquals(List.of(2L, 4L, 5L), dobles.cerrados);
    assertEquals(
        List.of(
            "sin marcar 2026-12-22 NOCTURNO",
            "sin marcar 2026-12-23 DIURNO",
            "terminados 2026-12-23 DIURNO",
            "coberturas 2026-12-23 DIURNO"),
        repo.pedidos);
  }

  @Test
  @DisplayName("Corre solo cada medio minuto, y si la base no responde lo intenta otra vez después")
  void siLaBaseNoRespondeSigueIntentando() throws Exception {
    assertNotNull(RevisorDeDobles.class.getMethod("revisar").getAnnotation(Scheduled.class));
    repo.caida = true;
    assertDoesNotThrow(() -> revisor.revisar());
    repo.caida = false;
    revisor.revisar();
    assertEquals(4, repo.pedidos.size());
  }
}
