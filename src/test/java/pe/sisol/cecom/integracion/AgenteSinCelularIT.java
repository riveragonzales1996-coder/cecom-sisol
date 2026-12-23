package pe.sisol.cecom.integracion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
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
import org.springframework.transaction.support.TransactionTemplate;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.asistencia.ServicioAsistencia;
import pe.sisol.cecom.configuracion.ServicioHorarios;
import pe.sisol.cecom.dominio.Geo;
import pe.sisol.cecom.dominio.Turnos;
import pe.sisol.cecom.fuerazona.ServicioFueraDeZona;
import pe.sisol.cecom.operacion.RevisorDeDobles;
import pe.sisol.cecom.operacion.ServicioIngresoAMano;
import pe.sisol.cecom.reportes.ServicioReportes;

/**
 * D275: a quien no tiene celular le registra el ingreso una persona. El administrador lo marca «No
 * tiene celular» y el operador escribe a qué hora llegó y por qué lo sabe; se corrige o se anula
 * con otro motivo y lo anterior queda a la vista. Nunca lleva ubicación ni distancia, y quien tiene
 * su app sigue igual. Sistema completo con un PostgreSQL REAL. Agentes ficticios propios (DNI
 * 4935…) y sedes que crea cada prueba.
 *
 * <p>No se mueve el reloj: se mueve el horario de los turnos, solo dentro de esta prueba.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AgenteSinCelularIT extends ConBaseDeDatos {

  static final String CLAVE = "Clave-De-Prueba-74";
  static final String CELULAR =
      "{\"modelo\":\"Redmi Note 12\",\"android\":\"13\",\"app\":\"0.6.18\"}";

  /** La dirección de las sedes que crean estas pruebas. */
  static final String DIRECCION = "Av. De Prueba 274";

  static final String MOTIVO = "El supervisor lo vio en la puerta";

  /** Lo que dicen el tareo, el Excel y el parte si nadie registró a quien no tiene celular. */
  static final String NADIE_LO_REGISTRO =
      "No tiene celular y nadie registró su ingreso: confirma si vino.";

  static final AtomicInteger SERIE = new AtomicInteger(7400);
  static final DateTimeFormatter HORA = DateTimeFormatter.ofPattern("HH:mm").withZone(Turnos.LIMA);
  static final DateTimeFormatter EL_DIA =
      DateTimeFormatter.ofPattern("'el' dd/MM 'a las' HH:mm").withZone(Turnos.LIMA);

  @Autowired MockMvc mvc;
  @Autowired JdbcClient jdbc;
  @Autowired PasswordEncoder codificador;
  @Autowired Turnos turnos;
  @Autowired Clock reloj;
  @Autowired ServicioHorarios horarios;
  @Autowired RevisorDeDobles revisor;
  @Autowired ServicioIngresoAMano ingresos;
  @Autowired ServicioReportes reportes;
  @Autowired ServicioAsistencia asistencia;
  @Autowired ServicioFueraDeZona fueraDeZona;
  @Autowired PlatformTransactionManager transacciones;

  /** El horario vuelve a ser el de la base y las sedes de esta prueba dejan de pedir agentes. */
  @AfterEach
  void comoEstaba() {
    horarios.cargar();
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

    /** Salió bien y dice todo esto. */
    Respuesta bien(String... textos) {
      assertThat(estado).as(cuerpo).isEqualTo(200);
      for (String texto : textos) {
        assertThat(this.<String>json("$.mensaje")).contains(texto);
      }
      return this;
    }

    /** Se rechazó con ese código y exactamente ese texto. */
    void rechazado(int codigo, String texto) {
      assertThat(estado).as(cuerpo).isEqualTo(codigo);
      assertThat(this.<String>json("$.mensaje")).isEqualTo(texto);
    }
  }

  record Persona(long id, String secreto) {}

  private Respuesta ejecutar(MockHttpServletRequestBuilder pedido) throws Exception {
    MvcResult r = mvc.perform(pedido).andReturn();
    return new Respuesta(
        r.getResponse().getStatus(), r.getResponse().getContentAsString(StandardCharsets.UTF_8));
  }

  /** Crea una persona de la consola con ese rol (y zona, si se da) y entra con ella. */
  Cookie sesion(String rol, String zona) throws Exception {
    String usuario = rol.toLowerCase(Locale.ROOT) + ".sincel" + SERIE.incrementAndGet();
    jdbc.sql(
            "INSERT INTO usuario (usuario, nombre, rol_id, zona_id, hash_clave, debe_cambiar_clave)"
                + " VALUES (:u, 'Persona de Prueba', (SELECT id FROM rol WHERE codigo = :r),"
                + " (SELECT id FROM zona WHERE codigo = :z), :h, false)")
        .param("u", usuario)
        .param("r", rol)
        .param("z", zona, Types.VARCHAR)
        .param("h", codificador.encode(CLAVE))
        .update();
    String ip = "10.35." + (SERIE.incrementAndGet() % 250) + ".1";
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

  /** Lo que envía la app del agente, salga bien o no. */
  Respuesta app(MockHttpServletRequestBuilder pedido, String secreto, String json)
      throws Exception {
    MockHttpServletRequestBuilder p = pedido;
    if (secreto != null) {
      p = p.header("Authorization", "Bearer " + secreto);
    }
    if (json != null) {
      p = p.contentType(MediaType.APPLICATION_JSON).content(json);
    }
    return ejecutar(
        p.with(
            x -> {
              x.setRemoteAddr("10.35.200.1");
              return x;
            }));
  }

  static String motivo(String texto) {
    return "{\"motivo\":\"" + texto + "\"}";
  }

  static String horaYMotivo(String hora, String texto) {
    return "{\"hora\":\"" + hora + "\",\"motivo\":\"" + texto + "\"}";
  }

  // -- personas

  long agente(String dni, String apellidos) {
    return jdbc.sql(
            "INSERT INTO agente (dni, nombres, apellidos, zona_id) VALUES (:d, 'Prueba', :a,"
                + " (SELECT id FROM zona WHERE codigo = 'CENTRO')) RETURNING id")
        .param("d", dni)
        .param("a", apellidos)
        .query(Long.class)
        .single();
  }

  /** Lo marca «No tiene celular», como el administrador en Programación → Personal. */
  void marcar(Cookie admin, long agente) throws Exception {
    intentar(
            admin,
            "/api/v1/personal/agentes/" + agente + "/sin-celular",
            motivo("Se lo robaron el lunes"))
        .bien("quedó marcado «No tiene celular»");
  }

  long sinCelular(Cookie admin, String dni, String apellidos) throws Exception {
    long id = agente(dni, apellidos);
    marcar(admin, id);
    return id;
  }

  String codigo(Cookie admin, long agente) throws Exception {
    return consola(admin, "/api/v1/personal/agentes/" + agente + "/app/codigo", null)
        .json("$.codigo");
  }

  Respuesta activar(String dni, String codigo) throws Exception {
    return app(
        post("/api/app/v1/activar"),
        null,
        "{\"dni\":\"" + dni + "\",\"codigo\":\"" + codigo + "\",\"celular\":" + CELULAR + "}");
  }

  /** Un agente con la app activada en su celular y el aviso de ubicación aceptado. */
  Persona conApp(Cookie admin, String dni, String apellidos) throws Exception {
    long id = agente(dni, apellidos);
    return new Persona(id, conSuApp(admin, id, dni));
  }

  /** Activa la app en su celular y acepta el aviso. Devuelve el secreto de ese celular. */
  String conSuApp(Cookie admin, long agente, String dni) throws Exception {
    String secreto = activar(dni, codigo(admin, agente)).json("$.secreto");
    String aviso = app(get("/api/app/v1/inicio"), secreto, null).json("$.aviso.version");
    app(
        post("/api/app/v1/consentimiento"),
        secreto,
        "{\"version\":\"" + aviso + "\",\"aceptado\":true}");
    return secreto;
  }

  /** Lo que ve el administrador de la app de ese agente en Personal. */
  Map<String, Object> enPersonal(Cookie admin, long agente) throws Exception {
    return leer(admin, "/api/v1/personal/app")
        .<List<Map<String, Object>>>json("$[?(@.agenteId == " + agente + ")]")
        .get(0);
  }

  // -- turnos, sedes y puestos

  /** Un turno en curso y con qué horario se armó. */
  record Escena(Turnos.TurnoOperativo turno, LocalTime empezo, LocalTime termina, int horas) {}

  private static Map<LocalDate, Turnos.Horario> horario(LocalTime empezo, LocalTime termina) {
    return Map.of(
        LocalDate.EPOCH,
        empezo.isBefore(termina)
            ? new Turnos.Horario(empezo, termina)
            : new Turnos.Horario(termina, empezo));
  }

  /**
   * Un turno en curso que empezó hace hora y media y al que le quedan 6 horas. Después se puede
   * hacer que «pasen» 45 minutos: «horas» son las que hay que autorizar para que a esas horas les
   * falte ahora media hora.
   */
  Escena enMedioDelTurno() {
    ZonedDateTime ahora = reloj.instant().atZone(Turnos.LIMA).truncatedTo(ChronoUnit.MINUTES);
    // De 01:30 a 02:15, empezó hace dos y media: así los 45 minutos no llevan el inicio a ayer.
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

  /** «Pasan» 45 minutos: las horas de la escena terminaron hace un cuarto de hora. */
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
                 llegada_en = llegada_en - interval '45 minutes' WHERE relevo_id = PUESTO;
          UPDATE relevo SET validado_en = validado_en - interval '45 minutes' WHERE id = PUESTO;
          UPDATE ingreso_a_mano SET llego_en = llego_en - interval '45 minutes'
           WHERE relevo_id = PUESTO;
          UPDATE asignacion SET inicio = inicio - interval '45 minutes',
                 fin = CASE WHEN EXISTS (SELECT 1 FROM cobertura c
                                          WHERE c.asignacion_id = asignacion.id)
                            THEN fin - interval '45 minutes' ELSE fin END
           WHERE id = (SELECT asignacion_id FROM relevo WHERE id = PUESTO);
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
  String sede(Cookie admin, String nombre, int pide) throws Exception {
    consola(
        admin,
        "/api/v1/mapa/sedes",
        "{\"nombre\":\""
            + nombre
            + "\",\"zona\":\"CENTRO\",\"direccion\":\""
            + DIRECCION
            + "\",\"latitud\":-12.0530,\"longitud\":-77.0450,\"radioM\":80}");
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

  /** Lo programa en ese turno, como titular de una sede o como retén de la zona (sede null). */
  long programar(long agente, String sede, Turnos.TurnoOperativo t) {
    return jdbc.sql(
            "INSERT INTO asignacion (agente_id, tipo, sede_id, zona_id, fecha_operativa, turno,"
                + " inicio, fin) SELECT :a, :tipo, (SELECT id FROM sede WHERE codigo = :s),"
                + " (SELECT id FROM zona WHERE codigo = 'CENTRO'), :f, :t, :i, :fin RETURNING id")
        .param("a", agente)
        .param("tipo", sede == null ? "RETEN" : "TITULAR")
        .param("s", sede, Types.VARCHAR)
        .param("f", t.fechaOperativa())
        .param("t", t.turno().name())
        .param("i", OffsetDateTime.ofInstant(turnos.inicio(t), ZoneOffset.UTC))
        .param("fin", OffsetDateTime.ofInstant(turnos.fin(t), ZoneOffset.UTC))
        .query(Long.class)
        .single();
  }

  /** Su puesto de titular en ese turno, pendiente. */
  long puesto(long agente, String sede, Turnos.TurnoOperativo t) {
    return jdbc.sql(
            "INSERT INTO relevo (asignacion_id, sede_id, fecha_operativa, turno) SELECT id,"
                + " sede_id, fecha_operativa, turno FROM asignacion WHERE id = :a RETURNING id")
        .param("a", programar(agente, sede, t))
        .query(Long.class)
        .single();
  }

  /** Deja validado un puesto, como si la persona hubiera marcado su llegada a esa hora. */
  void validar(long relevo, Instant hora) {
    jdbc.sql(
            "UPDATE relevo SET estado = 'VALIDADO', validado_por = (SELECT min(id) FROM usuario),"
                + " validado_en = :h, fase_al_validar = 1 WHERE id = :r")
        .param("h", OffsetDateTime.ofInstant(hora, ZoneOffset.UTC))
        .param("r", relevo)
        .update();
  }

  /** Trabajó en esa sede el turno anterior: se puede quedar en doble turno. */
  long trabajoAntes(long agente, String sede, Turnos.TurnoOperativo t) {
    Turnos.TurnoOperativo antes = Turnos.anterior(t);
    long relevo = puesto(agente, sede, antes);
    validar(relevo, turnos.inicio(antes).plusSeconds(120));
    return relevo;
  }

  // -- lo que se hace con un puesto

  Respuesta registrar(Cookie c, long puesto, String hora) throws Exception {
    return intentar(c, "/api/v1/relevos/" + puesto + "/ingreso-a-mano", horaYMotivo(hora, MOTIVO));
  }

  Respuesta corregir(Cookie c, long ingreso, String hora) throws Exception {
    return intentar(
        c,
        "/api/v1/ingresos-a-mano/" + ingreso + "/corregir",
        horaYMotivo(hora, "Me equivoqué de hora al escribir"));
  }

  Respuesta anular(Cookie c, long ingreso) throws Exception {
    return intentar(
        c, "/api/v1/ingresos-a-mano/" + ingreso + "/anular", motivo("Era otra persona, no él"));
  }

  Respuesta registrarDoble(Cookie c, long solicitud) throws Exception {
    return intentar(
        c,
        "/api/v1/solicitudes/" + solicitud + "/ingreso-a-mano",
        motivo("Lo confirmó el supervisor por teléfono"));
  }

  /** El ingreso a mano que vale ahora en ese puesto. */
  long vigente(long puesto) {
    return Long.parseLong(texto("SELECT ingreso_a_mano_id FROM relevo WHERE id = :id", puesto));
  }

  /** El operador pide que se quede esas horas en ese puesto y el administrador lo autoriza. */
  long autorizarDoble(Cookie admin, Cookie operador, long puesto, long agente, int horas)
      throws Exception {
    consola(
        operador,
        "/api/v1/relevos/" + puesto + "/doble-turno",
        "{\"agenteId\":" + agente + ",\"horas\":" + horas + "}");
    long solicitud =
        Long.parseLong(texto("SELECT max(id) FROM solicitud WHERE relevo_id = :id", puesto));
    consola(admin, "/api/v1/solicitudes/" + solicitud + "/autorizar", null);
    return solicitud;
  }

  String texto(String sql, long id) {
    return jdbc.sql(sql).param("id", id).query(String.class).single();
  }

  int contar(String sql, long id) {
    return jdbc.sql(sql).param("id", id).query(Integer.class).single();
  }

  String estado(long puesto) {
    return texto("SELECT estado FROM relevo WHERE id = :id", puesto);
  }

  /** Estado, hora validada, si es a mano y lo que NO debe tener: lectura, distancia y fase. */
  String como(long puesto) {
    return texto(
        "SELECT concat_ws('/', estado, to_char(validado_en AT TIME ZONE 'America/Lima', 'HH24:MI'),"
            + " ingreso_a_mano_id IS NOT NULL, lectura_id, distancia_m, fase_al_validar)"
            + " FROM relevo WHERE id = :id",
        puesto);
  }

  static String tablero(Turnos.TurnoOperativo t) {
    return "/api/v1/tablero?fecha=" + t.fechaOperativa() + "&turno=" + t.turno().name();
  }

  /** La tarjeta de ese puesto en «Sedes y relevos». */
  Map<String, Object> tarjeta(Cookie c, long puesto, Turnos.TurnoOperativo t) throws Exception {
    return leer(c, tablero(t))
        .<List<Map<String, Object>>>json("$.sedes[*].puestos[?(@.relevoId == " + puesto + ")]")
        .get(0);
  }

  /** Lo registrado a mano en ese puesto, como sale en su tarjeta. */
  @SuppressWarnings("unchecked")
  List<Map<String, Object>> aMano(Cookie c, long puesto, Turnos.TurnoOperativo t) throws Exception {
    return (List<Map<String, Object>>) tarjeta(c, puesto, t).get("aMano");
  }

  /** Lo que dice el tareo de esa persona ese día. */
  Map<String, Object> enElTareo(Cookie admin, long agente, LocalDate dia) throws Exception {
    return leer(admin, "/api/v1/tareo?mes=" + YearMonth.from(dia))
        .<List<Map<String, Object>>>json(
            "$.filas[?(@.id == " + agente + ")].dias[" + (dia.getDayOfMonth() - 1) + "]")
        .get(0);
  }

  /** Lo que dice el parte de ese día de una persona en esa lista («aMano» o «sinRelevo»). */
  List<Map<String, Object>> enElParte(Cookie c, LocalDate dia, String lista, String apellidos)
      throws Exception {
    return leer(c, "/api/v1/parte?fecha=" + dia)
        .json("$." + lista + "[?(@.agente == '" + apellidos + ", Prueba')]");
  }

  /** Cuántos de los validados de ese turno se registraron a mano, según el parte. */
  int aManoEnElParte(Cookie c, Turnos.TurnoOperativo t) throws Exception {
    return leer(c, "/api/v1/parte?fecha=" + t.fechaOperativa())
        .<List<Integer>>json("$.turnos[?(@.turno == '" + t.turno().name() + "')].aMano")
        .get(0);
  }

  private static final Pattern HOJA = Pattern.compile("<sheet name=\"([^\"]+)\"");
  private static final Pattern FILA = Pattern.compile("<row [^>]*>(.*?)</row>");
  private static final Pattern CELDA =
      Pattern.compile("<c r=\"([A-Z]+)\\d+\"[^>]*>(?:<v>|<is><t [^>]*>)(.*?)</");

  /**
   * El Excel del tareo del mes de ese día: cada hoja, en su orden, con sus filas; cada fila, por el
   * título de la columna (sin las celdas vacías).
   */
  Map<String, List<Map<String, String>>> excel(Cookie admin, LocalDate dia) throws Exception {
    MvcResult x =
        mvc.perform(get("/api/v1/tareo/excel?mes=" + YearMonth.from(dia)).cookie(admin))
            .andReturn();
    assertThat(x.getResponse().getStatus()).isEqualTo(200);
    Map<String, String> partes = new HashMap<>();
    try (ZipInputStream zip =
        new ZipInputStream(new ByteArrayInputStream(x.getResponse().getContentAsByteArray()))) {
      for (ZipEntry e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) {
        partes.put(e.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
      }
    }
    Map<String, List<Map<String, String>>> hojas = new LinkedHashMap<>();
    int n = 0;
    for (MatchResult h : HOJA.matcher(partes.get("xl/workbook.xml")).results().toList()) {
      Map<String, String> titulos = new HashMap<>();
      List<Map<String, String>> filas = new ArrayList<>();
      for (MatchResult f :
          FILA.matcher(partes.get("xl/worksheets/sheet" + ++n + ".xml")).results().toList()) {
        Map<String, String> fila = new LinkedHashMap<>();
        for (MatchResult c : CELDA.matcher(f.group(1)).results().toList()) {
          if (titulos.containsKey(c.group(1))) {
            fila.put(titulos.get(c.group(1)), c.group(2));
          } else if (filas.isEmpty() && fila.isEmpty()) {
            titulos.put(c.group(1), c.group(2));
          }
        }
        if (!fila.isEmpty()) {
          filas.add(fila);
        }
      }
      hojas.put(h.group(1), filas);
    }
    return hojas;
  }

  /** Las filas de esa persona en una hoja del Excel. */
  static List<Map<String, String>> suyas(
      Map<String, List<Map<String, String>>> libro, String hoja, String columna, String apellidos) {
    return libro.get(hoja).stream()
        .filter(f -> (apellidos + ", Prueba").equals(f.get(columna)))
        .toList();
  }

  /**
   * Hace algo y lo deshace todo: ni la configuración ni las alertas que salgan quedan guardadas.
   * Así se puede preguntar qué pasaría a otra hora sin tocar a nadie más.
   */
  private void sinDejarRastro(Runnable que) {
    new TransactionTemplate(transacciones)
        .executeWithoutResult(
            tx -> {
              tx.setRollbackOnly();
              que.run();
            });
  }

  /** Los detalles de la bitácora con esa acción de esa persona, del más antiguo al más nuevo. */
  List<String> enLaBitacora(String accion, String apellidos) {
    return jdbc.sql(
            "SELECT detalle::text FROM bitacora WHERE accion = :a"
                + " AND detalle ->> 'agente' = :g ORDER BY id")
        .param("a", accion)
        .param("g", apellidos + ", Prueba")
        .query(String.class)
        .list();
  }

  // -- la app de quien sí tiene celular

  Respuesta enviar(Persona p, String sede, double metros, Duration hace) throws Exception {
    double[] punto =
        jdbc.sql("SELECT latitud, longitud FROM sede WHERE codigo = :s")
            .param("s", sede)
            .query((rs, n) -> new double[] {rs.getDouble(1), rs.getDouble(2)})
            .single();
    String lectura =
        String.format(
            Locale.ROOT,
            "{\"uuid\":\"%s\",\"latitud\":%.6f,\"longitud\":%.6f,\"precision\":8.0,\"bateria\":77,"
                + "\"horaCelular\":\"%s\",\"edadMs\":%d,\"secuencia\":%d,\"simulada\":false,"
                + "\"proveedor\":\"gps\"}",
            UUID.randomUUID(),
            punto[0] + Math.toDegrees(metros / Geo.RADIO_TIERRA_M),
            punto[1],
            reloj.instant().minus(hace),
            hace.toMillis(),
            SERIE.incrementAndGet());
    Respuesta r =
        app(post("/api/app/v1/lecturas"), p.secreto(), "{\"lecturas\":[" + lectura + "]}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    return r;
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
      "1. La marca la pone y la quita solo el administrador, con motivo. Al ponerla el celular se"
          + " desconecta y el código se anula; con un código nuevo sigue puesta y se quita sola al"
          + " activar la app")
  void laMarca() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Persona p = conApp(admin, "49350001", "Robado Uno");
    String ruta = "/api/v1/personal/agentes/" + p.id() + "/sin-celular";
    for (Cookie otro : List.of(sesion("OPERADOR", null), sesion("SUPERVISOR", "CENTRO"))) {
      assertThat(intentar(otro, ruta, motivo("Se lo robaron el lunes")).estado()).isEqualTo(403);
      assertThat(intentar(otro, ruta + "/quitar", null).estado()).isEqualTo(403);
    }
    intentar(admin, ruta, motivo("robo"))
        .rechazado(400, "Escribe por qué no tiene celular (mínimo 10 letras).");
    intentar(admin, ruta + "/quitar", null)
        .rechazado(
            409, "Robado Uno, Prueba no está marcado «No tiene celular»: no hay nada que quitar.");
    assertThat(enPersonal(admin, p.id()))
        .containsEntry("estado", "ACTIVA")
        .containsEntry("sinCelularDesde", null)
        .containsEntry("sinCelularMotivo", null);

    // Al marcarlo se desconecta su celular y se anula el código que tuviera pendiente.
    String pendiente = codigo(admin, p.id());
    intentar(admin, ruta, motivo("Se lo robaron el lunes"))
        .bien("Robado Uno, Prueba quedó marcado «No tiene celular».", "Su app se desconectó.");
    assertThat(app(get("/api/app/v1/inicio"), p.secreto(), null).estado()).isEqualTo(401);
    assertThat(activar("49350001", pendiente).estado()).isNotEqualTo(200);
    Map<String, Object> suya = enPersonal(admin, p.id());
    assertThat(suya)
        .containsEntry("estado", "BLOQUEADA")
        .containsEntry("sinCelularMotivo", "Se lo robaron el lunes");
    assertThat((String) suya.get("sinCelularDesde")).matches("\\d\\d/\\d\\d \\d\\d:\\d\\d");
    intentar(admin, ruta, motivo("Se lo robaron otra vez"))
        .rechazado(
            409, "Robado Uno, Prueba ya está marcado «No tiene celular». Actualiza la pantalla.");

    // Con un código nuevo sigue marcado: todavía no tiene la app. Al activarla se quita sola.
    String nuevo = codigo(admin, p.id());
    assertThat(enPersonal(admin, p.id()))
        .containsEntry("sinCelularMotivo", "Se lo robaron el lunes");
    assertThat(activar("49350001", nuevo).estado()).isEqualTo(200);
    assertThat(enPersonal(admin, p.id()))
        .containsEntry("estado", "ACTIVA")
        .containsEntry("sinCelularDesde", null);
    assertThat(
            texto(
                "SELECT (hasta IS NOT NULL) || '/' || (quitada_por IS NULL)"
                    + " FROM agente_sin_celular WHERE agente_id = :id",
                p.id()))
        .isEqualTo("true/true");
    assertThat(enLaBitacora("APP_ACTIVADA", "Robado Uno"))
        .satisfiesExactly(
            primera -> assertThat(primera).doesNotContain("marca_sin_celular"),
            segunda -> assertThat(segunda).contains("\"marca_sin_celular\": \"quitada\""));

    // Puesta por error, la quita el administrador. Queda la historia de las dos.
    marcar(admin, p.id());
    intentar(admin, ruta + "/quitar", null)
        .bien("Robado Uno, Prueba ya no está marcado «No tiene celular».");
    assertThat(contar("SELECT count(*) FROM agente_sin_celular WHERE agente_id = :id", p.id()))
        .isEqualTo(2);
    assertThat(enLaBitacora("AGENTE_SIN_CELULAR", "Robado Uno"))
        .hasSize(2)
        .allSatisfy(
            d ->
                assertThat(d)
                    .contains("\"motivo\": \"Se lo robaron el lunes\"")
                    .contains("\"celular\": \"bloqueado\"")
                    .doesNotContain("49350001"));
    assertThat(enLaBitacora("AGENTE_CON_CELULAR", "Robado Uno"))
        .singleElement()
        .satisfies(d -> assertThat(d).contains("\"desde\"").doesNotContain("49350001"));
  }

  @Test
  @DisplayName(
      "2. Sin la marca no se registra a mano aunque se llame directo a la ruta; con la app activa"
          + " tampoco, aunque la marca siguiera puesta")
  void sinLaMarcaNo() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    Turnos.TurnoOperativo t = enMedioDelTurno().turno();
    String sede = sede(admin, "SIN CEL DOS", 2);
    String hora = HORA.format(turnos.inicio(t));
    long sinApp = puesto(agente("49350011", "Sin App Ni Marca"), sede, t);
    registrar(operador, sinApp, hora)
        .rechazado(
            409,
            "Sin App Ni Marca, Prueba no está marcado «No tiene celular». Lo marca el administrador"
                + " en Programación → Personal.");
    assertThat(tarjeta(operador, sinApp, t))
        .containsEntry("sinCelular", false)
        .containsEntry("sinApp", true);

    Persona p = conApp(admin, "49350012", "Con Su App");
    long suyo = puesto(p.id(), sede, t);
    jdbc.sql(
            "INSERT INTO agente_sin_celular (agente_id, motivo, puesta_por) SELECT :a,"
                + " 'Marca que no debería estar', min(u.id) FROM usuario u"
                + " JOIN rol r ON r.id = u.rol_id WHERE r.codigo = 'ADMIN' AND u.estado = 'ACTIVO'")
        .param("a", p.id())
        .update();
    assertThat(registrar(operador, suyo, hora).estado()).isEqualTo(409);
    assertThat(tarjeta(operador, suyo, t))
        .containsEntry("sinCelular", false)
        .containsEntry("sinApp", false)
        .containsEntry("aMano", List.of());
    assertThat(estado(sinApp)).isEqualTo("PENDIENTE");
    assertThat(estado(suyo)).isEqualTo("PENDIENTE");
  }

  @Test
  @DisplayName(
      "3. Registrar: el puesto queda cubierto con la hora escrita y la del registro, sin ubicación ni"
          + " distancia, y la tarjeta lo dice aparte. El retén que venía queda libre. El supervisor no"
          + " registra, pero lo ve. Dos a la vez: gana el primero")
  void registrarElIngreso() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    Cookie supervisor = sesion("SUPERVISOR", "CENTRO");
    Turnos.TurnoOperativo t = enMedioDelTurno().turno();
    String sede = sede(admin, "SIN CEL TRES", 1);
    long a = sinCelular(admin, "49350021", "Llega Sin Celular");
    long puesto = puesto(a, sede, t);
    Instant llego = turnos.inicio(t).minus(Duration.ofMinutes(2));
    String hora = HORA.format(llego);
    assertThat(tarjeta(operador, puesto, t))
        .containsEntry("estado", "PENDIENTE")
        .containsEntry("sinCelular", true)
        .containsEntry("sinApp", true)
        .containsEntry("aMano", List.of());

    Persona reten = conApp(admin, "49350022", "Reten Que Venia");
    long delReten = programar(reten.id(), null, t);
    consola(
        operador, "/api/v1/relevos/" + puesto + "/reten", "{\"asignacionId\":" + delReten + "}");

    assertThat(registrar(supervisor, puesto, hora).estado()).isEqualTo(403);
    assertThat(estado(puesto)).isEqualTo("PENDIENTE");
    registrar(operador, puesto, hora)
        .bien(
            "Ingreso registrado a mano: Llega Sin Celular, Prueba llegó "
                + EL_DIA.format(llego)
                + ". Queda sin ubicación comprobada.",
            "El retén Reten Que Venia, Prueba ya no hace falta");
    assertThat(como(puesto)).isEqualTo("VALIDADO/" + hora + "/t");
    assertThat(
            texto(
                "SELECT (m.llego_en = r.validado_en) || '/'"
                    + " || (m.registrado_en > now() - interval '1 minute') || '/'"
                    + " || (m.registrado_por = r.validado_por) || '/' || r.validado_por_sistema"
                    + " FROM relevo r JOIN ingreso_a_mano m ON m.id = r.ingreso_a_mano_id"
                    + " WHERE r.id = :id",
                puesto))
        .isEqualTo("true/true/true/false");
    assertThat(texto("SELECT estado FROM asignacion WHERE id = :id", delReten))
        .isEqualTo("PROGRAMADA");

    // En la tarjeta, también para el supervisor: quién, cuándo, a qué hora y por qué.
    for (Cookie c : List.of(operador, supervisor)) {
      Map<String, Object> x = tarjeta(c, puesto, t);
      assertThat(x)
          .containsEntry("estado", "VALIDADO")
          .containsEntry("validadoHora", hora)
          .containsEntry("distanciaM", null);
      assertThat(aMano(c, puesto, t))
          .singleElement()
          .satisfies(
              m ->
                  assertThat(m)
                      .containsEntry("id", (int) vigente(puesto))
                      .containsEntry("relevoId", (int) puesto)
                      .containsEntry("doble", false)
                      .containsEntry("accion", "REGISTRO")
                      .containsEntry("llego", hora)
                      .containsEntry("motivo", MOTIVO)
                      .containsEntry("por", x.get("validadoPor"))
                      .containsEntry("vigente", true)
                      .hasEntrySatisfying(
                          "registrado",
                          r -> assertThat((String) r).matches("\\d\\d/\\d\\d \\d\\d:\\d\\d")));
    }
    assertThat(
            leer(operador, tablero(t))
                .<List<String>>json("$.sedes[?(@.codigo == '" + sede + "')].estado"))
        .containsExactly("CUBIERTA");
    assertThat(enLaBitacora("INGRESO_A_MANO", "Llega Sin Celular"))
        .singleElement()
        .satisfies(
            d ->
                assertThat(d)
                    .contains("\"ubicacion\": \"sin comprobar\"")
                    .contains(hora + "\"")
                    .contains(MOTIVO)
                    .doesNotContain("49350021")
                    .doesNotContain("lo_cubria"));
    registrar(operador, puesto, hora)
        .rechazado(
            409,
            "Este puesto ya está validado o cubierto. Si hubo un error, anótalo en la bitácora.");

    // Dos personas a la vez sobre el mismo puesto: queda un solo registro.
    long otro = puesto(sinCelular(admin, "49350023", "Lo Registran Dos"), sede, t);
    Cookie operador2 = sesion("OPERADOR", null);
    List<Respuesta> dos =
        aLaVez(() -> registrar(operador, otro, hora), () -> registrar(operador2, otro, hora));
    assertThat(dos).extracting(Respuesta::estado).containsExactlyInAnyOrder(200, 409);
    assertThat(contar("SELECT count(*) FROM ingreso_a_mano WHERE relevo_id = :id", otro))
        .isEqualTo(1);
  }

  @Test
  @DisplayName(
      "3b. Los permisos y la zona se comprueban también en el servicio, no solo en la ruta: registrar,"
          + " corregir, anular y registrar el doble turno")
  void elServicioCompruebaPermisoYZona() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    Turnos.TurnoOperativo t = enMedioDelTurno().turno();
    String sede = sede(admin, "SIN CEL ZONA", 3);
    long pendiente = puesto(sinCelular(admin, "49350031", "Zona Pendiente"), sede, t);
    long hecho = puesto(sinCelular(admin, "49350032", "Zona Hecho"), sede, t);
    String hora = HORA.format(turnos.inicio(t));
    registrar(operador, hecho, hora).bien();
    long ingreso = vigente(hecho);
    long dobla = sinCelular(admin, "49350033", "Zona Dobla");
    trabajoAntes(dobla, sede, t);
    long ausente = puesto(agente("49350034", "Zona Ausente"), sede, t);
    long solicitud = autorizarDoble(admin, operador, ausente, dobla, 5);

    // Nadie así existe hoy: un supervisor de otra zona al que le dieran el permiso.
    UsuarioActual deOtraZona = supervisorDelNorte(Set.of("RELEVO_VALIDAR"));
    UsuarioActual sinPermiso = supervisorDelNorte(Set.of("SEDES_VER"));
    for (UsuarioActual quien : List.of(deOtraZona, sinPermiso)) {
      for (ThrowingCallable intento :
          List.<ThrowingCallable>of(
              () -> ingresos.registrar(quien, pendiente, hora, MOTIVO),
              () -> ingresos.corregir(quien, ingreso, hora, MOTIVO),
              () -> ingresos.anular(quien, ingreso, MOTIVO),
              () -> ingresos.registrarDoble(quien, solicitud, MOTIVO))) {
        assertThatThrownBy(intento)
            .isInstanceOfSatisfying(
                ErrorDeNegocio.class, e -> assertThat(e.estadoHttp()).isEqualTo(403))
            .hasMessage(
                quien == deOtraZona
                    ? "Ese puesto no es de tu zona."
                    : "No tienes permiso para registrar ingresos.");
      }
    }
    assertThat(estado(pendiente)).isEqualTo("PENDIENTE");
    assertThat(vigente(hecho)).isEqualTo(ingreso);
    assertThat(estado(ausente)).isEqualTo("PENDIENTE");
  }

  private UsuarioActual supervisorDelNorte(Set<String> permisos) {
    short norte =
        jdbc.sql("SELECT id FROM zona WHERE codigo = 'NORTE'").query(Short.class).single();
    long id = jdbc.sql("SELECT min(id) FROM usuario").query(Long.class).single();
    return new UsuarioActual(
        id, "de.prueba", "Persona", "SUPERVISOR", norte, "NORTE", false, permisos);
  }

  @Test
  @DisplayName(
      "4. Una hora futura, de más de una hora antes del turno o que no es una hora, y un motivo corto:"
          + " rechazados con su texto. Tampoco se registra antes de que falte una hora")
  void loQueNoVale() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    Turnos.TurnoOperativo t = enMedioDelTurno().turno();
    String sede = sede(admin, "SIN CEL CUATRO", 1);
    long a = sinCelular(admin, "49350041", "Hora Equivocada");
    long puesto = puesto(a, sede, t);
    Instant desde = turnos.inicio(t).minus(Duration.ofHours(1));
    for (Instant mala :
        List.of(desde.minusSeconds(60), reloj.instant().plus(Duration.ofMinutes(5)))) {
      String hora = HORA.format(mala);
      Respuesta r = registrar(operador, puesto, hora);
      assertThat(r.estado()).as(r.cuerpo()).isEqualTo(400);
      assertThat(r.<String>json("$.mensaje"))
          .startsWith(
              "La hora "
                  + hora
                  + " no vale: escribe una entre las "
                  + HORA.format(desde)
                  + " (una hora antes del turno) y ahora (");
    }
    registrar(operador, puesto, "siete")
        .rechazado(400, "Escribe la hora en que llegó. Por ejemplo: 06:58.");
    intentar(operador, "/api/v1/relevos/" + puesto + "/ingreso-a-mano", motivo(MOTIVO))
        .rechazado(400, "Escribe la hora en que llegó. Por ejemplo: 06:58.");
    intentar(
            operador,
            "/api/v1/relevos/" + puesto + "/ingreso-a-mano",
            horaYMotivo(HORA.format(desde), "llegó"))
        .rechazado(400, "Escribe cómo sabes que llegó (mínimo 10 letras).");
    Turnos.TurnoOperativo sigue = Turnos.siguiente(t);
    long deDespues = puesto(a, sede, sigue);
    registrar(operador, deDespues, HORA.format(turnos.inicio(sigue)))
        .rechazado(
            409,
            "Todavía es temprano: su ingreso se registra desde las "
                + HORA.format(turnos.inicio(sigue).minus(Duration.ofHours(1)))
                + ", una hora antes del turno.");
    assertThat(estado(puesto)).isEqualTo("PENDIENTE");
    assertThat(contar("SELECT count(*) FROM ingreso_a_mano WHERE agente_id = :id", a)).isZero();
    // Una hora antes, exacta, sí.
    registrar(operador, puesto, HORA.format(desde)).bien();
    assertThat(como(puesto)).isEqualTo("VALIDADO/" + HORA.format(desde) + "/t");
  }

  @Test
  @DisplayName(
      "5. Corregir y anular, siempre con otro motivo: lo anterior sigue en la tarjeta. Quien corrige"
          + " con la pantalla vieja recibe el aviso y no pisa nada; dos a la vez, gana el primero")
  void corregirYAnular() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    Turnos.TurnoOperativo t = enMedioDelTurno().turno();
    String sede = sede(admin, "SIN CEL CINCO", 1);
    long puesto = puesto(sinCelular(admin, "49350051", "Se Corrige"), sede, t);
    Instant primera = turnos.inicio(t).minus(Duration.ofMinutes(2));
    Instant segunda = turnos.inicio(t).plus(Duration.ofMinutes(5));
    String una = HORA.format(primera);
    String otra = HORA.format(segunda);
    registrar(operador, puesto, una).bien();
    long uno = vigente(puesto);

    String ruta = "/api/v1/ingresos-a-mano/" + uno;
    intentar(operador, ruta + "/corregir", horaYMotivo(otra, "error"))
        .rechazado(400, "Escribe por qué se corrige (mínimo 10 letras).");
    intentar(operador, ruta + "/anular", motivo("error"))
        .rechazado(400, "Escribe por qué se anula (mínimo 10 letras).");
    Cookie supervisor = sesion("SUPERVISOR", "CENTRO");
    assertThat(corregir(supervisor, uno, otra).estado()).isEqualTo(403);
    assertThat(anular(supervisor, uno).estado()).isEqualTo(403);
    assertThat(corregir(operador, uno, HORA.format(reloj.instant().plusSeconds(600))).estado())
        .isEqualTo(400);

    corregir(operador, uno, otra)
        .bien(
            "Hora corregida: Se Corrige, Prueba llegó "
                + EL_DIA.format(segunda)
                + " (antes decía "
                + una
                + ").");
    assertThat(como(puesto)).isEqualTo("VALIDADO/" + otra + "/t");
    long dos = vigente(puesto);
    String viejo = "Otra persona ya corrigió este ingreso. Actualiza la pantalla.";
    corregir(operador, uno, una).rechazado(409, viejo);
    anular(operador, uno).rechazado(409, viejo);
    corregir(operador, 999_999_999L, una).rechazado(404, "Ese ingreso a mano no existe.");

    // Dos correcciones del mismo ingreso en el mismo instante.
    Cookie operador2 = sesion("OPERADOR", null);
    List<Respuesta> aLaVez =
        aLaVez(() -> corregir(operador, dos, una), () -> corregir(operador2, dos, una));
    assertThat(aLaVez).extracting(Respuesta::estado).containsExactlyInAnyOrder(200, 409);
    long tres = vigente(puesto);

    anular(operador, tres)
        .bien(
            "Ingreso anulado: el puesto de Se Corrige, Prueba vuelve a quedar pendiente. Si hace"
                + " falta, cúbrelo con otro.");
    assertThat(como(puesto)).isEqualTo("PENDIENTE/f");
    corregir(operador, tres, una).rechazado(409, viejo);
    registrar(operador, puesto, otra).bien();

    // Todo sigue a la vista, en orden, y solo el último vale.
    assertThat(aMano(operador, puesto, t))
        .extracting(m -> m.get("accion") + "/" + m.get("llego") + "/" + m.get("vigente"))
        .containsExactly(
            "REGISTRO/" + una + "/false",
            "CORRECCION/" + otra + "/false",
            "CORRECCION/" + una + "/false",
            "ANULACION/null/false",
            "REGISTRO/" + otra + "/true");
    assertThat(enLaBitacora("INGRESO_A_MANO_CORREGIDO", "Se Corrige"))
        .hasSize(2)
        .first()
        .satisfies(
            d ->
                assertThat(d)
                    .containsPattern("\"decia\": \"\\d\\d/\\d\\d/\\d{4} " + una + "\"")
                    .containsPattern("\"dice\": \"\\d\\d/\\d\\d/\\d{4} " + otra + "\"")
                    .contains("Me equivoqué de hora al escribir"));
    assertThat(enLaBitacora("INGRESO_A_MANO_ANULADO", "Se Corrige"))
        .singleElement()
        .satisfies(d -> assertThat(d).contains("\"decia\"").contains("Era otra persona, no él"));
  }

  @Test
  @DisplayName(
      "6. Con el turno terminado el operador registra, corrige y anula al día siguiente, y el tareo"
          + " cambia. Al tercer día ya no, y el administrador sí")
  void conElTurnoTerminado() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    Turnos.TurnoOperativo t = enMedioDelTurno().turno();
    String sede = sede(admin, "SIN CEL SEIS", 1);
    long a = sinCelular(admin, "49350061", "De Otro Dia");
    // El mismo turno de ayer y el de hace tres días: terminaron hace 18 y hace 66 horas.
    LocalDate ayer = t.fechaOperativa().minusDays(1);
    LocalDate hace3 = t.fechaOperativa().minusDays(3);
    Turnos.TurnoOperativo deAyer = new Turnos.TurnoOperativo(ayer, t.turno());
    long puesto = puesto(a, sede, deAyer);
    long viejo = puesto(a, sede, new Turnos.TurnoOperativo(hace3, t.turno()));
    assertThat(enElTareo(admin, a, ayer)).containsEntry("estado", "FALTA");
    assertThat(tarjeta(operador, puesto, deAyer)).containsEntry("sinCelular", true);
    String una = HORA.format(turnos.inicio(t).minus(Duration.ofMinutes(2)));
    String otra = HORA.format(turnos.inicio(t).plus(Duration.ofMinutes(7)));
    String elFin = HORA.format(turnos.fin(t));
    assertThat(registrar(operador, puesto, elFin).<String>json("$.mensaje"))
        .startsWith("La hora " + elFin + " no vale")
        .endsWith("(el turno terminó a las " + elFin + ").");

    registrar(operador, puesto, una).bien();
    assertThat(enElTareo(admin, a, ayer))
        .containsEntry("estado", "TRABAJADO")
        .containsEntry("ingreso", una);
    corregir(operador, vigente(puesto), otra).bien();
    assertThat(enElTareo(admin, a, ayer)).containsEntry("ingreso", otra);
    anular(operador, vigente(puesto)).bien();
    assertThat(enElTareo(admin, a, ayer)).containsEntry("estado", "FALTA");

    String tarde =
        "Ese turno terminó hace más de 2 días: solo el administrador registra o corrige ese"
            + " ingreso.";
    registrar(operador, viejo, una).rechazado(403, tarde);
    registrar(admin, viejo, una).bien();
    assertThat(enElTareo(admin, a, hace3))
        .containsEntry("estado", "TRABAJADO")
        .containsEntry("ingreso", una);
    corregir(operador, vigente(viejo), otra).rechazado(403, tarde);
    anular(operador, vigente(viejo)).rechazado(403, tarde);
    corregir(admin, vigente(viejo), otra).bien();
    assertThat(enElTareo(admin, a, hace3)).containsEntry("ingreso", otra);
    anular(admin, vigente(viejo)).bien();
    assertThat(enElTareo(admin, a, hace3)).containsEntry("estado", "FALTA");
  }

  @Test
  @DisplayName(
      "6b. El turno terminado en que no tuvo celular se registra aunque hoy ya tenga su app; el turno"
          + " en curso no")
  void yaTieneSuAppPeroEseDiaNo() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    Turnos.TurnoOperativo t = enMedioDelTurno().turno();
    String sede = sede(admin, "SIN CEL SEIS B", 1);
    long a = sinCelular(admin, "49350065", "Ya Le Dieron Otro");
    Turnos.TurnoOperativo deAyer =
        new Turnos.TurnoOperativo(t.fechaOperativa().minusDays(1), t.turno());
    long ayer = puesto(a, sede, deAyer);
    long hoy = puesto(a, sede, t);
    comoDueno(
        "UPDATE agente_sin_celular SET desde = desde - interval '3 days' WHERE agente_id = " + a);
    assertThat(activar("49350065", codigo(admin, a)).estado()).isEqualTo(200);
    String hora = HORA.format(turnos.inicio(t));
    assertThat(tarjeta(operador, ayer, deAyer))
        .containsEntry("sinCelular", true)
        .containsEntry("sinApp", false);
    assertThat(tarjeta(operador, hoy, t)).containsEntry("sinCelular", false);
    registrar(operador, ayer, hora).bien();
    assertThat(registrar(operador, hoy, hora).estado()).isEqualTo(409);
    assertThat(como(ayer)).isEqualTo("VALIDADO/" + hora + "/t");
    assertThat(estado(hoy)).isEqualTo("PENDIENTE");
  }

  @Test
  @DisplayName(
      "7. Anular con un cambio de sede en curso se rechaza. Si alguien ya se fue con esa llegada, o si"
          + " la sede queda sin nadie, se anula y se avisa")
  void loQueAvisaAlAnular() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    Turnos.TurnoOperativo t = enMedioDelTurno().turno();
    Instant inicio = turnos.inicio(t);
    String sede = sede(admin, "SIN CEL SIETE", 3);
    String destino = sede(admin, "SIN CEL SIETE DESTINO", 2);
    String hora = HORA.format(inicio);

    // Se registró a mano, después le devolvieron el celular y pidieron moverlo a otra sede.
    long a = sinCelular(admin, "49350071", "Sale En Apoyo");
    long suyo = puesto(a, sede, t);
    long companero = puesto(agente("49350072", "Se Queda En La Sede"), sede, t);
    validar(companero, inicio);
    registrar(operador, suyo, hora).bien();
    consola(admin, "/api/v1/personal/agentes/" + a + "/sin-celular/quitar", null);
    long falta = puesto(agente("49350073", "No Vino Al Destino"), destino, t);
    consola(
        operador,
        "/api/v1/relevos/" + falta + "/cambio-sede",
        "{\"relevoOrigenId\":" + suyo + ",\"motivo\":\"Falta gente en esa sede\"}");
    anular(operador, vigente(suyo))
        .rechazado(
            409,
            "No se puede anular: ese agente tiene un cambio de sede en curso desde ese puesto.");
    assertThat(como(suyo)).isEqualTo("VALIDADO/" + hora + "/t");

    // Con su llegada se fue un compañero del turno anterior.
    long b = sinCelular(admin, "49350074", "Libero A Otro");
    long elDeB = puesto(b, sede, t);
    long saliente = agente("49350075", "Ya Se Fue");
    long queSale = trabajoAntes(saliente, sede, t);
    registrar(operador, elDeB, hora).bien();
    jdbc.sql(
            "INSERT INTO salida_por_relevo (saliente_id, entrante_id, agente_id, sede_id,"
                + " fecha_operativa, turno, relevo_llego_en, salida_en) SELECT s.id, e.id, :a,"
                + " s.sede_id, s.fecha_operativa, s.turno, e.validado_en, now()"
                + " FROM relevo s, relevo e WHERE s.id = :s AND e.id = :e")
        .param("a", saliente)
        .param("s", queSale)
        .param("e", elDeB)
        .update();
    assertThat(anular(operador, vigente(elDeB)).bien().<String>json("$.mensaje"))
        .isEqualTo(
            "Ingreso anulado: el puesto de Libero A Otro, Prueba vuelve a quedar pendiente. Si hace"
                + " falta, cúbrelo con otro. Con esa llegada figura que ya se fue Ya Se Fue, Prueba:"
                + " revisa si su puesto quedó solo.");

    // Su compañero salió a otra sede contando con que él se quedaba.
    String otra = sede(admin, "SIN CEL SIETE SOLA", 2);
    long c = sinCelular(admin, "49350076", "Era El Que Quedaba");
    long elDeC = puesto(c, otra, t);
    registrar(operador, elDeC, hora).bien();
    long elQueSale = puesto(agente("49350077", "Salio Por Cambio"), otra, t);
    validar(elQueSale, inicio);
    long falta2 = puesto(agente("49350078", "Tampoco Vino"), destino, t);
    consola(
        operador,
        "/api/v1/relevos/" + falta2 + "/cambio-sede",
        "{\"relevoOrigenId\":" + elQueSale + ",\"motivo\":\"Falta gente en esa sede\"}");
    long cambio =
        Long.parseLong(texto("SELECT max(id) FROM solicitud WHERE relevo_id = :id", falta2));
    consola(admin, "/api/v1/solicitudes/" + cambio + "/autorizar", null);
    assertThat(anular(operador, vigente(elDeC)).bien().<String>json("$.mensaje"))
        .endsWith(
            " En esta sede no queda nadie: Salio Por Cambio, Prueba salió por un cambio de sede.");
    assertThat(estado(elDeC)).isEqualTo("PENDIENTE");
  }

  @Test
  @DisplayName(
      "7b. Al anular un ingreso, el cambio de sede que venía a ese puesto y ya se había soltado queda sin"
          + " efecto: no vuelve a valer, el puesto se cubre con otro y quien venía sigue en su sede")
  void anularNoReviveElCambioDeSede() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    Escena e = enMedioDelTurno();
    Turnos.TurnoOperativo t = e.turno();
    Instant inicio = turnos.inicio(t);
    String sede = sede(admin, "SIN CEL SIETE B", 2);
    String origen = sede(admin, "SIN CEL SIETE B ORIGEN", 2);
    long puesto = puesto(sinCelular(admin, "49350701", "Era Otra Persona"), sede, t);
    long elQueViene = puesto(agente("49350702", "Venia En Apoyo"), origen, t);
    validar(elQueViene, inicio);
    validar(puesto(agente("49350703", "Se Queda En Origen"), origen, t), inicio);
    consola(
        operador,
        "/api/v1/relevos/" + puesto + "/cambio-sede",
        "{\"relevoOrigenId\":" + elQueViene + ",\"motivo\":\"Falta gente en esa sede\"}");
    long cambio =
        Long.parseLong(texto("SELECT max(id) FROM solicitud WHERE relevo_id = :id", puesto));
    consola(admin, "/api/v1/solicitudes/" + cambio + "/autorizar", null);
    String quien = "SELECT resuelto_por || '/' || resuelto_en FROM solicitud WHERE id = :id";
    String loAutorizo = texto(quien, cambio);
    assertThat(tarjeta(operador, elQueViene, t)).containsEntry("enApoyoA", "SIN CEL SIETE B");

    registrar(operador, puesto, HORA.format(inicio))
        .bien("Venia En Apoyo, Prueba ya no viene: vuelve a SIN CEL SIETE B ORIGEN.");
    assertThat(tarjeta(operador, elQueViene, t)).containsEntry("enApoyoA", null);
    anular(operador, vigente(puesto))
        .bien(
            "Si hace falta, cúbrelo con otro. El cambio de sede de Venia En Apoyo, Prueba hacia este"
                + " puesto queda sin efecto.");
    assertThat(texto("SELECT estado FROM solicitud WHERE id = :id", cambio))
        .isEqualTo("SIN_EFECTO");
    assertThat(texto(quien, cambio)).isEqualTo(loAutorizo); // quién lo autorizó se conserva
    assertThat(tarjeta(operador, elQueViene, t)).containsEntry("enApoyoA", null);
    assertThat(tarjeta(operador, puesto, t))
        .containsEntry("estado", "PENDIENTE")
        .containsEntry("solicitud", null);
    assertThat(enLaBitacora("SOLICITUD_SIN_EFECTO", "Venia En Apoyo"))
        .singleElement()
        .satisfies(d -> assertThat(d).contains("\"solicitud\": \"" + cambio + "\""));

    // Se cubre con otro, y quien venía puede salir en apoyo otra vez.
    assertThat(
            leer(operador, "/api/v1/relevos/" + puesto + "/opciones")
                .<List<Object>>json("$.cambios[?(@.id == " + elQueViene + ")]"))
        .hasSize(1);
    long dobla = agente("49350704", "Lo Cubre Doblando");
    trabajoAntes(dobla, sede, t);
    autorizarDoble(admin, operador, puesto, dobla, e.horas());
  }

  @Test
  @DisplayName(
      "10 (Mapa). Quien no tiene celular se cuenta aparte: no sale entre los que «todavía no mandaron"
          + " su ubicación» y nunca se dibuja, tampoco si se lo robaron en este turno")
  void enElMapaSeCuentaAparte() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Turnos.TurnoOperativo t = enMedioDelTurno().turno();
    String sede = sede(admin, "SIN CEL MAPA", 2);
    Persona robado = conApp(admin, "49350101", "Mapa Robado");
    puesto(robado.id(), sede, t);
    long nunca = agente("49350102", "Mapa Nunca Tuvo");
    puesto(nunca, sede, t);
    enviar(robado, sede, 10, Duration.ofSeconds(20));
    Respuesta antes = leer(admin, "/api/v1/mapa/agentes");
    String dibujado = "$.agentes[?(@.agente == '%s, Prueba')]";
    String sinMandar = "$.listaSinUbicacion[?(@.agente == '%s, Prueba')]";
    assertThat(antes.<List<Object>>json(dibujado.formatted("Mapa Robado"))).hasSize(1);
    assertThat(antes.<List<Object>>json(sinMandar.formatted("Mapa Nunca Tuvo"))).hasSize(1);

    marcar(admin, robado.id());
    marcar(admin, nunca);
    Respuesta despues = leer(admin, "/api/v1/mapa/agentes");
    assertThat(despues.<Integer>json("$.sinCelular"))
        .isEqualTo(antes.<Integer>json("$.sinCelular") + 2);
    assertThat(despues.<Integer>json("$.sinUbicacion"))
        .isEqualTo(antes.<Integer>json("$.sinUbicacion") - 1);
    for (String quien : List.of("Mapa Robado", "Mapa Nunca Tuvo")) {
      assertThat(despues.<List<Object>>json(dibujado.formatted(quien))).isEmpty();
      assertThat(despues.<List<Object>>json(sinMandar.formatted(quien))).isEmpty();
    }
  }

  @Test
  @DisplayName(
      "8. Rondas: sin alarma y «Sin cel.», también si se lo marca o se lo registra a mitad del turno; si"
          + " igual se había reportado, se ve. Quitar la marca no dispara las alarmas de antes y las"
          + " rondas que siguen sí cuentan")
  void rondas() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    Escena e = enMedioDelTurno();
    Turnos.TurnoOperativo t = e.turno();
    Instant inicio = turnos.inicio(t);
    String sede = sede(admin, "SIN CEL OCHO", 6);
    String hora = HORA.format(inicio);
    // Llegó a su hora y recién ahora se le registra.
    long sin = sinCelular(admin, "49350081", "Ocho Sin Celular");
    registrar(operador, puesto(sin, sede, t), hora).bien();
    // A dos se lo roban a mitad del turno. Uno ya se había reportado en la primera ronda.
    Persona robado = conApp(admin, "49350082", "Ocho Robado");
    validar(puesto(robado.id(), sede, t), inicio);
    jdbc.sql(
            "INSERT INTO pulso (uuid, agente_id, sede_id, fecha_operativa, turno, ronda,"
                + " hora_celular, aceptado, origen) VALUES (gen_random_uuid(), :a, :s, :f, :t, :r,"
                + " now(), true, 'SIMULADOR')")
        .param("a", robado.id())
        .param("s", idDeSede(sede))
        .param("f", t.fechaOperativa())
        .param("t", t.turno().name())
        .param("r", inicio.plus(Duration.ofHours(1)).atZone(Turnos.LIMA).toLocalTime())
        .update();
    Persona callado = conApp(admin, "49350083", "Ocho Robado Callado");
    validar(puesto(callado.id(), sede, t), inicio);
    marcar(admin, robado.id());
    marcar(admin, callado.id());
    // A dos se les acaba la marca: a uno le dan otro celular, al otro se la quitan.
    long conOtro = sinCelular(admin, "49350084", "Ocho Con Otro");
    registrar(operador, puesto(conOtro, sede, t), hora).bien();
    conSuApp(admin, conOtro, "49350084");
    long sinMarca = sinCelular(admin, "49350085", "Ocho Sin Marca");
    registrar(operador, puesto(sinMarca, sede, t), hora).bien();
    consola(admin, "/api/v1/personal/agentes/" + sinMarca + "/sin-celular/quitar", null);
    // Y uno con su app, como siempre.
    Persona testigo = conApp(admin, "49350086", "Ocho Con App");
    validar(puesto(testigo.id(), sede, t), inicio);

    // Una ronda cada hora: las que ya pasaron y la que sigue, dentro de media hora.
    int pasadas = e.horas() - 1;
    int todas = (int) (Duration.between(inicio, turnos.fin(t)).minusSeconds(1).toHours());
    Instant siguiente = inicio.plus(Duration.ofHours(e.horas()));
    UsuarioActual quien = supervisorDelNorte(Set.of("PULSO_VER"));
    sinDejarRastro(
        () -> {
          unaRondaCadaHora();
          Instant ahora = reloj.instant();
          reportes.revisarOmitidos(ahora);
          for (long a : List.of(sin, robado.id(), callado.id(), conOtro, sinMarca)) {
            assertThat(alarmas(a)).isZero();
          }
          assertThat(alarmas(testigo.id())).isEqualTo(pasadas);
          ServicioReportes.Panel p = reportes.panel(quien, ahora);
          assertThat(rondas(p, sin)).hasSize(todas).containsOnly("SIN_CELULAR");
          assertThat(rondas(p, callado.id())).hasSize(todas).containsOnly("SIN_CELULAR");
          assertThat(rondas(p, robado.id()))
              .hasSize(todas)
              .startsWith("CUMPLIDA", "SIN_CELULAR")
              .containsOnlyOnce("CUMPLIDA")
              .containsOnly("CUMPLIDA", "SIN_CELULAR");
          for (long a : List.of(conOtro, sinMarca)) {
            assertThat(rondas(p, a))
                .isEqualTo(primeroYDespues("SIN_CELULAR", pasadas, "NO_INICIADA", todas));
          }
          assertThat(rondas(p, testigo.id()))
              .isEqualTo(primeroYDespues("OMITIDA", pasadas, "NO_INICIADA", todas));
          cuentaLoQueMuestra(p);

          // Empieza la ronda que sigue: a quien ya no tiene la marca sí se le pide.
          p = reportes.panel(quien, siguiente.plusSeconds(60));
          assertThat(rondas(p, sin)).containsOnly("SIN_CELULAR");
          for (long a : List.of(conOtro, sinMarca, testigo.id())) {
            assertThat(rondas(p, a).get(pasadas)).isEqualTo("EN_CURSO");
          }
          cuentaLoQueMuestra(p);

          // Y termina sin que nadie se reporte.
          Instant despues = siguiente.plus(Duration.ofMinutes(5));
          reportes.revisarOmitidos(despues);
          for (long a : List.of(sin, robado.id(), callado.id())) {
            assertThat(alarmas(a)).isZero();
          }
          for (long a : List.of(conOtro, sinMarca)) {
            assertThat(alarmas(a)).isEqualTo(1);
            assertThat(rondas(reportes.panel(quien, despues), a))
                .startsWith("SIN_CELULAR")
                .containsOnlyOnce("OMITIDA");
          }
          assertThat(alarmas(testigo.id())).isEqualTo(pasadas + 1);
        });
  }

  /** Una ronda cada hora, con 5 minutos de espera y los reportes activos desde hace días. */
  private void unaRondaCadaHora() {
    jdbc.sql(
            "UPDATE configuracion SET valor = CASE clave WHEN 'reporte.activo' THEN '1'"
                + " WHEN 'pulso.tolerancia_min' THEN '5' ELSE '60' END,"
                + " actualizado_en = now() - interval '2 days' WHERE clave IN"
                + " ('reporte.intervalo_dia_min', 'reporte.intervalo_noche_min',"
                + " 'pulso.tolerancia_min', 'reporte.activo')")
        .update();
  }

  private int alarmas(long agente) {
    return contar(
        "SELECT count(*) FROM alerta WHERE tipo = 'PULSO_OMITIDO' AND agente_id = :id", agente);
  }

  private static List<String> rondas(ServicioReportes.Panel p, long agente) {
    return p.sedes().stream()
        .flatMap(s -> s.agentes().stream())
        .filter(a -> a.agenteId() == agente)
        .flatMap(a -> a.rondas().stream())
        .map(ServicioReportes.Celda::estado)
        .toList();
  }

  private static List<String> primeroYDespues(String uno, int cuantas, String otro, int todas) {
    List<String> r = new ArrayList<>(Collections.nCopies(cuantas, uno));
    r.addAll(Collections.nCopies(todas - cuantas, otro));
    return r;
  }

  /** Los totales de arriba son los del cuadro: «Sin cel.» no es un reporte que falte. */
  private static void cuentaLoQueMuestra(ServicioReportes.Panel p) {
    List<String> celdas =
        p.sedes().stream()
            .flatMap(s -> s.agentes().stream())
            .flatMap(a -> a.rondas().stream())
            .map(ServicioReportes.Celda::estado)
            .toList();
    assertThat(p.resumen().omitidos())
        .isEqualTo(
            Collections.frequency(celdas, "OMITIDA") + Collections.frequency(celdas, "TARDIO"));
    assertThat(p.resumen().enCurso()).isEqualTo(Collections.frequency(celdas, "EN_CURSO"));
    assertThat(p.resumen().cumplidos()).isEqualTo(Collections.frequency(celdas, "CUMPLIDA"));
  }

  @Test
  @DisplayName(
      "9. «Sin señal»: al darle un celular a mitad del turno no salta en ese momento, sino cuando pasan"
          + " los minutos configurados desde que se le quitó la marca. Quien nunca la tuvo, igual que"
          + " siempre")
  void sinSenal() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    Turnos.TurnoOperativo t = enMedioDelTurno().turno();
    Instant inicio = turnos.inicio(t);
    String sede = sede(admin, "SIN CEL NUEVE", 3);
    // Llegó sin celular y le dan uno.
    long a = sinCelular(admin, "49350091", "Nueve Le Dan Uno");
    registrar(operador, puesto(a, sede, t), HORA.format(inicio)).bien();
    // Llegó con el suyo, se lo robaron y le dan otro: su última ubicación es de hace una hora.
    Persona b = conApp(admin, "49350092", "Nueve Robado");
    long elDeB = puesto(b.id(), sede, t);
    enviar(b, sede, 10, Duration.ofSeconds(20));
    assertThat(estado(elDeB)).isEqualTo("VALIDADO");
    marcar(admin, b.id());
    comoDueno(
        ("UPDATE relevo SET validado_en = (SELECT inicio FROM asignacion WHERE id = asignacion_id)"
                + " WHERE id = %d; UPDATE estado_agente_actual SET hora_ultima_lectura ="
                + " hora_ultima_lectura - interval '1 hour', actualizado_en = actualizado_en -"
                + " interval '1 hour' WHERE agente_id = %d")
            .formatted(elDeB, b.id()));
    conSuApp(admin, a, "49350091");
    conSuApp(admin, b.id(), "49350092");
    Persona testigo = conApp(admin, "49350093", "Nueve Nunca Marcado");
    validar(puesto(testigo.id(), sede, t), inicio);

    int minutos = leer(admin, "/api/v1/fuera-de-puesto").json("$.minutosSinSenal");
    Instant ahora = reloj.instant();
    sinDejarRastro(
        () -> {
          fueraDeZona.revisarSinUbicacion(ahora);
          assertThat(sinSenal(a)).isEmpty();
          assertThat(sinSenal(b.id())).isEmpty();
          assertThat(sinSenal(testigo.id()))
              .singleElement()
              .asString()
              .startsWith(
                  "Está en servicio desde las "
                      + HORA.format(inicio)
                      + " y su celular todavía no envió ninguna ubicación.");
          fueraDeZona.revisarSinUbicacion(ahora.plus(Duration.ofMinutes(minutos - 1L)));
          assertThat(sinSenal(a)).isEmpty();
          assertThat(sinSenal(b.id())).isEmpty();
          fueraDeZona.revisarSinUbicacion(ahora.plus(Duration.ofMinutes(minutos)));
          for (long x : List.of(a, b.id())) {
            String quitada =
                texto(
                    "SELECT to_char(max(hasta) AT TIME ZONE 'America/Lima', 'HH24:MI')"
                        + " FROM agente_sin_celular WHERE agente_id = :id",
                    x);
            assertThat(sinSenal(x))
                .singleElement()
                .asString()
                .startsWith(
                    "Tiene celular desde las "
                        + quitada
                        + " y todavía no envió ninguna ubicación.");
          }
          assertThat(sinSenal(testigo.id())).hasSize(1);
        });
  }

  /** Lo que dicen sus alertas «sin señal». */
  private List<String> sinSenal(long agente) {
    return jdbc.sql("SELECT detalle FROM alerta WHERE tipo = 'SIN_UBICACION' AND agente_id = :a")
        .param("a", agente)
        .query(String.class)
        .list();
  }

  @Test
  @DisplayName(
      "10. Confirmación de asistencia: a quien no tiene celular no se le abre «No confirmó» y se cuenta"
          + " aparte, fuera de «Sin responder». Lo que respondió antes de quedarse sin celular vale")
  void confirmacionDeAsistencia() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Turnos.TurnoOperativo sigue = Turnos.siguiente(enMedioDelTurno().turno());
    Instant inicio = turnos.inicio(sigue);
    String sede = sede(admin, "SIN CEL DIEZ", 3);
    long a = agente("49350103", "Diez Sin Celular");
    programar(a, sede, sigue);
    Persona b = conApp(admin, "49350104", "Diez No Responde");
    programar(b.id(), sede, sigue);
    Persona c = conApp(admin, "49350105", "Diez Ya Confirmo");
    programar(c.id(), sede, sigue);
    Instant abierta = inicio.minus(Duration.ofMinutes(100));
    asistencia.responder(c.id(), UUID.randomUUID(), true, null, abierta, "SIMULADOR", abierta);
    UsuarioActual quien = supervisorDelNorte(Set.of("PULSO_VER"));
    Instant tarde = inicio.minus(Duration.ofMinutes(20));
    ServicioAsistencia.Panel antes = asistencia.panel(quien, tarde);
    assertThat(confirmacion(antes, "Diez Sin Celular")).isEqualTo("SIN_RESPONDER");

    marcar(admin, a);
    marcar(admin, c.id());
    ServicioAsistencia.Panel p = asistencia.panel(quien, tarde);
    assertThat(confirmacion(p, "Diez Sin Celular")).isEqualTo("SIN_CELULAR");
    assertThat(confirmacion(p, "Diez No Responde")).isEqualTo("SIN_RESPONDER");
    assertThat(confirmacion(p, "Diez Ya Confirmo")).isEqualTo("CONFIRMO");
    ServicioAsistencia.Resumen r = p.resumen();
    assertThat(r.sinCelular()).isEqualTo(antes.resumen().sinCelular() + 1);
    assertThat(r.sinResponder()).isEqualTo(antes.resumen().sinResponder() - 1);
    assertThat(r.confirmaron()).isEqualTo(antes.resumen().confirmaron());
    assertThat(r.confirmaron() + r.noIran() + r.sinResponder() + r.sinCelular())
        .isEqualTo(r.programados());
    sinDejarRastro(
        () -> {
          asistencia.revisar(tarde);
          String suyas =
              "SELECT count(*) FROM alerta WHERE tipo = 'SIN_CONFIRMAR' AND agente_id = :id";
          assertThat(contar(suyas, a)).isZero();
          assertThat(contar(suyas, c.id())).isZero();
          assertThat(contar(suyas, b.id())).isEqualTo(1);
        });

    // Lo que recibe la consola: el código, no el número ni nada de su celular.
    Respuesta x = leer(admin, "/api/v1/asistencia");
    assertThat(
            x.<List<String>>json(
                "$.grupos[*].personas[?(@.agente == 'Diez Sin Celular, Prueba')].estado"))
        .containsExactly("SIN_CELULAR");
    assertThat(x.<Integer>json("$.resumen.sinCelular")).isGreaterThanOrEqualTo(1);
    assertThat(x.cuerpo()).doesNotContain("celular");
  }

  private static String confirmacion(ServicioAsistencia.Panel p, String apellidos) {
    return p.grupos().stream()
        .flatMap(g -> g.personas().stream())
        .filter(x -> x.agente().equals(apellidos + ", Prueba"))
        .map(ServicioAsistencia.Persona::estado)
        .findFirst()
        .orElseThrow();
  }

  @Test
  @DisplayName(
      "11. Tareo, Excel y parte: la hora escrita con su señal «a mano», también en las horas extras, y"
          + " la hoja «Ingresos a mano». Si nadie lo registró: FALTA con su aviso; si se anuló, no")
  void tareoExcelYParte() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    Turnos.TurnoOperativo t = enMedioDelTurno().turno();
    LocalDate hoy = t.fechaOperativa();
    LocalDate ayer = hoy.minusDays(1);
    Turnos.TurnoOperativo deAyer = new Turnos.TurnoOperativo(ayer, t.turno());
    String sede = sede(admin, "SIN CEL ONCE", 5);
    String nombreDeSede = sede + " · SIN CEL ONCE";
    int aManoAntes = aManoEnElParte(operador, deAyer);

    long corregido = sinCelular(admin, "49350111", "Once Corregido");
    long suyo = puesto(corregido, sede, deAyer);
    long olvidado = sinCelular(admin, "49350112", "Once Olvidado");
    puesto(olvidado, sede, deAyer);
    long anulado = sinCelular(admin, "49350113", "Once Anulado");
    long elAnulado = puesto(anulado, sede, deAyer);
    long noVino = agente("49350114", "Once No Vino");
    puesto(noVino, sede, deAyer);
    long normal = agente("49350115", "Once Normal");
    validar(puesto(normal, sede, deAyer), turnos.inicio(deAyer));
    comoDueno(
        "UPDATE agente_sin_celular SET desde = desde - interval '3 days' WHERE agente_id IN (%d, %d, %d)"
            .formatted(corregido, olvidado, anulado));
    Instant primera = turnos.inicio(deAyer).minus(Duration.ofMinutes(2));
    Instant segunda = turnos.inicio(deAyer).plus(Duration.ofMinutes(7));
    String una = HORA.format(primera);
    String otra = HORA.format(segunda);
    registrar(operador, suyo, una).bien();
    corregir(operador, vigente(suyo), otra).bien();
    registrar(operador, elAnulado, una).bien();
    anular(operador, vigente(elAnulado)).bien();

    // ---- Tareo.
    comoSale(admin, corregido, ayer, "TRABAJADO", otra, true, false, false);
    comoSale(admin, olvidado, ayer, "FALTA", null, false, true, false);
    comoSale(admin, anulado, ayer, "FALTA", null, false, false, false);
    comoSale(admin, noVino, ayer, "FALTA", null, false, false, false);
    comoSale(admin, normal, ayer, "TRABAJADO", HORA.format(turnos.inicio(t)), false, false, false);

    // Horas extras de hoy: las de quien no tiene celular y las de quien tocó el botón en el suyo.
    long dobla = sinCelular(admin, "49350116", "Once Dobla");
    trabajoAntes(dobla, sede, t);
    long uno = puesto(agente("49350117", "Once Ausente"), sede, t);
    registrarDoble(operador, autorizarDoble(admin, operador, uno, dobla, 5)).bien();
    Persona conSuApp = conApp(admin, "49350118", "Once Dobla Con App");
    trabajoAntes(conSuApp.id(), sede, t);
    long dos = puesto(agente("49350119", "Once Otro Ausente"), sede, t);
    autorizarDoble(admin, operador, dos, conSuApp.id(), 5);
    enviar(conSuApp, sede, 10, Duration.ofSeconds(5));
    assertThat(app(post("/api/app/v1/llegada"), conSuApp.secreto(), "{}").<String>json("$.codigo"))
        .isEqualTo("DENTRO");
    assertThat(enElTareo(admin, dobla, hoy))
        .containsEntry("horasExtra", 5)
        .containsEntry("extraAMano", true)
        .containsEntry("aMano", false);
    assertThat(enElTareo(admin, conSuApp.id(), hoy))
        .containsEntry("horasExtra", 5)
        .containsEntry("extraAMano", false);

    // ---- Excel de ayer: la señal, el aviso y la historia completa.
    Map<String, List<Map<String, String>>> libro = excel(admin, ayer);
    assertThat(libro.keySet())
        .containsExactly(
            "Tareo " + YearMonth.from(ayer),
            "Detalle",
            "Dobles turnos",
            "Cambios de sede",
            "Correcciones",
            "Coberturas",
            "Ingresos a mano",
            "Leyenda");
    DateTimeFormatter dia = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    DateTimeFormatter diaYHora =
        DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(Turnos.LIMA);
    Map<String, String> enDetalle = new HashMap<>();
    for (String quien :
        List.of("Once Corregido", "Once Olvidado", "Once Anulado", "Once No Vino", "Once Normal")) {
      Map<String, String> fila =
          suyas(libro, "Detalle", "Apellidos y nombres", quien).stream()
              .filter(f -> dia.format(ayer).equals(f.get("Fecha")))
              .findFirst()
              .orElseThrow();
      enDetalle.put(quien, fila.get("Qué pasó") + "/" + fila.get("Ingreso a mano"));
    }
    assertThat(enDetalle)
        .containsEntry("Once Corregido", "Trabajó/Sí")
        .containsEntry("Once Olvidado", "Falta/" + NADIE_LO_REGISTRO)
        .containsEntry("Once Anulado", "Falta/null")
        .containsEntry("Once No Vino", "Falta/null")
        .containsEntry("Once Normal", "Trabajó/null");
    List<Map<String, String>> suyos = suyas(libro, "Ingresos a mano", "Agente", "Once Corregido");
    assertThat(suyos)
        .extracting(f -> f.get("Qué se registró") + "/" + f.get("Hora escrita"))
        .containsExactly(
            "Ingreso/" + diaYHora.format(primera), "Corrección/" + diaYHora.format(segunda));
    assertThat(suyos.get(0))
        .containsEntry("Fecha", dia.format(ayer))
        .containsEntry("Turno", t.turno() == Turnos.Turno.DIURNO ? "Día" : "Noche")
        .containsEntry("Sede", "SIN CEL ONCE")
        .containsEntry("DNI / CE", "49350111")
        .containsEntry("Quién", "Persona de Prueba")
        .containsEntry("Motivo", MOTIVO)
        .hasEntrySatisfying(
            "Registrado", r -> assertThat(r).matches("\\d\\d/\\d\\d/\\d{4} \\d\\d:\\d\\d"));
    assertThat(suyas(libro, "Ingresos a mano", "Agente", "Once Anulado"))
        .extracting(f -> f.get("Qué se registró") + "/" + f.get("Hora escrita"))
        .containsExactly("Ingreso/" + diaYHora.format(primera), "Anulación/null");
    assertThat(libro.get("Leyenda"))
        .contains(
            Map.of("Código", "T", "Significado", "Trabajó (relevo validado)"),
            Map.of(
                "Código",
                "Ingreso a mano",
                "Significado",
                "Lo registró una persona; su ubicación no se comprobó"));
    // El de hoy (otro archivo si ayer fue el mes pasado): los dos dobles turnos.
    libro = excel(admin, hoy);
    assertThat(suyas(libro, "Dobles turnos", "Apellidos y nombres", "Once Dobla"))
        .singleElement()
        .satisfies(
            f -> assertThat(f).containsEntry("A mano", "Sí").containsEntry("Horas extras", "5"));
    assertThat(suyas(libro, "Dobles turnos", "Apellidos y nombres", "Once Dobla Con App"))
        .singleElement()
        .satisfies(f -> assertThat(f).doesNotContainKey("A mano"));
    assertThat(suyas(libro, "Ingresos a mano", "Agente", "Once Dobla"))
        .extracting(f -> f.get("Qué se registró"))
        .containsExactly("Doble turno");
    assertThat(suyas(libro, "Ingresos a mano", "Agente", "Once Dobla Con App")).isEmpty();

    // ---- Parte de ayer: cuántos fueron a mano, cuáles, y la pista junto al que faltó.
    assertThat(aManoEnElParte(operador, deAyer)).isEqualTo(aManoAntes + 1);
    assertThat(enElParte(sesion("SUPERVISOR", "CENTRO"), ayer, "aMano", "Once Corregido"))
        .singleElement()
        .satisfies(
            l ->
                assertThat(l)
                    .containsEntry("hora", otra)
                    .containsEntry("turno", t.turno().name())
                    .containsEntry("sede", nombreDeSede)
                    .hasEntrySatisfying(
                        "detalle",
                        d ->
                            assertThat((String) d)
                                .matches(
                                    "Lo corrigió operador\\.sincel\\d+ el \\d\\d/\\d\\d a las"
                                        + " \\d\\d:\\d\\d\\. Motivo: Me equivoqué de hora al"
                                        + " escribir")));
    assertThat(enElParte(operador, ayer, "aMano", "Once Anulado")).isEmpty();
    assertThat(enElParte(operador, ayer, "sinRelevo", "Once Olvidado"))
        .extracting(l -> l.get("detalle"))
        .containsExactly(NADIE_LO_REGISTRO);
    for (String quien : List.of("Once Anulado", "Once No Vino")) {
      assertThat(enElParte(operador, ayer, "sinRelevo", quien))
          .extracting(l -> l.get("detalle"))
          .containsExactly("");
    }
    // El de hoy: el doble turno también sale, y no cuenta entre los validados.
    assertThat(enElParte(operador, hoy, "aMano", "Once Dobla"))
        .singleElement()
        .satisfies(
            l ->
                assertThat((String) l.get("detalle"))
                    .matches(
                        "Doble turno\\. Lo registró operador\\.sincel\\d+( el \\d\\d/\\d\\d)? a las"
                            + " \\d\\d:\\d\\d\\. Motivo: Lo confirmó el supervisor por teléfono"));
    assertThat(enElParte(operador, hoy, "aMano", "Once Dobla Con App")).isEmpty();

    // Si el administrador corrige el día, manda la corrección: ni «a mano» ni el aviso.
    for (long a : List.of(corregido, olvidado)) {
      consola(
          admin,
          "/api/v1/tareo/correcciones",
          ("{\"agenteId\":%d,\"fecha\":\"%s\",\"estado\":\"PERMISO\","
                  + "\"motivo\":\"Presentó su permiso al día siguiente\"}")
              .formatted(a, ayer));
      comoSale(admin, a, ayer, "PERMISO", null, false, false, false);
    }
  }

  /** El día de una persona en el tareo, con sus tres señales de D275. */
  private void comoSale(
      Cookie admin,
      long agente,
      LocalDate dia,
      String estado,
      String ingreso,
      boolean aMano,
      boolean sinRegistrar,
      boolean extraAMano)
      throws Exception {
    assertThat(enElTareo(admin, agente, dia))
        .containsEntry("estado", estado)
        .containsEntry("ingreso", ingreso)
        .containsEntry("aMano", aMano)
        .containsEntry("sinRegistrar", sinRegistrar)
        .containsEntry("extraAMano", extraAMano);
  }

  @Test
  @DisplayName(
      "12. La salida del compañero sigue la corrección de quien lo relevó y nunca pasa de la hora en que"
          + " se fue: ni si se corrige a más tarde, ni si se anula y otro llega después")
  void laSalidaDelCompanero() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    Turnos.TurnoOperativo t = enMedioDelTurno().turno();
    LocalDate dia = Turnos.anterior(t).fechaOperativa();
    Instant inicio = turnos.inicio(t);
    String sede = sede(admin, "SIN CEL DOCE", 2);
    long sale = agente("49350121", "Doce Sale");
    long suyo = trabajoAntes(sale, sede, t);
    long puesto = puesto(sinCelular(admin, "49350122", "Doce Entra"), sede, t);
    registrar(operador, puesto, HORA.format(inicio.minus(Duration.ofMinutes(40)))).bien();
    Instant seFue = inicio.minus(Duration.ofMinutes(30));
    jdbc.sql(
            "INSERT INTO salida_por_relevo (saliente_id, entrante_id, agente_id, sede_id,"
                + " fecha_operativa, turno, relevo_llego_en, salida_en) SELECT s.id, e.id, :a,"
                + " s.sede_id, s.fecha_operativa, s.turno, e.validado_en, :h"
                + " FROM relevo s, relevo e WHERE s.id = :s AND e.id = :e")
        .param("a", sale)
        .param("h", OffsetDateTime.ofInstant(seFue, ZoneOffset.UTC))
        .param("s", suyo)
        .param("e", puesto)
        .update();
    saleA(admin, sale, dia, inicio.minus(Duration.ofMinutes(40)));

    // Llegó un poco después, pero antes de que él se fuera: su salida se mueve con la corrección.
    corregir(operador, vigente(puesto), HORA.format(inicio.minus(Duration.ofMinutes(35)))).bien();
    saleA(admin, sale, dia, inicio.minus(Duration.ofMinutes(35)));
    // Corregido a después de que se fue: no trabajó más de lo que trabajó.
    corregir(operador, vigente(puesto), HORA.format(inicio.plus(Duration.ofMinutes(10)))).bien();
    saleA(admin, sale, dia, seFue);
    // Anulado, y después llega otro a la sede y a él se lo vuelve a registrar.
    anular(operador, vigente(puesto)).bien();
    saleA(admin, sale, dia, seFue);
    validar(puesto(agente("49350123", "Doce Llega Despues"), sede, t), inicio.plusSeconds(1500));
    saleA(admin, sale, dia, seFue);
    registrar(operador, puesto, HORA.format(inicio.plus(Duration.ofMinutes(20)))).bien();
    saleA(admin, sale, dia, seFue);
  }

  private void saleA(Cookie admin, long agente, LocalDate dia, Instant hora) throws Exception {
    assertThat(enElTareo(admin, agente, dia))
        .containsEntry("estado", "TRABAJADO")
        .containsEntry("salida", HORA.format(hora))
        .containsEntry("salidaEstimada", false);
  }

  @Test
  @DisplayName(
      "13. Fuerza mayor: su puesto vuelve a pendiente en la sede nueva, donde no se acepta una hora"
          + " anterior al cambio; el ingreso de antes ya no se corrige y el tareo conserva la primera"
          + " llegada")
  void fuerzaMayor() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    Turnos.TurnoOperativo t = enMedioDelTurno().turno();
    String sede = sede(admin, "SIN CEL TRECE", 1);
    String nueva = sede(admin, "SIN CEL TRECE NUEVA", 1);
    long a = sinCelular(admin, "49350131", "Lo Mueven De Sede");
    long puesto = puesto(a, sede, t);
    String primera = HORA.format(turnos.inicio(t).minus(Duration.ofMinutes(3)));
    registrar(operador, puesto, primera).bien();
    long deAntes = vigente(puesto);
    assertThat(
            consola(
                    admin,
                    "/api/v1/relevos/" + puesto + "/fuerza-mayor",
                    "{\"sedeId\":"
                        + idDeSede(nueva)
                        + ",\"motivo\":\"Inundación en la sede de origen\"}")
                .<String>json("$.mensaje"))
        .contains("No tiene celular: cuando llegue, el operador registra su ingreso a mano en ")
        .doesNotContain("Debe marcar su llegada");
    assertThat(como(puesto)).isEqualTo("PENDIENTE/f");
    String cambio =
        texto(
            "SELECT to_char(hora AT TIME ZONE 'America/Lima', 'HH24:MI') FROM cambio_fuerza_mayor"
                + " WHERE relevo_id = :id",
            puesto);

    // Mientras no se registre en la sede nueva, el turno ya cuenta, y dice que fue a mano.
    comoSale(admin, a, t.fechaOperativa(), "TRABAJADO", primera, true, false, false);
    assertThat(enElParte(operador, t.fechaOperativa(), "sinRelevo", "Lo Mueven De Sede"))
        .extracting(l -> l.get("detalle"))
        .containsExactly("");

    Respuesta r = registrar(operador, puesto, primera);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(400);
    assertThat(r.<String>json("$.mensaje"))
        .startsWith(
            "La hora "
                + primera
                + " no vale: escribe una entre las "
                + cambio
                + " (cuando cambió de sede) y ahora (");
    corregir(operador, deAntes, primera)
        .rechazado(
            409,
            "Ese ingreso ya no se corrige aquí: después cambió de sede por fuerza mayor. El"
                + " administrador corrige el día en el Tareo.");

    registrar(operador, puesto, cambio).bien();
    assertThat(como(puesto)).isEqualTo("VALIDADO/" + cambio + "/t");
    assertThat(aMano(operador, puesto, t))
        .extracting(m -> m.get("llego") + "/" + m.get("vigente"))
        .containsExactly(primera + "/false", cambio + "/true");
    // La tarjeta de la sede nueva dice que la primera fue en la otra.
    assertThat(aMano(operador, puesto, t))
        .extracting(m -> m.get("sede"))
        .containsExactly(sede + " SIN CEL TRECE", null);
    // El turno cuenta completo en la sede nueva, desde la primera llegada (D226), que fue a mano.
    comoSale(admin, a, t.fechaOperativa(), "TRABAJADO", primera, true, false, false);
    assertThat((String) enElTareo(admin, a, t.fechaOperativa()).get("sede"))
        .endsWith(" Nueva"); // el tareo abrevia el nombre
    // En el parte y en el Excel, cada llegada con la sede donde se registró.
    assertThat(enElParte(operador, t.fechaOperativa(), "aMano", "Lo Mueven De Sede"))
        .extracting(l -> l.get("hora") + "/" + l.get("sede"))
        .containsExactlyInAnyOrder(
            primera + "/" + sede + " · SIN CEL TRECE",
            cambio + "/" + nueva + " · SIN CEL TRECE NUEVA");
    assertThat(
            suyas(
                excel(admin, t.fechaOperativa()), "Ingresos a mano", "Agente", "Lo Mueven De Sede"))
        .extracting(f -> f.get("Sede"))
        .containsExactly("SIN CEL TRECE", "SIN CEL TRECE NUEVA");
  }

  @Test
  @DisplayName(
      "14. Doble turno: antes de que empiece no, y con el número de otra solicitud tampoco. Registrado,"
          + " cubre el puesto y entran las horas una sola vez; al terminar, el puesto se reabre. Anular"
          + " la autorización en la bitácora quita las horas")
  void seQuedaEnDobleTurno() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    Escena e = enMedioDelTurno();
    Turnos.TurnoOperativo t = e.turno();
    String sede = sede(admin, "SIN CEL CATORCE", 2);
    String ahoraNo =
        "Ahora no se puede registrar ese doble turno: el turno no empezó, sus horas ya pasaron o le"
            + " toca su propio turno.";

    // Trabaja en este turno y está autorizado a quedarse en el que sigue: todavía no.
    long deHoy = sinCelular(admin, "49350141", "Dobla En El Que Sigue");
    puesto(deHoy, sede, t);
    long delQueSigue = puesto(agente("49350142", "Ausente Despues"), sede, Turnos.siguiente(t));
    consola(
        operador,
        "/api/v1/relevos/" + delQueSigue + "/doble-turno",
        "{\"agenteId\":" + deHoy + ",\"horas\":4}");
    long futura =
        Long.parseLong(texto("SELECT max(id) FROM solicitud WHERE relevo_id = :id", delQueSigue));
    intentar(admin, "/api/v1/solicitudes/" + futura + "/autorizar", null)
        .bien(
            "El puesto sigue PENDIENTE: no tiene celular; cuando empiece el turno, registra en"
                + " «Sedes y relevos» que se quedó.");
    registrarDoble(operador, futura).rechazado(409, ahoraNo);

    // El que sale de trabajar: la opción lo dice, y la autorización que se retiró no sirve.
    long p = sinCelular(admin, "49350143", "Se Queda Sin Celular");
    trabajoAntes(p, sede, t);
    long puesto = puesto(agente("49350144", "Titular Que No Vino"), sede, t);
    assertThat(
            leer(operador, "/api/v1/relevos/" + puesto + "/opciones")
                .<List<String>>json("$.salientes[?(@.agenteId == " + p + ")].detalle"))
        .containsExactly(
            "Salió de esta sede el turno anterior · No tiene celular: lo registras tú");
    long retirada = autorizarDoble(admin, operador, puesto, p, 5);
    consola(admin, "/api/v1/solicitudes/" + retirada + "/retirar", null);
    consola(
        operador,
        "/api/v1/relevos/" + puesto + "/doble-turno",
        "{\"agenteId\":" + p + ",\"horas\":" + e.horas() + "}");
    long solicitud =
        Long.parseLong(texto("SELECT max(id) FROM solicitud WHERE relevo_id = :id", puesto));
    registrarDoble(operador, solicitud).rechazado(409, ahoraNo); // sin autorizar tampoco
    assertThat(
            consola(admin, "/api/v1/solicitudes/" + solicitud + "/autorizar", null)
                .<String>json("$.mensaje"))
        .contains("no tiene celular; registra en «Sedes y relevos» que se quedó.")
        .doesNotContain("Reportar mi llegada", "abra su app");
    registrarDoble(operador, retirada).rechazado(409, ahoraNo);
    assertThat(registrarDoble(sesion("SUPERVISOR", "CENTRO"), solicitud).estado()).isEqualTo(403);
    intentar(operador, "/api/v1/solicitudes/" + solicitud + "/ingreso-a-mano", motivo("se quedó"))
        .rechazado(400, "Escribe cómo sabes que se quedó (mínimo 10 letras).");
    // El titular no vino y no es él: su puesto no se registra como si lo fuera.
    assertThat(registrar(operador, puesto, HORA.format(turnos.inicio(t))).estado()).isEqualTo(409);
    assertThat(estado(puesto)).isEqualTo("PENDIENTE");
    String enCurso = "$.sedes[*].puestos[?(@.relevoId == " + puesto + ")].solicitud.sinCelular";
    assertThat(leer(operador, tablero(t)).<List<Boolean>>json(enCurso)).containsExactly(true);

    String hasta = HORA.format(turnos.inicio(t).plus(Duration.ofHours(e.horas())));
    registrarDoble(operador, solicitud)
        .bien(
            "Doble turno registrado a mano: Se Queda Sin Celular, Prueba se queda hasta las "
                + hasta
                + ".",
            "entran sus " + e.horas() + " h extras",
            "Queda sin ubicación comprobada.");
    assertThat(estado(puesto)).isEqualTo("CUBIERTO_DOBLE_TURNO");
    // Las horas, a nombre de quien autorizó; el puesto, de quien lo registró. Sin distancia.
    assertThat(
            texto(
                "SELECT concat_ws('/', c.creado_por = s.resuelto_por, h.creado_por = s.resuelto_por,"
                    + " c.bitacora_id = s.bitacora_id, r.validado_por = m.registrado_por,"
                    + " m.llego_en = m.registrado_en, h.horas, s.llegada_distancia_m,"
                    + " s.llegada_lectura_id, r.distancia_m, r.lectura_id, r.fase_al_validar)"
                    + " FROM solicitud s JOIN contingencia c ON c.solicitud_id = s.id"
                    + " JOIN hora_extra h ON h.contingencia_id = c.id"
                    + " JOIN ingreso_a_mano m ON m.id = s.ingreso_a_mano_id"
                    + " JOIN relevo r ON r.id = s.relevo_id WHERE s.id = :id",
                solicitud))
        .isEqualTo("t/t/t/t/t/" + e.horas());
    registrarDoble(operador, solicitud)
        .rechazado(
            409,
            "Este puesto ya está validado o cubierto. Si hubo un error, anótalo en la bitácora.");
    assertThat(contar("SELECT count(*) FROM hora_extra WHERE agente_id = :id", p)).isEqualTo(1);
    assertThat(enElTareo(admin, p, t.fechaOperativa()))
        .containsEntry("horasExtra", e.horas())
        .containsEntry("extraAMano", true);
    assertThat(aMano(operador, puesto, t))
        .singleElement()
        .satisfies(m -> assertThat(m).containsEntry("doble", true).containsEntry("vigente", true));
    assertThat(
            leer(operador, "/api/v1/solicitudes")
                .<List<Object>>json(
                    "$.solicitudes[?(@.solicitud.id == "
                        + solicitud
                        + ")].solicitud.llegadaDistanciaM"))
        .containsExactly((Object) null);
    assertThat(enLaBitacora("DOBLE_TURNO_A_MANO", "Se Queda Sin Celular"))
        .singleElement()
        .satisfies(
            d ->
                assertThat(d)
                    .contains("\"puesto_de\": \"Titular Que No Vino, Prueba\"")
                    .contains("\"ubicacion\": \"sin comprobar\"")
                    .contains("\"hasta\": \"" + hasta + "\""));
    // No es un ingreso que se corrija o se anule aquí: se anula su autorización.
    long suIngreso =
        Long.parseLong(texto("SELECT ingreso_a_mano_id FROM solicitud WHERE id = :id", solicitud));
    anular(operador, suIngreso).rechazado(404, "Ese ingreso a mano no existe.");

    pasanLasHoras(e, puesto);
    revisor.revisar(reloj.instant());
    assertThat(como(puesto)).isEqualTo("PENDIENTE/f");
    String terminado = "$.sedes[?(@.codigo == '" + sede + "')].dobles[*]";
    Respuesta r = leer(operador, tablero(t));
    assertThat(r.<List<Boolean>>json(terminado + ".anulado")).containsExactly(false);
    assertThat(r.<List<Integer>>json(terminado + ".aManoId")).containsExactly((int) suIngreso);
    assertThat(aMano(operador, puesto, t)).extracting(m -> m.get("vigente")).containsExactly(false);
    assertThat(enElTareo(admin, p, t.fechaOperativa())).containsEntry("horasExtra", e.horas());

    assertThat(enElParte(operador, t.fechaOperativa(), "aMano", "Se Queda Sin Celular")).hasSize(1);
    long registro =
        Long.parseLong(texto("SELECT bitacora_id FROM solicitud WHERE id = :id", solicitud));
    consola(
        admin,
        "/api/v1/bitacora/" + registro + "/anular",
        motivo("No se quedó: se registró por error"));
    assertThat(enElTareo(admin, p, t.fechaOperativa()))
        .containsEntry("horasExtra", null)
        .containsEntry("extraAMano", false);
    assertThat(leer(operador, tablero(t)).<List<Boolean>>json(terminado + ".anulado"))
        .containsExactly(true);
    assertThat(enElParte(operador, t.fechaOperativa(), "aMano", "Se Queda Sin Celular")).isEmpty();
  }

  @Test
  @DisplayName(
      "14b. En la bitácora, anular «Doble turno registrado a mano» o «Ingreso registrado a mano» no"
          + " cambiaría nada: se rechaza y dice qué anular y dónde")
  void enLaBitacoraDiceQueAnular() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    Escena e = enMedioDelTurno();
    Turnos.TurnoOperativo t = e.turno();
    String sede = sede(admin, "SIN CEL CATORCE B", 2);
    long p = sinCelular(admin, "49350145", "No Se Quedo");
    trabajoAntes(p, sede, t);
    long puesto = puesto(agente("49350146", "Titular Ausente"), sede, t);
    long solicitud = autorizarDoble(admin, operador, puesto, p, e.horas());
    registrarDoble(operador, solicitud).bien();
    long autorizacion =
        Long.parseLong(texto("SELECT bitacora_id FROM solicitud WHERE id = :id", solicitud));
    String cual =
        texto(
            "SELECT 'N.º ' || id || ', del ' || to_char(hora_servidor AT TIME ZONE 'America/Lima',"
                + " 'DD/MM') FROM bitacora WHERE id = :id",
            autorizacion);
    anularEnLaBitacora(admin, "DOBLE_TURNO_A_MANO", "No Se Quedo")
        .rechazado(
            409,
            "Anular este registro no quita esas horas. Anula el registro «Doble turno autorizado» ("
                + cual
                + ").");
    assertThat(enElTareo(admin, p, t.fechaOperativa())).containsEntry("horasExtra", e.horas());

    long suyo = puesto(sinCelular(admin, "49350147", "Se Anula En Su Puesto"), sede, t);
    registrar(operador, suyo, HORA.format(turnos.inicio(t))).bien();
    corregir(operador, vigente(suyo), HORA.format(turnos.inicio(t).plusSeconds(60))).bien();
    for (String accion : List.of("INGRESO_A_MANO", "INGRESO_A_MANO_CORREGIDO")) {
      anularEnLaBitacora(admin, accion, "Se Anula En Su Puesto")
          .rechazado(
              409,
              "Anular este registro no cambia el puesto ni el tareo. Ese ingreso se anula en «Sedes"
                  + " y relevos», con «Anular el ingreso…».");
    }
    assertThat(estado(suyo)).isEqualTo("VALIDADO");

    // El que dice sí funciona, y los demás registros se anulan como siempre.
    consola(
        admin,
        "/api/v1/bitacora/" + autorizacion + "/anular",
        motivo("No se quedó: se registró por error"));
    assertThat(enElTareo(admin, p, t.fechaOperativa())).containsEntry("horasExtra", null);
    assertThat(anularEnLaBitacora(admin, "AGENTE_SIN_CELULAR", "No Se Quedo").estado())
        .isEqualTo(200);
  }

  /** El administrador anula en la bitácora el último registro de esa acción de esa persona. */
  private Respuesta anularEnLaBitacora(Cookie admin, String accion, String apellidos)
      throws Exception {
    long registro =
        jdbc.sql("SELECT max(id) FROM bitacora WHERE accion = :a AND detalle ->> 'agente' = :g")
            .param("a", accion)
            .param("g", apellidos + ", Prueba")
            .query(Long.class)
            .single();
    return intentar(
        admin, "/api/v1/bitacora/" + registro + "/anular", motivo("Se registró por error"));
  }

  @Test
  @DisplayName(
      "14c. Si se pide a otra persona de respaldo, quien ya estaba autorizado y no tiene celular se"
          + " puede seguir registrando: la tarjeta trae su solicitud. Al supervisor, que autoriza pero no"
          + " registra, no se le dice que lo haga él")
  void conOtraPersonaDeRespaldo() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    Cookie supervisor = sesion("SUPERVISOR", "CENTRO");
    Escena e = enMedioDelTurno();
    Turnos.TurnoOperativo t = e.turno();
    String sede = sede(admin, "SIN CEL CATORCE C", 4);
    long a = sinCelular(admin, "49350148", "Ya Autorizado");
    trabajoAntes(a, sede, t);
    long b = agente("49350149", "De Respaldo");
    trabajoAntes(b, sede, t);
    long puesto = puesto(agente("49350241", "Falta Hoy"), sede, t);
    String pedir = "{\"agenteId\":%d,\"horas\":" + e.horas() + "}";
    String ruta = "/api/v1/relevos/" + puesto + "/doble-turno";
    consola(operador, ruta, pedir.formatted(a));
    long deA = Long.parseLong(texto("SELECT max(id) FROM solicitud WHERE relevo_id = :id", puesto));
    assertThat(
            consola(supervisor, "/api/v1/solicitudes/" + deA + "/autorizar", null)
                .<String>json("$.mensaje"))
        .contains("no tiene celular; el operador registra en «Sedes y relevos» que se quedó.");
    assertThat(
            leer(operador, "/api/v1/solicitudes")
                .<List<Boolean>>json(
                    "$.solicitudes[?(@.solicitud.id == " + deA + ")].solicitud.sinCelular"))
        .containsExactly(true);
    assertThat(suSolicitud(operador, puesto, t))
        .containsEntry("sinCelular", true)
        .containsEntry("yaNoSeRegistra", false)
        .containsEntry("otroSinCelular", null);

    consola(operador, ruta, pedir.formatted(b));
    assertThat(suSolicitud(operador, puesto, t))
        .containsEntry("agente", "De Respaldo, Prueba")
        .containsEntry("sinCelular", false)
        .containsEntry("otroAutorizado", "Ya Autorizado, Prueba")
        .hasEntrySatisfying(
            "otroSinCelular",
            o ->
                assertThat(o)
                    .asInstanceOf(InstanceOfAssertFactories.MAP)
                    .containsEntry("id", (int) deA)
                    .containsEntry("horas", e.horas())
                    .containsEntry("desde", null));
    registrarDoble(operador, deA).bien("Doble turno registrado a mano: Ya Autorizado, Prueba");
    assertThat(estado(puesto)).isEqualTo("CUBIERTO_DOBLE_TURNO");
    assertThat(
            texto(
                "SELECT string_agg(estado, '/' ORDER BY id) FROM solicitud WHERE relevo_id = :id",
                puesto))
        .isEqualTo("AUTORIZADA/SIN_EFECTO");

    // Para el turno que sigue: todavía no, y dice desde cuándo.
    Turnos.TurnoOperativo sigue = Turnos.siguiente(t);
    long c = sinCelular(admin, "49350242", "Autorizado Para Despues");
    puesto(c, sede, t);
    long d = agente("49350243", "Respaldo Para Despues");
    puesto(d, sede, t);
    long despues = puesto(agente("49350244", "Falta Despues"), sede, sigue);
    autorizarDoble(admin, operador, despues, c, 4);
    consola(
        operador,
        "/api/v1/relevos/" + despues + "/doble-turno",
        "{\"agenteId\":" + d + ",\"horas\":4}");
    assertThat(suSolicitud(operador, despues, sigue))
        .hasEntrySatisfying(
            "otroSinCelular",
            o ->
                assertThat(o)
                    .asInstanceOf(InstanceOfAssertFactories.MAP)
                    .containsEntry("desde", HORA.format(turnos.inicio(sigue))));
    // Con celular, ese otro lo marca él: no trae nada para registrar.
    consola(admin, "/api/v1/personal/agentes/" + c + "/sin-celular/quitar", null);
    assertThat(suSolicitud(operador, despues, sigue))
        .containsEntry("otroAutorizado", "Autorizado Para Despues, Prueba")
        .containsEntry("otroSinCelular", null);
  }

  @Test
  @DisplayName(
      "14d. Cuando ya va primero su propio turno, su doble turno sin registrar deja de contarse como"
          + " pendiente: el servidor tampoco lo aceptaría")
  void elDobleYaNoSeRegistra() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    Escena e = enMedioDelTurno();
    Turnos.TurnoOperativo t = e.turno();
    String sede = sede(admin, "SIN CEL CATORCE D", 2);
    long p = sinCelular(admin, "49350245", "Nadie Lo Registro A Tiempo");
    trabajoAntes(p, sede, t);
    long puesto = puesto(agente("49350246", "Tampoco Vino Hoy"), sede, t);
    long solicitud = autorizarDoble(admin, operador, puesto, p, e.horas());
    assertThat(suSolicitud(operador, puesto, t)).containsEntry("yaNoSeRegistra", false);
    leTocaEnHoraYMedia(p, sede, t);
    assertThat(suSolicitud(operador, puesto, t))
        .containsEntry("sinCelular", true)
        .containsEntry("yaNoSeRegistra", true);
    assertThat(registrarDoble(operador, solicitud).estado()).isEqualTo(409);
  }

  /** La solicitud que muestra la tarjeta de ese puesto. */
  @SuppressWarnings("unchecked")
  private Map<String, Object> suSolicitud(Cookie c, long puesto, Turnos.TurnoOperativo t)
      throws Exception {
    return (Map<String, Object>) tarjeta(c, puesto, t).get("solicitud");
  }

  @Test
  @DisplayName(
      "15. Cobertura por horas: antes y después de sus horas no se registra; mientras duran sí. Ya"
          + " terminada se anula y el tareo deja de sumarla")
  void coberturaPorHoras() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    Escena e = enMedioDelTurno();
    Turnos.TurnoOperativo t = e.turno();
    String sede = sede(admin, "SIN CEL QUINCE", 2);
    long p = sinCelular(admin, "49350151", "Cubre Unas Horas");
    trabajoAntes(p, sede, t);
    long q = sinCelular(admin, "49350152", "No Lo Registraron");
    trabajoAntes(q, sede, t);
    long puesto = pedirCobertura(admin, operador, sede, p, e.horas());
    long olvidado = pedirCobertura(admin, operador, sede, q, e.horas());
    assertThat(tarjeta(operador, puesto, t))
        .containsEntry("faltaQueMarque", true)
        .containsEntry("sinCelular", true)
        .containsEntry("yaNoSeRegistra", null);

    // Antes de que empiecen: que siga en la sede no dice que se queda.
    comoDueno(
        ("UPDATE asignacion SET inicio = date_trunc('minute', now()) + interval '20 minutes',"
                + " fin = date_trunc('minute', now()) + interval '80 minutes'"
                + " WHERE id = (SELECT asignacion_id FROM relevo WHERE id = %d)")
            .formatted(puesto));
    Respuesta r = registrar(operador, puesto, HORA.format(reloj.instant()));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(409);
    assertThat(r.<String>json("$.mensaje"))
        .matches(
            "Esas horas van de \\d\\d:\\d\\d a \\d\\d:\\d\\d: se registran solo mientras duran\\.");
    comoDueno(
        "UPDATE asignacion SET inicio = o.inicio, fin = o.fin FROM asignacion o, relevo r,"
            + (" relevo x WHERE r.id = %d AND x.id = %d AND asignacion.id = r.asignacion_id"
                    + " AND o.id = x.asignacion_id")
                .formatted(puesto, olvidado));

    // Mientras duran.
    String hora = HORA.format(turnos.inicio(t));
    registrar(operador, puesto, hora).bien();
    assertThat(como(puesto)).isEqualTo("VALIDADO/" + hora + "/t");
    assertThat(enElTareo(admin, p, t.fechaOperativa()))
        .containsEntry("horasExtra", e.horas())
        .containsEntry("extraAMano", true);
    long ingreso = vigente(puesto);

    // Cuando ya pasaron: la que nadie registró ya no entra; la registrada termina a su hora.
    Instant fin = pasanLasHoras(e, puesto, olvidado);
    // La tarjeta ya no la ofrece ni la cuenta como pendiente; en la registrada, avisa al anularla.
    String yaPasaron =
        "Sus horas ya pasaron (de "
            + HORA.format(turnos.inicio(t))
            + " a "
            + HORA.format(fin)
            + "): ya no se registran. Si hace falta, cubre el puesto con otro.";
    assertThat(tarjeta(operador, olvidado, t))
        .containsEntry("estado", "PENDIENTE")
        .containsEntry("sinCelular", true)
        .containsEntry("yaNoSeRegistra", yaPasaron);
    assertThat(tarjeta(operador, puesto, t))
        .containsEntry("estado", "VALIDADO")
        .containsEntry("yaNoSeRegistra", yaPasaron);
    registrar(operador, olvidado, hora)
        .rechazado(
            409,
            "Esas horas van de "
                + HORA.format(turnos.inicio(t))
                + " a "
                + HORA.format(fin)
                + ": se registran solo mientras duran.");
    revisor.revisar(reloj.instant());
    String terminada = "$.sedes[?(@.codigo == '" + sede + "')].dobles[*]";
    r = leer(operador, tablero(t));
    assertThat(r.<List<String>>json(terminada + ".agente"))
        .containsExactly("Cubre Unas Horas, Prueba");
    assertThat(r.<List<Object>>json(terminada + ".relevoId")).containsExactly((Object) null);
    assertThat(r.<List<Boolean>>json(terminada + ".anulado")).containsExactly(false);
    assertThat(r.<List<Integer>>json(terminada + ".aManoId")).containsExactly((int) ingreso);
    assertThat(enElTareo(admin, p, t.fechaOperativa())).containsEntry("horasExtra", e.horas());

    // Terminada, todavía se anula: deja de sumar y la tarjeta lo dice.
    assertThat(anular(operador, ingreso).bien().<String>json("$.mensaje"))
        .isEqualTo(
            "Ingreso anulado: esas horas de Cubre Unas Horas, Prueba ya no suman en el tareo.");
    assertThat(como(puesto)).isEqualTo("PENDIENTE/f");
    assertThat(enElTareo(admin, p, t.fechaOperativa()))
        .containsEntry("horasExtra", null)
        .containsEntry("extraAMano", false);
    r = leer(operador, tablero(t));
    assertThat(r.<List<Boolean>>json(terminada + ".anulado")).containsExactly(true);
    assertThat(r.<List<Object>>json(terminada + ".aManoId")).containsExactly((Object) null);
    assertThat(r.<List<String>>json(terminada + ".hasta")).containsExactly(HORA.format(fin));
    assertThat(registrar(operador, puesto, hora).estado()).isEqualTo(404);
  }

  /** A su propio turno, el que sigue a este, le falta hora y media. */
  private void leTocaEnHoraYMedia(long agente, String sede, Turnos.TurnoOperativo t)
      throws Exception {
    leTocaEn(90, agente, sede, t);
  }

  private void leTocaEn(int minutos, long agente, String sede, Turnos.TurnoOperativo t)
      throws Exception {
    long asignacion = programar(agente, sede, Turnos.siguiente(t));
    comoDueno(
        "UPDATE asignacion SET inicio = now() + interval '"
            + minutos
            + " minutes' WHERE id = "
            + asignacion);
  }

  @Test
  @DisplayName(
      "15b. Cobertura por horas en la sede donde acaba de trabajar: si ya le toca su propio turno, igual"
          + " que con celular, no se registra ni se ofrece. En otra sede sí: ahí llegar dice que vino."
          + " Se dice hasta qué hora se puede y, al anularla, que no se registra otra vez")
  void suTurnoVaPrimero() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    Escena e = enMedioDelTurno();
    Turnos.TurnoOperativo t = e.turno();
    String sede = sede(admin, "SIN CEL QUINCE B", 2);
    String otra = sede(admin, "SIN CEL QUINCE B OTRA", 1);
    long vuelve = sinCelular(admin, "49350153", "Vuelve A Su Turno");
    trabajoAntes(vuelve, sede, t);
    long apoya = sinCelular(admin, "49350154", "Vino De Otra Sede");
    trabajoAntes(apoya, otra, t);
    long puesto = pedirCobertura(admin, operador, sede, vuelve, e.horas());
    // El supervisor la autoriza, pero no registra: no se le dice que lo haga él.
    long deApoyo =
        pedirCobertura(
            sesion("SUPERVISOR", "CENTRO"),
            "el operador registra",
            operador,
            sede,
            apoya,
            e.horas());
    leTocaEnHoraYMedia(vuelve, sede, t);
    leTocaEnHoraYMedia(apoya, otra, t);

    String hora = HORA.format(turnos.inicio(t));
    assertThat(tarjeta(operador, puesto, t))
        .containsEntry("faltaQueMarque", false)
        .containsEntry("sinCelular", true)
        .containsEntry(
            "yaNoSeRegistra",
            "Ya le toca su propio turno: su ingreso se registra en ese turno, no en estas horas"
                + " extras. Si hace falta, cubre el puesto con otro.");
    registrar(operador, puesto, hora)
        .rechazado(
            409,
            "A esta hora ya le toca su propio turno: registra su ingreso en ese turno, no en estas"
                + " horas extras.");
    assertThat(estado(puesto)).isEqualTo("PENDIENTE");
    assertThat(enElTareo(admin, vuelve, t.fechaOperativa())).containsEntry("horasExtra", null);

    assertThat(tarjeta(operador, deApoyo, t)).containsEntry("yaNoSeRegistra", null);
    registrar(operador, deApoyo, hora).bien();

    // En otra sede se puede registrar de nuevo: al anular no se dice lo contrario.
    assertThat(tarjeta(operador, deApoyo, t)).containsEntry("yaNoSeRegistra", null);
    assertThat(anular(operador, vigente(deApoyo)).<String>json("$.mensaje"))
        .contains("vuelve a quedar pendiente");
    registrar(operador, deApoyo, hora).bien();

    // Lo registraron a tiempo. Cerca de su turno, anular ya no tiene vuelta atrás: se avisa.
    String aqui = sede(admin, "SIN CEL QUINCE B AQUI", 2);
    long quedo = sinCelular(admin, "49350156", "Se Quedo Y Lo Anulan");
    trabajoAntes(quedo, aqui, t);
    long suyo = pedirCobertura(admin, operador, aqui, quedo, e.horas());
    registrar(operador, suyo, hora).bien();
    assertThat(tarjeta(operador, suyo, t)).containsEntry("yaNoSeRegistra", null);
    leTocaEnHoraYMedia(quedo, aqui, t);
    assertThat((String) tarjeta(operador, suyo, t).get("yaNoSeRegistra"))
        .startsWith("Ya le toca su propio turno");
    assertThat(anular(operador, vigente(suyo)).<String>json("$.mensaje"))
        .contains(
            "ya no suman en el tareo y no se pueden registrar otra vez, porque ya le toca su propio"
                + " turno. Si hace falta, cubre el puesto con otro.")
        .doesNotContain("vuelve a quedar pendiente");

    // Su turno empieza en 2 horas y 10 minutos: se puede 10 minutos más, y se dice.
    long pronto = sinCelular(admin, "49350157", "Tiene Poco Tiempo");
    trabajoAntes(pronto, aqui, t);
    leTocaEn(130, pronto, aqui, t);
    String empieza =
        texto(
            "SELECT to_char(max(inicio) AT TIME ZONE 'America/Lima', 'HH24:MI') FROM asignacion"
                + " WHERE agente_id = :id",
            pronto);
    String hasta =
        texto(
            "SELECT to_char(max(inicio) AT TIME ZONE 'America/Lima' - interval '2 hours',"
                + " 'HH24:MI') FROM asignacion WHERE agente_id = :id",
            pronto);
    long poco =
        pedirCobertura(
            admin,
            "registra",
            operador,
            aqui,
            pronto,
            e.horas(),
            " Se puede hasta las " + hasta + ", porque su propio turno empieza a las " + empieza);
    assertThat(tarjeta(operador, poco, t))
        .containsEntry("registraHasta", hasta)
        .containsEntry("suTurno", empieza);
  }

  /** El operador pide que cubra por horas un puesto sin asignar y el administrador lo autoriza. */
  private long pedirCobertura(Cookie admin, Cookie operador, String sede, long agente, int horas)
      throws Exception {
    return pedirCobertura(admin, "registra", operador, sede, agente, horas);
  }

  /** Igual, y a quien la autoriza se le dice quién registra su ingreso. */
  private long pedirCobertura(
      Cookie autoriza, String registra, Cookie operador, String sede, long agente, int horas)
      throws Exception {
    return pedirCobertura(autoriza, registra, operador, sede, agente, horas, "");
  }

  private long pedirCobertura(
      Cookie autoriza,
      String registra,
      Cookie operador,
      String sede,
      long agente,
      int horas,
      String hasta)
      throws Exception {
    consola(
        operador,
        "/api/v1/coberturas",
        "{\"sedeId\":%d,\"agenteId\":%d,\"motivo\":\"Falta un agente en la sede\",\"horas\":%d}"
            .formatted(idDeSede(sede), agente, horas));
    long cobertura =
        Long.parseLong(texto("SELECT max(id) FROM cobertura WHERE agente_id = :id", agente));
    assertThat(
            consola(autoriza, "/api/v1/coberturas/" + cobertura + "/autorizar", null)
                .<String>json("$.mensaje"))
        .contains(
            "Doble turno autorizado",
            "Como no tiene celular, "
                + registra
                + " su ingreso a mano en «Sedes y relevos» cuando empiecen sus horas."
                + hasta)
        .doesNotContain("Reportar mi llegada");
    return Long.parseLong(
        texto(
            "SELECT r.id FROM relevo r JOIN cobertura c ON c.asignacion_id = r.asignacion_id"
                + " WHERE c.id = :id",
            cobertura));
  }

  @Test
  @DisplayName(
      "16. El titular con una hora en que lo cubría un doble turno: se acepta, se avisa en la"
          + " respuesta y queda en la bitácora. Con una hora posterior no se avisa nada")
  void elTitularMientrasOtroLoCubria() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    Escena e = enMedioDelTurno();
    Turnos.TurnoOperativo t = e.turno();
    String sede = sede(admin, "SIN CEL DIECISEIS", 1);
    long dobla = sinCelular(admin, "49350161", "Lo Cubria");
    trabajoAntes(dobla, sede, t);
    long puesto = puesto(sinCelular(admin, "49350162", "Titular Tarde"), sede, t);
    registrarDoble(operador, autorizarDoble(admin, operador, puesto, dobla, e.horas())).bien();
    Instant fin = pasanLasHoras(e, puesto);
    revisor.revisar(reloj.instant());
    assertThat(estado(puesto)).isEqualTo("PENDIENTE");

    assertThat(enElParte(operador, t.fechaOperativa(), "sinRelevo", "Titular Tarde"))
        .extracting(l -> l.get("detalle"))
        .containsExactly(
            "Lo cubrió Lo Cubria, Prueba en doble turno hasta las "
                + HORA.format(fin)
                + ". "
                + NADIE_LO_REGISTRO);

    String loCubria =
        "Lo Cubria, Prueba en doble turno ("
            + e.horas()
            + " h extras, hasta las "
            + HORA.format(fin)
            + ")";
    registrar(operador, puesto, HORA.format(fin.minusSeconds(300)))
        .bien("A esa hora lo cubría " + loCubria + ": si la hora está mal, corrígela.");
    assertThat(estado(puesto)).isEqualTo("VALIDADO");
    assertThat(enLaBitacora("INGRESO_A_MANO", "Titular Tarde"))
        .singleElement()
        .satisfies(d -> assertThat(d).contains("\"lo_cubria\": \"" + loCubria + "\""));

    anular(operador, vigente(puesto)).bien();
    assertThat(
            registrar(operador, puesto, HORA.format(fin.plusSeconds(60)))
                .bien()
                .<String>json("$.mensaje"))
        .doesNotContain("lo cubría");
  }

  @Test
  @DisplayName(
      "17. A quien no tiene celular no se le envía como retén ni por un cambio de sede: la lista lo"
          + " dice y el servidor lo rechaza al pedirlo, al autorizarlo y al enviarlo")
  void niRetenNiCambioDeSede() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    Turnos.TurnoOperativo t = enMedioDelTurno().turno();
    String origen = sede(admin, "SIN CEL ORIGEN", 3);
    String destino = sede(admin, "SIN CEL DESTINO", 2);
    long falta = puesto(agente("49350171", "Falta En Destino"), destino, t);
    long a = sinCelular(admin, "49350172", "No Se Mueve");
    long suyo = puesto(a, origen, t);
    registrar(operador, suyo, HORA.format(turnos.inicio(t))).bien();
    long c = agente("49350173", "Le Roban Despues");
    long elDeC = puesto(c, origen, t);
    validar(elDeC, turnos.inicio(t));
    validar(puesto(agente("49350174", "Siempre Se Queda"), origen, t), turnos.inicio(t));
    long r = sinCelular(admin, "49350175", "Reten Sin Celular");
    long delReten = programar(r, null, t);

    String elija =
        ", Prueba no tiene celular: no se podría confirmar su llegada. Elige a otro; para moverlo, el"
            + " administrador usa «Cambio de sede por fuerza mayor».";
    Respuesta o = leer(operador, "/api/v1/relevos/" + falta + "/opciones");
    assertThat(o.<List<String>>json("$.retenes[?(@.id == " + delReten + ")].detalle"))
        .containsExactly("Retén de la zona · NO TIENE CELULAR: no se puede enviar");
    assertThat(o.<List<String>>json("$.cambios[?(@.id == " + suyo + ")].detalle"))
        .singleElement()
        .satisfies(
            d ->
                assertThat(d)
                    .endsWith(" · NO TIENE CELULAR: solo se mueve por fuerza mayor")
                    .startsWith("SIN CEL ORIGEN"));
    assertThat(o.<List<String>>json("$.cambios[?(@.id == " + elDeC + ")].detalle"))
        .singleElement()
        .satisfies(d -> assertThat(d).doesNotContain("CELULAR:"));

    intentar(operador, "/api/v1/relevos/" + falta + "/reten", "{\"asignacionId\":" + delReten + "}")
        .rechazado(
            409,
            "Reten Sin Celular, Prueba no tiene celular: no se podría confirmar su llegada. Elige a"
                + " otro retén, un doble turno o un cambio de sede.");
    assertThat(texto("SELECT estado FROM asignacion WHERE id = :id", delReten))
        .isEqualTo("PROGRAMADA");
    String pedir = "{\"relevoOrigenId\":%d,\"motivo\":\"Falta gente en esa sede\"}";
    intentar(operador, "/api/v1/relevos/" + falta + "/cambio-sede", pedir.formatted(suyo))
        .rechazado(409, "No Se Mueve" + elija);

    // Se pidió cuando todavía lo tenía y se lo roban antes de que lo autoricen.
    consola(operador, "/api/v1/relevos/" + falta + "/cambio-sede", pedir.formatted(elDeC));
    long solicitud =
        Long.parseLong(texto("SELECT max(id) FROM solicitud WHERE relevo_id = :id", falta));
    marcar(admin, c);
    intentar(admin, "/api/v1/solicitudes/" + solicitud + "/autorizar", null)
        .rechazado(409, "Le Roban Despues" + elija);
    assertThat(texto("SELECT estado FROM solicitud WHERE id = :id", solicitud))
        .isEqualTo("PENDIENTE");
    consola(admin, "/api/v1/solicitudes/" + solicitud + "/rechazar", null);
  }

  @Test
  @DisplayName(
      "18. Un agente con su app, con otro sin celular en la misma sede: su llegada, sus rondas y sus"
          + " alertas son las mismas que las de quien está solo con los suyos")
  void quienTieneSuAppSigueIgual() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    Turnos.TurnoOperativo t = enMedioDelTurno().turno();
    String conMarcado = sede(admin, "SIN CEL DIECIOCHO", 2);
    String sinMarcado = sede(admin, "SIN CEL DIECIOCHO B", 1);
    long marcado = puesto(sinCelular(admin, "49350181", "El Sin Celular"), conMarcado, t);
    registrar(operador, marcado, HORA.format(turnos.inicio(t))).bien();
    Persona uno = conApp(admin, "49350182", "Con App Y Marcado");
    Persona otro = conApp(admin, "49350183", "Con App Y Solo");
    long elDeUno = puesto(uno.id(), conMarcado, t);
    long elDeOtro = puesto(otro.id(), sinMarcado, t);
    assertThat(loQueLePasa(admin, uno, conMarcado, elDeUno, t))
        .isEqualTo(loQueLePasa(admin, otro, sinMarcado, elDeOtro, t))
        .contains("llegada=DENTRO", "puesto=VALIDADO", "OMITIDA", "alertas=1")
        .contains("sinCelular=false", "sinApp=false", "aMano=[]", "yaNoSeRegistra=null");
    // Y a mano no se le toca nada.
    assertThat(como(marcado)).startsWith("VALIDADO/");
  }

  /** Llega, pasa una ronda sin reporte y se va: todo lo que el sistema anota y muestra de él. */
  private String loQueLePasa(
      Cookie admin, Persona p, String sede, long puesto, Turnos.TurnoOperativo t) throws Exception {
    StringBuilder todo = new StringBuilder();
    Respuesta r = enviar(p, sede, 10, Duration.ofSeconds(100));
    todo.append("llegada=").append(r.<String>json("$.llegada.codigo"));
    todo.append(" puesto=")
        .append(
            texto(
                "SELECT concat_ws('/', estado, validado_por_sistema, lectura_id IS NOT NULL,"
                    + " distancia_m, fase_al_validar, ingreso_a_mano_id) FROM relevo WHERE id = :id",
                puesto));
    // Como si hubiera llegado a su hora: la primera ronda, a la hora de empezar, le tocaba.
    comoDueno(
        ("UPDATE relevo SET validado_en = (SELECT inicio FROM asignacion WHERE id = asignacion_id)"
                + " WHERE id = %d")
            .formatted(puesto));
    todo.append(" rondas=").append(rondasDe(admin, p.id()));
    Map<String, Object> x = tarjeta(admin, puesto, t);
    for (String campo : List.of("estado", "sinCelular", "sinApp", "aMano", "yaNoSeRegistra")) {
      todo.append(' ').append(campo).append('=').append(x.get(campo));
    }
    enviar(p, sede, 300, Duration.ofSeconds(40));
    enviar(p, sede, 320, Duration.ZERO);
    todo.append(" alertas=")
        .append(
            contar(
                "SELECT count(*) FROM alerta WHERE tipo = 'FUERA_GEOCERCA' AND agente_id = :id",
                p.id()));
    return todo.toString();
  }

  /** Los estados de sus rondas con una cada hora, y deja la configuración como estaba. */
  private List<String> rondasDe(Cookie admin, long agente) throws Exception {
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
                  + " WHEN 'pulso.tolerancia_min' THEN '5' ELSE '60' END,"
                  + " actualizado_en = now() - interval '2 days' WHERE clave IN "
                  + claves)
          .update();
      return leer(admin, "/api/v1/reportes")
          .json("$.sedes[*].agentes[?(@.agenteId == " + agente + ")].rondas[*].estado");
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
}
