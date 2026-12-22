package pe.sisol.cecom.integracion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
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
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.asistencia.ServicioAsistencia;
import pe.sisol.cecom.dominio.Geo;
import pe.sisol.cecom.dominio.Turnos;
import pe.sisol.cecom.fuerazona.ServicioFueraDeZona;
import pe.sisol.cecom.operacion.PreparadorDeTurnos;

/**
 * D265: hay sedes que se relevan a las 06:00 o a las 06:30 para el turno de las 07:00. La llegada
 * se puede marcar desde una hora antes y cada llegada libera a uno solo de los que salen. Sistema
 * completo con un PostgreSQL REAL. Agentes ficticios propios (DNI 4931…) y sedes que ninguna otra
 * prueba usa.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class LlegadaTempranaIT extends ConBaseDeDatos {

  static final String CLAVE = "Clave-De-Prueba-88";
  static final String CELULAR =
      "{\"modelo\":\"Redmi Note 12\",\"android\":\"13\",\"app\":\"0.6.12\"}";
  static final AtomicInteger SERIE = new AtomicInteger(4900);

  static final String FUERA =
      "SELECT count(*) FROM alerta WHERE tipo = 'FUERA_GEOCERCA' AND agente_id = :a";
  static final String SIN_SENAL =
      "SELECT count(*) FROM alerta WHERE tipo = 'SIN_UBICACION' AND agente_id = :a";
  static final String SIN_CONFIRMAR =
      "SELECT count(*) FROM alerta WHERE tipo = 'SIN_CONFIRMAR' AND agente_id = :a";
  static final String SALIDAS = "SELECT count(*) FROM salida_por_relevo WHERE agente_id = :a";

  @Autowired MockMvc mvc;
  @Autowired JdbcClient jdbc;
  @Autowired PasswordEncoder codificador;
  @Autowired Turnos turnos;
  @Autowired Clock reloj;
  @Autowired PreparadorDeTurnos preparador;
  @Autowired ServicioFueraDeZona fueraDeZona;
  @Autowired ServicioAsistencia asistencia;

  /** El turno que está por terminar y el que empieza en unos 40 minutos. */
  Turnos.TurnoOperativo termina;

  Turnos.TurnoOperativo empieza;

  /**
   * El cambio de turno queda a unos 40 minutos: menos de una hora, pero lejos de los 10 minutos de
   * siempre. No se mueve el reloj (las ubicaciones valen por su hora real): se mueve el horario de
   * los turnos, solo dentro de esta prueba.
   */
  @BeforeEach
  void cambioDeTurnoEnCuarentaMinutos() {
    Instant ahora = reloj.instant();
    LocalTime cambio = ahora.plus(Duration.ofMinutes(40)).atZone(Turnos.LIMA).toLocalTime();
    LocalTime doce = cambio.getHour() < 12 ? cambio : cambio.minusHours(12);
    LocalTime diurno = doce.truncatedTo(ChronoUnit.MINUTES);
    turnos.usar(Map.of(LocalDate.EPOCH, new Turnos.Horario(diurno, diurno.plusHours(12))));
    termina = turnos.de(ahora);
    empieza = Turnos.siguiente(termina);
    assertThat(Duration.between(ahora, turnos.inicio(empieza)).toSeconds()).isBetween(2340L, 2400L);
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

  Cookie admin() throws Exception {
    String usuario = "admin.antes" + SERIE.incrementAndGet();
    jdbc.sql(
            "INSERT INTO usuario (usuario, nombre, rol_id, hash_clave, debe_cambiar_clave)"
                + " VALUES (:u, 'Persona de Prueba', 1, :h, false)")
        .param("u", usuario)
        .param("h", codificador.encode(CLAVE))
        .update();
    String ip = "10.31." + (SERIE.incrementAndGet() % 250) + ".1";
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
              pedido.setRemoteAddr("10.31.200.1");
              return pedido;
            }));
  }

  Persona persona(Cookie admin, String dni, String apellidos, String sede) throws Exception {
    long id =
        jdbc.sql(
                "INSERT INTO agente (dni, nombres, apellidos, zona_id) VALUES (:d, 'Prueba', :a,"
                    + " (SELECT zona_id FROM sede WHERE codigo = :s)) RETURNING id")
            .param("d", dni)
            .param("a", apellidos)
            .param("s", sede)
            .query(Long.class)
            .single();
    Respuesta c =
        ejecutar(post("/api/v1/personal/agentes/" + id + "/app/codigo").cookie(admin).with(csrf()));
    assertThat(c.estado()).as(c.cuerpo()).isEqualTo(200);
    String codigo = c.json("$.codigo");
    Respuesta a =
        app(
            "/api/app/v1/activar",
            null,
            "{\"dni\":\"" + dni + "\",\"codigo\":\"" + codigo + "\",\"celular\":" + CELULAR + "}");
    assertThat(a.estado()).as(a.cuerpo()).isEqualTo(200);
    String secreto = a.json("$.secreto");
    Respuesta r =
        app("/api/app/v1/consentimiento", secreto, "{\"version\":\"0.2\",\"aceptado\":true}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    return new Persona(id, secreto);
  }

  /** Lo programa como titular de la sede en ese turno, igual que la consola: sin su puesto. */
  long programar(Persona p, String sede, Turnos.TurnoOperativo t) {
    return jdbc.sql(
            "INSERT INTO asignacion (agente_id, tipo, sede_id, zona_id, fecha_operativa, turno,"
                + " inicio, fin) SELECT :a, 'TITULAR', s.id, s.zona_id, :f, :t, :i, :fin"
                + " FROM sede s WHERE s.codigo = :s RETURNING id")
        .param("a", p.id())
        .param("s", sede)
        .param("f", t.fechaOperativa())
        .param("t", t.turno().name())
        .param("i", OffsetDateTime.ofInstant(turnos.inicio(t), ZoneOffset.UTC))
        .param("fin", OffsetDateTime.ofInstant(turnos.fin(t), ZoneOffset.UTC))
        .query(Long.class)
        .single();
  }

  /** Está de turno en el que termina: su llegada quedó validada hace horas. */
  void deTurno(Persona p, String sede) {
    jdbc.sql(
            "INSERT INTO relevo (asignacion_id, sede_id, fecha_operativa, turno, estado,"
                + " validado_por, validado_en, fase_al_validar) SELECT a.id, a.sede_id,"
                + " a.fecha_operativa, a.turno, 'VALIDADO',"
                + " (SELECT min(id) FROM usuario WHERE rol_id = 1), a.inicio, 1"
                + " FROM asignacion a WHERE a.id = :a")
        .param("a", programar(p, sede, termina))
        .update();
  }

  /** Cómo está su puesto del turno que empieza. */
  String puesto(Persona p) {
    return jdbc.sql(
            "SELECT r.estado FROM relevo r JOIN asignacion a ON a.id = r.asignacion_id"
                + " WHERE a.agente_id = :a AND a.fecha_operativa = :f AND a.turno = :t")
        .param("a", p.id())
        .param("f", empieza.fechaOperativa())
        .param("t", empieza.turno().name())
        .query(String.class)
        .single();
  }

  /** Una ubicación del GPS a esos metros al norte de la sede, tomada hace edadMs. */
  String lectura(String sede, double metros, long edadMs) {
    double[] p =
        jdbc.sql("SELECT latitud, longitud FROM sede WHERE codigo = :s")
            .param("s", sede)
            .query((rs, n) -> new double[] {rs.getDouble(1), rs.getDouble(2)})
            .single();
    return String.format(
        Locale.ROOT,
        "{\"uuid\":\"%s\",\"latitud\":%.6f,\"longitud\":%.6f,\"precision\":8.0,\"bateria\":77,"
            + "\"horaCelular\":\"%s\",\"edadMs\":%d,\"secuencia\":%d,\"simulada\":false,"
            + "\"proveedor\":\"gps\"}",
        UUID.randomUUID(),
        p[0] + Math.toDegrees(metros / Geo.RADIO_TIERRA_M),
        p[1],
        reloj.instant().minusMillis(edadMs),
        edadMs,
        SERIE.incrementAndGet());
  }

  Respuesta enviar(Persona p, String lectura) throws Exception {
    Respuesta r = app("/api/app/v1/lecturas", p.secreto(), "{\"lecturas\":[" + lectura + "]}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    return r;
  }

  /** Se va de la sede: dos ubicaciones seguidas lejos de ella. Devuelve la última respuesta. */
  Respuesta seVa(Persona p, String sede) throws Exception {
    enviar(p, lectura(sede, 400, 0));
    return enviar(p, lectura(sede, 410, 0));
  }

  /** Toca «Reportar mi llegada». */
  String llegada(Persona p) throws Exception {
    Respuesta r = app("/api/app/v1/llegada", p.secreto(), null);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    return r.json("$.codigo");
  }

  /** Lo que ve la app al abrirse. */
  Respuesta inicio(Persona p) throws Exception {
    Respuesta r =
        ejecutar(
            get("/api/app/v1/inicio")
                .header("Authorization", "Bearer " + p.secreto())
                .with(
                    pedido -> {
                      pedido.setRemoteAddr("10.31.200.1");
                      return pedido;
                    }));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    return r;
  }

  /** Su estado en el mapa de la consola; vacío si no aparece. */
  List<String> enElMapa(Cookie admin, String apellidos) throws Exception {
    Respuesta r = ejecutar(get("/api/v1/mapa/agentes").cookie(admin));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    return r.json("$.agentes[?(@.agente == '" + apellidos + ", Prueba')].estado");
  }

  /** Envía una emergencia con su ubicación; devuelve si quedó como enviada en su turno. */
  boolean emergenciaEnSuTurno(Persona p) throws Exception {
    UUID uuid = UUID.randomUUID();
    Instant ahora = reloj.instant();
    Respuesta r =
        app(
            "/api/app/v1/emergencia",
            p.secreto(),
            String.format(
                Locale.ROOT,
                "{\"uuid\":\"%s\",\"texto\":\"Prueba\",\"horaCelular\":\"%s\",\"ubicacion\":{"
                    + "\"latitud\":-12.05,\"longitud\":-77.03,\"precisionM\":9.0,"
                    + "\"horaToma\":\"%s\",\"proveedor\":\"gps\",\"simulada\":false}}",
                uuid,
                ahora,
                ahora));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    return jdbc.sql(
            "SELECT u.en_turno FROM emergencia_ubicacion u JOIN novedad n ON n.id = u.novedad_id"
                + " WHERE n.uuid = :u")
        .param("u", uuid)
        .query(Boolean.class)
        .single();
  }

  int contar(String sql, Persona p) {
    return jdbc.sql(sql).param("a", p.id()).query(Integer.class).single();
  }

  // ---------------------------------------------------------------- pruebas

  @Test
  @DisplayName(
      "D265: 40 minutos antes del turno ya se puede marcar la llegada; quien sale se va sin alerta"
          + " y el sistema deja de seguir su ubicación")
  void llegaAntesYLiberaAQuienSale() throws Exception {
    Cookie admin = admin();
    Persona sale = persona(admin, "49310001", "Sale Temprano", "S10");
    Persona entra = persona(admin, "49310002", "Entra Temprano", "S10");
    deTurno(sale, "S10");
    enviar(sale, lectura("S10", 10, 60_000));
    programar(entra, "S10", empieza);

    // El servidor crea solo el puesto del turno que empieza: la app ya puede mostrar el botón.
    preparador.revisar();
    Respuesta i = inicio(entra);
    assertThat(i.<String>json("$.turno.estado")).isEqualTo("PROXIMO");
    assertThat(i.<String>json("$.turno.llegada")).isEqualTo("PENDIENTE");
    assertThat(i.<Object>json("$.asistencia")).isNotNull();

    // Toca el botón cuando todavía viene en camino: se mide esa ubicación, pero no se le sigue
    // (regla 8), no aparece en el mapa y no cuenta como que salió de su puesto.
    Respuesta r = enviar(entra, lectura("S10", 400, 200_000));
    assertThat(r.<Integer>json("$.recibido.aceptadas")).isEqualTo(1);
    assertThat(r.<Boolean>json("$.recibido.seguir")).isFalse();
    assertThat(r.<Object>json("$.recibido.finTurno")).isNull();
    assertThat(llegada(entra)).isEqualTo("FUERA");
    assertThat(enElMapa(admin, "Entra Temprano")).isEmpty();

    // Ya en la sede, la llegada queda registrada y su celular envía hasta que termine su turno.
    r = enviar(entra, lectura("S10", 10, 0));
    assertThat(r.<String>json("$.llegada.codigo")).isEqualTo("DENTRO");
    assertThat(puesto(entra)).isEqualTo("VALIDADO");
    i = inicio(entra);
    assertThat(i.<String>json("$.turno.llegada")).isEqualTo("REGISTRADA");
    assertThat(i.<Object>json("$.asistencia")).as("no tiene nada que confirmar").isNull();
    r = enviar(entra, lectura("S10", 12, 0));
    assertThat(r.<Boolean>json("$.recibido.seguir")).isTrue();
    assertThat(r.<String>json("$.recibido.finTurno")).isEqualTo(turnos.fin(empieza).toString());
    assertThat(enElMapa(admin, "Entra Temprano")).containsExactly("EN_PUESTO");

    // Quien sale se va: ya llegó su relevo, así que no hay alerta y su turno terminó para él.
    assertThat(enElMapa(admin, "Sale Temprano")).containsExactly("EN_PUESTO");
    r = seVa(sale, "S10");
    assertThat(r.<Boolean>json("$.recibido.seguir")).isFalse();
    assertThat(contar(FUERA, sale)).isZero();
    assertThat(contar(SALIDAS, sale)).isEqualTo(1);
    assertThat(
            contar(
                "SELECT count(*) FROM bitacora WHERE accion = 'AGENTE_RELEVADO'"
                    + " AND origen = 'SISTEMA' AND detalle ->> 'agente_id' = CAST(:a AS text)",
                sale))
        .isEqualTo(1);
    assertThat(enElMapa(admin, "Sale Temprano")).isEmpty();
    assertThat(inicio(sale).<Object>json("$.turno")).isNull();

    // Lo que su celular envíe camino a su casa no se guarda (regla 8).
    r = enviar(sale, lectura("S10", 420, 0));
    assertThat(r.<Integer>json("$.recibido.aceptadas")).isZero();
    assertThat(r.<Integer>json("$.recibido.descartadas")).isEqualTo(1);
    assertThat(contar("SELECT count(*) FROM lectura_ubicacion WHERE agente_id = :a", sale))
        .isEqualTo(3);

    // Si pide ayuda antes de la hora, la consola sabe que quien llegó ya está de turno.
    assertThat(emergenciaEnSuTurno(entra)).isTrue();
    assertThat(emergenciaEnSuTurno(sale)).isFalse();
  }

  @Test
  @DisplayName(
      "D265: cada llegada libera a uno solo de los que salen; quien se fue antes de que llegara su"
          + " relevo conserva su alerta y no gasta la llegada")
  void cadaLlegadaLiberaAUnoSolo() throws Exception {
    Cookie admin = admin();
    Persona antes = persona(admin, "49310011", "Se Fue Antes", "S11");
    Persona primero = persona(admin, "49310012", "Sale Primero", "S11");
    Persona segundo = persona(admin, "49310013", "Sale Segundo", "S11");
    Persona callado = persona(admin, "49310014", "Se Quedo Sin Senal", "S11");
    Persona entra = persona(admin, "49310015", "Entra Solo", "S11");
    for (Persona p : List.of(antes, primero, segundo, callado)) {
      deTurno(p, "S11");
      enviar(p, lectura("S11", 10, 60_000));
    }
    programar(entra, "S11", empieza);
    preparador.revisar();

    // Todavía no llega nadie: irse ahora es dejar el puesto.
    seVa(antes, "S11");
    assertThat(contar(FUERA, antes)).isEqualTo(1);

    // Llega uno. Quien se fue antes sigue con su alerta abierta: no se la borra la llegada.
    Respuesta r = enviar(entra, lectura("S11", 10, 0));
    assertThat(r.<String>json("$.llegada.codigo")).isEqualTo("DENTRO");
    enviar(antes, lectura("S11", 400, 0));
    assertThat(contar(FUERA + " AND fin IS NULL", antes)).isEqualTo(1);
    assertThat(contar(SALIDAS, antes)).isZero();

    // Con una llegada sin usar, quien dejó de enviar su ubicación puede haberse ido: no se avisa.
    Instant enUnRato = reloj.instant().plus(Duration.ofMinutes(15));
    fueraDeZona.revisarSinUbicacion(enUnRato);
    assertThat(contar(SIN_SENAL, callado)).isZero();

    // El primero que se va queda libre. El segundo no: no ha llegado nadie más.
    r = seVa(primero, "S11");
    assertThat(r.<Boolean>json("$.recibido.seguir")).isFalse();
    assertThat(contar(FUERA, primero)).isZero();
    assertThat(contar(SALIDAS, primero)).isEqualTo(1);
    r = seVa(segundo, "S11");
    assertThat(r.<Boolean>json("$.recibido.seguir")).isTrue();
    assertThat(contar(FUERA, segundo)).isEqualTo(1);
    assertThat(contar(SALIDAS, segundo)).isZero();
    fueraDeZona.revisarSinUbicacion(enUnRato);
    assertThat(contar(SIN_SENAL, callado)).isEqualTo(1);
  }

  @Test
  @DisplayName(
      "D265: a quien sigue en el turno que empieza no se lo da por llegado una hora antes solo por"
          + " estar en su puesto, y eso no libera a nadie")
  void quienSigueDeTurnoNoLlegaAntes() throws Exception {
    Cookie admin = admin();
    Persona sigue = persona(admin, "49310021", "Sigue De Turno", "S21");
    Persona sale = persona(admin, "49310022", "Sale Sin Relevo", "S21");
    deTurno(sigue, "S21");
    deTurno(sale, "S21");
    programar(sigue, "S21", empieza);
    preparador.revisar();

    Respuesta r = enviar(sigue, lectura("S21", 10, 0));
    assertThat(r.<Object>json("$.llegada")).isNull();
    assertThat(r.<Boolean>json("$.recibido.seguir")).isTrue();
    assertThat(llegada(sigue)).isEqualTo("YA_VALIDADO");
    assertThat(puesto(sigue)).isEqualTo("PENDIENTE");
    assertThat(inicio(sigue).<String>json("$.turno.estado")).isEqualTo("EN_CURSO");

    enviar(sale, lectura("S21", 10, 60_000));
    seVa(sale, "S21");
    assertThat(contar(FUERA, sale)).isEqualTo(1);
    assertThat(contar(SALIDAS, sale)).isZero();
  }

  @Test
  @DisplayName(
      "D265: quien entrega su puesto y entra de turno en otra sede puede marcar allá su llegada"
          + " antes de la hora")
  void entregaYEntraEnOtraSede() throws Exception {
    Cookie admin = admin();
    Persona viaja = persona(admin, "49310031", "Cambia De Sede", "S16");
    Persona entra = persona(admin, "49310032", "Entra En Su Lugar", "S16");
    deTurno(viaja, "S16");
    enviar(viaja, lectura("S16", 10, 200_000));
    programar(viaja, "S24", empieza);
    programar(entra, "S16", empieza);
    preparador.revisar();
    Respuesta r = enviar(entra, lectura("S16", 10, 0));
    assertThat(r.<String>json("$.llegada.codigo")).isEqualTo("DENTRO");

    // Se va a la otra sede. Con dos ubicaciones fuera de la primera queda claro que la entregó;
    // esas dos se midieron con el puesto que dejaba, así que todavía no prueban su llegada.
    enviar(viaja, lectura("S24", 10, 0));
    r = enviar(viaja, lectura("S24", 12, 0));
    assertThat(r.<Object>json("$.llegada")).isNull();
    assertThat(contar(FUERA, viaja)).isZero();
    assertThat(contar(SALIDAS, viaja)).isEqualTo(1);

    // Desde ahí su turno es el que empieza: la app le ofrece marcar su llegada a la otra sede.
    Respuesta i = inicio(viaja);
    assertThat(i.<String>json("$.turno.estado")).isEqualTo("PROXIMO");
    assertThat(i.<String>json("$.turno.llegada")).isEqualTo("PENDIENTE");
    r = enviar(viaja, lectura("S24", 11, 0));
    assertThat(r.<String>json("$.llegada.codigo")).isEqualTo("DENTRO");
    assertThat(puesto(viaja)).isEqualTo("VALIDADO");
    r = enviar(viaja, lectura("S24", 10, 0));
    assertThat(r.<Boolean>json("$.recibido.seguir")).isTrue();
    assertThat(enElMapa(admin, "Cambia De Sede")).containsExactly("EN_PUESTO");
  }

  @Test
  @DisplayName(
      "D265: quien marcó su llegada antes de la hora ya responde por el puesto: si deja de enviar"
          + " su ubicación salta «sin señal» y, si se va, salta «salió de su puesto»")
  void quienMarcaYSeVaSeNota() throws Exception {
    Cookie admin = admin();
    Persona marca = persona(admin, "49310051", "Marca Y Se Va", "S17");
    Persona falta = persona(admin, "49310052", "Viene En Camino", "S17");
    programar(marca, "S17", empieza);
    programar(falta, "S17", empieza);
    preparador.revisar();
    Respuesta r = enviar(marca, lectura("S17", 10, 60_000));
    assertThat(r.<String>json("$.llegada.codigo")).isEqualTo("DENTRO");

    // Todavía no pasan los 10 minutos sin ubicación.
    fueraDeZona.revisarSinUbicacion(reloj.instant().plus(Duration.ofMinutes(5)));
    assertThat(contar(SIN_SENAL, marca)).isZero();

    // Pasan, y aún falta para su hora: una sola alerta, aunque la revisión corra cada medio minuto.
    // De quien todavía no llega no se avisa nada.
    Instant enUnRato = reloj.instant().plus(Duration.ofMinutes(15));
    fueraDeZona.revisarSinUbicacion(enUnRato);
    fueraDeZona.revisarSinUbicacion(enUnRato);
    assertThat(contar(SIN_SENAL, marca)).isEqualTo(1);
    assertThat(contar(SIN_SENAL, falta)).isZero();

    // Vuelve la señal, pero ya está lejos: se cierra esa alerta y salta la de salida.
    r = seVa(marca, "S17");
    assertThat(r.<Boolean>json("$.recibido.seguir")).isTrue();
    assertThat(contar(SIN_SENAL + " AND fin IS NOT NULL", marca)).isEqualTo(1);
    assertThat(contar(FUERA, marca)).isEqualTo(1);
    assertThat(contar(SALIDAS, marca)).isZero();
  }

  @Test
  @DisplayName(
      "D265: quien ya marcó su llegada no tiene que confirmar su asistencia, y su alerta «sin"
          + " confirmar» se cierra sola")
  void quienYaLlegoNoConfirma() throws Exception {
    Cookie admin = admin();
    Persona entra = persona(admin, "49310041", "Llego Sin Confirmar", "S17");
    Persona falta = persona(admin, "49310042", "Todavia No Llega", "S17");
    programar(entra, "S17", empieza);
    programar(falta, "S17", empieza);
    preparador.revisar();

    // Faltan 40 minutos y ninguno respondió.
    asistencia.revisar(reloj.instant());
    assertThat(contar(SIN_CONFIRMAR + " AND fin IS NULL", entra)).isEqualTo(1);
    assertThat(contar(SIN_CONFIRMAR + " AND fin IS NULL", falta)).isEqualTo(1);

    // Llega uno: su alerta se cierra y no se abre otra; la del que falta sigue.
    Respuesta r = enviar(entra, lectura("S17", 10, 0));
    assertThat(r.<String>json("$.llegada.codigo")).isEqualTo("DENTRO");
    asistencia.revisar(reloj.instant());
    asistencia.revisar(reloj.instant());
    assertThat(contar(SIN_CONFIRMAR, entra)).isEqualTo(1);
    assertThat(contar(SIN_CONFIRMAR + " AND fin IS NULL", entra)).isZero();
    assertThat(contar(SIN_CONFIRMAR + " AND fin IS NULL", falta)).isEqualTo(1);

    // Ya está en su puesto: no puede avisar que no irá.
    Instant ahora = reloj.instant();
    assertThatThrownBy(
            () ->
                asistencia.responder(
                    entra.id(), UUID.randomUUID(), false, "Me siento mal", ahora, "APP", ahora))
        .isInstanceOf(ErrorDeNegocio.class)
        .hasMessageContaining("ya está registrada");
  }
}
