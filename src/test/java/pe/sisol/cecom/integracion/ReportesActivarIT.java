package pe.sisol.cecom.integracion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.dominio.Turnos;
import pe.sisol.cecom.reportes.ServicioReportes;

/**
 * D243: los reportes de ronda se activan o desactivan en todo el sistema (solo el administrador).
 * La hora se fija en cada llamada: el turno de la prueba es el de día del 14/04/2025, que ninguna
 * otra prueba usa (ya pasado, para poder dar de baja al agente de prueba al final). Al final el
 * interruptor vuelve a como estaba, para no tocar otras pruebas.
 */
@SpringBootTest
@ActiveProfiles("test")
class ReportesActivarIT extends ConBaseDeDatos {

  static final LocalDate DIA = LocalDate.of(2025, 4, 14);

  @Autowired JdbcClient jdbc;
  @Autowired ServicioReportes reportes;

  static Instant a(String hora) {
    return DIA.atTime(LocalTime.parse(hora)).atZone(Turnos.LIMA).toInstant();
  }

  static OffsetDateTime utc(Instant i) {
    return OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
  }

  long admin() {
    return jdbc.sql("SELECT min(id) FROM usuario WHERE rol_id = 1 AND estado = 'ACTIVO'")
        .query(Long.class)
        .single();
  }

  /** Un agente ficticio con turno de día el DIA, en servicio desde las 07:05. */
  long agenteEnServicio() {
    long id =
        jdbc.sql(
                "INSERT INTO agente (dni, nombres, apellidos, zona_id, tipo) VALUES ('47950001',"
                    + " 'De Prueba', 'Interruptor', 1, 'DESCANSERO') RETURNING id")
            .query(Long.class)
            .single();
    jdbc.sql(
            """
            INSERT INTO asignacion (agente_id, tipo, sede_id, zona_id, fecha_operativa, turno,
                                    inicio, fin, creado_por)
            SELECT :a, 'TITULAR', s.id, s.zona_id, :f, 'DIURNO', :ini, :fin, :u
              FROM sede s WHERE s.codigo = 'S27'
            """)
        .param("a", id)
        .param("f", DIA)
        .param("ini", utc(a("07:00")))
        .param("fin", utc(a("19:00")))
        .param("u", admin())
        .update();
    jdbc.sql(
            """
            INSERT INTO relevo (asignacion_id, sede_id, fecha_operativa, turno)
            SELECT x.id, x.sede_id, x.fecha_operativa, x.turno FROM asignacion x
             WHERE x.agente_id = :a AND x.fecha_operativa = :f
            """)
        .param("a", id)
        .param("f", DIA)
        .update();
    jdbc.sql(
            """
            UPDATE relevo SET estado = 'VALIDADO', validado_por = :u, validado_en = :h,
                   version = version + 1
             WHERE asignacion_id = (SELECT id FROM asignacion WHERE agente_id = :a
                                       AND fecha_operativa = :f)
               AND estado = 'PENDIENTE'
            """)
        .param("u", admin())
        .param("h", utc(a("07:05")))
        .param("a", id)
        .param("f", DIA)
        .update();
    return id;
  }

  int alarmas(long agenteId) {
    return jdbc.sql(
            "SELECT count(*) FROM alerta WHERE tipo = 'PULSO_OMITIDO' AND agente_id = :a"
                + " AND fecha_operativa = :f")
        .param("a", agenteId)
        .param("f", DIA)
        .query(Integer.class)
        .single();
  }

  @Test
  @DisplayName(
      "Desactivados: sin rondas en el celular ni alarmas; activados de nuevo: solo cuentan las"
          + " rondas que empiezan después; solo el administrador; queda en la bitácora")
  void activarYDesactivar() {
    UsuarioActual adm =
        new UsuarioActual(
            admin(),
            "admin.prueba",
            "Admin",
            "ADMIN",
            null,
            null,
            false,
            Set.of("CONFIG_EDITAR", "PULSO_VER", "ALERTA_SILENCIAR"));
    UsuarioActual operador =
        new UsuarioActual(admin(), "op", "Op", "OPERADOR", null, null, false, Set.of("PULSO_VER"));
    long agente = agenteEnServicio();
    try {
      assertThatThrownBy(() -> reportes.activar(operador, false, a("09:00")))
          .isInstanceOf(ErrorDeNegocio.class);
      assertThatThrownBy(() -> reportes.activar(adm, true, a("09:00")))
          .isInstanceOf(ErrorDeNegocio.class)
          .hasMessageContaining("ya están activados");

      // 09:00: se desactivan. Rondas de día cada 180 min: 10:00, 13:00 y 16:00.
      assertThat(reportes.activar(adm, false, a("09:00"))).contains("desactivados");
      assertThat(reportes.panel(adm, a("10:05")).activos()).isFalse();
      assertThat(reportes.panel(adm, a("10:05")).proxima()).isNull();
      ServicioReportes.RondasDelAgente r = reportes.rondasDe(agente, a("10:05")).orElseThrow();
      assertThat(r.abierta()).isNull();
      assertThat(r.proximas()).as("el celular deja de sonar").isEmpty();
      assertThatThrownBy(
              () ->
                  reportes.registrar(
                      agente, UUID.randomUUID(), a("10:05"), "SIMULADOR", a("10:05")))
          .isInstanceOf(ErrorDeNegocio.class)
          .hasMessageContaining("desactivados");
      assertThat(reportes.revisarOmitidos(a("10:15"))).isZero();
      assertThat(alarmas(agente)).isZero();

      // 12:30: se activan de nuevo. La ronda de las 10:00 no cuenta; la de las 13:00, sí.
      assertThat(reportes.activar(adm, true, a("12:30"))).contains("12:30");
      assertThat(reportes.revisarOmitidos(a("12:31"))).isZero();
      assertThat(reportes.rondasDe(agente, a("12:31")).orElseThrow().proximas())
          .containsExactly(a("13:00"), a("16:00"));
      ServicioReportes.Panel p = reportes.panel(adm, a("12:31"));
      assertThat(p.activos()).isTrue();
      assertThat(p.activosDesde()).isEqualTo("12:30");
      assertThat(p.proxima()).isEqualTo("13:00");
      assertThat(reportes.revisarOmitidos(a("13:10"))).isEqualTo(1);
      assertThat(alarmas(agente)).isEqualTo(1);

      assertThat(
              jdbc.sql(
                      "SELECT count(*) FROM bitacora WHERE accion IN ('REPORTES_ACTIVADOS',"
                          + " 'REPORTES_DESACTIVADOS')")
                  .query(Integer.class)
                  .single())
          .isGreaterThanOrEqualTo(2);
    } finally {
      // Como al instalar: activados desde siempre (no toca las rondas de otras pruebas).
      jdbc.sql(
              "UPDATE configuracion SET valor = '1', actualizado_en = TIMESTAMPTZ '2024-01-01"
                  + " 00:00:00-05' WHERE clave = 'reporte.activo'")
          .update();
      jdbc.sql(
              "UPDATE agente SET activo = false, baja_por = :u, baja_motivo = 'Fin de la prueba"
                  + " automática' WHERE id = :a AND activo")
          .param("u", admin())
          .param("a", agente)
          .update();
    }
  }
}
