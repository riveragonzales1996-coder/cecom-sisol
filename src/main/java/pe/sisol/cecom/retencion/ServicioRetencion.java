package pe.sisol.cecom.retencion;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import pe.sisol.cecom.registro.Bitacora;

/**
 * Borra las lecturas de ubicación que ya cumplieron su tiempo de retención (regla 8, D24, Ley
 * 29733): 90 días, o más si así está en la configuración, nunca menos. Lo llama el revisor
 * automático una vez por hora.
 *
 * <p>Lo que se conserva: los relevos, reportes, excepciones, envíos de retén, cambios de sede y
 * avisos quedan con su distancia y su resultado; solo pierden el enlace a la lectura (la base lo
 * pone en blanco). La base vuelve a comprobar cada lectura antes de borrarla: si una no cumple el
 * plazo, no se borra nada de ese grupo.
 */
@Service
public class ServicioRetencion {

  static final String CLAVE_DIAS = "datos.retencion_ubicacion_dias";

  /** Piso legal: igual al de la base (V24). Un valor menor en la configuración no se usa. */
  static final int DIAS_MINIMOS = 90;

  /**
   * Margen para que una pequeña diferencia entre el reloj del servidor y el de la base no haga que
   * la base rechace el grupo: se borra lo que tiene 90 días y una hora.
   */
  static final Duration MARGEN = Duration.ofHours(1);

  /** Cuántas lecturas se borran de una vez (cada grupo es una operación corta y separada). */
  static final int POR_GRUPO = 5_000;

  /** Tope de grupos por pasada, para no ocupar la base mucho rato; lo demás sigue en la próxima. */
  static final int GRUPOS_POR_PASADA = 40;

  public record Resultado(int borradas, int dias, boolean quedanPendientes) {}

  private final JdbcClient jdbc;
  private final Bitacora bitacora;

  public ServicioRetencion(JdbcClient jdbc, Bitacora bitacora) {
    this.jdbc = jdbc;
    this.bitacora = bitacora;
  }

  /** Días de retención que se aplican: los de la configuración, con un piso de 90. */
  public int diasDeRetencion() {
    int dias =
        jdbc.sql("SELECT valor FROM configuracion WHERE clave = :c")
            .param("c", CLAVE_DIAS)
            .query(String.class)
            .optional()
            .map(ServicioRetencion::entero)
            .orElse(DIAS_MINIMOS);
    return Math.max(dias, DIAS_MINIMOS);
  }

  private static int entero(String texto) {
    try {
      return Integer.parseInt(texto.trim());
    } catch (NumberFormatException e) {
      return DIAS_MINIMOS;
    }
  }

  /** Fecha límite: lo recibido antes de este momento ya venció. */
  Instant limite(Instant ahora, int dias) {
    return ahora.minus(Duration.ofDays(dias)).minus(MARGEN);
  }

  /**
   * Borra las lecturas vencidas, por grupos. Deja una sola anotación en la bitácora con cuántas se
   * borraron (sin nombres ni ubicaciones). Si no había nada que borrar, no anota nada.
   */
  public Resultado borrarVencidas(Instant ahora) {
    int dias = diasDeRetencion();
    OffsetDateTime hasta = OffsetDateTime.ofInstant(limite(ahora, dias), ZoneOffset.UTC);
    int total = 0;
    boolean quedan = false;
    try {
      for (int grupo = 0; grupo < GRUPOS_POR_PASADA; grupo++) {
        int borradas =
            jdbc.sql(
                    """
                    DELETE FROM lectura_ubicacion
                     WHERE id IN (SELECT id FROM lectura_ubicacion
                                   WHERE hora_recepcion < :hasta
                                   ORDER BY id
                                   LIMIT :n)
                    """)
                .param("hasta", hasta)
                .param("n", POR_GRUPO)
                .update();
        total += borradas;
        if (borradas < POR_GRUPO) {
          break;
        }
        quedan = grupo == GRUPOS_POR_PASADA - 1;
      }
    } finally {
      // Aunque un grupo falle, lo ya borrado queda anotado.
      if (total > 0) {
        bitacora.delSistema(
            "UBICACIONES_BORRADAS_POR_RETENCION",
            Map.of(
                "lecturas", String.valueOf(total),
                "dias", String.valueOf(dias),
                "recibidasAntesDe", hasta.toString()));
      }
    }
    return new Resultado(total, dias, quedan);
  }

  /** Los intentos de activación de la app (con la IP de la conexión) se guardan 90 días (V30). */
  static final int DIAS_INTENTOS = 90;

  /**
   * Borra los intentos de activación de la app con más de 90 días (hallazgo 124): guardan la IP de
   * la conexión, un dato personal. La base vuelve a comprobar cada uno (V30). Devuelve cuántos.
   */
  public int borrarIntentosDeActivacionVencidos(Instant ahora) {
    OffsetDateTime hasta = OffsetDateTime.ofInstant(limite(ahora, DIAS_INTENTOS), ZoneOffset.UTC);
    int borrados =
        jdbc.sql("DELETE FROM app_intento WHERE hora < :hasta").param("hasta", hasta).update();
    if (borrados > 0) {
      bitacora.delSistema(
          "INTENTOS_DE_ACTIVACION_BORRADOS_POR_RETENCION",
          Map.of(
              "intentos", String.valueOf(borrados),
              "dias", String.valueOf(DIAS_INTENTOS),
              "antesDe", hasta.toString()));
    }
    return borrados;
  }

  /**
   * Borra las ubicaciones enviadas con una emergencia que ya cumplieron el mismo plazo (F2.4,
   * D204). Son pocas: se borran de una vez. La base vuelve a comprobar cada una (V29). Devuelve
   * cuántas.
   */
  public int borrarUbicacionesDeEmergenciaVencidas(Instant ahora) {
    int dias = diasDeRetencion();
    OffsetDateTime hasta = OffsetDateTime.ofInstant(limite(ahora, dias), ZoneOffset.UTC);
    int borradas =
        jdbc.sql("DELETE FROM emergencia_ubicacion WHERE hora_recepcion < :hasta")
            .param("hasta", hasta)
            .update();
    if (borradas > 0) {
      bitacora.delSistema(
          "UBICACIONES_DE_EMERGENCIA_BORRADAS_POR_RETENCION",
          Map.of(
              "ubicaciones", String.valueOf(borradas),
              "dias", String.valueOf(dias),
              "recibidasAntesDe", hasta.toString()));
    }
    return borradas;
  }
}
