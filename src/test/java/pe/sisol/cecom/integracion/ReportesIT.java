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
import pe.sisol.cecom.dominio.Turnos;
import pe.sisol.cecom.reportes.ServicioReportes;

/**
 * Fase F1.7 (primera parte): reportes periódicos de todos los agentes y alarma por reporte omitido,
 * con el sistema completo y un PostgreSQL REAL. La hora se fija en cada llamada: el turno de la
 * prueba es el de día del 10/03/2031, que ninguna otra prueba usa.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ReportesIT extends ConBaseDeDatos {

  static final String CLAVE = "Clave-De-Prueba-88";
  static final AtomicInteger SERIE = new AtomicInteger(700);
  static final LocalDate DIA = LocalDate.of(2031, 3, 10);

  @Autowired MockMvc mvc;
  @Autowired JdbcClient jdbc;
  @Autowired PasswordEncoder codificador;
  @Autowired ServicioReportes reportes;

  static Instant a(String hora) {
    return DIA.atTime(LocalTime.parse(hora)).atZone(Turnos.LIMA).toInstant();
  }

  static OffsetDateTime utc(Instant i) {
    return OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
  }

  Cookie sesion(String rol, String zona) throws Exception {
    String usuario = rol.toLowerCase(Locale.ROOT) + ".r" + SERIE.incrementAndGet();
    jdbc.sql(
            "INSERT INTO usuario (usuario, nombre, rol_id, zona_id, hash_clave, debe_cambiar_clave)"
                + " VALUES (:u, 'Persona de Prueba', (SELECT id FROM rol WHERE codigo = :r),"
                + " (SELECT id FROM zona WHERE codigo = :z), :h, false)")
        .param("u", usuario)
        .param("r", rol)
        .param("z", zona, Types.VARCHAR)
        .param("h", codificador.encode(CLAVE))
        .update();
    String ip = "10.9." + (SERIE.incrementAndGet() % 250) + "." + (SERIE.incrementAndGet() % 250);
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

  /** Un agente ficticio con turno de día el DIA en esa sede. Devuelve su id. */
  long agente(String dni, String apellido, String sede) {
    Long ya =
        jdbc.sql("SELECT id FROM agente WHERE dni = :d")
            .param("d", dni)
            .query(Long.class)
            .optional()
            .orElse(null);
    long id =
        ya != null
            ? ya
            : jdbc.sql(
                    "INSERT INTO agente (dni, nombres, apellidos, zona_id, tipo) VALUES (:d,"
                        + " 'De Prueba', :a, 1, 'DESCANSERO') RETURNING id")
                .param("d", dni)
                .param("a", apellido)
                .query(Long.class)
                .single();
    jdbc.sql(
            """
            INSERT INTO asignacion (agente_id, tipo, sede_id, zona_id, fecha_operativa, turno,
                                    inicio, fin, creado_por)
            SELECT :a, 'TITULAR', s.id, s.zona_id, :f, 'DIURNO', :ini, :fin, :u
              FROM sede s WHERE s.codigo = :s
            ON CONFLICT DO NOTHING
            """)
        .param("a", id)
        .param("f", DIA)
        .param("ini", utc(a("07:00")))
        .param("fin", utc(a("19:00")))
        .param("u", admin())
        .param("s", sede)
        .update();
    jdbc.sql(
            """
            INSERT INTO relevo (asignacion_id, sede_id, fecha_operativa, turno)
            SELECT x.id, x.sede_id, x.fecha_operativa, x.turno FROM asignacion x
             WHERE x.agente_id = :a AND x.fecha_operativa = :f AND x.turno = 'DIURNO'
            ON CONFLICT (asignacion_id) DO NOTHING
            """)
        .param("a", id)
        .param("f", DIA)
        .update();
    return id;
  }

  /** El operador valida su relevo a esa hora (el agente queda en servicio desde entonces). */
  void validar(long agenteId, String hora) {
    jdbc.sql(
            """
            UPDATE relevo SET estado = 'VALIDADO', validado_por = :u, validado_en = :h,
                   version = version + 1
             WHERE asignacion_id = (SELECT id FROM asignacion WHERE agente_id = :a
                                       AND fecha_operativa = :f AND turno = 'DIURNO')
               AND estado = 'PENDIENTE'
            """)
        .param("u", admin())
        .param("h", utc(a(hora)))
        .param("a", agenteId)
        .param("f", DIA)
        .update();
  }

  /** Una lectura de ubicación tal como la habría evaluado el servidor a esa hora. */
  void lectura(long agenteId, String hora, String estado, boolean bajaConfianza) {
    jdbc.sql(
            """
            INSERT INTO lectura_ubicacion (uuid, agente_id, latitud, longitud, precision_m,
                   hora_celular, hora_recepcion, distancia_m, estado, baja_confianza, origen)
            VALUES (:u, :a, -12.05, -77.03, :p, :h, :h, :d, :e, :b, 'SIMULADOR')
            """)
        .param("u", UUID.randomUUID())
        .param("a", agenteId)
        .param("p", bajaConfianza ? 120 : 8)
        .param("h", utc(a(hora)))
        .param("d", "EN_PUESTO".equals(estado) ? 12 : 900)
        .param("e", estado)
        .param("b", bajaConfianza)
        .update();
  }

  ServicioReportes.Resultado reporte(long agenteId, String hora) {
    return reportes.registrar(agenteId, UUID.randomUUID(), a(hora), "SIMULADOR", a(hora));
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

  static UsuarioActual persona(String rol, Set<String> permisos) {
    return new UsuarioActual(
        1L, "prueba." + rol, "Persona de Prueba", rol, null, null, false, permisos);
  }

  @Test
  @DisplayName(
      "Reportes de día (10:00, 13:00 y 16:00): vale con lectura reciente dentro de la geocerca;"
          + " a los 10 minutos sin reporte hay alarma; se atiende con una nota")
  void reportesYAlarmas() throws Exception {
    sesion("ADMIN", null); // asegura que exista un administrador para «creado por»
    long uno = agente("48800001", "Reporta Uno", "S28");
    long dos = agente("48800002", "Reporta Dos", "S28");
    long tres = agente("48800003", "Reporta Tres", "S29");
    long cuatro = agente("48800004", "Reporta Cuatro", "S29");
    validar(uno, "07:02");
    validar(dos, "07:05");
    validar(tres, "10:20"); // llegó tarde: la ronda de las 10:00 no le toca
    // «cuatro» nunca fue validado: no está en servicio y no se le espera ningún reporte.

    // Antes de la primera ronda no hay nada abierto.
    assertThatThrownBy(() -> reporte(uno, "09:30"))
        .isInstanceOf(ErrorDeNegocio.class)
        .hasMessageContaining("10:00");
    assertThatThrownBy(() -> reporte(cuatro, "10:03"))
        .isInstanceOf(ErrorDeNegocio.class)
        .hasMessageContaining("no está en servicio");

    // Ronda de las 10:00. Sin lectura no vale; con lectura fuera, tampoco; con lectura antigua,
    // tampoco. Los intentos rechazados quedan guardados y se puede volver a intentar.
    assertThat(reporte(uno, "10:01").aceptado()).isFalse();
    lectura(uno, "10:01", "FUERA_RANGO", false);
    ServicioReportes.Resultado fuera = reporte(uno, "10:02");
    assertThat(fuera.aceptado()).isFalse();
    assertThat(fuera.mensaje()).contains("fuera de la geocerca");
    lectura(uno, "10:03", "EN_PUESTO", true);
    assertThat(reporte(uno, "10:04").mensaje()).contains("no es confiable");
    lectura(uno, "10:04", "EN_PUESTO", false);
    assertThat(reporte(uno, "10:08").mensaje()).contains("hace varios minutos");
    lectura(uno, "10:08", "EN_PUESTO", false);
    ServicioReportes.Resultado bien = reporte(uno, "10:09");
    assertThat(bien.aceptado()).as(bien.mensaje()).isTrue();
    // Repetirlo no duplica.
    assertThat(reporte(uno, "10:09").mensaje()).contains("ya estaba registrado");
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FILTER (WHERE aceptado) || '/' || count(*) FROM pulso"
                        + " WHERE agente_id = :a AND fecha_operativa = :f")
                .param("a", uno)
                .param("f", DIA)
                .query(String.class)
                .single())
        .isEqualTo("1/5");
    assertThat(
            jdbc.sql(
                    "SELECT ronda || '/' || turno || '/' || origen FROM pulso WHERE agente_id = :a"
                        + " AND fecha_operativa = :f AND aceptado")
                .param("a", uno)
                .param("f", DIA)
                .query(String.class)
                .single())
        .isEqualTo("10:00:00/DIURNO/SIMULADOR");
    // A las 10:10 la ronda ya cerró: «dos» no puede reportarse tarde.
    lectura(dos, "10:10", "EN_PUESTO", false);
    assertThatThrownBy(() -> reporte(dos, "10:10"))
        .isInstanceOf(ErrorDeNegocio.class)
        .hasMessageContaining("13:00");

    // El revisor: a las 10:09 todavía no hay alarma; a las 10:10, una sola (la de «dos»).
    assertThat(reportes.revisarOmitidos(a("10:09"))).isZero();
    assertThat(reportes.revisarOmitidos(a("10:10"))).isEqualTo(1);
    assertThat(reportes.revisarOmitidos(a("10:11"))).as("no se duplica").isZero();
    assertThat(alarmas(dos)).isEqualTo(1);
    assertThat(alarmas(uno)).isZero();
    assertThat(alarmas(tres)).as("llegó después de la ronda").isZero();
    assertThat(alarmas(cuatro)).as("no está en servicio").isZero();

    // El panel a las 10:30.
    ServicioReportes.Panel p =
        reportes.panel(persona("OPERADOR", Set.of("PULSO_VER", "ALERTA_SILENCIAR")), a("10:30"));
    assertThat(p.turno()).isEqualTo("DIURNO");
    assertThat(p.fecha()).isEqualTo(DIA.toString());
    assertThat(p.rondas())
        .extracting(ServicioReportes.RondaVista::hora)
        .containsExactly("10:00", "13:00", "16:00");
    assertThat(p.rondas())
        .extracting(ServicioReportes.RondaVista::estado)
        .containsExactly("PASADA", "FUTURA", "FUTURA");
    assertThat(p.proxima()).isEqualTo("13:00");
    assertThat(p.resumen().enServicio()).isEqualTo(3);
    assertThat(p.resumen().cumplidos()).isEqualTo(1);
    assertThat(p.resumen().omitidos()).isEqualTo(1);
    assertThat(p.resumen().alarmasSinAtender()).isEqualTo(1);
    assertThat(p.puedoAtender()).isTrue();
    assertThat(p.puedoConfigurar()).isFalse();
    assertThat(p.sedes())
        .extracting(ServicioReportes.SedeVista::codigo)
        .containsExactly("S28", "S29");
    List<String> deTres =
        p.sedes().get(1).agentes().get(0).rondas().stream()
            .map(ServicioReportes.Celda::estado)
            .toList();
    assertThat(deTres).containsExactly("NO_TOCA", "NO_INICIADA", "NO_INICIADA");
    List<ServicioReportes.Celda> deUno = p.sedes().get(0).agentes().get(1).rondas();
    assertThat(p.sedes().get(0).agentes().get(1).agente()).startsWith("Reporta Uno");
    assertThat(deUno.get(0).estado()).isEqualTo("CUMPLIDA");
    assertThat(deUno.get(0).hora()).isEqualTo("10:09");
    assertThat(p.alarmas()).hasSize(1);
    assertThat(p.alarmas().get(0).agente()).startsWith("Reporta Dos");
    assertThat(p.alarmas().get(0).ronda()).isEqualTo("10:00");
    assertThat(p.alarmas().get(0).minutos()).isEqualTo(20);
    // Quien no tiene el permiso no ve el panel.
    assertThatThrownBy(() -> reportes.panel(persona("PANTALLA", Set.of("TV_VER")), a("10:30")))
        .isInstanceOf(ErrorDeNegocio.class);

    // Ronda de las 13:00: se reportan los tres; no hay alarmas nuevas.
    for (long id : List.of(uno, dos, tres)) {
      lectura(id, "13:01", "EN_PUESTO", false);
      assertThat(reporte(id, "13:02").aceptado()).isTrue();
    }
    assertThat(reportes.revisarOmitidos(a("13:30"))).isZero();
    // Ronda de las 16:00: nadie se reporta; tres alarmas nuevas.
    assertThat(reportes.revisarOmitidos(a("16:10"))).isEqualTo(3);

    // Atender una alarma (por la consola): supervisor, operador o administrador, con una nota.
    long alarma =
        jdbc.sql(
                "SELECT id FROM alerta WHERE tipo = 'PULSO_OMITIDO' AND agente_id = :a"
                    + " AND fecha_operativa = :f AND ronda = '10:00'")
            .param("a", dos)
            .param("f", DIA)
            .query(Long.class)
            .single();
    Cookie operador = sesion("OPERADOR", null);
    Cookie supervisor = sesion("SUPERVISOR", "NORTE");
    String ruta = "/api/v1/reportes/alarmas/" + alarma + "/atender";
    String nota = "{\"nota\":\"<b>Se le llamó</b> y contestó: está en su puesto\"}";
    assertThat(enviar(sesion("PANTALLA", null), ruta, nota).estado()).isEqualTo(403);
    assertThat(enviar(operador, ruta, "{\"nota\":\"ok\"}").estado()).isEqualTo(400);
    assertThat(enviar(operador, "/api/v1/reportes/alarmas/999999999/atender", nota).estado())
        .isEqualTo(404);
    // La atiende el supervisor (D149); después ya no se puede atender otra vez.
    Respuesta r = enviar(supervisor, ruta, nota);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(enviar(operador, ruta, nota).estado()).as("ya atendida").isEqualTo(409);
    assertThat(
            jdbc.sql(
                    "SELECT (silenciada_por IS NOT NULL) || '/' || (fin IS NOT NULL) || '/' || nota"
                        + " FROM alerta WHERE id = :id")
                .param("id", alarma)
                .query(String.class)
                .single())
        // El texto se guarda tal como se escribió; la consola lo muestra como texto, nunca como
        // HTML.
        .isEqualTo("true/true/<b>Se le llamó</b> y contestó: está en su puesto");
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM bitacora WHERE accion = 'ALARMA_REPORTE_ATENDIDA'"
                        + " AND sede_id = (SELECT id FROM sede WHERE codigo = 'S28')")
                .query(Integer.class)
                .single())
        .isEqualTo(1);
    // D216: las tres alarmas de las 16:00 se atienden juntas con una sola nota; la de las 10:00,
    // ya atendida, se salta y se avisa.
    List<Long> de16 =
        jdbc.sql(
                "SELECT id FROM alerta WHERE tipo = 'PULSO_OMITIDO' AND fecha_operativa = :f"
                    + " AND ronda = '16:00' ORDER BY id")
            .param("f", DIA)
            .query(Long.class)
            .list();
    assertThat(de16).hasSize(3);
    String varias = "/api/v1/reportes/alarmas/atender-varias";
    String cuerpoVarias =
        "{\"ids\":["
            + de16.get(0)
            + ","
            + de16.get(1)
            + ","
            + de16.get(2)
            + ","
            + alarma
            + ","
            + de16.get(0)
            + "],\"nota\":\"Cayó la señal en la zona: se llamó a las tres sedes\"}";
    assertThat(enviar(sesion("PANTALLA", null), varias, cuerpoVarias).estado()).isEqualTo(403);
    assertThat(enviar(operador, varias, "{\"ids\":[],\"nota\":\"Se llamó a todos\"}").estado())
        .isEqualTo(400);
    Respuesta rv = enviar(operador, varias, cuerpoVarias);
    assertThat(rv.estado()).as(rv.cuerpo()).isEqualTo(200);
    assertThat(rv.<String>json("$.mensaje")).startsWith("3 alarmas atendidas (1 ya estaba");
    assertThat(enviar(operador, varias, cuerpoVarias).estado()).as("ya atendidas").isEqualTo(409);
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM bitacora WHERE accion = 'ALARMA_REPORTE_ATENDIDA'"
                        + " AND detalle->>'atendidas_juntas' = '4'")
                .query(Integer.class)
                .single())
        .isEqualTo(3);
    // Las alarmas de un turno que ya terminó dejan de estar activas, aunque nadie las atendiera.
    assertThat(reportes.revisarOmitidos(a("19:30"))).isZero();
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM alerta WHERE tipo = 'PULSO_OMITIDO'"
                        + " AND fecha_operativa = :f AND fin IS NULL")
                .param("f", DIA)
                .query(Integer.class)
                .single())
        .isZero();
  }

  @Test
  @DisplayName(
      "La pantalla de reportes: la ven administrador, operador y supervisor; solo el"
          + " administrador cambia los minutos, dentro de los límites")
  void pantallaYConfiguracion() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    Cookie supervisor = sesion("SUPERVISOR", "SUR");
    for (Cookie c : List.of(admin, operador, supervisor)) {
      Respuesta p = leer(c, "/api/v1/reportes");
      assertThat(p.estado()).as(p.cuerpo()).isEqualTo(200);
      assertThat(leer(c, "/api/v1/reportes/alarmas/cuenta").estado()).isEqualTo(200);
    }
    assertThat(leer(sesion("PANTALLA", null), "/api/v1/reportes").estado()).isEqualTo(403);
    assertThat(mvc.perform(get("/api/v1/reportes")).andReturn().getResponse().getStatus())
        .isEqualTo(401);
    Respuesta p = leer(admin, "/api/v1/reportes");
    assertThat(p.<Integer>json("$.intervaloDia")).isEqualTo(180);
    assertThat(p.<Integer>json("$.intervaloNoche")).isEqualTo(150);
    assertThat(p.<Integer>json("$.tolerancia")).isEqualTo(10);
    assertThat(p.<Boolean>json("$.puedoConfigurar")).isTrue();
    assertThat(leer(supervisor, "/api/v1/reportes").<Boolean>json("$.puedoAtender")).isTrue();
    assertThat(leer(supervisor, "/api/v1/reportes").cuerpo()).doesNotContain("\"dni\"", "latitud");

    String ruta = "/api/v1/reportes/configuracion";
    String nuevos = "{\"dia\":120,\"noche\":120,\"tolerancia\":15}";
    try {
      assertThat(enviar(operador, ruta, nuevos).estado()).isEqualTo(403);
      assertThat(enviar(supervisor, ruta, nuevos).estado()).isEqualTo(403);
      for (String malo :
          List.of(
              "{\"dia\":20,\"noche\":120,\"tolerancia\":10}",
              "{\"dia\":120,\"noche\":400,\"tolerancia\":10}",
              "{\"dia\":120,\"noche\":120,\"tolerancia\":0}",
              "{\"dia\":30,\"noche\":120,\"tolerancia\":30}",
              "{\"dia\":120,\"noche\":120}",
              "{\"dia\":180,\"noche\":150,\"tolerancia\":10}")) {
        assertThat(enviar(admin, ruta, malo).estado()).as(malo).isEqualTo(400);
      }
      Respuesta r = enviar(admin, ruta, nuevos);
      assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
      Respuesta despues = leer(admin, "/api/v1/reportes");
      assertThat(despues.<Integer>json("$.intervaloDia")).isEqualTo(120);
      assertThat(despues.<Integer>json("$.tolerancia")).isEqualTo(15);
      assertThat(
              jdbc.sql("SELECT count(*) FROM bitacora WHERE accion = 'REPORTES_CONFIGURADOS'")
                  .query(Integer.class)
                  .single())
          .isEqualTo(1);
    } finally {
      // Los valores por defecto vuelven a quedar como estaban para las demás pruebas.
      jdbc.sql(
              "UPDATE configuracion SET valor = CASE clave WHEN 'reporte.intervalo_dia_min' THEN"
                  + " '180' WHEN 'reporte.intervalo_noche_min' THEN '150' ELSE '10' END"
                  + " WHERE clave IN ('reporte.intervalo_dia_min', 'reporte.intervalo_noche_min',"
                  + " 'pulso.tolerancia_min')")
          .update();
    }
  }
}
