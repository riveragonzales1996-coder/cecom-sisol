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
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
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
import pe.sisol.cecom.dominio.Geo;
import pe.sisol.cecom.dominio.Turnos;
import pe.sisol.cecom.operacion.ServicioUbicacion;
import pe.sisol.cecom.tareo.TareoRepositorio;

/**
 * Fase F1.3: relevos y contingencias con el sistema completo y un PostgreSQL REAL. Cada prueba usa
 * sus propias sedes y agentes, para no depender del orden en que se ejecutan.
 *
 * <p>Al terminar se descarta el sistema arrancado: la ayuda de pruebas csrf() reemplaza una pieza
 * compartida del filtro de seguridad y eso no debe afectar a las otras clases de prueba.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class RelevosIT extends ConBaseDeDatos {

  static final String CLAVE = "Clave-De-Prueba-77";
  static final AtomicInteger SERIE = new AtomicInteger(500);

  @Autowired MockMvc mvc;
  @Autowired JdbcClient jdbc;
  @Autowired PasswordEncoder codificador;
  @Autowired Turnos turnos;
  @Autowired Clock reloj;
  @Autowired ServicioUbicacion ubicacion;
  @Autowired TareoRepositorio tareo;

  // ---------------------------------------------------------------- personas y sesiones

  /** Crea un usuario de consola (con su clave ya definitiva) y entra con él. */
  Cookie sesion(String rol, String zona) throws Exception {
    String usuario = rol.toLowerCase() + ".r" + SERIE.incrementAndGet();
    jdbc.sql(
            "INSERT INTO usuario (usuario, nombre, rol_id, zona_id, hash_clave, debe_cambiar_clave)"
                + " VALUES (:u, 'Persona de Prueba', (SELECT id FROM rol WHERE codigo = :r),"
                + " (SELECT id FROM zona WHERE codigo = :z), :h, false)")
        .param("u", usuario)
        .param("r", rol)
        .param("z", zona, Types.VARCHAR)
        .param("h", codificador.encode(CLAVE))
        .update();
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
                    .content(json == null ? "{}" : json))
            .andReturn();
    return new Respuesta(
        r.getResponse().getStatus(), r.getResponse().getContentAsString(StandardCharsets.UTF_8));
  }

  Respuesta leer(Cookie c, String ruta) throws Exception {
    MvcResult r = mvc.perform(get(ruta).cookie(c)).andReturn();
    return new Respuesta(
        r.getResponse().getStatus(), r.getResponse().getContentAsString(StandardCharsets.UTF_8));
  }

  // ---------------------------------------------------------------- turno, agentes y puestos

  Turnos.TurnoOperativo turno() {
    return turnos.propuesto(reloj.instant());
  }

  long agente(String sede) {
    String dni = String.valueOf(60_000_000 + SERIE.incrementAndGet());
    return jdbc.sql(
            "INSERT INTO agente (dni, nombres, apellidos, zona_id) VALUES (:d, 'Agente', :a,"
                + " (SELECT zona_id FROM sede WHERE codigo = :s)) RETURNING id")
        .param("d", dni)
        .param("a", "Prueba " + dni)
        .param("s", sede)
        .query(Long.class)
        .single();
  }

  long asignar(long agente, String tipo, String sede, String zona, Turnos.TurnoOperativo t) {
    return jdbc.sql(
            "INSERT INTO asignacion (agente_id, tipo, sede_id, zona_id, fecha_operativa, turno,"
                + " inicio, fin) VALUES (:a, :tipo, (SELECT id FROM sede WHERE codigo = :s),"
                + " (SELECT id FROM zona WHERE codigo = :z), :f, :t, :i, :fin) RETURNING id")
        .param("a", agente)
        .param("tipo", tipo)
        .param("s", sede, Types.VARCHAR)
        .param("z", zona)
        .param("f", t.fechaOperativa())
        .param("t", t.turno().name())
        .param("i", OffsetDateTime.ofInstant(turnos.inicio(t), ZoneOffset.UTC))
        .param("fin", OffsetDateTime.ofInstant(turnos.fin(t), ZoneOffset.UTC))
        .query(Long.class)
        .single();
  }

  String zonaDe(String sede) {
    return jdbc.sql(
            "SELECT z.codigo FROM sede s JOIN zona z ON z.id = s.zona_id WHERE s.codigo = :s")
        .param("s", sede)
        .query(String.class)
        .single();
  }

  /** Un puesto del turno actual: crea el agente titular, su asignación y su relevo. */
  record Puesto(long relevo, long agente) {}

  Puesto puesto(String sede) {
    long a = agente(sede);
    long asig = asignar(a, "TITULAR", sede, zonaDe(sede), turno());
    long rel =
        jdbc.sql(
                "INSERT INTO relevo (asignacion_id, sede_id, fecha_operativa, turno) SELECT id,"
                    + " sede_id, fecha_operativa, turno FROM asignacion WHERE id = :a RETURNING id")
            .param("a", asig)
            .query(Long.class)
            .single();
    return new Puesto(rel, a);
  }

  /** Lectura del celular a esos metros al norte del punto de la sede (por la puerta real). */
  void lectura(long agente, String sede, double metros, double precision) {
    lectura(agente, sede, metros, precision, 5);
  }

  /** Igual, tomada hace esos segundos (un agente real no salta entre sedes en un instante). */
  void lectura(long agente, String sede, double metros, double precision, int segundosAtras) {
    double[] p =
        jdbc.sql("SELECT latitud, longitud FROM sede WHERE codigo = :s")
            .param("s", sede)
            .query(
                (rs, n) ->
                    new double[] {
                      rs.getBigDecimal("latitud").doubleValue(),
                      rs.getBigDecimal("longitud").doubleValue()
                    })
            .single();
    double lat = p[0] + Math.toDegrees(metros / Geo.RADIO_TIERRA_M);
    ubicacion.registrar(
        UUID.randomUUID(),
        agente,
        lat,
        p[1],
        precision,
        80,
        reloj.instant().minusSeconds(segundosAtras),
        "SIMULADOR");
  }

  String estadoRelevo(long relevo) {
    return jdbc.sql("SELECT estado FROM relevo WHERE id = :r")
        .param("r", relevo)
        .query(String.class)
        .single();
  }

  long contar(String sql, long id) {
    return jdbc.sql(sql).param("id", id).query(Long.class).single();
  }

  void envejecer(long solicitud, int minutos) throws Exception {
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
            "SET session_replication_role = replica; UPDATE solicitud SET solicitado_en = now() -"
                + " interval '"
                + minutos
                + " minutes' WHERE id = "
                + solicitud);
    assertThat(r.getExitCode()).as(r.getStderr()).isZero();
  }

  long ultimaSolicitud(long relevo) {
    return jdbc.sql("SELECT max(id) FROM solicitud WHERE relevo_id = :r")
        .param("r", relevo)
        .query(Long.class)
        .single();
  }

  // ---------------------------------------------------------------- pruebas

  @Test
  @DisplayName("Validar dentro de la geocerca: el servidor mide, valida y deja registro")
  void validarDentro() throws Exception {
    Cookie op = sesion("OPERADOR", null);
    Puesto p = puesto("S05");
    lectura(p.agente(), "S05", 20, 8);
    Respuesta r = enviar(op, "/api/v1/relevos/" + p.relevo() + "/validar", null);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(estadoRelevo(p.relevo())).isEqualTo("VALIDADO");
    assertThat(
            jdbc.sql("SELECT distancia_m FROM relevo WHERE id = :r")
                .param("r", p.relevo())
                .query(Double.class)
                .single())
        .isBetween(19.5, 20.5);
    assertThat(
            contar(
                "SELECT count(*) FROM bitacora WHERE accion = 'RELEVO_VALIDADO' AND sede_id ="
                    + " (SELECT sede_id FROM relevo WHERE id = :id)",
                p.relevo()))
        .isPositive();
    // Un puesto validado no se valida dos veces.
    assertThat(enviar(op, "/api/v1/relevos/" + p.relevo() + "/validar", null).estado())
        .isEqualTo(409);
  }

  @Test
  @DisplayName("Fuera de la geocerca: no se valida solo; con excepción y motivo escrito, sí")
  void fueraYExcepcion() throws Exception {
    Cookie op = sesion("OPERADOR", null);
    Puesto p = puesto("S07");
    lectura(p.agente(), "S07", 150, 8);
    Respuesta r = enviar(op, "/api/v1/relevos/" + p.relevo() + "/validar", null);
    assertThat(r.estado()).isEqualTo(409);
    assertThat(r.cuerpo()).contains("excepción");
    assertThat(estadoRelevo(p.relevo())).isEqualTo("PENDIENTE");
    // Motivo demasiado corto: no hay excepción.
    assertThat(
            enviar(op, "/api/v1/relevos/" + p.relevo() + "/excepcion", "{\"motivo\":\"corto\"}")
                .estado())
        .isEqualTo(400);
    r =
        enviar(
            op,
            "/api/v1/relevos/" + p.relevo() + "/excepcion",
            "{\"motivo\":\"Agente en la puerta lateral, confirmado por llamada\"}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(estadoRelevo(p.relevo())).isEqualTo("VALIDADO_CON_EXCEPCION");
    assertThat(
            jdbc.sql("SELECT motivo FROM excepcion_relevo WHERE relevo_id = :r")
                .param("r", p.relevo())
                .query(String.class)
                .single())
        .contains("puerta lateral");
  }

  @Test
  @DisplayName("Sin lectura reciente o con mala precisión: el sistema no valida")
  void sinLecturaConfiable() throws Exception {
    Cookie op = sesion("OPERADOR", null);
    Puesto p = puesto("S08");
    Respuesta r = enviar(op, "/api/v1/relevos/" + p.relevo() + "/validar", null);
    assertThat(r.estado()).isEqualTo(409);
    assertThat(r.cuerpo()).contains("No hay una lectura reciente");
    lectura(p.agente(), "S08", 10, 120);
    r = enviar(op, "/api/v1/relevos/" + p.relevo() + "/validar", null);
    assertThat(r.estado()).isEqualTo(409);
    assertThat(r.cuerpo()).contains("no es confiable");
    assertThat(estadoRelevo(p.relevo())).isEqualTo("PENDIENTE");
  }

  @Test
  @DisplayName(
      "El supervisor ve todas las sedes (D134) pero no valida relevos ni actúa en otra zona; la"
          + " pantalla no ve el tablero")
  void permisosYZona() throws Exception {
    Puesto norte = puesto("S26");
    Cookie sur = sesion("SUPERVISOR", "SUR");
    Respuesta t = leer(sur, "/api/v1/tablero");
    assertThat(t.estado()).isEqualTo(200);
    List<String> zonas = t.json("$.sedes[*].zona");
    assertThat(zonas).contains("SUR", "NORTE", "ESTE", "CENTRO");
    assertThat(enviar(sur, "/api/v1/relevos/" + norte.relevo() + "/validar", null).estado())
        .isEqualTo(403);
    assertThat(leer(sur, "/api/v1/relevos/" + norte.relevo() + "/opciones").estado())
        .isEqualTo(403);
    Cookie tv = sesion("PANTALLA", null);
    assertThat(leer(tv, "/api/v1/tablero").estado()).isEqualTo(403);
    // El operador ve todas las zonas.
    Cookie op = sesion("OPERADOR", null);
    List<String> todas = leer(op, "/api/v1/tablero").json("$.sedes[*].zona");
    assertThat(todas).contains("NORTE", "SUR", "ESTE", "CENTRO");
  }

  /**
   * D273: autorizar un doble turno no cubre el puesto. Falta que el agente lo marque con su celular
   * (eso se prueba en DobleTurnoSeMarcaIT): todavía no hay contingencia ni horas extras.
   */
  void autorizadoSinMarcar(long relevo, long solicitud, long agente) {
    assertThat(estadoRelevo(relevo)).isEqualTo("PENDIENTE");
    assertThat(
            contar(
                "SELECT count(*) FROM solicitud s JOIN bitacora b ON b.id = s.bitacora_id"
                    + " WHERE s.id = :id AND s.estado = 'AUTORIZADA' AND s.llegada_en IS NULL"
                    + " AND b.accion = 'DOBLE_TURNO_AUTORIZADO'",
                solicitud))
        .isEqualTo(1L);
    assertThat(contar("SELECT count(*) FROM contingencia WHERE solicitud_id = :id", solicitud))
        .isZero();
    assertThat(contar("SELECT count(*) FROM hora_extra WHERE agente_id = :id", agente)).isZero();
  }

  @Test
  @DisplayName(
      "Doble turno: lo pide el operador y SOLO lo autoriza el supervisor de la zona; el puesto sigue"
          + " pendiente hasta que el agente lo marque (D273)")
  void dobleTurno() throws Exception {
    Puesto p = puesto("S09");
    long saliente = agente("S09");
    asignar(saliente, "TITULAR", "S09", "NORTE", Turnos.anterior(turno()));
    Cookie op = sesion("OPERADOR", null);
    Cookie norte = sesion("SUPERVISOR", "NORTE");
    Cookie sur = sesion("SUPERVISOR", "SUR");

    List<Integer> salientes =
        leer(op, "/api/v1/relevos/" + p.relevo() + "/opciones").json("$.salientes[*].agenteId");
    assertThat(salientes).contains((int) saliente);
    // Un agente que no salió de esta sede no puede quedarse.
    long otro = agente("S09");
    assertThat(
            enviar(
                    op,
                    "/api/v1/relevos/" + p.relevo() + "/doble-turno",
                    "{\"agenteId\":" + otro + ",\"horas\":12}")
                .estado())
        .isEqualTo(409);
    Respuesta r =
        enviar(
            op,
            "/api/v1/relevos/" + p.relevo() + "/doble-turno",
            "{\"agenteId\":" + saliente + ",\"horas\":12}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(
            enviar(
                    op,
                    "/api/v1/relevos/" + p.relevo() + "/doble-turno",
                    "{\"agenteId\":" + saliente + ",\"horas\":12}")
                .estado())
        .isEqualTo(409);
    long sol = ultimaSolicitud(p.relevo());
    // Pedirlo NO cubre el puesto.
    assertThat(estadoRelevo(p.relevo())).isEqualTo("PENDIENTE");
    // Ni el operador ni el supervisor de otra zona (sin urgencia) pueden autorizar.
    assertThat(enviar(op, "/api/v1/solicitudes/" + sol + "/autorizar", null).estado())
        .isEqualTo(403);
    Respuesta antes =
        enviar(
            sur,
            "/api/v1/solicitudes/" + sol + "/autorizar",
            "{\"motivo\":\"El supervisor Norte no contesta\"}");
    assertThat(antes.estado()).isEqualTo(409);
    assertThat(antes.cuerpo()).contains("Aún no puedes");

    r = enviar(norte, "/api/v1/solicitudes/" + sol + "/autorizar", null);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(r.cuerpo()).contains("sigue PENDIENTE", "Reportar mi llegada");
    autorizadoSinMarcar(p.relevo(), sol, saliente);
    // Ya resuelta: no se decide otra vez.
    assertThat(enviar(norte, "/api/v1/solicitudes/" + sol + "/rechazar", null).estado())
        .isEqualTo(409);
  }

  @Test
  @DisplayName(
      "D217: el supervisor de noche, con las cuatro zonas, autoriza en cualquiera; el de una sola"
          + " zona, no")
  void supervisorConVariasZonas() throws Exception {
    Puesto p = puesto("S12"); // zona Sur
    long saliente = agente("S12");
    asignar(saliente, "TITULAR", "S12", "SUR", Turnos.anterior(turno()));
    Cookie op = sesion("OPERADOR", null);
    Cookie soloNorte = sesion("SUPERVISOR", "NORTE");
    Cookie noche = sesion("SUPERVISOR", "NORTE");
    long idNoche =
        jdbc.sql(
                "SELECT max(u.id) FROM usuario u JOIN rol r ON r.id = u.rol_id"
                    + " WHERE r.codigo = 'SUPERVISOR'")
            .query(Long.class)
            .single();
    jdbc.sql(
            "INSERT INTO usuario_zona (usuario_id, zona_id)"
                + " SELECT :u, id FROM zona WHERE codigo <> 'NORTE'")
        .param("u", idNoche)
        .update();
    // La base no acepta repetir la zona principal ni zonas para quien no es supervisor.
    assertThatThrownBy(
            () ->
                jdbc.sql(
                        "INSERT INTO usuario_zona (usuario_id, zona_id)"
                            + " SELECT :u, id FROM zona WHERE codigo = 'NORTE'")
                    .param("u", idNoche)
                    .update())
        .hasMessageContaining("ZONA_INVALIDA");
    // Hallazgo 172: la consola sabe todas sus zonas (para mostrarle sus botones en cada una).
    Respuesta yo = leer(noche, "/api/v1/sesion/yo");
    assertThat(yo.estado()).as(yo.cuerpo()).isEqualTo(200);
    List<String> zonas = yo.json("$.zonas");
    assertThat(zonas).containsExactlyInAnyOrder("NORTE", "SUR", "ESTE", "CENTRO");
    List<String> unaSola = leer(soloNorte, "/api/v1/sesion/yo").json("$.zonas");
    assertThat(unaSola).containsExactly("NORTE");
    Respuesta r =
        enviar(
            op,
            "/api/v1/relevos/" + p.relevo() + "/doble-turno",
            "{\"agenteId\":" + saliente + ",\"horas\":12}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    long sol = ultimaSolicitud(p.relevo());
    // El de una sola zona (Norte) no la decide sin urgencia.
    assertThat(enviar(soloNorte, "/api/v1/solicitudes/" + sol + "/autorizar", null).estado())
        .isNotEqualTo(200);
    r = enviar(noche, "/api/v1/solicitudes/" + sol + "/autorizar", null);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    autorizadoSinMarcar(p.relevo(), sol, saliente);
  }

  @Test
  @DisplayName("Doble turno rechazado: el puesto sigue pendiente y queda en la bitácora")
  void dobleTurnoRechazado() throws Exception {
    Puesto p = puesto("S13");
    long saliente = agente("S13");
    asignar(saliente, "TITULAR", "S13", "NORTE", Turnos.anterior(turno()));
    Cookie op = sesion("OPERADOR", null);
    Cookie norte = sesion("SUPERVISOR", "NORTE");
    assertThat(
            enviar(
                    op,
                    "/api/v1/relevos/" + p.relevo() + "/doble-turno",
                    "{\"agenteId\":" + saliente + ",\"horas\":12}")
                .estado())
        .isEqualTo(200);
    long sol = ultimaSolicitud(p.relevo());
    Respuesta r =
        enviar(
            norte,
            "/api/v1/solicitudes/" + sol + "/rechazar",
            "{\"motivo\":\"El titular avisó que llega en cinco minutos\"}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(estadoRelevo(p.relevo())).isEqualTo("PENDIENTE");
    assertThat(contar("SELECT count(*) FROM hora_extra WHERE agente_id = :id", saliente)).isZero();
    assertThat(
            contar(
                "SELECT count(*) FROM bitacora WHERE accion = 'DOBLE_TURNO_RECHAZADO' AND"
                    + " detalle->>'solicitud' = CAST(:id AS text)",
                sol))
        .isEqualTo(1L);
  }

  @Test
  @DisplayName(
      "Urgencia: sin respuesta en 10 minutos, autoriza un supervisor de otra zona, con motivo")
  void autorizacionUrgente() throws Exception {
    Puesto p = puesto("S07");
    long saliente = agente("S07");
    asignar(saliente, "TITULAR", "S07", "NORTE", Turnos.anterior(turno()));
    Cookie op = sesion("OPERADOR", null);
    Cookie sur = sesion("SUPERVISOR", "SUR");
    assertThat(
            enviar(
                    op,
                    "/api/v1/relevos/" + p.relevo() + "/doble-turno",
                    "{\"agenteId\":" + saliente + ",\"horas\":12}")
                .estado())
        .isEqualTo(200);
    long sol = ultimaSolicitud(p.relevo());
    envejecer(sol, 15);
    // El supervisor Sur ve SOLO esa solicitud entre las urgentes (no el resto de la zona Norte).
    List<Integer> urgentes = leer(sur, "/api/v1/solicitudes").json("$.urgentes[*].solicitud.id");
    assertThat(urgentes).contains((int) sol);
    // Sin motivo, no.
    assertThat(enviar(sur, "/api/v1/solicitudes/" + sol + "/autorizar", null).estado())
        .isEqualTo(400);
    // Urgencia no sirve para rechazar.
    assertThat(enviar(sur, "/api/v1/solicitudes/" + sol + "/rechazar", null).estado())
        .isEqualTo(403);
    Respuesta r =
        enviar(
            sur,
            "/api/v1/solicitudes/" + sol + "/autorizar",
            "{\"motivo\":\"El supervisor Norte no contesta el teléfono\"}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(
            jdbc.sql("SELECT urgente FROM solicitud WHERE id = :s")
                .param("s", sol)
                .query(Boolean.class)
                .single())
        .isTrue();
    autorizadoSinMarcar(p.relevo(), sol, saliente);
  }

  @Test
  @DisplayName(
      "Cambio de sede: lo pide el supervisor, lo autoriza el supervisor de la zona (D84) y el servidor confirma la llegada")
  void cambioDeSede() throws Exception {
    esperarSiSeAbreLaVentana(turnos, reloj);
    Puesto destino = puesto("S19");
    // S18 y S19 están a unos 230 m: el agente camina de una a otra en un minuto.
    Puesto o1 = puesto("S18");
    Puesto o2 = puesto("S18");
    Cookie op = sesion("OPERADOR", null);
    Cookie norte = sesion("SUPERVISOR", "NORTE");
    Cookie sur = sesion("SUPERVISOR", "SUR");
    lectura(o1.agente(), "S18", 10, 8, 60);
    lectura(o2.agente(), "S18", 12, 8, 60);
    assertThat(enviar(op, "/api/v1/relevos/" + o1.relevo() + "/validar", null).estado())
        .isEqualTo(200);
    assertThat(enviar(op, "/api/v1/relevos/" + o2.relevo() + "/validar", null).estado())
        .isEqualTo(200);

    List<Integer> candidatos =
        leer(norte, "/api/v1/relevos/" + destino.relevo() + "/opciones").json("$.cambios[*].id");
    assertThat(candidatos).contains((int) o1.relevo());
    // Sin motivo, no.
    assertThat(
            enviar(
                    norte,
                    "/api/v1/relevos/" + destino.relevo() + "/cambio-sede",
                    "{\"relevoOrigenId\":" + o1.relevo() + "}")
                .estado())
        .isEqualTo(400);
    Respuesta r =
        enviar(
            norte,
            "/api/v1/relevos/" + destino.relevo() + "/cambio-sede",
            "{\"relevoOrigenId\":"
                + o1.relevo()
                + ",\"motivo\":\"Titular con descanso médico de último momento\"}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    long sol = ultimaSolicitud(destino.relevo());
    // El operador no autoriza cambios de sede; el supervisor de otra zona solo por urgencia, tras
    // la espera (D69), así que todavía no.
    assertThat(enviar(op, "/api/v1/solicitudes/" + sol + "/autorizar", null).estado())
        .isEqualTo(403);
    r = enviar(sur, "/api/v1/solicitudes/" + sol + "/autorizar", null);
    assertThat(r.estado()).isEqualTo(409);
    assertThat(r.cuerpo()).contains("urgente");
    // El supervisor de la zona sí, aunque él mismo lo haya pedido: queda quién pidió y quién
    // autorizó.
    r = enviar(norte, "/api/v1/solicitudes/" + sol + "/autorizar", null);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(
            contar(
                "SELECT count(*) FROM solicitud WHERE id = :id AND resuelto_por = solicitado_por",
                sol))
        .isEqualTo(1L);
    // Autorizado no es cubierto: falta que llegue.
    assertThat(estadoRelevo(destino.relevo())).isEqualTo("PENDIENTE");
    r = enviar(op, "/api/v1/relevos/" + destino.relevo() + "/llegada", null);
    assertThat(r.estado()).isEqualTo(409);
    assertThat(r.cuerpo()).contains("aún no llega");
    // Su app reporta desde la sede de destino: el servidor confirma la llegada.
    lectura(o1.agente(), "S19", 15, 8);
    r = enviar(op, "/api/v1/relevos/" + destino.relevo() + "/llegada", null);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(estadoRelevo(destino.relevo())).isEqualTo("CUBIERTO_CAMBIO_SEDE");
    assertThat(
            contar(
                "SELECT count(*) FROM solicitud WHERE id = :id AND llegada_en IS NOT NULL AND"
                    + " llegada_distancia_m BETWEEN 14 AND 16",
                sol))
        .isEqualTo(1L);
    // En el tablero, el agente aparece fuera de su sede de origen.
    String destinoNombre =
        jdbc.sql("SELECT nombre FROM sede WHERE codigo = 'S19'").query(String.class).single();
    List<String> enApoyo =
        leer(op, "/api/v1/tablero").json("$.sedes[?(@.codigo=='S18')].puestos[*].enApoyoA");
    assertThat(enApoyo).contains(destinoNombre);

    // Hallazgo 284: el Mapa lo mide contra la sede de destino («en puesto»). La tarjeta de su sede
    // de origen ya no lo mide contra esa sede: antes decía «fuera de rango» del mismo agente.
    String nombre =
        jdbc.sql("SELECT apellidos || ', ' || nombres FROM agente WHERE id = :a")
            .param("a", o1.agente())
            .query(String.class)
            .single();
    List<String> enMapa =
        leer(op, "/api/v1/mapa/agentes").json("$.agentes[?(@.agente == '" + nombre + "')].estado");
    assertThat(enMapa).containsExactly("EN_PUESTO");
    Respuesta tablero = leer(op, "/api/v1/tablero");
    String puestos = "$.sedes[?(@.codigo=='S18')].puestos";
    assertThat(tablero.<List<Object>>json(puestos + "[?(@.relevoId==" + o1.relevo() + ")].gps"))
        .containsExactly((Object) null);
    // A su compañero, que sigue en esa sede, se le mide como siempre.
    assertThat(
            tablero.<List<String>>json(puestos + "[?(@.relevoId==" + o2.relevo() + ")].gps.estado"))
        .containsExactly("EN_PUESTO");
  }

  @Test
  @DisplayName(
      "Pin adicional (D91): el agente valida desde otra puerta de la sede, lejos del punto principal")
  void validarEnPinAdicional() throws Exception {
    Puesto p = puesto("S06");
    Cookie op = sesion("OPERADOR", null);
    Cookie admin = sesion("ADMIN", null);
    assertThat(admin).isNotNull();
    // A 300 m al norte del punto principal (radio 80 m): fuera.
    lectura(p.agente(), "S06", 300, 8, 30);
    Respuesta r = enviar(op, "/api/v1/relevos/" + p.relevo() + "/validar", null);
    assertThat(r.estado()).isEqualTo(409);
    assertThat(r.cuerpo()).contains("geocerca es de 80 m");
    // Se agrega una puerta justo ahí, con un radio de 60 m.
    jdbc.sql(
            "INSERT INTO sede_punto (sede_id, nombre, latitud, longitud, radio_m, motivo, creado_por)"
                + " SELECT s.id, 'Puerta norte', s.latitud + 0.0027, s.longitud, 60, 'Puerta de"
                + " ingreso del personal', (SELECT u.id FROM usuario u WHERE u.rol_id = 1 AND"
                + " u.estado = 'ACTIVO' ORDER BY u.id DESC LIMIT 1) FROM sede s WHERE s.codigo ="
                + " 'S06'")
        .update();
    // El tablero ya lo ve «en puesto» y el relevo se valida contra ese pin.
    List<String> gps =
        leer(op, "/api/v1/tablero").json("$.sedes[?(@.codigo=='S06')].puestos[*].gps.estado");
    assertThat(gps).contains("EN_PUESTO");
    r = enviar(op, "/api/v1/relevos/" + p.relevo() + "/validar", null);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(estadoRelevo(p.relevo())).isEqualTo("VALIDADO");
    assertThat(
            contar("SELECT count(*) FROM relevo WHERE id = :id AND distancia_m < 60", p.relevo()))
        .isEqualTo(1L);
    // La bitácora dice desde qué pin se validó.
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM bitacora WHERE accion = 'RELEVO_VALIDADO' AND"
                        + " CAST(detalle AS text) LIKE '%Puerta norte%'")
                .query(Long.class)
                .single())
        .isEqualTo(1L);
    // Se retira el pin para no afectar a otras pruebas.
    jdbc.sql(
            "UPDATE sede_punto SET activo = false, baja_motivo = 'Fin de la prueba del pin',"
                + " baja_por = creado_por WHERE nombre = 'Puerta norte' AND activo")
        .update();
  }

  @Test
  @DisplayName("Cambio de sede: una sede no puede quedarse sin agentes")
  void origenNoQuedaSolo() throws Exception {
    Puesto destino = puesto("S02");
    Puesto solo = puesto("S03");
    Cookie op = sesion("OPERADOR", null);
    lectura(solo.agente(), "S03", 10, 8);
    assertThat(enviar(op, "/api/v1/relevos/" + solo.relevo() + "/validar", null).estado())
        .isEqualTo(200);
    List<Integer> candidatos =
        leer(op, "/api/v1/relevos/" + destino.relevo() + "/opciones").json("$.cambios[*].id");
    assertThat(candidatos).doesNotContain((int) solo.relevo());
    Respuesta r =
        enviar(
            op,
            "/api/v1/relevos/" + destino.relevo() + "/cambio-sede",
            "{\"relevoOrigenId\":" + solo.relevo() + ",\"motivo\":\"Apoyo por puesto vacío\"}");
    assertThat(r.estado()).isEqualTo(409);
  }

  String estadoAsignacion(long asignacion) {
    return jdbc.sql("SELECT estado FROM asignacion WHERE id = :a")
        .param("a", asignacion)
        .query(String.class)
        .single();
  }

  @Test
  @DisplayName(
      "Retén (D76): solo de la misma zona; cubre el puesto recién cuando el servidor confirma su llegada")
  void reten() throws Exception {
    esperarSiSeAbreLaVentana(turnos, reloj);
    Puesto p = puesto("S01");
    long reten = agente("S01");
    long asigReten = asignar(reten, "RETEN", null, "ESTE", turno());
    long retenSur = agente("S04");
    long asigSur = asignar(retenSur, "RETEN", null, "SUR", turno());
    Cookie op = sesion("OPERADOR", null);
    Cookie este = sesion("SUPERVISOR", "ESTE");
    List<Integer> retenes =
        leer(op, "/api/v1/relevos/" + p.relevo() + "/opciones").json("$.retenes[*].id");
    assertThat(retenes).contains((int) asigReten).doesNotContain((int) asigSur);
    assertThat(
            enviar(
                    op,
                    "/api/v1/relevos/" + p.relevo() + "/reten",
                    "{\"asignacionId\":" + asigSur + "}")
                .estado())
        .isEqualTo(409);
    // El supervisor no despacha retenes.
    assertThat(
            enviar(
                    este,
                    "/api/v1/relevos/" + p.relevo() + "/reten",
                    "{\"asignacionId\":" + asigReten + "}")
                .estado())
        .isEqualTo(403);
    Respuesta r =
        enviar(
            op, "/api/v1/relevos/" + p.relevo() + "/reten", "{\"asignacionId\":" + asigReten + "}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    // Enviado no es cubierto: falta que llegue.
    assertThat(estadoRelevo(p.relevo())).isEqualTo("PENDIENTE");
    assertThat(estadoAsignacion(asigReten)).isEqualTo("DESPACHADO");
    List<String> enCamino =
        leer(op, "/api/v1/tablero").json("$.sedes[?(@.codigo=='S01')].puestos[*].reten.agente");
    assertThat(enCamino).hasSize(1);
    // Mientras va en camino no se envía otro retén ni se pide doble turno.
    assertThat(
            enviar(
                    op,
                    "/api/v1/relevos/" + p.relevo() + "/reten",
                    "{\"asignacionId\":" + asigReten + "}")
                .estado())
        .isEqualTo(409);
    // Sin ubicación de su celular, no hay llegada.
    r = enviar(op, "/api/v1/relevos/" + p.relevo() + "/llegada", null);
    assertThat(r.estado()).isEqualTo(409);
    // Lejos todavía.
    lectura(reten, "S01", 400, 8, 60);
    r = enviar(op, "/api/v1/relevos/" + p.relevo() + "/llegada", null);
    assertThat(r.estado()).isEqualTo(409);
    assertThat(r.cuerpo()).contains("aún no llega");
    // Ya en la sede: el servidor confirma la llegada y el puesto queda cubierto.
    // Hallazgo 300: el titular que no vino está entre los que no mandan su ubicación…
    Respuesta mapa = leer(op, "/api/v1/mapa/agentes");
    int faltan = mapa.<Integer>json("$.sinUbicacion");
    int cubiertos = mapa.<Integer>json("$.puestosCubiertos");
    lectura(reten, "S01", 10, 8);
    r = enviar(op, "/api/v1/relevos/" + p.relevo() + "/llegada", null);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(estadoRelevo(p.relevo())).isEqualTo("CUBIERTO_RETEN");
    // …hasta que otra persona cubre su puesto: ya no hay a quién llamar, y se cuenta aparte.
    mapa = leer(op, "/api/v1/mapa/agentes");
    assertThat(mapa.<Integer>json("$.sinUbicacion")).isEqualTo(faltan - 1);
    assertThat(mapa.<Integer>json("$.puestosCubiertos")).isEqualTo(cubiertos + 1);
    assertThat(
            contar(
                "SELECT count(*) FROM envio_reten WHERE relevo_id = :id AND estado = 'LLEGO' AND"
                    + " llegada_distancia_m BETWEEN 9 AND 11",
                p.relevo()))
        .isEqualTo(1L);
    assertThat(
            contar(
                "SELECT count(*) FROM contingencia WHERE relevo_id = :id AND tipo ="
                    + " 'DESPACHO_RETEN'",
                p.relevo()))
        .isEqualTo(1L);
    assertThat(
            contar(
                "SELECT count(*) FROM bitacora WHERE accion IN ('RETEN_DESPACHADO','RETEN_LLEGADA')"
                    + " AND sede_id = (SELECT sede_id FROM relevo WHERE id = :id)",
                p.relevo()))
        .isGreaterThanOrEqualTo(2L);
  }

  @Test
  @DisplayName(
      "Retén: se cancela con motivo y queda libre; si el titular llega antes, el envío queda sin efecto")
  void retenCanceladoOSinEfecto() throws Exception {
    Puesto p = puesto("S20");
    long reten = agente("S20");
    long asig = asignar(reten, "RETEN", null, zonaDe("S20"), turno());
    Cookie op = sesion("OPERADOR", null);
    assertThat(
            enviar(
                    op,
                    "/api/v1/relevos/" + p.relevo() + "/reten",
                    "{\"asignacionId\":" + asig + "}")
                .estado())
        .isEqualTo(200);
    // Cancelar exige motivo.
    assertThat(
            enviar(op, "/api/v1/relevos/" + p.relevo() + "/reten/cancelar", "{\"motivo\":\"no\"}")
                .estado())
        .isEqualTo(400);
    Respuesta r =
        enviar(
            op,
            "/api/v1/relevos/" + p.relevo() + "/reten/cancelar",
            "{\"motivo\":\"El retén avisa que su moto se malogró\"}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(estadoAsignacion(asig)).isEqualTo("PROGRAMADA");
    assertThat(estadoRelevo(p.relevo())).isEqualTo("PENDIENTE");
    // Se envía de nuevo y esta vez llega primero el titular: el retén queda libre.
    assertThat(
            enviar(
                    op,
                    "/api/v1/relevos/" + p.relevo() + "/reten",
                    "{\"asignacionId\":" + asig + "}")
                .estado())
        .isEqualTo(200);
    lectura(p.agente(), "S20", 12, 8);
    r = enviar(op, "/api/v1/relevos/" + p.relevo() + "/validar", null);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(r.cuerpo()).contains("queda libre");
    assertThat(estadoAsignacion(asig)).isEqualTo("PROGRAMADA");
    assertThat(
            contar(
                "SELECT count(*) FROM envio_reten WHERE relevo_id = :id AND estado IN"
                    + " ('CANCELADO','SIN_EFECTO')",
                p.relevo()))
        .isEqualTo(2L);
  }

  @Test
  @DisplayName(
      "Bitácora: nota, anulación con motivo (el original se conserva); el supervisor ve la de"
          + " todas las sedes (D137) pero no los registros de administración")
  void bitacora() throws Exception {
    Cookie op = sesion("OPERADOR", null);
    Cookie admin = sesion("ADMIN", null);
    Cookie norte = sesion("SUPERVISOR", "NORTE");
    Cookie sur = sesion("SUPERVISOR", "SUR");
    short s05 = jdbc.sql("SELECT id FROM sede WHERE codigo = 'S05'").query(Short.class).single();
    Respuesta r =
        enviar(
            op,
            "/api/v1/bitacora/notas",
            "{\"texto\":\"<script>alert(1)</script> Ronda conforme\",\"sedeId\":" + s05 + "}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    long nota =
        jdbc.sql("SELECT max(id) FROM bitacora WHERE accion = 'NOTA_MANUAL'")
            .query(Long.class)
            .single();
    List<Integer> vistosNorte = leer(norte, "/api/v1/bitacora").json("$[*].id");
    assertThat(vistosNorte).contains((int) nota);
    // El supervisor de otra zona también la ve (D137)...
    List<Integer> vistosSur = leer(sur, "/api/v1/bitacora").json("$[*].id");
    assertThat(vistosSur).contains((int) nota);
    // ...pero no los registros que no son de ninguna sede (usuarios, personal, importaciones).
    r = enviar(op, "/api/v1/bitacora/notas", "{\"texto\":\"Nota general sin sede\"}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    long sinSede =
        jdbc.sql("SELECT max(id) FROM bitacora WHERE accion = 'NOTA_MANUAL' AND sede_id IS NULL")
            .query(Long.class)
            .single();
    List<Integer> otraVez = leer(sur, "/api/v1/bitacora").json("$[*].id");
    assertThat(otraVez).contains((int) nota).doesNotContain((int) sinSede);
    List<Integer> delOperador = leer(op, "/api/v1/bitacora").json("$[*].id");
    assertThat(delOperador).contains((int) nota, (int) sinSede);
    // El supervisor no escribe ni anula.
    assertThat(
            enviar(norte, "/api/v1/bitacora/notas", "{\"texto\":\"Nota del supervisor\"}").estado())
        .isEqualTo(403);
    // Anular es corrección de bitácora: solo el administrador (el operador no tiene el permiso).
    assertThat(
            enviar(
                    op,
                    "/api/v1/bitacora/" + nota + "/anular",
                    "{\"motivo\":\"Nota escrita en la sede equivocada\"}")
                .estado())
        .isEqualTo(403);
    assertThat(
            enviar(admin, "/api/v1/bitacora/" + nota + "/anular", "{\"motivo\":\"corto\"}")
                .estado())
        .isEqualTo(400);
    r =
        enviar(
            admin,
            "/api/v1/bitacora/" + nota + "/anular",
            "{\"motivo\":\"Nota escrita en la sede equivocada\"}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(
            enviar(
                    admin,
                    "/api/v1/bitacora/" + nota + "/anular",
                    "{\"motivo\":\"Segundo intento de anular\"}")
                .estado())
        .isEqualTo(409);
    // El original sigue tal cual.
    assertThat(
            jdbc.sql("SELECT detalle->>'nota' FROM bitacora WHERE id = :n")
                .param("n", nota)
                .query(String.class)
                .single())
        .contains("Ronda conforme");
    Respuesta integra = leer(op, "/api/v1/bitacora/integridad");
    assertThat(integra.<Boolean>json("$.integra")).isTrue();
  }

  @Test
  @DisplayName(
      "Si el titular llega antes que el agente en cambio de sede, ese agente vuelve a su sede")
  void titularLlegaAntesQueElApoyo() throws Exception {
    Puesto destino = puesto("S15");
    Puesto o1 = puesto("S14");
    Puesto o2 = puesto("S14");
    Cookie op = sesion("OPERADOR", null);
    Cookie admin = sesion("ADMIN", null);
    lectura(o1.agente(), "S14", 10, 8);
    lectura(o2.agente(), "S14", 10, 8);
    assertThat(enviar(op, "/api/v1/relevos/" + o1.relevo() + "/validar", null).estado())
        .isEqualTo(200);
    assertThat(enviar(op, "/api/v1/relevos/" + o2.relevo() + "/validar", null).estado())
        .isEqualTo(200);
    Respuesta r =
        enviar(
            op,
            "/api/v1/relevos/" + destino.relevo() + "/cambio-sede",
            "{\"relevoOrigenId\":"
                + o1.relevo()
                + ",\"motivo\":\"Titular no contesta su celular\"}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    long sol = ultimaSolicitud(destino.relevo());
    assertThat(enviar(admin, "/api/v1/solicitudes/" + sol + "/autorizar", null).estado())
        .isEqualTo(200);
    // Con el cambio en camino no se pide otra cobertura para el mismo puesto.
    long saliente = agente("S15");
    asignar(saliente, "TITULAR", "S15", "CENTRO", Turnos.anterior(turno()));
    r =
        enviar(
            op,
            "/api/v1/relevos/" + destino.relevo() + "/doble-turno",
            "{\"agenteId\":" + saliente + ",\"horas\":12}");
    assertThat(r.estado()).isEqualTo(409);
    assertThat(r.cuerpo()).contains("cambio de sede autorizado");
    // Llega el titular: se valida y el agente en camino vuelve a su sede.
    lectura(destino.agente(), "S15", 15, 8);
    r = enviar(op, "/api/v1/relevos/" + destino.relevo() + "/validar", null);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(r.cuerpo()).contains("ya no viene");
    assertThat(estadoRelevo(destino.relevo())).isEqualTo("VALIDADO");
    List<String> enApoyo =
        leer(op, "/api/v1/tablero").json("$.sedes[?(@.codigo=='S14')].puestos[*].enApoyoA");
    assertThat(enApoyo).containsOnlyNulls();
    assertThat(
            contar(
                "SELECT count(*) FROM bitacora WHERE accion = 'CAMBIO_SEDE_SIN_LLEGADA' AND"
                    + " detalle->>'solicitud' = CAST(:id AS text)",
                sol))
        .isEqualTo(2L);
  }

  @Test
  @DisplayName("Fuera de su turno no se guarda la ubicación del agente (Ley 29733)")
  void sinTurnoNoSeRastrea() {
    long libre = agente("S20");
    org.junit.jupiter.api.Assertions.assertThrows(
        pe.sisol.cecom.acceso.ErrorDeNegocio.class, () -> lectura(libre, "S20", 10, 8));
    assertThat(contar("SELECT count(*) FROM lectura_ubicacion WHERE agente_id = :id", libre))
        .isZero();
  }

  @Test
  @DisplayName("Ver distancias en el tablero queda registrado (quién consultó ubicaciones)")
  void accesoAUbicacionRegistrado() throws Exception {
    Cookie op = sesion("OPERADOR", null);
    assertThat(leer(op, "/api/v1/tablero").estado()).isEqualTo(200);
    assertThat(leer(op, "/api/v1/tablero").estado()).isEqualTo(200);
    long usuario =
        jdbc.sql(
                "SELECT max(u.id) FROM usuario u JOIN rol r ON r.id = u.rol_id"
                    + " WHERE r.codigo = 'OPERADOR'")
            .query(Long.class)
            .single();
    // Una sola anotación aunque la pantalla se actualice varias veces.
    assertThat(
            contar(
                "SELECT count(*) FROM acceso_ubicacion_log WHERE usuario_id = :id"
                    + " AND recurso = 'TABLERO_TELEMETRIA'",
                usuario))
        .isEqualTo(1L);
  }

  @Test
  @DisplayName(
      "D226: cambio de sede por fuerza mayor con el turno empezado: solo el administrador; vuelve a"
          + " marcar llegada; el tareo usa la llegada original")
  void cambioPorFuerzaMayor() throws Exception {
    esperarSiSeAbreLaVentana(turnos, reloj);
    // S18 y S19 están a unos 230 m: el agente camina de una a otra en un minuto.
    Puesto p = puesto("S18");
    Cookie op = sesion("OPERADOR", null);
    Cookie sup = sesion("SUPERVISOR", "NORTE");
    Cookie admin = sesion("ADMIN", null);
    lectura(p.agente(), "S18", 10, 8, 60);
    assertThat(enviar(op, "/api/v1/relevos/" + p.relevo() + "/validar", null).estado())
        .isEqualTo(200);
    java.time.Instant llegada =
        jdbc.sql("SELECT validado_en FROM relevo WHERE id = :r")
            .param("r", p.relevo())
            .query(OffsetDateTime.class)
            .single()
            .toInstant();
    short s19 = jdbc.sql("SELECT id FROM sede WHERE codigo = 'S19'").query(Short.class).single();
    String cuerpo = "{\"sedeId\":" + s19 + ",\"motivo\":\"Inundación en la sede de origen\"}";

    // Ni el operador ni el supervisor pueden; sin motivo tampoco.
    assertThat(enviar(op, "/api/v1/relevos/" + p.relevo() + "/fuerza-mayor", cuerpo).estado())
        .isEqualTo(403);
    assertThat(enviar(sup, "/api/v1/relevos/" + p.relevo() + "/fuerza-mayor", cuerpo).estado())
        .isEqualTo(403);
    assertThat(
            enviar(
                    admin,
                    "/api/v1/relevos/" + p.relevo() + "/fuerza-mayor",
                    "{\"sedeId\":" + s19 + ",\"motivo\":\"corto\"}")
                .estado())
        .isEqualTo(400);

    // La base no deja deshacer una validación ni cambiar la sede sin la constancia.
    assertThatThrownBy(
            () ->
                jdbc.sql(
                        "UPDATE relevo SET estado = 'PENDIENTE', validado_por = NULL,"
                            + " validado_en = NULL WHERE id = :r")
                    .param("r", p.relevo())
                    .update())
        .hasMessageContaining("RELEVO_NO_RETROCEDE");

    Respuesta r = enviar(admin, "/api/v1/relevos/" + p.relevo() + "/fuerza-mayor", cuerpo);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(estadoRelevo(p.relevo())).isEqualTo("PENDIENTE");
    assertThat(
            contar(
                "SELECT count(*) FROM relevo r JOIN asignacion a ON a.id = r.asignacion_id"
                    + " WHERE r.id = :id AND r.sede_id = a.sede_id AND r.validado_en IS NULL"
                    + " AND a.sede_id = (SELECT id FROM sede WHERE codigo = 'S19')",
                p.relevo()))
        .isEqualTo(1);
    assertThat(
            contar(
                "SELECT count(*) FROM cambio_fuerza_mayor WHERE relevo_id = :id"
                    + " AND estado_antes = 'VALIDADO' AND validado_en_antes IS NOT NULL",
                p.relevo()))
        .isEqualTo(1);
    assertThat(
            contar(
                "SELECT count(*) FROM bitacora WHERE accion = 'CAMBIO_SEDE_FUERZA_MAYOR'"
                    + " AND detalle ->> 'agente' = (SELECT apellidos || ', ' || nombres"
                    + " FROM agente WHERE id = :id)",
                p.agente()))
        .isEqualTo(2);
    // La constancia no se cambia ni se borra.
    assertThatThrownBy(
            () ->
                jdbc.sql("DELETE FROM cambio_fuerza_mayor WHERE relevo_id = :r")
                    .param("r", p.relevo())
                    .update())
        .isNotNull();

    // El tareo cuenta el turno en la sede nueva desde la llegada original, aunque aún no marque.
    TareoRepositorio.Turno tt =
        tareo.turnos(turno().fechaOperativa(), turno().fechaOperativa(), p.agente()).getFirst();
    assertThat(tt.sedeId()).isEqualTo(s19);
    assertThat(tt.relevoEstado()).isEqualTo("VALIDADO");
    assertThat(tt.validadoEn()).isEqualTo(llegada);

    // En la sede nueva marca su llegada otra vez, con la geocerca de esa sede.
    lectura(p.agente(), "S19", 12, 8, 5);
    assertThat(enviar(op, "/api/v1/relevos/" + p.relevo() + "/validar", null).estado())
        .isEqualTo(200);
    assertThat(estadoRelevo(p.relevo())).isEqualTo("VALIDADO");
    assertThat(
            tareo
                .turnos(turno().fechaOperativa(), turno().fechaOperativa(), p.agente())
                .getFirst()
                .validadoEn())
        .isEqualTo(llegada);
    // Ya llegó a S19: un segundo cambio a la misma sede no tiene sentido.
    assertThat(enviar(admin, "/api/v1/relevos/" + p.relevo() + "/fuerza-mayor", cuerpo).estado())
        .isEqualTo(400);
  }
}
