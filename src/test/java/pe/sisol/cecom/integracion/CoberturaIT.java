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
import java.util.List;
import java.util.Locale;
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
import pe.sisol.cecom.dominio.Turnos;
import pe.sisol.cecom.operacion.ServicioUbicacion;

/**
 * Fase F1.6 (segunda parte): cubrir un puesto sin asignar, con el sistema completo y un PostgreSQL
 * REAL. El operador pide, el supervisor de la zona (o el administrador) autoriza, y el día entra al
 * tareo del agente (D113).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CoberturaIT extends ConBaseDeDatos {

  static final String CLAVE = "Clave-De-Prueba-88";
  static final AtomicInteger SERIE = new AtomicInteger(500);

  @Autowired MockMvc mvc;
  @Autowired JdbcClient jdbc;
  @Autowired PasswordEncoder codificador;
  @Autowired ServicioUbicacion ubicacion;
  @Autowired Clock reloj;
  @Autowired Turnos turnos;

  String ultimoUsuario;

  Cookie sesion(String rol, String zona) throws Exception {
    String usuario = rol.toLowerCase(Locale.ROOT) + ".c" + SERIE.incrementAndGet();
    jdbc.sql(
            "INSERT INTO usuario (usuario, nombre, rol_id, zona_id, hash_clave, debe_cambiar_clave)"
                + " VALUES (:u, 'Persona de Prueba', (SELECT id FROM rol WHERE codigo = :r),"
                + " (SELECT id FROM zona WHERE codigo = :z), :h, false)")
        .param("u", usuario)
        .param("r", rol)
        .param("z", zona, Types.VARCHAR)
        .param("h", codificador.encode(CLAVE))
        .update();
    ultimoUsuario = usuario;
    String ip = "10.7." + (SERIE.incrementAndGet() % 250) + "." + (SERIE.incrementAndGet() % 250);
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

  long idDe(String usuario) {
    return jdbc.sql("SELECT id FROM usuario WHERE usuario = :u")
        .param("u", usuario)
        .query(Long.class)
        .single();
  }

  /** Cambia cuántos agentes pide la sede en cada turno, por la pantalla de personal. */
  void dotacion(Cookie admin, short sede, int cuantos) throws Exception {
    int v =
        jdbc.sql("SELECT version FROM sede WHERE id = :s")
            .param("s", sede)
            .query(Integer.class)
            .single();
    Respuesta r =
        enviar(
            admin,
            "/api/v1/personal/sedes/" + sede + "/dotacion",
            "{\"diurno\":" + cuantos + ",\"nocturno\":" + cuantos + ",\"version\":" + v + "}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
  }

  long descansero(String dni, String apellidos) {
    return jdbc.sql(
            "INSERT INTO agente (dni, nombres, apellidos, zona_id, tipo) VALUES (:d, 'De Prueba',"
                + " :a, (SELECT id FROM zona WHERE codigo = 'NORTE'), 'DESCANSERO') RETURNING id")
        .param("d", dni)
        .param("a", apellidos)
        .query(Long.class)
        .single();
  }

  void libre(long agente, String fecha, String tipo, long admin) {
    jdbc.sql(
            "INSERT INTO dia_libre (agente_id, fecha, tipo, creado_por)"
                + " VALUES (:a, CAST(:f AS date), :t, :u)")
        .param("a", agente)
        .param("f", fecha)
        .param("t", tipo)
        .param("u", admin)
        .update();
  }

  String estadoDe(long agente) {
    return jdbc.sql("SELECT estado FROM cobertura WHERE agente_id = :a ORDER BY id DESC LIMIT 1")
        .param("a", agente)
        .query(String.class)
        .single();
  }

  long solicitudDe(long agente) {
    return jdbc.sql("SELECT max(id) FROM cobertura WHERE agente_id = :a")
        .param("a", agente)
        .query(Long.class)
        .single();
  }

  String pedido(short sede, long agente, String motivo) {
    return "{\"sedeId\":" + sede + ",\"agenteId\":" + agente + ",\"motivo\":\"" + motivo + "\"}";
  }

  @Test
  @DisplayName("Cobertura: el operador pide, el supervisor de la zona autoriza y entra al tareo")
  void coberturaDeUnPuestoSinAsignar() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    long adminId = idDe(ultimoUsuario);
    Cookie operador = sesion("OPERADOR", null);
    Cookie supNorte = sesion("SUPERVISOR", "NORTE");
    long supNorteId = idDe(ultimoUsuario);
    Cookie supSur = sesion("SUPERVISOR", "SUR");

    // Una sede nueva del Norte que pide 1 agente por turno y no tiene a nadie programado.
    Respuesta r =
        enviar(
            admin,
            "/api/v1/mapa/sedes",
            "{\"nombre\":\"COBERTURA DE PRUEBA\",\"zona\":\"NORTE\",\"direccion\":\"Av. De Prueba"
                + " 456\",\"latitud\":-11.9300,\"longitud\":-77.0500,\"radioM\":80}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    short sede =
        jdbc.sql("SELECT id FROM sede WHERE nombre = 'COBERTURA DE PRUEBA' AND activa")
            .query(Short.class)
            .single();
    dotacion(admin, sede, 1);

    long libreHoy = descansero("49900001", "Cobertura Libre");
    long enDescanso = descansero("49900002", "Cobertura Descanso");
    long dePermiso = descansero("49900003", "Cobertura Permiso");

    // El turno en curso lo dice el servidor.
    Respuesta o = leer(operador, "/api/v1/coberturas/opciones?sedeId=" + sede);
    assertThat(o.estado()).as(o.cuerpo()).isEqualTo(200);
    String fecha = o.json("$.fecha");
    String turno = o.json("$.turno");
    assertThat(o.<Integer>json("$.faltan")).isEqualTo(1);
    libre(enDescanso, fecha, "DESCANSO", adminId);
    libre(dePermiso, fecha, "PERMISO", adminId);

    o = leer(operador, "/api/v1/coberturas/opciones?sedeId=" + sede);
    List<Integer> ids = o.json("$.candidatos[*].id");
    assertThat(ids).contains((int) libreHoy, (int) enDescanso).doesNotContain((int) dePermiso);
    List<String> situacion = o.json("$.candidatos[?(@.id == " + enDescanso + ")].situacion");
    assertThat(situacion).containsExactly("DESCANSO");

    // El supervisor no pide coberturas; el operador sí, con motivo y con un agente disponible.
    assertThat(leer(supNorte, "/api/v1/coberturas/opciones?sedeId=" + sede).estado())
        .isEqualTo(403);
    String motivo = "El titular renunció y aún no hay reemplazo";
    assertThat(enviar(supNorte, "/api/v1/coberturas", pedido(sede, enDescanso, motivo)).estado())
        .isEqualTo(403);
    assertThat(enviar(operador, "/api/v1/coberturas", pedido(sede, enDescanso, "corto")).estado())
        .isEqualTo(400);
    assertThat(enviar(operador, "/api/v1/coberturas", pedido(sede, dePermiso, motivo)).estado())
        .isEqualTo(409);
    r = enviar(operador, "/api/v1/coberturas", pedido(sede, enDescanso, motivo));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    long solicitud = solicitudDe(enDescanso);
    // Falta un solo puesto y ya tiene una solicitud pendiente: no se pide otra.
    assertThat(enviar(operador, "/api/v1/coberturas", pedido(sede, libreHoy, motivo)).estado())
        .isEqualTo(409);
    // Pedir no programa a nadie: el puesto sigue sin asignar.
    assertThat(
            jdbc.sql("SELECT count(*) FROM asignacion WHERE sede_id = :s")
                .param("s", sede)
                .query(Integer.class)
                .single())
        .isZero();

    // Quién decide: ni el operador ni el supervisor de otra zona.
    String ruta = "/api/v1/coberturas/" + solicitud;
    assertThat(enviar(operador, ruta + "/autorizar", "{}").estado()).isEqualTo(403);
    assertThat(enviar(supSur, ruta + "/autorizar", "{}").estado()).isEqualTo(403);
    assertThat(enviar(supSur, ruta + "/rechazar", "{}").estado()).isEqualTo(403);
    List<Integer> delSur = leer(supSur, "/api/v1/coberturas").json("$.solicitudes[*].solicitud.id");
    // La ve (D134: el supervisor mira todas las sedes), pero no la puede decidir.
    assertThat(delSur).contains((int) solicitud);
    List<Boolean> decideSur =
        leer(supSur, "/api/v1/coberturas")
            .json("$.solicitudes[?(@.solicitud.id==" + solicitud + ")].puedoDecidir");
    assertThat(decideSur).containsExactly(false);
    Respuesta b = leer(supNorte, "/api/v1/coberturas");
    assertThat(b.estado()).as(b.cuerpo()).isEqualTo(200);
    String filtro = "$.solicitudes[?(@.solicitud.id == " + solicitud + ")]";
    assertThat(b.<List<Boolean>>json(filtro + ".puedoDecidir")).containsExactly(true);
    assertThat(b.<List<String>>json(filtro + ".solicitud.fecha")).containsExactly(fecha);
    assertThat(b.<List<String>>json(filtro + ".solicitud.estado")).containsExactly("PENDIENTE");

    // El supervisor de la zona autoriza: el agente queda programado y su descanso deja de valer.
    r = enviar(supNorte, ruta + "/autorizar", "{}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(estadoDe(enDescanso)).isEqualTo("AUTORIZADA");
    assertThat(
            jdbc.sql(
                    "SELECT a.turno || '/' || a.creado_por || '/' || (c.asignacion_id = a.id)"
                        + " FROM asignacion a JOIN cobertura c ON c.id = :c"
                        + " WHERE a.agente_id = :a AND a.sede_id = :s AND a.estado <> 'CANCELADA'"
                        + " AND a.fecha_operativa = CAST(:f AS date)")
                .param("c", solicitud)
                .param("a", enDescanso)
                .param("s", sede)
                .param("f", fecha)
                .query(String.class)
                .single())
        .isEqualTo(turno + "/" + supNorteId + "/true");
    assertThat(
            jdbc.sql(
                    "SELECT activo FROM dia_libre WHERE agente_id = :a"
                        + " AND fecha = CAST(:f AS date)")
                .param("a", enDescanso)
                .param("f", fecha)
                .query(Boolean.class)
                .single())
        .isFalse();
    long relevo =
        jdbc.sql(
                "SELECT r.id FROM relevo r JOIN asignacion a ON a.id = r.asignacion_id"
                    + " WHERE a.agente_id = :a AND a.sede_id = :s")
            .param("a", enDescanso)
            .param("s", sede)
            .query(Long.class)
            .single();
    assertThat(
            jdbc.sql(
                    "SELECT string_agg(accion, ',' ORDER BY id) FROM bitacora"
                        + " WHERE sede_id = :s AND accion LIKE 'COBERTURA_%'")
                .param("s", sede)
                .query(String.class)
                .single())
        .isEqualTo("COBERTURA_SOLICITADA,COBERTURA_AUTORIZADA");
    // Ya no falta asignar: no se decide dos veces ni se pide otra.
    assertThat(enviar(supNorte, ruta + "/autorizar", "{}").estado()).isEqualTo(409);
    assertThat(enviar(operador, "/api/v1/coberturas", pedido(sede, libreHoy, motivo)).estado())
        .isEqualTo(409);
    Respuesta t = leer(operador, "/api/v1/tablero");
    assertThat(t.<List<Integer>>json("$.sedes[?(@.id == " + sede + ")].sinAsignar"))
        .containsExactly(0);
    assertThat(t.<List<Integer>>json("$.sedes[?(@.id == " + sede + ")].total")).containsExactly(1);

    // Llega al puesto: su celular reporta desde la puerta de la sede y el operador valida.
    ubicacion.registrar(
        UUID.randomUUID(),
        enDescanso,
        -11.9300,
        -77.0500,
        8,
        80,
        reloj.instant().minusSeconds(5),
        "SIMULADOR");
    r = enviar(operador, "/api/v1/relevos/" + relevo + "/validar", "{}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    Respuesta tareo = leer(admin, "/api/v1/tareo?mes=" + fecha.substring(0, 7));
    assertThat(tareo.estado()).as(tareo.cuerpo()).isEqualTo(200);
    String fila = "$.filas[?(@.id == " + enDescanso + ")]";
    int diaDelMes = Integer.parseInt(fecha.substring(8));
    assertThat(tareo.<List<String>>json(fila + ".dias[" + (diaDelMes - 1) + "].estado"))
        .containsExactly("TRABAJADO");
    assertThat(tareo.<List<Boolean>>json(fila + ".dias[" + (diaDelMes - 1) + "].cobertura"))
        .containsExactly(true);
    assertThat(tareo.<List<String>>json(fila + ".dias[" + (diaDelMes - 1) + "].sede"))
        .containsExactly("S. C. Prueba");
    assertThat(tareo.<List<Integer>>json(fila + ".totales.coberturas")).containsExactly(1);
    assertThat(tareo.<List<Integer>>json(fila + ".totales.descansos")).containsExactly(0);

    // Rechazar y retirar: la sede pasa a pedir 2 y vuelve a faltar un puesto.
    dotacion(admin, sede, 2);
    r = enviar(operador, "/api/v1/coberturas", pedido(sede, libreHoy, motivo));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    ruta = "/api/v1/coberturas/" + solicitudDe(libreHoy);
    assertThat(enviar(admin, ruta + "/retirar", "{}").estado()).isEqualTo(403);
    r = enviar(supNorte, ruta + "/rechazar", "{\"motivo\":\"Ese puesto se cubre mañana\"}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(estadoDe(libreHoy)).isEqualTo("RECHAZADA");
    r = enviar(operador, "/api/v1/coberturas", pedido(sede, libreHoy, motivo));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    ruta = "/api/v1/coberturas/" + solicitudDe(libreHoy);
    r = enviar(operador, ruta + "/retirar", "{}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(estadoDe(libreHoy)).isEqualTo("SIN_EFECTO");

    // Si el puesto deja de faltar antes de decidir, la solicitud queda sin efecto.
    r = enviar(operador, "/api/v1/coberturas", pedido(sede, libreHoy, motivo));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    ruta = "/api/v1/coberturas/" + solicitudDe(libreHoy);
    dotacion(admin, sede, 1);
    r = enviar(admin, ruta + "/autorizar", "{}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(409);
    assertThat(r.cuerpo()).contains("sin efecto");
    assertThat(estadoDe(libreHoy)).isEqualTo("SIN_EFECTO");
    assertThat(
            jdbc.sql("SELECT count(*) FROM asignacion WHERE agente_id = :a")
                .param("a", libreHoy)
                .query(Integer.class)
                .single())
        .isZero();

    // Doble turno (D121): quien sale del turno anterior en otra sede apoya en esta, con horas.
    long saliente = descansero("49900004", "Cobertura Doble");
    boolean diurno = "DIURNO".equals(turno);
    jdbc.sql(
            "INSERT INTO asignacion (agente_id, tipo, sede_id, zona_id, fecha_operativa, turno,"
                + " inicio, fin, creado_por) SELECT :a, 'TITULAR', s.id, s.zona_id,"
                + " CAST(:f AS date) - CAST(:d AS integer), :t,"
                + " CAST(:ini AS timestamptz) - interval '12 hours', CAST(:ini AS timestamptz),"
                + " :u FROM sede s"
                + " WHERE s.codigo = 'S19'")
        .param("a", saliente)
        .param("f", fecha)
        .param("d", diurno ? 1 : 0)
        .param("t", diurno ? "NOCTURNO" : "DIURNO")
        .param("ini", fecha + (diurno ? " 07:00:00-05" : " 19:00:00-05"))
        .param("u", adminId)
        .update();
    jdbc.sql(
            "INSERT INTO relevo (asignacion_id, sede_id, fecha_operativa, turno, estado,"
                + " validado_por, validado_en, fase_al_validar) SELECT a.id, a.sede_id,"
                + " a.fecha_operativa, a.turno, 'VALIDADO', :u, a.inicio, 1"
                + " FROM asignacion a WHERE a.agente_id = :a")
        .param("u", adminId)
        .param("a", saliente)
        .update();
    // Unas horas que todavía no pasaron, a cualquier hora a la que corra la prueba.
    Turnos.TurnoOperativo enCurso = turnos.de(reloj.instant());
    Instant empezo = turnos.inicio(enCurso);
    int horas = (int) Math.min(12, Duration.between(empezo, reloj.instant()).toHours() + 2);
    dotacion(admin, sede, 2);
    o = leer(operador, "/api/v1/coberturas/opciones?sedeId=" + sede);
    List<Integer> dobles = o.json("$.candidatosDoble[*].id");
    assertThat(dobles).contains((int) saliente).doesNotContain((int) libreHoy);
    List<Integer> deDia = o.json("$.candidatos[*].id");
    assertThat(deDia).doesNotContain((int) saliente);
    String doble =
        "{\"sedeId\":" + sede + ",\"agenteId\":%d,\"motivo\":\"" + motivo + "\",\"horas\":%d}";
    assertThat(enviar(operador, "/api/v1/coberturas", doble.formatted(saliente, 13)).estado())
        .isEqualTo(400);
    assertThat(enviar(operador, "/api/v1/coberturas", doble.formatted(libreHoy, 8)).estado())
        .isEqualTo(409);
    r = enviar(operador, "/api/v1/coberturas", doble.formatted(saliente, horas));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    r = enviar(supNorte, "/api/v1/coberturas/" + solicitudDe(saliente) + "/autorizar", "{}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(r.cuerpo()).contains(horas + " h extras");
    long relevoDoble =
        jdbc.sql(
                "SELECT r.id FROM relevo r JOIN asignacion a ON a.id = r.asignacion_id"
                    + " WHERE a.agente_id = :a AND a.sede_id = :s")
            .param("a", saliente)
            .param("s", sede)
            .query(Long.class)
            .single();
    // Hallazgo 306: la asignación termina a las horas autorizadas, no con el turno completo. De ahí
    // salen hasta cuándo se sigue su ubicación, el Mapa, las rondas y las alertas (regla 8).
    Instant finAutorizado = empezo.plus(Duration.ofHours(horas));
    assertThat(
            jdbc.sql(
                    "SELECT a.fin FROM asignacion a JOIN relevo r ON r.asignacion_id = a.id"
                        + " WHERE r.id = :r")
                .param("r", relevoDoble)
                .query((rs, n) -> rs.getTimestamp(1).toInstant())
                .single())
        .isEqualTo(
            finAutorizado.isBefore(turnos.fin(enCurso)) ? finAutorizado : turnos.fin(enCurso));
    // Las horas entran al tareo recién cuando llega al puesto.
    String filaDoble = "$.filas[?(@.id == " + saliente + ")]";
    String celda = ".dias[" + (diaDelMes - 1) + "]";
    tareo = leer(admin, "/api/v1/tareo?mes=" + fecha.substring(0, 7));
    assertThat(tareo.<List<Integer>>json(filaDoble + ".totales.doblesTurnos")).containsExactly(0);
    ubicacion.registrar(
        UUID.randomUUID(),
        saliente,
        -11.9300,
        -77.0500,
        8,
        80,
        reloj.instant().minusSeconds(5),
        "SIMULADOR");
    r = enviar(operador, "/api/v1/relevos/" + relevoDoble + "/validar", "{}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    tareo = leer(admin, "/api/v1/tareo?mes=" + fecha.substring(0, 7));
    assertThat(tareo.<List<Integer>>json(filaDoble + celda + ".horasExtra")).containsExactly(horas);
    assertThat(tareo.<List<String>>json(filaDoble + celda + ".sedeExtra"))
        .containsExactly("S. C. Prueba");
    assertThat(tareo.<List<String>>json(filaDoble + celda + ".estado"))
        .containsExactly(diurno ? "DOBLE_TURNO" : "TRABAJADO");
    assertThat(tareo.<List<Integer>>json(filaDoble + ".totales.doblesTurnos")).containsExactly(1);
  }
}
