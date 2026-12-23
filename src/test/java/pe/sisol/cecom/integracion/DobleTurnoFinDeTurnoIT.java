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
import pe.sisol.cecom.configuracion.ServicioHorarios;
import pe.sisol.cecom.dominio.Geo;
import pe.sisol.cecom.dominio.Turnos;

/**
 * Hallazgo U2 (segunda revisión): quien se queda en un doble turno autorizado no tiene asignación
 * en ese segundo turno, y aun así su celular tiene que saber a qué hora termina: sin esa hora no
 * dejaría de tomar ubicaciones si se queda sin señal al terminar (regla 8). Sistema completo con un
 * PostgreSQL REAL. Agentes ficticios propios (DNI 4932…).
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
    double[] sede =
        jdbc.sql("SELECT latitud, longitud FROM sede WHERE codigo = :s")
            .param("s", SEDE)
            .query((rs, n) -> new double[] {rs.getDouble(1), rs.getDouble(2)})
            .single();
    String lectura =
        String.format(
            Locale.ROOT,
            "{\"uuid\":\"%s\",\"latitud\":%.6f,\"longitud\":%.6f,\"precision\":8.0,\"bateria\":77,"
                + "\"horaCelular\":\"%s\",\"edadMs\":0,\"secuencia\":%d,\"simulada\":false,"
                + "\"proveedor\":\"gps\"}",
            UUID.randomUUID(),
            sede[0] + Math.toDegrees(10 / Geo.RADIO_TIERRA_M),
            sede[1],
            reloj.instant(),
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
        .isEqualTo(1);
  }
}
