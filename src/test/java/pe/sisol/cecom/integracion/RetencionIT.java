package pe.sisol.cecom.integracion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import pe.sisol.cecom.retencion.ServicioRetencion;

/**
 * Borrado de las ubicaciones con más de 90 días (regla 8, D24, hallazgo 49), con el sistema
 * completo y un PostgreSQL REAL: lo vencido se borra, lo demás no; lo que apuntaba a la lectura se
 * conserva sin el enlace; nadie puede bajar el plazo de 90 días.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class RetencionIT extends ConBaseDeDatos {

  @Autowired JdbcClient jdbc;
  @Autowired ServicioRetencion retencion;

  long agente(String dni) {
    return jdbc.sql(
            "INSERT INTO agente (dni, nombres, apellidos, zona_id)"
                + " VALUES (:d, 'Agente', 'Retención', 1) RETURNING id")
        .param("d", dni)
        .query(Long.class)
        .single();
  }

  /** Una lectura recibida hace tantos días (como la habría guardado el servidor entonces). */
  long lectura(long agenteId, int diasAtras) {
    return jdbc.sql(
            """
            INSERT INTO lectura_ubicacion (uuid, agente_id, latitud, longitud, precision_m,
                   hora_celular, hora_recepcion, origen)
            VALUES (:u, :a, -12.05, -77.03, 8, now() - make_interval(days => :d),
                    now() - make_interval(days => :d), 'SIMULADOR')
            RETURNING id
            """)
        .param("u", UUID.randomUUID())
        .param("a", agenteId)
        .param("d", diasAtras)
        .query(Long.class)
        .single();
  }

  boolean existe(long lecturaId) {
    return jdbc.sql("SELECT count(*) FROM lectura_ubicacion WHERE id = :i")
            .param("i", lecturaId)
            .query(Integer.class)
            .single()
        == 1;
  }

  int anotaciones() {
    return jdbc.sql(
            "SELECT count(*) FROM bitacora WHERE accion = 'UBICACIONES_BORRADAS_POR_RETENCION'")
        .query(Integer.class)
        .single();
  }

  @Test
  @DisplayName("Ubicaciones de más de 90 días: se borran solas y se conserva lo que las usaba")
  void borradoPorRetencion() {
    long ag = agente("49100001");
    long vieja = lectura(ag, 100);
    long casi = lectura(ag, 89);
    long reciente = lectura(ag, 0);
    // Un aviso del agente y su estado vivo apuntan a la lectura vieja.
    long aviso =
        jdbc.sql(
                "INSERT INTO novedad (uuid, agente_id, tipo, texto, lectura_id, hora_celular)"
                    + " VALUES (:u, :a, 'EMERGENCIA', 'Prueba de retención', :l, now())"
                    + " RETURNING id")
            .param("u", UUID.randomUUID())
            .param("a", ag)
            .param("l", vieja)
            .query(Long.class)
            .single();
    jdbc.sql(
            "INSERT INTO estado_agente_actual (agente_id, ultima_lectura_id, hora_ultima_lectura)"
                + " VALUES (:a, :l, now() - interval '100 days')")
        .param("a", ag)
        .param("l", vieja)
        .update();
    int antes = anotaciones();

    // Nadie borra a mano una lectura reciente (la base lo impide).
    assertThatThrownBy(
            () ->
                jdbc.sql("DELETE FROM lectura_ubicacion WHERE id = :i")
                    .param("i", reciente)
                    .update())
        .hasStackTraceContaining("RETENCION_VIGENTE");

    ServicioRetencion.Resultado r = retencion.borrarVencidas(Instant.now());
    assertThat(r.dias()).isEqualTo(90);
    assertThat(r.borradas()).isGreaterThanOrEqualTo(1);
    assertThat(r.quedanPendientes()).isFalse();
    assertThat(existe(vieja)).as("la de 100 días se borra").isFalse();
    assertThat(existe(casi)).as("la de 89 días se queda").isTrue();
    assertThat(existe(reciente)).as("la de hoy se queda").isTrue();

    // El aviso sigue, con su texto; solo pierde el enlace a la lectura.
    assertThat(
            jdbc.sql(
                    "SELECT texto || '/' || coalesce(lectura_id::text, 'sin') FROM novedad"
                        + " WHERE id = :i")
                .param("i", aviso)
                .query(String.class)
                .single())
        .isEqualTo("Prueba de retención/sin");
    assertThat(
            jdbc.sql("SELECT ultima_lectura_id FROM estado_agente_actual WHERE agente_id = :a")
                .param("a", ag)
                .query(Long.class)
                .optional())
        .isEmpty();

    // Una sola anotación en la bitácora, sin nombres ni coordenadas.
    assertThat(anotaciones()).isEqualTo(antes + 1);
    String detalle =
        jdbc.sql(
                "SELECT detalle::text FROM bitacora"
                    + " WHERE accion = 'UBICACIONES_BORRADAS_POR_RETENCION' ORDER BY id DESC LIMIT 1")
            .query(String.class)
            .single();
    assertThat(detalle).contains("\"dias\"").contains("\"lecturas\"");
    assertThat(detalle).doesNotContain("-12.05").doesNotContain("Retención");

    // Otra pasada sin nada vencido: no borra ni anota.
    assertThat(retencion.borrarVencidas(Instant.now()).borradas()).isZero();
    assertThat(anotaciones()).isEqualTo(antes + 1);
  }

  @Test
  @DisplayName("El plazo de 90 días no se puede bajar; sí alargar")
  void plazoMinimo() {
    // La aplicación no puede bajar el valor de la configuración (V24).
    assertThatThrownBy(
            () ->
                jdbc.sql(
                        "UPDATE configuracion SET valor = '30'"
                            + " WHERE clave = 'datos.retencion_ubicacion_dias'")
                    .update())
        .hasStackTraceContaining("CONFIG_INVALIDA");
    assertThat(retencion.diasDeRetencion()).isEqualTo(90);

    // Con 120 días, una lectura de 100 días ya no se borra (ni la tarea ni a mano).
    long ag = agente("49100002");
    long cien = lectura(ag, 100);
    jdbc.sql(
            "UPDATE configuracion SET valor = '120'"
                + " WHERE clave = 'datos.retencion_ubicacion_dias'")
        .update();
    try {
      assertThat(retencion.diasDeRetencion()).isEqualTo(120);
      retencion.borrarVencidas(Instant.now());
      assertThat(existe(cien)).isTrue();
      assertThatThrownBy(
              () ->
                  jdbc.sql("DELETE FROM lectura_ubicacion WHERE id = :i").param("i", cien).update())
          .hasStackTraceContaining("RETENCION_VIGENTE");
    } finally {
      jdbc.sql(
              "UPDATE configuracion SET valor = '90'"
                  + " WHERE clave = 'datos.retencion_ubicacion_dias'")
          .update();
    }
    retencion.borrarVencidas(Instant.now());
    assertThat(existe(cien)).as("vuelta a 90: ya venció").isFalse();
  }

  long intento(String ip, int diasAtras) {
    return jdbc.sql(
            "INSERT INTO app_intento (ip, resultado, hora) VALUES (CAST(:ip AS inet), 'FALLO',"
                + " now() - make_interval(days => :d)) RETURNING id")
        .param("ip", ip)
        .param("d", diasAtras)
        .query(Long.class)
        .single();
  }

  boolean intentoExiste(long id) {
    return jdbc.sql("SELECT count(*) FROM app_intento WHERE id = :i")
            .param("i", id)
            .query(Integer.class)
            .single()
        == 1;
  }

  @Test
  @DisplayName(
      "Hallazgo 124: los intentos de activación de la app (con la IP) se borran a los 90 días; los recientes se quedan")
  void intentosDeActivacion() {
    long viejo = intento("10.124.0.1", 100);
    long reciente = intento("10.124.0.2", 5);
    int borrados = retencion.borrarIntentosDeActivacionVencidos(Instant.now());
    assertThat(borrados).isGreaterThanOrEqualTo(1);
    assertThat(intentoExiste(viejo)).isFalse();
    assertThat(intentoExiste(reciente)).isTrue();
    // La base no deja borrar uno reciente, aunque se lo pida directamente (V30).
    assertThatThrownBy(
            () ->
                jdbc.sql("DELETE FROM app_intento WHERE id = :i").param("i", reciente).update())
        .hasMessageContaining("RETENCION_VIGENTE");
  }
}
