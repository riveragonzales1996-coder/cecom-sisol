package pe.sisol.cecom.integracion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
import pe.sisol.cecom.app.AgenteActual;
import pe.sisol.cecom.app.ServicioAppHoras;
import pe.sisol.cecom.app.ServicioAppSemana;
import pe.sisol.cecom.dominio.Turnos;

/**
 * Fase F2.5: «Mi semana» y «Mis horas» de la app, y la hora en que se pulsó una emergencia que
 * salió tarde (hallazgo 115), con el sistema completo y un PostgreSQL REAL. Lo que depende de la
 * fecha se prueba con hora fija en meses que ninguna otra prueba usa (agosto y septiembre de 2025);
 * las rutas, con la hora real.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AppSemanaYHorasIT extends ConBaseDeDatos {

  static final String CLAVE = "Clave-De-Prueba-88";
  static final String CELULAR =
      "{\"modelo\":\"Redmi Note 12\",\"android\":\"13\",\"app\":\"0.5.0\"}";
  static final AtomicInteger SERIE = new AtomicInteger(3100);
  static final DateTimeFormatter DIA_Y_HORA = DateTimeFormatter.ofPattern("dd/MM HH:mm");

  @Autowired MockMvc mvc;
  @Autowired JdbcClient jdbc;
  @Autowired PasswordEncoder codificador;
  @Autowired ServicioAppSemana semana;
  @Autowired ServicioAppHoras horas;

  String ultimoUsuario;

  // ---------------------------------------------------------------- ayudas

  record Respuesta(int estado, String cuerpo) {
    <T> T json(String ruta) {
      return JsonPath.read(cuerpo, ruta);
    }
  }

  static Instant en(String fechaYHora) {
    return LocalDateTime.parse(fechaYHora).atZone(Turnos.LIMA).toInstant();
  }

  private Respuesta ejecutar(MockHttpServletRequestBuilder pedido) throws Exception {
    MvcResult r =
        mvc.perform(
                pedido.with(
                    p -> {
                      p.setRemoteAddr("10.31.200." + (SERIE.incrementAndGet() % 250));
                      return p;
                    }))
            .andReturn();
    return new Respuesta(
        r.getResponse().getStatus(), r.getResponse().getContentAsString(StandardCharsets.UTF_8));
  }

  Cookie sesion(String rol) throws Exception {
    String usuario = rol.toLowerCase(Locale.ROOT) + ".s" + SERIE.incrementAndGet();
    jdbc.sql(
            "INSERT INTO usuario (usuario, nombre, rol_id, zona_id, hash_clave, debe_cambiar_clave)"
                + " VALUES (:u, 'Persona Que Corrige', (SELECT id FROM rol WHERE codigo = :r),"
                + " NULL, :h, false)")
        .param("u", usuario)
        .param("r", rol)
        .param("h", codificador.encode(CLAVE))
        .update();
    ultimoUsuario = usuario;
    MvcResult r =
        mvc.perform(
                post("/api/v1/sesion/ingresar")
                    .with(csrf())
                    .with(
                        p -> {
                          p.setRemoteAddr("10.31." + (SERIE.incrementAndGet() % 250) + ".1");
                          return p;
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

  long idDe(String usuario) {
    return jdbc.sql("SELECT id FROM usuario WHERE usuario = :u")
        .param("u", usuario)
        .query(Long.class)
        .single();
  }

  String dniNuevo() {
    return String.valueOf(49_800_000 + SERIE.incrementAndGet());
  }

  long agente(String dni, String apellidos, String turno) {
    return jdbc.sql(
            "INSERT INTO agente (dni, nombres, apellidos, zona_id, tipo, sede_id, turno) SELECT :d,"
                + " 'De Prueba', :a, s.zona_id, 'TITULAR', s.id, :t FROM sede s"
                + " WHERE s.codigo = 'S22' RETURNING id")
        .param("d", dni)
        .param("a", apellidos)
        .param("t", turno)
        .query(Long.class)
        .single();
  }

  /** Programa un turno en S22 (o un retén de su zona) y, si se indica la hora, valida su relevo. */
  long turno(long ag, String fecha, String turno, boolean reten, String validadoEn, long admin) {
    boolean diurno = "DIURNO".equals(turno);
    long id =
        jdbc.sql(
                "INSERT INTO asignacion (agente_id, tipo, sede_id, zona_id, fecha_operativa, turno,"
                    + " inicio, fin, creado_por) SELECT :a, :tipo, CASE WHEN :reten THEN NULL"
                    + " ELSE s.id END, s.zona_id, CAST(:f AS date), :t, CAST(:ini AS"
                    + " timestamptz), CAST(:ini AS timestamptz) + interval '12 hours', :u FROM"
                    + " sede s WHERE s.codigo = 'S22' RETURNING id")
            .param("a", ag)
            .param("tipo", reten ? "RETEN" : "TITULAR")
            .param("reten", reten)
            .param("f", fecha)
            .param("t", turno)
            .param("ini", fecha + (diurno ? " 07:00:00-05" : " 19:00:00-05"))
            .param("u", admin)
            .query(Long.class)
            .single();
    if (validadoEn != null) {
      jdbc.sql(
              "INSERT INTO relevo (asignacion_id, sede_id, fecha_operativa, turno, estado,"
                  + " validado_por, validado_en, fase_al_validar) SELECT a.id, a.sede_id,"
                  + " a.fecha_operativa, a.turno, 'VALIDADO', :u, CAST(:v AS timestamptz), 1"
                  + " FROM asignacion a WHERE a.id = :id")
          .param("u", admin)
          .param("v", validadoEn)
          .param("id", id)
          .update();
    }
    return id;
  }

  void libre(long ag, String fecha, String tipo, long admin) {
    jdbc.sql(
            "INSERT INTO dia_libre (agente_id, fecha, tipo, creado_por)"
                + " VALUES (:a, CAST(:f AS date), :t, :u)")
        .param("a", ag)
        .param("f", fecha)
        .param("t", tipo)
        .param("u", admin)
        .update();
  }

  /** Activa la app del agente; devuelve el secreto de su celular. */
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
                        + "}"));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    return r.json("$.secreto");
  }

  Respuesta app(String ruta, String secreto) throws Exception {
    MockHttpServletRequestBuilder p = get(ruta);
    if (secreto != null) {
      p = p.header("Authorization", "Bearer " + secreto);
    }
    return ejecutar(p);
  }

  // ---------------------------------------------------------------- «Mi semana»

  @Test
  @DisplayName(
      "«Mi semana»: hoy y los 7 días siguientes, con turno, retén y días libres; de madrugada empieza en el turno de noche que está trabajando; nunca lo de otra persona")
  void miSemana() throws Exception {
    sesion("ADMIN");
    long admin = idDe(ultimoUsuario);
    long a = agente(dniNuevo(), "Zzsemana Alfa", "DIURNO");
    long b = agente(dniNuevo(), "Zzsemana Beta", "NOCTURNO");
    jdbc.sql(
            "INSERT INTO feriado (fecha, nombre) VALUES (DATE '2025-09-19', 'Feriado de prueba"
                + " F25')")
        .update();
    turno(a, "2025-09-14", "NOCTURNO", false, null, admin);
    long cubre = turno(a, "2025-09-15", "DIURNO", false, null, admin);
    // Cubre a otra persona, con un motivo que solo ve quien programa.
    jdbc.sql(
            "UPDATE asignacion SET cubre_a = :b, motivo = 'Motivo interno de la prueba F25'"
                + " WHERE id = :id")
        .param("b", b)
        .param("id", cubre)
        .update();
    libre(a, "2025-09-16", "DESCANSO", admin);
    libre(a, "2025-09-17", "PERMISO", admin);
    turno(a, "2025-09-18", "NOCTURNO", true, null, admin);
    libre(a, "2025-09-19", "FERIADO", admin);
    libre(a, "2025-09-20", "DESCANSO_MEDICO", admin);
    libre(a, "2025-09-22", "VACACIONES", admin);
    turno(a, "2025-09-23", "DIURNO", false, null, admin);
    turno(b, "2025-09-15", "NOCTURNO", false, null, admin);
    libre(b, "2025-09-16", "VACACIONES", admin);
    String sedeS22 =
        jdbc.sql("SELECT nombre FROM sede WHERE codigo = 'S22'").query(String.class).single();
    String zonaS22 =
        jdbc.sql(
                "SELECT z.codigo FROM sede s JOIN zona z ON z.id = s.zona_id WHERE s.codigo = 'S22'")
            .query(String.class)
            .single();

    // De día: del lunes 15 al lunes 22.
    ServicioAppSemana.SemanaVista v =
        semana.semana(
            new AgenteActual(a, 0L, "De Prueba", "Zzsemana Alfa"), en("2025-09-15T10:00"));
    assertThat(v.hoy()).isEqualTo("2025-09-15");
    List<ServicioAppSemana.DiaVista> d = v.dias();
    assertThat(d)
        .extracting(ServicioAppSemana.DiaVista::fecha)
        .containsExactly(
            "2025-09-15",
            "2025-09-16",
            "2025-09-17",
            "2025-09-18",
            "2025-09-19",
            "2025-09-20",
            "2025-09-21",
            "2025-09-22");
    assertThat(d)
        .extracting(ServicioAppSemana.DiaVista::que)
        .containsExactly(
            "TURNO",
            "DESCANSO",
            "PERMISO",
            "RETEN",
            "FERIADO_LIBRE",
            "DESCANSO_MEDICO",
            "SIN_PROGRAMAR",
            "VACACIONES");
    assertThat(d.get(0).texto()).isEqualTo("Turno de día");
    assertThat(d.get(0).inicio()).isEqualTo("07:00");
    assertThat(d.get(0).fin()).isEqualTo("19:00");
    assertThat(d.get(0).sede()).isEqualTo(sedeS22);
    assertThat(d.get(3).texto()).isEqualTo("Retén de noche");
    assertThat(d.get(3).sede()).isNull();
    assertThat(d.get(3).zona())
        .isEqualTo(zonaS22.substring(0, 1) + zonaS22.substring(1).toLowerCase(Locale.ROOT));
    assertThat(d.get(4).texto()).isEqualTo("Feriado libre");
    assertThat(d.get(4).feriado()).isEqualTo("Feriado de prueba F25");
    assertThat(d.get(5).texto()).isEqualTo("Descanso médico");
    assertThat(d.get(6).texto()).isEqualTo("Sin programar");
    // Nada de otra persona: ni a quién cubre ni el motivo de quien programa.
    assertThat(v.toString()).doesNotContain("Zzsemana Beta", "Motivo interno", String.valueOf(b));

    // De madrugada sigue en su turno de noche del domingo 14: empieza ahí.
    ServicioAppSemana.SemanaVista m =
        semana.semana(
            new AgenteActual(a, 0L, "De Prueba", "Zzsemana Alfa"), en("2025-09-15T02:00"));
    assertThat(m.dias()).hasSize(9);
    assertThat(m.dias().get(0).fecha()).isEqualTo("2025-09-14");
    assertThat(m.dias().get(0).texto()).isEqualTo("Turno de noche");
    assertThat(m.dias().get(0).inicio()).isEqualTo("19:00");
    assertThat(m.dias().get(0).fin()).isEqualTo("07:00");
    assertThat(m.dias().get(m.dias().size() - 1).fecha()).isEqualTo("2025-09-22");

    // La otra persona ve solo lo suyo.
    ServicioAppSemana.SemanaVista vb =
        semana.semana(
            new AgenteActual(b, 0L, "De Prueba", "Zzsemana Beta"), en("2025-09-15T10:00"));
    assertThat(vb.dias())
        .extracting(ServicioAppSemana.DiaVista::que)
        .startsWith("TURNO", "VACACIONES", "SIN_PROGRAMAR");
    assertThat(vb.dias().get(0).texto()).isEqualTo("Turno de noche");
  }

  @Test
  @DisplayName(
      "D251: si una persona tiene dos turnos el mismo día (de día y de noche), «Mi semana» de la"
          + " app y la casilla de la Semana en la consola muestran los dos, primero el que empieza"
          + " antes")
  void dosTurnosElMismoDia() throws Exception {
    Cookie cookie = sesion("ADMIN");
    long admin = idDe(ultimoUsuario);
    long c = agente(dniNuevo(), "Zzsemana Gamma", "DIURNO");
    // El de noche se creó primero (antes la consola mostraba solo ese y la app solo el de día).
    turno(c, "2025-10-06", "NOCTURNO", false, null, admin);
    turno(c, "2025-10-06", "DIURNO", false, null, admin);
    turno(c, "2025-10-07", "DIURNO", false, null, admin);

    ServicioAppSemana.SemanaVista v =
        semana.semana(
            new AgenteActual(c, 0L, "De Prueba", "Zzsemana Gamma"), en("2025-10-06T10:00"));
    List<ServicioAppSemana.DiaVista> d = v.dias();
    assertThat(d).as("ocho días y un turno más").hasSize(9);
    assertThat(d.get(0).fecha()).isEqualTo("2025-10-06");
    assertThat(d.get(0).texto()).isEqualTo("Turno de día");
    assertThat(d.get(0).inicio()).isEqualTo("07:00");
    assertThat(d.get(1).fecha()).isEqualTo("2025-10-06");
    assertThat(d.get(1).texto()).isEqualTo("Turno de noche");
    assertThat(d.get(1).inicio()).isEqualTo("19:00");
    assertThat(d.get(2).fecha()).isEqualTo("2025-10-07");
    assertThat(d.get(2).texto()).isEqualTo("Turno de día");

    // En la consola, la casilla de ese lunes dice los dos: «D + N · S22».
    MvcResult r =
        mvc.perform(get("/api/v1/programacion/semana?desde=2025-10-06").cookie(cookie)).andReturn();
    assertThat(r.getResponse().getStatus()).isEqualTo(200);
    String cuerpo = r.getResponse().getContentAsString(StandardCharsets.UTF_8);
    String suya = "$.filas[?(@.id == " + c + ")]";
    assertThat(com.jayway.jsonpath.JsonPath.<List<String>>read(cuerpo, suya + ".dias[0].tipo"))
        .containsExactly("DIURNO");
    assertThat(com.jayway.jsonpath.JsonPath.<List<String>>read(cuerpo, suya + ".dias[0].ademas"))
        .containsExactly("N · S22");
    assertThat(
            com.jayway.jsonpath.JsonPath.<List<String>>read(cuerpo, suya + ".dias[0].ademasTitulo")
                .get(0))
        .startsWith("Turno de noche en S22");
    // Un día con un solo turno no trae nada más.
    assertThat(com.jayway.jsonpath.JsonPath.<List<String>>read(cuerpo, suya + ".dias[1].ademas"))
        .containsExactly((String) null);
  }

  // ---------------------------------------------------------------- «Mis horas»

  @Test
  @DisplayName(
      "«Mis horas»: el mes del agente del 1 a hoy, con el cálculo del tareo, 12 horas por día trabajado, la corrección sin quién ni por qué, y solo lo suyo")
  void misHoras() throws Exception {
    sesion("ADMIN");
    long admin = idDe(ultimoUsuario);
    long a = agente(dniNuevo(), "Zzhoras Alfa", "DIURNO");
    long b = agente(dniNuevo(), "Zzhoras Beta", "NOCTURNO");
    // A trabaja el 1 (lo releva B a las 19:04), falta el 4, descansa el 5, descanso médico el 6,
    // trabaja el 7 sin relevo, falta el 11 (luego corregido a trabajado) y hoy (20) trabaja.
    turno(a, "2025-08-01", "DIURNO", false, "2025-08-01 07:02:00-05", admin);
    turno(b, "2025-08-01", "NOCTURNO", false, "2025-08-01 19:04:00-05", admin);
    turno(a, "2025-08-04", "DIURNO", false, null, admin);
    libre(a, "2025-08-05", "DESCANSO", admin);
    libre(a, "2025-08-06", "DESCANSO_MEDICO", admin);
    turno(a, "2025-08-07", "DIURNO", false, "2025-08-07 07:00:00-05", admin);
    turno(a, "2025-08-11", "DIURNO", false, null, admin);
    jdbc.sql(
            "INSERT INTO tareo_correccion (agente_id, fecha, estado, sede_id, turno, antes,"
                + " motivo, creado_por) SELECT :a, DATE '2025-08-11', 'TRABAJADO', s.id,"
                + " 'DIURNO', 'Falta', 'Motivo secreto de la corrección F25', :u FROM sede s"
                + " WHERE s.codigo = 'S22'")
        .param("a", a)
        .param("u", admin)
        .update();
    turno(a, "2025-08-20", "DIURNO", false, "2025-08-20 07:05:00-05", admin);
    libre(a, "2025-08-25", "DESCANSO", admin);

    ServicioAppHoras.HorasVista v =
        horas.horas(new AgenteActual(a, 0L, "De Prueba", "Zzhoras Alfa"), en("2025-08-20T20:00"));
    assertThat(v.mes()).isEqualTo("2025-08");
    assertThat(v.hoy()).isEqualTo("2025-08-20");
    assertThat(v.horasPorDia()).isEqualTo(12);
    // Agosto de 2025 empieza en viernes: 1-3, 4-10, 11-17 y 18-20; la de hoy primero.
    assertThat(v.semanas())
        .extracting(ServicioAppHoras.SemanaHoras::desde)
        .containsExactly("2025-08-18", "2025-08-11", "2025-08-04", "2025-08-01");
    ServicioAppHoras.SemanaHoras primera = v.semanas().get(3);
    ServicioAppHoras.DiaHoras dia1 = primera.dias().get(0);
    assertThat(dia1.estado()).isEqualTo("TRABAJADO");
    assertThat(dia1.ingreso()).isEqualTo("07:02");
    assertThat(dia1.salida()).isEqualTo("19:04");
    assertThat(dia1.salidaEstimada()).isFalse();
    assertThat(dia1.horasNormales()).isEqualTo(12);
    ServicioAppHoras.SemanaHoras segunda = v.semanas().get(2);
    assertThat(segunda.dias())
        .extracting(ServicioAppHoras.DiaHoras::texto)
        .startsWith("Falta", "Descanso", "Descanso médico", "Trabajó");
    ServicioAppHoras.DiaHoras dia7 = segunda.dias().get(3);
    assertThat(dia7.salida()).isEqualTo("19:00");
    assertThat(dia7.salidaEstimada()).isTrue();
    ServicioAppHoras.DiaHoras dia11 = v.semanas().get(1).dias().get(0);
    assertThat(dia11.estado()).isEqualTo("TRABAJADO");
    assertThat(dia11.corregido()).isTrue();
    assertThat(v.semanas().get(0).dias()).hasSize(3);

    ServicioAppHoras.Totales t = v.totales();
    assertThat(t.trabajados()).isEqualTo(4);
    assertThat(t.horasNormales()).isEqualTo(48);
    assertThat(t.horasExtras()).isZero();
    assertThat(t.faltas()).isEqualTo(1);
    assertThat(t.descansos()).isEqualTo(1);
    assertThat(t.descansosMedicos()).isEqualTo(1);
    // Ni quién corrigió ni por qué; nada de B.
    assertThat(v.toString())
        .doesNotContain("Motivo secreto", "Persona Que Corrige", "Corregido por", "Zzhoras Beta");

    // B ve solo su noche del 1.
    ServicioAppHoras.HorasVista vb =
        horas.horas(new AgenteActual(b, 0L, "De Prueba", "Zzhoras Beta"), en("2025-08-20T20:00"));
    assertThat(vb.totales().trabajados()).isEqualTo(1);
    assertThat(vb.semanas().get(3).dias().get(0).ingreso()).isEqualTo("19:04");
    assertThat(vb.toString()).doesNotContain("Zzhoras Alfa");
  }

  // ---------------------------------------------------------------- rutas

  @Test
  @DisplayName(
      "Las rutas responden solo al celular registrado, con lo de su propio agente y sin DNI; la sesión de la consola no sirve")
  void rutas() throws Exception {
    Cookie admin = sesion("ADMIN");
    String dni = dniNuevo();
    long a = agente(dni, "Zzrutas Alfa", "DIURNO");
    String secreto = activar(admin, a, dni);

    Respuesta s = app("/api/app/v1/semana", secreto);
    assertThat(s.estado()).as(s.cuerpo()).isEqualTo(200);
    assertThat(s.<List<Object>>json("$.dias").size()).isBetween(8, 9);
    assertThat(s.cuerpo()).doesNotContain(dni, "\"dni\"", "celular");

    Respuesta h = app("/api/app/v1/horas", secreto);
    assertThat(h.estado()).as(h.cuerpo()).isEqualTo(200);
    assertThat(h.<Integer>json("$.horasPorDia")).isEqualTo(12);
    String mes = LocalDate.now(Turnos.LIMA).toString().substring(0, 7);
    assertThat(h.<String>json("$.mes")).isEqualTo(mes);
    assertThat(h.cuerpo()).doesNotContain(dni, "\"dni\"", "correccion\":\"");

    // Sin el secreto, o con la sesión de la consola, no responde.
    assertThat(app("/api/app/v1/semana", null).estado()).isEqualTo(401);
    assertThat(app("/api/app/v1/horas", null).estado()).isEqualTo(401);
    assertThat(ejecutar(get("/api/app/v1/horas").cookie(admin)).estado()).isEqualTo(401);
    assertThat(app("/api/app/v1/horas", "secreto-que-no-existe-" + UUID.randomUUID()).estado())
        .isEqualTo(401);
  }

  // ---------------------------------------------------------------- hallazgo 115

  @Test
  @DisplayName(
      "Una emergencia que salió tarde muestra en la consola a qué hora la pulsó el agente según su celular; la que llegó enseguida, no")
  void emergenciaTardia() throws Exception {
    Cookie admin = sesion("ADMIN");
    String dniTarde = dniNuevo();
    long tarde = agente(dniTarde, "Zzpulsada Tarde", "DIURNO");
    String secretoTarde = activar(admin, tarde, dniTarde);
    String dniAlToque = dniNuevo();
    long alToque = agente(dniAlToque, "Zzpulsada Altoque", "DIURNO");
    String secretoAlToque = activar(admin, alToque, dniAlToque);

    Instant pulsada = Instant.now().minus(Duration.ofMinutes(10));
    for (Object[] e : new Object[][] {{secretoTarde, pulsada}, {secretoAlToque, Instant.now()}}) {
      Respuesta r =
          ejecutar(
              post("/api/app/v1/emergencia")
                  .header("Authorization", "Bearer " + e[0])
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(
                      "{\"uuid\":\""
                          + UUID.randomUUID()
                          + "\",\"texto\":\"Prueba de hora\",\"horaCelular\":\""
                          + e[1]
                          + "\"}"));
      assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    }

    Respuesta p = ejecutar(get("/api/v1/emergencias").cookie(admin));
    assertThat(p.estado()).as(p.cuerpo()).isEqualTo(200);
    List<Map<String, Object>> deTarde =
        p.json("$.activas[?(@.agente == 'Zzpulsada Tarde, De Prueba')]");
    List<Map<String, Object>> deAlToque =
        p.json("$.activas[?(@.agente == 'Zzpulsada Altoque, De Prueba')]");
    assertThat(deTarde).hasSize(1);
    assertThat(deAlToque).hasSize(1);
    assertThat(deTarde.get(0).get("pulsada"))
        .isEqualTo(DIA_Y_HORA.format(pulsada.atZone(Turnos.LIMA)));
    assertThat(deAlToque.get(0).get("pulsada")).isNull();

    // Se atienden: no quedan sonando para otras pruebas.
    for (Map<String, Object> e : List.of(deTarde.get(0), deAlToque.get(0))) {
      Respuesta at =
          ejecutar(
              post("/api/v1/emergencias/" + e.get("id") + "/atender")
                  .cookie(admin)
                  .with(csrf())
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"nota\":\"Prueba atendida\"}"));
      assertThat(at.estado()).as(at.cuerpo()).isEqualTo(200);
    }
  }
}
