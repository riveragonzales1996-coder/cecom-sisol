package pe.sisol.cecom.integracion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.sql.Types;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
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
import pe.sisol.cecom.configuracion.ServicioHorarios;
import pe.sisol.cecom.dominio.Geo;
import pe.sisol.cecom.dominio.Turnos;
import pe.sisol.cecom.fuerazona.ServicioFueraDeZona;
import pe.sisol.cecom.operacion.OperacionRepositorio;
import pe.sisol.cecom.reportes.ReporteRepositorio;

/**
 * Hallazgo U2 (segunda revisión): quien se queda en un doble turno autorizado no tiene asignación
 * en ese segundo turno, y aun así su celular tiene que saber a qué hora termina: sin esa hora no
 * dejaría de tomar ubicaciones si se queda sin señal al terminar (regla 8). Sistema completo con un
 * PostgreSQL REAL. Agentes ficticios propios (DNI 4932…).
 *
 * <p>Hallazgos 301, 302 y 303: durante sus horas autorizadas la app lo ve como un turno normal, sin
 * pedir la llegada otra vez, y sale en el Mapa; al terminar esas horas (no el turno completo) ya no
 * se le sigue.
 *
 * <p>D273: todo eso empieza cuando el agente marca su doble turno (ayuda «marcar»). Lo que pasa
 * mientras no lo marca se prueba en DobleTurnoSeMarcaIT.
 *
 * <p>No se mueve el reloj (las ubicaciones valen por su hora real): se mueve el horario de los
 * turnos, solo dentro de esta prueba.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class DobleTurnoFinDeTurnoIT extends ConBaseDeDatos {

  static final String CLAVE = "Clave-De-Prueba-99";
  static final String CELULAR =
      "{\"modelo\":\"Redmi Note 12\",\"android\":\"13\",\"app\":\"0.6.14\"}";
  static final String SEDE = "S23";
  static final AtomicInteger SERIE = new AtomicInteger(5200);

  /** Con este horario el turno en curso termina a las 11:59 o a las 23:59 (hora de Lima). */
  static final Turnos.Horario TERMINA_DESPUES =
      new Turnos.Horario(LocalTime.of(11, 59), LocalTime.of(23, 59));

  /** Con este otro, ese mismo turno ya terminó: a las 00:00 o a las 12:00 de hoy. */
  static final Turnos.Horario YA_TERMINO = new Turnos.Horario(LocalTime.MIDNIGHT, LocalTime.NOON);

  @Autowired MockMvc mvc;
  @Autowired JdbcClient jdbc;
  @Autowired PasswordEncoder codificador;
  @Autowired Turnos turnos;
  @Autowired Clock reloj;
  @Autowired ServicioHorarios horarios;
  @Autowired ReporteRepositorio reportes;
  @Autowired ServicioFueraDeZona fueraDeZona;
  @Autowired OperacionRepositorio operacion;
  @Autowired pe.sisol.cecom.operacion.ServicioLlegada llegada;
  @Autowired pe.sisol.cecom.fuerazona.FueraDeZonaRepositorio alertas;
  @Autowired PlatformTransactionManager transacciones;

  /** El horario de los turnos vuelve a ser el de la base apenas termina la prueba. */
  @AfterEach
  void horarioDeSiempre() {
    horarios.cargar();
  }

  // ---------------------------------------------------------------- ayudas

  record Respuesta(int estado, String cuerpo) {
    <T> T json(String ruta) {
      return JsonPath.read(cuerpo, ruta);
    }
  }

  /** Un agente con la app activada en su celular y el aviso de ubicación aceptado. */
  record Persona(long id, String secreto) {}

  /**
   * La prueba necesita que el turno en curso no termine mientras ella corre (termina a las 11:59 o
   * a las 23:59 de Lima) y poder darlo después por terminado (a las 12:00 o a las 00:00 de hoy). En
   * los 5 minutos anteriores a las 12:00 y a las 00:00 eso no se puede: espera a que pasen.
   */
  static void esperarSiYaCasiEsMediodiaOMedianoche(Clock reloj) throws InterruptedException {
    ZonedDateTime ahora = reloj.instant().atZone(Turnos.LIMA);
    Duration falta = Duration.between(ahora, ahora.truncatedTo(ChronoUnit.HALF_DAYS).plusHours(12));
    if (falta.compareTo(Duration.ofMinutes(5)) < 0) {
      Thread.sleep(falta.plusSeconds(1));
    }
  }

  private Respuesta ejecutar(MockHttpServletRequestBuilder pedido) throws Exception {
    MvcResult r = mvc.perform(pedido).andReturn();
    return new Respuesta(
        r.getResponse().getStatus(), r.getResponse().getContentAsString(StandardCharsets.UTF_8));
  }

  /** Crea una persona de la consola con ese rol (y zona, si se da) y entra con ella. */
  Cookie sesion(String rol, String zona) throws Exception {
    String usuario = rol.toLowerCase(Locale.ROOT) + ".doble" + SERIE.incrementAndGet();
    jdbc.sql(
            "INSERT INTO usuario (usuario, nombre, rol_id, zona_id, hash_clave, debe_cambiar_clave)"
                + " VALUES (:u, 'Persona de Prueba', (SELECT id FROM rol WHERE codigo = :r),"
                + " (SELECT id FROM zona WHERE codigo = :z), :h, false)")
        .param("u", usuario)
        .param("r", rol)
        .param("z", zona, Types.VARCHAR)
        .param("h", codificador.encode(CLAVE))
        .update();
    String ip = "10.32." + (SERIE.incrementAndGet() % 250) + ".1";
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

  /** Lo que hace una persona desde la consola. */
  Respuesta consola(Cookie c, String ruta, String json) throws Exception {
    Respuesta r =
        ejecutar(
            post(ruta)
                .cookie(c)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json == null ? "{}" : json));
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
                  x.setRemoteAddr("10.32.200.1");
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

  /** Lo programa como titular de la sede en ese turno, igual que la consola. */
  long programar(long agente, Turnos.TurnoOperativo t) {
    return jdbc.sql(
            "INSERT INTO asignacion (agente_id, tipo, sede_id, zona_id, fecha_operativa, turno,"
                + " inicio, fin) SELECT :a, 'TITULAR', s.id, s.zona_id, :f, :t, :i, :fin"
                + " FROM sede s WHERE s.codigo = :s RETURNING id")
        .param("a", agente)
        .param("s", SEDE)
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

  /** El celular envía una ubicación del GPS de este momento, a 10 metros de la sede. */
  Respuesta enviarUbicacion(Persona p) throws Exception {
    return enviarUbicacion(p, 10, Duration.ZERO);
  }

  /** El celular envía una ubicación del GPS que tomó hace ese tiempo, a esos metros de la sede. */
  Respuesta enviarUbicacion(Persona p, double metros, Duration hace) throws Exception {
    double[] sede =
        jdbc.sql("SELECT latitud, longitud FROM sede WHERE codigo = :s")
            .param("s", SEDE)
            .query((rs, n) -> new double[] {rs.getDouble(1), rs.getDouble(2)})
            .single();
    String lectura =
        String.format(
            Locale.ROOT,
            "{\"uuid\":\"%s\",\"latitud\":%.6f,\"longitud\":%.6f,\"precision\":8.0,\"bateria\":77,"
                + "\"horaCelular\":\"%s\",\"edadMs\":%d,\"secuencia\":%d,\"simulada\":false,"
                + "\"proveedor\":\"gps\"}",
            UUID.randomUUID(),
            sede[0] + Math.toDegrees(metros / Geo.RADIO_TIERRA_M),
            sede[1],
            reloj.instant().minus(hace),
            hace.toMillis(),
            SERIE.incrementAndGet());
    return app(post("/api/app/v1/lecturas"), p.secreto(), "{\"lecturas\":[" + lectura + "]}");
  }

  int contar(String sql, long agente, Turnos.TurnoOperativo t) {
    return jdbc.sql(sql)
        .param("a", agente)
        .param("f", t.fechaOperativa())
        .param("t", t.turno().name())
        .query(Integer.class)
        .single();
  }

  /**
   * Un turno en curso que empezó hace rato y al que le faltan horas, a cualquier hora del día. No
   * se mueve el reloj: se mueve el horario de los turnos.
   *
   * @param inicio cuándo empezó el turno en curso
   * @param horas las horas que hay que autorizar para que al doble turno le falte media hora
   */
  record Escena(Instant inicio, boolean deDia, int horas, Turnos.TurnoOperativo turno) {
    Instant fin() {
      return inicio.plus(Duration.ofHours(horas));
    }

    /** El mismo turno, si hubiera empezado a esa hora. */
    Map<LocalDate, Turnos.Horario> empezandoA(Instant hora) {
      LocalTime t = hora.atZone(Turnos.LIMA).toLocalTime();
      return Map.of(
          LocalDate.EPOCH,
          deDia
              ? new Turnos.Horario(t, LocalTime.of(18, 0))
              : new Turnos.Horario(LocalTime.of(9, 0), t));
    }
  }

  /** Pone el horario para estar en medio de un turno que empezó hace una hora y media. */
  Escena enMedioDelTurno() {
    Instant ahora = reloj.instant();
    // De 01:00 a 03:00, hace cuatro horas y media: así el inicio no cae justo en la medianoche.
    int hora = ahora.atZone(Turnos.LIMA).getHour();
    int horas = hora == 1 || hora == 2 ? 4 : 1;
    Instant inicio =
        ahora
            .minus(Duration.ofHours(horas))
            .minus(Duration.ofMinutes(30))
            .truncatedTo(ChronoUnit.MINUTES);
    boolean deDia = inicio.atZone(Turnos.LIMA).toLocalTime().isBefore(LocalTime.of(12, 45));
    turnos.usar(new Escena(inicio, deDia, horas + 1, null).empezandoA(inicio));
    Turnos.TurnoOperativo turno = turnos.de(ahora);
    assertThat(turnos.inicio(turno)).isEqualTo(inicio);
    Escena e = new Escena(inicio, deDia, horas + 1, turno);
    assertThat(e.fin()).isBetween(ahora.plusSeconds(28 * 60), turnos.fin(turno));
    return e;
  }

  /**
   * Pasan las horas autorizadas (terminaron hace un cuarto de hora), pero el turno completo sigue.
   *
   * @return cuándo terminaron
   */
  Instant pasanLasHoras(Escena e) {
    Instant antes = e.inicio().minus(Duration.ofMinutes(45));
    turnos.usar(e.empezandoA(antes));
    Instant ahora = reloj.instant();
    assertThat(turnos.de(ahora)).isEqualTo(e.turno());
    assertThat(turnos.inicio(e.turno())).isEqualTo(antes);
    assertThat(turnos.fin(e.turno())).isAfter(ahora.plus(Duration.ofMinutes(60)));
    Instant fin = antes.plus(Duration.ofHours(e.horas()));
    assertThat(fin).isBetween(ahora.minusSeconds(17 * 60), ahora.minusSeconds(10 * 60));
    return fin;
  }

  /**
   * Pone el horario para que el turno en curso haya empezado hace hora y media y termine en unos 8
   * minutos. Si eso cae en el otro día, espera a que sea medianoche (el horario no puede cruzarla
   * por los dos lados).
   */
  Turnos.TurnoOperativo porTerminarElTurno() throws InterruptedException {
    ZonedDateTime ahora = reloj.instant().atZone(Turnos.LIMA);
    ZonedDateTime manana = ahora.toLocalDate().plusDays(1).atStartOfDay(Turnos.LIMA);
    if (!ahora.plusMinutes(9).isBefore(manana)) {
      Thread.sleep(Duration.between(ahora, manana).plusSeconds(1));
      ahora = reloj.instant().atZone(Turnos.LIMA);
    }
    LocalTime empezo = ahora.minusMinutes(90).toLocalTime().truncatedTo(ChronoUnit.MINUTES);
    LocalTime termina = ahora.plusMinutes(9).toLocalTime().truncatedTo(ChronoUnit.MINUTES);
    turnos.usar(
        Map.of(
            LocalDate.EPOCH,
            empezo.isBefore(termina)
                ? new Turnos.Horario(empezo, termina)
                : new Turnos.Horario(termina, empezo)));
    Turnos.TurnoOperativo turno = turnos.de(reloj.instant());
    assertThat(Duration.between(reloj.instant(), turnos.fin(turno)))
        .isLessThan(Duration.ofMinutes(10));
    return turno;
  }

  /** El operador pide que se quede esas horas en ese puesto y el administrador lo autoriza. */
  void autorizarDoble(Cookie admin, long puesto, Persona quien, int horas) throws Exception {
    consola(
        sesion("OPERADOR", null),
        "/api/v1/relevos/" + puesto + "/doble-turno",
        "{\"agenteId\":" + quien.id() + ",\"horas\":" + horas + "}");
    long solicitud =
        jdbc.sql("SELECT max(id) FROM solicitud WHERE relevo_id = :r")
            .param("r", puesto)
            .query(Long.class)
            .single();
    consola(admin, "/api/v1/solicitudes/" + solicitud + "/autorizar", null);
  }

  /**
   * D273: envía su ubicación desde la sede y toca «Reportar mi llegada». La ubicación es de hace
   * 110 segundos: las pruebas envían después otras de hace 100, 60 y 30, y deben ser más nuevas.
   */
  void marcar(Persona p) throws Exception {
    enviarUbicacion(p, 10, Duration.ofSeconds(110));
    Respuesta r = app(post("/api/app/v1/llegada"), p.secreto(), "{}");
    assertThat(r.<String>json("$.codigo")).as(r.cuerpo()).isEqualTo("DENTRO");
  }

  Respuesta inicio(Persona p) throws Exception {
    return app(get("/api/app/v1/inicio"), p.secreto(), null);
  }

  /** Un dato de la sede de esta prueba (null si no lo tiene puesto, como la dirección). */
  String deLaSede(String columna) {
    return jdbc.sql(
            "SELECT "
                + columna
                + " FROM sede s JOIN zona z ON z.id = s.zona_id WHERE s.codigo = '"
                + SEDE
                + "'")
        .query((rs, n) -> new String[] {rs.getString(1)})
        .single()[0];
  }

  /** Las filas del Mapa de ese agente: «agentes» o «listaSinUbicacion». */
  static List<Map<String, Object>> enElMapa(Respuesta mapa, String lista, String apellidos) {
    return mapa.json("$." + lista + "[?(@.agente == '" + apellidos + ", Prueba')]");
  }

  Respuesta mapa(Cookie admin) throws Exception {
    Respuesta r = ejecutar(get("/api/v1/mapa/agentes").cookie(admin));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    // El número y la lista siempre dicen lo mismo.
    assertThat(r.<List<Object>>json("$.listaSinUbicacion"))
        .hasSize(r.<Integer>json("$.sinUbicacion"));
    return r;
  }

  // ---------------------------------------------------------------- prueba

  @Test
  @DisplayName(
      "U2: en un doble turno autorizado el celular recibe la hora en que termina ese turno; pasada"
          + " esa hora, el servidor ya no lo sigue ni le da una hora de fin")
  void elDobleTurnoTieneHoraDeFin() throws Exception {
    esperarSiYaCasiEsMediodiaOMedianoche(reloj);
    turnos.usar(Map.of(LocalDate.EPOCH, TERMINA_DESPUES));
    Turnos.TurnoOperativo segundo = turnos.de(reloj.instant());
    Turnos.TurnoOperativo primero = Turnos.anterior(segundo);
    Instant fin = turnos.fin(segundo);

    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    Cookie supervisor =
        sesion(
            "SUPERVISOR",
            jdbc.sql(
                    "SELECT z.codigo FROM sede s JOIN zona z ON z.id = s.zona_id WHERE s.codigo = :s")
                .param("s", SEDE)
                .query(String.class)
                .single());

    // Trabajó el primer turno, que ya terminó. Quien debía relevarlo en el segundo no llegó.
    Persona seQueda = persona(admin, "49320001", "Se Queda En Doble Turno");
    programar(seQueda.id(), primero);
    long puesto = puesto(programar(agente("49320002", "No Llego A Relevar"), segundo));

    // Mientras nadie le pida quedarse, su turno terminó: no se le sigue y no hay hora de fin.
    Respuesta r = enviarUbicacion(seQueda);
    assertThat(r.<Integer>json("$.recibido.aceptadas")).isZero();
    assertThat(r.<Boolean>json("$.recibido.seguir")).isFalse();
    assertThat(r.<Object>json("$.recibido.finTurno")).isNull();

    // El operador pide el doble turno y el supervisor de la zona lo autoriza.
    consola(
        operador,
        "/api/v1/relevos/" + puesto + "/doble-turno",
        "{\"agenteId\":" + seQueda.id() + ",\"horas\":12}");
    long solicitud =
        jdbc.sql("SELECT max(id) FROM solicitud WHERE relevo_id = :r")
            .param("r", puesto)
            .query(Long.class)
            .single();
    consola(supervisor, "/api/v1/solicitudes/" + solicitud + "/autorizar", null);
    // Autorizar no le crea una asignación en el segundo turno: solo consta en la solicitud.
    assertThat(
            contar(
                "SELECT count(*) FROM asignacion WHERE agente_id = :a AND fecha_operativa = :f"
                    + " AND turno = :t",
                seQueda.id(),
                segundo))
        .isZero();

    marcar(seQueda);

    // Durante el segundo turno se le sigue, y su celular sabe a qué hora termina.
    assertThat(reloj.instant()).isBefore(fin);
    r = enviarUbicacion(seQueda);
    assertThat(r.<Integer>json("$.recibido.aceptadas")).isEqualTo(1);
    assertThat(r.<Boolean>json("$.recibido.seguir")).isTrue();
    assertThat(r.<String>json("$.recibido.finTurno")).isEqualTo(fin.toString());

    // Pasada la hora de fin de ese turno, el servidor ya no lo sigue ni guarda lo que envíe.
    turnos.usar(Map.of(LocalDate.EPOCH, YA_TERMINO));
    assertThat(turnos.fin(segundo)).isBefore(reloj.instant());
    r = enviarUbicacion(seQueda);
    assertThat(r.<Integer>json("$.recibido.aceptadas")).isZero();
    assertThat(r.<Integer>json("$.recibido.descartadas")).isEqualTo(1);
    assertThat(r.<Boolean>json("$.recibido.seguir")).isFalse();
    assertThat(r.<Object>json("$.recibido.finTurno")).isNull();
    assertThat(
            jdbc.sql("SELECT count(*) FROM lectura_ubicacion WHERE agente_id = :a")
                .param("a", seQueda.id())
                .query(Integer.class)
                .single())
        .isEqualTo(2); // con la que marcó y la siguiente
  }

  @Test
  @DisplayName(
      "Hallazgo 301: en pleno doble turno la app recibe ESE turno (no el próximo), con su sede y"
          + " hasta las horas autorizadas, sin pedir la llegada otra vez; la emergencia va como de"
          + " su turno y sus rondas también; al terminar las horas vuelve a ver el próximo")
  void laAppVeElDobleTurnoEnCurso() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Persona seQueda = persona(admin, "49320011", "Dobla Y Abre La App");
    long ausente = agente("49320012", "No Vino Uno");
    Escena e = enMedioDelTurno();
    programar(seQueda.id(), Turnos.anterior(e.turno()));
    long puesto = puesto(programar(ausente, e.turno()));
    // También tiene programado su turno normal, el siguiente a este.
    Turnos.TurnoOperativo suyo = Turnos.siguiente(e.turno());
    programar(seQueda.id(), suyo);

    // Sin el doble turno autorizado, ve su próximo turno.
    Respuesta r = inicio(seQueda);
    assertThat(r.<String>json("$.turno.estado")).isEqualTo("PROXIMO");
    assertThat(r.<String>json("$.turno.tipo")).isEqualTo("TITULAR");

    // Lo autorizan por más horas de las que tarda en llegar una ronda.
    int horas = e.horas() + 3;
    Instant fin = e.inicio().plus(Duration.ofHours(horas));
    autorizarDoble(admin, puesto, seQueda, horas);
    marcar(seQueda);
    r = inicio(seQueda);
    assertThat(r.<String>json("$.turno.tipo")).isEqualTo("DOBLE_TURNO");
    assertThat(r.<String>json("$.turno.estado")).isEqualTo("EN_CURSO");
    assertThat(r.<String>json("$.turno.fecha")).isEqualTo(e.turno().fechaOperativa().toString());
    assertThat(r.<String>json("$.turno.turno")).isEqualTo(e.turno().turno().name());
    assertThat(r.<String>json("$.turno.inicio")).isEqualTo(e.inicio().toString());
    assertThat(r.<String>json("$.turno.fin")).isEqualTo(fin.toString());
    assertThat(r.<String>json("$.turno.sede")).isEqualTo(deLaSede("s.nombre"));
    assertThat(r.<String>json("$.turno.direccion")).isEqualTo(deLaSede("s.direccion"));
    assertThat(r.<String>json("$.turno.zona")).isEqualTo(deLaSede("z.codigo"));
    // Nada de la llegada: ni pendiente, ni «el puesto lo cubre un compañero».
    assertThat(r.<Object>json("$.turno.llegada")).isNull();
    assertThat(r.<Object>json("$.turno.relevo")).isNull();
    assertThat(r.<Boolean>json("$.turno.equiposPendientes")).isFalse();
    // Sus rondas son las de sus horas, y la confirmación sigue siendo la de su próximo turno.
    assertThat(r.<List<String>>json("$.reportes.proximas"))
        .isNotEmpty()
        .allSatisfy(x -> assertThat(Instant.parse(x)).isBefore(fin));
    assertThat(r.<String>json("$.asistencia.fecha")).isEqualTo(suyo.fechaOperativa().toString());
    assertThat(r.<String>json("$.asistencia.turno")).isEqualTo(suyo.turno().name());

    // Su emergencia es de alguien que está en su turno (D204).
    String uuid = UUID.randomUUID().toString();
    app(
        post("/api/app/v1/emergencia"),
        seQueda.secreto(),
        "{\"uuid\":\""
            + uuid
            + "\",\"texto\":\"Prueba\",\"horaCelular\":\""
            + reloj.instant()
            + "\",\"ubicacion\":{\"latitud\":-12.07,\"longitud\":-77.04,\"precisionM\":9.0,"
            + "\"horaToma\":\""
            + reloj.instant()
            + "\",\"proveedor\":\"gps\",\"simulada\":false}}");
    assertThat(
            jdbc.sql(
                    "SELECT u.en_turno FROM emergencia_ubicacion u JOIN novedad n"
                        + " ON n.id = u.novedad_id WHERE n.uuid = :u")
                .param("u", UUID.fromString(uuid))
                .query(Boolean.class)
                .single())
        .isTrue();

    // Quien dobla y ya terminó sus horas ve otra vez su próximo turno.
    Persona otro = persona(admin, "49320013", "Doblo Y Termino");
    long puesto2 = puesto(programar(agente("49320014", "No Vino Dos"), e.turno()));
    programar(otro.id(), Turnos.anterior(e.turno()));
    programar(otro.id(), suyo);
    autorizarDoble(admin, puesto2, otro, e.horas());
    marcar(otro);
    assertThat(inicio(otro).<String>json("$.turno.tipo")).isEqualTo("DOBLE_TURNO");
    pasanLasHoras(e);
    r = inicio(otro);
    assertThat(r.<String>json("$.turno.tipo")).isEqualTo("TITULAR");
    assertThat(r.<String>json("$.turno.estado")).isEqualTo("PROXIMO");
  }

  @Test
  @DisplayName(
      "Hallazgo 302: con 2 horas autorizadas se le sigue 2 horas, no el turno completo: pasada esa"
          + " hora el servidor no guarda más ubicaciones y le dice al celular que pare; la que tomó"
          + " antes y llega después sí se guarda; las horas del tareo no cambian")
  void elDobleTurnoTerminaALasHorasAutorizadas() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Persona seQueda = persona(admin, "49320021", "Dobla Pocas Horas");
    long ausente = agente("49320022", "No Vino Tres");
    Escena e = enMedioDelTurno();
    programar(seQueda.id(), Turnos.anterior(e.turno()));
    autorizarDoble(admin, puesto(programar(ausente, e.turno())), seQueda, e.horas());
    marcar(seQueda);

    Respuesta r = enviarUbicacion(seQueda);
    assertThat(r.<Integer>json("$.recibido.aceptadas")).isEqualTo(1);
    assertThat(r.<Boolean>json("$.recibido.seguir")).isTrue();
    assertThat(r.<String>json("$.recibido.finTurno")).isEqualTo(e.fin().toString());
    // La misma hora de fin para la app y para quiénes están en servicio (una sola regla).
    assertThat(enServicioHasta(seQueda, e.turno())).isEqualTo(e.fin());

    Instant fin = pasanLasHoras(e);
    assertThat(enServicioHasta(seQueda, e.turno())).isEqualTo(fin);
    r = enviarUbicacion(seQueda);
    assertThat(r.<Integer>json("$.recibido.aceptadas")).isZero();
    assertThat(r.<Integer>json("$.recibido.descartadas")).isEqualTo(1);
    assertThat(r.<Boolean>json("$.recibido.seguir")).isFalse();
    assertThat(r.<Object>json("$.recibido.finTurno")).isNull();
    assertThat(lecturas(seQueda)).isEqualTo(2); // con la que marcó y la siguiente

    // La que tomó sin señal dentro de sus horas vale por su hora real (regla 4).
    r = enviarUbicacion(seQueda, 12, Duration.ofMinutes(20));
    assertThat(r.<Integer>json("$.recibido.aceptadas")).isEqualTo(1);
    assertThat(r.<Boolean>json("$.recibido.seguir")).isFalse();
    assertThat(lecturas(seQueda)).isEqualTo(3);

    assertThat(
            contar(
                "SELECT sum(horas) FROM hora_extra WHERE agente_id = :a AND fecha_operativa = :f"
                    + " AND turno = :t",
                seQueda.id(),
                e.turno()))
        .isEqualTo(e.horas());
  }

  private Instant enServicioHasta(Persona p, Turnos.TurnoOperativo t) {
    return reportes
        .enServicioDe(p.id(), t.fechaOperativa(), t.turno().name(), turnos.inicio(t), turnos.fin(t))
        .orElseThrow()
        .hasta();
  }

  private int lecturas(Persona p) {
    return jdbc.sql("SELECT count(*) FROM lectura_ubicacion WHERE agente_id = :a")
        .param("a", p.id())
        .query(Integer.class)
        .single();
  }

  @Test
  @DisplayName(
      "Hallazgo 303: quien está doblando sale una sola vez en el Mapa, con la sede que cubre: en la"
          + " lista de los que no mandan su ubicación o, si la manda, en su punto; nunca con una de"
          + " su turno anterior, y al terminar sus horas ya no sale")
  void quienDoblaSaleEnElMapa() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    String apellidos = "Dobla En El Mapa";
    Persona seQueda = persona(admin, "49320031", apellidos);
    long ausente = agente("49320032", "No Vino Cuatro");
    Escena e = enMedioDelTurno();
    programar(seQueda.id(), Turnos.anterior(e.turno()));
    long puesto = puesto(programar(ausente, e.turno()));
    // Una ubicación de su turno anterior, 5 minutos antes de que terminara.
    jdbc.sql(
            "INSERT INTO lectura_ubicacion (uuid, agente_id, latitud, longitud, precision_m,"
                + " hora_celular, hora_recepcion, origen) SELECT gen_random_uuid(), :a, latitud,"
                + " longitud, 8, :h, :h, 'SIMULADOR' FROM sede WHERE codigo = :s")
        .param("a", seQueda.id())
        .param("s", SEDE)
        .param("h", OffsetDateTime.ofInstant(e.inicio().minusSeconds(300), ZoneOffset.UTC))
        .update();

    // Su turno terminó y nadie le pidió quedarse: no sale en ninguna parte.
    Respuesta r = mapa(admin);
    assertThat(enElMapa(r, "agentes", apellidos)).isEmpty();
    assertThat(enElMapa(r, "listaSinUbicacion", apellidos)).isEmpty();

    // Autorizado y sin marcar (D273): tampoco. El que falta es el titular, que sigue en la lista.
    autorizarDoble(admin, puesto, seQueda, e.horas());
    r = mapa(admin);
    assertThat(enElMapa(r, "agentes", apellidos)).isEmpty();
    assertThat(enElMapa(r, "listaSinUbicacion", apellidos)).isEmpty();
    assertThat(enElMapa(r, "listaSinUbicacion", "No Vino Cuatro")).hasSize(1);

    // Doblando y sin mandar su ubicación en ESTE turno: en la lista, con la sede que cubre. Es el
    // caso de quien ya doblaba al instalar la versión que pide marcarlo.
    String deAntes = "Doblaba Antes En El Mapa";
    Persona yaDoblaba = persona(admin, "49330401", deAntes);
    long ausente2 = agente("49330402", "No Vino Cuatro Bis");
    programar(yaDoblaba.id(), Turnos.anterior(e.turno()));
    long puesto2 = puesto(programar(ausente2, e.turno()));
    autorizarDoble(admin, puesto2, yaDoblaba, e.horas());
    comoAntesDeMarcar(puesto2);
    r = mapa(admin);
    assertThat(enElMapa(r, "agentes", deAntes)).isEmpty();
    List<Map<String, Object>> suya = enElMapa(r, "listaSinUbicacion", deAntes);
    assertThat(suya).hasSize(1);
    assertThat(suya.get(0))
        .containsEntry("tipo", "DOBLE_TURNO")
        .containsEntry("sede", SEDE + " · " + deLaSede("s.nombre"))
        .containsEntry("zona", deLaSede("z.codigo"));
    // El titular que no vino tiene su puesto cubierto: no está en la lista.
    assertThat(enElMapa(r, "listaSinUbicacion", "No Vino Cuatro Bis")).isEmpty();

    // Marca y manda su ubicación: en su punto, tal como llegó, y ya no en la lista.
    marcar(seQueda);
    enviarUbicacion(seQueda);
    r = mapa(admin);
    assertThat(enElMapa(r, "listaSinUbicacion", apellidos)).isEmpty();
    assertThat(enElMapa(r, "listaSinUbicacion", "No Vino Cuatro")).isEmpty();
    suya = enElMapa(r, "agentes", apellidos);
    assertThat(suya).hasSize(1);
    assertThat(suya.get(0))
        .containsEntry("tipo", "DOBLE_TURNO")
        .containsEntry("estado", "EN_PUESTO")
        .containsEntry("sede", SEDE + " · " + deLaSede("s.nombre"));
    assertThat((Double) suya.get(0).get("distanciaM")).isBetween(9.0, 11.0);

    // Terminaron sus horas autorizadas, aunque el turno completo siga: ya no sale.
    pasanLasHoras(e);
    r = mapa(admin);
    assertThat(enElMapa(r, "agentes", apellidos)).isEmpty();
    assertThat(enElMapa(r, "listaSinUbicacion", apellidos)).isEmpty();
    assertThat(enElMapa(r, "listaSinUbicacion", deAntes)).isEmpty();
  }

  /**
   * Deja el doble turno autorizado de ese puesto como los guardaba el sistema antes de la migración
   * V42: con su contingencia y el puesto cubierto por quien lo autorizó, sin marca del agente. Va
   * como administrador de la base porque la aplicación ya no lo puede hacer.
   */
  private void comoAntesDeMarcar(long puesto) throws Exception {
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
            ("SET session_replication_role = replica;"
                    + " INSERT INTO contingencia (tipo, relevo_id, sede_id, fecha_operativa, turno,"
                    + " agente_que_cubre_id, solicitud_id, bitacora_id, creado_por)"
                    + " SELECT 'DOBLE_TURNO', relevo_id, sede_id, fecha_operativa, turno, agente_id,"
                    + " id, bitacora_id, resuelto_por FROM solicitud"
                    + " WHERE relevo_id = PUESTO AND estado = 'AUTORIZADA';"
                    + " UPDATE relevo SET estado = 'CUBIERTO_DOBLE_TURNO', validado_en = now(),"
                    + " validado_por = (SELECT resuelto_por FROM solicitud WHERE relevo_id = PUESTO"
                    + " AND estado = 'AUTORIZADA') WHERE id = PUESTO")
                .replace("PUESTO", String.valueOf(puesto)));
    assertThat(r.getExitCode()).as(r.getStderr()).isZero();
  }

  @Test
  @DisplayName(
      "Hallazgos 301 y 303: a pocos minutos de su propio turno siguiente, quien dobla sigue viendo"
          + " el doble turno (hasta el fin del turno, aunque le autorizaron más) sin que la llegada"
          + " pendiente del siguiente se le pida ahí, y en el Mapa sale una sola vez")
  void conSuTurnoSiguientePorEmpezar() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    String apellidos = "Dobla Y Sigue";
    Persona seQueda = persona(admin, "49320041", apellidos);
    long ausente = agente("49320042", "No Vino Cinco");
    Turnos.TurnoOperativo turno = porTerminarElTurno();
    Instant fin = turnos.fin(turno);
    programar(seQueda.id(), Turnos.anterior(turno));
    long puesto = puesto(programar(ausente, turno));
    autorizarDoble(admin, puesto, seQueda, 12);
    marcar(seQueda);
    // Su propio turno, el siguiente. Si estuviera antes, se le pediría ese y no el doble (D273).
    puesto(programar(seQueda.id(), Turnos.siguiente(turno)));

    Respuesta r = inicio(seQueda);
    assertThat(r.<String>json("$.turno.tipo")).isEqualTo("DOBLE_TURNO");
    assertThat(r.<String>json("$.turno.fin")).isEqualTo(fin.toString());
    assertThat(r.<Object>json("$.turno.llegada")).isNull();
    assertThat(r.<Boolean>json("$.turno.equiposPendientes")).isFalse();

    r = mapa(admin);
    assertThat(
            enElMapa(r, "agentes", apellidos).size()
                + enElMapa(r, "listaSinUbicacion", apellidos).size())
        .isEqualTo(1);
  }

  @Test
  @DisplayName(
      "Hallazgos 301 y 303: quien dobla y entrega el puesto a su relevo terminó: ya no se le sigue,"
          + " la app deja de ver ese turno, no sale en el Mapa y estuvo en servicio hasta que se fue"
          + " (D265)")
  void alEntregarElPuestoTerminaElDobleTurno() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    String apellidos = "Dobla Y Entrega";
    Persona seQueda = persona(admin, "49320061", apellidos);
    long ausente = agente("49320062", "No Vino Siete");
    long relevo = agente("49320063", "Llega A Relevar");
    Turnos.TurnoOperativo turno = porTerminarElTurno();
    programar(seQueda.id(), Turnos.anterior(turno));
    autorizarDoble(admin, puesto(programar(ausente, turno)), seQueda, 12);
    marcar(seQueda);
    // Ya llegó quien lo releva en el turno siguiente.
    jdbc.sql(
            "UPDATE relevo SET estado = 'VALIDADO', validado_en = now() - interval '2 minutes',"
                + " validado_por = (SELECT min(id) FROM usuario WHERE rol_id = 1 AND estado ="
                + " 'ACTIVO'), version = version + 1 WHERE id = :r")
        .param("r", puesto(programar(relevo, Turnos.siguiente(turno))))
        .update();
    assertThat(inicio(seQueda).<String>json("$.turno.tipo")).isEqualTo("DOBLE_TURNO");

    enviarUbicacion(seQueda, 10, Duration.ofSeconds(100));
    enviarUbicacion(seQueda, 300, Duration.ofSeconds(60));
    Respuesta r = enviarUbicacion(seQueda, 310, Duration.ofSeconds(30));
    assertThat(r.<Boolean>json("$.recibido.seguir")).isFalse();
    assertThat(r.<Object>json("$.recibido.finTurno")).isNull();
    assertThat(inicio(seQueda).<Object>json("$.turno")).isNull();
    assertThat(enServicioHasta(seQueda, turno)).isBefore(reloj.instant());
    r = mapa(admin);
    assertThat(enElMapa(r, "agentes", apellidos)).isEmpty();
    assertThat(enElMapa(r, "listaSinUbicacion", apellidos)).isEmpty();
    assertThat(
            contar(
                "SELECT count(*) FROM alerta WHERE agente_id = :a AND fecha_operativa = :f AND"
                    + " turno = :t",
                seQueda.id(),
                turno))
        .isZero();
  }

  @Test
  @DisplayName(
      "En un doble turno valen las alertas «salió de su puesto» y «sin señal», y al terminar las"
          + " horas autorizadas ya no saltan (hallazgo 302)")
  void lasAlertasValenEnElDobleTurno() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Persona seQueda = persona(admin, "49320051", "Dobla Y Sale");
    long ausente = agente("49320052", "No Vino Seis");
    Escena e = enMedioDelTurno();
    programar(seQueda.id(), Turnos.anterior(e.turno()));
    autorizarDoble(admin, puesto(programar(ausente, e.turno())), seQueda, e.horas());
    marcar(seQueda);

    enviarUbicacion(seQueda, 10, Duration.ofSeconds(100));
    enviarUbicacion(seQueda, 300, Duration.ofSeconds(60));
    enviarUbicacion(seQueda, 310, Duration.ofSeconds(30));
    String alertas =
        "SELECT count(*) FROM alerta WHERE agente_id = :a AND fecha_operativa = :f AND turno = :t"
            + " AND tipo = ";
    assertThat(contar(alertas + "'FUERA_GEOCERCA'", seQueda.id(), e.turno())).isEqualTo(1);

    // «Sin señal»: se mira a otra hora y se deshace, para no tocar a los agentes de otras pruebas.
    Instant ahora = reloj.instant();
    assertThat(sinSenal(seQueda, e, ahora.plus(Duration.ofMinutes(15)))).isEqualTo(1);
    assertThat(sinSenal(seQueda, e, e.fin().plus(Duration.ofMinutes(1)))).isZero();

    // Terminaron sus horas y se va a su casa: ninguna ubicación guardada, ninguna alerta nueva.
    pasanLasHoras(e);
    enviarUbicacion(seQueda, 2_000, Duration.ofSeconds(20));
    enviarUbicacion(seQueda, 2_010, Duration.ZERO);
    assertThat(lecturas(seQueda)).isEqualTo(4); // con la que marcó y las tres de arriba
    assertThat(contar(alertas + "'FUERA_GEOCERCA'", seQueda.id(), e.turno())).isEqualTo(1);
  }

  /** Cuántas alertas «sin señal» tendría el agente si el revisor pasara a esa hora. */
  private int sinSenal(Persona p, Escena e, Instant hora) {
    return new TransactionTemplate(transacciones)
        .execute(
            tx -> {
              tx.setRollbackOnly();
              fueraDeZona.revisarSinUbicacion(hora);
              return contar(
                  "SELECT count(*) FROM alerta WHERE agente_id = :a AND fecha_operativa = :f"
                      + " AND turno = :t AND tipo = 'SIN_UBICACION'",
                  p.id(),
                  e.turno());
            });
  }

  @Test
  @DisplayName(
      "Hallazgo 301: un doble turno autorizado por error y anulado en la bitácora ya no cuenta: la"
          + " app no lo ve, no se guarda su ubicación y no sale en el Mapa ni en servicio")
  void elAnuladoNoSeSigue() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    String apellidos = "Dobla Por Error";
    Persona porError = persona(admin, "49320071", apellidos);
    long ausente = agente("49320072", "No Vino Ocho");
    Escena e = enMedioDelTurno();
    programar(porError.id(), Turnos.anterior(e.turno()));
    long puesto = puesto(programar(ausente, e.turno()));
    autorizarDoble(admin, puesto, porError, e.horas());
    marcar(porError);
    assertThat(inicio(porError).<String>json("$.turno.tipo")).isEqualTo("DOBLE_TURNO");
    long registro =
        jdbc.sql("SELECT bitacora_id FROM contingencia WHERE relevo_id = :r")
            .param("r", puesto)
            .query(Long.class)
            .single();
    consola(
        admin,
        "/api/v1/bitacora/" + registro + "/anular",
        "{\"motivo\":\"Se autorizó a la persona equivocada\"}");

    assertThat(inicio(porError).<Object>json("$.turno")).isNull();
    Respuesta r = enviarUbicacion(porError);
    assertThat(r.<Integer>json("$.recibido.aceptadas")).isZero();
    assertThat(r.<Boolean>json("$.recibido.seguir")).isFalse();
    assertThat(lecturas(porError)).isEqualTo(1); // solo con la que marcó, antes de anularlo
    r = mapa(admin);
    assertThat(enElMapa(r, "agentes", apellidos)).isEmpty();
    assertThat(enElMapa(r, "listaSinUbicacion", apellidos)).isEmpty();
  }

  @Test
  @DisplayName(
      "Hallazgo 304: quien dobló pocas horas y ya las terminó puede marcar su siguiente llegada desde"
          + " una hora antes, como todos; mientras dobla, no")
  void trasDoblarPocasHorasMarcaSuSiguienteLlegada() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Persona seQueda = persona(admin, "49320081", "Dobla Y Vuelve");
    long ausente = agente("49320082", "No Vino Nueve");
    Escena e = enMedioDelTurno();
    programar(seQueda.id(), Turnos.anterior(e.turno()));
    autorizarDoble(admin, puesto(programar(ausente, e.turno())), seQueda, e.horas());
    // Sin marcar todavía no lo trabaja (D273).
    assertThat(operacion.trabajaEn(seQueda.id(), e.turno(), reloj.instant())).isFalse();
    marcar(seQueda);
    assertThat(operacion.trabajaEn(seQueda.id(), e.turno(), reloj.instant())).isTrue();
    assertThat(operacion.trabajaEn(seQueda.id(), e.turno(), e.fin().minusSeconds(1))).isTrue();
    assertThat(operacion.trabajaEn(seQueda.id(), e.turno(), e.fin())).isFalse();
    // Un turno programado cuenta hasta su fin, y quien no trabaja ese turno no cuenta.
    assertThat(operacion.trabajaEn(ausente, e.turno(), reloj.instant())).isTrue();
    assertThat(operacion.trabajaEn(ausente, Turnos.siguiente(e.turno()), reloj.instant()))
        .isFalse();
  }

  @Test
  @DisplayName(
      "Las horas se cuentan desde que empezó el turno: si ya pasaron no se puede pedir, y el mensaje"
          + " dice hasta qué hora vale")
  void noSePidenHorasQueYaPasaron() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Persona seQueda = persona(admin, "49320091", "Dobla Tarde");
    long ausente = agente("49320092", "No Vino Diez");
    Escena e = enMedioDelTurno();
    programar(seQueda.id(), Turnos.anterior(e.turno()));
    long puesto = puesto(programar(ausente, e.turno()));
    Respuesta r =
        ejecutar(
            post("/api/v1/relevos/" + puesto + "/doble-turno")
                .cookie(sesion("OPERADOR", null))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"agenteId\":" + seQueda.id() + ",\"horas\":" + (e.horas() - 1) + "}"));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(409);
    assertThat(r.cuerpo()).contains("ya terminaron", "pide más horas");
    String hasta =
        java.time.format.DateTimeFormatter.ofPattern("HH:mm").format(e.fin().atZone(Turnos.LIMA));
    r =
        consola(
            sesion("OPERADOR", null),
            "/api/v1/relevos/" + puesto + "/doble-turno",
            "{\"agenteId\":" + seQueda.id() + ",\"horas\":" + e.horas() + "}");
    assertThat(r.cuerpo()).contains("hasta las " + hasta);
  }

  /** Deja validado un puesto en este momento, como si la persona hubiera marcado su llegada. */
  private void validar(long relevo) {
    jdbc.sql(
            "UPDATE relevo SET estado = 'VALIDADO', validado_por = (SELECT min(id) FROM usuario),"
                + " validado_en = :h, fase_al_validar = 1 WHERE id = :r")
        .param("h", OffsetDateTime.ofInstant(reloj.instant(), ZoneOffset.UTC))
        .param("r", relevo)
        .update();
  }

  @Test
  @DisplayName(
      "Hallazgo 306: terminada una cobertura de pocas horas, ni su llegada registrada ni la que quedó"
          + " pendiente estorban la llegada al turno propio; al turno completo no le cambia nada")
  void laCoberturaTerminadaNoEstorbaElSiguienteIngreso() {
    Escena e = enMedioDelTurno();
    Instant ahora = reloj.instant();
    long cubrio = agente("49320101", "Cubrio Pocas Horas");
    long noFue = agente("49320102", "Cubria Y No Fue");
    long completo = agente("49320103", "Turno Completo");
    long suyo = programar(cubrio, e.turno());
    long pendiente = programar(noFue, e.turno());
    for (long asignacion : List.of(suyo, pendiente)) {
      jdbc.sql("UPDATE asignacion SET fin = :fin WHERE id = :a")
          .param("fin", OffsetDateTime.ofInstant(e.fin(), ZoneOffset.UTC))
          .param("a", asignacion)
          .update();
    }
    validar(puesto(suyo));
    puesto(pendiente);
    validar(puesto(programar(completo, e.turno())));

    assertThat(llegada.puestoConLlegada(cubrio, ahora)).isPresent();
    assertThat(llegada.puestoConLlegada(cubrio, e.fin())).isEmpty();
    assertThat(llegada.llegadaPendiente(noFue, ahora)).isTrue();
    assertThat(llegada.llegadaPendiente(noFue, e.fin())).isFalse();
    assertThat(llegada.puestoConLlegada(completo, e.fin())).isPresent();
    assertThat(operacion.trabajaEn(completo, e.turno(), e.fin())).isTrue();
  }

  @Test
  @DisplayName(
      "Hallazgo 304: la llegada de quien dobló pocas horas y volvió a su turno libera a su compañero;"
          + " mientras dobla, no")
  void suLlegadaLiberaAlCompanero() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Persona doblo = persona(admin, "49320111", "Doblo Y Volvio");
    long ausente = agente("49320112", "No Vino Once");
    long companero = agente("49320113", "Companero De Turno");
    Escena e = enMedioDelTurno();
    programar(doblo.id(), Turnos.anterior(e.turno()));
    autorizarDoble(admin, puesto(programar(ausente, e.turno())), doblo, e.horas());
    marcar(doblo); // antes de tener su turno siguiente: si no, se le pediría ese primero
    validar(puesto(programar(companero, e.turno())));
    validar(puesto(programar(doblo.id(), Turnos.siguiente(e.turno()))));
    short sede =
        jdbc.sql("SELECT id FROM sede WHERE codigo = :s")
            .param("s", SEDE)
            .query(Short.class)
            .single();
    Instant inicio = turnos.inicio(e.turno());
    Instant fin = turnos.fin(e.turno());
    assertThat(alertas.relevoLibre(companero, sede, e.turno(), inicio, fin, reloj.instant()))
        .isEmpty();
    assertThat(alertas.relevoLibre(companero, sede, e.turno(), inicio, fin, e.fin())).isPresent();
  }

  @Test
  @DisplayName(
      "Nadie es su propio relevo: quien cubrió unas horas en una sede y llega otra vez a ella para el"
          + " turno siguiente, con su turno programado en otra sede, no se libera solo")
  void nadieSeRelevaASiMismo() {
    Escena e = enMedioDelTurno();
    long vuelve = agente("49320121", "Vuelve A La Misma Sede");
    long cubrio = programar(vuelve, e.turno());
    jdbc.sql("UPDATE asignacion SET fin = :fin WHERE id = :a")
        .param("fin", OffsetDateTime.ofInstant(e.fin(), ZoneOffset.UTC))
        .param("a", cubrio)
        .update();
    validar(puesto(cubrio));
    long siguiente = programar(vuelve, Turnos.siguiente(e.turno()));
    validar(puesto(siguiente));
    jdbc.sql(
            "UPDATE asignacion SET sede_despacho_id = (SELECT id FROM sede WHERE codigo = 'S19')"
                + " WHERE id = :a")
        .param("a", siguiente)
        .update();
    short sede =
        jdbc.sql("SELECT id FROM sede WHERE codigo = :s")
            .param("s", SEDE)
            .query(Short.class)
            .single();
    assertThat(
            alertas.relevoLibre(
                vuelve, sede, e.turno(), turnos.inicio(e.turno()), turnos.fin(e.turno()), e.fin()))
        .isEmpty();
  }
}
