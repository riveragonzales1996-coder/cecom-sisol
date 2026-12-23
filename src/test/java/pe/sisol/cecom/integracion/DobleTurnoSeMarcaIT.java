package pe.sisol.cecom.integracion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Types;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.AfterEach;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import pe.sisol.cecom.configuracion.ServicioHorarios;
import pe.sisol.cecom.dominio.Geo;
import pe.sisol.cecom.dominio.Turnos;
import pe.sisol.cecom.operacion.OperacionRepositorio;
import pe.sisol.cecom.operacion.RevisorDeDobles;
import pe.sisol.cecom.operacion.ServicioUbicacion;
import pe.sisol.cecom.registro.Bitacora;
import pe.sisol.cecom.reportes.ReporteRepositorio;

/**
 * D273: autorizar un doble turno no cubre el puesto. Lo cubre el agente cuando toca «Reportar mi
 * llegada» dentro de la sede, y recién ahí nacen su contingencia y sus horas extras. Si no lo
 * marca, el puesto sigue pendiente y se cubre con otro. El ingreso normal va siempre primero. Al
 * terminar las horas autorizadas, el puesto vuelve a pendiente y se puede cubrir otra vez. Sistema
 * completo con un PostgreSQL REAL. Agentes ficticios propios (DNI 49330…).
 *
 * <p>No se mueve el reloj (las ubicaciones valen por su hora real): se mueve el horario de los
 * turnos, solo dentro de esta prueba.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class DobleTurnoSeMarcaIT extends ConBaseDeDatos {

  static final String CLAVE = "Clave-De-Prueba-99";
  static final String CELULAR =
      "{\"modelo\":\"Redmi Note 12\",\"android\":\"13\",\"app\":\"0.6.17\"}";

  /** Donde se dobla. Las otras dos son de la misma zona (Centro). */
  static final String SEDE = "S28";

  static final String OTRA_SEDE = "S24";
  static final String SEDE_DE_APOYO = "S22";

  /** La dirección de las sedes que crean estas pruebas. */
  static final String DIRECCION = "Av. De Prueba 789";

  static final AtomicInteger SERIE = new AtomicInteger(5600);
  static final DateTimeFormatter HORA = DateTimeFormatter.ofPattern("HH:mm").withZone(Turnos.LIMA);

  @Autowired MockMvc mvc;
  @Autowired JdbcClient jdbc;
  @Autowired PasswordEncoder codificador;
  @Autowired Turnos turnos;
  @Autowired Clock reloj;
  @Autowired ServicioHorarios horarios;
  @Autowired ReporteRepositorio reportes;
  @Autowired OperacionRepositorio operacion;
  @Autowired ServicioUbicacion ubicacion;
  @Autowired RevisorDeDobles revisor;
  @Autowired Bitacora bitacora;
  @Autowired PlatformTransactionManager transacciones;

  /** El horario de los turnos vuelve a ser el de la base apenas termina la prueba. */
  @AfterEach
  void horarioDeSiempre() {
    horarios.cargar();
  }

  /**
   * Las sedes de estas pruebas dejan de pedir agentes: sus plazas no se reparten en otras pruebas.
   */
  @AfterEach
  void sedesSinPlazas() {
    jdbc.sql(
            "UPDATE sede SET dot_diurno_con_arma = 0, dot_diurno_sin_arma = 0,"
                + " dot_nocturno_con_arma = 0, dot_nocturno_sin_arma = 0 WHERE direccion = :d")
        .param("d", DIRECCION)
        .update();
  }

  // ---------------------------------------------------------------- ayudas

  record Respuesta(int estado, String cuerpo) {
    <T> T json(String ruta) {
      return JsonPath.read(cuerpo, ruta);
    }
  }

  /** Un agente con la app activada en su celular y el aviso de ubicación aceptado. */
  record Persona(long id, String secreto) {}

  private Respuesta ejecutar(MockHttpServletRequestBuilder pedido) throws Exception {
    MvcResult r = mvc.perform(pedido).andReturn();
    return new Respuesta(
        r.getResponse().getStatus(), r.getResponse().getContentAsString(StandardCharsets.UTF_8));
  }

  /** Crea una persona de la consola con ese rol (y zona, si se da) y entra con ella. */
  Cookie sesion(String rol, String zona) throws Exception {
    String usuario = rol.toLowerCase(Locale.ROOT) + ".marca" + SERIE.incrementAndGet();
    jdbc.sql(
            "INSERT INTO usuario (usuario, nombre, rol_id, zona_id, hash_clave, debe_cambiar_clave)"
                + " VALUES (:u, 'Persona de Prueba', (SELECT id FROM rol WHERE codigo = :r),"
                + " (SELECT id FROM zona WHERE codigo = :z), :h, false)")
        .param("u", usuario)
        .param("r", rol)
        .param("z", zona, Types.VARCHAR)
        .param("h", codificador.encode(CLAVE))
        .update();
    String ip = "10.33." + (SERIE.incrementAndGet() % 250) + ".1";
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

  /** Lo que intenta una persona desde la consola, salga bien o no. */
  Respuesta intentar(Cookie c, String ruta, String json) throws Exception {
    return ejecutar(
        post(ruta)
            .cookie(c)
            .with(csrf())
            .contentType(MediaType.APPLICATION_JSON)
            .content(json == null ? "{}" : json));
  }

  /** Lo que hace una persona desde la consola. */
  Respuesta consola(Cookie c, String ruta, String json) throws Exception {
    Respuesta r = intentar(c, ruta, json);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    return r;
  }

  Respuesta leer(Cookie c, String ruta) throws Exception {
    Respuesta r = ejecutar(get(ruta).cookie(c));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    return r;
  }

  /** Lo que envía la app del agente. */
  Respuesta app(MockHttpServletRequestBuilder pedido, String secreto, String json)
      throws Exception {
    MockHttpServletRequestBuilder p = pedido;
    if (secreto != null) {
      p = p.header("Authorization", "Bearer " + secreto);
    }
    if (json != null) {
      p = p.contentType(MediaType.APPLICATION_JSON).content(json);
    }
    Respuesta r =
        ejecutar(
            p.with(
                x -> {
                  x.setRemoteAddr("10.33.200.1");
                  return x;
                }));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    return r;
  }

  long agente(String dni, String apellidos) {
    return jdbc.sql(
            "INSERT INTO agente (dni, nombres, apellidos, zona_id) VALUES (:d, 'Prueba', :a,"
                + " (SELECT zona_id FROM sede WHERE codigo = :s)) RETURNING id")
        .param("d", dni)
        .param("a", apellidos)
        .param("s", SEDE)
        .query(Long.class)
        .single();
  }

  Persona persona(Cookie admin, String dni, String apellidos) throws Exception {
    long id = agente(dni, apellidos);
    String codigo =
        consola(admin, "/api/v1/personal/agentes/" + id + "/app/codigo", null).json("$.codigo");
    String secreto =
        app(
                post("/api/app/v1/activar"),
                null,
                "{\"dni\":\""
                    + dni
                    + "\",\"codigo\":\""
                    + codigo
                    + "\",\"celular\":"
                    + CELULAR
                    + "}")
            .json("$.secreto");
    String aviso = app(get("/api/app/v1/inicio"), secreto, null).json("$.aviso.version");
    app(
        post("/api/app/v1/consentimiento"),
        secreto,
        "{\"version\":\"" + aviso + "\",\"aceptado\":true}");
    return new Persona(id, secreto);
  }

  /** Lo programa en ese turno, como titular de una sede o como retén de la zona (sede null). */
  long programar(long agente, String sede, Turnos.TurnoOperativo t) {
    return jdbc.sql(
            "INSERT INTO asignacion (agente_id, tipo, sede_id, zona_id, fecha_operativa, turno,"
                + " inicio, fin) SELECT :a, :tipo, (SELECT id FROM sede WHERE codigo = :s),"
                + " (SELECT zona_id FROM sede WHERE codigo = :z), :f, :t, :i, :fin RETURNING id")
        .param("a", agente)
        .param("tipo", sede == null ? "RETEN" : "TITULAR")
        .param("s", sede, Types.VARCHAR)
        .param("z", sede == null ? SEDE : sede)
        .param("f", t.fechaOperativa())
        .param("t", t.turno().name())
        .param("i", OffsetDateTime.ofInstant(turnos.inicio(t), ZoneOffset.UTC))
        .param("fin", OffsetDateTime.ofInstant(turnos.fin(t), ZoneOffset.UTC))
        .query(Long.class)
        .single();
  }

  /** El puesto de esa asignación (lo crea si el servidor todavía no lo creó). */
  long puesto(long asignacion) {
    jdbc.sql(
            "INSERT INTO relevo (asignacion_id, sede_id, fecha_operativa, turno) SELECT id,"
                + " sede_id, fecha_operativa, turno FROM asignacion WHERE id = :a"
                + " ON CONFLICT (asignacion_id) DO NOTHING")
        .param("a", asignacion)
        .update();
    return jdbc.sql("SELECT id FROM relevo WHERE asignacion_id = :a")
        .param("a", asignacion)
        .query(Long.class)
        .single();
  }

  /** Deja validado un puesto, como si la persona hubiera marcado su llegada. */
  void validar(long relevo) {
    jdbc.sql(
            "UPDATE relevo SET estado = 'VALIDADO', validado_por = (SELECT min(id) FROM usuario),"
                + " validado_en = now(), fase_al_validar = 1 WHERE id = :r")
        .param("r", relevo)
        .update();
  }

  /**
   * Un turno en curso que empezó hace hora y media y termina dentro de ese tiempo, a cualquier hora
   * del día. No se mueve el reloj: se mueve el horario de los turnos.
   */
  Turnos.TurnoOperativo turnoQueTerminaEn(Duration falta) {
    ZonedDateTime ahora = reloj.instant().atZone(Turnos.LIMA).truncatedTo(ChronoUnit.MINUTES);
    LocalTime empezo = ahora.minusMinutes(90).toLocalTime();
    LocalTime termina = ahora.plus(falta).toLocalTime();
    turnos.usar(
        Map.of(
            LocalDate.EPOCH,
            empezo.isBefore(termina)
                ? new Turnos.Horario(empezo, termina)
                : new Turnos.Horario(termina, empezo)));
    Turnos.TurnoOperativo t = turnos.de(reloj.instant());
    assertThat(turnos.inicio(t)).isEqualTo(ahora.minusMinutes(90).toInstant());
    assertThat(turnos.fin(t)).isEqualTo(ahora.plus(falta).toInstant());
    return t;
  }

  Turnos.TurnoOperativo enMedioDelTurno() {
    return turnoQueTerminaEn(Duration.ofHours(6));
  }

  /**
   * Un turno en curso al que le quedan 6 horas.
   *
   * @param horas las que hay que autorizar para que a un doble turno le falte media hora
   */
  record Escena(Turnos.TurnoOperativo turno, LocalTime empezo, LocalTime termina, int horas) {}

  private static Map<LocalDate, Turnos.Horario> horario(LocalTime empezo, LocalTime termina) {
    return Map.of(
        LocalDate.EPOCH,
        empezo.isBefore(termina)
            ? new Turnos.Horario(empezo, termina)
            : new Turnos.Horario(termina, empezo));
  }

  /** Un turno en curso en el que después se puede hacer que «pasen» 45 minutos. */
  Escena conUnasHoras() {
    ZonedDateTime ahora = reloj.instant().atZone(Turnos.LIMA).truncatedTo(ChronoUnit.MINUTES);
    // Empezó hace hora y media; de 01:30 a 02:15, hace dos y media: así los 45 minutos que
    // «pasan» no llevan el inicio al día anterior.
    boolean mismoDia =
        ahora.minusMinutes(90).toLocalDate().equals(ahora.minusMinutes(135).toLocalDate());
    int hace = mismoDia ? 90 : 150;
    LocalTime empezo = ahora.minusMinutes(hace).toLocalTime();
    LocalTime termina = ahora.plusHours(6).toLocalTime();
    turnos.usar(horario(empezo, termina));
    Turnos.TurnoOperativo t = turnos.de(reloj.instant());
    assertThat(turnos.inicio(t)).isEqualTo(ahora.minusMinutes(hace).toInstant());
    return new Escena(t, empezo, termina, (hace + 30) / 60);
  }

  /**
   * «Pasan» 45 minutos: las horas de la escena terminaron hace un cuarto de hora y el turno sigue.
   * No se mueve el reloj: el turno empezó 45 minutos antes, y lo que ya se anotó de esos puestos
   * también.
   *
   * @return cuándo terminaron las horas
   */
  Instant pasanLasHoras(Escena e, long... puestos) throws Exception {
    turnos.usar(horario(e.empezo().minusMinutes(45), e.termina()));
    Instant ahora = reloj.instant();
    assertThat(turnos.de(ahora)).isEqualTo(e.turno());
    Instant fin = turnos.inicio(e.turno()).plus(Duration.ofHours(e.horas()));
    assertThat(fin).isBetween(ahora.minusSeconds(20 * 60), ahora.minusSeconds(14 * 60));
    for (long p : puestos) {
      comoDueno(
          """
          UPDATE contingencia SET hora = hora - interval '45 minutes' WHERE relevo_id = PUESTO;
          UPDATE solicitud SET solicitado_en = solicitado_en - interval '45 minutes',
                 resuelto_en = resuelto_en - interval '45 minutes',
                 llegada_en = llegada_en - interval '45 minutes',
                 cuenta_desde = cuenta_desde - interval '45 minutes' WHERE relevo_id = PUESTO;
          UPDATE relevo SET validado_en = validado_en - interval '45 minutes' WHERE id = PUESTO;
          UPDATE asignacion SET inicio = inicio - interval '45 minutes',
                 fin = fin - interval '45 minutes'
           WHERE id IN (SELECT c.asignacion_id FROM cobertura c
                          JOIN relevo r ON r.asignacion_id = c.asignacion_id WHERE r.id = PUESTO);
          UPDATE cobertura SET solicitado_en = solicitado_en - interval '45 minutes',
                 resuelto_en = resuelto_en - interval '45 minutes'
           WHERE asignacion_id = (SELECT asignacion_id FROM relevo WHERE id = PUESTO);
          """
              .replace("PUESTO", String.valueOf(p)));
    }
    return fin;
  }

  /** Un cambio que la aplicación no puede hacer: va como administrador de la base, sin candados. */
  void comoDueno(String sql) throws Exception {
    var r =
        PG.execInContainer(
            "psql",
            "-U",
            PG.getUsername(),
            "-d",
            "cecom",
            "-v",
            "ON_ERROR_STOP=1",
            "-c",
            "SET session_replication_role = replica; " + sql);
    assertThat(r.getExitCode()).as(r.getStderr()).isZero();
  }

  /** Una sede nueva que pide esos agentes por turno: en ella solo está lo de esta prueba. */
  String sedeNueva(Cookie admin, String nombre, int pide) throws Exception {
    consola(
        admin,
        "/api/v1/mapa/sedes",
        "{\"nombre\":\""
            + nombre
            + "\",\"zona\":\"CENTRO\",\"direccion\":\""
            + DIRECCION
            + "\","
            + "\"latitud\":-12.0510,\"longitud\":-77.0410,\"radioM\":80}");
    Map<String, Object> s =
        jdbc.sql("SELECT id, codigo, version FROM sede WHERE nombre = :n AND activa")
            .param("n", nombre)
            .query()
            .singleRow();
    consola(
        admin,
        "/api/v1/personal/sedes/" + s.get("id") + "/dotacion",
        "{\"diurno\":" + pide + ",\"nocturno\":" + pide + ",\"version\":" + s.get("version") + "}");
    return (String) s.get("codigo");
  }

  short idDeSede(String codigo) {
    return jdbc.sql("SELECT id FROM sede WHERE codigo = :c")
        .param("c", codigo)
        .query(Short.class)
        .single();
  }

  /** Esa sede en «Sedes y relevos». */
  Map<String, Object> enElTablero(Cookie c, String sede, Turnos.TurnoOperativo t) throws Exception {
    return leer(c, "/api/v1/tablero?fecha=" + t.fechaOperativa() + "&turno=" + t.turno().name())
        .<List<Map<String, Object>>>json("$.sedes[?(@.codigo == '" + sede + "')]")
        .get(0);
  }

  /** Lo que dice el tareo de esa persona ese día. */
  Map<String, Object> enElTareo(Cookie admin, long agente, LocalDate dia) throws Exception {
    return leer(admin, "/api/v1/tareo?mes=" + YearMonth.from(dia))
        .<List<Map<String, Object>>>json(
            "$.filas[?(@.id == " + agente + ")].dias[" + (dia.getDayOfMonth() - 1) + "]")
        .get(0);
  }

  /** Quien trabajó el turno anterior en esa sede: llegó dos minutos después de que empezó. */
  long trabajoAntes(long agente, String sede, Turnos.TurnoOperativo t) {
    Turnos.TurnoOperativo antes = Turnos.anterior(t);
    long relevo = puesto(programar(agente, sede, antes));
    jdbc.sql(
            "UPDATE relevo SET estado = 'VALIDADO', validado_por = (SELECT min(id) FROM usuario),"
                + " validado_en = :h, fase_al_validar = 1 WHERE id = :r")
        .param("h", OffsetDateTime.ofInstant(turnos.inicio(antes).plusSeconds(120), ZoneOffset.UTC))
        .param("r", relevo)
        .update();
    return relevo;
  }

  /** Autorizado y marcado: el puesto queda cubierto por él. */
  long autorizarYMarcar(Cookie admin, long puesto, Persona quien, String sede, int horas)
      throws Exception {
    long solicitud = autorizarDoble(admin, puesto, quien, horas);
    ubicarse(quien, sede, 10);
    tocarYQueDiga(quien, "DENTRO");
    assertThat(estadoDelPuesto(puesto)).isEqualTo("CUBIERTO_DOBLE_TURNO");
    return solicitud;
  }

  /** Todo lo que se guardó de un doble turno marcado, salvo cuándo terminó. */
  String historia(long solicitud) {
    return texto(
        """
        SELECT concat_ws('|', s.estado, s.agente_id, s.horas, s.resuelto_por, s.resuelto_en,
                         s.llegada_en, s.llegada_distancia_m, s.llegada_lectura_id, s.bitacora_id,
                         c.id, c.agente_que_cubre_id, c.hora, c.bitacora_id, c.creado_por, h.id,
                         h.horas)
          FROM solicitud s JOIN contingencia c ON c.solicitud_id = s.id
          JOIN hora_extra h ON h.contingencia_id = c.id WHERE s.id = :id
        """,
        solicitud);
  }

  /** El puesto está pendiente y limpio, como si nadie lo hubiera cubierto. */
  void otraVezPendiente(long puesto) {
    assertThat(
            texto(
                "SELECT concat_ws('/', estado, lectura_id, distancia_m, fase_al_validar,"
                    + " validado_por, validado_en, validado_por_sistema) FROM relevo WHERE id = :id",
                puesto))
        .isEqualTo("PENDIENTE/f");
  }

  /** Cuántas veces anotó el sistema esa acción de esa solicitud, con ese motivo. */
  int anotado(String accion, long solicitud, String motivo) {
    return jdbc.sql(
            "SELECT count(*) FROM bitacora WHERE accion = :a AND origen = 'SISTEMA'"
                + " AND detalle ->> 'solicitud' = :s AND detalle ->> 'motivo' = :m")
        .param("a", accion)
        .param("s", String.valueOf(solicitud))
        .param("m", motivo)
        .query(Integer.class)
        .single();
  }

  /** El administrador anula en la bitácora el registro de esa autorización. */
  void anularLaAutorizacion(Cookie admin, long solicitud) throws Exception {
    long registro =
        Long.parseLong(texto("SELECT bitacora_id FROM solicitud WHERE id = :id", solicitud));
    consola(
        admin,
        "/api/v1/bitacora/" + registro + "/anular",
        "{\"motivo\":\"Se autorizó por error, era otra persona\"}");
  }

  /** Quien trabajó el turno anterior en la sede y puede quedarse, con su app. */
  Persona saliente(Cookie admin, String dni, String apellidos, Turnos.TurnoOperativo t)
      throws Exception {
    return saliente(admin, dni, apellidos, SEDE, t);
  }

  Persona saliente(Cookie admin, String dni, String apellidos, String sede, Turnos.TurnoOperativo t)
      throws Exception {
    Persona p = persona(admin, dni, apellidos);
    trabajoAntes(p.id(), sede, t);
    return p;
  }

  /** El puesto de un titular que no vino. */
  long puestoDeUnAusente(String dni, String apellidos, Turnos.TurnoOperativo t) {
    return puestoDeUnAusente(dni, apellidos, SEDE, t);
  }

  long puestoDeUnAusente(String dni, String apellidos, String sede, Turnos.TurnoOperativo t) {
    return puesto(programar(agente(dni, apellidos), sede, t));
  }

  /** El operador pide que se quede esas horas en ese puesto. */
  long pedirDoble(Cookie operador, long puesto, Persona quien, int horas) throws Exception {
    consola(
        operador,
        "/api/v1/relevos/" + puesto + "/doble-turno",
        "{\"agenteId\":" + quien.id() + ",\"horas\":" + horas + "}");
    return jdbc.sql("SELECT max(id) FROM solicitud WHERE relevo_id = :r")
        .param("r", puesto)
        .query(Long.class)
        .single();
  }

  Respuesta autorizar(Cookie admin, long solicitud) throws Exception {
    return consola(admin, "/api/v1/solicitudes/" + solicitud + "/autorizar", null);
  }

  /** El operador lo pide y el administrador lo autoriza. Todavía nadie lo marcó. */
  long autorizarDoble(Cookie admin, long puesto, Persona quien, int horas) throws Exception {
    long solicitud = pedirDoble(sesion("OPERADOR", null), puesto, quien, horas);
    autorizar(admin, solicitud);
    return solicitud;
  }

  /** Una ubicación del GPS como la envía la app, tomada hace ese tiempo a esos metros. */
  String lectura(String sede, double metros, Duration hace, double precision, boolean simulada) {
    double[] punto =
        jdbc.sql("SELECT latitud, longitud FROM sede WHERE codigo = :s")
            .param("s", sede)
            .query((rs, n) -> new double[] {rs.getDouble(1), rs.getDouble(2)})
            .single();
    return String.format(
        Locale.ROOT,
        "{\"uuid\":\"%s\",\"latitud\":%.6f,\"longitud\":%.6f,\"precision\":%.1f,\"bateria\":77,"
            + "\"horaCelular\":\"%s\",\"edadMs\":%d,\"secuencia\":%d,\"simulada\":%b,"
            + "\"proveedor\":\"gps\"}",
        UUID.randomUUID(),
        punto[0] + Math.toDegrees(metros / Geo.RADIO_TIERRA_M),
        punto[1],
        precision,
        reloj.instant().minus(hace),
        hace.toMillis(),
        SERIE.incrementAndGet(),
        simulada);
  }

  Respuesta enviar(Persona p, String... lecturas) throws Exception {
    return app(
        post("/api/app/v1/lecturas"),
        p.secreto(),
        "{\"lecturas\":[" + String.join(",", lecturas) + "]}");
  }

  /** El celular envía una ubicación del GPS de este momento, a esos metros de la sede. */
  Respuesta ubicarse(Persona p, String sede, double metros) throws Exception {
    return enviar(p, lectura(sede, metros, Duration.ZERO, 8, false));
  }

  /** El agente toca «Reportar mi llegada». */
  Respuesta tocar(Persona p) throws Exception {
    return app(post("/api/app/v1/llegada"), p.secreto(), "{}");
  }

  void tocarYQueDiga(Persona p, String codigo) throws Exception {
    Respuesta r = tocar(p);
    assertThat(r.<String>json("$.codigo")).as(r.cuerpo()).isEqualTo(codigo);
  }

  Respuesta inicio(Persona p) throws Exception {
    return app(get("/api/app/v1/inicio"), p.secreto(), null);
  }

  /** La app le muestra el doble turno con «Reportar mi llegada». */
  void veElBoton(Persona p) throws Exception {
    Respuesta r = inicio(p);
    assertThat(r.<String>json("$.turno.tipo")).isEqualTo("DOBLE_TURNO");
    assertThat(r.<String>json("$.turno.llegada")).isEqualTo("PENDIENTE");
  }

  /** La app ya no le ofrece ningún doble turno y, si toca igual, no pasa nada. */
  void yaNoLoPuedeMarcar(Persona p) throws Exception {
    assertThat(inicio(p).<Object>json("$.turno")).isNull();
    ubicarse(p, SEDE, 10);
    tocarYQueDiga(p, "SIN_PUESTO");
  }

  String texto(String sql, long id) {
    return jdbc.sql(sql).param("id", id).query(String.class).single();
  }

  int contar(String sql, long id) {
    return jdbc.sql(sql).param("id", id).query(Integer.class).single();
  }

  String estadoDelPuesto(long puesto) {
    return texto("SELECT estado FROM relevo WHERE id = :id", puesto);
  }

  String estadoDeLaSolicitud(long solicitud) {
    return texto("SELECT estado FROM solicitud WHERE id = :id", solicitud);
  }

  int lecturas(Persona p) {
    return contar("SELECT count(*) FROM lectura_ubicacion WHERE agente_id = :id", p.id());
  }

  /** Nadie marcó: el puesto sigue pendiente y no hay ni contingencia ni horas extras. */
  void sinMarcar(long puesto, Persona p) {
    assertThat(estadoDelPuesto(puesto)).isEqualTo("PENDIENTE");
    assertThat(contar("SELECT count(*) FROM contingencia WHERE relevo_id = :id", puesto)).isZero();
    assertThat(contar("SELECT count(*) FROM hora_extra WHERE agente_id = :id", p.id())).isZero();
  }

  /** El agente marcó: puesto cubierto por el sistema, con una contingencia y unas horas extras. */
  void marcado(long puesto, long solicitud, Persona p, int horas) {
    assertThat(estadoDelPuesto(puesto)).isEqualTo("CUBIERTO_DOBLE_TURNO");
    assertThat(
            contar(
                "SELECT count(*) FROM relevo r JOIN solicitud s ON s.relevo_id = r.id"
                    + " WHERE s.id = :id AND r.validado_por_sistema"
                    + " AND r.lectura_id = s.llegada_lectura_id"
                    + " AND r.distancia_m = s.llegada_distancia_m AND s.llegada_en IS NOT NULL",
                solicitud))
        .isEqualTo(1);
    // La contingencia lleva el registro de la autorización y a quien la autorizó.
    assertThat(
            contar(
                "SELECT count(*) FROM contingencia c JOIN solicitud s ON s.id = c.solicitud_id"
                    + " WHERE s.id = :id AND c.bitacora_id = s.bitacora_id"
                    + " AND c.creado_por = s.resuelto_por",
                solicitud))
        .isEqualTo(1);
    assertThat(contar("SELECT count(*) FROM contingencia WHERE relevo_id = :id", puesto))
        .isEqualTo(1);
    assertThat(
            texto(
                "SELECT count(*) || '/' || sum(horas) FROM hora_extra WHERE agente_id = :id",
                p.id()))
        .isEqualTo("1/" + horas);
  }

  /** Cuántas veces sale el agente en el Mapa: en su punto o entre los que no la mandan. */
  int enElMapa(Cookie admin, String apellidos) throws Exception {
    Respuesta r = leer(admin, "/api/v1/mapa/agentes");
    int veces = 0;
    for (String lista : List.of("agentes", "listaSinUbicacion")) {
      veces +=
          r.<List<Object>>json("$." + lista + "[?(@.agente == '" + apellidos + ", Prueba')]")
              .size();
    }
    return veces;
  }

  boolean enServicio(Persona p, Turnos.TurnoOperativo t) {
    return reportes
        .enServicioDe(p.id(), t.fechaOperativa(), t.turno().name(), turnos.inicio(t), turnos.fin(t))
        .isPresent();
  }

  /** Hace las dos cosas en el mismo instante y devuelve qué respondió cada una. */
  <T> List<T> aLaVez(Callable<T> una, Callable<T> otra) throws Exception {
    ExecutorService hilos = Executors.newFixedThreadPool(2);
    CyclicBarrier salida = new CyclicBarrier(2);
    try {
      List<Future<T>> dos =
          List.of(una, otra).stream()
              .map(
                  que ->
                      hilos.submit(
                          () -> {
                            salida.await(30, TimeUnit.SECONDS);
                            return que.call();
                          }))
              .toList();
      return List.of(dos.get(0).get(60, TimeUnit.SECONDS), dos.get(1).get(60, TimeUnit.SECONDS));
    } finally {
      hilos.shutdownNow();
    }
  }

  // ---------------------------------------------------------------- pruebas

  @Test
  @DisplayName(
      "Autorizado y dentro de la sede no se marca solo: el puesto sigue pendiente, sin horas extras,"
          + " sin salir en el Mapa y sin rondas. Al tocar el botón se cubre y entran las horas; un"
          + " segundo toque no duplica nada")
  void loMarcaElBotonYNoLaUbicacion() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Turnos.TurnoOperativo t = enMedioDelTurno();
    String apellidos = "Se Queda Y Marca";
    Persona p = saliente(admin, "49330001", apellidos, t);
    long puesto = puestoDeUnAusente("49330002", "Marca No Vino Uno", t);
    long solicitud = pedirDoble(sesion("OPERADOR", null), puesto, p, 5);
    Instant fin = turnos.inicio(t).plus(Duration.ofHours(5));
    assertThat(autorizar(admin, solicitud).<String>json("$.mensaje"))
        .contains("hasta las " + HORA.format(fin), "sigue PENDIENTE", "5 h extras");

    Respuesta r = inicio(p);
    assertThat(r.<String>json("$.turno.tipo")).isEqualTo("DOBLE_TURNO");
    assertThat(r.<String>json("$.turno.estado")).isEqualTo("EN_CURSO");
    assertThat(r.<String>json("$.turno.llegada")).isEqualTo("PENDIENTE");
    assertThat(r.<String>json("$.turno.fin")).isEqualTo(fin.toString());
    assertThat(r.<Object>json("$.turno.relevo")).isNull();
    assertThat(r.<Boolean>json("$.turno.equiposPendientes")).isFalse();
    assertThat(r.<Object>json("$.reportes")).isNull();

    // Su celular sigue enviando desde dentro de la sede: eso no dice que se queda.
    for (int i = 0; i < 3; i++) {
      r = ubicarse(p, SEDE, 10);
      assertThat(r.<Integer>json("$.recibido.aceptadas")).isEqualTo(1);
      assertThat(r.<Boolean>json("$.recibido.porMarcar")).isTrue();
      assertThat(r.<Boolean>json("$.recibido.seguir")).isTrue();
      assertThat(r.<String>json("$.recibido.finTurno")).isEqualTo(fin.toString());
      assertThat(r.<Object>json("$.llegada")).isNull();
      assertThat(r.<Object>json("$.reportes")).isNull();
    }
    sinMarcar(puesto, p);
    assertThat(enElMapa(admin, apellidos)).isZero();
    assertThat(enServicio(p, t)).isFalse();

    // Toca el botón.
    r = tocar(p);
    assertThat(r.<String>json("$.codigo")).as(r.cuerpo()).isEqualTo("DENTRO");
    assertThat(r.<String>json("$.mensaje"))
        .contains("doble turno", "hasta las " + HORA.format(fin), "5 h extras");
    marcado(puesto, solicitud, p, 5);
    assertThat(
            contar(
                "SELECT count(*) FROM bitacora WHERE accion = 'DOBLE_TURNO_LLEGADA_APP'"
                    + " AND origen = 'SISTEMA' AND detalle ->> 'solicitud' = CAST(:id AS text)",
                solicitud))
        .isEqualTo(1);
    assertThat(enElMapa(admin, apellidos)).isEqualTo(1);
    assertThat(enServicio(p, t)).isTrue();
    r = inicio(p);
    assertThat(r.<String>json("$.turno.tipo")).isEqualTo("DOBLE_TURNO");
    assertThat(r.<Object>json("$.turno.llegada")).isNull();
    r = ubicarse(p, SEDE, 11);
    assertThat(r.<Boolean>json("$.recibido.porMarcar")).isFalse();
    assertThat(r.<Boolean>json("$.recibido.seguir")).isTrue();
    assertThat(r.<String>json("$.recibido.finTurno")).isEqualTo(fin.toString());

    tocarYQueDiga(p, "YA_VALIDADO");
    marcado(puesto, solicitud, p, 5);
  }

  @Test
  @DisplayName(
      "No se marca con una ubicación recibida antes de autorizarlo, vieja, tardía, imprecisa,"
          + " simulada o de fuera de la sede")
  void conUnaUbicacionDudosaNoSeMarca() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Turnos.TurnoOperativo t = enMedioDelTurno();
    Persona p = saliente(admin, "49330011", "Se Queda Y Duda", t);
    long puesto = puestoDeUnAusente("49330012", "Marca No Vino Dos", t);

    tocarYQueDiga(p, "SIN_PUESTO"); // nadie le pidió quedarse
    long primera = autorizarDoble(admin, puesto, p, 5);
    tocarYQueDiga(p, "SIN_LECTURA"); // todavía no manda ninguna

    // Vieja: de hace 6 minutos.
    enviar(p, lectura(SEDE, 10, Duration.ofMinutes(6), 8, false));
    tocarYQueDiga(p, "SIN_LECTURA");

    // Tardía: el administrador bajó el límite a un minuto y esta llegó con dos de retraso.
    jdbc.sql("UPDATE configuracion SET valor = '1' WHERE clave = 'gps.lectura_tardia_min'")
        .update();
    try {
      enviar(p, lectura(SEDE, 10, Duration.ofMinutes(2), 8, false));
    } finally {
      jdbc.sql("UPDATE configuracion SET valor = '5' WHERE clave = 'gps.lectura_tardia_min'")
          .update();
    }
    tocarYQueDiga(p, "LECTURA_TARDIA");

    enviar(p, lectura(SEDE, 10, Duration.ofSeconds(80), 150, false));
    tocarYQueDiga(p, "GPS_DEBIL");
    enviar(p, lectura(SEDE, 10, Duration.ofSeconds(60), 8, true));
    tocarYQueDiga(p, "UBICACION_SIMULADA");
    enviar(p, lectura(SEDE, 150, Duration.ofSeconds(40), 8, false));
    tocarYQueDiga(p, "FUERA");
    sinMarcar(puesto, p);

    // Buena, pero de antes de que lo autorizaran (se retiró y se autorizó otra vez).
    enviar(p, lectura(SEDE, 10, Duration.ofSeconds(20), 8, false));
    consola(admin, "/api/v1/solicitudes/" + primera + "/retirar", null);
    long segunda = autorizarDoble(admin, puesto, p, 5);
    Respuesta r = tocar(p);
    assertThat(r.<String>json("$.codigo")).as(r.cuerpo()).isEqualTo("SIN_LECTURA");
    assertThat(r.<String>json("$.mensaje")).contains("después de que te autorizaron");
    sinMarcar(puesto, p);

    // Con la siguiente, sí.
    ubicarse(p, SEDE, 10);
    tocarYQueDiga(p, "DENTRO");
    marcado(puesto, segunda, p, 5);
  }

  @Test
  @DisplayName("Estuvo dentro, salió y toca desde la calle: no se marca, vale la última ubicación")
  void desdeLaCalleNoSeMarca() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Turnos.TurnoOperativo t = enMedioDelTurno();
    Persona p = saliente(admin, "49330021", "Se Queda Y Sale", t);
    long puesto = puestoDeUnAusente("49330022", "Marca No Vino Tres", t);
    autorizarDoble(admin, puesto, p, 5);
    enviar(p, lectura(SEDE, 10, Duration.ofMinutes(3), 8, false));
    enviar(p, lectura(SEDE, 300, Duration.ZERO, 8, false));
    Respuesta r = tocar(p);
    assertThat(r.<String>json("$.codigo")).as(r.cuerpo()).isEqualTo("FUERA");
    assertThat(r.<Double>json("$.distanciaM")).isBetween(298.0, 302.0);
    sinMarcar(puesto, p);
  }

  @Test
  @DisplayName(
      "El ingreso propio va primero: con un doble turno sin marcar y su turno en otra sede, desde una"
          + " hora antes la app le muestra el suyo y su llegada es la del suyo; a pocos minutos, su"
          + " celular sigue enviando hasta el fin de SU turno")
  void elIngresoPropioVaPrimero() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    // Faltan 50 minutos para su turno: ya puede marcar su llegada (D265).
    Turnos.TurnoOperativo t = turnoQueTerminaEn(Duration.ofMinutes(50));
    Persona p = saliente(admin, "49330031", "Tiene Su Turno", t);
    long puesto = puestoDeUnAusente("49330032", "Marca No Vino Cuatro", t);
    autorizarDoble(admin, puesto, p, 12);
    long suyo = puesto(programar(p.id(), OTRA_SEDE, Turnos.siguiente(t)));
    Respuesta r = inicio(p);
    assertThat(r.<String>json("$.turno.tipo")).isEqualTo("TITULAR");
    assertThat(r.<String>json("$.turno.estado")).isEqualTo("PROXIMO");
    assertThat(r.<String>json("$.turno.llegada")).isEqualTo("PENDIENTE");
    assertThat(r.<String>json("$.turno.sede"))
        .isEqualTo(
            jdbc.sql("SELECT nombre FROM sede WHERE codigo = :s")
                .param("s", OTRA_SEDE)
                .query(String.class)
                .single());
    // El botón es el de SU turno: lo mide contra su sede, no contra la del doble.
    enviar(p, lectura(OTRA_SEDE, 200, Duration.ofSeconds(60), 8, false));
    r = tocar(p);
    assertThat(r.<String>json("$.codigo")).as(r.cuerpo()).isEqualTo("FUERA");
    assertThat(r.<String>json("$.mensaje")).contains("del punto de tu sede");
    r = ubicarse(p, OTRA_SEDE, 10);
    assertThat(r.<Integer>json("$.recibido.aceptadas")).isEqualTo(1);
    assertThat(r.<Boolean>json("$.recibido.porMarcar")).isFalse();
    assertThat(r.<String>json("$.llegada.codigo")).as(r.cuerpo()).isEqualTo("DENTRO");
    assertThat(estadoDelPuesto(suyo)).isEqualTo("VALIDADO");
    tocarYQueDiga(p, "YA_VALIDADO");
    sinMarcar(puesto, p);

    // Otro agente igual, a 8 minutos de su turno: su llegada se valida sola, como siempre.
    t = turnoQueTerminaEn(Duration.ofMinutes(8));
    Persona q = saliente(admin, "49330033", "Tiene Su Turno Ya", t);
    long puesto2 = puestoDeUnAusente("49330034", "Marca No Vino Cinco", t);
    Turnos.TurnoOperativo siguiente = Turnos.siguiente(t);
    autorizarDoble(admin, puesto2, q, 12);
    long suyo2 = puesto(programar(q.id(), OTRA_SEDE, siguiente));
    r = enviar(q, lectura(OTRA_SEDE, 200, Duration.ofSeconds(60), 8, false));
    assertThat(r.<Boolean>json("$.recibido.porMarcar")).isFalse();
    assertThat(r.<Boolean>json("$.recibido.seguir")).isTrue();
    assertThat(r.<String>json("$.recibido.finTurno")).isEqualTo(turnos.fin(siguiente).toString());
    r = ubicarse(q, OTRA_SEDE, 70);
    assertThat(r.<String>json("$.llegada.codigo")).isEqualTo("DENTRO");
    assertThat(estadoDelPuesto(suyo2)).isEqualTo("VALIDADO");
    sinMarcar(puesto2, q);
  }

  @Test
  @DisplayName(
      "Dos turnos seguidos programados en la misma sede (D267): el segundo se valida solo, como"
          + " siempre; no hay que tocar nada")
  void dosTurnosSeguidosProgramadosSeValidanSolos() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Turnos.TurnoOperativo t = turnoQueTerminaEn(Duration.ofMinutes(8));
    Persona p = persona(admin, "49330041", "Dos Turnos Seguidos");
    validar(puesto(programar(p.id(), SEDE, t)));
    long segundo = puesto(programar(p.id(), SEDE, Turnos.siguiente(t)));
    Respuesta r = ubicarse(p, SEDE, 10);
    assertThat(r.<String>json("$.llegada.codigo")).as(r.cuerpo()).isEqualTo("DENTRO");
    assertThat(estadoDelPuesto(segundo)).isEqualTo("VALIDADO");
  }

  @Test
  @DisplayName(
      "Autorizado sin marcar y llega el titular: su llegada se valida sola, y el otro ya no tiene nada"
          + " que marcar ni horas extras")
  void siLlegaElTitularSeValidaSolo() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Turnos.TurnoOperativo t = enMedioDelTurno();
    Persona p = saliente(admin, "49330051", "Espera Al Titular", t);
    Persona titular = persona(admin, "49330052", "Titular Que Llega Tarde");
    long puesto = puesto(programar(titular.id(), SEDE, t));
    long solicitud = autorizarDoble(admin, puesto, p, 5);
    veElBoton(p);
    Respuesta r = ubicarse(titular, SEDE, 10);
    assertThat(r.<String>json("$.llegada.codigo")).as(r.cuerpo()).isEqualTo("DENTRO");
    assertThat(estadoDelPuesto(puesto)).isEqualTo("VALIDADO");
    assertThat(texto("SELECT ocupante_del_puesto(:id)", puesto))
        .isEqualTo(String.valueOf(titular.id()));

    assertThat(inicio(p).<Object>json("$.turno")).isNull();
    r = ubicarse(p, SEDE, 10);
    assertThat(r.<Integer>json("$.recibido.aceptadas")).isZero();
    assertThat(r.<Boolean>json("$.recibido.seguir")).isFalse();
    tocarYQueDiga(p, "SIN_PUESTO");
    assertThat(contar("SELECT count(*) FROM hora_extra WHERE agente_id = :id", p.id())).isZero();
    // El sistema deja sin efecto la autorización. Quién lo autorizó no cambia.
    revisor.revisar(reloj.instant());
    assertThat(estadoDeLaSolicitud(solicitud)).isEqualTo("SIN_EFECTO");
    assertThat(anotado("DOBLE_TURNO_SIN_MARCAR", solicitud, "El puesto ya se cubrió")).isEqualTo(1);
    assertThat(estadoDelPuesto(puesto)).isEqualTo("VALIDADO");
    assertThat(
            contar(
                "SELECT count(*) FROM solicitud WHERE id = :id AND resuelto_por IS NOT NULL"
                    + " AND resuelto_en IS NOT NULL AND llegada_en IS NULL",
                solicitud))
        .isEqualTo(1);
  }

  @Test
  @DisplayName(
      "Con un retén en camino al mismo puesto cubre el primero que llega: el otro queda libre y sin"
          + " horas")
  void conUnRetenEnCaminoCubreElPrimero() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    Turnos.TurnoOperativo t = enMedioDelTurno();

    // Primero marca quien se queda.
    Persona p = saliente(admin, "49330061", "Gana Al Reten", t);
    long puesto = puestoDeUnAusente("49330062", "Marca No Vino Seis", t);
    Persona reten = persona(admin, "49330063", "Reten Que No Llega");
    long asignacion = programar(reten.id(), null, t);
    long solicitud = pedirDoble(operador, puesto, p, 5);
    consola(
        operador, "/api/v1/relevos/" + puesto + "/reten", "{\"asignacionId\":" + asignacion + "}");
    assertThat(autorizar(admin, solicitud).<String>json("$.mensaje"))
        .contains("También hay un retén en camino");
    ubicarse(p, SEDE, 10);
    tocarYQueDiga(p, "DENTRO");
    marcado(puesto, solicitud, p, 5);
    assertThat(texto("SELECT estado FROM envio_reten WHERE relevo_id = :id", puesto))
        .isEqualTo("SIN_EFECTO");
    assertThat(texto("SELECT estado FROM asignacion WHERE id = :id", asignacion))
        .isEqualTo("PROGRAMADA");
    assertThat(
            contar(
                "SELECT count(*) FROM bitacora WHERE accion = 'RETEN_SIN_LLEGADA'"
                    + " AND origen = 'SISTEMA' AND detalle ->> 'puesto_de' = (SELECT apellidos || ', '"
                    + " || nombres FROM agente g JOIN asignacion a ON a.agente_id = g.id"
                    + " JOIN relevo r ON r.asignacion_id = a.id WHERE r.id = :id)",
                puesto))
        .isEqualTo(1);
    ubicarse(reten, SEDE, 10);
    assertThat(estadoDelPuesto(puesto)).isEqualTo("CUBIERTO_DOBLE_TURNO");

    // Ahora llega primero el retén.
    Persona q = saliente(admin, "49330064", "Pierde Con El Reten", t);
    long puesto2 = puestoDeUnAusente("49330065", "Marca No Vino Siete", t);
    autorizarDoble(admin, puesto2, q, 5);
    consola(
        operador, "/api/v1/relevos/" + puesto2 + "/reten", "{\"asignacionId\":" + asignacion + "}");
    Respuesta r = ubicarse(reten, SEDE, 12);
    assertThat(r.<String>json("$.llegada.codigo")).as(r.cuerpo()).isEqualTo("DENTRO");
    assertThat(estadoDelPuesto(puesto2)).isEqualTo("CUBIERTO_RETEN");
    yaNoLoPuedeMarcar(q);
    assertThat(estadoDelPuesto(puesto2)).isEqualTo("CUBIERTO_RETEN");
    assertThat(contar("SELECT count(*) FROM hora_extra WHERE agente_id = :id", q.id())).isZero();
  }

  @Test
  @DisplayName(
      "Si no se queda, se cubre con otro: al autorizar otro doble turno o un cambio de sede, el"
          + " primero queda sin efecto y su app ya no le muestra el botón")
  void alAutorizarAOtroElPrimeroQuedaSinEfecto() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    Turnos.TurnoOperativo t = enMedioDelTurno();
    Persona p = saliente(admin, "49330071", "Se Fue A Su Casa", t);
    Persona q = saliente(admin, "49330072", "Se Queda En Su Lugar", t);
    long puesto = puestoDeUnAusente("49330073", "Marca No Vino Ocho", t);
    long primera = autorizarDoble(admin, puesto, p, 5);
    veElBoton(p);

    // Pedir otro no cambia nada; autorizarlo, sí.
    long segunda = pedirDoble(operador, puesto, q, 4);
    assertThat(estadoDeLaSolicitud(primera)).isEqualTo("AUTORIZADA");
    assertThat(autorizar(admin, segunda).<String>json("$.mensaje"))
        .contains("El doble turno autorizado de Se Fue A Su Casa, Prueba quedó sin efecto.");
    assertThat(estadoDeLaSolicitud(primera)).isEqualTo("SIN_EFECTO");
    assertThat(
            contar(
                "SELECT count(*) FROM bitacora WHERE accion = 'DOBLE_TURNO_SIN_MARCAR'"
                    + " AND detalle ->> 'solicitud' = CAST(:id AS text)",
                primera))
        .isEqualTo(1);
    yaNoLoPuedeMarcar(p);
    veElBoton(q);

    // Ahora viene alguien de otra sede.
    long origen = puesto(programar(agente("49330074", "Viene De Apoyo"), SEDE_DE_APOYO, t));
    validar(origen);
    validar(puesto(programar(agente("49330075", "Se Queda En Apoyo"), SEDE_DE_APOYO, t)));
    consola(
        operador,
        "/api/v1/relevos/" + puesto + "/cambio-sede",
        "{\"relevoOrigenId\":" + origen + ",\"motivo\":\"El que se quedaba ya se fue\"}");
    long tercera =
        jdbc.sql("SELECT max(id) FROM solicitud WHERE relevo_id = :r")
            .param("r", puesto)
            .query(Long.class)
            .single();
    assertThat(autorizar(admin, tercera).<String>json("$.mensaje"))
        .contains("El doble turno autorizado de Se Queda En Su Lugar, Prueba quedó sin efecto.");
    assertThat(estadoDeLaSolicitud(segunda)).isEqualTo("SIN_EFECTO");
    yaNoLoPuedeMarcar(q);
    sinMarcar(puesto, p);
    sinMarcar(puesto, q);
  }

  @Test
  @DisplayName(
      "Un doble turno autorizado sin marcar lo retira quien lo pidió o el supervisor de la zona; otro"
          + " operador o el supervisor de otra zona, no; ya marcado, nadie. Después se puede pedir otra"
          + " vez a la misma persona")
  void seRetiraMientrasNoLoMarque() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie quienPide = sesion("OPERADOR", null);
    Cookie supervisor = sesion("SUPERVISOR", "CENTRO");
    Turnos.TurnoOperativo t = enMedioDelTurno();
    Persona p = saliente(admin, "49330081", "Le Retiran El Doble", t);
    long puesto = puestoDeUnAusente("49330082", "Marca No Vino Nueve", t);

    long primera = pedirDoble(quienPide, puesto, p, 5);
    autorizar(admin, primera);
    String ruta = "/api/v1/solicitudes/" + primera + "/retirar";
    assertThat(intentar(sesion("OPERADOR", null), ruta, null).estado()).isEqualTo(403);
    assertThat(intentar(sesion("SUPERVISOR", "SUR"), ruta, null).estado()).isEqualTo(403);
    // La consola muestra «Retirar» solo a quien puede.
    String puedo = "$.solicitudes[?(@.solicitud.id == " + primera + ")].puedoRetirar";
    assertThat(leer(quienPide, "/api/v1/solicitudes").<List<Boolean>>json(puedo))
        .containsExactly(true);
    assertThat(leer(supervisor, "/api/v1/solicitudes").<List<Boolean>>json(puedo))
        .containsExactly(true);
    assertThat(leer(sesion("OPERADOR", null), "/api/v1/solicitudes").<List<Boolean>>json(puedo))
        .containsExactly(false);

    assertThat(consola(quienPide, ruta, null).<String>json("$.mensaje"))
        .contains("Doble turno retirado", "sigue pendiente");
    assertThat(estadoDeLaSolicitud(primera)).isEqualTo("SIN_EFECTO");
    yaNoLoPuedeMarcar(p);
    assertThat(intentar(quienPide, ruta, null).estado()).isEqualTo(409);

    // Se pide otra vez para la misma persona, y ahora lo retira el supervisor de la zona.
    long segunda = pedirDoble(quienPide, puesto, p, 5);
    autorizar(admin, segunda);
    veElBoton(p);
    consola(supervisor, "/api/v1/solicitudes/" + segunda + "/retirar", null);
    sinMarcar(puesto, p);

    // A la tercera se queda y marca: ya no se retira.
    long tercera = pedirDoble(quienPide, puesto, p, 5);
    autorizar(admin, tercera);
    ubicarse(p, SEDE, 10);
    tocarYQueDiga(p, "DENTRO");
    assertThat(intentar(quienPide, "/api/v1/solicitudes/" + tercera + "/retirar", null).estado())
        .isEqualTo(409);
    marcado(puesto, tercera, p, 5);
  }

  @Test
  @DisplayName(
      "Regla 8: mientras no marca, con el GPS débil o sin ubicación su celular sigue (puede estar bajo"
          + " techo); con la primera ubicación que prueba que se fue, deja de enviar")
  void siSeFueSuCelularDejaDeEnviar() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Turnos.TurnoOperativo t = enMedioDelTurno();
    Persona p = saliente(admin, "49330091", "Se Va Sin Marcar", t);
    long puesto = puestoDeUnAusente("49330092", "Marca No Vino Diez", t);
    autorizarDoble(admin, puesto, p, 5);
    String fin = turnos.inicio(t).plus(Duration.ofHours(5)).toString();

    // GPS débil, aunque el punto caiga lejos: no prueba nada (regla 3).
    Respuesta r = enviar(p, lectura(SEDE, 400, Duration.ofSeconds(50), 150, false));
    assertThat(r.<Boolean>json("$.recibido.seguir")).isTrue();
    assertThat(r.<String>json("$.recibido.finTurno")).isEqualTo(fin);
    // Solo el estado del celular, sin ninguna ubicación.
    r =
        app(
            post("/api/app/v1/lecturas"),
            p.secreto(),
            "{\"lecturas\":[],\"celular\":{\"gpsActivo\":true,\"permiso\":\"PRECISA\","
                + "\"ahorroBateria\":false,\"version\":\"0.6.17\"}}");
    assertThat(r.<Boolean>json("$.recibido.seguir")).isTrue();
    assertThat(r.<Boolean>json("$.recibido.porMarcar")).isTrue();

    // Vale lo que prueba la ÚLTIMA de cada envío: salió un momento y volvió.
    r =
        enviar(
            p,
            lectura(SEDE, 300, Duration.ofSeconds(40), 8, false),
            lectura(SEDE, 10, Duration.ofSeconds(20), 8, false));
    assertThat(r.<Integer>json("$.recibido.aceptadas")).isEqualTo(2);
    assertThat(r.<Boolean>json("$.recibido.seguir")).isTrue();

    // Está fuera de la sede: el celular deja de enviar desde esta misma respuesta.
    r = ubicarse(p, SEDE, 300);
    assertThat(r.<Integer>json("$.recibido.aceptadas")).isEqualTo(1);
    assertThat(r.<Boolean>json("$.recibido.porMarcar")).isTrue();
    assertThat(r.<Boolean>json("$.recibido.seguir")).isFalse();
    assertThat(r.<Object>json("$.recibido.finTurno")).isNull();
    assertThat(lecturas(p)).isEqualTo(4);
    // Ninguna alerta: todavía no estaba de turno.
    assertThat(contar("SELECT count(*) FROM alerta WHERE agente_id = :id", p.id())).isZero();
    sinMarcar(puesto, p);
    veElBoton(p); // si vuelve a la sede, lo puede marcar
  }

  @Test
  @DisplayName(
      "Regla 8: de quien ya está en su casa y no marcó no se guarda una ubicación detrás de otra"
          + " aunque su app vuelva a empezar, y con el GPS débil también deja de enviar. Si vuelve a"
          + " la sede, marca")
  void deQuienYaEstaEnSuCasaNoSeGuardaUnaTrasOtra() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Turnos.TurnoOperativo t = enMedioDelTurno();
    Persona p = saliente(admin, "49330491", "Ya Esta En Su Casa", t);
    long puesto = puestoDeUnAusente("49330492", "Marca Nadie Vino Once", t);
    autorizarDoble(admin, puesto, p, 5);

    // Bajo techo en su casa, a 9 km: imprecisa, pero ni con todo su margen está en la sede.
    Respuesta r = enviar(p, lectura(SEDE, 9_000, Duration.ofSeconds(50), 150, false));
    assertThat(r.<Integer>json("$.recibido.aceptadas")).isEqualTo(1);
    assertThat(r.<Boolean>json("$.recibido.porMarcar")).isTrue();
    assertThat(r.<Boolean>json("$.recibido.seguir")).isFalse();
    assertThat(r.<Object>json("$.recibido.finTurno")).isNull();

    // La app vuelve a empezar: no se guarda otra tan seguida, y sigue diciéndole que pare.
    for (int i = 0; i < 3; i++) {
      r = ubicarse(p, SEDE, 9_000);
      assertThat(r.<Integer>json("$.recibido.aceptadas")).isZero();
      assertThat(r.<Integer>json("$.recibido.descartadas")).isEqualTo(1);
      assertThat(r.<Boolean>json("$.recibido.seguir")).isFalse();
    }
    assertThat(lecturas(p)).isEqualTo(1);

    // La de la red a 3 km puede equivocarse en todo eso: no prueba que se fue y se guarda.
    String red = lectura(SEDE, 3_000, Duration.ZERO, 150, false).replace("\"gps\"", "\"network\"");
    r = enviar(p, red);
    assertThat(r.<Integer>json("$.recibido.aceptadas")).isEqualTo(1);
    assertThat(r.<Boolean>json("$.recibido.seguir")).isTrue();

    // Dentro de la sede y bajo techo, el Wi-Fi puede decir que está a 250 m con ±20: una sola no
    // lo prueba (D246) y su celular sigue buscando el GPS. Varias seguidas, sí.
    for (int i = 1; i <= 4; i++) {
      red = lectura(SEDE, 250, Duration.ZERO, 20, false).replace("\"gps\"", "\"network\"");
      r = enviar(p, red);
      assertThat(r.<Integer>json("$.recibido.aceptadas")).isEqualTo(1);
      assertThat(r.<Boolean>json("$.recibido.seguir")).as("número " + i).isEqualTo(i < 4);
    }

    // Tampoco una que el celular marcó como simulada (regla 3).
    r = enviar(p, lectura(SEDE, 9_000, Duration.ZERO, 8, true));
    assertThat(r.<Integer>json("$.recibido.aceptadas")).isEqualTo(1);
    assertThat(r.<Boolean>json("$.recibido.seguir")).isTrue();
    sinMarcar(puesto, p);

    // Regresó: su ubicación en la sede se guarda siempre, y marca.
    r = enviar(p, lectura(SEDE, 9_000, Duration.ofSeconds(1), 8, false));
    assertThat(r.<Integer>json("$.recibido.aceptadas")).isZero();
    r = ubicarse(p, SEDE, 10);
    assertThat(r.<Integer>json("$.recibido.aceptadas")).isEqualTo(1);
    assertThat(r.<Boolean>json("$.recibido.seguir")).isTrue();
    tocarYQueDiga(p, "DENTRO");
    assertThat(estadoDelPuesto(puesto)).isEqualTo("CUBIERTO_DOBLE_TURNO");

    // Ya marcado está de turno: se guarda todo, también lejos, y salta la alerta como siempre.
    r = enviar(p, lectura(SEDE, 9_000, Duration.ZERO, 8, false));
    assertThat(r.<Integer>json("$.recibido.aceptadas")).isEqualTo(1);
    assertThat(r.<Boolean>json("$.recibido.seguir")).isTrue();
  }

  @Test
  @DisplayName(
      "Una emergencia o una ocurrencia de quien todavía no marca sale con la sede del doble turno")
  void laEmergenciaSinMarcarSaleConSuSede() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Turnos.TurnoOperativo t = enMedioDelTurno();
    Persona p = saliente(admin, "49330101", "Pide Ayuda", t);
    jdbc.sql(
            "UPDATE agente SET sede_id = (SELECT id FROM sede WHERE codigo = :s),"
                + " turno = 'NOCTURNO' WHERE id = :id")
        .param("s", OTRA_SEDE)
        .param("id", p.id())
        .update();
    long puesto = puestoDeUnAusente("49330102", "Marca No Vino Once", t);
    autorizarDoble(admin, puesto, p, 5);
    for (String tipo : List.of("emergencia", "ocurrencias")) {
      String uuid = UUID.randomUUID().toString();
      app(
          post("/api/app/v1/" + tipo),
          p.secreto(),
          "{\"uuid\":\""
              + uuid
              + "\",\"texto\":\"Necesito apoyo en la puerta\",\"fotos\":0,\"horaCelular\":\""
              + reloj.instant()
              + "\"}");
      assertThat(
              jdbc.sql(
                      "SELECT s.codigo FROM novedad n JOIN sede s ON s.id = n.sede_id"
                          + " WHERE n.uuid = :u")
                  .param("u", UUID.fromString(uuid))
                  .query(String.class)
                  .single())
          .as(tipo)
          .isEqualTo(SEDE);
    }
  }

  @Test
  @DisplayName(
      "Un puesto que volvió a pendiente porque terminó un doble turno: las horas de otro se cuentan"
          + " desde que se pide y no pasan de las que le quedan al turno")
  void lasHorasDeUnPuestoReabiertoSeCuentanDesdeQueSePide() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    // Al turno le quedan 2 horas y 40 minutos: como máximo 3, que se cortan al final del turno.
    Turnos.TurnoOperativo t = turnoQueTerminaEn(Duration.ofMinutes(160));
    Persona p = saliente(admin, "49330111", "Dobla Dos Veces", t);
    long puesto = puestoDeUnAusente("49330112", "Marca No Vino Doce", t);
    long sinApp = agente("49330113", "No Tiene La App");
    programar(sinApp, SEDE, Turnos.anterior(t));
    String opciones = "/api/v1/relevos/" + puesto + "/opciones";
    Respuesta r = leer(operador, opciones);
    assertThat(r.<Integer>json("$.horasMax")).isEqualTo(12);
    assertThat(r.<Boolean>json("$.desdeAhora")).isFalse();
    // La lista avisa quién no tiene la app: no podría marcarlo.
    String detalle = "$.salientes[?(@.agenteId == %d)].detalle";
    assertThat(r.<List<String>>json(detalle.formatted(p.id())))
        .containsExactly("Salió de esta sede el turno anterior");
    assertThat(r.<List<String>>json(detalle.formatted(sinApp)))
        .containsExactly("Salió de esta sede el turno anterior · SIN APP: no podrá marcar");
    long primera = autorizarDoble(admin, puesto, p, 4);
    ubicarse(p, SEDE, 10);
    tocarYQueDiga(p, "DENTRO");
    marcado(puesto, primera, p, 4);

    // Terminó y el puesto volvió a pendiente.
    jdbc.sql("UPDATE solicitud SET termino_en = now() WHERE id = :id")
        .param("id", primera)
        .update();
    jdbc.sql(
            "UPDATE relevo SET estado = 'PENDIENTE', lectura_id = NULL, distancia_m = NULL,"
                + " fase_al_validar = NULL, validado_por = NULL, validado_en = NULL,"
                + " validado_por_sistema = false, version = version + 1 WHERE id = :id")
        .param("id", puesto)
        .update();
    assertThat(operacion.doblesTerminados(t.fechaOperativa(), t.turno().name()))
        .anySatisfy(
            d -> {
              assertThat(d.relevoId()).isEqualTo(puesto);
              assertThat(d.agente()).isEqualTo("Dobla Dos Veces, Prueba");
              assertThat(d.horas()).isEqualTo(4);
              assertThat(d.anulado()).isFalse();
            });

    r = leer(operador, opciones);
    assertThat(r.<Integer>json("$.horasMax")).isEqualTo(3);
    assertThat(r.<Boolean>json("$.desdeAhora")).isTrue();
    List<Integer> salientes = r.json("$.salientes[*].agenteId");
    assertThat(salientes).contains((int) p.id());
    r =
        intentar(
            operador,
            "/api/v1/relevos/" + puesto + "/doble-turno",
            "{\"agenteId\":" + p.id() + ",\"horas\":4}");
    assertThat(r.estado()).isEqualTo(409);
    assertThat(r.cuerpo()).contains("Al turno le quedan 3 h: pide como máximo 3.");
    long segunda = pedirDoble(operador, puesto, p, 3);
    assertThat(autorizar(admin, segunda).<String>json("$.mensaje"))
        .contains("hasta las " + HORA.format(turnos.fin(t)));
    ubicarse(p, SEDE, 12);
    tocarYQueDiga(p, "DENTRO");
    // Los dos tramos quedan en pie y el puesto sale una sola vez en el tablero.
    assertThat(
            texto(
                "SELECT count(*) || '/' || sum(horas) FROM hora_extra WHERE agente_id = :id",
                p.id()))
        .isEqualTo("2/7");
    r =
        leer(
            operador, "/api/v1/tablero?fecha=" + t.fechaOperativa() + "&turno=" + t.turno().name());
    assertThat(
            r.<List<String>>json(
                "$.sedes[*].puestos[?(@.relevoId == " + puesto + ")].coberturaAgente"))
        .containsExactly("Dobla Dos Veces, Prueba");
  }

  @Test
  @DisplayName(
      "Cobertura por horas (D121): en la misma sede donde acaba de trabajar no se valida sola, tiene"
          + " que tocar el botón; en otra sede se valida sola al llegar, como siempre")
  void laCoberturaEnSuMismaSedeTambienSeMarca() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Turnos.TurnoOperativo t = enMedioDelTurno();
    for (String donde : List.of(SEDE, OTRA_SEDE)) {
      boolean misma = donde.equals(SEDE);
      Persona p =
          persona(admin, misma ? "49330121" : "49330122", misma ? "Cubre Ahi" : "Cubre En Otra");
      validar(puesto(programar(p.id(), SEDE, Turnos.anterior(t))));
      long cobertura =
          jdbc.sql(
                  "INSERT INTO cobertura (sede_id, zona_id, fecha_operativa, turno, agente_id,"
                      + " motivo, horas, solicitado_por) SELECT id, zona_id, :f, :t, :a,"
                      + " 'Falta un agente en la sede', 12, (SELECT min(id) FROM usuario)"
                      + " FROM sede WHERE codigo = :s RETURNING id")
              .param("f", t.fechaOperativa())
              .param("t", t.turno().name())
              .param("a", p.id())
              .param("s", donde)
              .query(Long.class)
              .single();
      long asignacion = programar(p.id(), donde, t);
      jdbc.sql(
              "UPDATE cobertura SET estado = 'AUTORIZADA', asignacion_id = :a,"
                  + " resuelto_por = (SELECT min(id) FROM usuario) WHERE id = :c")
          .param("a", asignacion)
          .param("c", cobertura)
          .update();
      long puesto = puesto(asignacion);
      Respuesta r = ubicarse(p, donde, 10);
      if (misma) {
        assertThat(r.<Object>json("$.llegada")).isNull();
        assertThat(estadoDelPuesto(puesto)).isEqualTo("PENDIENTE");
        tocarYQueDiga(p, "DENTRO");
      } else {
        assertThat(r.<String>json("$.llegada.codigo")).as(r.cuerpo()).isEqualTo("DENTRO");
      }
      assertThat(estadoDelPuesto(puesto)).isEqualTo("VALIDADO");
    }
  }

  @Test
  @DisplayName(
      "Dos a la vez: tocar dos veces, tocar mientras autorizan a otro y tocar mientras confirman al"
          + " retén: gana uno solo, nadie se queda trabado y no sobra ninguna hora extra")
  void dosALaVezGanaUnoSolo() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    Turnos.TurnoOperativo t = enMedioDelTurno();
    for (int i = 0; i < 3; i++) {
      String dni = "493302" + i;

      // Toca dos veces.
      Persona p = saliente(admin, dni + "1", "Toca Dos Veces " + dni, t);
      long puesto = puestoDeUnAusente(dni + "2", "Ausente A " + dni, t);
      long solicitud = autorizarDoble(admin, puesto, p, 5);
      ubicarse(p, SEDE, 10);
      assertThat(aLaVez(() -> tocar(p), () -> tocar(p)))
          .extracting(r -> r.<String>json("$.codigo"))
          .containsExactlyInAnyOrder("DENTRO", "YA_VALIDADO");
      marcado(puesto, solicitud, p, 5);

      // Toca mientras el administrador autoriza a otro para ese puesto.
      Persona q = saliente(admin, dni + "3", "Toca A La Vez " + dni, t);
      Persona otro = saliente(admin, dni + "4", "Lo Autorizan A La Vez " + dni, t);
      long puesto2 = puestoDeUnAusente(dni + "5", "Ausente B " + dni, t);
      long suya = autorizarDoble(admin, puesto2, q, 5);
      long delOtro = pedirDoble(operador, puesto2, otro, 5);
      ubicarse(q, SEDE, 10);
      List<Respuesta> dos =
          aLaVez(
              () -> tocar(q),
              () -> intentar(admin, "/api/v1/solicitudes/" + delOtro + "/autorizar", null));
      if ("DENTRO".equals(dos.get(0).<String>json("$.codigo"))) {
        assertThat(dos.get(1).estado()).as(dos.get(1).cuerpo()).isEqualTo(409);
        marcado(puesto2, suya, q, 5);
        assertThat(estadoDeLaSolicitud(delOtro)).isEqualTo("SIN_EFECTO");
      } else {
        assertThat(dos.get(0).<String>json("$.codigo")).isEqualTo("SIN_PUESTO");
        assertThat(dos.get(1).estado()).as(dos.get(1).cuerpo()).isEqualTo(200);
        sinMarcar(puesto2, q);
        assertThat(estadoDeLaSolicitud(suya)).isEqualTo("SIN_EFECTO");
        veElBoton(otro);
      }

      // Toca mientras el operador confirma la llegada del retén.
      Persona r = saliente(admin, dni + "6", "Toca Con El Reten " + dni, t);
      long puesto3 = puestoDeUnAusente(dni + "7", "Ausente C " + dni, t);
      long reten = agente(dni + "8", "Reten A La Vez " + dni);
      long asignacion = programar(reten, null, t);
      long delReten = autorizarDoble(admin, puesto3, r, 5);
      consola(
          operador,
          "/api/v1/relevos/" + puesto3 + "/reten",
          "{\"asignacionId\":" + asignacion + "}");
      ubicarse(r, SEDE, 10);
      double[] punto =
          jdbc.sql("SELECT latitud, longitud FROM sede WHERE codigo = :s")
              .param("s", SEDE)
              .query((rs, n) -> new double[] {rs.getDouble(1), rs.getDouble(2)})
              .single();
      ubicacion.registrar(
          UUID.randomUUID(), reten, punto[0], punto[1], 8, 80, reloj.instant(), "SIMULADOR");
      dos =
          aLaVez(
              () -> tocar(r),
              () -> intentar(operador, "/api/v1/relevos/" + puesto3 + "/llegada", null));
      if ("DENTRO".equals(dos.get(0).<String>json("$.codigo"))) {
        marcado(puesto3, delReten, r, 5);
        assertThat(dos.get(1).estado()).as(dos.get(1).cuerpo()).isEqualTo(409);
      } else {
        assertThat(dos.get(0).<String>json("$.codigo")).isEqualTo("SIN_PUESTO");
        assertThat(dos.get(1).estado()).as(dos.get(1).cuerpo()).isEqualTo(200);
        assertThat(estadoDelPuesto(puesto3)).isEqualTo("CUBIERTO_RETEN");
        assertThat(contar("SELECT count(*) FROM hora_extra WHERE agente_id = :id", r.id()))
            .isZero();
      }
      assertThat(contar("SELECT count(*) FROM contingencia WHERE relevo_id = :id", puesto3))
          .isEqualTo(1);
    }
  }

  // ---------------------------------------------------------------- terminar y volver a pendiente

  @Test
  @DisplayName(
      "Al terminar las horas autorizadas el puesto vuelve a pendiente: la sede sale «sin relevo», con"
          + " quién lo cubrió y hasta cuándo en la consola y en el parte. Su historia no cambia, y"
          + " mirarlo otra vez no hace nada")
  void alTerminarSusHorasElPuestoVuelveAPendiente() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Escena e = conUnasHoras();
    String sede = sedeNueva(admin, "DOBLE QUE TERMINA", 1);
    String nombre = "Termina Sus Horas, Prueba";
    Persona p = saliente(admin, "49330131", "Termina Sus Horas", sede, e.turno());
    long puesto = puestoDeUnAusente("49330132", "Marca No Vino Trece", sede, e.turno());

    // Autorizado y sin marcar: la consola dice hasta cuándo y deja retirarlo a quien puede.
    long solicitud = autorizarDoble(admin, puesto, p, e.horas());
    String hasta = HORA.format(turnos.inicio(e.turno()).plus(Duration.ofHours(e.horas())));
    String enCurso = "$.sedes[*].puestos[?(@.relevoId == " + puesto + ")].solicitud";
    String tablero =
        "/api/v1/tablero?fecha=" + e.turno().fechaOperativa() + "&turno=" + e.turno().turno();
    Respuesta r = leer(admin, tablero);
    assertThat(r.<List<String>>json(enCurso + ".hasta")).containsExactly(hasta);
    assertThat(r.<List<Boolean>>json(enCurso + ".puedoRetirar")).containsExactly(true);
    assertThat(
            leer(sesion("SUPERVISOR", "SUR"), tablero)
                .<List<Boolean>>json(enCurso + ".puedoRetirar"))
        .containsExactly(false);
    assertThat(enElTablero(admin, sede, e.turno()))
        .containsEntry("estado", "SIN_RELEVO")
        .containsEntry("listos", 0);

    ubicarse(p, sede, 10);
    tocarYQueDiga(p, "DENTRO");
    revisor.revisar(reloj.instant());
    marcado(puesto, solicitud, p, e.horas()); // todavía le falta media hora
    r = leer(admin, tablero);
    assertThat(r.<List<String>>json(enCurso + ".hasta")).containsExactly(hasta);
    assertThat(r.<List<Boolean>>json(enCurso + ".puedoRetirar")).containsExactly(false);
    assertThat(enElTablero(admin, sede, e.turno()))
        .containsEntry("estado", "CUBIERTA")
        .containsEntry("dobles", List.of());
    String fecha = e.turno().fechaOperativa().toString();
    String marcados = "$.turnos[?(@.turno == '" + e.turno().turno() + "')].doblesTurnos";
    List<Integer> dobles = leer(admin, "/api/v1/parte?fecha=" + fecha).json(marcados);
    String sinRelevo = "$.sinRelevo[?(@.agente == 'Marca No Vino Trece, Prueba')].detalle";
    assertThat(leer(admin, "/api/v1/parte?fecha=" + fecha).<List<String>>json(sinRelevo)).isEmpty();

    Instant fin = pasanLasHoras(e, puesto);
    String historia = historia(solicitud);
    revisor.revisar(reloj.instant());
    otraVezPendiente(puesto);
    assertThat(historia(solicitud)).isEqualTo(historia);
    assertThat(
            jdbc.sql("SELECT termino_en FROM solicitud WHERE id = :id")
                .param("id", solicitud)
                .query((rs, n) -> rs.getTimestamp(1).toInstant())
                .single())
        .isEqualTo(fin);
    String motivo = "Terminaron las horas autorizadas";
    assertThat(anotado("DOBLE_TURNO_TERMINADO", solicitud, motivo)).isEqualTo(1);

    // En la consola: una sola tarjeta, pendiente, y quién lo cubrió.
    Map<String, Object> s = enElTablero(admin, sede, e.turno());
    assertThat(s).containsEntry("estado", "SIN_RELEVO").containsEntry("listos", 0);
    r = leer(admin, tablero);
    String tarjeta = "$.sedes[*].puestos[?(@.relevoId == " + puesto + ")]";
    assertThat(r.<List<String>>json(tarjeta + ".estado")).containsExactly("PENDIENTE");
    assertThat(r.<List<Object>>json(tarjeta + ".coberturaAgente")).containsExactly((Object) null);
    assertThat(r.<List<Object>>json(tarjeta + ".solicitud")).containsExactly((Object) null);
    String suyo = "$.sedes[?(@.codigo == '" + sede + "')].dobles[*]";
    assertThat(r.<List<Integer>>json(suyo + ".relevoId")).containsExactly((int) puesto);
    assertThat(r.<List<String>>json(suyo + ".agente")).containsExactly(nombre);
    assertThat(r.<List<String>>json(suyo + ".hasta")).containsExactly(HORA.format(fin));
    assertThat(r.<List<Integer>>json(suyo + ".horas")).containsExactly(e.horas());

    // En el parte: sin relevo, con quién lo cubrió; y el doble turno sigue contando.
    r = leer(admin, "/api/v1/parte?fecha=" + fecha);
    assertThat(r.<List<String>>json(sinRelevo))
        .containsExactly("Lo cubrió " + nombre + " en doble turno hasta las " + HORA.format(fin));
    assertThat(r.<List<Integer>>json(marcados)).isEqualTo(dobles);

    // Su app: ya no está de turno.
    assertThat(inicio(p).<Object>json("$.turno")).isNull();
    r = ubicarse(p, sede, 10);
    assertThat(r.<Integer>json("$.recibido.aceptadas")).isZero();
    assertThat(r.<Boolean>json("$.recibido.seguir")).isFalse();
    tocarYQueDiga(p, "SIN_PUESTO");

    assertThat(revisor.revisar(reloj.instant())).isZero();
    otraVezPendiente(puesto);
    assertThat(historia(solicitud)).isEqualTo(historia);
    assertThat(anotado("DOBLE_TURNO_TERMINADO", solicitud, motivo)).isEqualTo(1);
  }

  @Test
  @DisplayName(
      "Autorizado y nunca marcado: al pasar sus horas la autorización queda sin efecto, con quién la"
          + " dio, y el puesto sigue pendiente. En el parte no cuenta como doble turno")
  void sinMarcarQuedaSinEfectoAlPasarSusHoras() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Escena e = conUnasHoras();
    Persona p = saliente(admin, "49330141", "Nunca Marca", e.turno());
    long puesto = puestoDeUnAusente("49330142", "Marca No Vino Catorce", e.turno());
    String parte = "/api/v1/parte?fecha=" + e.turno().fechaOperativa();
    String marcados = "$.turnos[?(@.turno == '" + e.turno().turno() + "')].doblesTurnos";
    List<Integer> antes = leer(admin, parte).json(marcados);
    long solicitud = autorizarDoble(admin, puesto, p, e.horas());
    assertThat(leer(admin, parte).<List<Integer>>json(marcados)).isEqualTo(antes);
    revisor.revisar(reloj.instant());
    veElBoton(p); // todavía le falta media hora: lo puede marcar
    String quien = "SELECT resuelto_por || '/' || urgente FROM solicitud WHERE id = :id";
    String autorizo = texto(quien, solicitud);

    pasanLasHoras(e, puesto);
    revisor.revisar(reloj.instant());
    assertThat(estadoDeLaSolicitud(solicitud)).isEqualTo("SIN_EFECTO");
    assertThat(texto(quien, solicitud)).isEqualTo(autorizo);
    assertThat(anotado("DOBLE_TURNO_SIN_MARCAR", solicitud, "Pasaron sus horas sin que marcara"))
        .isEqualTo(1);
    sinMarcar(puesto, p);
    yaNoLoPuedeMarcar(p);
  }

  @Test
  @DisplayName(
      "No se vuelve a abrir el puesto de quien dobla hasta el fin del turno, ni el de quien ya entregó"
          + " su puesto a su relevo; el de otro, en ese mismo momento, sí")
  void noSeReabreSiLlegaAlFinDelTurnoOSiEntrego() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    // Empezó hace hora y media: dos horas terminan 10 minutos antes que el turno.
    Turnos.TurnoOperativo t = turnoQueTerminaEn(Duration.ofMinutes(40));
    Persona completo = saliente(admin, "49330151", "Dobla Hasta El Final", t);
    Persona entrega = saliente(admin, "49330152", "Dobla Y Entrega", t);
    Persona otro = saliente(admin, "49330153", "Dobla Dos Horas", t);
    long puesto1 = puestoDeUnAusente("49330154", "Marca No Vino Quince", t);
    long puesto2 = puestoDeUnAusente("49330155", "Marca No Vino Dieciseis", t);
    long puesto3 = puestoDeUnAusente("49330156", "Marca No Vino Diecisiete", t);
    long s1 = autorizarYMarcar(admin, puesto1, completo, SEDE, 12);
    long s2 = autorizarDoble(admin, puesto2, entrega, 2);
    enviar(entrega, lectura(SEDE, 10, Duration.ofSeconds(90), 8, false));
    enviar(entrega, lectura(SEDE, 11, Duration.ZERO, 8, false));
    tocarYQueDiga(entrega, "DENTRO");
    long s3 = autorizarYMarcar(admin, puesto3, otro, SEDE, 2);

    // Llega quien releva en el turno siguiente, y «Dobla Y Entrega» se va.
    long relevo = puestoDeUnAusente("49330157", "Llega A Relevarlo", Turnos.siguiente(t));
    jdbc.sql(
            "INSERT INTO salida_por_relevo (saliente_id, entrante_id, agente_id, sede_id,"
                + " fecha_operativa, turno, relevo_llego_en, salida_en) SELECT s.id, e.id, :a,"
                + " s.sede_id, s.fecha_operativa, s.turno, e.validado_en, now()"
                + " FROM relevo s, relevo e WHERE s.id = :s AND e.id = :e")
        .param("a", entrega.id())
        .param("s", puesto2)
        .param("e", validado(relevo))
        .update();

    // Un minuto después de esas dos horas, y al final del turno.
    revisor.revisar(turnos.inicio(t).plus(Duration.ofMinutes(121)));
    assertThat(estadoDelPuesto(puesto3)).isEqualTo("PENDIENTE");
    revisor.revisar(turnos.fin(t).minusSeconds(1));
    for (long[] x : new long[][] {{puesto1, s1}, {puesto2, s2}}) {
      assertThat(estadoDelPuesto(x[0])).isEqualTo("CUBIERTO_DOBLE_TURNO");
      assertThat(
              contar(
                  "SELECT count(*) FROM solicitud WHERE id = :id AND termino_en IS NULL"
                      + " AND estado = 'AUTORIZADA'",
                  x[1]))
          .isEqualTo(1);
    }
    assertThat(anotado("DOBLE_TURNO_TERMINADO", s3, "Terminaron las horas autorizadas"))
        .isEqualTo(1);

    // Pasado el turno, tampoco se tocan los que ya no se pueden cubrir.
    revisor.revisar(turnos.fin(t).plusSeconds(60));
    assertThat(estadoDelPuesto(puesto1)).isEqualTo("CUBIERTO_DOBLE_TURNO");
    assertThat(estadoDelPuesto(puesto2)).isEqualTo("CUBIERTO_DOBLE_TURNO");
  }

  private long validado(long relevo) {
    validar(relevo);
    return relevo;
  }

  @Test
  @DisplayName(
      "Autorizado a quedarse en el turno siguiente, pero sin marcar: si se va y ya llegó quien lo"
          + " releva, entregó su puesto como cualquiera y no salta «salió de su puesto»")
  void sinMarcarEntregaSuPuestoComoCualquiera() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Turnos.TurnoOperativo t = turnoQueTerminaEn(Duration.ofMinutes(40));
    Persona p = persona(admin, "49330361", "Al Final Se Va");
    long suyo = validado(puesto(programar(p.id(), SEDE, t)));
    long solicitud =
        autorizarDoble(
            admin,
            puestoDeUnAusente("49330362", "Marca No Vino Veinticuatro", Turnos.siguiente(t)),
            p,
            4);
    validar(puestoDeUnAusente("49330363", "Llega A Relevar Al Que Se Va", Turnos.siguiente(t)));
    enviar(p, lectura(SEDE, 10, Duration.ofSeconds(100), 8, false));
    enviar(p, lectura(SEDE, 300, Duration.ofSeconds(40), 8, false));
    ubicarse(p, SEDE, 320);
    assertThat(contar("SELECT count(*) FROM salida_por_relevo WHERE saliente_id = :id", suyo))
        .isEqualTo(1);
    assertThat(contar("SELECT count(*) FROM alerta WHERE agente_id = :id", p.id())).isZero();
    assertThat(estadoDeLaSolicitud(solicitud)).isEqualTo("AUTORIZADA");
  }

  @Test
  @DisplayName(
      "El puesto que volvió a pendiente se cubre otra vez: la misma persona (sus horas se suman, con"
          + " dos tramos en servicio y sin ronda omitida en el hueco), otra persona, un retén o el"
          + " titular que llega tarde")
  void elPuestoSeVuelveACubrir() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    Escena e = conUnasHoras();
    Turnos.TurnoOperativo t = e.turno();
    String apellidos = "Dobla Y Vuelve A Doblar";
    Persona p = saliente(admin, "49330161", apellidos, t);
    Persona p2 = saliente(admin, "49330162", "Dobla Y Se Va Uno", t);
    Persona p3 = saliente(admin, "49330163", "Dobla Y Se Va Dos", t);
    Persona p4 = saliente(admin, "49330164", "Dobla Y Se Va Tres", t);
    Persona otra = saliente(admin, "49330165", "Se Queda Despues", t);
    Persona titular = persona(admin, "49330166", "Titular De La Tarde");
    Persona reten = persona(admin, "49330167", "Reten De La Tarde");
    long delReten = programar(reten.id(), null, t);
    long puesto = puestoDeUnAusente("49330168", "Marca No Vino Dieciocho", t);
    long puesto2 = puestoDeUnAusente("49330169", "Marca No Vino Diecinueve", t);
    long puesto3 = puestoDeUnAusente("49330170", "Marca No Vino Veinte", t);
    long puesto4 = puesto(programar(titular.id(), SEDE, t));
    long primera = autorizarYMarcar(admin, puesto, p, SEDE, e.horas());
    autorizarYMarcar(admin, puesto2, p2, SEDE, e.horas());
    autorizarYMarcar(admin, puesto3, p3, SEDE, e.horas());
    autorizarYMarcar(admin, puesto4, p4, SEDE, e.horas());
    Instant fin = pasanLasHoras(e, puesto, puesto2, puesto3, puesto4);
    revisor.revisar(reloj.instant());
    for (long x : new long[] {puesto, puesto2, puesto3, puesto4}) {
      otraVezPendiente(x);
    }

    // La misma persona, tres horas más desde ahora.
    String historia = historia(primera);
    Respuesta r = leer(operador, "/api/v1/relevos/" + puesto + "/opciones");
    assertThat(r.<Boolean>json("$.desdeAhora")).isTrue();
    assertThat(r.<List<Integer>>json("$.salientes[*].agenteId"))
        .contains((int) p.id(), (int) otra.id());
    long segunda = autorizarYMarcar(admin, puesto, p, SEDE, 3);
    assertThat(historia(primera)).isEqualTo(historia);
    Instant desde =
        jdbc.sql("SELECT cuenta_desde FROM solicitud WHERE id = :id")
            .param("id", segunda)
            .query((rs, n) -> rs.getTimestamp(1).toInstant())
            .single();
    assertThat(desde).isAfter(fin);
    assertThat(enElTareo(admin, p.id(), t.fechaOperativa()))
        .containsEntry("horasExtra", 3 + e.horas());
    List<ReporteRepositorio.EnServicio> tramos =
        reportes
            .enServicio(t.fechaOperativa(), t.turno().name(), turnos.inicio(t), turnos.fin(t))
            .stream()
            .filter(x -> x.agenteId() == p.id())
            .toList();
    assertThat(tramos).hasSize(2);
    assertThat(tramos.get(0).hasta()).isEqualTo(fin);
    assertThat(tramos.get(1).desde()).isAfter(fin);
    assertThat(tramos.get(1).hasta()).isEqualTo(desde.plus(Duration.ofHours(3)));
    // A cada hora, el tramo que le toca.
    assertThat(tramoA(p, t, fin.minusSeconds(60))).isEqualTo(tramos.get(0));
    assertThat(tramoA(p, t, reloj.instant())).isEqualTo(tramos.get(1));
    // Una ronda a los 5 minutos del hueco: no le tocaba a nadie en ese puesto.
    List<List<String>> rondas =
        conRondasCada(
            e.horas() * 60 + 5,
            () ->
                leer(admin, "/api/v1/reportes")
                    .<List<List<Map<String, Object>>>>json(
                        "$.sedes[*].agentes[?(@.agenteId == " + p.id() + ")].rondas")
                    .stream()
                    .map(x -> x.stream().map(y -> (String) y.get("estado")).toList())
                    .toList());
    assertThat(rondas).hasSize(2);
    assertThat(rondas).allSatisfy(x -> assertThat(x.get(0)).isEqualTo("NO_TOCA"));
    assertThat(rondas.get(1).get(1)).isEqualTo("NO_INICIADA");

    // Otra persona.
    autorizarYMarcar(admin, puesto2, otra, SEDE, 2);
    assertThat(texto("SELECT ocupante_del_puesto(:id)", puesto2))
        .isEqualTo(String.valueOf(otra.id()));
    assertThat(enElTareo(admin, p2.id(), t.fechaOperativa()))
        .containsEntry("horasExtra", e.horas());
    assertThat(enElTareo(admin, otra.id(), t.fechaOperativa())).containsEntry("horasExtra", 2);

    // Un retén.
    consola(
        operador, "/api/v1/relevos/" + puesto3 + "/reten", "{\"asignacionId\":" + delReten + "}");
    r = ubicarse(reten, SEDE, 10);
    assertThat(r.<String>json("$.llegada.codigo")).as(r.cuerpo()).isEqualTo("DENTRO");
    assertThat(estadoDelPuesto(puesto3)).isEqualTo("CUBIERTO_RETEN");

    // El titular, tarde: su llegada se valida sola, como siempre.
    assertThat(inicio(titular).<String>json("$.turno.llegada")).isEqualTo("PENDIENTE");
    r = ubicarse(titular, SEDE, 10);
    assertThat(r.<String>json("$.llegada.codigo")).as(r.cuerpo()).isEqualTo("DENTRO");
    assertThat(estadoDelPuesto(puesto4)).isEqualTo("VALIDADO");
    assertThat(enElTareo(admin, titular.id(), t.fechaOperativa()))
        .containsEntry("estado", "TRABAJADO");

    // Cada puesto sale una sola vez en la consola, con quien lo cubre ahora.
    r = leer(admin, "/api/v1/tablero?fecha=" + t.fechaOperativa() + "&turno=" + t.turno().name());
    for (Map.Entry<Long, String> x :
        Map.of(
                puesto, apellidos,
                puesto2, "Se Queda Despues",
                puesto3, "Reten De La Tarde")
            .entrySet()) {
      assertThat(
              r.<List<String>>json(
                  "$.sedes[*].puestos[?(@.relevoId == " + x.getKey() + ")].coberturaAgente"))
          .containsExactly(x.getValue() + ", Prueba");
    }
    assertThat(revisor.revisar(reloj.instant())).isZero();
  }

  private ReporteRepositorio.EnServicio tramoA(Persona p, Turnos.TurnoOperativo t, Instant hora) {
    return reportes
        .enServicioDe(
            p.id(), t.fechaOperativa(), t.turno().name(), turnos.inicio(t), turnos.fin(t), hora)
        .orElseThrow();
  }

  /** Lee algo con las rondas de los reportes cada tantos minutos, y las deja como estaban. */
  private <T> T conRondasCada(int minutos, Callable<T> que) throws Exception {
    String claves =
        "('reporte.intervalo_dia_min', 'reporte.intervalo_noche_min', 'pulso.tolerancia_min',"
            + " 'reporte.activo')";
    List<Map<String, Object>> antes =
        jdbc.sql("SELECT clave, valor, actualizado_en FROM configuracion WHERE clave IN " + claves)
            .query()
            .listOfRows();
    try {
      jdbc.sql(
              "UPDATE configuracion SET valor = CASE clave WHEN 'reporte.activo' THEN '1'"
                  + " WHEN 'pulso.tolerancia_min' THEN '5' ELSE :m END,"
                  + " actualizado_en = now() - interval '2 days' WHERE clave IN "
                  + claves)
          .param("m", String.valueOf(minutos))
          .update();
      return que.call();
    } finally {
      for (Map<String, Object> x : antes) {
        jdbc.sql("UPDATE configuracion SET valor = :v, actualizado_en = :h WHERE clave = :c")
            .param("v", x.get("valor"))
            .param("h", x.get("actualizado_en"))
            .param("c", x.get("clave"))
            .update();
      }
    }
  }

  @Test
  @DisplayName(
      "Al volver el puesto a pendiente, y aunque después llegue el titular, en el tareo no cambia la"
          + " hora de salida de los compañeros del turno anterior (D115) ni el ingreso, la salida y"
          + " las horas de quien dobló")
  void elTareoDelTurnoAnteriorNoCambia() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Escena e = conUnasHoras();
    Turnos.TurnoOperativo t = e.turno();
    Turnos.TurnoOperativo antes = Turnos.anterior(t);
    String sede = sedeNueva(admin, "DOBLE Y TAREO", 2);
    long companero = agente("49330181", "Sale A Su Hora");
    trabajoAntes(companero, sede, t);
    Persona p = saliente(admin, "49330182", "Dobla Y No Pierde Nada", sede, t);
    Persona titular = persona(admin, "49330183", "Titular Que Viene Tarde");
    long puesto = puesto(programar(titular.id(), sede, t));
    String salio = HORA.format(turnos.inicio(t));
    autorizarYMarcar(admin, puesto, p, sede, e.horas());

    Map<String, Object> suDia = enElTareo(admin, companero, antes.fechaOperativa());
    assertThat(suDia)
        .containsEntry("estado", "TRABAJADO")
        .containsEntry("salida", salio)
        .containsEntry("salidaEstimada", true);
    Map<String, Object> elDeQuienDoblo = enElTareo(admin, p.id(), antes.fechaOperativa());
    assertThat(elDeQuienDoblo)
        .containsEntry("estado", "TRABAJADO")
        .containsEntry("ingreso", HORA.format(turnos.inicio(antes).plusSeconds(120)))
        .containsEntry("salida", HORA.format(turnos.inicio(t).plus(Duration.ofHours(e.horas()))));
    Map<String, Object> susExtras = enElTareo(admin, p.id(), t.fechaOperativa());
    assertThat(susExtras).containsEntry("horasExtra", e.horas());

    pasanLasHoras(e, puesto);
    revisor.revisar(reloj.instant());
    otraVezPendiente(puesto);
    assertThat(enElTareo(admin, companero, antes.fechaOperativa())).isEqualTo(suDia);
    assertThat(enElTareo(admin, p.id(), antes.fechaOperativa())).isEqualTo(elDeQuienDoblo);
    assertThat(enElTareo(admin, p.id(), t.fechaOperativa())).isEqualTo(susExtras);

    // Llega el titular: es SU ingreso; no es quien relevó al compañero que salió hace dos horas.
    Respuesta r = ubicarse(titular, sede, 10);
    assertThat(r.<String>json("$.llegada.codigo")).as(r.cuerpo()).isEqualTo("DENTRO");
    assertThat(enElTareo(admin, titular.id(), t.fechaOperativa()))
        .containsEntry("estado", "TRABAJADO");
    assertThat(enElTareo(admin, companero, antes.fechaOperativa())).isEqualTo(suDia);
    assertThat(enElTareo(admin, p.id(), antes.fechaOperativa())).isEqualTo(elDeQuienDoblo);
    assertThat(enElTareo(admin, p.id(), t.fechaOperativa())).isEqualTo(susExtras);

    // La llegada a un puesto que nadie cubrió sí dice a qué hora salió, como siempre.
    long tardio = puestoDeUnAusente("49330184", "Llega Al Otro Puesto", sede, t);
    validar(tardio);
    assertThat(enElTareo(admin, companero, antes.fechaOperativa()))
        .containsEntry("salidaEstimada", false)
        .doesNotContainEntry("salida", salio);
  }

  @Test
  @DisplayName(
      "Anulado en la bitácora antes de marcarlo: desaparece el botón y queda sin efecto. Anulado"
          + " después: el puesto vuelve a pendiente y esas horas no se pagan (anular 4 y marcar 6 suma"
          + " 6)")
  void elAnuladoNoCubreNiSePaga() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Turnos.TurnoOperativo t = enMedioDelTurno();
    Persona p = saliente(admin, "49330191", "Lo Anulan Sin Marcar", t);
    long puesto = puestoDeUnAusente("49330192", "Marca No Vino Veintiuno", t);
    long solicitud = autorizarDoble(admin, puesto, p, 5);
    veElBoton(p);
    anularLaAutorizacion(admin, solicitud);
    yaNoLoPuedeMarcar(p);
    revisor.revisar(reloj.instant());
    assertThat(estadoDeLaSolicitud(solicitud)).isEqualTo("SIN_EFECTO");
    assertThat(anotado("DOBLE_TURNO_SIN_MARCAR", solicitud, "La autorización se anuló"))
        .isEqualTo(1);
    sinMarcar(puesto, p);

    Persona q = saliente(admin, "49330193", "Lo Anulan Ya Marcado", t);
    long puesto2 = puestoDeUnAusente("49330194", "Marca No Vino Veintidos", t);
    long primera = autorizarYMarcar(admin, puesto2, q, SEDE, 4);
    assertThat(enElTareo(admin, q.id(), t.fechaOperativa())).containsEntry("horasExtra", 4);
    String historia = historia(primera);
    anularLaAutorizacion(admin, primera);
    revisor.revisar(reloj.instant());
    otraVezPendiente(puesto2);
    assertThat(anotado("DOBLE_TURNO_TERMINADO", primera, "La autorización se anuló")).isEqualTo(1);
    assertThat(historia(primera)).isEqualTo(historia);
    assertThat(enElTareo(admin, q.id(), t.fechaOperativa())).containsEntry("horasExtra", null);
    // La consola lo cuenta como anulado: así se entiende por qué el puesto volvió a pendiente.
    assertThat(operacion.doblesTerminados(t.fechaOperativa(), t.turno().name()))
        .filteredOn(d -> Long.valueOf(puesto2).equals(d.relevoId()))
        .singleElement()
        .satisfies(d -> assertThat(d.anulado()).isTrue());

    // Lo autorizan bien: como el anterior no cubrió nada, cuenta desde que empezó el turno.
    long segunda = autorizarYMarcar(admin, puesto2, q, SEDE, 6);
    assertThat(
            contar(
                "SELECT count(*) FROM solicitud WHERE id = :id AND cuenta_desde IS NULL", segunda))
        .isEqualTo(1);
    assertThat(enElTareo(admin, q.id(), t.fechaOperativa())).containsEntry("horasExtra", 6);
  }

  @Test
  @DisplayName(
      "Cobertura por horas (D121): al terminar, la plaza vuelve a «sin asignar» y la misma persona la"
          + " puede cubrir otra vez desde que se pide. El tareo, y a qué hora salieron los del turno"
          + " anterior, no cambian")
  void laPlazaDeUnaCoberturaVuelveAQuedarSinAsignar() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    Escena e = conUnasHoras();
    Turnos.TurnoOperativo t = e.turno();
    Turnos.TurnoOperativo antes = Turnos.anterior(t);
    String sede = sedeNueva(admin, "COBERTURA QUE TERMINA", 1);
    short id = idDeSede(sede);
    Persona p = saliente(admin, "49330301", "Cubre Unas Horas", sede, t);
    long uno = agente("49330302", "Compañero Que Sale Uno");
    long otro = agente("49330303", "Compañero Que Sale Dos");
    long relevoDeUno = trabajoAntes(uno, sede, t);
    trabajoAntes(otro, sede, t);

    String opciones = "/api/v1/coberturas/opciones?sedeId=" + id;
    Respuesta r = leer(operador, opciones);
    assertThat(r.<Integer>json("$.faltan")).isEqualTo(1);
    assertThat(r.<Integer>json("$.horasMax")).isEqualTo(12);
    assertThat(r.<Boolean>json("$.desdeAhora")).isFalse();
    long puesto = pedirCobertura(admin, operador, id, p, e.horas(), "Reportar mi llegada");
    r = ubicarse(p, sede, 10);
    assertThat(r.<Object>json("$.llegada")).isNull(); // sigue en su sede: no se valida sola
    tocarYQueDiga(p, "DENTRO");
    assertThat(estadoDelPuesto(puesto)).isEqualTo("VALIDADO");
    // Con esa llegada se fue uno de los compañeros (D265).
    jdbc.sql(
            "INSERT INTO salida_por_relevo (saliente_id, entrante_id, agente_id, sede_id,"
                + " fecha_operativa, turno, relevo_llego_en, salida_en) SELECT s.id, e.id, :a,"
                + " s.sede_id, s.fecha_operativa, s.turno, e.validado_en, now()"
                + " FROM relevo s, relevo e WHERE s.id = :s AND e.id = :e")
        .param("a", uno)
        .param("s", relevoDeUno)
        .param("e", puesto)
        .update();
    assertThat(enElTablero(admin, sede, t))
        .containsEntry("estado", "CUBIERTA")
        .containsEntry("sinAsignar", 0);

    Instant fin = pasanLasHoras(e, puesto);
    Map<String, Object> deUno = enElTareo(admin, uno, antes.fechaOperativa());
    Map<String, Object> deOtro = enElTareo(admin, otro, antes.fechaOperativa());
    assertThat(deOtro).containsEntry("salidaEstimada", true);
    Map<String, Object> suyo = enElTareo(admin, p.id(), antes.fechaOperativa());
    Map<String, Object> susExtras = enElTareo(admin, p.id(), t.fechaOperativa());
    assertThat(susExtras).containsEntry("horasExtra", e.horas());
    String quedan =
        "SELECT agentes_que_quedan(sede_id, fecha_operativa, turno, 0) FROM relevo WHERE id = :id";
    assertThat(contar(quedan, puesto)).isEqualTo(1);

    revisor.revisar(reloj.instant());
    assertThat(
            contar(
                "SELECT count(*) FROM asignacion a JOIN relevo r ON r.asignacion_id = a.id"
                    + " WHERE r.id = :id AND a.termino_en = a.fin AND r.estado = 'VALIDADO'",
                puesto))
        .isEqualTo(1);
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM bitacora WHERE accion = 'COBERTURA_TERMINADA'"
                        + " AND sede_id = :s AND detalle ->> 'hasta' = :h")
                .param("s", id)
                .param("h", HORA.format(fin))
                .query(Integer.class)
                .single())
        .isEqualTo(1);
    assertThat(contar(quedan, puesto)).isZero();
    assertThat(enElTablero(admin, sede, t))
        .containsEntry("estado", "SIN_ASIGNAR")
        .containsEntry("sinAsignar", 1)
        .containsEntry("puestos", List.of());
    r = leer(admin, "/api/v1/tablero?fecha=" + t.fechaOperativa() + "&turno=" + t.turno().name());
    String dobles = "$.sedes[?(@.codigo == '" + sede + "')].dobles[*]";
    assertThat(r.<List<String>>json(dobles + ".agente"))
        .containsExactly("Cubre Unas Horas, Prueba");
    assertThat(r.<List<String>>json(dobles + ".hasta")).containsExactly(HORA.format(fin));
    assertThat(r.<List<Object>>json(dobles + ".relevoId")).containsExactly((Object) null);
    // También en la programación: la plaza está libre.
    r = leer(admin, "/api/v1/programacion/descanseros?fecha=" + t.fechaOperativa());
    assertThat(
            r.<List<Object>>json(
                "$.puestos[?(@.sedeId == " + id + " && @.turno == '" + t.turno() + "')].cubreId"))
        .containsExactly((Object) null);
    LocalDate dia = t.fechaOperativa();
    r =
        leer(
            admin,
            "/api/v1/programacion/semana?desde="
                + dia.minusDays(dia.getDayOfWeek().getValue() - 1));
    assertThat(
            r.<List<List<Integer>>>json(
                    "$.sedes[?(@.id == "
                        + id
                        + ")]."
                        + (t.turno() == Turnos.Turno.DIURNO
                            ? "programadosDiurno"
                            : "programadosNocturno"))
                .get(0)
                .get(dia.getDayOfWeek().getValue() - 1))
        .isZero();
    assertThat(revisor.revisar(reloj.instant())).isZero();

    // La misma persona otra vez: desde que se pide y como máximo lo que le queda al turno.
    r = leer(operador, opciones);
    assertThat(r.<Integer>json("$.faltan")).isEqualTo(1);
    assertThat(r.<Integer>json("$.horasMax")).isEqualTo(6);
    assertThat(r.<Boolean>json("$.desdeAhora")).isTrue();
    r =
        intentar(
            operador,
            "/api/v1/coberturas",
            "{\"sedeId\":%d,\"agenteId\":%d,\"motivo\":\"Falta un agente en la sede\",\"horas\":7}"
                .formatted(id, p.id()));
    assertThat(r.estado()).isEqualTo(409);
    assertThat(r.cuerpo()).contains("Al turno le quedan 6 h: pide como máximo 6.");
    long segundo = pedirCobertura(admin, operador, id, p, 3, "Reportar mi llegada");
    assertThat(
            contar(
                "SELECT CAST(extract(epoch FROM a.fin - date_trunc('minute', c.solicitado_en)) AS"
                    + " integer) / 3600 FROM asignacion a JOIN cobertura c ON c.asignacion_id = a.id"
                    + " JOIN relevo r ON r.asignacion_id = a.id WHERE r.id = :id",
                segundo))
        .isEqualTo(3);
    ubicarse(p, sede, 12);
    tocarYQueDiga(p, "DENTRO");
    assertThat(estadoDelPuesto(segundo)).isEqualTo("VALIDADO");
    assertThat(enElTablero(admin, sede, t))
        .containsEntry("estado", "CUBIERTA")
        .containsEntry("total", 1);
    assertThat(enElTareo(admin, p.id(), t.fechaOperativa()))
        .containsEntry("horasExtra", 3 + e.horas());
    // Quien llega a una plaza que otro ya había cubierto no releva a los del turno anterior.
    assertThat(enElTareo(admin, uno, antes.fechaOperativa())).isEqualTo(deUno);
    assertThat(enElTareo(admin, otro, antes.fechaOperativa())).isEqualTo(deOtro);
    assertThat(enElTareo(admin, p.id(), antes.fechaOperativa()))
        .containsEntry("ingreso", suyo.get("ingreso"));
  }

  /** El operador pide que cubra por horas un puesto sin asignar y el administrador lo autoriza. */
  private long pedirCobertura(
      Cookie admin, Cookie operador, short sede, Persona quien, int horas, String diceTambien)
      throws Exception {
    consola(
        operador,
        "/api/v1/coberturas",
        "{\"sedeId\":%d,\"agenteId\":%d,\"motivo\":\"Falta un agente en la sede\",\"horas\":%d}"
            .formatted(sede, quien.id(), horas));
    long cobertura =
        Long.parseLong(texto("SELECT max(id) FROM cobertura WHERE agente_id = :id", quien.id()));
    assertThat(
            consola(admin, "/api/v1/coberturas/" + cobertura + "/autorizar", null)
                .<String>json("$.mensaje"))
        .contains("Doble turno autorizado", diceTambien);
    return Long.parseLong(
        texto(
            "SELECT r.id FROM relevo r JOIN cobertura c ON c.asignacion_id = r.asignacion_id"
                + " WHERE c.id = :id",
            cobertura));
  }

  @Test
  @DisplayName(
      "Dos a la vez con el revisor: tocar justo cuando pasan sus horas, y dos revisores al mismo"
          + " tiempo: o lo marcó o quedó sin efecto, y cada puesto se abre una sola vez")
  void marcarYElRevisorALaVez() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Turnos.TurnoOperativo t = enMedioDelTurno();
    Instant pasadas = turnos.inicio(t).plus(Duration.ofMinutes(301));
    for (int i = 0; i < 4; i++) {
      Persona p = saliente(admin, "4933031" + i, "Toca Con El Revisor " + i, t);
      long puesto = puestoDeUnAusente("4933032" + i, "Ausente D " + i, t);
      long solicitud = autorizarDoble(admin, puesto, p, 5);
      ubicarse(p, SEDE, 10);
      List<Object> dos =
          this.<Object>aLaVez(
              () -> tocar(p).<String>json("$.codigo"), () -> revisor.revisar(pasadas));
      String guardado =
          "SELECT count(*) FROM hora_extra h JOIN contingencia c ON c.id = h.contingencia_id"
              + " WHERE c.solicitud_id = :id";
      if ("DENTRO".equals(dos.get(0))) {
        assertThat(estadoDeLaSolicitud(solicitud)).isEqualTo("AUTORIZADA");
        assertThat(contar(guardado, solicitud)).isEqualTo(1);
      } else {
        assertThat(dos.get(0)).isEqualTo("SIN_PUESTO");
        assertThat(estadoDeLaSolicitud(solicitud)).isEqualTo("SIN_EFECTO");
        assertThat(contar(guardado, solicitud)).isZero();
        assertThat(estadoDelPuesto(puesto)).isEqualTo("PENDIENTE");
      }

      Persona q = saliente(admin, "4933033" + i, "Dos Revisores " + i, t);
      long puesto2 = puestoDeUnAusente("4933034" + i, "Ausente E " + i, t);
      long suya = autorizarYMarcar(admin, puesto2, q, SEDE, 5);
      aLaVez(() -> revisor.revisar(pasadas), () -> revisor.revisar(pasadas));
      otraVezPendiente(puesto2);
      assertThat(anotado("DOBLE_TURNO_TERMINADO", suya, "Terminaron las horas autorizadas"))
          .isEqualTo(1);
    }
  }

  @Test
  @DisplayName(
      "Un doble turno de antes de la actualización (sin marca del agente) cuenta como marcado y, al"
          + " terminar sus horas, su puesto también vuelve a pendiente")
  void losDeAntesTambienTerminan() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Escena e = conUnasHoras();
    Persona p = saliente(admin, "49330351", "Doblaba Desde Antes", e.turno());
    long puesto = puestoDeUnAusente("49330352", "Marca No Vino Veintitres", e.turno());
    long solicitud = autorizarDoble(admin, puesto, p, e.horas());
    // Como lo guardaba el sistema antes: cubierto al autorizarlo, por quien lo autorizó.
    comoDueno(
        """
        INSERT INTO contingencia (tipo, relevo_id, sede_id, fecha_operativa, turno,
               agente_que_cubre_id, solicitud_id, bitacora_id, creado_por)
        SELECT 'DOBLE_TURNO', relevo_id, sede_id, fecha_operativa, turno, agente_id, id,
               bitacora_id, resuelto_por FROM solicitud WHERE id = SOLICITUD;
        INSERT INTO hora_extra (agente_id, fecha_operativa, turno, horas, contingencia_id, creado_por)
        SELECT s.agente_id, s.fecha_operativa, s.turno, s.horas, c.id, c.creado_por
          FROM solicitud s JOIN contingencia c ON c.solicitud_id = s.id WHERE s.id = SOLICITUD;
        UPDATE solicitud SET bitacora_id = NULL WHERE id = SOLICITUD;
        UPDATE relevo SET estado = 'CUBIERTO_DOBLE_TURNO', validado_en = now(),
               validado_por = (SELECT resuelto_por FROM solicitud WHERE id = SOLICITUD)
         WHERE id = (SELECT relevo_id FROM solicitud WHERE id = SOLICITUD);
        """
            .replace("SOLICITUD", String.valueOf(solicitud)));
    Respuesta r = inicio(p);
    assertThat(r.<String>json("$.turno.tipo")).isEqualTo("DOBLE_TURNO");
    assertThat(r.<Object>json("$.turno.llegada")).isNull(); // nadie le pide marcar
    assertThat(enServicio(p, e.turno())).isTrue();
    revisor.revisar(reloj.instant());
    assertThat(estadoDelPuesto(puesto)).isEqualTo("CUBIERTO_DOBLE_TURNO");

    pasanLasHoras(e, puesto);
    String historia = historia(solicitud);
    revisor.revisar(reloj.instant());
    otraVezPendiente(puesto);
    assertThat(historia(solicitud)).isEqualTo(historia);
    assertThat(anotado("DOBLE_TURNO_TERMINADO", solicitud, "Terminaron las horas autorizadas"))
        .isEqualTo(1);
    assertThat(enElTareo(admin, p.id(), e.turno().fechaOperativa()))
        .containsEntry("horasExtra", e.horas());
  }

  @Test
  @Transactional // se deshace todo al terminar: crea agentes de prueba en las 32 sedes
  @DisplayName("El Simulador sigue creando el turno de prueba; pulsarlo otra vez no lo duplica")
  void elSimuladorSigueCreandoElTurnoDePrueba() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    assertThat(consola(admin, "/api/v1/simulador/turno", null).<String>json("$.mensaje"))
        .contains("Turno de prueba listo");
    assertThat(consola(admin, "/api/v1/simulador/turno", null).<String>json("$.mensaje"))
        .contains("Turno de prueba listo: 0 asignaciones nuevas");
    Turnos.TurnoOperativo t = turnos.propuesto(reloj.instant());
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM relevo r JOIN asignacion a ON a.id = r.asignacion_id"
                        + " JOIN agente g ON g.id = a.agente_id WHERE a.fecha_operativa = :f"
                        + " AND a.turno = :t AND g.dni ~ '^7[0-3][0-9][12][0-9]{2}00$'")
                .param("f", t.fechaOperativa())
                .param("t", t.turno().name())
                .query(Integer.class)
                .single())
        .isPositive();
  }

  // ---------------------------------------------------------------- lo que encontraron las
  // revisiones

  /** Una cobertura por horas (D121) ya autorizada, y su puesto. */
  long cobertura(Persona p, String sede, Turnos.TurnoOperativo t, int horas) {
    long asignacion = programar(p.id(), sede, t);
    jdbc.sql(
            "UPDATE asignacion SET fin = least(fin, inicio + :h * interval '1 hour') WHERE id = :a")
        .param("h", horas)
        .param("a", asignacion)
        .update();
    long puesto = puesto(asignacion);
    // Como lo guarda el sistema, sin pasar por la pantalla.
    comoDuenoSinError(
        """
        INSERT INTO cobertura (sede_id, zona_id, fecha_operativa, turno, agente_id, motivo, horas,
               solicitado_por, estado, resuelto_por, resuelto_en, asignacion_id)
        SELECT sede_id, zona_id, fecha_operativa, turno, agente_id, 'Falta un agente en la sede', HORAS,
               (SELECT min(id) FROM usuario), 'AUTORIZADA', (SELECT min(id) FROM usuario), now(), id
          FROM asignacion WHERE id = ASIGNACION;
        """
            .replace("HORAS", String.valueOf(horas))
            .replace("ASIGNACION", String.valueOf(asignacion)));
    return puesto;
  }

  private void comoDuenoSinError(String sql) {
    try {
      comoDueno(sql);
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  @Test
  @DisplayName(
      "Quien vuelve para SU turno no ve el botón del doble que no marcó: desde dos horas antes ya no se"
          + " le ofrece, ni el de «Sedes y relevos» ni el de una cobertura en su misma sede. La consola"
          + " dice hasta qué hora puede y, pasada esa hora, no deja pedirlo ni autorizarlo")
  void cercaDeSuTurnoYaNoSeLeOfreceElDoble() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    // Faltan 2 horas y 10 minutos: todavía lo puede marcar.
    Turnos.TurnoOperativo t = turnoQueTerminaEn(Duration.ofMinutes(130));
    Persona p = saliente(admin, "49330481", "Todavia Puede Doblar", t);
    long puesto = puestoDeUnAusente("49330482", "Marca No Vino Treinta", t);
    programar(p.id(), OTRA_SEDE, Turnos.siguiente(t));
    String hasta = HORA.format(turnos.fin(t).minus(Duration.ofHours(2)));
    assertThat(autorizar(admin, pedirDoble(operador, puesto, p, 12)).<String>json("$.mensaje"))
        .contains(
            "El botón le sale hasta las "
                + hasta
                + ", porque su propio turno empieza a las "
                + HORA.format(turnos.fin(t))
                + ".");
    veElBoton(p);
    String tarjeta = "$.sedes[*].puestos[?(@.relevoId == " + puesto + ")].solicitud";
    Respuesta tablero =
        leer(admin, "/api/v1/tablero?fecha=" + t.fechaOperativa() + "&turno=" + t.turno());
    assertThat(tablero.<List<String>>json(tarjeta + ".botonHasta")).containsExactly(hasta);
    assertThat(tablero.<List<String>>json(tarjeta + ".suTurno"))
        .containsExactly(HORA.format(turnos.fin(t)));
    String sedeNueva = sedeNueva(admin, "COBERTURA HASTA SU TURNO", 3);
    Persona s = saliente(admin, "49330483", "Cubre Hasta Su Turno", sedeNueva, t);
    programar(s.id(), OTRA_SEDE, Turnos.siguiente(t));
    pedirCobertura(
        admin, operador, idDeSede(sedeNueva), s, 12, "El botón le sale hasta las " + hasta);

    // Falta hora y media: llega temprano a su sede, que es la misma del doble, y abre la app.
    t = turnoQueTerminaEn(Duration.ofMinutes(90));
    Persona q = saliente(admin, "49330403", "Vuelve Para Su Turno", t);
    long puesto2 = puestoDeUnAusente("49330404", "Marca No Vino Treinta Y Uno", t);
    // Se lo autorizaron antes de programarle su turno: si no, el sistema no lo deja.
    autorizarDoble(admin, puesto2, q, 12);
    long suyo = puesto(programar(q.id(), SEDE, Turnos.siguiente(t)));
    Persona r = saliente(admin, "49330405", "Vuelve Y Tenia Cobertura", t);
    long puesto3 = cobertura(r, SEDE, t, 12);
    long suyo3 = puesto(programar(r.id(), SEDE, Turnos.siguiente(t)));
    for (Persona x : List.of(q, r)) {
      Respuesta i = inicio(x);
      assertThat(i.<String>json("$.turno.tipo")).isEqualTo("TITULAR");
      assertThat(i.<String>json("$.turno.estado")).isEqualTo("PROXIMO");
      assertThat(i.<Object>json("$.turno.llegada")).isNull();
      i = ubicarse(x, SEDE, 10);
      assertThat(i.<Boolean>json("$.recibido.porMarcar")).isFalse();
      assertThat(i.<Boolean>json("$.recibido.seguir")).isFalse();
      assertThat(i.<Object>json("$.recibido.finTurno")).isNull();
      tocarYQueDiga(x, "SIN_PUESTO");
      assertThat(contar("SELECT count(*) FROM hora_extra WHERE agente_id = :id", x.id())).isZero();
    }
    for (long x : new long[] {puesto2, suyo, puesto3, suyo3}) {
      assertThat(estadoDelPuesto(x)).isEqualTo("PENDIENTE");
    }

    // Ya no se puede pedir ni autorizar: el agente no tendría cómo marcarlo.
    String no = "ya no puede marcar un doble turno.";
    // Quien ya no puede marcar tampoco sale en la consola como si pudiera.
    Persona otro = saliente(admin, "49330488", "Piden A Otro", t);
    pedirDoble(operador, puesto2, otro, 12);
    tablero = leer(admin, "/api/v1/tablero?fecha=" + t.fechaOperativa() + "&turno=" + t.turno());
    assertThat(
            tablero.<List<Object>>json(
                "$.sedes[*].puestos[?(@.relevoId == " + puesto2 + ")].solicitud.otroAutorizado"))
        .containsExactly((Object) null);
    assertThat(
            tablero.<List<Boolean>>json(
                "$.sedes[*].puestos[?(@.relevoId == " + puesto3 + ")].faltaQueMarque"))
        .containsExactly(false);
    Persona u = saliente(admin, "49330484", "Se Lo Piden Tarde", t);
    long puesto4 = puestoDeUnAusente("49330485", "Marca No Vino Cuarenta", t);
    long pedido = pedirDoble(operador, puesto4, u, 12);
    programar(u.id(), SEDE, Turnos.siguiente(t));
    Respuesta x = intentar(admin, "/api/v1/solicitudes/" + pedido + "/autorizar", null);
    assertThat(x.estado()).as(x.cuerpo()).isEqualTo(409);
    assertThat(x.cuerpo()).contains(no, "Rechaza esta solicitud y cubre el puesto con otro.");
    assertThat(estadoDeLaSolicitud(pedido)).isEqualTo("PENDIENTE");
    consola(admin, "/api/v1/solicitudes/" + pedido + "/rechazar", null);
    x =
        intentar(
            operador,
            "/api/v1/relevos/" + puesto4 + "/doble-turno",
            "{\"agenteId\":" + u.id() + ",\"horas\":12}");
    assertThat(x.estado()).as(x.cuerpo()).isEqualTo(409);
    assertThat(x.cuerpo()).contains(no);
    // Igual con una cobertura en la sede donde ya está; en otra sede se valida sola al llegar.
    Persona v = saliente(admin, "49330486", "Cubriria Donde Esta", sedeNueva, t);
    programar(v.id(), SEDE, Turnos.siguiente(t));
    String pide =
        "{\"sedeId\":%d,\"agenteId\":%d,\"motivo\":\"Falta un agente en la sede\",\"horas\":12}";
    consola(operador, "/api/v1/coberturas", pide.formatted(idDeSede(sedeNueva), v.id()));
    String cobertura = texto("SELECT max(id) FROM cobertura WHERE agente_id = :id", v.id());
    x = intentar(admin, "/api/v1/coberturas/" + cobertura + "/autorizar", null);
    assertThat(x.estado()).as(x.cuerpo()).isEqualTo(409);
    assertThat(x.cuerpo()).contains(no);
    assertThat(
            contar(
                "SELECT count(*) FROM asignacion WHERE agente_id = :id AND tipo = 'TITULAR'",
                v.id()))
        .as("no quedó ningún turno a medias")
        .isEqualTo(2);
    Persona w = saliente(admin, "49330487", "Cubre En Otra Sede", t);
    programar(w.id(), SEDE, Turnos.siguiente(t));
    pedirCobertura(admin, operador, idDeSede(sedeNueva), w, 12, "cubre un puesto");
  }

  @Test
  @DisplayName(
      "Un doble turno para mañana se puede pedir y autorizar aunque al agente le empiece pronto el"
          + " turno que trabaja antes; y un apoyo suyo que ya terminó no cuenta como su próximo turno")
  void elTurnoDeAntesNoImpideDoblarDespues() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    Turnos.TurnoOperativo t = turnoQueTerminaEn(Duration.ofMinutes(90));
    Turnos.TurnoOperativo noche = Turnos.siguiente(t);
    Turnos.TurnoOperativo manana = Turnos.siguiente(noche);
    Persona p = persona(admin, "49330541", "Trabaja Hoy Y Dobla Manana");
    puesto(programar(p.id(), SEDE, noche));
    long puesto = puestoDeUnAusente("49330542", "Avisa Que No Vendra", manana);
    assertThat(autorizar(admin, pedirDoble(operador, puesto, p, 4)).<String>json("$.mensaje"))
        .contains("El botón le sale a las " + HORA.format(turnos.inicio(manana)));

    // Apoyó un rato en otra sede, con el turno ya empezado, y terminó: ahora dobla en la suya.
    t = enMedioDelTurno();
    Persona q = saliente(admin, "49330543", "Apoyo Un Rato Y Dobla", t);
    long apoyo = cobertura(q, OTRA_SEDE, t, 5);
    validar(apoyo);
    comoDueno(
        "UPDATE asignacion SET inicio = now() - interval '60 minutes', fin = now() - interval '5"
            + " minutes', termino_en = now() - interval '5 minutes' WHERE id = (SELECT"
            + " asignacion_id FROM relevo WHERE id = "
            + apoyo
            + ")");
    long suyo = puestoDeUnAusente("49330544", "Marca No Vino Cuarenta Y Dos", t);
    autorizarDoble(admin, suyo, q, 5);
    veElBoton(q);
    String tarjeta = "$.sedes[*].puestos[?(@.relevoId == " + suyo + ")].solicitud.botonHasta";
    assertThat(
            leer(admin, "/api/v1/tablero?fecha=" + t.fechaOperativa() + "&turno=" + t.turno())
                .<List<Object>>json(tarjeta))
        .containsExactly((Object) null);
  }

  @Test
  @DisplayName(
      "Con una cobertura en su misma sede sin marcar, su propio ingreso va primero: se valida solo"
          + " desde 10 minutos antes y el botón marca el suyo desde una hora antes, no la cobertura")
  void conUnaCoberturaSinMarcarSuIngresoVaPrimero() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Turnos.TurnoOperativo t = turnoQueTerminaEn(Duration.ofMinutes(8));
    Persona p = saliente(admin, "49330411", "Llega A Su Noche", t);
    long delApoyo = cobertura(p, SEDE, t, 12);
    long suyo = puesto(programar(p.id(), SEDE, Turnos.siguiente(t)));
    Respuesta r = ubicarse(p, SEDE, 10);
    assertThat(r.<String>json("$.llegada.codigo")).as(r.cuerpo()).isEqualTo("DENTRO");
    assertThat(estadoDelPuesto(suyo)).isEqualTo("VALIDADO");
    tocarYQueDiga(p, "YA_VALIDADO");
    assertThat(estadoDelPuesto(delApoyo)).isEqualTo("PENDIENTE");

    t = turnoQueTerminaEn(Duration.ofMinutes(50));
    Persona q = saliente(admin, "49330412", "Llega Temprano A Su Noche", t);
    long delApoyo2 = cobertura(q, SEDE, t, 12);
    long suyo2 = puesto(programar(q.id(), SEDE, Turnos.siguiente(t)));
    assertThat(inicio(q).<String>json("$.turno.llegada")).isEqualTo("PENDIENTE");
    assertThat(inicio(q).<String>json("$.turno.estado")).isEqualTo("PROXIMO");
    ubicarse(q, SEDE, 10);
    assertThat(estadoDelPuesto(suyo2)).isEqualTo("VALIDADO");
    tocarYQueDiga(q, "YA_VALIDADO");
    assertThat(estadoDelPuesto(delApoyo2)).isEqualTo("PENDIENTE");
    assertThat(enElTareo(admin, q.id(), t.fechaOperativa()).get("horasExtra")).isNull();
  }

  @Test
  @DisplayName(
      "Una cobertura en su misma sede sin marcar es como el doble turno sin marcar: la app le pide que"
          + " lo marque y, si se va, deja de enviar, sin alerta «salió de su puesto». Al marcarla es un"
          + " turno como cualquiera")
  void quienNoMarcaSuCoberturaTampocoSeSigue() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Turnos.TurnoOperativo t = enMedioDelTurno();
    String apellidos = "No Se Queda En La Cobertura";
    Persona p = saliente(admin, "49330421", apellidos, t);
    long puesto = cobertura(p, SEDE, t, 5);
    String fin = turnos.inicio(t).plus(Duration.ofHours(5)).toString();
    veElBoton(p);
    String tablero = "/api/v1/tablero?fecha=" + t.fechaOperativa() + "&turno=" + t.turno();
    String falta = "$.sedes[*].puestos[?(@.relevoId == " + puesto + ")].faltaQueMarque";
    assertThat(leer(admin, tablero).<List<Boolean>>json(falta)).containsExactly(true);
    assertThat(inicio(p).<String>json("$.turno.fin")).isEqualTo(fin);
    Respuesta r = enviar(p, lectura(SEDE, 10, Duration.ofSeconds(80), 8, false));
    assertThat(r.<Object>json("$.llegada")).isNull();
    assertThat(r.<Boolean>json("$.recibido.porMarcar")).isTrue();
    assertThat(r.<Boolean>json("$.recibido.seguir")).isTrue();
    assertThat(r.<String>json("$.recibido.finTurno")).isEqualTo(fin);

    // Se va a su casa.
    for (int hace : new int[] {40, 20}) {
      r = enviar(p, lectura(SEDE, 300 + hace, Duration.ofSeconds(hace), 8, false));
      assertThat(r.<Integer>json("$.recibido.aceptadas")).isEqualTo(1);
      assertThat(r.<Boolean>json("$.recibido.porMarcar")).isTrue();
      assertThat(r.<Boolean>json("$.recibido.seguir")).isFalse();
      assertThat(r.<Object>json("$.recibido.finTurno")).isNull();
    }
    assertThat(contar("SELECT count(*) FROM alerta WHERE agente_id = :id", p.id())).isZero();
    assertThat(enElMapa(admin, apellidos)).isZero();
    assertThat(estadoDelPuesto(puesto)).isEqualTo("PENDIENTE");

    // Vuelve y la marca.
    ubicarse(p, SEDE, 10);
    tocarYQueDiga(p, "DENTRO");
    assertThat(estadoDelPuesto(puesto)).isEqualTo("VALIDADO");
    r = inicio(p);
    assertThat(r.<String>json("$.turno.tipo")).isEqualTo("TITULAR");
    assertThat(r.<String>json("$.turno.llegada")).isEqualTo("REGISTRADA");
    assertThat(r.<Boolean>json("$.turno.equiposPendientes")).isTrue();
    assertThat(leer(admin, tablero).<List<Boolean>>json(falta)).containsExactly(false);
    r = ubicarse(p, SEDE, 11);
    assertThat(r.<Boolean>json("$.recibido.porMarcar")).isFalse();
    assertThat(r.<Boolean>json("$.recibido.seguir")).isTrue();
    assertThat(enElMapa(admin, apellidos)).isEqualTo(1);

    // A quien no la marcó y ya se le pasaron las horas tampoco le falta marcar nada.
    Persona tarde = saliente(admin, "49330423", "Se Le Pasaron Las Horas", t);
    long pasada = cobertura(tarde, SEDE, t, 1);
    assertThat(inicio(tarde).<Object>json("$.turno")).isNull();
    assertThat(
            leer(admin, tablero)
                .<List<Boolean>>json(
                    "$.sedes[*].puestos[?(@.relevoId == " + pasada + ")].faltaQueMarque"))
        .containsExactly(false);

    // Otro que no la marcó, y su puesto lo cubrió otra persona: ya no tiene nada que hacer ahí.
    Persona q = saliente(admin, "49330422", "Le Cubrieron La Cobertura", t);
    long deOtro = cobertura(q, SEDE, t, 5);
    veElBoton(q);
    comoDueno(
        "UPDATE relevo SET estado = 'CUBIERTO_RETEN', validado_en = now(), validado_por ="
            + " (SELECT min(id) FROM usuario) WHERE id = "
            + deOtro);
    assertThat(inicio(q).<Object>json("$.turno")).isNull();
    r = ubicarse(q, SEDE, 10);
    assertThat(r.<Integer>json("$.recibido.aceptadas")).isZero();
    assertThat(r.<Boolean>json("$.recibido.seguir")).isFalse();
    tocarYQueDiga(q, "SIN_PUESTO");
  }

  @Test
  @DisplayName(
      "Si se autoriza antes de que empiece el turno, el mensaje y la consola dicen a qué hora le sale el"
          + " botón al agente; ya empezado, no")
  void antesDeQueEmpieceDiceCuandoSaleElBoton() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    Turnos.TurnoOperativo t = turnoQueTerminaEn(Duration.ofMinutes(8));
    Turnos.TurnoOperativo siguiente = Turnos.siguiente(t);
    String avisa =
        "El botón le sale a las "
            + HORA.format(turnos.inicio(siguiente))
            + ", cuando empieza el turno: que no se vaya sin tocarlo.";
    Persona p = persona(admin, "49330431", "Se Queda En El Siguiente");
    validado(puesto(programar(p.id(), SEDE, t)));
    long puesto = puestoDeUnAusente("49330432", "Marca No Vino Treinta Y Dos", siguiente);
    long solicitud = pedirDoble(operador, puesto, p, 4);
    assertThat(autorizar(admin, solicitud).<String>json("$.mensaje")).contains(avisa);
    String boton = "$.sedes[*].puestos[?(@.relevoId == %d)].solicitud.botonDesde";
    Respuesta r =
        leer(
            admin,
            "/api/v1/tablero?fecha=" + siguiente.fechaOperativa() + "&turno=" + siguiente.turno());
    assertThat(r.<List<String>>json(boton.formatted(puesto)))
        .containsExactly(HORA.format(turnos.inicio(siguiente)));

    // Lo mismo si se queda en su sede por una cobertura.
    String sede = sedeNueva(admin, "COBERTURA ANTES DE HORA", 1);
    Persona q = persona(admin, "49330433", "Cubre En El Siguiente");
    validado(puesto(programar(q.id(), sede, t)));
    pedirCobertura(admin, operador, idDeSede(sede), q, 4, avisa);

    t = enMedioDelTurno();
    Persona x = saliente(admin, "49330434", "Se Queda En Este", t);
    puesto = puestoDeUnAusente("49330435", "Marca No Vino Treinta Y Tres", t);
    solicitud = pedirDoble(operador, puesto, x, 5);
    assertThat(autorizar(admin, solicitud).<String>json("$.mensaje")).doesNotContain("El botón");
    r = leer(admin, "/api/v1/tablero?fecha=" + t.fechaOperativa() + "&turno=" + t.turno());
    assertThat(r.<List<Object>>json(boton.formatted(puesto))).containsExactly((Object) null);
  }

  @Test
  @DisplayName(
      "Al marcar, lo que seguía pendiente para ese puesto queda sin efecto: la consola habla de quien"
          + " cubre y, cuando el puesto vuelve a pendiente, nadie autoriza una solicitud vieja que"
          + " pagaría otra vez las mismas horas")
  void alMarcarLaOtraSolicitudQuedaSinEfecto() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    Escena e = conUnasHoras();
    Turnos.TurnoOperativo t = e.turno();
    Persona p = saliente(admin, "49330441", "Marca Tarde", t);
    Persona q = saliente(admin, "49330442", "Lo Pidieron Tambien", t);
    long puesto = puestoDeUnAusente("49330443", "Marca No Vino Treinta Y Cuatro", t);
    autorizarDoble(admin, puesto, p, e.horas());
    String enTablero = "/api/v1/tablero?fecha=" + t.fechaOperativa() + "&turno=" + t.turno();
    String tarjeta = "$.sedes[*].puestos[?(@.relevoId == " + puesto + ")].solicitud";
    assertThat(leer(admin, enTablero).<List<Object>>json(tarjeta + ".otroAutorizado"))
        .containsExactly((Object) null);
    long otra = pedirDoble(operador, puesto, q, 12);
    // Mientras se decide lo de otro, la consola no esconde a quien ya puede marcar.
    assertThat(leer(admin, enTablero).<List<String>>json(tarjeta + ".agente"))
        .containsExactly("Lo Pidieron Tambien, Prueba");
    assertThat(leer(admin, enTablero).<List<String>>json(tarjeta + ".otroAutorizado"))
        .containsExactly("Marca Tarde, Prueba");
    ubicarse(p, SEDE, 10);
    tocarYQueDiga(p, "DENTRO");
    assertThat(estadoDeLaSolicitud(otra)).isEqualTo("SIN_EFECTO");
    // La cerró el sistema: la bandeja no se lo atribuye a quien autorizó al otro.
    String cerrada = "$.solicitudes[?(@.solicitud.id == %d)].solicitud.laCerroOtro";
    Respuesta bandeja = leer(admin, "/api/v1/solicitudes");
    assertThat(bandeja.<List<Boolean>>json(cerrada.formatted(otra))).containsExactly(true);
    assertThat(
            bandeja.<List<Boolean>>json(
                "$.solicitudes[?(@.solicitud.agente == 'Marca Tarde, Prueba')].solicitud.laCerroOtro"))
        .containsExactly(false);
    assertThat(
            anotado(
                "SOLICITUD_SIN_EFECTO",
                otra,
                "El puesto se cubrió con el doble turno de Marca Tarde, Prueba"))
        .isEqualTo(1);
    Respuesta r =
        leer(admin, "/api/v1/tablero?fecha=" + t.fechaOperativa() + "&turno=" + t.turno());
    assertThat(
            r.<List<String>>json(
                "$.sedes[*].puestos[?(@.relevoId == " + puesto + ")].solicitud.agente"))
        .containsExactly("Marca Tarde, Prueba");
    assertThat(intentar(admin, "/api/v1/solicitudes/" + otra + "/autorizar", null).estado())
        .isEqualTo(409);

    pasanLasHoras(e, puesto);
    revisor.revisar(reloj.instant());
    otraVezPendiente(puesto);
    // Una que se guardó justo cuando el otro marcaba: cuenta desde que empezó el turno.
    long vieja = pedirDoble(operador, puesto, q, 6);
    comoDueno("UPDATE solicitud SET cuenta_desde = NULL WHERE id = " + vieja);
    r = intentar(admin, "/api/v1/solicitudes/" + vieja + "/autorizar", null);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(409);
    assertThat(r.cuerpo()).contains("Recházala y pídela otra vez");
    assertThat(estadoDeLaSolicitud(vieja)).isEqualTo("PENDIENTE");
    consola(admin, "/api/v1/solicitudes/" + vieja + "/rechazar", null);
    long nueva = autorizarYMarcar(admin, puesto, q, SEDE, 6);
    assertThat(desdeQueSePidio(nueva)).isTrue();
  }

  /**
   * Si las horas de ese doble turno se cuentan desde que se pidió, y no desde que empezó el turno.
   */
  private boolean desdeQueSePidio(long solicitud) {
    return jdbc.sql(
            "SELECT coalesce(cuenta_desde >= date_trunc('minute', solicitado_en), false)"
                + " FROM solicitud WHERE id = :id")
        .param("id", solicitud)
        .query(Boolean.class)
        .single();
  }

  /** Lo mismo, de la cobertura por horas de ese puesto. */
  private boolean coberturaDesdeQueSePidio(long puesto) {
    return jdbc.sql(
            "SELECT a.inicio >= date_trunc('minute', c.solicitado_en) FROM relevo r"
                + " JOIN asignacion a ON a.id = r.asignacion_id"
                + " JOIN cobertura c ON c.asignacion_id = a.id WHERE r.id = :id")
        .param("id", puesto)
        .query(Boolean.class)
        .single();
  }

  @Test
  @DisplayName(
      "Quien dobla en un puesto y después en otro no cobra dos veces las mismas horas: el segundo cuenta"
          + " desde que se pide, en la misma sede, en dos sedes por cobertura, o uno de cada tipo")
  void quienDoblaEnDosPuestosNoCobraDosVecesLoMismo() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    Escena e = conUnasHoras();
    Turnos.TurnoOperativo t = e.turno();
    String sedeUno = sedeNueva(admin, "DOS PUESTOS UNO", 2);
    String sedeDos = sedeNueva(admin, "DOS PUESTOS DOS", 3);
    Persona p = saliente(admin, "49330451", "Dobla En Dos Puestos", t);
    Persona q = saliente(admin, "49330452", "Dobla Y Despues Cubre", t);
    Persona r = saliente(admin, "49330453", "Cubre En Dos Sedes", t);
    Persona s = saliente(admin, "49330454", "Cubre Y Despues Dobla", t);
    long puesto = puestoDeUnAusente("49330455", "Marca No Vino Treinta Y Cinco", t);
    long puesto2 = puestoDeUnAusente("49330456", "Marca No Vino Treinta Y Seis", t);
    long puesto3 = puestoDeUnAusente("49330457", "Marca No Vino Treinta Y Siete", t);
    long puesto4 = puestoDeUnAusente("49330458", "Marca No Vino Treinta Y Ocho", t);
    autorizarYMarcar(admin, puesto, p, SEDE, e.horas());
    autorizarYMarcar(admin, puesto2, q, SEDE, e.horas());
    long deR = pedirCobertura(admin, operador, idDeSede(sedeUno), r, e.horas(), "cubre un puesto");
    ubicarse(r, sedeUno, 10);
    long deS = pedirCobertura(admin, operador, idDeSede(sedeUno), s, e.horas(), "cubre un puesto");
    ubicarse(s, sedeUno, 10);
    pasanLasHoras(e, puesto, puesto2, deR, deS);
    revisor.revisar(reloj.instant());
    otraVezPendiente(puesto);

    // En otro puesto de la misma sede, que nadie había cubierto.
    Respuesta x =
        intentar(
            operador,
            "/api/v1/relevos/" + puesto3 + "/doble-turno",
            "{\"agenteId\":" + p.id() + ",\"horas\":12}");
    assertThat(x.estado()).as(x.cuerpo()).isEqualTo(409);
    assertThat(x.cuerpo()).contains("Al turno le quedan 6 h: pide como máximo 6.");
    assertThat(desdeQueSePidio(autorizarYMarcar(admin, puesto3, p, SEDE, 3))).isTrue();
    assertThat(enElTareo(admin, p.id(), t.fechaOperativa()))
        .containsEntry("horasExtra", 3 + e.horas());
    // Primero en doble turno y después una cobertura en otra sede donde nadie cubrió.
    x =
        intentar(
            operador,
            "/api/v1/coberturas",
            "{\"sedeId\":%d,\"agenteId\":%d,\"motivo\":\"Falta un agente\",\"horas\":7}"
                .formatted(idDeSede(sedeDos), q.id()));
    assertThat(x.estado()).as(x.cuerpo()).isEqualTo(409);
    assertThat(x.cuerpo()).contains("Al turno le quedan 6 h: pide como máximo 6.");
    long deQ = pedirCobertura(admin, operador, idDeSede(sedeDos), q, 3, "cubre un puesto");
    assertThat(coberturaDesdeQueSePidio(deQ)).isTrue();
    // Una cobertura en cada sede.
    long deR2 = pedirCobertura(admin, operador, idDeSede(sedeDos), r, 3, "cubre un puesto");
    assertThat(coberturaDesdeQueSePidio(deR2)).isTrue();
    // Primero una cobertura y después el doble turno en su sede.
    assertThat(desdeQueSePidio(autorizarDoble(admin, puesto4, s, 3))).isTrue();
    // Quien no dobló antes cuenta desde que empezó el turno, como siempre (D115).
    Persona otra = saliente(admin, "49330459", "Dobla Por Primera Vez", t);
    long deOtra = pedirCobertura(admin, operador, idDeSede(sedeDos), otra, 12, "cubre un puesto");
    assertThat(coberturaDesdeQueSePidio(deOtra)).isFalse();
  }

  @Test
  @DisplayName(
      "Si un doble turno cubrió unas horas el puesto de una cobertura y después llega quien iba a"
          + " cubrirlo, a él se le cuentan las que quedaban: el puesto no se paga dos veces")
  void quienLlegaDespuesDeUnDobleCobraLoQueQuedaba() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Escena e = conUnasHoras();
    Turnos.TurnoOperativo t = e.turno();
    Persona b = saliente(admin, "49330501", "Viene De Otra Sede", OTRA_SEDE, t);
    Persona c = saliente(admin, "49330502", "Se Queda Mientras Llega", t);
    long puesto = cobertura(b, SEDE, t, 12);
    autorizarYMarcar(admin, puesto, c, SEDE, e.horas());
    pasanLasHoras(e, puesto);
    comoDueno(
        "UPDATE asignacion SET fin = '"
            + turnos.fin(t)
            + "' WHERE id = (SELECT asignacion_id FROM relevo WHERE id = "
            + puesto
            + ")");
    revisor.revisar(reloj.instant());
    otraVezPendiente(puesto);
    // Viene de otra sede: se valida solo al llegar.
    assertThat(ubicarse(b, SEDE, 10).<String>json("$.llegada.codigo")).isEqualTo("DENTRO");
    // Quedaban 6 horas y cuarto.
    assertThat(enElTareo(admin, b.id(), t.fechaOperativa())).containsEntry("horasExtra", 7);
    assertThat(enElTareo(admin, c.id(), t.fechaOperativa())).containsEntry("horasExtra", e.horas());

    // Si nadie dobló en su puesto, cobra las que le autorizaron, como siempre.
    Persona d = saliente(admin, "49330503", "Llega Y Nadie Lo Cubrio", OTRA_SEDE, t);
    cobertura(d, SEDE, t, 12);
    ubicarse(d, SEDE, 10);
    assertThat(enElTareo(admin, d.id(), t.fechaOperativa())).containsEntry("horasExtra", 12);
  }

  @Test
  @DisplayName(
      "Una cobertura que quedó sin responder no se autoriza después de que ese agente dobló en otro"
          + " puesto: contaría otra vez las mismas horas. Pedida de nuevo, cuenta desde que se pide")
  void laCoberturaViejaNoSeAutorizaDespuesDeDoblar() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    Escena e = conUnasHoras();
    Turnos.TurnoOperativo t = e.turno();
    short sede = idDeSede(sedeNueva(admin, "COBERTURA SIN RESPONDER", 2));
    Persona p = saliente(admin, "49330511", "Nadie Le Respondio", t);
    consola(
        operador,
        "/api/v1/coberturas",
        "{\"sedeId\":%d,\"agenteId\":%d,\"motivo\":\"Falta un agente en la sede\",\"horas\":12}"
            .formatted(sede, p.id()));
    String vieja = texto("SELECT max(id) FROM cobertura WHERE agente_id = :id", p.id());
    long puesto = puestoDeUnAusente("49330512", "Marca No Vino Cuarenta Y Uno", t);
    autorizarYMarcar(admin, puesto, p, SEDE, e.horas());
    pasanLasHoras(e, puesto);
    comoDueno(
        "UPDATE cobertura SET solicitado_en = solicitado_en - interval '45 minutes' WHERE id = "
            + vieja);
    revisor.revisar(reloj.instant());
    Respuesta r = intentar(admin, "/api/v1/coberturas/" + vieja + "/autorizar", null);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(409);
    assertThat(r.cuerpo()).contains("Recházala y pídela otra vez");
    consola(admin, "/api/v1/coberturas/" + vieja + "/rechazar", null);
    long nueva = pedirCobertura(admin, operador, sede, p, 3, "cubre un puesto");
    assertThat(coberturaDesdeQueSePidio(nueva)).isTrue();
  }

  @Test
  @DisplayName(
      "Si anoche trabajó en otra sede por un cambio de sede, «donde acaba de trabajar» es esa: ahí la"
          + " cobertura se marca con el botón, y en su sede de siempre se valida sola al llegar")
  void laCoberturaMiraDondeDeVerdadTrabajo() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Turnos.TurnoOperativo t = enMedioDelTurno();
    Persona p = saliente(admin, "49330521", "Apoyo Anoche Y Se Queda", OTRA_SEDE, t);
    Persona q = saliente(admin, "49330522", "Apoyo Anoche Y Vuelve", OTRA_SEDE, t);
    for (Persona x : List.of(p, q)) {
      anocheApoyoEn(SEDE, x, t);
    }
    long donde = cobertura(p, SEDE, t, 5);
    veElBoton(p);
    assertThat(ubicarse(p, SEDE, 10).<Object>json("$.llegada")).isNull();
    assertThat(estadoDelPuesto(donde)).isEqualTo("PENDIENTE");
    tocarYQueDiga(p, "DENTRO");

    long suya = cobertura(q, OTRA_SEDE, t, 5);
    assertThat(inicio(q).<String>json("$.turno.tipo")).isEqualTo("TITULAR");
    assertThat(ubicarse(q, OTRA_SEDE, 10).<String>json("$.llegada.codigo")).isEqualTo("DENTRO");
    assertThat(estadoDelPuesto(suya)).isEqualTo("VALIDADO");
  }

  /** El turno anterior salió de su sede a apoyar en esa, y llegó. */
  private void anocheApoyoEn(String sede, Persona p, Turnos.TurnoOperativo t) throws Exception {
    Turnos.TurnoOperativo antes = Turnos.anterior(t);
    long destino =
        puestoDeUnAusente("4933053" + SERIE.incrementAndGet() % 10, "No Vino", sede, antes);
    comoDueno(
        """
        INSERT INTO solicitud (tipo, relevo_id, sede_id, zona_id, fecha_operativa, turno, agente_id,
               sede_origen_id, relevo_origen_id, motivo, solicitado_por, estado, resuelto_por,
               resuelto_en, llegada_en, llegada_distancia_m)
        SELECT 'CAMBIO_SEDE', d.id, d.sede_id, s.zona_id, d.fecha_operativa, d.turno, a.agente_id,
               o.sede_id, o.id, 'Apoyo de anoche en otra sede', (SELECT min(id) FROM usuario),
               'AUTORIZADA', (SELECT min(id) FROM usuario), now(), now(), 5
          FROM relevo d JOIN sede s ON s.id = d.sede_id, relevo o
          JOIN asignacion a ON a.id = o.asignacion_id
         WHERE d.id = DESTINO AND a.agente_id = AGENTE AND o.fecha_operativa = d.fecha_operativa
           AND o.turno = d.turno;
        """
            .replace("DESTINO", String.valueOf(destino))
            .replace("AGENTE", String.valueOf(p.id())));
  }

  @Test
  @DisplayName(
      "Marcar el doble turno mientras el operador cancela el envío del retén: ninguno se queda trabado")
  void marcarYCancelarElRetenNoSeTraban() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Turnos.TurnoOperativo t = enMedioDelTurno();
    Persona p = saliente(admin, "49330461", "Toca Y Cancelan Al Reten", t);
    long puesto = puestoDeUnAusente("49330462", "Marca No Vino Treinta Y Nueve", t);
    long asignacion = programar(agente("49330463", "Reten Que Cancelan"), null, t);
    long solicitud = autorizarDoble(admin, puesto, p, 5);
    consola(
        sesion("OPERADOR", null),
        "/api/v1/relevos/" + puesto + "/reten",
        "{\"asignacionId\":" + asignacion + "}");
    ubicarse(p, SEDE, 10);
    long envio = operacion.retenEnCamino(puesto).orElseThrow().id();
    long quien =
        jdbc.sql("SELECT min(id) FROM usuario WHERE estado = 'ACTIVO'").query(Long.class).single();
    ExecutorService hilo = Executors.newSingleThreadExecutor();
    try {
      // Cancelar toca primero el envío y después la bitácora: en medio, el agente toca el botón.
      Future<Respuesta> toque =
          new TransactionTemplate(transacciones)
              .execute(
                  x -> {
                    assertThat(
                            operacion.cerrarEnvioReten(
                                envio, "CANCELADO", quien, "Ya no hace falta en el puesto"))
                        .isEqualTo(1);
                    Future<Respuesta> f = hilo.submit(() -> tocar(p));
                    esperarQueAlguienEspere();
                    bitacora.delSistema("RETEN_CANCELADO", Map.of("envio", String.valueOf(envio)));
                    return f;
                  });
      Respuesta r = toque.get(60, TimeUnit.SECONDS);
      assertThat(r.<String>json("$.codigo")).as(r.cuerpo()).isEqualTo("DENTRO");
    } finally {
      hilo.shutdownNow();
    }
    marcado(puesto, solicitud, p, 5);
    assertThat(texto("SELECT estado FROM envio_reten WHERE relevo_id = :id", puesto))
        .isEqualTo("CANCELADO");
  }

  /** Espera hasta que en la base haya una operación detenida por el candado de otra. */
  private void esperarQueAlguienEspere() {
    for (int i = 0; i < 200; i++) {
      int esperan =
          jdbc.sql(
                  "SELECT count(*) FROM pg_stat_activity WHERE datname = current_database()"
                      + " AND cardinality(pg_blocking_pids(pid)) > 0")
              .query(Integer.class)
              .single();
      if (esperan > 0) {
        return;
      }
      try {
        Thread.sleep(50);
      } catch (InterruptedException e) {
        throw new IllegalStateException(e);
      }
    }
    throw new AssertionError("Nadie quedó esperando");
  }

  @Test
  @DisplayName(
      "Quien cubrió por horas dos veces y además tiene su turno: la programación muestra los tres y el"
          + " Excel cuenta un solo día de día")
  void laProgramacionMuestraTodosSusTurnos() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    LocalDate dia = reloj.instant().atZone(Turnos.LIMA).toLocalDate();
    Turnos.TurnoOperativo deDia = new Turnos.TurnoOperativo(dia, Turnos.Turno.DIURNO);
    long p = agente("49330471", "Tiene Tres Turnos");
    long q = agente("49330472", "Tiene Dos Turnos");
    for (long x : new long[] {p, q}) {
      programar(x, OTRA_SEDE, new Turnos.TurnoOperativo(dia, Turnos.Turno.NOCTURNO));
      long primera = programar(x, SEDE, deDia);
      if (x == p) {
        comoDueno("UPDATE asignacion SET termino_en = fin WHERE id = " + primera);
        long segunda = programar(p, SEDE_DE_APOYO, deDia);
        comoDueno(
            "UPDATE asignacion SET inicio = inicio + interval '260 minutes' WHERE id = " + segunda);
      }
    }
    int i = dia.getDayOfWeek().getValue() - 1;
    Respuesta r = leer(admin, "/api/v1/programacion/semana?desde=" + dia.minusDays(i));
    String casilla = "$.filas[?(@.id == %d)].dias[" + i + "]";
    assertThat(r.<List<Map<String, Object>>>json(casilla.formatted(p)).get(0))
        .containsEntry("tipo", "DIURNO")
        .containsEntry("ademas", "D · " + SEDE_DE_APOYO + " + N · " + OTRA_SEDE);
    assertThat(r.<List<Map<String, Object>>>json(casilla.formatted(q)).get(0))
        .containsEntry("tipo", "DIURNO")
        .containsEntry("ademas", "N · " + OTRA_SEDE);

    byte[] xlsx =
        mvc.perform(get("/api/v1/programacion/excel?mes=" + YearMonth.from(dia)).cookie(admin))
            .andReturn()
            .getResponse()
            .getContentAsByteArray();
    String hoja = "";
    try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(xlsx))) {
      for (ZipEntry e = z.getNextEntry(); e != null; e = z.getNextEntry()) {
        if (e.getName().equals("xl/worksheets/sheet1.xml")) {
          hoja = new String(z.readAllBytes(), StandardCharsets.UTF_8);
        }
      }
    }
    for (String nombre : List.of("Tiene Tres Turnos, Prueba", "Tiene Dos Turnos, Prueba")) {
      String fila =
          Stream.of(hoja.split("<row ")).filter(f -> f.contains(nombre)).findFirst().orElseThrow();
      // Los diez números del final: días de día, de noche… y, el penúltimo, dobles turnos.
      List<String> numeros =
          Pattern.compile("<v>([0-9]+)</v>").matcher(fila).results().map(x -> x.group(1)).toList();
      numeros = numeros.subList(numeros.size() - 10, numeros.size());
      assertThat(numeros)
          .as(nombre)
          .containsExactly("1", "1", "0", "0", "0", "0", "0", "0", "1", "0");
    }
  }
}
