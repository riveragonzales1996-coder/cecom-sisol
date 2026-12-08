package pe.sisol.cecom.integracion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.sql.Types;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Fase F1.8 (cuarta parte): parte diario, con el sistema completo y un PostgreSQL REAL. Usa un día
 * pasado que ninguna otra prueba toca (15/03/2021) y datos puestos directamente en la base.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ParteIT extends ConBaseDeDatos {

  static final String CLAVE = "Clave-De-Prueba-88";
  static final AtomicInteger SERIE = new AtomicInteger(1200);
  @Autowired MockMvc mvc;
  @Autowired JdbcClient jdbc;
  @Autowired PasswordEncoder codificador;

  Cookie sesion(String rol, String zona) throws Exception {
    String usuario = rol.toLowerCase(Locale.ROOT) + ".p" + SERIE.incrementAndGet();
    jdbc.sql(
            "INSERT INTO usuario (usuario, nombre, rol_id, zona_id, hash_clave, debe_cambiar_clave)"
                + " VALUES (:u, 'Persona de Prueba', (SELECT id FROM rol WHERE codigo = :r),"
                + " (SELECT id FROM zona WHERE codigo = :z), :h, false)")
        .param("u", usuario)
        .param("r", rol)
        .param("z", zona, Types.VARCHAR)
        .param("h", codificador.encode(CLAVE))
        .update();
    String ip = "10.19." + (SERIE.incrementAndGet() % 250) + "." + (SERIE.incrementAndGet() % 250);
    MvcResult r =
        mvc.perform(
                post("/api/v1/sesion/ingresar")
                    .with(csrf())
                    .with(
                        pedido -> {
                          pedido.setRemoteAddr(ip);
                          return pedido;
                        })
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"usuario\":\"" + usuario + "\",\"clave\":\"" + CLAVE + "\"}"))
            .andReturn();
    assertThat(r.getResponse().getStatus()).as("ingreso de " + usuario).isEqualTo(200);
    for (Cookie c : r.getResponse().getCookies()) {
      if (!c.getName().contains("XSRF")) {
        return c;
      }
    }
    throw new AssertionError("Sin cookie de sesión");
  }

  record Respuesta(int estado, String cuerpo) {
    <T> T json(String ruta) {
      return JsonPath.read(cuerpo, ruta);
    }
  }

  Respuesta enviar(Cookie c, String ruta, String json) throws Exception {
    MvcResult r =
        mvc.perform(
                post(ruta)
                    .cookie(c)
                    .with(csrf())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json))
            .andReturn();
    return new Respuesta(
        r.getResponse().getStatus(), r.getResponse().getContentAsString(StandardCharsets.UTF_8));
  }

  Respuesta leer(Cookie c, String ruta) throws Exception {
    MvcResult r = mvc.perform(get(ruta).cookie(c)).andReturn();
    return new Respuesta(
        r.getResponse().getStatus(), r.getResponse().getContentAsString(StandardCharsets.UTF_8));
  }

  @Test
  @DisplayName(
      "Parte diario: lo ven administrador, operador y supervisor; cuenta relevos, reportes,"
          + " alarmas y emergencias del día; no lleva DNI ni ubicaciones")
  void parteDiario() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    Cookie supervisor = sesion("SUPERVISOR", "ESTE");
    String dia = "2021-03-15";
    long usuario =
        jdbc.sql("SELECT min(id) FROM usuario WHERE rol_id = 1 AND estado = 'ACTIVO'")
            .query(Long.class)
            .single();
    long[] agentes = new long[3];
    for (int i = 0; i < 3; i++) {
      agentes[i] =
          jdbc.sql(
                  "INSERT INTO agente (dni, nombres, apellidos, zona_id, tipo) VALUES (:d,"
                      + " 'De Prueba', :a, 1, 'DESCANSERO') RETURNING id")
              .param("d", "4897000" + (i + 1))
              .param("a", "Parte " + (i + 1))
              .query(Long.class)
              .single();
      jdbc.sql(
              """
              INSERT INTO asignacion (agente_id, tipo, sede_id, zona_id, fecha_operativa, turno,
                                      inicio, fin, creado_por)
              SELECT :a, 'TITULAR', s.id, s.zona_id, CAST(:f AS date), 'DIURNO',
                     (CAST(:f AS date) + time '07:00') AT TIME ZONE 'America/Lima',
                     (CAST(:f AS date) + time '19:00') AT TIME ZONE 'America/Lima', :u
                FROM sede s WHERE s.codigo = 'S27'
              """)
          .param("a", agentes[i])
          .param("f", dia)
          .param("u", usuario)
          .update();
      jdbc.sql(
              """
              INSERT INTO relevo (asignacion_id, sede_id, fecha_operativa, turno)
              SELECT x.id, x.sede_id, x.fecha_operativa, x.turno FROM asignacion x
               WHERE x.agente_id = :a AND x.fecha_operativa = CAST(:f AS date)
              """)
          .param("a", agentes[i])
          .param("f", dia)
          .update();
    }
    // Un cuarto puesto que después se quitó de la programación: no debe contarse.
    long quitado =
        jdbc.sql(
                "INSERT INTO agente (dni, nombres, apellidos, zona_id, tipo) VALUES ('48970009',"
                    + " 'De Prueba', 'Parte Quitado', 1, 'DESCANSERO') RETURNING id")
            .query(Long.class)
            .single();
    jdbc.sql(
            """
            INSERT INTO asignacion (agente_id, tipo, sede_id, zona_id, fecha_operativa, turno,
                                    inicio, fin, creado_por)
            SELECT :a, 'TITULAR', s.id, s.zona_id, CAST(:f AS date), 'DIURNO',
                   (CAST(:f AS date) + time '07:00') AT TIME ZONE 'America/Lima',
                   (CAST(:f AS date) + time '19:00') AT TIME ZONE 'America/Lima', :u
              FROM sede s WHERE s.codigo = 'S27'
            """)
        .param("a", quitado)
        .param("f", dia)
        .param("u", usuario)
        .update();
    jdbc.sql(
            """
            INSERT INTO relevo (asignacion_id, sede_id, fecha_operativa, turno)
            SELECT x.id, x.sede_id, x.fecha_operativa, x.turno FROM asignacion x
             WHERE x.agente_id = :a AND x.fecha_operativa = CAST(:f AS date)
            """)
        .param("a", quitado)
        .param("f", dia)
        .update();
    jdbc.sql("UPDATE asignacion SET estado = 'CANCELADA' WHERE agente_id = :a")
        .param("a", quitado)
        .update();
    // Dos relevos validados; el tercero queda sin relevo.
    jdbc.sql(
            """
            UPDATE relevo SET estado = 'VALIDADO', validado_por = :u,
                   validado_en = (CAST(:f AS date) + time '07:03') AT TIME ZONE 'America/Lima'
             WHERE fecha_operativa = CAST(:f AS date)
               AND asignacion_id IN (SELECT id FROM asignacion WHERE agente_id IN (:a, :b))
            """)
        .param("u", usuario)
        .param("f", dia)
        .param("a", agentes[0])
        .param("b", agentes[1])
        .update();
    // Un reporte aceptado, una alarma por reporte omitido y una emergencia ese día.
    jdbc.sql(
            """
            INSERT INTO pulso (uuid, agente_id, sede_id, fecha_operativa, turno, ronda,
                               hora_celular, aceptado, origen)
            SELECT gen_random_uuid(), :a, s.id, CAST(:f AS date), 'DIURNO', '10:00', now(), true,
                   'SIMULADOR' FROM sede s WHERE s.codigo = 'S27'
            """)
        .param("a", agentes[0])
        .param("f", dia)
        .update();
    jdbc.sql(
            """
            INSERT INTO alerta (tipo, clave_unica, sede_id, agente_id, fecha_operativa, turno,
                                ronda, inicio)
            SELECT 'PULSO_OMITIDO', 'PRUEBA:parte:omitido', s.id, :a, CAST(:f AS date), 'DIURNO',
                   '10:00', (CAST(:f AS date) + time '10:10') AT TIME ZONE 'America/Lima'
              FROM sede s WHERE s.codigo = 'S27'
            """)
        .param("a", agentes[1])
        .param("f", dia)
        .update();
    jdbc.sql(
            """
            INSERT INTO alerta (tipo, clave_unica, sede_id, zona_id, agente_id, inicio, detalle)
            SELECT 'EMERGENCIA', 'PRUEBA:parte:emergencia', s.id, s.zona_id, :a,
                   (CAST(:f AS date) + time '15:20') AT TIME ZONE 'America/Lima',
                   'Intento de robo en la puerta'
              FROM sede s WHERE s.codigo = 'S27'
            """)
        .param("a", agentes[0])
        .param("f", dia)
        .update();

    // Una fecha mal escrita no vale; quien no tiene permiso no lo ve.
    assertThat(leer(admin, "/api/v1/parte?fecha=ayer").estado()).isEqualTo(400);
    assertThat(leer(sesion("PANTALLA", null), "/api/v1/parte").estado()).isEqualTo(403);
    assertThat(mvc.perform(get("/api/v1/parte")).andReturn().getResponse().getStatus())
        .isEqualTo(401);
    // El parte de hoy se arma sin error para los tres roles.
    for (Cookie c : List.of(admin, operador, supervisor)) {
      Respuesta hoy = leer(c, "/api/v1/parte");
      assertThat(hoy.estado()).as(hoy.cuerpo()).isEqualTo(200);
      assertThat(hoy.<Boolean>json("$.esHoy")).isTrue();
    }

    // El parte del día de la prueba, visto por un supervisor de otra zona (D134).
    Respuesta p = leer(supervisor, "/api/v1/parte?fecha=" + dia);
    assertThat(p.estado()).as(p.cuerpo()).isEqualTo(200);
    assertThat(p.<String>json("$.fecha")).isEqualTo(dia);
    assertThat(p.<Boolean>json("$.esHoy")).isFalse();
    String d = "$.turnos[?(@.turno == 'DIURNO')].";
    assertThat(p.<List<Integer>>json(d + "puestos")).containsExactly(3);
    assertThat(p.<List<Integer>>json(d + "validados")).containsExactly(2);
    assertThat(p.<List<Integer>>json(d + "pendientes")).containsExactly(1);
    assertThat(p.<List<Integer>>json(d + "cubiertos")).containsExactly(0);
    assertThat(p.<List<Integer>>json(d + "reportesAceptados")).containsExactly(1);
    assertThat(p.<List<Integer>>json(d + "alarmasReporte")).containsExactly(1);
    assertThat(p.<List<Integer>>json(d + "alarmasReporteAtendidas")).containsExactly(0);
    assertThat(p.<List<Integer>>json("$.turnos[?(@.turno == 'NOCTURNO')].puestos"))
        .containsExactly(0);
    List<String> sinRelevo = p.json("$.sinRelevo[*].agente");
    assertThat(sinRelevo).containsExactly("Parte 3, De Prueba");
    List<String> emergencias = p.json("$.emergencias[*].detalle");
    assertThat(emergencias).hasSize(1);
    assertThat(emergencias.get(0)).contains("Intento de robo", "SIN ATENDER");
    List<String> horas = p.json("$.emergencias[*].hora");
    assertThat(horas).containsExactly("15:20");
    // Sin datos que no hacen falta en un parte.
    assertThat(p.cuerpo()).doesNotContain("4897000", "\"dni\"", "latitud", "celular");
  }
}
