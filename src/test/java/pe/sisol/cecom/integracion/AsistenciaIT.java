package pe.sisol.cecom.integracion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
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
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.asistencia.ServicioAsistencia;
import pe.sisol.cecom.dominio.Turnos;

/**
 * Fase F1.7 (segunda parte): confirmación de asistencia y sus alertas, con el sistema completo y un
 * PostgreSQL REAL. La hora se fija en cada llamada: el turno que se confirma es el de noche del
 * 07/04/2031 (empieza a las 19:00), que ninguna otra prueba usa.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AsistenciaIT extends ConBaseDeDatos {

  static final String CLAVE = "Clave-De-Prueba-88";
  static final AtomicInteger SERIE = new AtomicInteger(800);
  static final LocalDate DIA = LocalDate.of(2031, 4, 7);

  @Autowired MockMvc mvc;
  @Autowired JdbcClient jdbc;
  @Autowired PasswordEncoder codificador;
  @Autowired ServicioAsistencia asistencia;

  static Instant a(String hora) {
    return DIA.atTime(LocalTime.parse(hora)).atZone(Turnos.LIMA).toInstant();
  }

  static OffsetDateTime utc(Instant i) {
    return OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
  }

  Cookie sesion(String rol, String zona) throws Exception {
    String usuario = rol.toLowerCase(Locale.ROOT) + ".a" + SERIE.incrementAndGet();
    jdbc.sql(
            "INSERT INTO usuario (usuario, nombre, rol_id, zona_id, hash_clave, debe_cambiar_clave)"
                + " VALUES (:u, 'Persona de Prueba', (SELECT id FROM rol WHERE codigo = :r),"
                + " (SELECT id FROM zona WHERE codigo = :z), :h, false)")
        .param("u", usuario)
        .param("r", rol)
        .param("z", zona, Types.VARCHAR)
        .param("h", codificador.encode(CLAVE))
        .update();
    String ip = "10.11." + (SERIE.incrementAndGet() % 250) + "." + (SERIE.incrementAndGet() % 250);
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

  long admin() {
    return jdbc.sql("SELECT min(id) FROM usuario WHERE rol_id = 1 AND estado = 'ACTIVO'")
        .query(Long.class)
        .single();
  }

  short zona(String codigo) {
    return jdbc.sql("SELECT id FROM zona WHERE codigo = :c")
        .param("c", codigo)
        .query(Short.class)
        .single();
  }

  /** Un agente ficticio programado la noche del DIA en esa sede (o como retén de la zona). */
  long agente(String dni, String apellido, String sede, String zonaReten) {
    long id =
        jdbc.sql("SELECT id FROM agente WHERE dni = :d")
            .param("d", dni)
            .query(Long.class)
            .optional()
            .orElseGet(
                () ->
                    jdbc.sql(
                            "INSERT INTO agente (dni, nombres, apellidos, zona_id, tipo) VALUES"
                                + " (:d, 'De Prueba', :a, 1, 'DESCANSERO') RETURNING id")
                        .param("d", dni)
                        .param("a", apellido)
                        .query(Long.class)
                        .single());
    if (sede != null) {
      jdbc.sql(
              """
              INSERT INTO asignacion (agente_id, tipo, sede_id, zona_id, fecha_operativa, turno,
                                      inicio, fin, creado_por)
              SELECT :a, 'TITULAR', s.id, s.zona_id, :f, 'NOCTURNO', :ini, :fin, :u
                FROM sede s WHERE s.codigo = :s
              ON CONFLICT DO NOTHING
              """)
          .param("a", id)
          .param("f", DIA)
          .param("ini", utc(a("19:00")))
          .param("fin", utc(a("19:00").plusSeconds(12 * 3600)))
          .param("u", admin())
          .param("s", sede)
          .update();
    } else {
      jdbc.sql(
              """
              INSERT INTO asignacion (agente_id, tipo, zona_id, fecha_operativa, turno, inicio, fin,
                                      creado_por)
              VALUES (:a, 'RETEN', :z, :f, 'NOCTURNO', :ini, :fin, :u)
              ON CONFLICT DO NOTHING
              """)
          .param("a", id)
          .param("z", zona(zonaReten))
          .param("f", DIA)
          .param("ini", utc(a("19:00")))
          .param("fin", utc(a("19:00").plusSeconds(12 * 3600)))
          .param("u", admin())
          .update();
    }
    return id;
  }

  ServicioAsistencia.Resultado responde(long agenteId, boolean asistira, String motivo, String h) {
    return asistencia.responder(
        agenteId, UUID.randomUUID(), asistira, motivo, a(h), "SIMULADOR", a(h));
  }

  long alerta(String tipo, long agenteId) {
    return jdbc.sql(
            "SELECT id FROM alerta WHERE tipo = :t AND agente_id = :a AND fecha_operativa = :f")
        .param("t", tipo)
        .param("a", agenteId)
        .param("f", DIA)
        .query(Long.class)
        .single();
  }

  int activas() {
    return jdbc.sql(
            "SELECT count(*) FROM alerta WHERE tipo IN ('SIN_CONFIRMAR', 'NO_ASISTIRA')"
                + " AND fecha_operativa = :f AND fin IS NULL")
        .param("f", DIA)
        .query(Integer.class)
        .single();
  }

  UsuarioActual persona(String rol, String zonaCodigo, Set<String> permisos) {
    return new UsuarioActual(
        1L,
        "prueba." + rol,
        "Persona de Prueba",
        rol,
        zonaCodigo == null ? null : zona(zonaCodigo),
        zonaCodigo,
        false,
        permisos);
  }

  @Test
  @DisplayName(
      "Confirmación de asistencia: se abre 2 horas antes; «no iré» avisa de inmediato; a los 50"
          + " minutos salta la alerta de quien no respondió; atienden supervisor (su zona),"
          + " operador y administrador")
  void confirmacionYAlertas() throws Exception {
    sesion("ADMIN", null); // asegura que exista un administrador para «creado por»
    long uno = agente("48900001", "Confirma Uno", "S26", null);
    long dos = agente("48900002", "Confirma Dos", "S26", null);
    long tres = agente("48900003", "Confirma Tres", "S31", null);
    long reten = agente("48900004", "Confirma Reten", null, "SUR");
    long ajeno = agente("48900005", "Confirma Ajeno", "S26", null);
    jdbc.sql(
            "UPDATE asignacion SET estado = 'CANCELADA' WHERE agente_id = :a AND fecha_operativa ="
                + " :f")
        .param("a", ajeno)
        .param("f", DIA)
        .update();
    String norte =
        jdbc.sql(
                "SELECT z.codigo FROM sede s JOIN zona z ON z.id = s.zona_id"
                    + " WHERE s.codigo = 'S26'")
            .query(String.class)
            .single();
    String sur =
        jdbc.sql(
                "SELECT z.codigo FROM sede s JOIN zona z ON z.id = s.zona_id"
                    + " WHERE s.codigo = 'S31'")
            .query(String.class)
            .single();
    assertThat(norte).isEqualTo("NORTE");
    assertThat(sur).isEqualTo("SUR");

    // Antes de las 17:00 todavía no se puede confirmar, y no hay alertas.
    assertThatThrownBy(() -> responde(uno, true, null, "16:30"))
        .isInstanceOf(ErrorDeNegocio.class)
        .hasMessageContaining("17:00");
    assertThat(asistencia.revisar(a("16:30"))).isZero();
    // Quien no está programado (su turno se quitó) no tiene nada que confirmar.
    assertThatThrownBy(() -> responde(ajeno, true, null, "17:05"))
        .isInstanceOf(ErrorDeNegocio.class)
        .hasMessageContaining("no está programado");

    // 17:05: «uno» confirma. Repetirlo no duplica.
    assertThat(responde(uno, true, null, "17:05").mensaje()).contains("confirmada", "19:00");
    assertThat(responde(uno, true, null, "17:06").mensaje()).contains("ya estaba confirmada");
    // 17:10: «dos» avisa que no irá. Sin motivo no vale; con motivo, alerta inmediata.
    assertThatThrownBy(() -> responde(dos, false, " no ", "17:10"))
        .isInstanceOf(ErrorDeNegocio.class)
        .hasMessageContaining("por qué");
    assertThat(responde(dos, false, "Tengo a mi hijo en emergencia", "17:10").mensaje())
        .contains("no asistirá");
    assertThat(activas()).isEqualTo(1);
    assertThat(
            jdbc.sql(
                    "SELECT count(*) || '/' || count(*) FILTER (WHERE asistira) FROM"
                        + " confirmacion_asistencia WHERE fecha_operativa = :f")
                .param("f", DIA)
                .query(String.class)
                .single())
        .isEqualTo("2/1");

    // El revisor: a las 18:09 nada; a las 18:10, la alerta de los dos que no respondieron.
    assertThat(asistencia.revisar(a("18:09"))).isZero();
    assertThat(asistencia.revisar(a("18:10"))).isEqualTo(2);
    assertThat(asistencia.revisar(a("18:11"))).as("no se duplica").isZero();
    assertThat(activas()).isEqualTo(3);

    // El panel a las 18:15, para el operador y para el supervisor de la zona Norte.
    ServicioAsistencia.Panel p =
        asistencia.panel(
            persona("OPERADOR", null, Set.of("PULSO_VER", "ASISTENCIA_ATENDER")), a("18:15"));
    assertThat(p.turno()).isEqualTo("NOCTURNO");
    assertThat(p.fecha()).isEqualTo(DIA.toString());
    assertThat(p.inicio()).isEqualTo("19:00");
    assertThat(p.abreA()).isEqualTo("17:00");
    assertThat(p.alertaA()).isEqualTo("18:10");
    assertThat(p.abierta()).isTrue();
    assertThat(p.resumen().programados()).isEqualTo(4);
    assertThat(p.resumen().confirmaron()).isEqualTo(1);
    assertThat(p.resumen().noIran()).isEqualTo(1);
    assertThat(p.resumen().sinResponder()).isEqualTo(2);
    assertThat(p.resumen().alertasSinAtender()).isEqualTo(3);
    assertThat(p.alertas()).allMatch(ServicioAsistencia.Alerta::puedoAtender);
    assertThat(p.alertas())
        .filteredOn(x -> "NO_ASISTIRA".equals(x.tipo()))
        .extracting(ServicioAsistencia.Alerta::detalle)
        .containsExactly("Tengo a mi hijo en emergencia");
    assertThat(p.alertas())
        .filteredOn(x -> x.agente().startsWith("Confirma Reten"))
        .extracting(ServicioAsistencia.Alerta::puesto)
        .containsExactly("Retén");
    assertThat(p.grupos()).hasSize(3);
    ServicioAsistencia.Panel delNorte =
        asistencia.panel(
            persona("SUPERVISOR", "NORTE", Set.of("PULSO_VER", "ASISTENCIA_ATENDER")), a("18:15"));
    assertThat(delNorte.alertas()).hasSize(3);
    assertThat(delNorte.alertas())
        .filteredOn(ServicioAsistencia.Alerta::puedoAtender)
        .extracting(ServicioAsistencia.Alerta::agente)
        .as("el supervisor ve todas y atiende las de cualquier zona (D149)")
        .hasSize(3);
    assertThatThrownBy(
            () -> asistencia.panel(persona("PANTALLA", null, Set.of("TV_VER")), a("18:15")))
        .isInstanceOf(ErrorDeNegocio.class);

    // 18:20: «tres» confirma tarde: su alerta se cierra sola.
    assertThat(responde(tres, true, null, "18:20").registrado()).isTrue();
    assertThat(activas()).isEqualTo(2);
    // «dos» cambia de opinión dos veces: vale la última respuesta y la alerta vuelve a abrirse.
    responde(dos, true, null, "18:25");
    assertThat(activas()).isEqualTo(1);
    responde(dos, false, "Sigo en la clínica, no llego", "18:30");
    assertThat(activas()).isEqualTo(2);
    assertThat(
            jdbc.sql("SELECT detalle FROM alerta WHERE id = :id")
                .param("id", alerta("NO_ASISTIRA", dos))
                .query(String.class)
                .single())
        .isEqualTo("Sigo en la clínica, no llego");

    // Atender (por la consola).
    Cookie operador = sesion("OPERADOR", null);
    Cookie supNorte = sesion("SUPERVISOR", "NORTE");
    String deDos = "/api/v1/asistencia/alertas/" + alerta("NO_ASISTIRA", dos) + "/atender";
    String delReten = "/api/v1/asistencia/alertas/" + alerta("SIN_CONFIRMAR", reten) + "/atender";
    String nota = "{\"nota\":\"Se pidió un retén para cubrir el puesto\"}";
    assertThat(enviar(sesion("PANTALLA", null), deDos, nota).estado()).isEqualTo(403);
    assertThat(enviar(supNorte, deDos, "{\"nota\":\"ok\"}").estado()).isEqualTo(400);
    Respuesta r = enviar(supNorte, deDos, nota);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(enviar(operador, deDos, nota).estado()).as("ya atendida").isEqualTo(409);
    // El supervisor del Norte también atiende la de un retén de la zona Sur (D149).
    r = enviar(supNorte, delReten, nota);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(enviar(operador, delReten, nota).estado()).as("ya atendida").isEqualTo(409);
    assertThat(
            enviar(
                    operador,
                    "/api/v1/asistencia/alertas/" + alerta("SIN_CONFIRMAR", tres) + "/atender",
                    nota)
                .estado())
        .as("el agente ya respondió")
        .isEqualTo(409);
    assertThat(enviar(operador, "/api/v1/asistencia/alertas/999999999/atender", nota).estado())
        .isEqualTo(404);
    assertThat(activas()).isZero();
    assertThat(
            jdbc.sql("SELECT count(*) FROM bitacora WHERE accion = 'ALERTA_ASISTENCIA_ATENDIDA'")
                .query(Integer.class)
                .single())
        .isEqualTo(2);
    // Una respuesta no se cambia ni se borra en la base.
    assertThatThrownBy(
            () -> jdbc.sql("UPDATE confirmacion_asistencia SET asistira = true").update())
        .isInstanceOf(Exception.class);

    // Cuando el turno empieza, sus alertas dejan de estar activas.
    responde(dos, true, null, "18:40");
    responde(dos, false, "Confirmo que no llego", "18:50");
    assertThat(activas()).as("la atendida no se reabre").isZero();
    assertThat(asistencia.revisar(a("19:05"))).isZero();
    assertThat(activas()).isZero();
  }

  @Test
  @DisplayName(
      "La pantalla de asistencia: la ven administrador, operador y supervisor; solo el"
          + " administrador cambia los tiempos, dentro de los límites")
  void pantallaYConfiguracion() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    Cookie supervisor = sesion("SUPERVISOR", "SUR");
    for (Cookie c : List.of(admin, operador, supervisor)) {
      Respuesta p = leer(c, "/api/v1/asistencia");
      assertThat(p.estado()).as(p.cuerpo()).isEqualTo(200);
      assertThat(p.cuerpo()).doesNotContain("\"dni\"", "latitud", "celular");
      assertThat(leer(c, "/api/v1/reportes/alarmas/cuenta").estado()).isEqualTo(200);
    }
    assertThat(leer(sesion("PANTALLA", null), "/api/v1/asistencia").estado()).isEqualTo(403);
    assertThat(mvc.perform(get("/api/v1/asistencia")).andReturn().getResponse().getStatus())
        .isEqualTo(401);
    Respuesta p = leer(admin, "/api/v1/asistencia");
    assertThat(p.<Integer>json("$.confirmarAntes")).isEqualTo(120);
    assertThat(p.<Integer>json("$.alertaAntes")).isEqualTo(50);
    assertThat(p.<Boolean>json("$.puedoConfigurar")).isTrue();
    assertThat(leer(supervisor, "/api/v1/asistencia").<Boolean>json("$.puedoConfigurar")).isFalse();

    String ruta = "/api/v1/asistencia/configuracion";
    String nuevos = "{\"confirmar\":180,\"alerta\":60}";
    try {
      assertThat(enviar(operador, ruta, nuevos).estado()).isEqualTo(403);
      assertThat(enviar(supervisor, ruta, nuevos).estado()).isEqualTo(403);
      for (String malo :
          List.of(
              "{\"confirmar\":20,\"alerta\":10}",
              "{\"confirmar\":800,\"alerta\":50}",
              "{\"confirmar\":120,\"alerta\":5}",
              "{\"confirmar\":60,\"alerta\":60}",
              "{\"confirmar\":120}",
              "{\"confirmar\":120,\"alerta\":50}")) {
        assertThat(enviar(admin, ruta, malo).estado()).as(malo).isEqualTo(400);
      }
      Respuesta r = enviar(admin, ruta, nuevos);
      assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
      Respuesta despues = leer(admin, "/api/v1/asistencia");
      assertThat(despues.<Integer>json("$.confirmarAntes")).isEqualTo(180);
      assertThat(despues.<Integer>json("$.alertaAntes")).isEqualTo(60);
      assertThat(
              jdbc.sql("SELECT count(*) FROM bitacora WHERE accion = 'ASISTENCIA_CONFIGURADA'")
                  .query(Integer.class)
                  .single())
          .isEqualTo(1);
    } finally {
      jdbc.sql(
              "UPDATE configuracion SET valor = CASE clave WHEN 'asistencia.confirmar_antes_min'"
                  + " THEN '120' ELSE '50' END WHERE clave IN"
                  + " ('asistencia.confirmar_antes_min', 'asistencia.alerta_antes_min')")
          .update();
    }
  }
}
