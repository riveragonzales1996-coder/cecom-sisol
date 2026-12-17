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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.app.AgenteActual;
import pe.sisol.cecom.app.ErrorDeApp;
import pe.sisol.cecom.app.ServicioAppReportes;
import pe.sisol.cecom.dominio.Turnos;
import pe.sisol.cecom.reportes.ServicioReportes;

/**
 * Fase F2.3: el reporte de cada ronda y la confirmación de asistencia desde la app, con el sistema
 * completo y un PostgreSQL REAL. Las reglas con hora fija se prueban en días que ninguna otra
 * prueba usa (12 y 14/05/2031); las rutas, con la hora real.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AppReportesIT extends ConBaseDeDatos {

  static final String CLAVE = "Clave-De-Prueba-88";
  static final String CELULAR =
      "{\"modelo\":\"Redmi Note 12\",\"android\":\"13\",\"app\":\"0.3.0\"}";
  static final AtomicInteger SERIE = new AtomicInteger(2300);
  static final LocalDate DIA = LocalDate.of(2031, 5, 12);
  static final LocalDate DIA_ASISTENCIA = LocalDate.of(2031, 5, 14);

  @Autowired MockMvc mvc;
  @Autowired JdbcClient jdbc;
  @Autowired PasswordEncoder codificador;
  @Autowired Turnos turnos;
  @Autowired ServicioAppReportes appReportes;
  @Autowired ServicioReportes reportes;

  // ---------------------------------------------------------------- ayudas

  record Respuesta(int estado, String cuerpo) {
    <T> T json(String ruta) {
      return JsonPath.read(cuerpo, ruta);
    }
  }

  static Instant a(LocalDate dia, String hora) {
    return dia.atTime(LocalTime.parse(hora)).atZone(Turnos.LIMA).toInstant();
  }

  static Instant a(String hora) {
    return a(DIA, hora);
  }

  static OffsetDateTime utc(Instant i) {
    return OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
  }

  private Respuesta ejecutar(MockHttpServletRequestBuilder pedido) throws Exception {
    MvcResult r = mvc.perform(pedido).andReturn();
    return new Respuesta(
        r.getResponse().getStatus(), r.getResponse().getContentAsString(StandardCharsets.UTF_8));
  }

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
    String ip = "10.25." + (SERIE.incrementAndGet() % 250) + ".1";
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
    assertThat(r.getResponse().getStatus()).isEqualTo(200);
    for (Cookie c : r.getResponse().getCookies()) {
      if (!c.getName().contains("XSRF")) {
        return c;
      }
    }
    throw new AssertionError("Sin cookie de sesión");
  }

  Respuesta app(String ruta, String secreto, String json) throws Exception {
    MockHttpServletRequestBuilder p = post(ruta).header("Authorization", "Bearer " + secreto);
    if (json != null) {
      p = p.contentType(MediaType.APPLICATION_JSON).content(json);
    }
    return ejecutar(
        p.with(
            pedido -> {
              pedido.setRemoteAddr("10.25.200.1");
              return pedido;
            }));
  }

  Respuesta inicio(String secreto) throws Exception {
    return ejecutar(
        get("/api/app/v1/inicio")
            .header("Authorization", "Bearer " + secreto)
            .with(
                pedido -> {
                  pedido.setRemoteAddr("10.25.200.1");
                  return pedido;
                }));
  }

  String dniNuevo() {
    return String.valueOf(49_500_000 + SERIE.incrementAndGet());
  }

  long admin() {
    return jdbc.sql("SELECT min(id) FROM usuario WHERE rol_id = 1 AND estado = 'ACTIVO'")
        .query(Long.class)
        .single();
  }

  long agente(String dni) {
    return jdbc.sql(
            "INSERT INTO agente (dni, nombres, apellidos, zona_id) VALUES (:d, 'Prueba', :a,"
                + " (SELECT zona_id FROM sede WHERE codigo = 'S22')) RETURNING id")
        .param("d", dni)
        .param("a", "Reporte " + dni)
        .query(Long.class)
        .single();
  }

  /** Titular de la sede en ese turno, con su relevo pendiente. */
  void programar(long agenteId, String sede, LocalDate dia, Turnos.Turno turno) {
    Turnos.TurnoOperativo t = new Turnos.TurnoOperativo(dia, turno);
    jdbc.sql(
            """
            INSERT INTO asignacion (agente_id, tipo, sede_id, zona_id, fecha_operativa, turno,
                                    inicio, fin, creado_por)
            SELECT :a, 'TITULAR', s.id, s.zona_id, :f, :t, :ini, :fin, :u
              FROM sede s WHERE s.codigo = :s
            """)
        .param("a", agenteId)
        .param("f", dia)
        .param("t", turno.name())
        .param("ini", utc(turnos.inicio(t)))
        .param("fin", utc(turnos.fin(t)))
        .param("u", admin())
        .param("s", sede)
        .update();
    jdbc.sql(
            """
            INSERT INTO relevo (asignacion_id, sede_id, fecha_operativa, turno)
            SELECT x.id, x.sede_id, x.fecha_operativa, x.turno FROM asignacion x
             WHERE x.agente_id = :a AND x.fecha_operativa = :f AND x.turno = :t
            """)
        .param("a", agenteId)
        .param("f", dia)
        .param("t", turno.name())
        .update();
  }

  /** El operador valida su relevo a esa hora del DIA (queda en servicio desde entonces). */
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

  /** Una ubicación tal como la habría evaluado el servidor a esa hora del DIA. */
  void lectura(long agenteId, String hora, String estado) {
    jdbc.sql(
            """
            INSERT INTO lectura_ubicacion (uuid, agente_id, latitud, longitud, precision_m,
                   hora_celular, hora_recepcion, distancia_m, estado, baja_confianza, origen)
            VALUES (:u, :a, -12.05, -77.03, 8, :h, :h, :d, :e, false, 'SIMULADOR')
            """)
        .param("u", UUID.randomUUID())
        .param("a", agenteId)
        .param("h", utc(a(hora)))
        .param("d", "EN_PUESTO".equals(estado) ? 12 : 900)
        .param("e", estado)
        .update();
  }

  /** Una ubicación dentro de la geocerca que el celular marcó como simulada (D245). */
  void lecturaSimulada(long agenteId, String hora) {
    jdbc.sql(
            """
            INSERT INTO lectura_ubicacion (uuid, agente_id, latitud, longitud, precision_m,
                   hora_celular, hora_recepcion, distancia_m, estado, baja_confianza, origen,
                   simulada)
            VALUES (:u, :a, -12.05, -77.03, 8, :h, :h, 12, 'EN_PUESTO', false, 'APP', true)
            """)
        .param("u", UUID.randomUUID())
        .param("a", agenteId)
        .param("h", utc(a(hora)))
        .update();
  }

  /** Activa la app del agente. Devuelve el secreto del celular (todavía sin aceptar el aviso). */
  String activar(Cookie admin, long agenteId, String dni) throws Exception {
    Respuesta c =
        ejecutar(
            post("/api/v1/personal/agentes/" + agenteId + "/app/codigo")
                .cookie(admin)
                .with(csrf()));
    assertThat(c.estado()).as(c.cuerpo()).isEqualTo(200);
    String codigo = c.json("$.codigo");
    Respuesta r =
        ejecutar(
            post("/api/app/v1/activar")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"dni\":\""
                        + dni
                        + "\",\"codigo\":\""
                        + codigo
                        + "\",\"celular\":"
                        + CELULAR
                        + "}")
                .with(
                    pedido -> {
                      pedido.setRemoteAddr("10.25.201." + (SERIE.incrementAndGet() % 250));
                      return pedido;
                    }));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    return r.json("$.secreto");
  }

  void aceptarAviso(String secreto) throws Exception {
    Respuesta r =
        app("/api/app/v1/consentimiento", secreto, "{\"version\":\"0.1\",\"aceptado\":true}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
  }

  static AgenteActual quien(long agenteId) {
    return new AgenteActual(agenteId, 0L, "Prueba", "Reporte");
  }

  ServicioAppReportes.ResultadoReporte reportar(AgenteActual q, String hora, Long edadMs) {
    Instant ahora = a(hora);
    return appReportes.reportar(q, UUID.randomUUID().toString(), ahora.toString(), edadMs, ahora);
  }

  ServicioAppReportes.ResultadoAsistencia confirmar(
      AgenteActual q, Boolean asistira, String motivo, String hora) {
    Instant ahora = a(DIA_ASISTENCIA, hora);
    return appReportes.confirmar(
        q, UUID.randomUUID().toString(), asistira, motivo, ahora.toString(), ahora);
  }

  String fila(String sql, long agenteId) {
    return jdbc.sql(sql).param("a", agenteId).query(String.class).single();
  }

  static String codigo(Throwable e) {
    return ((ErrorDeApp) e).codigo();
  }

  static UsuarioActual persona(String rol, Set<String> permisos) {
    return new UsuarioActual(
        1L, "prueba." + rol, "Persona de Prueba", rol, null, null, false, permisos);
  }

  // ---------------------------------------------------------------- pruebas

  @Test
  @DisplayName(
      "Reporte desde la app: solo en servicio; sus rondas para que suene a tiempo; vale con una"
          + " ubicación de ese momento dentro de la geocerca; fuera no vale; el hecho a tiempo sin"
          + " señal que llega tarde lo decide el operador (D198)")
  void reportesDeLaApp() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    String dniUno = dniNuevo();
    long uno = agente(dniUno);
    aceptarAviso(activar(admin, uno, dniUno));
    String dniDos = dniNuevo();
    long dos = agente(dniDos);
    aceptarAviso(activar(admin, dos, dniDos));
    programar(uno, "S22", DIA, Turnos.Turno.DIURNO);
    programar(dos, "S22", DIA, Turnos.Turno.DIURNO);
    AgenteActual qUno = quien(uno);
    AgenteActual qDos = quien(dos);

    // Antes de su llegada no le toca ninguna ronda (D141): el celular no suena.
    assertThat(appReportes.reportes(uno, a("09:00"))).isEmpty();
    assertThat(reportar(qUno, "09:00", 0L).codigo()).isEqualTo("SIN_SERVICIO");

    validar(uno, "07:05");
    validar(dos, "07:06");
    ServicioAppReportes.ReportesVista v = appReportes.reportes(uno, a("09:00")).orElseThrow();
    assertThat(v.abierta()).isNull();
    assertThat(v.proximas())
        .containsExactly(a("10:00").toString(), a("13:00").toString(), a("16:00").toString());
    assertThat(v.toleranciaMin()).isEqualTo(10);
    ServicioAppReportes.ResultadoReporte r = reportar(qUno, "09:30", 0L);
    assertThat(r.codigo()).isEqualTo("SIN_RONDA");
    assertThat(r.mensaje()).contains("10:00");

    // Ronda de las 10:00: la app envía una ubicación de ese momento y después el reporte.
    lectura(uno, "10:01", "EN_PUESTO");
    v = appReportes.reportes(uno, a("10:01:30")).orElseThrow();
    assertThat(v.abierta().hora()).isEqualTo(a("10:00").toString());
    assertThat(v.abierta().cierra()).isEqualTo(a("10:10").toString());
    assertThat(v.abierta().hecha()).isFalse();
    assertThat(v.proximas()).containsExactly(a("13:00").toString(), a("16:00").toString());
    r = reportar(qUno, "10:01:30", 1_500L);
    assertThat(r.codigo()).as(r.mensaje()).isEqualTo("ACEPTADO");
    assertThat(r.aceptado()).isTrue();
    assertThat(r.mensaje()).contains("10:00").contains("13:00");
    assertThat(r.reportes().abierta().hecha()).as("el celular deja de sonar").isTrue();
    assertThat(reportar(qUno, "10:02", 0L).codigo()).isEqualTo("YA_REGISTRADO");
    assertThat(
            fila(
                "SELECT origen || '/' || edad_envio_ms FROM pulso WHERE agente_id = :a AND"
                    + " aceptado",
                uno))
        .isEqualTo("APP/1500");

    // «dos» está fuera de la geocerca: no vale, y puede intentarlo otra vez.
    lectura(dos, "10:02", "FUERA_RANGO");
    r = reportar(qDos, "10:02:20", 0L);
    assertThat(r.codigo()).isEqualTo("FUERA_GEOCERCA");
    assertThat(r.aceptado()).isFalse();
    assertThat(r.mensaje()).contains("Vuelve a tu puesto");
    assertThat(r.reportes().abierta().hecha()).as("sigue sonando").isFalse();

    // D245: una ubicación «dentro» que el celular marcó como simulada tampoco vale.
    lecturaSimulada(dos, "10:03");
    r = reportar(qDos, "10:03:20", 0L);
    assertThat(r.codigo()).isEqualTo("BAJA_PRECISION");
    assertThat(r.aceptado()).isFalse();
    assertThat(r.mensaje()).as("se le dice por qué (D247)").contains("ubicación simulada");
    assertThat(r.reportes().abierta().hecha()).as("sigue sonando").isFalse();

    // Ronda de las 13:00: «dos» lo hizo a las 13:04 sin señal y llegó a las 13:16, con la ronda
    // ya cerrada. No se acepta solo: lo decide el operador.
    lectura(dos, "13:03", "EN_PUESTO");
    r = reportar(qDos, "13:16", 12L * 60_000);
    assertThat(r.codigo()).isEqualTo("LO_DECIDE_EL_OPERADOR");
    assertThat(r.aceptado()).isFalse();
    assertThat(r.mensaje()).contains("13:04").contains("centro de control");
    assertThat(
            fila(
                "SELECT motivo_rechazo || '/' || edad_envio_ms || '/' || (lectura_id IS NOT NULL)"
                    + " FROM pulso WHERE agente_id = :a AND ronda = '13:00'",
                dos))
        .isEqualTo("LLEGO_TARDE/720000/true");
    // Sin hora comprobable (celular reiniciado) y con la ronda cerrada: no se sabe si fue a
    // tiempo, así que no se guarda como hecho a tiempo.
    assertThat(reportar(qUno, "13:20", null).codigo()).isEqualTo("SIN_RONDA");

    // El revisor deja la alarma (sigue siendo una omisión) y la consola la muestra con el reporte
    // tardío para quien la atiende.
    assertThat(reportes.revisarOmitidos(a("13:17"))).isGreaterThanOrEqualTo(2);
    ServicioReportes.Panel p =
        reportes.panel(
            persona("ADMIN", Set.of("PULSO_VER", "ALERTA_SILENCIAR", "CONFIG_EDITAR")), a("13:18"));
    assertThat(p.alarmas())
        .filteredOn(x -> x.agente().contains(dniDos) && "13:00".equals(x.ronda()))
        .singleElement()
        .extracting(ServicioReportes.Alarma::tardio)
        .isEqualTo("lo hizo a las 13:04 sin señal; llegó a las 13:16");
    assertThat(p.alarmas())
        .filteredOn(x -> x.agente().contains(dniUno))
        .allSatisfy(x -> assertThat(x.tardio()).isNull());
    ServicioReportes.AgenteVista filaDos =
        p.sedes().stream()
            .flatMap(s -> s.agentes().stream())
            .filter(x -> x.agenteId() == dos)
            .findFirst()
            .orElseThrow();
    assertThat(filaDos.rondas())
        .extracting(ServicioReportes.Celda::estado)
        .containsExactly("OMITIDA", "TARDIO", "NO_INICIADA");
    assertThat(filaDos.rondas().get(1).hora()).isEqualTo("13:04");
  }

  @Test
  @DisplayName(
      "Confirmación de asistencia desde la app: su próximo turno y cuándo se abre; antes no se"
          + " puede; «sí»; «no» exige motivo y avisa al centro de control; funciona sin el aviso de"
          + " ubicación (D173)")
  void asistenciaDeLaApp() throws Exception {
    long tres = agente(dniNuevo());
    programar(tres, "S22", DIA_ASISTENCIA, Turnos.Turno.DIURNO);
    AgenteActual q = quien(tres);

    ServicioAppReportes.AsistenciaVista v =
        appReportes.asistencia(tres, a(DIA_ASISTENCIA, "03:00")).orElseThrow();
    assertThat(v.inicio()).isEqualTo(a(DIA_ASISTENCIA, "07:00").toString());
    assertThat(v.abre()).isEqualTo(a(DIA_ASISTENCIA, "05:00").toString());
    assertThat(v.alerta()).isEqualTo(a(DIA_ASISTENCIA, "06:10").toString());
    assertThat(v.abierta()).isFalse();
    assertThat(v.respuesta()).isNull();
    assertThat(v.puesto()).startsWith("S22 · ");

    // Antes de las 05:00 todavía no se puede responder.
    assertThatThrownBy(() -> confirmar(q, true, null, "03:00"))
        .isInstanceOf(ErrorDeApp.class)
        .hasMessageContaining("05:00")
        .satisfies(e -> assertThat(codigo(e)).isEqualTo("NO_TOCA_CONFIRMAR"));

    // Abierta: «sí, asistiré».
    ServicioAppReportes.ResultadoAsistencia r = confirmar(q, true, null, "05:02");
    assertThat(r.codigo()).isEqualTo("CONFIRMADA");
    assertThat(r.mensaje()).contains("07:00");
    assertThat(r.asistencia().respuesta()).isEqualTo("CONFIRMO");
    assertThat(r.asistencia().abierta()).isTrue();

    // Cambia de opinión: «no» exige un motivo de al menos 5 letras.
    assertThatThrownBy(() -> confirmar(q, false, "mal", "05:10"))
        .isInstanceOf(ErrorDeApp.class)
        .satisfies(e -> assertThat(codigo(e)).isEqualTo("MOTIVO_CORTO"));
    r = confirmar(q, false, "Tengo un problema familiar", "05:11");
    assertThat(r.codigo()).isEqualTo("NO_ASISTIRA");
    assertThat(r.asistencia().respuesta()).isEqualTo("NO_IRA");
    assertThat(r.asistencia().motivo()).isEqualTo("Tengo un problema familiar");
    assertThat(
            fila(
                "SELECT count(*) || '/' || min(origen) FROM confirmacion_asistencia"
                    + " WHERE agente_id = :a",
                tres))
        .isEqualTo("2/APP");
    assertThat(
            fila(
                "SELECT count(*)::text FROM alerta WHERE tipo = 'NO_ASISTIRA' AND agente_id = :a",
                tres))
        .as("el centro de control lo ve")
        .isEqualTo("1");

    // Empezó el turno: ya no hay nada que confirmar (no tiene otro turno programado).
    assertThat(appReportes.asistencia(tres, a(DIA_ASISTENCIA, "07:01"))).isEmpty();
  }

  @Test
  @DisplayName(
      "Rutas de la app: sin registro no entran; sin el aviso aceptado no hay reportes pero sí"
          + " confirmación; datos incompletos; fuera de servicio; el inicio trae la confirmación"
          + " de su próximo turno")
  void rutas() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Respuesta sin =
        ejecutar(
            post("/api/app/v1/reportes").contentType(MediaType.APPLICATION_JSON).content("{}"));
    assertThat(sin.estado()).isEqualTo(401);
    sin =
        ejecutar(
            post("/api/app/v1/asistencia").contentType(MediaType.APPLICATION_JSON).content("{}"));
    assertThat(sin.estado()).isEqualTo(401);

    // Un agente con turno mañana de día: activa su celular sin aceptar todavía el aviso.
    String dni = dniNuevo();
    long id = agente(dni);
    LocalDate manana = LocalDate.now(Turnos.LIMA).plusDays(1);
    programar(id, "S23", manana, Turnos.Turno.DIURNO);
    String secreto = activar(admin, id, dni);
    String ahora = Instant.now().toString();
    String reporte =
        "{\"uuid\":\"" + UUID.randomUUID() + "\",\"horaCelular\":\"" + ahora + "\",\"edadMs\":0}";

    Respuesta r = app("/api/app/v1/reportes", secreto, reporte);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(409);
    assertThat(r.<String>json("$.codigo")).isEqualTo("AVISO_PENDIENTE");

    // La confirmación sí funciona sin el aviso (no usa la ubicación): todavía no se abre.
    r =
        app(
            "/api/app/v1/asistencia",
            secreto,
            "{\"uuid\":\""
                + UUID.randomUUID()
                + "\",\"asistira\":true,\"horaCelular\":\""
                + ahora
                + "\"}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(409);
    assertThat(r.<String>json("$.codigo")).isEqualTo("NO_TOCA_CONFIRMAR");
    assertThat(r.<String>json("$.mensaje")).contains("05:00");
    r = app("/api/app/v1/asistencia", secreto, "{\"asistira\":true}");
    assertThat(r.estado()).isEqualTo(400);
    assertThat(r.<String>json("$.codigo")).isEqualTo("DATOS_INCOMPLETOS");

    // El inicio: sin rondas (no aceptó el aviso) y con la confirmación del turno de mañana.
    Respuesta i = inicio(secreto);
    assertThat(i.estado()).as(i.cuerpo()).isEqualTo(200);
    assertThat(i.<Object>json("$.reportes")).isNull();
    assertThat(i.<Boolean>json("$.asistencia.abierta")).isFalse();
    assertThat(i.<Object>json("$.asistencia.respuesta")).isNull();
    assertThat(i.<String>json("$.asistencia.abre")).isEqualTo(a(manana, "05:00").toString());
    assertThat(i.<String>json("$.asistencia.inicio")).isEqualTo(a(manana, "07:00").toString());

    // Acepta el aviso: no está en servicio, así que no le toca reportarse.
    aceptarAviso(secreto);
    r = app("/api/app/v1/reportes", secreto, reporte);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(r.<String>json("$.codigo")).isEqualTo("SIN_SERVICIO");
    assertThat(r.<Boolean>json("$.aceptado")).isFalse();
    r =
        app(
            "/api/app/v1/reportes",
            secreto,
            "{\"uuid\":\"no-es-un-uuid\",\"horaCelular\":\"" + ahora + "\"}");
    assertThat(r.estado()).isEqualTo(400);
    assertThat(r.<String>json("$.codigo")).isEqualTo("DATOS_INCOMPLETOS");
    assertThat(inicio(secreto).<Object>json("$.reportes")).isNull();
    assertThat(fila("SELECT count(*)::text FROM pulso WHERE agente_id = :a", id))
        .as("nada se guardó")
        .isEqualTo("0");
  }
}
