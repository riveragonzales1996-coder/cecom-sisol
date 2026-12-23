package pe.sisol.cecom.integracion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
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
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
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

/**
 * Fase F2.2: la app envía la ubicación durante el turno y la llegada del titular se valida sola
 * cuando la lectura es de su celular, confiable, reciente y dentro de la geocerca. Sistema completo
 * con un PostgreSQL REAL. Agentes ficticios propios (DNI 4930…).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AppUbicacionIT extends ConBaseDeDatos {

  static final String CLAVE = "Clave-De-Prueba-88";
  static final String SEDE = "S30";
  static final String CELULAR =
      "{\"modelo\":\"Redmi Note 12\",\"android\":\"13\",\"app\":\"0.2.0\"}";
  static final AtomicInteger SERIE = new AtomicInteger(1500);

  @Autowired MockMvc mvc;
  @Autowired JdbcClient jdbc;
  @Autowired PasswordEncoder codificador;
  @Autowired Turnos turnos;
  @Autowired Clock reloj;
  @Autowired pe.sisol.cecom.fuerazona.ServicioFueraDeZona fueraDeZona;
  @Autowired pe.sisol.cecom.operacion.PreparadorDeTurnos preparador;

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

  Cookie admin() throws Exception {
    return entrar("ADMIN", null, "admin.u" + SERIE.incrementAndGet());
  }

  /** Crea una persona de la consola con ese rol (y zona, si se da) y entra con ella. */
  Cookie entrar(String rol, String zona, String usuario) throws Exception {
    jdbc.sql(
            "INSERT INTO usuario (usuario, nombre, rol_id, zona_id, hash_clave, debe_cambiar_clave)"
                + " VALUES (:u, 'Persona de Prueba', (SELECT id FROM rol WHERE codigo = :r),"
                + " (SELECT id FROM zona WHERE codigo = :z), :h, false)")
        .param("u", usuario)
        .param("r", rol)
        .param("z", zona, Types.VARCHAR)
        .param("h", codificador.encode(CLAVE))
        .update();
    String ip = "10.23." + (SERIE.incrementAndGet() % 250) + ".1";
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
    MockHttpServletRequestBuilder p = post(ruta);
    if (secreto != null) {
      p = p.header("Authorization", "Bearer " + secreto);
    }
    if (json != null) {
      p = p.contentType(MediaType.APPLICATION_JSON).content(json);
    }
    return ejecutar(
        p.with(
            pedido -> {
              pedido.setRemoteAddr("10.23.200.1");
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
                  pedido.setRemoteAddr("10.23.200.1");
                  return pedido;
                }));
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

  /** Lo programa como titular de la sede en ese turno, igual que la consola: sin su puesto. */
  long programar(long agenteId) {
    Turnos.TurnoOperativo t = turnos.propuesto(reloj.instant());
    return jdbc.sql(
            "INSERT INTO asignacion (agente_id, tipo, sede_id, zona_id, fecha_operativa,"
                + " turno, inicio, fin) SELECT :a, 'TITULAR', s.id, s.zona_id, :f, :t, :i,"
                + " :fin FROM sede s WHERE s.codigo = :s RETURNING id")
        .param("a", agenteId)
        .param("s", SEDE)
        .param("f", t.fechaOperativa())
        .param("t", t.turno().name())
        .param("i", OffsetDateTime.ofInstant(turnos.inicio(t), ZoneOffset.UTC))
        .param("fin", OffsetDateTime.ofInstant(turnos.fin(t), ZoneOffset.UTC))
        .query(Long.class)
        .single();
  }

  /** Titular de la sede en el turno de ahora (o el que empieza en 10 minutos): su relevo. */
  long titular(long agenteId) {
    long asig = programar(agenteId);
    return jdbc.sql(
            "INSERT INTO relevo (asignacion_id, sede_id, fecha_operativa, turno) SELECT id,"
                + " sede_id, fecha_operativa, turno FROM asignacion WHERE id = :a RETURNING id")
        .param("a", asig)
        .query(Long.class)
        .single();
  }

  /** Activa la app del agente y, si se pide, acepta el aviso. Devuelve el secreto del celular. */
  String celular(Cookie admin, long agenteId, String dni, boolean aceptarAviso) throws Exception {
    Respuesta c =
        ejecutar(
            post("/api/v1/personal/agentes/" + agenteId + "/app/codigo")
                .cookie(admin)
                .with(csrf()));
    assertThat(c.estado()).as(c.cuerpo()).isEqualTo(200);
    String codigo = c.json("$.codigo");
    Respuesta a =
        app(
            "/api/app/v1/activar",
            null,
            "{\"dni\":\"" + dni + "\",\"codigo\":\"" + codigo + "\",\"celular\":" + CELULAR + "}");
    assertThat(a.estado()).as(a.cuerpo()).isEqualTo(200);
    String secreto = a.json("$.secreto");
    if (aceptarAviso) {
      Respuesta r =
          app("/api/app/v1/consentimiento", secreto, "{\"version\":\"0.1\",\"aceptado\":true}");
      assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    }
    return secreto;
  }

  double[] sede() {
    return jdbc.sql("SELECT latitud, longitud FROM sede WHERE codigo = :s")
        .param("s", SEDE)
        .query(
            (rs, n) ->
                new double[] {
                  rs.getBigDecimal("latitud").doubleValue(),
                  rs.getBigDecimal("longitud").doubleValue()
                })
        .single();
  }

  /**
   * Una lectura como la arma la app: a esos metros al norte del punto de la sede, tomada hace
   * edadMs (null = el celular no pudo medir la edad).
   */
  String lectura(String uuid, double metros, double precision, Long edadMs, boolean simulada) {
    return lectura(uuid, metros, precision, edadMs, simulada, "gps");
  }

  /** Igual, diciendo quién la tomó: «gps» o «network» (Wi-Fi o antenas, D246). */
  String lectura(
      String uuid,
      double metros,
      double precision,
      Long edadMs,
      boolean simulada,
      String proveedor) {
    double[] p = sede();
    double lat = p[0] + Math.toDegrees(metros / Geo.RADIO_TIERRA_M);
    Instant tomada = reloj.instant().minusMillis(edadMs == null ? 150_000 : edadMs);
    return String.format(
        Locale.ROOT,
        "{\"uuid\":\"%s\",\"latitud\":%.6f,\"longitud\":%.6f,\"precision\":%.1f,\"bateria\":77,"
            + "\"horaCelular\":\"%s\",\"edadMs\":%s,\"secuencia\":%d,\"simulada\":%s,"
            + "\"proveedor\":\"%s\"}",
        uuid,
        lat,
        p[1],
        precision,
        tomada,
        edadMs == null ? "null" : edadMs.toString(),
        SERIE.incrementAndGet(),
        simulada,
        proveedor);
  }

  static String envio(String... lecturas) {
    return "{\"lecturas\":[" + String.join(",", lecturas) + "]}";
  }

  Respuesta enviar(String secreto, String... lecturas) throws Exception {
    return app("/api/app/v1/lecturas", secreto, envio(lecturas));
  }

  String llegada(String secreto) throws Exception {
    Respuesta r = app("/api/app/v1/llegada", secreto, null);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    return r.json("$.codigo");
  }

  String estado(long relevo) {
    return jdbc.sql(
            "SELECT estado || '/' || (validado_por IS NULL) || '/' || validado_por_sistema"
                + " FROM relevo WHERE id = :r")
        .param("r", relevo)
        .query(String.class)
        .single();
  }

  int contar(String sql, long id) {
    return jdbc.sql(sql).param("a", id).query(Integer.class).single();
  }

  // ---------------------------------------------------------------- pruebas

  @Test
  @DisplayName(
      "La llegada se valida sola solo con una lectura de su celular, confiable, reciente y dentro"
          + " de la geocerca; si no, la app explica qué pasa y el puesto sigue pendiente")
  void llegada() throws Exception {
    esperarSiSeAbreLaVentana(turnos, reloj);
    Cookie admin = admin();
    long id = agente("49300001", "Llegada Uno");
    long relevo = titular(id);
    String secreto = celular(admin, id, "49300001", false);

    // Regla 8: sin el aviso aceptado no se recibe ninguna ubicación.
    Respuesta sinAviso = enviar(secreto, lectura(UUID.randomUUID().toString(), 5, 8, 1000L, false));
    assertThat(sinAviso.estado()).isEqualTo(409);
    assertThat(sinAviso.<String>json("$.codigo")).isEqualTo("AVISO_PENDIENTE");
    assertThat(app("/api/app/v1/llegada", secreto, null).estado()).isEqualTo(409);
    assertThat(contar("SELECT count(*) FROM lectura_ubicacion WHERE agente_id = :a", id)).isZero();
    Respuesta acepta =
        app("/api/app/v1/consentimiento", secreto, "{\"version\":\"0.1\",\"aceptado\":true}");
    assertThat(acepta.estado()).isEqualTo(200);

    assertThat(llegada(secreto)).isEqualTo("SIN_LECTURA");
    // Todavía no llega: la app muestra «Reportar mi llegada» (lo dice el servidor).
    Respuesta i = inicio(secreto);
    assertThat(i.estado()).as(i.cuerpo()).isEqualTo(200);
    assertThat(i.<String>json("$.turno.llegada")).isEqualTo("PENDIENTE");
    assertThat(i.<Boolean>json("$.turno.equiposPendientes")).isFalse();

    // Una lectura tomada hace 6 minutos ya no sirve (D177: lo decide el operador).
    Respuesta r = enviar(secreto, lectura(UUID.randomUUID().toString(), 6, 8, 360_000L, false));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(r.<Integer>json("$.recibido.aceptadas")).isEqualTo(1);
    assertThat(r.<Boolean>json("$.recibido.seguir")).isTrue();
    assertThat(r.<Integer>json("$.recibido.intervaloSeg")).isEqualTo(120);
    assertThat(r.<String>json("$.recibido.finTurno")).isNotNull();
    assertThat(r.<Object>json("$.llegada")).isNull();
    assertThat(llegada(secreto)).isEqualTo("SIN_LECTURA");

    // Fuera de la geocerca: dice a cuántos metros está.
    String lejos = UUID.randomUUID().toString();
    r = enviar(secreto, lectura(lejos, 200, 8, 240_000L, false));
    assertThat(r.<Object>json("$.llegada")).isNull();
    Respuesta fuera = app("/api/app/v1/llegada", secreto, null);
    assertThat(fuera.<String>json("$.codigo")).isEqualTo("FUERA");
    assertThat(fuera.<String>json("$.mensaje")).contains("del punto").contains("80 m");
    // Hallazgo 213: dice de hace cuánto es la ubicación con la que se midió.
    assertThat(fuera.<String>json("$.mensaje")).contains("(medido con tu ubicación de hace 4 min)");
    assertThat(fuera.<Double>json("$.distanciaM")).isBetween(195.0, 205.0);

    // El mismo envío dos veces no se duplica.
    r = enviar(secreto, lectura(lejos, 200, 8, 240_000L, false));
    assertThat(r.<Integer>json("$.recibido.repetidas")).isEqualTo(1);

    // Ubicación simulada, GPS impreciso y lectura sin edad medida: no se valida.
    enviar(secreto, lectura(UUID.randomUUID().toString(), 10, 8, 200_000L, true));
    assertThat(llegada(secreto)).isEqualTo("UBICACION_SIMULADA");
    enviar(secreto, lectura(UUID.randomUUID().toString(), 10, 80, 180_000L, false));
    assertThat(llegada(secreto)).isEqualTo("GPS_DEBIL");
    assertThat(app("/api/app/v1/llegada", secreto, null).<String>json("$.mensaje"))
        .contains("(medido con tu ubicación de hace 3 min)");
    enviar(secreto, lectura(UUID.randomUUID().toString(), 10, 8, null, false));
    assertThat(llegada(secreto)).isEqualTo("SIN_LECTURA");
    assertThat(estado(relevo)).isEqualTo("PENDIENTE/true/false");

    // Una lectura válida dentro: el envío mismo valida la llegada.
    r = enviar(secreto, lectura(UUID.randomUUID().toString(), 10, 8, 60_000L, false));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(r.<String>json("$.llegada.codigo")).isEqualTo("DENTRO");
    assertThat(estado(relevo)).isEqualTo("VALIDADO/true/true");
    assertThat(
            contar(
                "SELECT count(*) FROM bitacora WHERE accion = 'RELEVO_VALIDADO_APP'"
                    + " AND origen = 'SISTEMA' AND detalle ->> 'agente' = 'Llegada Uno, Prueba'"
                    + " AND sede_id = (SELECT sede_id FROM relevo WHERE id = :a)",
                relevo))
        .isEqualTo(1);
    assertThat(llegada(secreto)).isEqualTo("YA_VALIDADO");
    // Ya llegó: la app esconde «Reportar mi llegada» y ofrece el relevo de equipos.
    i = inicio(secreto);
    assertThat(i.<String>json("$.turno.llegada")).isEqualTo("REGISTRADA");
    assertThat(i.<Boolean>json("$.turno.equiposPendientes")).isTrue();

    // La lectura guarda la hora del servidor (toma) y la que dijo el celular, sin cambiarlas.
    assertThat(
            contar(
                "SELECT count(*) FROM lectura_ubicacion WHERE agente_id = :a AND origen = 'APP'"
                    + " AND dispositivo_id IS NOT NULL AND proveedor = 'gps'"
                    + " AND (hora_toma IS NULL) = (edad_envio_ms IS NULL)",
                id))
        .isEqualTo(6);
  }

  /** Un cambio de la geocerca desde la consola: tiene que quedar guardado. */
  void enConsola(Cookie admin, String ruta, String json) throws Exception {
    Respuesta r =
        ejecutar(
            post(ruta)
                .cookie(admin)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
  }

  @Test
  @DisplayName(
      "Hallazgo 297: si la geocerca se corrigió después de la última ubicación del agente, la"
          + " llegada no se valida con ella y el mensaje le dice que espere y vuelva a tocar; con la"
          + " ubicación siguiente se valida")
  void llegadaRecienCorregidaLaGeocerca() throws Exception {
    esperarSiSeAbreLaVentana(turnos, reloj);
    Cookie admin = admin();
    long sedeId =
        jdbc.sql("SELECT id FROM sede WHERE codigo = :s")
            .param("s", SEDE)
            .query(Long.class)
            .single();
    String ruta = "/api/v1/mapa/sedes/" + sedeId;
    long uno = agente("49300012", "Punto Corregido");
    long relevoUno = titular(uno);
    String secretoUno = celular(admin, uno, "49300012", true);
    long dos = agente("49300013", "Pin Agregado");
    long relevoDos = titular(dos);
    String secretoDos = celular(admin, dos, "49300013", true);

    // El punto de la sede está mal puesto: en la puerta, el sistema los ve a 200 m.
    String enLaPuerta = UUID.randomUUID().toString();
    enviar(secretoUno, lectura(enLaPuerta, 200, 8, 60_000L, false));
    enviar(secretoDos, lectura(UUID.randomUUID().toString(), 400, 8, 60_000L, false));
    assertThat(llegada(secretoUno)).isEqualTo("FUERA");
    assertThat(llegada(secretoDos)).isEqualTo("FUERA");

    // La central corrige el punto y agrega un pin en la otra puerta. Tocan enseguida, sin una
    // ubicación nueva: no se valida con la vieja, pero ahora saben qué hacer.
    double[] p = sede();
    double lat = p[0] + Math.toDegrees(200 / Geo.RADIO_TIERRA_M);
    double latPin = p[0] + Math.toDegrees(400 / Geo.RADIO_TIERRA_M);
    enConsola(
        admin,
        ruta + "/geocerca",
        String.format(
            Locale.ROOT,
            "{\"latitud\":%.6f,\"longitud\":%.6f,\"radioM\":80,\"motivo\":\"Punto verificado en la"
                + " puerta\",\"version\":%d}",
            lat,
            p[1],
            jdbc.sql("SELECT version FROM sede WHERE codigo = :s")
                .param("s", SEDE)
                .query(Integer.class)
                .single()));
    enConsola(
        admin,
        ruta + "/pines",
        String.format(
            Locale.ROOT,
            "{\"nombre\":\"Puerta de prueba 297\",\"latitud\":%.6f,\"longitud\":%.6f,"
                + "\"radioM\":80,\"motivo\":\"El turno ingresa por la otra puerta\"}",
            latPin,
            p[1]));
    for (String secreto : List.of(secretoUno, secretoDos)) {
      Respuesta r = app("/api/app/v1/llegada", secreto, null);
      assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
      assertThat(r.<String>json("$.codigo")).isEqualTo("SIN_LECTURA");
      assertThat(r.<String>json("$.mensaje"))
          .contains("Espera 2 minutos y vuelve a tocar; si sigue igual, avisa al operador");
    }
    // La regla no cambió: el puesto sigue pendiente y la ubicación vieja quedó como estaba.
    assertThat(estado(relevoUno)).isEqualTo("PENDIENTE/true/false");
    assertThat(estado(relevoDos)).isEqualTo("PENDIENTE/true/false");
    assertThat(
            jdbc.sql("SELECT estado FROM lectura_ubicacion WHERE uuid = CAST(:u AS uuid)")
                .param("u", enLaPuerta)
                .query(String.class)
                .single())
        .isEqualTo("EN_TRANSITO");

    // La ubicación siguiente, desde el mismo sitio, ya se mide con el punto corregido.
    Respuesta r = enviar(secretoUno, lectura(UUID.randomUUID().toString(), 0, 8, 1000L, false));
    assertThat(r.<String>json("$.llegada.codigo")).isEqualTo("DENTRO");
    assertThat(estado(relevoUno)).isEqualTo("VALIDADO/true/true");
    r = enviar(secretoDos, lectura(UUID.randomUUID().toString(), 200, 8, 1000L, false));
    assertThat(r.<String>json("$.llegada.codigo")).isEqualTo("DENTRO");
    assertThat(estado(relevoDos)).isEqualTo("VALIDADO/true/true");

    // La sede queda como estaba, para las demás pruebas.
    long pin =
        jdbc.sql("SELECT id FROM sede_punto WHERE sede_id = :s AND activo")
            .param("s", sedeId)
            .query(Long.class)
            .single();
    enConsola(
        admin,
        ruta + "/pines/" + pin + "/eliminar",
        "{\"motivo\":\"Fin de la prueba automática\"}");
    enConsola(
        admin,
        ruta + "/geocerca",
        String.format(
            Locale.ROOT,
            "{\"latitud\":%.6f,\"longitud\":%.6f,\"radioM\":80,\"motivo\":\"Fin de la prueba"
                + " automática\",\"version\":%d}",
            p[0],
            p[1],
            jdbc.sql("SELECT version FROM sede WHERE codigo = :s")
                .param("s", SEDE)
                .query(Integer.class)
                .single()));
  }

  @Test
  @DisplayName(
      "D264: sin que nadie abra la consola, el servidor crea el puesto, la app muestra «Reportar mi"
          + " llegada» y la llegada queda registrada")
  void llegadaSinAbrirLaConsola() throws Exception {
    esperarSiSeAbreLaVentana(turnos, reloj);
    Cookie admin = admin();
    long id = agente("49300011", "Llegada Sin Consola");
    programar(id);
    String secreto = celular(admin, id, "49300011", true);
    String suyos =
        "SELECT count(*) FROM relevo r JOIN asignacion a ON a.id = r.asignacion_id"
            + " WHERE a.agente_id = :a";

    // La falla: está programado, pero sin su puesto la app no le muestra el botón.
    assertThat(contar(suyos, id)).isZero();
    assertThat(inicio(secreto).<Object>json("$.turno.llegada")).isNull();
    assertThat(llegada(secreto)).isEqualTo("SIN_PUESTO");

    // Lo que el servidor hace solo cada medio minuto.
    preparador.revisar();
    assertThat(contar(suyos, id)).isEqualTo(1);
    assertThat(inicio(secreto).<String>json("$.turno.llegada")).isEqualTo("PENDIENTE");
    Respuesta r = enviar(secreto, lectura(UUID.randomUUID().toString(), 5, 8, 1000L, false));
    assertThat(r.<String>json("$.llegada.codigo")).isEqualTo("DENTRO");
    assertThat(inicio(secreto).<String>json("$.turno.llegada")).isEqualTo("REGISTRADA");

    // La vuelta siguiente no lo repite ni deshace la llegada.
    preparador.revisar();
    assertThat(contar(suyos, id)).isEqualTo(1);
    assertThat(contar(suyos + " AND r.estado = 'VALIDADO'", id)).isEqualTo(1);
  }

  @Test
  @DisplayName(
      "Sin turno no se guarda ninguna ubicación (regla 8); los envíos mal formados se descartan"
          + " y los límites del envío se respetan")
  void sinTurnoYLimites() throws Exception {
    Cookie admin = admin();
    long id = agente("49300002", "Sin Turno");
    String secreto = celular(admin, id, "49300002", true);

    Respuesta r = enviar(secreto, lectura(UUID.randomUUID().toString(), 5, 8, 1000L, false));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(r.<Integer>json("$.recibido.aceptadas")).isZero();
    assertThat(r.<Integer>json("$.recibido.descartadas")).isEqualTo(1);
    assertThat(r.<Boolean>json("$.recibido.seguir")).isFalse();
    assertThat(contar("SELECT count(*) FROM lectura_ubicacion WHERE agente_id = :a", id)).isZero();
    assertThat(llegada(secreto)).isEqualTo("SIN_PUESTO");

    // Con turno: una lectura mal formada no detiene a las demás.
    titular(id);
    r =
        enviar(
            secreto,
            "{\"uuid\":\"no-es-uuid\",\"latitud\":-12.1,\"longitud\":-76.9,\"precision\":8,"
                + "\"horaCelular\":\"2026-12-10T10:00:00Z\"}",
            "{\"uuid\":\""
                + UUID.randomUUID()
                + "\",\"latitud\":95,\"longitud\":-76.9,"
                + "\"precision\":8,\"horaCelular\":\"2026-12-10T10:00:00Z\"}",
            lectura(UUID.randomUUID().toString(), 300, 8, 1000L, false));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(r.<Integer>json("$.recibido.aceptadas")).isEqualTo(1);
    assertThat(r.<Integer>json("$.recibido.descartadas")).isEqualTo(2);

    // Límites del envío.
    List<String> muchas = new ArrayList<>();
    for (int i = 0; i < 51; i++) {
      muchas.add(lectura(UUID.randomUUID().toString(), 300, 8, 1000L, false));
    }
    assertThat(enviar(secreto, muchas.toArray(String[]::new)).estado()).isEqualTo(400);
    assertThat(app("/api/app/v1/lecturas", secreto, "{\"lecturas\":[]}").estado()).isEqualTo(400);
    assertThat(app("/api/app/v1/lecturas", secreto, null).estado()).isEqualTo(400);

    // Sin el secreto del celular, nada; con una sesión de la consola, tampoco.
    assertThat(app("/api/app/v1/lecturas", null, envio()).estado()).isEqualTo(401);
    assertThat(app("/api/app/v1/llegada", null, null).estado()).isEqualTo(401);
    assertThat(
            ejecutar(
                    post("/api/app/v1/llegada")
                        .cookie(admin)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .estado())
        .isEqualTo(401);
    assertThat(ejecutar(get("/api/app/v1/lecturas").cookie(admin)).estado()).isIn(401, 405);
    assertThat(
            jdbc.sql("SELECT valor FROM configuracion WHERE clave = 'gps.intervalo_envio_seg'")
                .query(String.class)
                .single())
        .isEqualTo("120");
    // La asignación existe: no se ve afectada por los rechazos.
    assertThat(contar("SELECT count(*) FROM asignacion WHERE agente_id = :a", id)).isEqualTo(1);
    // Ningún dato del agente se guardó por los envíos rechazados.
    assertThat(
            jdbc.sql("SELECT count(*) FROM lectura_ubicacion WHERE agente_id = :a")
                .param("a", id, Types.BIGINT)
                .query(Integer.class)
                .single())
        .isEqualTo(1);
  }

  @Test
  @DisplayName(
      "Mapa de agentes: cada agente con turno en su última ubicación de ESE turno, tal como llegó y"
          + " con su estado; solo para quien puede ver ubicaciones, y cada consulta queda"
          + " registrada (regla 8)")
  void mapaDeAgentes() throws Exception {
    String usuario = "admin.mapa" + SERIE.incrementAndGet();
    Cookie admin = entrar("ADMIN", null, usuario);
    long id = agente("49300009", "Mapa Uno");
    titular(id);
    String secreto = celular(admin, id, "49300009", true);
    String filtro = "$.agentes[?(@.agente == 'Mapa Uno, Prueba')]";

    // Con turno pero sin ninguna ubicación todavía: no aparece en el mapa y se cuenta aparte.
    Respuesta r = ejecutar(get("/api/v1/mapa/agentes").cookie(admin));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(r.<List<Object>>json(filtro)).isEmpty();
    assertThat(r.<Integer>json("$.sinUbicacion")).isPositive();

    // Una ubicación de un turno anterior (de ayer) nunca se muestra (regla 8).
    jdbc.sql(
            "INSERT INTO lectura_ubicacion (uuid, agente_id, latitud, longitud, precision_m,"
                + " hora_celular, hora_recepcion, origen) VALUES (gen_random_uuid(), :a, -12.1,"
                + " -77.1, 8, now() - interval '1 day', now() - interval '1 day', 'SIMULADOR')")
        .param("a", id)
        .update();
    r = ejecutar(get("/api/v1/mapa/agentes").cookie(admin));
    assertThat(r.<List<Object>>json(filtro)).isEmpty();

    // Su ubicación del turno, tal como llegó (sin mover ni corregir) y con su estado.
    double[] p = sede();
    double lat = p[0] + Math.toDegrees(10 / Geo.RADIO_TIERRA_M);
    Respuesta e = enviar(secreto, lectura(UUID.randomUUID().toString(), 10, 8, 60_000L, false));
    assertThat(e.<Integer>json("$.recibido.aceptadas")).as(e.cuerpo()).isEqualTo(1);
    r = ejecutar(get("/api/v1/mapa/agentes").cookie(admin));
    assertThat(r.<List<String>>json(filtro + ".estado")).containsExactly("EN_PUESTO");
    assertThat(r.<List<String>>json(filtro + ".tipo")).containsExactly("TITULAR");
    assertThat(r.<List<String>>json(filtro + ".sede").get(0)).startsWith(SEDE + " · ");
    assertThat(r.<List<Double>>json(filtro + ".latitud").get(0)).isCloseTo(lat, within(1e-6));
    assertThat(r.<List<Double>>json(filtro + ".longitud").get(0)).isCloseTo(p[1], within(1e-6));
    assertThat(r.<List<Double>>json(filtro + ".precisionM").get(0)).isEqualTo(8.0);
    assertThat(r.<List<Double>>json(filtro + ".distanciaM").get(0)).isBetween(9.0, 11.0);
    assertThat(r.<List<Boolean>>json(filtro + ".confiable")).containsExactly(true);
    assertThat(r.<List<Boolean>>json(filtro + ".simulada")).containsExactly(false);
    assertThat(r.<List<Boolean>>json(filtro + ".aproximada"))
        .as("la tomó el GPS")
        .containsExactly(false);

    // La más nueva, si es confiable, manda: a 400 m queda fuera de rango (80 m de radio y
    // tránsito hasta 240 m). Va un minuto después de la anterior: 390 m en 4 segundos sería un
    // salto imposible, que ya no mueve el punto (hallazgo 223).
    enviar(secreto, lectura(UUID.randomUUID().toString(), 400, 8, 1_000L, false));
    r = ejecutar(get("/api/v1/mapa/agentes").cookie(admin));
    assertThat(r.<List<String>>json(filtro + ".estado")).containsExactly("FUERA_RANGO");
    assertThat(r.<List<Double>>json(filtro + ".distanciaM").get(0)).isBetween(395.0, 405.0);

    // Retén en espera (sin sede todavía): se ve dónde está, sin distancia a ninguna sede.
    long reten = agente("49300010", "Mapa Reten");
    Turnos.TurnoOperativo t = turnos.propuesto(reloj.instant());
    jdbc.sql(
            "INSERT INTO asignacion (agente_id, tipo, zona_id, fecha_operativa, turno, inicio, fin)"
                + " SELECT :a, 'RETEN', s.zona_id, :f, :t, :i, :fin FROM sede s"
                + " WHERE s.codigo = :s")
        .param("a", reten)
        .param("s", SEDE)
        .param("f", t.fechaOperativa())
        .param("t", t.turno().name())
        .param("i", OffsetDateTime.ofInstant(turnos.inicio(t), ZoneOffset.UTC))
        .param("fin", OffsetDateTime.ofInstant(turnos.fin(t), ZoneOffset.UTC))
        .update();
    jdbc.sql(
            "INSERT INTO lectura_ubicacion (uuid, agente_id, latitud, longitud, precision_m,"
                + " hora_celular, origen) VALUES (gen_random_uuid(), :a, :lat, :lon, 15,"
                + " now() - interval '5 seconds', 'SIMULADOR')")
        .param("a", reten)
        .param("lat", p[0])
        .param("lon", p[1])
        .update();
    r = ejecutar(get("/api/v1/mapa/agentes").cookie(admin));
    String delReten = "$.agentes[?(@.agente == 'Mapa Reten, Prueba')]";
    assertThat(r.<List<String>>json(delReten + ".estado")).containsExactly("EN_ESPERA");
    assertThat(r.<List<String>>json(delReten + ".tipo")).containsExactly("RETEN");
    assertThat(r.<List<Object>>json(delReten + ".sede")).containsExactly((Object) null);
    assertThat(r.<List<Object>>json(delReten + ".distanciaM")).containsExactly((Object) null);

    // Cada consulta queda registrada, una vez cada 30 minutos por persona (regla 8).
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM acceso_ubicacion_log WHERE recurso = 'MAPA_AGENTES'"
                        + " AND usuario_id = (SELECT id FROM usuario WHERE usuario = :u)")
                .param("u", usuario)
                .query(Integer.class)
                .single())
        .isEqualTo(1);

    // El operador y el supervisor (aunque sea de otra zona: ve todas, D134) lo ven; el televisor,
    // no.
    Cookie op = entrar("OPERADOR", null, "operador.mapa" + SERIE.incrementAndGet());
    Respuesta operador = ejecutar(get("/api/v1/mapa/agentes").cookie(op));
    assertThat(operador.estado()).isEqualTo(200);
    assertThat(operador.<List<String>>json(filtro + ".estado")).containsExactly("FUERA_RANGO");
    Cookie sup = entrar("SUPERVISOR", "NORTE", "supervisor.mapa" + SERIE.incrementAndGet());
    Respuesta supervisor = ejecutar(get("/api/v1/mapa/agentes").cookie(sup));
    assertThat(supervisor.estado()).isEqualTo(200);
    assertThat(supervisor.<List<Object>>json(filtro)).hasSize(1);
    Cookie pantalla = entrar("PANTALLA", null, "pantalla.mapa" + SERIE.incrementAndGet());
    Respuesta tv = ejecutar(get("/api/v1/mapa/agentes").cookie(pantalla));
    assertThat(tv.estado()).isEqualTo(403);
    assertThat(ejecutar(get("/api/v1/mapa/agentes")).estado()).isEqualTo(401);
  }

  /**
   * La alerta no se abre cerca del cambio de turno (se abre el relevo): si la prueba cae en esos
   * minutos, espera a que empiece el turno siguiente (como mucho unos 15 minutos).
   */
  void esperarLejosDelCambioDeTurno() throws InterruptedException {
    Instant ahora = reloj.instant();
    Instant cambio = turnos.fin(turnos.de(ahora));
    if (!ahora.isBefore(cambio.minusSeconds(12 * 60))) {
      Thread.sleep(java.time.Duration.between(ahora, cambio.plusSeconds(180)));
    }
  }

  @Test
  @DisplayName(
      "D227: si el agente ya estuvo en su puesto y queda fuera en dos lecturas seguidas, salta la"
          + " alerta en la consola (no en su celular, D229); si vuelve, se cierra sola; se"
          + " atiende con nota")
  void salioDeSuPuesto() throws Exception {
    esperarLejosDelCambioDeTurno();
    Cookie admin = admin();
    long id = agente("49309001", "Fuera De Puesto");
    titular(id);
    String secreto = celular(admin, id, "49309001", true);

    // Antes de llegar, estar lejos no es «salir»: todavía no llega (eso lo ve el relevo).
    Respuesta r = enviar(secreto, lectura(UUID.randomUUID().toString(), 400, 8, 170_000L, false));
    r = enviar(secreto, lectura(UUID.randomUUID().toString(), 400, 8, 160_000L, false));
    assertThat(r.cuerpo()).doesNotContain("fueraDeZona");
    assertThat(r.<Integer>json("$.recibido.intervaloSeg")).isEqualTo(120);
    String alertas = "SELECT count(*) FROM alerta WHERE tipo = 'FUERA_GEOCERCA' AND agente_id = :a";
    assertThat(contar(alertas, id)).isZero();

    // Llega a su puesto y después sale: una sola lectura fuera todavía no alerta (regla 3)...
    r = enviar(secreto, lectura(UUID.randomUUID().toString(), 10, 8, 100_000L, false));
    assertThat(r.<Integer>json("$.recibido.intervaloSeg")).isEqualTo(120);
    r = enviar(secreto, lectura(UUID.randomUUID().toString(), 300, 8, 80_000L, false));
    assertThat(r.cuerpo()).doesNotContain("fueraDeZona");
    // D228: con la primera lectura fuera, el celular pasa a enviar cada 30 s para confirmar pronto.
    assertThat(r.<Integer>json("$.recibido.intervaloSeg")).isEqualTo(30);
    // ...una lectura con mal GPS no cuenta...
    r = enviar(secreto, lectura(UUID.randomUUID().toString(), 300, 90, 75_000L, false));
    assertThat(r.cuerpo()).doesNotContain("fueraDeZona");
    // ...y la segunda lectura confiable fuera, sí.
    r = enviar(secreto, lectura(UUID.randomUUID().toString(), 310, 8, 70_000L, false));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    // D229: la alerta es solo para el centro de control: el celular no recibe nada de ella.
    assertThat(r.cuerpo()).doesNotContain("fueraDeZona");
    // Con la alerta abierta, cada 60 s: así se sabe pronto si volvió.
    assertThat(r.<Integer>json("$.recibido.intervaloSeg")).isEqualTo(60);
    assertThat(contar(alertas, id)).isEqualTo(1);
    // Sigue fuera: es la misma salida, no otra alerta.
    enviar(secreto, lectura(UUID.randomUUID().toString(), 320, 8, 65_000L, false));
    assertThat(contar(alertas, id)).isEqualTo(1);

    Respuesta panel = ejecutar(get("/api/v1/fuera-de-puesto").cookie(admin));
    assertThat(panel.estado()).as(panel.cuerpo()).isEqualTo(200);
    assertThat(panel.cuerpo()).contains("Fuera De Puesto").contains("SIN_ATENDER");
    Respuesta cuenta = ejecutar(get("/api/v1/reportes/alarmas/cuenta").cookie(admin));
    assertThat(cuenta.<Integer>json("$.sinAtender")).isGreaterThanOrEqualTo(1);

    // D245: una ubicación simulada «dentro» no cuenta como volver: la alerta sigue abierta.
    enviar(secreto, lectura(UUID.randomUUID().toString(), 10, 8, 60_000L, true));
    assertThat(
            contar(
                "SELECT count(*) FROM alerta WHERE tipo = 'FUERA_GEOCERCA' AND agente_id = :a"
                    + " AND fin IS NULL AND regreso_en IS NULL",
                id))
        .isEqualTo(1);

    // Vuelve: la alerta anota la hora y, como nadie la atendió, se cierra sola.
    r = enviar(secreto, lectura(UUID.randomUUID().toString(), 15, 8, 50_000L, false));
    assertThat(r.cuerpo()).doesNotContain("fueraDeZona");
    assertThat(r.<Integer>json("$.recibido.intervaloSeg")).isEqualTo(120);
    assertThat(
            contar(
                "SELECT count(*) FROM alerta WHERE tipo = 'FUERA_GEOCERCA' AND agente_id = :a"
                    + " AND regreso_en IS NOT NULL AND fin IS NOT NULL AND silenciada_por IS NULL",
                id))
        .isEqualTo(1);

    // Sale otra vez: alerta nueva, y se atiende con una nota.
    enviar(secreto, lectura(UUID.randomUUID().toString(), 250, 8, 40_000L, false));
    enviar(secreto, lectura(UUID.randomUUID().toString(), 260, 8, 30_000L, false));
    assertThat(contar(alertas, id)).isEqualTo(2);
    long nueva =
        jdbc.sql(
                "SELECT id FROM alerta WHERE tipo = 'FUERA_GEOCERCA' AND agente_id = :a"
                    + " AND fin IS NULL")
            .param("a", id)
            .query(Long.class)
            .single();
    Respuesta corta =
        ejecutar(
            post("/api/v1/fuera-de-puesto/alertas/" + nueva + "/atender")
                .cookie(admin)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"nota\":\"ok\"}"));
    assertThat(corta.estado()).isEqualTo(400);
    Respuesta atendida =
        ejecutar(
            post("/api/v1/fuera-de-puesto/alertas/" + nueva + "/atender")
                .cookie(admin)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"nota\":\"Se le llamó: fue a comprar agua, ya regresa\"}"));
    assertThat(atendida.estado()).as(atendida.cuerpo()).isEqualTo(200);
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM bitacora WHERE accion = 'ALERTA_FUERA_DE_PUESTO_ATENDIDA'")
                .query(Integer.class)
                .single())
        .isGreaterThanOrEqualTo(1);
    // Atendida pero todavía fuera: el celular sigue enviando cada 60 s hasta que vuelva.
    r = enviar(secreto, lectura(UUID.randomUUID().toString(), 265, 8, 20_000L, false));
    assertThat(r.<Integer>json("$.recibido.intervaloSeg")).isEqualTo(60);
    r = enviar(secreto, lectura(UUID.randomUUID().toString(), 5, 8, 10_000L, false));
    assertThat(r.<Integer>json("$.recibido.intervaloSeg")).isEqualTo(120);

    // Un usuario sin permiso de ver ubicaciones/alertas (el televisor) no entra.
    assertThat(ejecutar(get("/api/v1/fuera-de-puesto")).estado()).isEqualTo(401);
  }

  /** Una lectura sin edad medida (el celular se reinició) con la hora que dice el celular. */
  String lecturaSinEdad(String uuid, double metros, Instant horaCelular) {
    return lecturaConReloj(uuid, metros, null, horaCelular);
  }

  /** Una lectura con la edad medida (o null) y la hora que dice el celular, bien o mal puesta. */
  String lecturaConReloj(String uuid, double metros, Long edadMs, Instant horaCelular) {
    double[] p = sede();
    double lat = p[0] + Math.toDegrees(metros / Geo.RADIO_TIERRA_M);
    return String.format(
        Locale.ROOT,
        "{\"uuid\":\"%s\",\"latitud\":%.6f,\"longitud\":%.6f,\"precision\":8.0,\"bateria\":77,"
            + "\"horaCelular\":\"%s\",\"edadMs\":%s,\"secuencia\":%d,\"simulada\":false,"
            + "\"proveedor\":\"gps\"}",
        uuid,
        lat,
        p[1],
        horaCelular,
        edadMs == null ? "null" : edadMs.toString(),
        SERIE.incrementAndGet());
  }

  @Test
  @DisplayName(
      "Hallazgo 151: una lectura sin edad medida y con la hora del celular adelantada se guarda tal"
          + " cual, pero no deja al agente «en el futuro»: las lecturas reales siguientes cuentan y"
          + " la alerta de salida salta igual")
  void horaAdelantadaNoCongelaElEstado() throws Exception {
    esperarLejosDelCambioDeTurno();
    Cookie admin = admin();
    long id = agente("49309051", "Reloj Adelantado");
    titular(id);
    String secreto = celular(admin, id, "49309051", true);

    // Llega a su puesto.
    Respuesta r = enviar(secreto, lectura(UUID.randomUUID().toString(), 10, 8, 100_000L, false));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    // Reinicia el celular, que tiene la hora 10 minutos adelantada: llega una lectura sin edad.
    r =
        enviar(
            secreto,
            lecturaSinEdad(UUID.randomUUID().toString(), 10, reloj.instant().plusSeconds(600)));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    // Se guarda tal como llegó (regla 4), marcada con la hora adelantada...
    assertThat(
            contar(
                "SELECT count(*) FROM lectura_ubicacion WHERE agente_id = :a AND hora_futura", id))
        .isEqualTo(1);
    // ...pero el resumen del agente no queda en el futuro.
    assertThat(
            contar(
                "SELECT count(*) FROM estado_agente_actual WHERE agente_id = :a"
                    + " AND hora_ultima_lectura > now()",
                id))
        .isZero();

    // Sale de su puesto: las dos lecturas reales siguientes cuentan y la alerta salta.
    enviar(secreto, lectura(UUID.randomUUID().toString(), 300, 8, 0L, false));
    r = enviar(secreto, lectura(UUID.randomUUID().toString(), 310, 8, 0L, false));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(
            contar(
                "SELECT count(*) FROM alerta WHERE tipo = 'FUERA_GEOCERCA' AND agente_id = :a"
                    + " AND fin IS NULL",
                id))
        .isEqualTo(1);
    assertThat(
            contar(
                "SELECT lecturas_fuera_consecutivas FROM estado_agente_actual WHERE agente_id = :a",
                id))
        .isEqualTo(2);
  }

  @Test
  @DisplayName(
      "Hallazgo 290: con la edad medida y la hora del celular equivocada (12 horas adelantada o"
          + " atrasada), la hora real sale de la recepción menos la edad: la llegada y la alerta de"
          + " salida funcionan igual, y la hora del celular se guarda como llegó")
  void laHoraRealNoDependeDelRelojDelCelular() throws Exception {
    esperarLejosDelCambioDeTurno();
    Cookie admin = admin();
    // 12 horas (a. m. por p. m.): con esa hora el agente estaría en otro turno, sin asignación.
    int[] desfases = {12, -12};
    for (int n = 0; n < desfases.length; n++) {
      int horas = desfases[n];
      String caso = "reloj del celular a " + horas + " horas";
      String dni = "4930905" + (3 + n);
      long id = agente(dni, "Reloj Cambiado " + (n + 1));
      long relevo = titular(id);
      String secreto = celular(admin, id, dni, true);

      // Dentro de su sede: el envío mismo registra su llegada.
      Respuesta r = enviarConReloj(secreto, 10, 100_000L, horas);
      assertThat(r.<String>json("$.llegada.codigo")).as(caso).isEqualTo("DENTRO");
      assertThat(estado(relevo)).as(caso).isEqualTo("VALIDADO/true/true");
      // Sale: dos lecturas fuera abren la alerta, con la hora real de la segunda.
      enviarConReloj(secreto, 300, 80_000L, horas);
      enviarConReloj(secreto, 310, 60_000L, horas);
      Instant salio =
          jdbc.sql(
                  "SELECT inicio FROM alerta WHERE tipo = 'FUERA_GEOCERCA' AND agente_id = :a"
                      + " AND fin IS NULL")
              .param("a", id)
              .query(OffsetDateTime.class)
              .single()
              .toInstant();
      assertThat(salio)
          .as(caso)
          .isCloseTo(reloj.instant().minusSeconds(60), within(30, ChronoUnit.SECONDS));
    }
  }

  /** Envía una lectura con el reloj del celular corrido esas horas y mira qué hora se guardó. */
  Respuesta enviarConReloj(String secreto, double metros, long edadMs, int horas) throws Exception {
    String uuid = UUID.randomUUID().toString();
    Instant antes = reloj.instant();
    Instant delCelular =
        antes
            .minusMillis(edadMs)
            .plus(java.time.Duration.ofHours(horas))
            .truncatedTo(ChronoUnit.MILLIS);
    Respuesta r = enviar(secreto, lecturaConReloj(uuid, metros, edadMs, delCelular));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(r.<Integer>json("$.recibido.aceptadas")).as(r.cuerpo()).isEqualTo(1);
    record Guardada(Instant toma, Instant recepcion, Instant celular, boolean marcada) {}
    Guardada g =
        jdbc.sql(
                "SELECT hora_toma, hora_recepcion, hora_celular, hora_futura OR tardia AS marcada"
                    + " FROM lectura_ubicacion WHERE uuid = :u")
            .param("u", UUID.fromString(uuid))
            .query(
                (rs, n) ->
                    new Guardada(
                        rs.getTimestamp("hora_toma").toInstant(),
                        rs.getTimestamp("hora_recepcion").toInstant(),
                        rs.getTimestamp("hora_celular").toInstant(),
                        rs.getBoolean("marcada")))
            .single();
    assertThat(g.recepcion()).isCloseTo(antes, within(30, ChronoUnit.SECONDS));
    assertThat(g.toma()).as("hora real").isEqualTo(g.recepcion().minusMillis(edadMs));
    assertThat(g.celular()).as("la del celular, tal como llegó").isEqualTo(delCelular);
    assertThat(g.marcada()).as("ni «futura» ni «tardía»").isFalse();
    return r;
  }

  /** Lo que quedó en la bitácora de esa acción para ese agente. */
  String enBitacora(String accion, String dato, long agenteId) {
    return jdbc.sql(
            "SELECT coalesce(detalle ->> :d, 'sin hora') FROM bitacora WHERE accion = :c"
                + " AND detalle ->> 'agente_id' = :a")
        .param("d", dato)
        .param("c", accion)
        .param("a", String.valueOf(agenteId))
        .query(String.class)
        .single();
  }

  @Test
  @DisplayName(
      "Hallazgo 285: si las ubicaciones llegan atrasadas, la bitácora dice a qué hora salió de su"
          + " puesto (o envió la ubicación simulada), no la hora en que llegó el dato")
  void laBitacoraDiceLaHoraRealDeLaSalida() throws Exception {
    esperarLejosDelCambioDeTurno();
    Cookie admin = admin();
    long id = agente("49309055", "Datos Atrasados");
    titular(id);
    String secreto = celular(admin, id, "49309055", true);

    // Estuvo sin datos: en un solo envío llegan que estaba, que salió y que volvió.
    Respuesta r =
        enviar(
            secreto,
            lectura(UUID.randomUUID().toString(), 10, 8, 160_000L, false),
            lectura(UUID.randomUUID().toString(), 300, 8, 140_000L, false),
            lectura(UUID.randomUUID().toString(), 310, 8, 120_000L, false),
            lectura(UUID.randomUUID().toString(), 12, 8, 90_000L, false));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(r.<Integer>json("$.recibido.aceptadas")).isEqualTo(4);
    // Lo mismo con una ubicación simulada que llega tarde.
    r = enviar(secreto, lectura(UUID.randomUUID().toString(), 12, 8, 80_000L, true));
    assertThat(r.<Integer>json("$.recibido.aceptadas")).isEqualTo(1);

    String[][] casos = {
      {"FUERA_GEOCERCA", "AGENTE_FUERA_DE_SU_PUESTO", "salio"},
      {"UBICACION_SIMULADA", "UBICACION_SIMULADA_DETECTADA", "hora_de_la_lectura"}
    };
    for (String[] caso : casos) {
      String anotada = enBitacora(caso[1], caso[2], id);
      // La alerta lleva la hora real de la lectura; la fila se escribió más de un minuto después.
      record Horas(String lectura, String escrita) {}
      Horas h =
          jdbc.sql(
                  "SELECT to_char(al.inicio AT TIME ZONE 'America/Lima', 'HH24:MI') AS lectura,"
                      + " to_char(b.hora_servidor AT TIME ZONE 'America/Lima', 'HH24:MI')"
                      + " AS escrita FROM alerta al JOIN bitacora b ON b.accion = :c"
                      + " AND b.detalle ->> 'alerta' = CAST(al.id AS text)"
                      + " WHERE al.tipo = :t AND al.agente_id = :a")
              .param("c", caso[1])
              .param("t", caso[0])
              .param("a", id)
              .query((rs, n) -> new Horas(rs.getString("lectura"), rs.getString("escrita")))
              .single();
      // Termina así porque, justo después de medianoche, lleva el día delante.
      assertThat(anotada).as(caso[1]).endsWith(h.lectura());
      assertThat(anotada).as(caso[1]).doesNotEndWith(h.escrita());
    }
    assertThat(enBitacora("AGENTE_VOLVIO_A_SU_PUESTO", "volvio", id)).isNotEqualTo("sin hora");
  }

  @Test
  @DisplayName(
      "D246: «fuera» solo cuenta cuando es seguro (en el borde no); con la ubicación de la red"
          + " (Wi-Fi o antenas) hace falta el doble de lecturas, y el mapa dice que es aproximada")
  void fueraSeguroYUbicacionDeLaRed() throws Exception {
    esperarLejosDelCambioDeTurno();
    Cookie admin = admin();
    long id = agente("49309002", "Borde Y Red");
    titular(id);
    String secreto = celular(admin, id, "49309002", true);
    String alertas = "SELECT count(*) FROM alerta WHERE tipo = 'FUERA_GEOCERCA' AND agente_id = :a";

    // Llega a su puesto. Después, dos lecturas del GPS en el borde: a 100 m con ±30 m (radio
    // 80 m) puede estar dentro. No prueban nada: ni alerta ni envío más seguido.
    enviar(secreto, lectura(UUID.randomUUID().toString(), 10, 8, 280_000L, false));
    Respuesta r = enviar(secreto, lectura(UUID.randomUUID().toString(), 100, 30, 260_000L, false));
    assertThat(r.<Integer>json("$.recibido.intervaloSeg")).isEqualTo(120);
    r = enviar(secreto, lectura(UUID.randomUUID().toString(), 105, 30, 240_000L, false));
    assertThat(r.<Integer>json("$.recibido.intervaloSeg")).isEqualTo(120);
    assertThat(contar(alertas, id)).isZero();

    // Solo con la ubicación de la red, lejos: tres lecturas seguidas todavía no alertan...
    r = enviar(secreto, lectura(UUID.randomUUID().toString(), 300, 20, 220_000L, false, "network"));
    assertThat(r.<Integer>json("$.recibido.intervaloSeg")).as("confirma más seguido").isEqualTo(30);
    enviar(secreto, lectura(UUID.randomUUID().toString(), 305, 20, 200_000L, false, "network"));
    enviar(secreto, lectura(UUID.randomUUID().toString(), 300, 20, 180_000L, false, "network"));
    assertThat(contar(alertas, id)).isZero();
    // ...la cuarta, sí (el doble que con el GPS), y la alerta dice que es aproximada.
    enviar(secreto, lectura(UUID.randomUUID().toString(), 310, 20, 160_000L, false, "network"));
    assertThat(contar(alertas, id)).isEqualTo(1);
    assertThat(
            jdbc.sql("SELECT detalle FROM alerta WHERE tipo = 'FUERA_GEOCERCA' AND agente_id = :a")
                .param("a", id)
                .query(String.class)
                .single())
        .contains("Ubicación aproximada");
    // El mapa avisa de que esa ubicación no es del GPS.
    Respuesta mapa = ejecutar(get("/api/v1/mapa/agentes").cookie(admin));
    assertThat(
            mapa.<List<Boolean>>json("$.agentes[?(@.agente == 'Borde Y Red, Prueba')].aproximada"))
        .containsExactly(true);

    // Vuelve (lo ve el GPS): se cierra sola.
    enviar(secreto, lectura(UUID.randomUUID().toString(), 12, 8, 140_000L, false));
    assertThat(
            contar(
                "SELECT count(*) FROM alerta WHERE tipo = 'FUERA_GEOCERCA' AND agente_id = :a"
                    + " AND fin IS NULL",
                id))
        .isZero();
    // Sale otra vez: una de la red y una del GPS bastan (la del GPS confirma).
    enviar(secreto, lectura(UUID.randomUUID().toString(), 300, 20, 120_000L, false, "network"));
    assertThat(contar(alertas, id)).isEqualTo(1);
    enviar(secreto, lectura(UUID.randomUUID().toString(), 310, 8, 100_000L, false));
    assertThat(contar(alertas, id)).isEqualTo(2);
  }

  @Test
  @DisplayName(
      "D247: una ubicación simulada (GPS falso) avisa al centro de control; no se cierra sola ni"
          + " al cambiar el turno; se atiende con nota y, si sigue pasado el plazo, salta otra")
  void ubicacionSimuladaAvisaAlCentroDeControl() throws Exception {
    Cookie admin = admin();
    long id = agente("49309003", "Gps Falso");
    titular(id);
    String secreto = celular(admin, id, "49309003", true);
    String falsas =
        "SELECT count(*) FROM alerta WHERE tipo = 'UBICACION_SIMULADA' AND agente_id = :a";

    // La primera ubicación simulada abre la alerta; las siguientes son la misma.
    Respuesta r = enviar(secreto, lectura(UUID.randomUUID().toString(), 10, 8, 90_000L, true));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(contar(falsas, id)).isEqualTo(1);
    enviar(secreto, lectura(UUID.randomUUID().toString(), 10, 8, 80_000L, true));
    assertThat(contar(falsas, id)).isEqualTo(1);
    // No es «salió de su puesto», y esa ubicación no lo pone en su puesto.
    assertThat(
            contar(
                "SELECT count(*) FROM alerta WHERE tipo = 'FUERA_GEOCERCA' AND agente_id = :a", id))
        .isZero();
    assertThat(
            contar(
                "SELECT count(*) FROM estado_agente_actual WHERE agente_id = :a"
                    + " AND en_puesto_en IS NOT NULL",
                id))
        .isZero();
    assertThat(
            jdbc.sql("SELECT count(*) FROM bitacora WHERE accion = 'UBICACION_SIMULADA_DETECTADA'")
                .query(Integer.class)
                .single())
        .isGreaterThanOrEqualTo(1);

    Respuesta panel = ejecutar(get("/api/v1/fuera-de-puesto").cookie(admin));
    assertThat(panel.estado()).as(panel.cuerpo()).isEqualTo(200);
    String suya = "$.alertas[?(@.agente == 'Gps Falso, Prueba')]";
    assertThat(panel.<List<String>>json(suya + ".tipo")).containsExactly("UBICACION_SIMULADA");
    assertThat(panel.<List<String>>json(suya + ".estado")).containsExactly("SIN_ATENDER");
    assertThat(panel.<List<String>>json(suya + ".detalle").get(0)).contains("GPS falso");
    assertThat(panel.<Integer>json("$.sinAtender")).isGreaterThanOrEqualTo(1);

    // No se cierra al cambiar el turno: aunque sea de un turno anterior, sigue sin atender.
    long alerta =
        jdbc.sql("SELECT id FROM alerta WHERE tipo = 'UBICACION_SIMULADA' AND agente_id = :a")
            .param("a", id)
            .query(Long.class)
            .single();
    jdbc.sql("UPDATE alerta SET fecha_operativa = fecha_operativa - 1 WHERE id = :id")
        .param("id", alerta)
        .update();
    panel = ejecutar(get("/api/v1/fuera-de-puesto").cookie(admin));
    assertThat(panel.<List<String>>json(suya + ".estado")).containsExactly("SIN_ATENDER");
    assertThat(contar(falsas + " AND fin IS NULL", id)).isEqualTo(1);

    // Se atiende con una nota y queda en la bitácora.
    Respuesta atendida =
        ejecutar(
            post("/api/v1/fuera-de-puesto/alertas/" + alerta + "/atender")
                .cookie(admin)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"nota\":\"Se le llamó: tenía una app de GPS falso y la quitó\"}"));
    assertThat(atendida.estado()).as(atendida.cuerpo()).isEqualTo(200);
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM bitacora"
                        + " WHERE accion = 'ALERTA_UBICACION_SIMULADA_ATENDIDA'")
                .query(Integer.class)
                .single())
        .isGreaterThanOrEqualTo(1);

    // Recién atendida, tiene un plazo para quitarla: otra simulada no abre otra alerta...
    enviar(secreto, lectura(UUID.randomUUID().toString(), 10, 8, 60_000L, true));
    assertThat(contar(falsas, id)).isEqualTo(1);
    // ...pero si sigue pasados los 15 minutos, salta otra.
    jdbc.sql(
            "UPDATE alerta SET silenciada_en = silenciada_en - interval '20 minutes',"
                + " fin = fin - interval '20 minutes' WHERE id = :id")
        .param("id", alerta)
        .update();
    enviar(secreto, lectura(UUID.randomUUID().toString(), 10, 8, 10_000L, true));
    assertThat(contar(falsas, id)).isEqualTo(2);
    assertThat(contar(falsas + " AND fin IS NULL", id)).isEqualTo(1);
  }

  /** Una persona valida su relevo hace esos minutos: desde entonces está en servicio. */
  void enServicioDesdeHace(long relevo, int minutos) {
    jdbc.sql(
            """
            UPDATE relevo SET estado = 'VALIDADO', validado_en = now() - make_interval(mins => :m),
                   validado_por = (SELECT min(id) FROM usuario WHERE rol_id = 1
                                      AND estado = 'ACTIVO'),
                   version = version + 1
             WHERE id = :r AND estado = 'PENDIENTE'
            """)
        .param("m", minutos)
        .param("r", relevo)
        .update();
  }

  @Test
  @DisplayName(
      "D249: si un agente en servicio con la app activada deja de enviar su ubicación 10 minutos,"
          + " salta la alerta «sin señal»; se cierra sola cuando vuelve a llegar; atendida, no"
          + " insiste; quien no tiene la app no alerta; D250: va aparte en la cuenta para el"
          + " pitido")
  void sinSenal() throws Exception {
    esperarLejosDelCambioDeTurno();
    Cookie admin = admin();
    String suyas = "SELECT count(*) FROM alerta WHERE tipo = 'SIN_UBICACION' AND agente_id = :a";

    // Sin la app activada no se le puede pedir la ubicación: en servicio hace 20 minutos, no
    // alerta.
    long sinApp = agente("49309005", "Sin App");
    enServicioDesdeHace(titular(sinApp), 20);
    // Con la app, recién en servicio (hace 3 minutos): todavía no pasan los 10.
    long reciente = agente("49309006", "Recien Llegado");
    enServicioDesdeHace(titular(reciente), 3);
    celular(admin, reciente, "49309006", true);
    // Con la app y en servicio hace 20 minutos sin haber enviado nada: sin señal.
    long id = agente("49309004", "Sin Senal");
    enServicioDesdeHace(titular(id), 20);
    String secreto = celular(admin, id, "49309004", true);
    // Hallazgo 155: con la app pero sin aceptar el aviso de ubicación, la app no la envía: no
    // alerta.
    long sinAviso = agente("49309052", "Sin Aviso");
    enServicioDesdeHace(titular(sinAviso), 20);
    celular(admin, sinAviso, "49309052", false);

    assertThat(fueraDeZona.revisarSinUbicacion(reloj.instant())).isGreaterThanOrEqualTo(1);
    assertThat(contar(suyas, id)).isEqualTo(1);
    assertThat(contar(suyas, sinApp)).isZero();
    assertThat(contar(suyas, reciente)).isZero();
    assertThat(contar(suyas, sinAviso)).isZero();
    // La revisión corre cada medio minuto: no la duplica.
    fueraDeZona.revisarSinUbicacion(reloj.instant());
    assertThat(contar(suyas, id)).isEqualTo(1);
    assertThat(
            jdbc.sql("SELECT detalle FROM alerta WHERE tipo = 'SIN_UBICACION' AND agente_id = :a")
                .param("a", id)
                .query(String.class)
                .single())
        .contains("todavía no envió ninguna ubicación")
        .contains("El celular sí está conectado");
    assertThat(
            jdbc.sql("SELECT count(*) FROM bitacora WHERE accion = 'AGENTE_SIN_UBICACION'")
                .query(Integer.class)
                .single())
        .isGreaterThanOrEqualTo(1);

    // Está en el panel, y la cuenta la da aparte para el pitido de la consola (D250).
    Respuesta panel = ejecutar(get("/api/v1/fuera-de-puesto").cookie(admin));
    String suya = "$.alertas[?(@.agente == 'Sin Senal, Prueba')]";
    assertThat(panel.<List<String>>json(suya + ".tipo")).containsExactly("SIN_UBICACION");
    assertThat(panel.<List<String>>json(suya + ".estado")).containsExactly("SIN_ATENDER");
    assertThat(panel.<Integer>json("$.minutosSinSenal")).isEqualTo(10);
    Respuesta cuenta = ejecutar(get("/api/v1/reportes/alarmas/cuenta").cookie(admin));
    assertThat(cuenta.<Integer>json("$.ubicacion")).isGreaterThanOrEqualTo(1);
    assertThat(cuenta.<Integer>json("$.sinAtender"))
        .isGreaterThanOrEqualTo(cuenta.<Integer>json("$.ubicacion"));

    // Vuelve a llegar una ubicación: la alerta anota la hora y, sin atender, se cierra sola.
    Respuesta r = enviar(secreto, lectura(UUID.randomUUID().toString(), 10, 8, 5_000L, false));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(contar(suyas + " AND regreso_en IS NOT NULL AND fin IS NOT NULL", id)).isEqualTo(1);
    panel = ejecutar(get("/api/v1/fuera-de-puesto").cookie(admin));
    assertThat(panel.<List<String>>json(suya + ".estado")).containsExactly("VOLVIO");
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM bitacora"
                        + " WHERE accion = 'AGENTE_VOLVIO_A_ENVIAR_UBICACION'")
                .query(Integer.class)
                .single())
        .isGreaterThanOrEqualTo(1);
    // Con la ubicación llegando, la revisión no abre nada.
    fueraDeZona.revisarSinUbicacion(reloj.instant());
    assertThat(contar(suyas, id)).isEqualTo(1);

    // Se pierde otra vez (la última llegó hace 15 minutos): alerta nueva.
    jdbc.sql(
            "UPDATE estado_agente_actual SET hora_ultima_lectura = now() - interval '15 minutes',"
                + " actualizado_en = now() - interval '15 minutes' WHERE agente_id = :a")
        .param("a", id)
        .update();
    fueraDeZona.revisarSinUbicacion(reloj.instant());
    assertThat(contar(suyas, id)).isEqualTo(2);
    long nueva =
        jdbc.sql(
                "SELECT id FROM alerta WHERE tipo = 'SIN_UBICACION' AND agente_id = :a"
                    + " AND fin IS NULL")
            .param("a", id)
            .query(Long.class)
            .single();
    assertThat(
            jdbc.sql("SELECT detalle FROM alerta WHERE id = :id")
                .param("id", nueva)
                .query(String.class)
                .single())
        .contains("no envía su ubicación desde las");
    // Se atiende con una nota. Sigue sin señal, pero ya no insiste.
    Respuesta atendida =
        ejecutar(
            post("/api/v1/fuera-de-puesto/alertas/" + nueva + "/atender")
                .cookie(admin)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"nota\":\"Se le llamó: su celular se quedó sin batería\"}"));
    assertThat(atendida.estado()).as(atendida.cuerpo()).isEqualTo(200);
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM bitacora"
                        + " WHERE accion = 'ALERTA_SIN_UBICACION_ATENDIDA'")
                .query(Integer.class)
                .single())
        .isGreaterThanOrEqualTo(1);
    fueraDeZona.revisarSinUbicacion(reloj.instant());
    assertThat(contar(suyas, id)).isEqualTo(2);
    // Cuando vuelve la señal queda anotado, y si se pierde de nuevo vuelve a alertar.
    enviar(secreto, lectura(UUID.randomUUID().toString(), 12, 8, 2_000L, false));
    assertThat(contar(suyas + " AND regreso_en IS NULL", id)).isZero();
  }

  // ---------------------------------------------------------------- auditoría de la app y el GPS

  /** Un retén del turno de ahora, en espera: todavía sin puesto al que ir. */
  void retenEnEspera(long agenteId) {
    Turnos.TurnoOperativo t = turnos.propuesto(reloj.instant());
    jdbc.sql(
            "INSERT INTO asignacion (agente_id, tipo, zona_id, fecha_operativa, turno, inicio, fin)"
                + " SELECT :a, 'RETEN', s.zona_id, :f, :t, :i, :fin FROM sede s"
                + " WHERE s.codigo = :s")
        .param("a", agenteId)
        .param("s", SEDE)
        .param("f", t.fechaOperativa())
        .param("t", t.turno().name())
        .param("i", OffsetDateTime.ofInstant(turnos.inicio(t), ZoneOffset.UTC))
        .param("fin", OffsetDateTime.ofInstant(turnos.fin(t), ZoneOffset.UTC))
        .update();
  }

  /** Una lectura guardada directamente, a esos metros al norte de la sede y con esa hora. */
  void lecturaGuardada(long agenteId, double metros, Instant hora) {
    double[] p = sede();
    jdbc.sql(
            "INSERT INTO lectura_ubicacion (uuid, agente_id, latitud, longitud, precision_m,"
                + " hora_celular, hora_recepcion, origen) VALUES (gen_random_uuid(), :a, :lat,"
                + " :lon, 8, :h, :h, 'SIMULADOR')")
        .param("a", agenteId)
        .param("lat", p[0] + Math.toDegrees(metros / Geo.RADIO_TIERRA_M))
        .param("lon", p[1])
        .param("h", OffsetDateTime.ofInstant(hora, ZoneOffset.UTC))
        .update();
  }

  Respuesta mapa(Cookie quien) throws Exception {
    Respuesta r = ejecutar(get("/api/v1/mapa/agentes").cookie(quien));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    return r;
  }

  @Test
  @DisplayName(
      "Hallazgo 221: dos lecturas fuera separadas por más de la ventana (15 minutos) no son"
          + " seguidas: no abren la alerta ni dejan al celular enviando cada 30 s; con 2 minutos"
          + " entre ellas, sí alertan")
  void fueraSeguidasTambienEnElTiempo() throws Exception {
    esperarLejosDelCambioDeTurno();
    Cookie admin = admin();
    long id = agente("49309061", "Rebote De Antena");
    titular(id);
    String secreto = celular(admin, id, "49309061", true);
    String alertas = "SELECT count(*) FROM alerta WHERE tipo = 'FUERA_GEOCERCA' AND agente_id = :a";
    String cuenta =
        "SELECT lecturas_fuera_consecutivas FROM estado_agente_actual WHERE agente_id = :a";

    // La ventana está en Configuración: 15 minutos, entre 5 y 120.
    assertThat(
            jdbc.sql(
                    "SELECT valor || '/' || minimo || '/' || maximo FROM configuracion"
                        + " WHERE clave = 'gps.fuera_ventana_min'")
                .query(String.class)
                .single())
        .isEqualTo("15/5/120");

    // Llega a su puesto y una lectura rebota fuera: una sola no alerta; el celular confirma pronto.
    enviar(secreto, lectura(UUID.randomUUID().toString(), 10, 8, 290_000L, false));
    Respuesta r = enviar(secreto, lectura(UUID.randomUUID().toString(), 300, 8, 280_000L, false));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(r.<Integer>json("$.recibido.intervaloSeg")).isEqualTo(30);
    assertThat(contar(cuenta, id)).isEqualTo(1);
    // Se guarda la hora REAL de esa lectura fuera (cuando se tomó, no cuando llegó).
    assertThat(
            contar(
                "SELECT count(*) FROM estado_agente_actual WHERE agente_id = :a"
                    + " AND fuera_ultima_en BETWEEN now() - interval '300 seconds'"
                    + " AND now() - interval '260 seconds'",
                id))
        .isEqualTo(1);

    // La prueba no puede esperar: se deja esa lectura fuera como tomada 20 minutos antes (el
    // rebote de las 08:10)...
    jdbc.sql(
            "UPDATE estado_agente_actual SET fuera_ultima_en = fuera_ultima_en"
                + " - interval '20 minutes' WHERE agente_id = :a")
        .param("a", id)
        .update();
    // ...toda la mañana llegan lecturas imprecisas, que no suman ni reinician la cuenta (D246)...
    List<String> imprecisas = new ArrayList<>();
    for (int i = 0; i < 20; i++) {
      imprecisas.add(lectura(UUID.randomUUID().toString(), 300, 90, 270_000L - 5_000L * i, false));
    }
    r = enviar(secreto, imprecisas.toArray(new String[0]));
    assertThat(r.<Integer>json("$.recibido.aceptadas")).as(r.cuerpo()).isEqualTo(20);
    assertThat(contar(cuenta, id)).isEqualTo(1);
    // ...y el celular ya volvió al intervalo normal (antes seguía cada 30 s todo el turno).
    assertThat(r.<Integer>json("$.recibido.intervaloSeg")).isEqualTo(120);

    // Otro rebote (el de las 11:40). Antes era «la segunda seguida» y abría la alerta.
    r = enviar(secreto, lectura(UUID.randomUUID().toString(), 310, 8, 130_000L, false));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(contar(alertas, id)).isZero();
    assertThat(contar(cuenta, id)).as("la cuenta empieza de nuevo").isEqualTo(1);
    assertThat(r.<Integer>json("$.recibido.intervaloSeg")).as("confirma pronto").isEqualTo(30);

    // Una salida de verdad: otra lectura fuera 2 minutos después. Ahora sí alerta.
    r = enviar(secreto, lectura(UUID.randomUUID().toString(), 320, 8, 10_000L, false));
    assertThat(contar(cuenta, id)).isEqualTo(2);
    assertThat(contar(alertas, id)).isEqualTo(1);
    assertThat(r.<Integer>json("$.recibido.intervaloSeg")).isEqualTo(60);

    // Vuelve a su puesto: la cuenta y su hora se borran.
    enviar(secreto, lectura(UUID.randomUUID().toString(), 10, 8, 2_000L, false));
    assertThat(
            contar(
                "SELECT count(*) FROM estado_agente_actual WHERE agente_id = :a"
                    + " AND lecturas_fuera_consecutivas = 0 AND fuera_ultima_en IS NULL",
                id))
        .isEqualTo(1);
  }

  @Test
  @DisplayName(
      "Hallazgo 225: con el contador de lecturas fuera en el límite de la columna (32 767), la"
          + " siguiente lectura fuera se acepta igual; el contador queda en el tope (1000)")
  void elContadorDeFueraNoSeDesborda() throws Exception {
    esperarSiSeAbreLaVentana(turnos, reloj);
    Cookie admin = admin();
    long id = agente("49309062", "Contador Lleno");
    titular(id);
    String secreto = celular(admin, id, "49309062", true);
    String cuenta =
        "SELECT lecturas_fuera_consecutivas FROM estado_agente_actual WHERE agente_id = :a";

    // Una sede con el punto corrido: el agente siempre sale «fuera» y nunca «dentro».
    Respuesta r = enviar(secreto, lectura(UUID.randomUUID().toString(), 300, 8, 60_000L, false));
    assertThat(r.<Integer>json("$.recibido.aceptadas")).as(r.cuerpo()).isEqualTo(1);
    assertThat(contar(cuenta, id)).isEqualTo(1);
    // Así quedaba a los pocos meses.
    jdbc.sql(
            "UPDATE estado_agente_actual SET lecturas_fuera_consecutivas = 32767"
                + " WHERE agente_id = :a")
        .param("a", id)
        .update();

    // Antes: la base rechazaba el 32 768, el envío entero fallaba y el celular lo repetía sin fin.
    r = enviar(secreto, lectura(UUID.randomUUID().toString(), 310, 8, 30_000L, false));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(r.<Integer>json("$.recibido.aceptadas")).isEqualTo(1);
    assertThat(contar(cuenta, id)).isEqualTo(1000);
    r = enviar(secreto, lectura(UUID.randomUUID().toString(), 310, 8, 10_000L, false));
    assertThat(r.<Integer>json("$.recibido.aceptadas")).isEqualTo(1);
    assertThat(contar(cuenta, id)).isEqualTo(1000);
    assertThat(contar("SELECT count(*) FROM lectura_ubicacion WHERE agente_id = :a", id))
        .isEqualTo(3);
  }

  @Test
  @DisplayName(
      "Hallazgo 292: la del GPS que llega segundos después de una de la red muy corrida es confiable"
          + " y mueve el punto; los saltos de muchos kilómetros se siguen marcando")
  void laDelGpsNoSeComparaConLaDeLaRed() throws Exception {
    esperarSiSeAbreLaVentana(turnos, reloj);
    Cookie admin = admin();
    long id = agente("49309071", "Wifi Mudado");
    titular(id);
    String secreto = celular(admin, id, "49309071", true);
    String filtro = "$.agentes[?(@.agente == 'Wifi Mudado, Prueba')]";

    // La red lo ubica a 1500 m diciendo ±20 m; a los 16 segundos el GPS da la buena, a 5 m.
    enviar(secreto, lectura(UUID.randomUUID().toString(), 1500, 20, 76_000L, false, "network"));
    String buena = UUID.randomUUID().toString();
    Respuesta e = enviar(secreto, lectura(buena, 5, 8, 60_000L, false));
    assertThat(e.<Integer>json("$.recibido.aceptadas")).as(e.cuerpo()).isEqualTo(1);
    // Antes: más de 300 km/h contra la de la red, «salto imposible», y el punto no se movía.
    assertThat(salto(buena)).isFalse();
    Respuesta r = mapa(admin);
    assertThat(r.<List<String>>json(filtro + ".estado")).containsExactly("EN_PUESTO");
    assertThat(r.<List<Double>>json(filtro + ".distanciaM").get(0)).isBetween(4.0, 6.0);
    assertThat(r.<List<Boolean>>json(filtro + ".confiable")).containsExactly(true);

    // El margen es para el error de la red, no para cualquier cosa: con la de la red en la sede,
    // una
    // del GPS a 14 km pocos segundos después sigue siendo un salto.
    enviar(secreto, lectura(UUID.randomUUID().toString(), 10, 20, 45_000L, false, "network"));
    String disparate = UUID.randomUUID().toString();
    enviar(secreto, lectura(disparate, 14_000, 30, 40_000L, false));
    assertThat(salto(disparate)).isTrue();
    // Lo de siempre: 14 km en 30 segundos entre dos del GPS no puede ser; y una de la red se sigue
    // comparando con la última confiable, sea del GPS o no.
    enviar(secreto, lectura(UUID.randomUUID().toString(), 6, 8, 35_000L, false));
    String lejos = UUID.randomUUID().toString();
    enviar(secreto, lectura(lejos, 14_000, 8, 30_000L, false));
    assertThat(salto(lejos)).isTrue();
    String redLejos = UUID.randomUUID().toString();
    enviar(secreto, lectura(redLejos, 14_000, 20, 20_000L, false, "network"));
    assertThat(salto(redLejos)).isTrue();
  }

  private boolean salto(String uuid) {
    return jdbc.sql("SELECT salto_imposible FROM lectura_ubicacion WHERE uuid = CAST(:u AS uuid)")
        .param("u", uuid)
        .query(Boolean.class)
        .single();
  }

  @Test
  @DisplayName(
      "Hallazgos 223 y 224: una lectura imprecisa más nueva (±180 m, a 260 m) no mueve el punto del"
          + " mapa ni lo pone rojo: el punto sigue en la última confiable y la nueva va aparte,"
          + " sin tocar lo guardado; en el borde de la geocerca el estado es «por confirmar»")
  void elMapaNoSaltaConUnaLecturaImprecisa() throws Exception {
    esperarSiSeAbreLaVentana(turnos, reloj);
    Cookie admin = admin();
    long id = agente("49309063", "Salto De Antena");
    titular(id);
    String secreto = celular(admin, id, "49309063", true);
    String filtro = "$.agentes[?(@.agente == 'Salto De Antena, Prueba')]";
    String enTablero = "$.sedes[*].puestos[?(@.agente == 'Salto De Antena, Prueba')].gps";
    double[] p = sede();
    double lat10 = p[0] + Math.toDegrees(10 / Geo.RADIO_TIERRA_M);
    double lat260 = p[0] + Math.toDegrees(260 / Geo.RADIO_TIERRA_M);

    // Una lectura confiable del GPS dentro de la geocerca y, después, una imprecisa de la red.
    enviar(secreto, lectura(UUID.randomUUID().toString(), 10, 8, 60_000L, false));
    String imprecisa = UUID.randomUUID().toString();
    Respuesta e = enviar(secreto, lectura(imprecisa, 260, 180, 50_000L, false, "network"));
    assertThat(e.<Integer>json("$.recibido.aceptadas")).as(e.cuerpo()).isEqualTo(1);

    // El mapa recibe las dos. Antes: una sola, la imprecisa, «fuera de rango» (260 m > 240 m).
    Respuesta r = mapa(admin);
    assertThat(r.<List<String>>json(filtro + ".estado")).containsExactly("EN_PUESTO");
    assertThat(r.<List<Double>>json(filtro + ".latitud").get(0)).isCloseTo(lat10, within(1e-6));
    assertThat(r.<List<Double>>json(filtro + ".precisionM").get(0)).isEqualTo(8.0);
    assertThat(r.<List<Double>>json(filtro + ".distanciaM").get(0)).isBetween(9.0, 11.0);
    assertThat(r.<List<Boolean>>json(filtro + ".confiable")).containsExactly(true);
    assertThat(r.<List<Integer>>json(filtro + ".minutos")).as("su hora real").containsExactly(1);
    assertThat(r.<List<Double>>json(filtro + ".reciente.latitud").get(0))
        .isCloseTo(lat260, within(1e-6));
    assertThat(r.<List<Double>>json(filtro + ".reciente.longitud").get(0))
        .isCloseTo(p[1], within(1e-6));
    assertThat(r.<List<Double>>json(filtro + ".reciente.precisionM")).containsExactly(180.0);
    assertThat(r.<List<Boolean>>json(filtro + ".reciente.aproximada")).containsExactly(true);
    // «Sedes y relevos» dice lo mismo.
    Respuesta t = ejecutar(get("/api/v1/tablero").cookie(admin));
    assertThat(t.estado()).as(t.cuerpo()).isEqualTo(200);
    assertThat(t.<List<String>>json(enTablero + ".estado")).containsExactly("EN_PUESTO");
    assertThat(t.<List<Double>>json(enTablero + ".reciente.precisionM")).containsExactly(180.0);
    // La lectura imprecisa sigue guardada tal como la mandó el celular (regla 2).
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM lectura_ubicacion WHERE uuid = CAST(:u AS uuid)"
                        + " AND baja_confianza AND precision_m = 180 AND proveedor = 'network'"
                        + " AND abs(latitud - CAST(:lat AS numeric)) < 0.000002"
                        + " AND abs(longitud - CAST(:lon AS numeric)) < 0.000002")
                .param("u", imprecisa)
                .param("lat", lat260)
                .param("lon", p[1])
                .query(Integer.class)
                .single())
        .isEqualTo(1);

    // Hallazgo 224: del GPS y confiable, pero a 85 m con ±45 m (radio 80 m) puede estar dentro.
    // Antes: «en tránsito» (ámbar). Ahora: por confirmar, igual que para la alerta (D246).
    String borde = UUID.randomUUID().toString();
    enviar(secreto, lectura(borde, 85, 45, 30_000L, false));
    r = mapa(admin);
    assertThat(r.<List<String>>json(filtro + ".estado")).containsExactly("POR_CONFIRMAR");
    assertThat(r.<List<Boolean>>json(filtro + ".confiable")).containsExactly(true);
    assertThat(r.<List<Object>>json(filtro + ".reciente")).containsExactly((Object) null);
    t = ejecutar(get("/api/v1/tablero").cookie(admin));
    assertThat(t.<List<String>>json(enTablero + ".estado")).containsExactly("POR_CONFIRMAR");
    // Fuera con certeza (140 m con ±15 m): en tránsito, como siempre.
    enviar(secreto, lectura(UUID.randomUUID().toString(), 140, 15, 10_000L, false));
    r = mapa(admin);
    assertThat(r.<List<String>>json(filtro + ".estado")).containsExactly("EN_TRANSITO");
    // El estado nuevo es solo de pantalla: la lectura del borde se guardó como siempre, con la
    // clasificación de la geocerca («en tránsito») y sin marcarla de baja confianza.
    assertThat(
            jdbc.sql(
                    "SELECT estado || '/' || baja_confianza FROM lectura_ubicacion"
                        + " WHERE uuid = CAST(:u AS uuid)")
                .param("u", borde)
                .query(String.class)
                .single())
        .isEqualTo("EN_TRANSITO/false");
    assertThat(
            contar(
                "SELECT count(*) FROM estado_agente_actual WHERE agente_id = :a"
                    + " AND estado_gps = 'EN_TRANSITO'",
                id))
        .isEqualTo(1);
  }

  @Test
  @DisplayName(
      "Hallazgo 227: los retenes en espera no cuentan como «todavía no mandaron su ubicación»: van"
          + " aparte; y un retén en espera con una lectura vieja sigue «en espera», no «sin señal»")
  void losRetenesEnEsperaVanAparte() throws Exception {
    esperarLejosDelCambioDeTurno();
    Cookie admin = admin();
    Respuesta r = mapa(admin);
    int sinAntes = r.<Integer>json("$.sinUbicacion");
    int retenesAntes = r.<Integer>json("$.retenesEnEspera");

    long callado = agente("49309064", "Titular Callado");
    titular(callado);
    long uno = agente("49309065", "Reten Espera Uno");
    retenEnEspera(uno);
    long dos = agente("49309066", "Reten Espera Dos");
    retenEnEspera(dos);

    // Antes: los tres sumaban a «todavía no mandaron su ubicación» y tapaban al titular.
    r = mapa(admin);
    assertThat(r.<Integer>json("$.sinUbicacion")).isEqualTo(sinAntes + 1);
    assertThat(r.<Integer>json("$.retenesEnEspera")).isEqualTo(retenesAntes + 2);
    assertThat(r.<List<Object>>json("$.agentes[?(@.tipo == 'RETEN' && @.estado == 'SIN_SENAL')]"))
        .isEmpty();

    // Un retén en espera con una lectura de hace 8 minutos: se ve dónde estuvo, «en espera».
    lecturaGuardada(dos, 500, reloj.instant().minusSeconds(480));
    r = mapa(admin);
    String delReten = "$.agentes[?(@.agente == 'Reten Espera Dos, Prueba')]";
    assertThat(r.<List<String>>json(delReten + ".estado")).containsExactly("EN_ESPERA");
    assertThat(r.<List<Integer>>json(delReten + ".minutos")).containsExactly(8);
    assertThat(r.<Integer>json("$.retenesEnEspera")).isEqualTo(retenesAntes + 1);
    assertThat(r.<Integer>json("$.sinUbicacion")).isEqualTo(sinAntes + 1);
  }

  @Test
  @DisplayName(
      "Hallazgo 226: el mapa no muestra la ubicación que alguien envió antes de su turno sin haber"
          + " llegado (sigue guardada y «Sedes y relevos» la sigue viendo); con la llegada"
          + " registrada, sí")
  void elMapaNoMuestraLoEnviadoAntesDelTurnoSinLlegar() throws Exception {
    esperarLejosDelCambioDeTurno();
    Cookie admin = admin();
    long id = agente("49309067", "Antes De Turno");
    long relevo = titular(id);
    String filtro = "$.agentes[?(@.agente == 'Antes De Turno, Prueba')]";
    Instant inicio = turnos.inicio(turnos.propuesto(reloj.instant()));

    // Tocó «Reportar mi llegada» media hora antes de su turno, lejos de la sede (D265).
    lecturaGuardada(id, 400, inicio.minus(java.time.Duration.ofMinutes(30)));

    // Su turno ya empezó y no ha llegado: antes el mapa lo pintaba donde estaba entonces.
    int sinAntes = mapa(admin).<Integer>json("$.sinUbicacion");
    Respuesta r = mapa(admin);
    assertThat(r.<List<Object>>json(filtro)).isEmpty();
    assertThat(sinAntes).as("cuenta como «todavía no mandó su ubicación»").isPositive();
    // La lectura sigue guardada y «Sedes y relevos» la sigue teniendo en cuenta.
    assertThat(contar("SELECT count(*) FROM lectura_ubicacion WHERE agente_id = :a", id))
        .isEqualTo(1);
    Respuesta t = ejecutar(get("/api/v1/tablero").cookie(admin));
    assertThat(t.estado()).as(t.cuerpo()).isEqualTo(200);
    List<Integer> minutos =
        t.json("$.sedes[*].puestos[?(@.agente == 'Antes De Turno, Prueba')].gps.minutos");
    assertThat(minutos).hasSize(1).doesNotContainNull();

    // Una lectura de su turno (desde 10 minutos antes del inicio) sí se muestra aunque no llegue.
    lecturaGuardada(id, 350, reloj.instant().minusSeconds(20));
    r = mapa(admin);
    assertThat(r.<List<Double>>json(filtro + ".distanciaM").get(0)).isBetween(345.0, 355.0);

    // Con la llegada registrada, las de antes del turno también cuentan (D265).
    long otro = agente("49309068", "Antes Y Llego");
    long suRelevo = titular(otro);
    lecturaGuardada(otro, 15, inicio.minus(java.time.Duration.ofMinutes(30)));
    String delOtro = "$.agentes[?(@.agente == 'Antes Y Llego, Prueba')]";
    assertThat(mapa(admin).<List<Object>>json(delOtro)).isEmpty();
    enServicioDesdeHace(suRelevo, 1);
    assertThat(mapa(admin).<List<Object>>json(delOtro)).hasSize(1);
    assertThat(relevo).isNotEqualTo(suRelevo);
  }

  /** Un cambio que la base no deja hacer a nadie (atrasar una hora), solo para la prueba. */
  static void comoSiFueraAntes(String sql) throws Exception {
    var r =
        PG.execInContainer(
            "psql",
            "-v",
            "ON_ERROR_STOP=1",
            "-U",
            PG.getUsername(),
            "-d",
            "cecom",
            "-c",
            "SET session_replication_role = replica; " + sql);
    assertThat(r.getExitCode()).as(r.getStderr()).isZero();
  }

  @Test
  @DisplayName(
      "Hallazgo 300: el mapa dice quiénes todavía no mandaron su ubicación y por qué, con lo que el"
          + " servidor ya sabe de su app, sin DNI, código ni coordenadas; el número es el de la"
          + " lista")
  void quienesTodaviaNoMandaronSuUbicacion() throws Exception {
    esperarLejosDelCambioDeTurno();
    Cookie admin = admin();
    String bien = "{\"celular\":{\"gpsActivo\":true,\"permiso\":\"PRECISA\"}}";
    String lecturas = "/api/app/v1/lecturas";

    titular(agente("49309171", "Motivo Sin App"));
    long pendiente = agente("49309172", "Motivo Pendiente");
    titular(pendiente);
    String ruta = "/api/v1/personal/agentes/%d/app/codigo";
    Respuesta codigo =
        ejecutar(post(ruta.formatted(pendiente)).cookie(admin).with(csrf())); // sin usar
    assertThat(codigo.estado()).isEqualTo(200);
    long vencido = agente("49309173", "Motivo Vencido");
    titular(vencido);
    assertThat(ejecutar(post(ruta.formatted(vencido)).cookie(admin).with(csrf())).estado())
        .isEqualTo(200);
    comoSiFueraAntes(
        "UPDATE app_activacion SET creado_en = now() - interval '2 days',"
            + " vence_en = now() - interval '1 day' WHERE agente_id = "
            + vencido);
    long sinRespuesta = agente("49309174", "Motivo Sin Respuesta");
    titular(sinRespuesta);
    celular(admin, sinRespuesta, "49309174", false);
    long noAcepta = agente("49309175", "Motivo No Acepta");
    titular(noAcepta);
    String secreto = celular(admin, noAcepta, "49309175", true);
    app("/api/app/v1/consentimiento", secreto, "{\"version\":\"0.1\",\"aceptado\":false}");
    long permiso = agente("49309176", "Motivo Permiso");
    titular(permiso);
    Respuesta r =
        app(
            lecturas,
            celular(admin, permiso, "49309176", true),
            "{\"celular\":{\"gpsActivo\":false,\"permiso\":\"APROXIMADA\"}}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    long gps = agente("49309177", "Motivo Gps");
    titular(gps);
    app(
        lecturas,
        celular(admin, gps, "49309177", true),
        "{\"celular\":{\"gpsActivo\":false,\"permiso\":\"PRECISA\"}}");
    // Ayer informó el GPS apagado y desde entonces no se conecta: eso ya no dice cómo está hoy.
    long ausente = agente("49309178", "Motivo Ausente");
    titular(ausente);
    app(
        lecturas,
        celular(admin, ausente, "49309178", true),
        "{\"celular\":{\"gpsActivo\":false,\"permiso\":\"PRECISA\"}}");
    comoSiFueraAntes(
        "UPDATE app_dispositivo SET registrado_en = now() - interval '3 days',"
            + " ultimo_contacto = now() - interval '1 day',"
            + " estado_en = now() - interval '1 day' WHERE agente_id = "
            + ausente);
    long conectado = agente("49309179", "Motivo Conectado");
    titular(conectado);
    String suSecreto = celular(admin, conectado, "49309179", true);
    // Ellos no van en la lista: un retén en espera y quien sí mandó su ubicación.
    retenEnEspera(agente("49309180", "Motivo Reten"));
    long ubicado = agente("49309181", "Motivo Ubicado");
    titular(ubicado);
    enviar(
        celular(admin, ubicado, "49309181", true),
        lectura(UUID.randomUUID().toString(), 10, 8, 5_000L, false));

    Cookie operador = entrar("OPERADOR", null, "operador.lista" + SERIE.incrementAndGet());
    r = mapa(operador);
    List<String> todos = r.json("$.listaSinUbicacion[*].agente");
    assertThat(r.<Integer>json("$.sinUbicacion")).isEqualTo(todos.size());
    // En la misma sede: el orden es el de los motivos.
    assertThat(todos.stream().filter(n -> n.startsWith("Motivo ")))
        .containsExactly(
            "Motivo Sin App, Prueba",
            "Motivo Pendiente, Prueba",
            "Motivo Vencido, Prueba",
            "Motivo No Acepta, Prueba",
            "Motivo Sin Respuesta, Prueba",
            "Motivo Permiso, Prueba",
            "Motivo Gps, Prueba",
            "Motivo Ausente, Prueba",
            "Motivo Conectado, Prueba");
    assertThat(r.<List<String>>json("$.listaSinUbicacion[?(@.agente =~ /Motivo .*/)].motivo"))
        .containsExactly(
            "SIN_APP",
            "CODIGO_PENDIENTE",
            "CODIGO_VENCIDO",
            "AVISO_POR_REVISAR",
            "AVISO_POR_REVISAR",
            "SIN_PERMISO_PRECISO",
            "GPS_APAGADO",
            "APP_SIN_ABRIR",
            "ENVIO_SIN_EMPEZAR");
    String de = "$.listaSinUbicacion[?(@.agente == '%s, Prueba')]";
    // El administrador, que gestiona al personal, sí ve qué respondió cada uno.
    Respuesta delAdmin = mapa(admin);
    assertThat(delAdmin.<List<String>>json(de.formatted("Motivo Sin Respuesta") + ".motivo"))
        .containsExactly("AVISO_SIN_RESPUESTA");
    assertThat(delAdmin.<List<String>>json(de.formatted("Motivo No Acepta") + ".motivo"))
        .containsExactly("AVISO_NO_ACEPTADO");
    assertThat(r.<List<String>>json(de.formatted("Motivo Sin App") + ".sede").get(0))
        .startsWith(SEDE + " · ");
    assertThat(r.<List<String>>json(de.formatted("Motivo Sin App") + ".zona"))
        .containsExactly(
            jdbc.sql(
                    "SELECT z.codigo FROM sede s JOIN zona z ON z.id = s.zona_id"
                        + " WHERE s.codigo = :s")
                .param("s", SEDE)
                .query(String.class)
                .single());
    assertThat(r.<List<String>>json(de.formatted("Motivo Ausente") + ".ultimoContacto"))
        .containsExactly(
            jdbc.sql(
                    "SELECT to_char(ultimo_contacto AT TIME ZONE 'America/Lima', 'DD/MM HH24:MI')"
                        + " FROM app_dispositivo WHERE agente_id = :a")
                .param("a", ausente)
                .query(String.class)
                .single());
    assertThat(r.<List<Integer>>json(de.formatted("Motivo Conectado") + ".minutos").get(0))
        .isBetween(0, 2);
    // Solo lo necesario: ni DNI, ni código, ni celular, ni coordenadas.
    assertThat(r.<List<java.util.Map<String, Object>>>json("$.listaSinUbicacion").get(0).keySet())
        .containsExactlyInAnyOrder(
            "agente", "tipo", "zona", "sede", "motivo", "minutos", "ultimoContacto");
    String sinUsar = codigo.json("$.codigo");
    assertThat(r.cuerpo()).doesNotContain("493091", sinUsar, sinUsar.replace("-", ""));

    // Su celular informa que está todo bien, y sigue sin ubicación: el envío sí empezó.
    assertThat(app(lecturas, suSecreto, bien).estado()).isEqualTo(200);
    r = mapa(operador);
    assertThat(r.<List<String>>json(de.formatted("Motivo Conectado") + ".motivo"))
        .containsExactly("CONECTADA_SIN_UBICACION");
    // Manda su ubicación: sale de la lista y el número baja con ella.
    enviar(suSecreto, lectura(UUID.randomUUID().toString(), 10, 8, 1_000L, false));
    r = mapa(operador);
    assertThat(r.<List<Object>>json(de.formatted("Motivo Conectado"))).isEmpty();
    assertThat(r.<Integer>json("$.sinUbicacion")).isEqualTo(todos.size() - 1);
    assertThat(r.<List<Object>>json("$.listaSinUbicacion")).hasSize(todos.size() - 1);
  }
}
