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
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import pe.sisol.cecom.dominio.Geo;
import pe.sisol.cecom.dominio.Turnos;
import pe.sisol.cecom.operacion.ServicioUbicacion;

/**
 * Fase F2.2, segunda parte: con la app, la llegada del retén y la del cambio de sede también se
 * validan solas (D179); el agente registra los equipos que recibe (D51, D70) y la consola ve el
 * estado de cada celular. Sistema completo con un PostgreSQL REAL. Agentes ficticios propios (DNI
 * 4940…).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AppCoberturaIT extends ConBaseDeDatos {

  static final String CLAVE = "Clave-De-Prueba-88";
  static final String CELULAR =
      "{\"modelo\":\"Redmi Note 12\",\"android\":\"13\",\"app\":\"0.2.0\"}";
  static final AtomicInteger SERIE = new AtomicInteger(1700);

  @Autowired MockMvc mvc;
  @Autowired JdbcClient jdbc;
  @Autowired PasswordEncoder codificador;
  @Autowired Turnos turnos;
  @Autowired Clock reloj;
  @Autowired ServicioUbicacion ubicacion;

  // ---------------------------------------------------------------- ayudas

  record Respuesta(int estado, String cuerpo) {
    <T> T json(String ruta) {
      return JsonPath.read(cuerpo, ruta);
    }
  }

  private Respuesta ejecutar(MockHttpServletRequestBuilder pedido) throws Exception {
    MvcResult r = mvc.perform(pedido).andReturn();
    return new Respuesta(
        r.getResponse().getStatus(), r.getResponse().getContentAsString(StandardCharsets.UTF_8));
  }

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
    String ip = "10.24." + (SERIE.incrementAndGet() % 250) + ".1";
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

  Respuesta consola(Cookie c, String ruta, String json) throws Exception {
    return ejecutar(
        post(ruta)
            .cookie(c)
            .with(csrf())
            .contentType(MediaType.APPLICATION_JSON)
            .content(json == null ? "{}" : json));
  }

  Respuesta leer(Cookie c, String ruta) throws Exception {
    return ejecutar(get(ruta).cookie(c));
  }

  Respuesta app(String ruta, String secreto, String json) throws Exception {
    MockHttpServletRequestBuilder p = post(ruta).header("Authorization", "Bearer " + secreto);
    if (json != null) {
      p = p.contentType(MediaType.APPLICATION_JSON).content(json);
    }
    return ejecutar(
        p.with(
            pedido -> {
              pedido.setRemoteAddr("10.24.200.1");
              return pedido;
            }));
  }

  /** Lo que ve la app al abrirse (GET /inicio con el secreto del celular). */
  Respuesta inicio(String secreto) throws Exception {
    return ejecutar(
        get("/api/app/v1/inicio")
            .header("Authorization", "Bearer " + secreto)
            .with(
                pedido -> {
                  pedido.setRemoteAddr("10.24.200.1");
                  return pedido;
                }));
  }

  Turnos.TurnoOperativo turno() {
    return turnos.propuesto(reloj.instant());
  }

  String dniNuevo() {
    return String.valueOf(49_400_000 + SERIE.incrementAndGet());
  }

  long agente(String dni, String sede) {
    return jdbc.sql(
            "INSERT INTO agente (dni, nombres, apellidos, zona_id) VALUES (:d, 'Prueba', :a,"
                + " (SELECT zona_id FROM sede WHERE codigo = :s)) RETURNING id")
        .param("d", dni)
        .param("a", "Cobertura " + dni)
        .param("s", sede)
        .query(Long.class)
        .single();
  }

  long asignar(long agente, String tipo, String sede, String zonaDeSede) {
    Turnos.TurnoOperativo t = turno();
    return jdbc.sql(
            "INSERT INTO asignacion (agente_id, tipo, sede_id, zona_id, fecha_operativa, turno,"
                + " inicio, fin) VALUES (:a, :tipo, (SELECT id FROM sede WHERE codigo = :s),"
                + " (SELECT zona_id FROM sede WHERE codigo = :z), :f, :t, :i, :fin) RETURNING id")
        .param("a", agente)
        .param("tipo", tipo)
        .param("s", sede, Types.VARCHAR)
        .param("z", zonaDeSede)
        .param("f", t.fechaOperativa())
        .param("t", t.turno().name())
        .param("i", OffsetDateTime.ofInstant(turnos.inicio(t), ZoneOffset.UTC))
        .param("fin", OffsetDateTime.ofInstant(turnos.fin(t), ZoneOffset.UTC))
        .query(Long.class)
        .single();
  }

  /** Titular de la sede en el turno de ahora: devuelve su relevo. */
  long puesto(long agente, String sede) {
    long asig = asignar(agente, "TITULAR", sede, sede);
    return jdbc.sql(
            "INSERT INTO relevo (asignacion_id, sede_id, fecha_operativa, turno) SELECT id,"
                + " sede_id, fecha_operativa, turno FROM asignacion WHERE id = :a RETURNING id")
        .param("a", asig)
        .query(Long.class)
        .single();
  }

  /** Activa la app del agente y acepta el aviso. Devuelve el secreto del celular. */
  String celular(Cookie admin, long agenteId, String dni) throws Exception {
    Respuesta c =
        ejecutar(
            post("/api/v1/personal/agentes/" + agenteId + "/app/codigo")
                .cookie(admin)
                .with(csrf()));
    assertThat(c.estado()).as(c.cuerpo()).isEqualTo(200);
    String codigo = c.json("$.codigo");
    Respuesta a =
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
                      pedido.setRemoteAddr("10.24.201.1");
                      return pedido;
                    }));
    assertThat(a.estado()).as(a.cuerpo()).isEqualTo(200);
    String secreto = a.json("$.secreto");
    Respuesta r =
        app("/api/app/v1/consentimiento", secreto, "{\"version\":\"0.1\",\"aceptado\":true}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    return secreto;
  }

  double[] punto(String sede) {
    return jdbc.sql("SELECT latitud, longitud FROM sede WHERE codigo = :s")
        .param("s", sede)
        .query(
            (rs, n) ->
                new double[] {
                  rs.getBigDecimal("latitud").doubleValue(),
                  rs.getBigDecimal("longitud").doubleValue()
                })
        .single();
  }

  /** La app envía una ubicación tomada hace edadMs, a esos metros al norte del punto de la sede. */
  Respuesta enviar(String secreto, String sede, double metros, long edadMs) throws Exception {
    double[] p = punto(sede);
    double lat = p[0] + Math.toDegrees(metros / Geo.RADIO_TIERRA_M);
    Instant tomada = reloj.instant().minusMillis(edadMs);
    String lectura =
        String.format(
            Locale.ROOT,
            "{\"uuid\":\"%s\",\"latitud\":%.6f,\"longitud\":%.6f,\"precision\":8,\"bateria\":70,"
                + "\"horaCelular\":\"%s\",\"edadMs\":%d,\"secuencia\":%d,\"simulada\":false,"
                + "\"proveedor\":\"gps\"}",
            UUID.randomUUID(),
            lat,
            p[1],
            tomada,
            edadMs,
            SERIE.incrementAndGet());
    Respuesta r = app("/api/app/v1/lecturas", secreto, "{\"lecturas\":[" + lectura + "]}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    return r;
  }

  String llegada(String secreto) throws Exception {
    Respuesta r = app("/api/app/v1/llegada", secreto, null);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    return r.json("$.codigo");
  }

  String fila(String sql, long id) {
    return jdbc.sql(sql).param("id", id).query(String.class).single();
  }

  int contar(String sql, long id) {
    return jdbc.sql(sql).param("id", id).query(Integer.class).single();
  }

  // ---------------------------------------------------------------- pruebas

  @Test
  @DisplayName(
      "Retén enviado: su app valida sola su llegada (contingencia y cierre por el sistema) y luego"
          + " registra los equipos; lo no marcado queda como faltante y la base lo ve")
  void retenYEquipos() throws Exception {
    esperarSiSeAbreLaVentana(turnos, reloj);
    Cookie admin = sesion("ADMIN", null);
    Cookie op = sesion("OPERADOR", null);
    String dniTitular = dniNuevo();
    long titular = agente(dniTitular, "S27");
    long relevo = puesto(titular, "S27");
    String dniReten = dniNuevo();
    long reten = agente(dniReten, "S27");
    long asigReten = asignar(reten, "RETEN", null, "S27");
    String secreto = celular(admin, reten, dniReten);

    // En espera, el retén no tiene a dónde ir: no está en camino a ningún puesto, y su app no
    // muestra «Reportar mi llegada» (lo dice el servidor).
    assertThat(llegada(secreto)).isEqualTo("SIN_PUESTO");
    Respuesta i = inicio(secreto);
    assertThat(i.estado()).as(i.cuerpo()).isEqualTo(200);
    assertThat(i.<Object>json("$.turno.llegada")).isNull();
    assertThat(i.<Boolean>json("$.turno.equiposPendientes")).isFalse();
    Respuesta r =
        consola(op, "/api/v1/relevos/" + relevo + "/reten", "{\"asignacionId\":" + asigReten + "}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    // Enviado: ahora tiene un puesto al que llegar.
    assertThat(inicio(secreto).<String>json("$.turno.llegada")).isEqualTo("PENDIENTE");

    // Lejos todavía: no llega.
    r = enviar(secreto, "S27", 400, 60_000);
    assertThat(r.<Object>json("$.llegada")).isNull();
    assertThat(llegada(secreto)).isEqualTo("FUERA");
    // Ya en la sede: el mismo envío valida su llegada.
    r = enviar(secreto, "S27", 10, 5_000);
    assertThat(r.<String>json("$.llegada.codigo")).isEqualTo("DENTRO");
    assertThat(r.<String>json("$.llegada.mensaje")).contains("Cubres el puesto de");
    assertThat(
            fila(
                "SELECT r.estado || '/' || (r.validado_por IS NULL) || '/' || r.validado_por_sistema"
                    + " || '/' || e.estado || '/' || e.cerrado_por_sistema || '/'"
                    + " || c.creado_por_sistema FROM relevo r"
                    + " JOIN envio_reten e ON e.relevo_id = r.id"
                    + " JOIN contingencia c ON c.relevo_id = r.id WHERE r.id = :id",
                relevo))
        .isEqualTo("CUBIERTO_RETEN/true/true/LLEGO/true/true");
    assertThat(
            contar(
                "SELECT count(*) FROM bitacora WHERE accion = 'RETEN_LLEGADA_APP'"
                    + " AND origen = 'SISTEMA' AND sede_id = (SELECT sede_id FROM relevo"
                    + " WHERE id = :id)",
                relevo))
        .isEqualTo(1);
    assertThat(llegada(secreto)).isEqualTo("YA_VALIDADO");
    // Ya llegó: la app esconde «Reportar mi llegada» y ofrece el relevo de equipos.
    i = inicio(secreto);
    assertThat(i.<String>json("$.turno.llegada")).isEqualTo("REGISTRADA");
    assertThat(i.<Boolean>json("$.turno.equiposPendientes")).isTrue();

    // Relevo de equipos: datos inválidos se rechazan.
    String hora = reloj.instant().toString();
    assertThat(
            app(
                    "/api/app/v1/equipos",
                    secreto,
                    "{\"uuid\":\""
                        + UUID.randomUUID()
                        + "\",\"recibidos\":[\"TELEVISOR\"],"
                        + "\"arma\":false,\"horaCelular\":\""
                        + hora
                        + "\"}")
                .estado())
        .isEqualTo(400);
    assertThat(
            app(
                    "/api/app/v1/equipos",
                    secreto,
                    "{\"uuid\":\""
                        + UUID.randomUUID()
                        + "\",\"recibidos\":[\"RADIO\"],"
                        + "\"arma\":false,\"armaRecibidos\":[\"FUNDA\"],\"horaCelular\":\""
                        + hora
                        + "\"}")
                .estado())
        .isEqualTo(400);
    // Lo que recibió: lo no marcado es faltante (la base lo calcula), y se avisa a la base.
    String uuid = UUID.randomUUID().toString();
    String cuerpo =
        "{\"uuid\":\""
            + uuid
            + "\",\"recibidos\":[\"RADIO\",\"CELULAR\",\"RADIO\"],"
            + "\"arma\":true,\"armaRecibidos\":[\"MUNICION\"],"
            + "\"comentario\":\"La linterna no funciona\",\"horaCelular\":\""
            + hora
            + "\"}";
    Respuesta eq = app("/api/app/v1/equipos", secreto, cuerpo);
    assertThat(eq.estado()).as(eq.cuerpo()).isEqualTo(200);
    assertThat(eq.<List<String>>json("$.faltantes"))
        .containsExactly("LINTERNA", "CUADERNO", "GARRET", "CORREA", "FUNDA");
    assertThat(eq.<String>json("$.mensaje")).contains("linterna, cuaderno de ocurrencias");
    // El mismo envío repetido no se duplica.
    Respuesta otra = app("/api/app/v1/equipos", secreto, cuerpo);
    assertThat(otra.estado()).isEqualTo(200);
    // Registrado: la app ya no ofrece el relevo de equipos.
    i = inicio(secreto);
    assertThat(i.<String>json("$.turno.llegada")).isEqualTo("REGISTRADA");
    assertThat(i.<Boolean>json("$.turno.equiposPendientes")).isFalse();
    assertThat(contar("SELECT count(*) FROM relevo_equipos WHERE relevo_id = :id", relevo))
        .isEqualTo(1);
    assertThat(
            contar(
                "SELECT count(*) FROM bitacora WHERE accion = 'RELEVO_EQUIPOS'"
                    + " AND detalle ->> 'faltantes' LIKE 'linterna%'"
                    + " AND sede_id = (SELECT sede_id FROM relevo WHERE id = :id)",
                relevo))
        .isEqualTo(1);
    // La base lo ve en el tablero.
    List<String> faltantes =
        leer(op, "/api/v1/tablero")
            .json("$.sedes[*].puestos[?(@.relevoId == " + relevo + ")]" + ".equipos.faltantes");
    assertThat(faltantes)
        .containsExactly("linterna, cuaderno de ocurrencias, Garret, correa, funda");
  }

  @Test
  @DisplayName(
      "Cambio de sede: la app valida sola la llegada del titular a su sede y, ya autorizado el"
          + " cambio, su llegada a la sede de destino")
  void cambioDeSede() throws Exception {
    esperarSiSeAbreLaVentana(turnos, reloj);
    Cookie admin = sesion("ADMIN", null);
    Cookie norte = sesion("SUPERVISOR", "NORTE");
    String dniMovil = dniNuevo();
    long movil = agente(dniMovil, "S18");
    long origen = puesto(movil, "S18");
    long companero = agente(dniNuevo(), "S18");
    long relevoCompanero = puesto(companero, "S18");
    long titularDestino = agente(dniNuevo(), "S19");
    long destino = puesto(titularDestino, "S19");
    String secreto = celular(admin, movil, dniMovil);

    // Llega a su sede de origen: su app valida su llegada.
    Respuesta r = enviar(secreto, "S18", 10, 120_000);
    assertThat(r.<String>json("$.llegada.codigo")).isEqualTo("DENTRO");
    assertThat(fila("SELECT estado FROM relevo WHERE id = :id", origen)).isEqualTo("VALIDADO");
    // Su compañero llega con el simulador y lo valida el operador (como hasta ahora).
    double[] p = punto("S18");
    ubicacion.registrar(
        UUID.randomUUID(), companero, p[0], p[1], 8.0, 80, reloj.instant(), "SIMULADOR");
    Cookie op = sesion("OPERADOR", null);
    assertThat(consola(op, "/api/v1/relevos/" + relevoCompanero + "/validar", null).estado())
        .isEqualTo(200);

    // Se adelanta a la sede de destino: esa ubicación todavía se mide contra la de origen.
    enviar(secreto, "S19", 15, 30_000);

    // El supervisor de la zona pide y autoriza el cambio de sede.
    r =
        consola(
            norte,
            "/api/v1/relevos/" + destino + "/cambio-sede",
            "{\"relevoOrigenId\":"
                + origen
                + ",\"motivo\":\"Titular con descanso médico de último momento\"}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    long sol =
        jdbc.sql("SELECT max(id) FROM solicitud WHERE relevo_id = :r")
            .param("r", destino)
            .query(Long.class)
            .single();
    r = consola(norte, "/api/v1/solicitudes/" + sol + "/autorizar", null);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);

    // Hallazgo 297: la base tampoco acepta esa ubicación, pero aquí nadie corrigió una geocerca: el
    // mensaje sigue siendo el de siempre.
    r = app("/api/app/v1/llegada", secreto, null);
    assertThat(r.<String>json("$.codigo")).isEqualTo("LO_DECIDE_EL_OPERADOR");
    assertThat(r.<String>json("$.mensaje"))
        .isEqualTo("No se pudo validar tu llegada en este momento. Avisa al operador.");
    assertThat(fila("SELECT estado FROM relevo WHERE id = :id", destino)).isEqualTo("PENDIENTE");

    // Llega a la sede de destino: el envío mismo valida su llegada y cubre el puesto.
    r = enviar(secreto, "S19", 15, 5_000);
    assertThat(r.<String>json("$.llegada.codigo")).isEqualTo("DENTRO");
    assertThat(
            fila(
                "SELECT r.estado || '/' || (r.validado_por IS NULL) || '/' || r.validado_por_sistema"
                    + " || '/' || (s.llegada_lectura_id = r.lectura_id) FROM relevo r"
                    + " JOIN solicitud s ON s.relevo_id = r.id AND s.tipo = 'CAMBIO_SEDE'"
                    + " WHERE r.id = :id",
                destino))
        .isEqualTo("CUBIERTO_CAMBIO_SEDE/true/true/true");
    assertThat(
            contar(
                "SELECT count(*) FROM bitacora WHERE accion = 'CAMBIO_SEDE_LLEGADA_APP'"
                    + " AND origen = 'SISTEMA' AND sede_id = (SELECT sede_id FROM relevo"
                    + " WHERE id = :id)",
                destino))
        .isEqualTo(1);
    assertThat(llegada(secreto)).isEqualTo("YA_VALIDADO");

    // Los equipos se registran en el puesto que cubre ahora (el de destino).
    Respuesta eq =
        app(
            "/api/app/v1/equipos",
            secreto,
            "{\"uuid\":\""
                + UUID.randomUUID()
                + "\",\"recibidos\":[\"CELULAR\",\"LINTERNA\","
                + "\"RADIO\",\"CUADERNO\",\"GARRET\"],\"arma\":false,\"horaCelular\":\""
                + reloj.instant()
                + "\"}");
    assertThat(eq.estado()).as(eq.cuerpo()).isEqualTo(200);
    assertThat(eq.<List<String>>json("$.faltantes")).isEmpty();
    assertThat(contar("SELECT count(*) FROM relevo_equipos WHERE relevo_id = :id", destino))
        .isEqualTo(1);
  }

  @Test
  @DisplayName(
      "Estado del celular: la app lo informa (aunque no tenga ubicaciones) y la consola lo muestra"
          + " resaltado si puede cortar el envío; sin llegada no hay relevo de equipos")
  void estadoDelCelular() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    String dni = dniNuevo();
    long id = agente(dni, "S25");
    long relevo = puesto(id, "S25");
    String secreto = celular(admin, id, dni);

    Respuesta r =
        app(
            "/api/app/v1/lecturas",
            secreto,
            "{\"lecturas\":[],\"celular\":{\"gpsActivo\":false,\"permiso\":\"APROXIMADA\","
                + "\"ahorroBateria\":true,\"version\":\"0.2.0\"}}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(r.<Integer>json("$.recibido.aceptadas")).isZero();

    Respuesta personal = leer(admin, "/api/v1/personal/app");
    List<String> estado = personal.json("$[?(@.agenteId == " + id + ")].estadoCelular");
    assertThat(estado.get(0)).contains("GPS APAGADO").contains("APROXIMADA").contains("ACTIVO");
    List<Boolean> problema = personal.json("$[?(@.agenteId == " + id + ")].celularConProblema");
    assertThat(problema).containsExactly(true);
    List<String> enTablero =
        leer(admin, "/api/v1/tablero")
            .json("$.sedes[*].puestos[?(@.relevoId == " + relevo + ")]" + ".celular");
    assertThat(enTablero.get(0)).contains("GPS APAGADO").contains("app 0.2.0");

    // Un permiso desconocido no se guarda; lo demás sí.
    r =
        app(
            "/api/app/v1/lecturas",
            secreto,
            "{\"celular\":{\"gpsActivo\":true,\"permiso\":\"TOTAL\",\"ahorroBateria\":false}}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(
            fila(
                "SELECT gps_activo || '/' || permiso_ubicacion || '/' || ahorro_bateria"
                    + " FROM app_dispositivo WHERE agente_id = :id AND revocado_en IS NULL",
                id))
        .isEqualTo("true/APROXIMADA/false");

    // Sin su llegada validada no registra equipos.
    Respuesta eq =
        app(
            "/api/app/v1/equipos",
            secreto,
            "{\"uuid\":\""
                + UUID.randomUUID()
                + "\",\"recibidos\":[\"RADIO\"],\"arma\":false,"
                + "\"horaCelular\":\""
                + reloj.instant()
                + "\"}");
    assertThat(eq.estado()).isEqualTo(409);
    assertThat(eq.<String>json("$.codigo")).isEqualTo("SIN_LLEGADA");
  }
}
