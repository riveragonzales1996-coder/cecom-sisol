package pe.sisol.cecom.integracion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.configuracion.ServicioHorarios;
import pe.sisol.cecom.dominio.Turnos;

/** D219: el horario de los turnos se cambia desde mañana; lo de hoy y lo pasado no cambia. */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class HorarioTurnosIT extends ConBaseDeDatos {

  @Autowired JdbcClient jdbc;
  @Autowired ServicioHorarios horarios;
  @Autowired Turnos turnos;

  UsuarioActual admin() {
    long id =
        jdbc.sql("SELECT id FROM usuario WHERE usuario = :u")
            .param("u", ADMIN_INICIAL)
            .query(Long.class)
            .single();
    return new UsuarioActual(
        id, ADMIN_INICIAL, "Admin", "ADMIN", null, null, false, Set.of("CONFIG_EDITAR"));
  }

  @Test
  @DisplayName(
      "Horario nuevo desde una fecha futura: cambia ese día en adelante, no hoy; con límites y"
          + " solo el administrador")
  void horarioDesdeUnaFechaFutura() {
    LocalDate hoy = LocalDate.now(ZoneId.of("America/Lima"));
    LocalDate lejos = hoy.plusDays(360);
    UsuarioActual admin = admin();
    UsuarioActual operador =
        new UsuarioActual(admin.id(), "op", "Op", "OPERADOR", null, null, false, Set.of());
    String motivo = "Pedido de SISOL: el turno empieza más temprano";

    assertThatThrownBy(
            () ->
                horarios.cambiar(
                    operador,
                    new ServicioHorarios.Cambio(lejos.toString(), "06:00", "18:00", motivo)))
        .isInstanceOf(ErrorDeNegocio.class);
    for (String[] malo :
        new String[][] {
          {hoy.toString(), "06:00", "18:00"}, // hoy no se cambia
          {lejos.toString(), "06:10", "18:00"}, // de 15 en 15 minutos
          {lejos.toString(), "18:00", "06:00"}, // el día antes que la noche
          {lejos.toString(), "06:00", "23:00"}, // la noche duraría 7 horas
        }) {
      assertThatThrownBy(
              () ->
                  horarios.cambiar(
                      admin, new ServicioHorarios.Cambio(malo[0], malo[1], malo[2], motivo)))
          .as(String.join(" ", malo))
          .isInstanceOf(ErrorDeNegocio.class);
    }

    String r =
        horarios.cambiar(
            admin, new ServicioHorarios.Cambio(lejos.toString(), "06:00", "18:00", motivo));
    assertThat(r).contains("06:00").contains("18:00");
    assertThat(turnos.horario(lejos).inicioDiurno()).isEqualTo(LocalTime.of(6, 0));
    assertThat(turnos.horario(lejos.minusDays(1)).inicioDiurno()).isEqualTo(LocalTime.of(7, 0));
    assertThat(turnos.horario(hoy).inicioNocturno()).isEqualTo(LocalTime.of(19, 0));
    // Se puede corregir antes de que empiece.
    horarios.cambiar(
        admin, new ServicioHorarios.Cambio(lejos.toString(), "06:30", "18:30", motivo));
    assertThat(turnos.horario(lejos).inicioNocturno()).isEqualTo(LocalTime.of(18, 30));
    assertThat(
            jdbc.sql("SELECT count(*) FROM bitacora WHERE accion = 'HORARIO_TURNOS_CAMBIADO'")
                .query(Integer.class)
                .single())
        .isGreaterThanOrEqualTo(2);
    // El día siguiente vuelve al horario de siempre: las otras pruebas usan fechas más lejanas.
    horarios.cambiar(
        admin,
        new ServicioHorarios.Cambio(lejos.plusDays(1).toString(), "07:00", "19:00", motivo));
    assertThat(turnos.horario(lejos.plusYears(5)).inicioDiurno()).isEqualTo(LocalTime.of(7, 0));
    // La base no deja tocar el horario vigente ni borrar uno.
    assertThatThrownBy(
            () ->
                jdbc.sql(
                        "UPDATE horario_turno SET inicio_diurno = '08:00'"
                            + " WHERE vigente_desde = DATE '2000-01-01'")
                    .update())
        .hasMessageContaining("HORARIO_INMUTABLE");
    assertThatThrownBy(() -> jdbc.sql("DELETE FROM horario_turno").update())
        .as("la aplicación no puede borrar horarios")
        .isNotNull();
  }
}
