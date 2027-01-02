package pe.sisol.cecom.integracion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Types;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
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

/**
 * Fase F1.5 (segunda parte): programación semanal con el sistema completo y un PostgreSQL REAL.
 * Trabaja con dos sedes y seis agentes propios, en una semana futura (dentro de cuatro semanas), y
 * al terminar quita todo lo que programó para no afectar a las otras pruebas.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ProgramacionIT extends ConBaseDeDatos {

  static final String CLAVE = "Clave-De-Prueba-88";
  static final AtomicInteger SERIE = new AtomicInteger(500);
  static final ZoneId LIMA = ZoneId.of("America/Lima");
  static final DateTimeFormatter DIA_MES_ANIO = DateTimeFormatter.ofPattern("dd/MM/yyyy");

  @Autowired MockMvc mvc;
  @Autowired JdbcClient jdbc;
  @Autowired DataSource datos;
  @Autowired PasswordEncoder codificador;

  String ultimoUsuario;

  Cookie sesion(String rol, String zona) throws Exception {
    String usuario = rol.toLowerCase(Locale.ROOT) + ".g" + SERIE.incrementAndGet();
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

  /** Crea una sede por la pantalla del mapa y le pone cuántos agentes pide. */
  short sedeNueva(Cookie admin, String nombre, int diurno, int nocturno) throws Exception {
    Respuesta r =
        enviar(
            admin,
            "/api/v1/mapa/sedes",
            "{\"nombre\":\""
                + nombre
                + "\",\"zona\":\"NORTE\",\"direccion\":\"Av. De Prueba 123\","
                + "\"latitud\":-11.9500,\"longitud\":-77.0600,\"radioM\":80}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    short id =
        jdbc.sql("SELECT id FROM sede WHERE nombre = :n AND activa")
            .param("n", nombre)
            .query(Short.class)
            .single();
    int v =
        jdbc.sql("SELECT version FROM sede WHERE id = :s")
            .param("s", id)
            .query(Integer.class)
            .single();
    r =
        enviar(
            admin,
            "/api/v1/personal/sedes/" + id + "/dotacion",
            "{\"diurno\":" + diurno + ",\"nocturno\":" + nocturno + ",\"version\":" + v + "}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    return id;
  }

  /** Registra un agente por la pantalla de personal y devuelve su número interno. */
  long agenteNuevo(
      Cookie admin, String dni, String apellidos, Short sedeId, String turno, String descansos)
      throws Exception {
    String cuerpo =
        "{\"dni\":\""
            + dni
            + "\",\"nombres\":\"De Prueba\",\"apellidos\":\""
            + apellidos
            + "\",\"celular\":\"\",\"conArma\":false,\"descansos\":"
            + descansos
            + (sedeId == null
                ? ",\"tipo\":\"DESCANSERO\",\"zona\":\"NORTE\"}"
                : ",\"tipo\":\"TITULAR\",\"sedeId\":" + sedeId + ",\"turno\":\"" + turno + "\"}");
    Respuesta r = enviar(admin, "/api/v1/personal/agentes", cuerpo);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    return jdbc.sql("SELECT id FROM agente WHERE dni = :d")
        .param("d", dni)
        .query(Long.class)
        .single();
  }

  static String dia(
      long agente, LocalDate fecha, String tipo, Short sede, String motivo, Long cubre) {
    return "{\"agenteId\":"
        + agente
        + ",\"fecha\":\""
        + fecha
        + "\",\"tipo\":\""
        + tipo
        + "\",\"sedeId\":"
        + sede
        + ",\"motivo\":"
        + (motivo == null ? "null" : "\"" + motivo + "\"")
        + ",\"cubreA\":"
        + cubre
        + "}";
  }

  String turnoDe(long agente, LocalDate fecha) {
    return jdbc.sql(
            "SELECT coalesce((SELECT a.tipo || '/' || a.turno || '/' || coalesce(s.nombre, '-')"
                + " FROM asignacion a LEFT JOIN sede s ON s.id = a.sede_id WHERE a.agente_id = :a"
                + " AND a.fecha_operativa = :f AND a.estado <> 'CANCELADA'), (SELECT 'LIBRE/'"
                + " || tipo FROM dia_libre WHERE agente_id = :a AND fecha = :f AND activo),"
                + " 'NADA')")
        .param("a", agente)
        .param("f", fecha)
        .query(String.class)
        .single();
  }

  @Test
  @DisplayName(
      "Solo el administrador cambia la semana; el supervisor la mira sin cambiarla (D136);"
          + " operador y televisor no la ven")
  void soloElAdministrador() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    assertThat(leer(admin, "/api/v1/programacion/semana").estado()).isEqualTo(200);
    assertThat(leer(admin, "/api/v1/programacion/descanseros").estado()).isEqualTo(200);
    LocalDate f = LocalDate.now(LIMA).plusDays(20);
    Cookie supervisor = sesion("SUPERVISOR", "NORTE");
    for (Cookie otro : List.of(sesion("OPERADOR", null), supervisor, sesion("PANTALLA", null))) {
      // Mirar: solo el supervisor (además del administrador). Cambiar: ninguno de los tres.
      int mirar = otro == supervisor ? 200 : 403;
      assertThat(leer(otro, "/api/v1/programacion/semana").estado()).isEqualTo(mirar);
      assertThat(leer(otro, "/api/v1/programacion/descanseros").estado()).isEqualTo(mirar);
      assertThat(leer(otro, "/api/v1/programacion/supervisores").estado()).isEqualTo(403);
      assertThat(
              enviar(
                      otro,
                      "/api/v1/programacion/supervisores/dia",
                      "{\"supervisorId\":1,\"fecha\":\"" + f + "\",\"trabaja\":false}")
                  .estado())
          .isEqualTo(403);
      assertThat(
              enviar(otro, "/api/v1/programacion/dia", dia(1, f, "DESCANSO", null, null, null))
                  .estado())
          .isEqualTo(403);
      assertThat(
              enviar(
                      otro,
                      "/api/v1/programacion/semana/armar",
                      "{\"desde\":\"" + f + "\",\"feriados\":\"TRABAJAN\"}")
                  .estado())
          .isEqualTo(403);
      assertThat(
              enviar(otro, "/api/v1/programacion/descanseros/repartir", "{\"fecha\":\"" + f + "\"}")
                  .estado())
          .isEqualTo(403);
    }
    assertThat(
            mvc.perform(get("/api/v1/programacion/semana")).andReturn().getResponse().getStatus())
        .isEqualTo(401);
    // Datos inválidos.
    assertThat(leer(admin, "/api/v1/programacion/semana?desde=ayer").estado()).isEqualTo(400);
    assertThat(
            enviar(
                    admin,
                    "/api/v1/programacion/semana/armar",
                    "{\"desde\":\"" + f + "\",\"feriados\":\"QUIZAS\"}")
                .estado())
        .isEqualTo(400);
    assertThat(
            enviar(
                    admin,
                    "/api/v1/programacion/dia",
                    dia(999999999L, f, "DESCANSO", null, null, null))
                .estado())
        .isEqualTo(404);
  }

  @Test
  @DisplayName(
      "Semana completa: se arma sola con el tope de cada sede, se cambia día por día y los descanseros cubren los puestos libres")
  void semanaCompleta() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    String usuarioAdmin = ultimoUsuario;
    LocalDate lunes =
        LocalDate.now(LIMA).with(TemporalAdjusters.next(DayOfWeek.MONDAY)).plusWeeks(3);
    LocalDate martes = lunes.plusDays(1);
    LocalDate miercoles = lunes.plusDays(2);
    LocalDate domingo = lunes.plusDays(6);
    short uno = sedeNueva(admin, "SEDE PROG IT UNO", 2, 1);
    short dos = sedeNueva(admin, "SEDE PROG IT DOS", 1, 0);
    // Tres titulares de día para una sede que pide 2; uno de noche que descansa los miércoles.
    long a = agenteNuevo(admin, "49000001", "Zzprog A", uno, "DIURNO", "[]");
    long b = agenteNuevo(admin, "49000002", "Zzprog B", uno, "DIURNO", "[]");
    long c = agenteNuevo(admin, "49000003", "Zzprog C", uno, "DIURNO", "[]");
    long n = agenteNuevo(admin, "49000004", "Zzprog N", uno, "NOCTURNO", "[3]");
    long d1 = agenteNuevo(admin, "49000005", "Zzprog Y", null, null, "[7]");
    long d2 = agenteNuevo(admin, "49000006", "Zzprog Z", null, null, "[7]");
    try {
      // ---------- Armar la semana ----------
      String armar = "{\"desde\":\"" + miercoles + "\",\"feriados\":\"TRABAJAN\"}";
      Respuesta r = enviar(admin, "/api/v1/programacion/semana/armar", armar);
      assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
      assertThat(r.<String>json("$.mensaje")).contains("no entraron");
      assertThat(turnoDe(a, lunes)).isEqualTo("TITULAR/DIURNO/SEDE PROG IT UNO");
      assertThat(turnoDe(b, lunes)).isEqualTo("TITULAR/DIURNO/SEDE PROG IT UNO");
      assertThat(turnoDe(c, lunes)).as("tope: la sede pide 2 de día").isEqualTo("NADA");
      assertThat(turnoDe(n, martes)).isEqualTo("TITULAR/NOCTURNO/SEDE PROG IT UNO");
      assertThat(turnoDe(n, miercoles)).as("su día de descanso").isEqualTo("LIBRE/DESCANSO");
      assertThat(turnoDe(d1, domingo)).isEqualTo("LIBRE/DESCANSO");
      assertThat(turnoDe(d1, lunes)).as("el descansero queda disponible").isEqualTo("NADA");
      // Ninguna sede quedó con más agentes que los que pide (D60).
      assertThat(
              jdbc.sql(
                      "SELECT count(*) FROM (SELECT sede_id, fecha_operativa, turno, count(*) AS c"
                          + " FROM asignacion WHERE estado <> 'CANCELADA' AND tipo = 'TITULAR'"
                          + " AND fecha_operativa BETWEEN :l AND :d GROUP BY 1, 2, 3) x"
                          + " JOIN sede s ON s.id = x.sede_id WHERE x.c > CASE x.turno"
                          + " WHEN 'DIURNO' THEN s.dot_diurno_con_arma + s.dot_diurno_sin_arma"
                          + " ELSE s.dot_nocturno_con_arma + s.dot_nocturno_sin_arma END")
                  .param("l", lunes)
                  .param("d", domingo)
                  .query(Long.class)
                  .single())
          .isZero();
      long programados =
          jdbc.sql(
                  "SELECT count(*) FROM asignacion WHERE estado <> 'CANCELADA'"
                      + " AND fecha_operativa BETWEEN :l AND :d")
              .param("l", lunes)
              .param("d", domingo)
              .query(Long.class)
              .single();
      assertThat(programados).isGreaterThan(900L);
      // Armar otra vez no duplica ni cambia nada.
      r = enviar(admin, "/api/v1/programacion/semana/armar", armar);
      assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
      assertThat(
              jdbc.sql(
                      "SELECT count(*) FROM asignacion WHERE estado <> 'CANCELADA'"
                          + " AND fecha_operativa BETWEEN :l AND :d")
                  .param("l", lunes)
                  .param("d", domingo)
                  .query(Long.class)
                  .single())
          .isEqualTo(programados);

      // ---------- El tablero de ese día sale de la programación (D67) y cuenta los servicios
      // ----------
      Respuesta tablero = leer(admin, "/api/v1/tablero?fecha=" + lunes + "&turno=DIURNO");
      assertThat(tablero.estado()).isEqualTo(200);
      List<String> estadoDos = tablero.json("$.sedes[?(@.id == " + dos + ")].estado");
      assertThat(estadoDos).as("pide 1 y no tiene a nadie").containsExactly("SIN_ASIGNAR");
      List<Integer> faltaDos = tablero.json("$.sedes[?(@.id == " + dos + ")].sinAsignar");
      assertThat(faltaDos).containsExactly(1);
      List<Integer> totalUno = tablero.json("$.sedes[?(@.id == " + uno + ")].total");
      List<Integer> faltaUno = tablero.json("$.sedes[?(@.id == " + uno + ")].sinAsignar");
      assertThat(totalUno).containsExactly(2);
      assertThat(faltaUno).containsExactly(0);
      int requeridos = tablero.json("$.servicios.requeridos");
      int deTurno = tablero.json("$.servicios.programados");
      int sinAsignar = tablero.json("$.servicios.sinAsignar");
      assertThat(sinAsignar).isGreaterThanOrEqualTo(1);
      assertThat(deTurno + sinAsignar).isGreaterThanOrEqualTo(requeridos);
      assertThat(tablero.<Integer>json("$.servicios.enPuesto")).isZero();
      assertThat(tablero.<Integer>json("$.resumen.sinAsignar")).isGreaterThanOrEqualTo(1);

      // ---------- Ver la semana ----------
      Respuesta semana = leer(admin, "/api/v1/programacion/semana?desde=" + martes);
      assertThat(semana.estado()).isEqualTo(200);
      assertThat(semana.<String>json("$.lunes")).isEqualTo(lunes.toString());
      List<String> tipoN = semana.json("$.filas[?(@.id == " + n + ")].dias[2].tipo");
      assertThat(tipoN).containsExactly("DESCANSO");
      List<Integer> deDia = semana.json("$.sedes[?(@.id == " + uno + ")].programadosDiurno[0]");
      assertThat(deDia).containsExactly(2);
      // La semana no lleva DNI ni celulares.
      assertThat(semana.cuerpo()).doesNotContain("49000001", "\"dni\"", "\"celular\"");

      // ---------- Cambiar un día ----------
      String ruta = "/api/v1/programacion/dia";
      r = enviar(admin, ruta, dia(a, lunes, "DESCANSO_MEDICO", null, null, null));
      assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
      assertThat(turnoDe(a, lunes)).isEqualTo("LIBRE/DESCANSO_MEDICO");
      // El supervisor mira la semana de todas las sedes (D136): no sabe si fue permiso o
      // descanso médico, no recibe motivos y no puede cambiar ningún día.
      Cookie mira = sesion("SUPERVISOR", "SUR");
      Respuesta vista = leer(mira, "/api/v1/programacion/semana?desde=" + lunes);
      assertThat(vista.estado()).as(vista.cuerpo()).isEqualTo(200);
      List<String> tipoVisto = vista.json("$.filas[?(@.id == " + a + ")].dias[0].tipo");
      assertThat(tipoVisto).containsExactly("PERMISO_O_MEDICO");
      List<String> tipoReal =
          leer(admin, "/api/v1/programacion/semana?desde=" + lunes)
              .json("$.filas[?(@.id == " + a + ")].dias[0].tipo");
      assertThat(tipoReal).containsExactly("DESCANSO_MEDICO");
      List<Boolean> editables = vista.json("$.filas[*].dias[*].editable");
      assertThat(editables).isNotEmpty().containsOnly(false);
      List<String> motivos = vista.json("$.filas[*].dias[*].motivo");
      assertThat(motivos).containsOnlyNulls();
      List<String> zonasVistas = vista.json("$.sedes[*].zona");
      assertThat(zonasVistas).contains("NORTE", "SUR", "ESTE", "CENTRO");
      assertThat(vista.cuerpo()).doesNotContain("DESCANSO_MEDICO", "\"dni\"", "\"celular\"");
      Respuesta diaVisto = leer(mira, "/api/v1/programacion/descanseros?fecha=" + lunes);
      assertThat(diaVisto.estado()).as(diaVisto.cuerpo()).isEqualTo(200);
      assertThat(diaVisto.cuerpo()).doesNotContain("Descanso médico\"");
      List<Boolean> puestosEditables = diaVisto.json("$.puestos[*].editable");
      assertThat(puestosEditables).doesNotContain(true);
      List<Boolean> puestosQuitables = diaVisto.json("$.puestos[*].puedeQuitar");
      assertThat(puestosQuitables).doesNotContain(true);
      assertThat(enviar(mira, ruta, dia(a, lunes, "DESCANSO", null, null, null)).estado())
          .isEqualTo(403);
      assertThat(turnoDe(a, lunes)).isEqualTo("LIBRE/DESCANSO_MEDICO");
      assertThat(enviar(admin, ruta, dia(a, lunes, "DESCANSO_MEDICO", null, null, null)).estado())
          .as("ya está así")
          .isEqualTo(400);
      // En la bitácora no se distingue el descanso médico del permiso.
      assertThat(
              jdbc.sql(
                      "SELECT detalle->>'ahora' FROM bitacora WHERE accion ="
                          + " 'PROGRAMACION_CAMBIADA' AND detalle->>'agente' = 'Zzprog A, De Prueba'"
                          + " ORDER BY id DESC LIMIT 1")
                  .query(String.class)
                  .single())
          .isEqualTo("Permiso o descanso médico");
      // Con A libre, C ya tiene plaza; después A no puede volver: la sede está completa.
      r = enviar(admin, ruta, dia(c, lunes, "DIURNO", null, null, null));
      assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
      r = enviar(admin, ruta, dia(a, lunes, "DIURNO", null, null, null));
      assertThat(r.estado()).isEqualTo(409);
      assertThat(r.<String>json("$.mensaje")).contains("pide 2 agentes");
      assertThat(enviar(admin, ruta, dia(a, lunes, "NOCTURNO", null, null, null)).estado())
          .as("de noche pide 1 y ya está")
          .isEqualTo(409);
      assertThat(turnoDe(a, lunes))
          .as("un rechazo no cambia nada")
          .isEqualTo("LIBRE/DESCANSO_MEDICO");
      // Retén de su zona: no ocupa plaza de ninguna sede.
      r = enviar(admin, ruta, dia(a, lunes, "RETEN_DIURNO", null, null, null));
      assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
      assertThat(turnoDe(a, lunes)).isEqualTo("RETEN/DIURNO/-");
      // Cambio de sede programado: exige motivo.
      assertThat(enviar(admin, ruta, dia(a, martes, "DIURNO", dos, null, null)).estado())
          .isEqualTo(400);
      r = enviar(admin, ruta, dia(a, martes, "DIURNO", dos, "Refuerzo por campaña de salud", null));
      assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
      assertThat(turnoDe(a, martes)).isEqualTo("TITULAR/DIURNO/SEDE PROG IT DOS");
      List<Boolean> otra =
          leer(admin, "/api/v1/programacion/semana?desde=" + lunes)
              .json("$.filas[?(@.id == " + a + ")].dias[1].otraSede");
      assertThat(otra).containsExactly(true);
      // Otra persona ya no cabe en la sede DOS (pide 1).
      assertThat(
              enviar(admin, ruta, dia(b, martes, "DIURNO", dos, "Otro refuerzo de prueba", null))
                  .estado())
          .isEqualTo(409);
      // Fechas y tipos inválidos.
      LocalDate hoy = LocalDate.now(LIMA);
      assertThat(
              enviar(admin, ruta, dia(a, hoy.minusDays(1), "DESCANSO", null, null, null)).estado())
          .isEqualTo(400);
      assertThat(
              enviar(admin, ruta, dia(a, hoy.plusDays(90), "DESCANSO", null, null, null)).estado())
          .isEqualTo(400);
      assertThat(enviar(admin, ruta, dia(a, miercoles, "FALTA", null, null, null)).estado())
          .isEqualTo(400);
      boolean esFeriado =
          jdbc.sql("SELECT EXISTS (SELECT 1 FROM feriado WHERE activo AND fecha = :f)")
              .param("f", miercoles)
              .query(Boolean.class)
              .single();
      if (!esFeriado) {
        assertThat(enviar(admin, ruta, dia(a, miercoles, "FERIADO", null, null, null)).estado())
            .isEqualTo(400);
      }
      // Con el turno de día de hoy en curso se puede AGREGAR a alguien (cubrir un puesto sin
      // asignar), pero ya no quitarlo. El tablero muestra que a la sede le falta asignar un puesto.
      LocalTime hora = LocalTime.now(LIMA);
      if (hora.isAfter(LocalTime.of(7, 5)) && hora.isBefore(LocalTime.of(18, 40))) {
        r = enviar(admin, ruta, dia(d2, hoy, "DIURNO", uno, null, null));
        assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
        assertThat(r.<String>json("$.mensaje")).contains("ya empezó");
        assertThat(enviar(admin, ruta, dia(d2, hoy, "SIN_PROGRAMAR", null, null, null)).estado())
            .as("un turno en curso no se quita")
            .isEqualTo(409);
        List<Integer> falta =
            leer(admin, "/api/v1/tablero").json("$.sedes[?(@.id == " + uno + ")].sinAsignar");
        assertThat(falta).containsExactly(1);
      }
      // Un día pasado ni siquiera para agregar.
      assertThat(
              enviar(admin, ruta, dia(d2, hoy.minusDays(2), "NOCTURNO", uno, null, null)).estado())
          .isEqualTo(400);

      // ---------- Descanseros ----------
      // El martes A trabaja en la sede DOS: su puesto en la sede UNO queda libre.
      Respuesta desc = leer(admin, "/api/v1/programacion/descanseros?fecha=" + martes);
      assertThat(desc.estado()).isEqualTo(200);
      List<Object> cubre = desc.json("$.puestos[?(@.titularId == " + a + ")].cubreId");
      assertThat(cubre).hasSize(1).containsOnlyNulls();
      List<Integer> disponibles = desc.json("$.disponibles[*].id");
      assertThat(disponibles).contains((int) d1, (int) d2);
      r = enviar(admin, ruta, dia(d1, martes, "DIURNO", uno, null, a));
      assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
      assertThat(r.<String>json("$.mensaje")).contains("Cubre a Zzprog A");
      // Ese puesto ya tiene reemplazo: otro descansero no entra.
      assertThat(enviar(admin, ruta, dia(d2, martes, "DIURNO", uno, null, a)).estado())
          .isEqualTo(409);
      desc = leer(admin, "/api/v1/programacion/descanseros?fecha=" + martes);
      List<Integer> cubierto = desc.json("$.puestos[?(@.titularId == " + a + ")].cubreId");
      assertThat(cubierto).containsExactly((int) d1);
      disponibles = desc.json("$.disponibles[*].id");
      assertThat(disponibles).doesNotContain((int) d1).contains((int) d2);
      // Un descansero no trabaja en su día libre... si se le programa, deja de ser libre: un solo
      // estado por día.
      r = enviar(admin, ruta, dia(d1, martes, "DESCANSO", null, null, null));
      assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
      assertThat(turnoDe(d1, martes)).isEqualTo("LIBRE/DESCANSO");
      // Repartir: el puesto libre recibe un descansero disponible.
      r =
          enviar(
              admin, "/api/v1/programacion/descanseros/repartir", "{\"fecha\":\"" + martes + "\"}");
      assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
      assertThat(
              jdbc.sql(
                      "SELECT count(*) FROM asignacion WHERE estado <> 'CANCELADA' AND cubre_a = :a"
                          + " AND fecha_operativa = :f AND sede_id = :s")
                  .param("a", a)
                  .param("f", martes)
                  .param("s", uno)
                  .query(Long.class)
                  .single())
          .isEqualTo(1L);
      // Nadie quedó con dos turnos el mismo día.
      assertThat(
              jdbc.sql(
                      "SELECT count(*) FROM (SELECT agente_id, fecha_operativa FROM asignacion"
                          + " WHERE estado <> 'CANCELADA' AND fecha_operativa BETWEEN :l AND :d"
                          + " GROUP BY 1, 2 HAVING count(*) > 1) x")
                  .param("l", lunes)
                  .param("d", domingo)
                  .query(Long.class)
                  .single())
          .isZero();
      // Dar de baja a un agente quita sus turnos futuros de la programación.
      assertThat(turnoDe(n, martes)).isEqualTo("TITULAR/NOCTURNO/SEDE PROG IT UNO");
      r =
          enviar(
              admin,
              "/api/v1/personal/agentes/" + n + "/baja",
              "{\"motivo\":\"Ya no trabaja en SISOL\"}");
      assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
      assertThat(r.<String>json("$.mensaje")).contains("Se quitaron de la programación");
      assertThat(turnoDe(n, martes)).isEqualTo("NADA");
      assertThat(turnoDe(n, miercoles)).isEqualTo("NADA");
      // Dar de baja una sede quita sus turnos futuros de la programación (y lo avisa antes).
      List<Integer> futuros =
          leer(admin, "/api/v1/mapa/sedes").json("$.sedes[?(@.id == " + dos + ")].turnosFuturos");
      assertThat(futuros).containsExactly(1);
      r =
          enviar(
              admin,
              "/api/v1/mapa/sedes/" + dos + "/baja",
              "{\"motivo\":\"La sede de prueba se cierra\"}");
      assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
      assertThat(r.<String>json("$.mensaje")).contains("de la programación su turno futuro");
      assertThat(turnoDe(a, martes)).isEqualTo("NADA");
      // «Sin programar» quita lo que tenga.
      r = enviar(admin, ruta, dia(a, lunes, "SIN_PROGRAMAR", null, null, null));
      assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
      assertThat(turnoDe(a, lunes)).isEqualTo("NADA");
    } finally {
      // Se quita todo lo programado en esa semana y se dan de baja los agentes y las sedes de
      // prueba.
      jdbc.sql(
              "UPDATE asignacion SET estado = 'CANCELADA' WHERE estado <> 'CANCELADA'"
                  + " AND fecha_operativa BETWEEN :l AND :d")
          .param("l", lunes)
          .param("d", domingo)
          .update();
      // También lo que se haya programado hoy a los agentes de prueba.
      jdbc.sql(
              "UPDATE asignacion SET estado = 'CANCELADA' WHERE estado <> 'CANCELADA'"
                  + " AND agente_id IN (:a, :b, :c, :n, :d1, :d2)")
          .param("a", a)
          .param("b", b)
          .param("c", c)
          .param("n", n)
          .param("d1", d1)
          .param("d2", d2)
          .update();
      jdbc.sql(
              "UPDATE dia_libre SET activo = false, actualizado_por = (SELECT id FROM usuario"
                  + " WHERE usuario = :u) WHERE activo AND fecha BETWEEN :l AND :d")
          .param("u", usuarioAdmin)
          .param("l", lunes)
          .param("d", domingo)
          .update();
      for (long id : List.of(a, b, c, n, d1, d2)) {
        enviar(
            admin,
            "/api/v1/personal/agentes/" + id + "/baja",
            "{\"motivo\":\"Fin de la prueba automática\"}");
      }
      for (short id : List.of(uno, dos)) {
        enviar(
            admin,
            "/api/v1/mapa/sedes/" + id + "/baja",
            "{\"motivo\":\"Fin de la prueba automática\"}");
      }
    }
  }

  /** Los datos de un titular (o descansero, sin sede) como los manda la pantalla de Personal. */
  String ficha(long id, String apellidos, Short sedeId, String turno, String descansos) {
    String dni =
        jdbc.sql("SELECT dni FROM agente WHERE id = :a")
            .param("a", id)
            .query(String.class)
            .single();
    int version =
        jdbc.sql("SELECT version FROM agente WHERE id = :a")
            .param("a", id)
            .query(Integer.class)
            .single();
    return "{\"dni\":\""
        + dni
        + "\",\"nombres\":\"De Prueba\",\"apellidos\":\""
        + apellidos
        + "\",\"celular\":\"\",\"conArma\":false,\"descansos\":"
        + descansos
        + ",\"version\":"
        + version
        + (sedeId == null
            ? ",\"tipo\":\"DESCANSERO\",\"zona\":\"NORTE\"}"
            : ",\"tipo\":\"TITULAR\",\"sedeId\":" + sedeId + ",\"turno\":\"" + turno + "\"}");
  }

  static String ausencia(long agente, String tipo, LocalDate desde, LocalDate hasta) {
    return "{\"agenteId\":"
        + agente
        + ",\"tipo\":\""
        + tipo
        + "\",\"desde\":\""
        + desde
        + "\",\"hasta\":\""
        + hasta
        + "\"}";
  }

  /** Quita lo programado a estos agentes y los da de baja, con sus sedes. */
  void limpiar(Cookie admin, List<Long> agentes, List<Short> sedes) throws Exception {
    jdbc.sql(
            "UPDATE asignacion SET estado = 'CANCELADA' WHERE estado <> 'CANCELADA'"
                + " AND agente_id IN (:ids)")
        .param("ids", agentes)
        .update();
    for (long id : agentes) {
      enviar(
          admin,
          "/api/v1/personal/agentes/" + id + "/baja",
          "{\"motivo\":\"Fin de la prueba automática\"}");
    }
    for (short id : sedes) {
      enviar(
          admin,
          "/api/v1/mapa/sedes/" + id + "/baja",
          "{\"motivo\":\"Fin de la prueba automática\"}");
    }
  }

  /**
   * El lunes de una semana sin feriados, de 3 a 6 semanas adelante. En un feriado no se decide por
   * el administrador, así que esa semana daría otro resultado: la prueba no puede depender de qué
   * día se corra (D279).
   */
  LocalDate lunesSinFeriado() {
    LocalDate primero = LocalDate.now(LIMA).with(TemporalAdjusters.next(DayOfWeek.MONDAY));
    for (int semanas : List.of(5, 6, 4, 3)) {
      LocalDate lunes = primero.plusWeeks(semanas);
      if (jdbc.sql("SELECT count(*) FROM feriado WHERE activo AND fecha BETWEEN :d AND :h")
              .param("d", lunes)
              .param("h", lunes.plusDays(6))
              .query(Long.class)
              .single()
          == 0) {
        return lunes;
      }
    }
    throw new AssertionError("De 3 a 6 semanas adelante, todas las semanas tienen feriado");
  }

  void bien(Respuesta r) {
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
  }

  @Test
  @DisplayName(
      "Ausencia de varios días en un solo paso (D277): todos los días del rango o ninguno, y dice"
          + " qué puestos quedan libres")
  void ausenciaDeVariosDias() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    LocalDate hoy = LocalDate.now(LIMA);
    LocalDate lunes = hoy.with(TemporalAdjusters.next(DayOfWeek.MONDAY)).plusWeeks(5);
    LocalDate martes = lunes.plusDays(1);
    LocalDate miercoles = lunes.plusDays(2);
    LocalDate jueves = lunes.plusDays(3);
    LocalDate viernes = lunes.plusDays(4);
    short sede = sedeNueva(admin, "SEDE AUSENCIA IT", 1, 0);
    long a = agenteNuevo(admin, "49700001", "Zzausente A", sede, "DIURNO", "[3]");
    String ruta = "/api/v1/programacion/ausencia";
    try {
      bien(enviar(admin, "/api/v1/programacion/dia", dia(a, lunes, "DIURNO", null, null, null)));
      bien(enviar(admin, "/api/v1/programacion/dia", dia(a, martes, "DIURNO", null, null, null)));
      bien(
          enviar(
              admin, "/api/v1/programacion/dia", dia(a, miercoles, "DESCANSO", null, null, null)));

      // Solo quien programa.
      String vacaciones = ausencia(a, "VACACIONES", lunes, jueves);
      for (String rol : List.of("OPERADOR", "SUPERVISOR")) {
        Cookie otro = sesion(rol, "SUPERVISOR".equals(rol) ? "NORTE" : null);
        assertThat(enviar(otro, ruta, vacaciones).estado()).isEqualTo(403);
      }
      // Datos que no valen: nada cambia.
      assertThat(enviar(admin, ruta, ausencia(a, "DESCANSO", lunes, jueves)).estado())
          .isEqualTo(400);
      assertThat(enviar(admin, ruta, ausencia(a, "VACACIONES", jueves, lunes)).estado())
          .isEqualTo(400);
      assertThat(enviar(admin, ruta, ausencia(a, "PERMISO", hoy.minusDays(1), lunes)).estado())
          .isEqualTo(400);
      assertThat(enviar(admin, ruta, ausencia(a, "PERMISO", lunes, hoy.plusDays(63))).estado())
          .isEqualTo(400);
      assertThat(enviar(admin, ruta, ausencia(999999999L, "PERMISO", lunes, martes)).estado())
          .isEqualTo(404);
      assertThat(turnoDe(a, lunes)).isEqualTo("TITULAR/DIURNO/SEDE AUSENCIA IT");

      Respuesta r = enviar(admin, ruta, vacaciones);
      bien(r);
      assertThat(r.<String>json("$.mensaje")).contains("Vacaciones", "(4 días)", "3 puestos");
      // Lunes y martes trabajaba; el jueves no estaba programado y su puesto está vacío. El
      // miércoles ya descansaba: ese puesto no queda libre por la ausencia.
      assertThat(r.<List<String>>json("$.libres[*].fecha"))
          .containsExactly(lunes.toString(), martes.toString(), jueves.toString());
      for (LocalDate f : List.of(lunes, martes, miercoles, jueves)) {
        assertThat(turnoDe(a, f)).isEqualTo("LIBRE/VACACIONES");
      }
      assertThat(turnoDe(a, viernes)).as("fuera del rango").isEqualTo("NADA");
      assertThat(enviar(admin, ruta, vacaciones).estado()).as("ya está así").isEqualTo(400);

      // Se puede alargar o corregir encima: cambia lo que haga falta.
      r = enviar(admin, ruta, ausencia(a, "DESCANSO_MEDICO", jueves, viernes));
      bien(r);
      assertThat(turnoDe(a, miercoles)).isEqualTo("LIBRE/VACACIONES");
      assertThat(turnoDe(a, jueves)).isEqualTo("LIBRE/DESCANSO_MEDICO");
      assertThat(turnoDe(a, viernes)).isEqualTo("LIBRE/DESCANSO_MEDICO");
      // En la bitácora, un registro por día y sin distinguir el descanso médico (D107).
      assertThat(
              jdbc.sql(
                      "SELECT detalle->>'ahora' FROM bitacora WHERE accion ="
                          + " 'PROGRAMACION_CAMBIADA' AND detalle->>'agente' = 'Zzausente A, De"
                          + " Prueba' ORDER BY id DESC LIMIT 2")
                  .query(String.class)
                  .list())
          .containsExactly("Permiso o descanso médico", "Permiso o descanso médico");

      // Si un día no se puede (aquí, su turno ya fue despachado), el aviso dice cuál es y no se
      // guarda ninguno (D279).
      LocalDate otroLunes = lunes.plusDays(7);
      LocalDate otroMartes = lunes.plusDays(8);
      bien(
          enviar(
              admin, "/api/v1/programacion/dia", dia(a, otroMartes, "DIURNO", null, null, null)));
      jdbc.sql(
              "UPDATE asignacion SET estado = 'DESPACHADO' WHERE agente_id = :a"
                  + " AND fecha_operativa = :f AND estado = 'PROGRAMADA'")
          .param("a", a)
          .param("f", otroMartes)
          .update();
      r = enviar(admin, ruta, ausencia(a, "PERMISO", otroLunes, lunes.plusDays(9)));
      assertThat(r.estado()).as(r.cuerpo()).isEqualTo(409);
      assertThat(r.<String>json("$.mensaje"))
          .contains(
              "Martes " + otroMartes.format(DIA_MES_ANIO),
              "no se quita de la programación",
              "No se guardó ningún día");
      assertThat(turnoDe(a, otroLunes)).as("el lunes sí se podía, pero tampoco").isEqualTo("NADA");

      // Si un día no se puede (su turno ya empezó), no se cambia ninguno.
      LocalTime hora = LocalTime.now(LIMA);
      if (hora.isAfter(LocalTime.of(7, 5)) && hora.isBefore(LocalTime.of(18, 40))) {
        bien(enviar(admin, "/api/v1/programacion/dia", dia(a, hoy, "DIURNO", null, null, null)));
        r = enviar(admin, ruta, ausencia(a, "PERMISO", hoy, hoy.plusDays(2)));
        assertThat(r.estado()).isEqualTo(409);
        assertThat(r.<String>json("$.mensaje"))
            .contains("ya empezó", "día siguiente", "No se guardó ningún día");
        assertThat(turnoDe(a, hoy.plusDays(1))).isEqualTo("NADA");
      }
    } finally {
      // El turno despachado vuelve a programado: si no, la limpieza no lo podría quitar.
      jdbc.sql(
              "UPDATE asignacion SET estado = 'PROGRAMADA' WHERE estado = 'DESPACHADO'"
                  + " AND agente_id = :a")
          .param("a", a)
          .update();
      limpiar(admin, List.of(a), List.of(sede));
    }
  }

  static String diaSemana(LocalDate fecha, String tipo) {
    return "{\"fecha\":\""
        + fecha
        + "\",\"tipo\":\""
        + tipo
        + "\",\"sedeId\":null,\"motivo\":null}";
  }

  /** Un día con la huella de lo que se veía en la pantalla (D287). */
  static String diaSemana(LocalDate fecha, String tipo, String huella) {
    return diaSemana(fecha, tipo).replace("\"motivo\":null", "\"huella\":\"" + huella + "\"");
  }

  /** Las huellas de la semana de una persona, como las recibe la pantalla (null si solo mira). */
  List<String> huellas(Cookie quien, long agente, LocalDate lunes) throws Exception {
    Respuesta r = leer(quien, "/api/v1/programacion/semana?desde=" + lunes);
    bien(r);
    List<List<String>> x = r.json("$.filas[?(@.id == " + agente + ")].huellas");
    return x.get(0);
  }

  /** Si ese turno se puede cambiar en la semana y si se puede quitar en «Descanseros». */
  List<Boolean> sePuede(Cookie quien, long agente, short sede, LocalDate f) throws Exception {
    LocalDate lunes = f.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    Respuesta r = leer(quien, "/api/v1/programacion/semana?desde=" + lunes);
    bien(r);
    List<Boolean> x = new ArrayList<>();
    List<Boolean> uno =
        r.json(
            "$.filas[?(@.id == "
                + agente
                + ")].dias["
                + (f.getDayOfWeek().getValue() - 1)
                + "].editable");
    x.addAll(uno);
    r = leer(quien, "/api/v1/programacion/descanseros?fecha=" + f);
    bien(r);
    uno =
        r.json("$.puestos[?(@.sedeId == " + sede + " && @.cubreId == " + agente + ")].puedeQuitar");
    x.addAll(uno);
    return x;
  }

  static String semana(long agente, String... dias) {
    return "{\"agenteId\":" + agente + ",\"dias\":[" + String.join(",", dias) + "]}";
  }

  long cambiosEnBitacora(String agente) {
    return jdbc.sql(
            "SELECT count(*) FROM bitacora WHERE accion = 'PROGRAMACION_CAMBIADA'"
                + " AND detalle->>'agente' = :a")
        .param("a", agente)
        .query(Long.class)
        .single();
  }

  @Test
  @DisplayName(
      "La semana de una persona en un solo paso (D278): guarda todos los días o ninguno, dice cuál"
          + " falló y no cuenta como error el día que ya estaba así")
  void semanaDeUnaPersona() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    LocalDate lunes =
        LocalDate.now(LIMA).with(TemporalAdjusters.next(DayOfWeek.MONDAY)).plusWeeks(6);
    LocalDate martes = lunes.plusDays(1);
    LocalDate miercoles = lunes.plusDays(2);
    LocalDate jueves = lunes.plusDays(3);
    LocalDate viernes = lunes.plusDays(4);
    LocalDate sabado = lunes.plusDays(5);
    short sede = sedeNueva(admin, "SEDE SEMANA IT", 1, 1);
    long a = agenteNuevo(admin, "49710001", "Zzsemana A", sede, "DIURNO", "[]");
    long b = agenteNuevo(admin, "49710002", "Zzsemana B", sede, "DIURNO", "[]");
    String ruta = "/api/v1/programacion/semana/persona";
    try {
      for (LocalDate f : List.of(lunes, martes, miercoles)) {
        bien(enviar(admin, "/api/v1/programacion/dia", dia(a, f, "DIURNO", null, null, null)));
      }

      // Solo quien programa.
      String cambio = semana(a, diaSemana(lunes, "DESCANSO"));
      for (String rol : List.of("OPERADOR", "SUPERVISOR")) {
        Cookie otro = sesion(rol, "SUPERVISOR".equals(rol) ? "NORTE" : null);
        assertThat(enviar(otro, ruta, cambio).estado()).isEqualTo(403);
      }
      // Datos que no valen: nada cambia.
      assertThat(enviar(admin, ruta, semana(a)).estado()).isEqualTo(400);
      assertThat(
              enviar(
                      admin,
                      ruta,
                      semana(a, diaSemana(lunes, "DESCANSO"), diaSemana(lunes, "VACACIONES")))
                  .estado())
          .as("el mismo día dos veces")
          .isEqualTo(400);
      String dosSemanas =
          semana(a, diaSemana(lunes, "DESCANSO"), diaSemana(lunes.plusDays(7), "DESCANSO"));
      assertThat(enviar(admin, ruta, dosSemanas).estado()).as("días de dos semanas").isEqualTo(400);
      assertThat(enviar(admin, ruta, semana(a, diaSemana(lunes, "QUIZAS"))).estado())
          .isEqualTo(400);
      assertThat(enviar(admin, ruta, semana(999999999L, diaSemana(lunes, "DESCANSO"))).estado())
          .isEqualTo(404);
      assertThat(turnoDe(a, lunes)).isEqualTo("TITULAR/DIURNO/SEDE SEMANA IT");

      // Cinco días: cuatro cambian y el miércoles ya estaba así.
      long antes = cambiosEnBitacora("Zzsemana A, De Prueba");
      Respuesta r =
          enviar(
              admin,
              ruta,
              semana(
                  a,
                  diaSemana(viernes, "DIURNO"),
                  diaSemana(lunes, "DESCANSO"),
                  diaSemana(martes, "NOCTURNO"),
                  diaSemana(miercoles, "DIURNO"),
                  diaSemana(jueves, "VACACIONES")));
      bien(r);
      assertThat(r.<String>json("$.mensaje"))
          .contains("Zzsemana A", "se cambiaron 4 días", "1 ya estaba así");
      List<String> cambios = r.json("$.cambios");
      assertThat(cambios).hasSize(4);
      assertThat(cambios.get(0)).as("en orden de fecha").startsWith(lunes.format(DIA_MES_ANIO));
      assertThat(turnoDe(a, lunes)).isEqualTo("LIBRE/DESCANSO");
      assertThat(turnoDe(a, martes)).isEqualTo("TITULAR/NOCTURNO/SEDE SEMANA IT");
      assertThat(turnoDe(a, miercoles)).isEqualTo("TITULAR/DIURNO/SEDE SEMANA IT");
      assertThat(turnoDe(a, jueves)).isEqualTo("LIBRE/VACACIONES");
      assertThat(turnoDe(a, viernes)).isEqualTo("TITULAR/DIURNO/SEDE SEMANA IT");
      assertThat(cambiosEnBitacora("Zzsemana A, De Prueba"))
          .as("un registro por día que cambió")
          .isEqualTo(antes + 4);
      r = enviar(admin, ruta, semana(a, diaSemana(lunes, "DESCANSO")));
      assertThat(r.estado()).as("ya está así").isEqualTo(400);

      // O todos o ninguno: el lunes de B entraría (A descansa), pero el viernes la sede ya tiene
      // a su único agente de día. No se guarda ninguno y el aviso dice qué día falló.
      r = enviar(admin, ruta, semana(b, diaSemana(lunes, "DIURNO"), diaSemana(viernes, "DIURNO")));
      assertThat(r.estado()).as(r.cuerpo()).isEqualTo(409);
      assertThat(r.<String>json("$.mensaje"))
          .contains("Viernes " + viernes.format(DIA_MES_ANIO), "No se guardó ningún día");
      assertThat(turnoDe(b, lunes)).isEqualTo("NADA");
      assertThat(turnoDe(b, viernes)).isEqualTo("NADA");
      assertThat(cambiosEnBitacora("Zzsemana B, De Prueba")).isZero();
      // Sin el viernes, sí.
      bien(
          enviar(
              admin, ruta, semana(b, diaSemana(lunes, "DIURNO"), diaSemana(sabado, "DESCANSO"))));
      assertThat(turnoDe(b, lunes)).isEqualTo("TITULAR/DIURNO/SEDE SEMANA IT");
      assertThat(turnoDe(b, sabado)).isEqualTo("LIBRE/DESCANSO");

      // Un turno con actividad (aquí, ya despachado) no se quita. El aviso dice qué día es, y el
      // martes, que sí se podía cambiar, tampoco se guarda.
      jdbc.sql(
              "UPDATE asignacion SET estado = 'DESPACHADO' WHERE agente_id = :a"
                  + " AND fecha_operativa = :f AND estado = 'PROGRAMADA'")
          .param("a", a)
          .param("f", miercoles)
          .update();
      antes = cambiosEnBitacora("Zzsemana A, De Prueba");
      String conActividad =
          semana(a, diaSemana(martes, "DESCANSO"), diaSemana(miercoles, "DESCANSO"));
      r = enviar(admin, ruta, conActividad);
      assertThat(r.estado()).as(r.cuerpo()).isEqualTo(409);
      assertThat(r.<String>json("$.mensaje"))
          .contains(
              "Miércoles " + miercoles.format(DIA_MES_ANIO),
              "no se quita de la programación",
              "No se guardó ningún día");
      assertThat(turnoDe(a, martes)).isEqualTo("TITULAR/NOCTURNO/SEDE SEMANA IT");
      assertThat(cambiosEnBitacora("Zzsemana A, De Prueba")).isEqualTo(antes);
    } finally {
      // El turno despachado vuelve a programado: si no, la limpieza no lo podría quitar.
      jdbc.sql(
              "UPDATE asignacion SET estado = 'PROGRAMADA' WHERE estado = 'DESPACHADO'"
                  + " AND agente_id IN (:ids)")
          .param("ids", List.of(a, b))
          .update();
      limpiar(admin, List.of(a, b), List.of(sede));
    }
  }

  @Test
  @DisplayName(
      "La semana de una persona no borra lo que otra persona puso mientras se elegía (D287): dice"
          + " qué día cambió y qué tiene, no guarda ninguno y deja repetirlo sabiendo lo que hay")
  void semanaQueCambioMientrasSeEditaba() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    LocalDate lunes =
        LocalDate.now(LIMA).with(TemporalAdjusters.next(DayOfWeek.MONDAY)).plusWeeks(6);
    LocalDate martes = lunes.plusDays(1);
    LocalDate miercoles = lunes.plusDays(2);
    short sede = sedeNueva(admin, "SEDE HUELLA IT", 1, 1);
    long a = agenteNuevo(admin, "49710003", "Zzhuella A", sede, "DIURNO", "[]");
    short otra = sedeNueva(admin, "SEDE HUELLA DOS IT", 1, 1);
    long b = agenteNuevo(admin, "49710007", "Zzhuella B", null, null, "[]");
    String unDia = "/api/v1/programacion/dia";
    String ruta = "/api/v1/programacion/semana/persona";
    try {
      bien(enviar(admin, unDia, dia(a, lunes, "DIURNO", null, null, null)));
      bien(enviar(admin, unDia, dia(a, martes, "DIURNO", null, null, null)));
      List<String> vistas = huellas(admin, a, lunes);
      assertThat(vistas).hasSize(7).doesNotContainNull();
      assertThat(huellas(admin, a, lunes)).as("sin cambios, la misma").isEqualTo(vistas);
      assertThat(huellas(sesion("SUPERVISOR", "NORTE"), a, lunes)).as("quien solo mira").isNull();

      // Otra persona pone descanso médico el martes: lo elegido antes de eso no se guarda.
      bien(enviar(admin, unDia, dia(a, martes, "DESCANSO_MEDICO", null, null, null)));
      long antes = cambiosEnBitacora("Zzhuella A, De Prueba");
      Respuesta r =
          enviar(
              admin,
              ruta,
              semana(
                  a,
                  diaSemana(lunes, "DESCANSO", vistas.get(0)),
                  diaSemana(martes, "VACACIONES", vistas.get(1))));
      assertThat(r.estado()).as(r.cuerpo()).isEqualTo(409);
      assertThat(r.<String>json("$.mensaje"))
          .isEqualTo(
              "Martes "
                  + martes.format(DIA_MES_ANIO)
                  + ": Ese día cambió mientras lo editabas; ahora tiene: Descanso médico."
                  + " No se guardó ningún día.");
      assertThat(turnoDe(a, lunes)).isEqualTo("TITULAR/DIURNO/SEDE HUELLA IT");
      assertThat(turnoDe(a, martes)).isEqualTo("LIBRE/DESCANSO_MEDICO");
      assertThat(cambiosEnBitacora("Zzhuella A, De Prueba")).isEqualTo(antes);

      // Con la semana vuelta a pedir, sí. Y un día vacío que alguien llenó también cuenta.
      List<String> nuevas = huellas(admin, a, lunes);
      assertThat(nuevas.get(0)).isEqualTo(vistas.get(0));
      assertThat(nuevas.get(1)).isNotEqualTo(vistas.get(1));
      bien(
          enviar(
              admin,
              ruta,
              semana(
                  a,
                  diaSemana(lunes, "DESCANSO", nuevas.get(0)),
                  diaSemana(martes, "VACACIONES", nuevas.get(1)))));
      assertThat(turnoDe(a, martes)).isEqualTo("LIBRE/VACACIONES");

      // Se perdió la respuesta y se repite el mismo guardado: ya está así, nadie lo cambió (D289).
      long hechos = cambiosEnBitacora("Zzhuella A, De Prueba");
      r =
          enviar(
              admin,
              ruta,
              semana(
                  a,
                  diaSemana(lunes, "DESCANSO", nuevas.get(0)),
                  diaSemana(martes, "VACACIONES", nuevas.get(1))));
      assertThat(r.estado()).as(r.cuerpo()).isEqualTo(400);
      assertThat(r.<String>json("$.mensaje")).isEqualTo("Esos días ya están así.");
      assertThat(cambiosEnBitacora("Zzhuella A, De Prueba")).isEqualTo(hechos);
      bien(enviar(admin, unDia, dia(a, miercoles, "NOCTURNO", null, null, null)));
      r = enviar(admin, ruta, semana(a, diaSemana(miercoles, "DESCANSO", nuevas.get(2))));
      assertThat(r.estado()).as(r.cuerpo()).isEqualTo(409);
      assertThat(r.<String>json("$.mensaje")).contains("ahora tiene: Turno de noche en ");
      assertThat(turnoDe(a, miercoles)).isEqualTo("TITULAR/NOCTURNO/SEDE HUELLA IT");

      // También cuentan la sede de un turno igual y el motivo de un día libre (D289).
      bien(enviar(admin, unDia, dia(b, lunes, "DIURNO", sede, null, null)));
      bien(enviar(admin, unDia, dia(b, martes, "VACACIONES", null, null, null)));
      List<String> deB = huellas(admin, b, lunes);
      bien(enviar(admin, unDia, dia(b, lunes, "DIURNO", otra, null, null)));
      bien(enviar(admin, unDia, dia(b, martes, "DESCANSO_MEDICO", null, null, null)));
      for (int i = 0; i < 2; i++) {
        r = enviar(admin, ruta, semana(b, diaSemana(lunes.plusDays(i), "PERMISO", deB.get(i))));
        assertThat(r.estado()).as(r.cuerpo()).isEqualTo(409);
      }
      assertThat(turnoDe(b, lunes)).isEqualTo("TITULAR/DIURNO/SEDE HUELLA DOS IT");
      assertThat(turnoDe(b, martes)).isEqualTo("LIBRE/DESCANSO_MEDICO");
    } finally {
      limpiar(admin, List.of(a, b), List.of(sede, otra));
    }
  }

  @Test
  @DisplayName(
      "«Vacaciones, descanso médico o permiso…» espera a que termine el guardado de la misma persona"
          + " en cualquiera de sus semanas: así ninguno borra al otro sin avisar (D289)")
  void laAusenciaEsperaAlOtroGuardado() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    LocalDate lunes =
        LocalDate.now(LIMA).with(TemporalAdjusters.next(DayOfWeek.MONDAY)).plusWeeks(6);
    LocalDate siguiente = lunes.plusWeeks(1);
    short sede = sedeNueva(admin, "SEDE ESPERA IT", 1, 1);
    long a = agenteNuevo(admin, "49710006", "Zzespera A", sede, "DIURNO", "[]");
    try (Connection otro = datos.getConnection()) {
      otro.setAutoCommit(false);
      // Como «Guardar la semana» de la segunda semana, a medio guardar.
      try (PreparedStatement p =
          otro.prepareStatement("SELECT pg_advisory_xact_lock(7412, hashtext(?))")) {
        p.setString(1, "0|" + siguiente + "|PERSONA_" + a);
        p.execute();
      }
      CompletableFuture<Respuesta> ausencia =
          CompletableFuture.supplyAsync(
              () -> {
                try {
                  return enviar(
                      admin,
                      "/api/v1/programacion/ausencia",
                      ausencia(a, "DESCANSO_MEDICO", lunes.plusDays(5), siguiente.plusDays(1)));
                } catch (Exception e) {
                  throw new IllegalStateException(e);
                }
              });
      assertThatThrownBy(() -> ausencia.get(1500, TimeUnit.MILLISECONDS))
          .isInstanceOf(TimeoutException.class);
      otro.rollback(); // terminó el otro: ahora sí
      bien(ausencia.get(20, TimeUnit.SECONDS));
      assertThat(turnoDe(a, siguiente)).isEqualTo("LIBRE/DESCANSO_MEDICO");
    } finally {
      limpiar(admin, List.of(a), List.of(sede));
    }
  }

  @Test
  @DisplayName(
      "Los días que pasan del límite de 62 no salen como cambiables, ni en la semana ni en los"
          + " descanseros ni en los supervisores, y el aviso dice hasta qué fecha se programa (D288)")
  void diasMasAllaDelLimite() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    LocalDate ultimo = LocalDate.now(LIMA).plusDays(62);
    LocalDate pasado = ultimo.plusDays(1);
    short sede = sedeNueva(admin, "SEDE LIMITE IT", 1, 1);
    long a = agenteNuevo(admin, "49710004", "Zzlimite A", sede, "DIURNO", "[]");
    long b = agenteNuevo(admin, "49710008", "Zzlimite B", null, null, "[]");
    long s = supervisorNuevo(admin, "49710005", "Zzlimite S", "DIURNO", "[]");
    try {
      bien(enviar(admin, "/api/v1/programacion/dia", dia(a, ultimo, "DIURNO", null, null, null)));
      for (LocalDate f : List.of(ultimo.minusDays(1), ultimo, pasado, ultimo.plusDays(7))) {
        LocalDate lunes = f.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        Respuesta r = leer(admin, "/api/v1/programacion/semana?desde=" + lunes);
        bien(r);
        assertThat(r.<String>json("$.ultimoDia")).isEqualTo(ultimo.toString());
        List<Boolean> editable =
            r.json(
                "$.filas[?(@.id == "
                    + a
                    + ")].dias["
                    + (f.getDayOfWeek().getValue() - 1)
                    + "].editable");
        assertThat(editable).as("semana, " + f).containsExactly(!f.isAfter(ultimo));
        // La plaza de noche no tiene titular: sale como puesto libre todos los días.
        r = leer(admin, "/api/v1/programacion/descanseros?fecha=" + f);
        bien(r);
        List<Boolean> puesto = r.json("$.puestos[?(@.sedeId == " + sede + ")].editable");
        assertThat(puesto).as("descanseros, " + f).isNotEmpty().containsOnly(!f.isAfter(ultimo));
        r = leer(admin, "/api/v1/programacion/supervisores?desde=" + lunes);
        bien(r);
        assertThat(r.<String>json("$.ultimoDia")).isEqualTo(ultimo.toString());
        editable =
            r.json(
                "$.filas[?(@.id == "
                    + s
                    + ")].dias["
                    + (f.getDayOfWeek().getValue() - 1)
                    + "].editable");
        assertThat(editable).as("supervisores, " + f).containsExactly(!f.isAfter(ultimo));
      }
      // Un día que ya tiene turno (los arma «Programar la semana automáticamente…») tampoco (D289).
      bien(enviar(admin, "/api/v1/programacion/dia", dia(b, ultimo, "NOCTURNO", sede, null, null)));
      assertThat(sePuede(admin, b, sede, ultimo)).containsExactly(true, true);
      jdbc.sql(
              "UPDATE asignacion SET fecha_operativa = :f, inicio = inicio + interval '1 day',"
                  + " fin = fin + interval '1 day' WHERE agente_id IN (:a, :b)")
          .param("f", pasado)
          .param("a", a)
          .param("b", b)
          .update();
      assertThat(sePuede(admin, b, sede, pasado)).containsExactly(false, false);
      jdbc.sql("UPDATE asignacion SET estado = 'CANCELADA' WHERE agente_id IN (:a, :b)")
          .param("a", a)
          .param("b", b)
          .update();
      String hasta = "Hoy solo se programa hasta el ";
      Respuesta r =
          enviar(admin, "/api/v1/programacion/dia", dia(a, pasado, "DESCANSO", null, null, null));
      assertThat(r.estado()).as(r.cuerpo()).isEqualTo(400);
      assertThat(r.<String>json("$.mensaje"))
          .startsWith(hasta)
          .contains(ultimo.format(DIA_MES_ANIO) + " (62 días adelante)");
      r =
          enviar(
              admin,
              "/api/v1/programacion/semana/persona",
              semana(a, diaSemana(pasado, "DESCANSO")));
      assertThat(r.estado()).as(r.cuerpo()).isEqualTo(400);
      assertThat(r.<String>json("$.mensaje")).contains(hasta, "No se guardó ningún día");
      assertThat(turnoDe(a, pasado)).isEqualTo("NADA");
      r = enviar(admin, "/api/v1/programacion/supervisores/dia", supDia(s, pasado, false));
      assertThat(r.estado()).as(r.cuerpo()).isEqualTo(400);
      assertThat(r.<String>json("$.mensaje")).startsWith(hasta);
    } finally {
      enviar(
          admin,
          "/api/v1/personal/supervisores/" + s + "/baja",
          "{\"motivo\":\"Fin de la prueba automática\"}");
      limpiar(admin, List.of(a, b), List.of(sede));
    }
  }

  @Test
  @DisplayName(
      "Cambiar la sede, el turno o los descansos en Personal (D277): muestra qué días programados"
          + " cambian, los cambia solo si se acepta y respeta lo puesto aparte")
  void cambioDeLoHabitual() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    LocalDate lunes = lunesSinFeriado();
    LocalDate martes = lunes.plusDays(1);
    LocalDate miercoles = lunes.plusDays(2);
    LocalDate jueves = lunes.plusDays(3);
    LocalDate viernes = lunes.plusDays(4);
    LocalDate sabado = lunes.plusDays(5);
    LocalDate domingo = lunes.plusDays(6);
    short uno = sedeNueva(admin, "SEDE HABITUAL IT UNO", 1, 1);
    short dos = sedeNueva(admin, "SEDE HABITUAL IT DOS", 1, 0);
    long a = agenteNuevo(admin, "49700011", "Zzhabitual A", uno, "DIURNO", "[2]");
    long b = agenteNuevo(admin, "49700012", "Zzhabitual B", dos, "DIURNO", "[]");
    long d = agenteNuevo(admin, "49700013", "Zzhabitual D", null, null, "[]");
    String unDia = "/api/v1/programacion/dia";
    String editar = "/api/v1/personal/agentes/" + a;
    String revisar = editar + "/semana/revisar";
    try {
      bien(enviar(admin, unDia, dia(a, lunes, "DIURNO", null, null, null)));
      bien(enviar(admin, unDia, dia(a, martes, "DESCANSO", null, null, null)));
      bien(enviar(admin, unDia, dia(a, miercoles, "DIURNO", null, null, null)));
      bien(enviar(admin, unDia, dia(a, jueves, "VACACIONES", null, null, null)));
      bien(enviar(admin, unDia, dia(a, viernes, "DIURNO", dos, "Refuerzo de la campaña", null)));
      bien(enviar(admin, unDia, dia(a, sabado, "RETEN_DIURNO", null, null, null)));
      bien(enviar(admin, unDia, dia(a, domingo, "DIURNO", null, null, null)));
      bien(enviar(admin, unDia, dia(d, martes, "DIURNO", uno, null, a)));

      // ---------- Pasa a descansar los miércoles: se muestra, no se guarda ----------
      String descansaMiercoles = ficha(a, "Zzhabitual A", uno, "DIURNO", "[3]");
      Respuesta r = enviar(admin, revisar, descansaMiercoles);
      bien(r);
      assertThat(r.<List<String>>json("$.cambian[*].fecha")).containsExactly(miercoles.toString());
      assertThat(r.<String>json("$.cambian[0].quedara")).isEqualTo("Descanso");
      // Martes: su puesto ya lo cubre el descansero. Viernes y sábado se pusieron aparte. Las
      // vacaciones del jueves ni se mencionan: no se tocan.
      assertThat(r.<List<String>>json("$.seQuedan[*].fecha"))
          .containsExactly(martes.toString(), viernes.toString(), sabado.toString());
      assertThat(r.<String>json("$.seQuedan[0].porQue")).contains("ya tiene todos");
      assertThat(turnoDe(a, miercoles)).isEqualTo("TITULAR/DIURNO/SEDE HABITUAL IT UNO");
      assertThat(enviar(sesion("OPERADOR", null), revisar, descansaMiercoles).estado())
          .isEqualTo(403);
      // Cambiar solo el nombre no alcanza a la semana.
      r = enviar(admin, revisar, ficha(a, "Zzhabitual Otro", uno, "DIURNO", "[2]"));
      bien(r);
      assertThat(r.<List<Object>>json("$.cambian")).isEmpty();
      assertThat(r.<List<Object>>json("$.seQuedan")).isEmpty();

      // ---------- Guardar sin tocar la semana: lo dice ----------
      r = enviar(admin, editar, descansaMiercoles);
      bien(r);
      assertThat(r.<String>json("$.mensaje"))
          .contains("1 día de su programación sigue como estaba");
      assertThat(turnoDe(a, miercoles)).isEqualTo("TITULAR/DIURNO/SEDE HABITUAL IT UNO");
      bien(enviar(admin, editar, ficha(a, "Zzhabitual A", uno, "DIURNO", "[2]")));

      // ---------- Guardar y cambiar: solo exactamente lo que se mostró ----------
      descansaMiercoles = ficha(a, "Zzhabitual A", uno, "DIURNO", "[3]");
      String vieja = enviar(admin, revisar, descansaMiercoles).json("$.huella");
      bien(enviar(admin, unDia, dia(d, martes, "SIN_PROGRAMAR", null, null, null)));
      assertThat(enviar(admin, editar + "?semana=" + vieja, descansaMiercoles).estado())
          .as("la programación cambió después de revisar")
          .isEqualTo(409);
      assertThat(
              jdbc.sql("SELECT array_to_string(descansos, ',') FROM agente WHERE id = :a")
                  .param("a", a)
                  .query(String.class)
                  .single())
          .as("no se guardó nada")
          .isEqualTo("2");
      r = enviar(admin, revisar, descansaMiercoles);
      assertThat(r.<List<String>>json("$.cambian[*].fecha"))
          .containsExactly(martes.toString(), miercoles.toString());
      r = enviar(admin, editar + "?semana=" + r.<String>json("$.huella"), descansaMiercoles);
      bien(r);
      assertThat(r.<String>json("$.mensaje")).contains("Se cambiaron 2 días");
      assertThat(turnoDe(a, martes)).isEqualTo("TITULAR/DIURNO/SEDE HABITUAL IT UNO");
      assertThat(turnoDe(a, miercoles)).isEqualTo("LIBRE/DESCANSO");
      assertThat(turnoDe(a, jueves)).isEqualTo("LIBRE/VACACIONES");
      assertThat(turnoDe(a, viernes)).isEqualTo("TITULAR/DIURNO/SEDE HABITUAL IT DOS");
      assertThat(turnoDe(a, sabado)).isEqualTo("RETEN/DIURNO/-");

      // ---------- Pasa a la noche: avisa si entraría de día saliendo de la noche ----------
      bien(enviar(admin, unDia, dia(d, jueves, "DIURNO", uno, null, a)));
      bien(enviar(admin, unDia, dia(a, miercoles, "RETEN_DIURNO", null, null, null)));
      String deNoche = ficha(a, "Zzhabitual A", uno, "NOCTURNO", "[3]");
      r = enviar(admin, revisar, deNoche);
      bien(r);
      assertThat(r.<List<String>>json("$.cambian[*].fecha"))
          .containsExactly(lunes.toString(), martes.toString(), domingo.toString());
      assertThat(r.<List<String>>json("$.avisos")).hasSize(1);
      assertThat(r.<String>json("$.avisos[0]")).contains("dos turnos seguidos");
      bien(enviar(admin, editar + "?semana=" + r.<String>json("$.huella"), deNoche));
      assertThat(turnoDe(a, lunes)).isEqualTo("TITULAR/NOCTURNO/SEDE HABITUAL IT UNO");
      // Quien cubría su puesto de día sigue ahí, pero ya no figura como su reemplazo de noche.
      assertThat(turnoDe(d, jueves)).isEqualTo("TITULAR/DIURNO/SEDE HABITUAL IT UNO");
      assertThat(
              jdbc.sql(
                      "SELECT count(*) FROM asignacion WHERE cubre_a = :a AND estado <>"
                          + " 'CANCELADA'")
                  .param("a", a)
                  .query(Long.class)
                  .single())
          .isZero();

      // ---------- Pasa a otra sede: donde no hay plaza, el día se queda como estaba ----------
      bien(enviar(admin, unDia, dia(b, lunes, "DIURNO", null, null, null)));
      String enDos = ficha(a, "Zzhabitual A", dos, "DIURNO", "[3]");
      r = enviar(admin, revisar, enDos);
      bien(r);
      assertThat(r.<List<String>>json("$.cambian[*].fecha"))
          .containsExactly(martes.toString(), domingo.toString());
      // El viernes ya trabaja ahí; no hay nada que decir de ese día.
      assertThat(r.<List<String>>json("$.seQuedan[*].fecha"))
          .containsExactly(lunes.toString(), miercoles.toString(), sabado.toString());
      bien(enviar(admin, editar + "?semana=" + r.<String>json("$.huella"), enDos));
      assertThat(turnoDe(a, lunes)).isEqualTo("TITULAR/NOCTURNO/SEDE HABITUAL IT UNO");
      assertThat(turnoDe(a, martes)).isEqualTo("TITULAR/DIURNO/SEDE HABITUAL IT DOS");

      // ---------- Pasa a descansero: queda disponible ----------
      r = enviar(admin, revisar, ficha(a, "Zzhabitual A", null, null, "[3]"));
      bien(r);
      assertThat(r.<List<String>>json("$.cambian[*].quedara"))
          .isNotEmpty()
          .containsOnly("Sin programar (queda disponible)");
    } finally {
      limpiar(admin, List.of(a, b, d), List.of(uno, dos));
    }
  }

  /**
   * Los lunes, de hoy a 62 días, de las semanas que ya tienen a alguien trabajando o descansando.
   */
  List<LocalDate> semanasArmadas() {
    LocalDate hoy = LocalDate.now(LIMA);
    List<LocalDate> armadas = new ArrayList<>();
    for (LocalDate l = hoy.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        !l.isAfter(hoy.plusDays(62));
        l = l.plusDays(7)) {
      long filas =
          jdbc.sql(
                  "SELECT (SELECT count(*) FROM asignacion WHERE tipo = 'TITULAR' AND estado <>"
                      + " 'CANCELADA' AND fecha_operativa BETWEEN :d AND :h) + (SELECT count(*)"
                      + " FROM dia_libre WHERE activo AND tipo = 'DESCANSO' AND fecha BETWEEN :d"
                      + " AND :h)")
              .param("d", l)
              .param("h", l.plusDays(6))
              .query(Long.class)
              .single();
      if (filas > 0) {
        armadas.add(l);
      }
    }
    return armadas;
  }

  @Test
  @DisplayName(
      "Cambiar en Personal el descanso de un descansero (D279): se le quita el viejo y se le pone"
          + " el nuevo, solo en las semanas ya armadas y sin tocar lo que cubre")
  void descansoNuevoDelDescansero() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    LocalDate lunes = lunesSinFeriado();
    LocalDate martes = lunes.plusDays(1);
    LocalDate miercoles = lunes.plusDays(2);
    LocalDate jueves = lunes.plusDays(3);
    LocalDate viernes = lunes.plusDays(4);
    LocalDate domingo = lunes.plusDays(6);
    short sede = sedeNueva(admin, "SEDE DESCANSERO IT", 1, 0);
    // Uno que descansa los domingos y otro que hasta hoy no tenía día de descanso.
    long d = agenteNuevo(admin, "49720001", "Zzdescansero D", null, null, "[7]");
    long e = agenteNuevo(admin, "49720002", "Zzdescansero E", null, null, "[]");
    // Un titular que sobra en su sede: los días sin puesto le quedan sin programar.
    long t = agenteNuevo(admin, "49720003", "Zzdescansero T", sede, "DIURNO", "[7]");
    long u = agenteNuevo(admin, "49720004", "Zzdescansero U", null, null, "[7]");
    String unDia = "/api/v1/programacion/dia";
    String editar = "/api/v1/personal/agentes/" + d;
    String revisar = editar + "/semana/revisar";
    try {
      // La semana armada: el domingo descansa, el martes cubre un puesto y el jueves tiene permiso.
      bien(enviar(admin, unDia, dia(d, domingo, "DESCANSO", null, null, null)));
      bien(enviar(admin, unDia, dia(d, martes, "DIURNO", sede, null, null)));
      bien(enviar(admin, unDia, dia(d, jueves, "PERMISO", null, null, null)));
      List<LocalDate> armadas = semanasArmadas();
      assertThat(armadas).contains(lunes);

      // ---------- Del domingo al lunes: los dos días a la vez ----------
      String descansaLunes = ficha(d, "Zzdescansero D", null, null, "[1]");
      Respuesta r = enviar(admin, revisar, descansaLunes);
      bien(r);
      List<String> esperados = new ArrayList<>();
      LocalDate hoy = LocalDate.now(LIMA);
      for (LocalDate l : armadas) {
        // El de esta semana ya pasó o es hoy.
        if (l.isAfter(hoy)) {
          esperados.add(l.toString());
        }
        if (l.equals(lunes)) {
          esperados.add(domingo.toString());
        }
      }
      List<String> cambian = r.json("$.cambian[*].fecha");
      assertThat(cambian.stream().filter(f -> !f.equals(hoy.toString())).toList())
          .as("solo en las semanas armadas: %s", armadas)
          .containsExactlyElementsOf(esperados);
      int n = cambian.indexOf(lunes.toString());
      assertThat(r.<String>json("$.cambian[" + n + "].hoy")).isEqualTo("Sin programar");
      assertThat(r.<String>json("$.cambian[" + n + "].quedara")).isEqualTo("Descanso");
      int m = cambian.indexOf(domingo.toString());
      assertThat(r.<String>json("$.cambian[" + m + "].hoy")).isEqualTo("Descanso");
      assertThat(r.<String>json("$.cambian[" + m + "].quedara")).contains("Sin programar");
      bien(enviar(admin, editar + "?semana=" + r.<String>json("$.huella"), descansaLunes));
      assertThat(turnoDe(d, lunes)).isEqualTo("LIBRE/DESCANSO");
      assertThat(turnoDe(d, domingo)).isEqualTo("NADA");
      assertThat(turnoDe(d, martes)).isEqualTo("TITULAR/DIURNO/SEDE DESCANSERO IT");
      assertThat(turnoDe(d, jueves)).isEqualTo("LIBRE/PERMISO");
      assertThat(turnoDe(d, miercoles)).as("sigue disponible").isEqualTo("NADA");

      // ---------- A un día en que ya cubre un puesto o tiene permiso: ese día no se toca
      // ----------
      r = enviar(admin, revisar, ficha(d, "Zzdescansero D", null, null, "[2,4]"));
      bien(r);
      assertThat(r.<List<String>>json("$.cambian[*].fecha"))
          .contains(lunes.toString())
          .doesNotContain(martes.toString(), jueves.toString());
      assertThat(r.<List<String>>json("$.seQuedan[*].fecha")).contains(martes.toString());

      // ---------- Quien no tenía descanso: también se le pone, y sin aceptar no cambia ----------
      String deE = "/api/v1/personal/agentes/" + e;
      String descansaViernes = ficha(e, "Zzdescansero E", null, null, "[5]");
      r = enviar(admin, deE + "/semana/revisar", descansaViernes);
      bien(r);
      assertThat(r.<List<String>>json("$.cambian[*].fecha")).contains(viernes.toString());
      r = enviar(admin, deE, descansaViernes);
      bien(r);
      assertThat(r.<String>json("$.mensaje")).contains("de su programación", "como estaba");
      assertThat(turnoDe(e, viernes)).isEqualTo("NADA");

      // ---------- El titular que pasa a descansero y cambia su descanso, todo junto ----------
      bien(enviar(admin, unDia, dia(t, domingo, "DESCANSO", null, null, null)));
      r =
          enviar(
              admin,
              "/api/v1/personal/agentes/" + t + "/semana/revisar",
              ficha(t, "Zzdescansero T", null, null, "[3]"));
      bien(r);
      assertThat(r.<List<String>>json("$.cambian[*].fecha"))
          .contains(miercoles.toString(), domingo.toString());

      // ---------- La última semana que se puede armar cambia completa, hasta el domingo ----------
      LocalDate ultimoLunes =
          hoy.plusDays(62).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
      LocalDate ultimoDomingo = ultimoLunes.plusDays(6);
      jdbc.sql(
              "INSERT INTO dia_libre (agente_id, fecha, tipo, creado_por) SELECT :a, :f,"
                  + " 'DESCANSO', min(id) FROM usuario")
          .param("a", u)
          .param("f", ultimoDomingo)
          .update();
      String deU = "/api/v1/personal/agentes/" + u;
      descansaLunes = ficha(u, "Zzdescansero U", null, null, "[1]");
      r = enviar(admin, deU + "/semana/revisar", descansaLunes);
      bien(r);
      assertThat(r.<List<String>>json("$.cambian[*].fecha"))
          .contains(ultimoLunes.toString(), ultimoDomingo.toString());
      bien(enviar(admin, deU + "?semana=" + r.<String>json("$.huella"), descansaLunes));
      assertThat(turnoDe(u, ultimoLunes)).isEqualTo("LIBRE/DESCANSO");
      assertThat(turnoDe(u, ultimoDomingo)).isEqualTo("NADA");
    } finally {
      limpiar(admin, List.of(d, e, t, u), List.of(sede));
    }
  }

  long supervisorNuevo(Cookie admin, String dni, String apellidos, String turno, String descansos)
      throws Exception {
    Respuesta r =
        enviar(
            admin,
            "/api/v1/personal/supervisores",
            "{\"dni\":\""
                + dni
                + "\",\"nombres\":\"De Prueba\",\"apellidos\":\""
                + apellidos
                + "\",\"celular\":\"\",\"turno\":\""
                + turno
                + "\",\"zonas\":[\"NORTE\",\"ESTE\"],\"descansos\":"
                + descansos
                + "}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    return jdbc.sql("SELECT id FROM supervisor WHERE dni = :d AND activo")
        .param("d", dni)
        .query(Long.class)
        .single();
  }

  static String supDia(long supervisor, LocalDate fecha, boolean trabaja) {
    return "{\"supervisorId\":"
        + supervisor
        + ",\"fecha\":\""
        + fecha
        + "\",\"trabaja\":"
        + trabaja
        + "}";
  }

  @Test
  @DisplayName(
      "Semana de los supervisores: trabaja o descansa por día, sin pasar de los requeridos; el tablero cuenta a los que trabajan")
  void semanaDeSupervisores() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie operador = sesion("OPERADOR", null);
    LocalDate lunes =
        LocalDate.now(LIMA).with(TemporalAdjusters.next(DayOfWeek.MONDAY)).plusWeeks(5);
    LocalDate domingo = lunes.plusDays(6);
    long s1 = supervisorNuevo(admin, "49200001", "Zzsup A", "DIURNO", "[7]");
    long s2 = supervisorNuevo(admin, "49200002", "Zzsup B", "DIURNO", "[]");
    long s3 = supervisorNuevo(admin, "49200003", "Zzsup C", "DIURNO", "[]");
    String ruta = "/api/v1/programacion/supervisores";
    try {
      // Solo quien programa la ve y la cambia.
      assertThat(leer(operador, ruta).estado()).isEqualTo(403);
      assertThat(enviar(operador, ruta + "/dia", supDia(s1, lunes, false)).estado()).isEqualTo(403);
      assertThat(enviar(operador, ruta + "/requeridos", "{\"dia\":5,\"noche\":5}").estado())
          .isEqualTo(403);

      Respuesta semana = leer(admin, ruta + "?desde=" + domingo);
      assertThat(semana.estado()).isEqualTo(200);
      assertThat(semana.<String>json("$.lunes")).isEqualTo(lunes.toString());
      assertThat(semana.<Integer>json("$.requeridosDia")).isEqualTo(2);
      assertThat(semana.<Integer>json("$.requeridosNoche")).isEqualTo(1);
      // Sin nada anotado vale el descanso habitual: A descansa el domingo.
      List<Boolean> domingoDeA = semana.json("$.filas[?(@.id == " + s1 + ")].dias[6].trabaja");
      List<Boolean> lunesDeA = semana.json("$.filas[?(@.id == " + s1 + ")].dias[0].trabaja");
      assertThat(domingoDeA).containsExactly(false);
      assertThat(lunesDeA).containsExactly(true);
      assertThat(semana.cuerpo()).doesNotContain("49200001", "\"dni\"");

      // A descansa el lunes; repetirlo no cambia nada.
      Respuesta r = enviar(admin, ruta + "/dia", supDia(s1, lunes, false));
      assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
      assertThat(enviar(admin, ruta + "/dia", supDia(s1, lunes, false)).estado()).isEqualTo(400);
      // Tope (D60): se requieren 2 de día y B y C ya trabajan: A no puede volver.
      r = enviar(admin, ruta + "/dia", supDia(s1, lunes, true));
      assertThat(r.estado()).isEqualTo(409);
      assertThat(r.<String>json("$.mensaje")).contains("2 supervisores");
      // Si B descansa, A sí puede trabajar.
      assertThat(enviar(admin, ruta + "/dia", supDia(s2, lunes, false)).estado()).isEqualTo(200);
      r = enviar(admin, ruta + "/dia", supDia(s1, lunes, true));
      assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
      semana = leer(admin, ruta + "?desde=" + lunes);
      List<Boolean> cambiado = semana.json("$.filas[?(@.id == " + s2 + ")].dias[0].cambiado");
      assertThat(cambiado).containsExactly(true);
      // El tablero de ese día cuenta a los que trabajan: A y C.
      Respuesta tablero = leer(operador, "/api/v1/tablero?fecha=" + lunes + "&turno=DIURNO");
      List<String> enServicio = tablero.json("$.servicios.supervisores");
      assertThat(enServicio).contains("Zzsup A, De Prueba", "Zzsup C, De Prueba");
      assertThat(enServicio).doesNotContain("Zzsup B, De Prueba");
      assertThat(tablero.<Integer>json("$.servicios.supervisoresRequeridos")).isEqualTo(2);

      // Datos inválidos.
      assertThat(enviar(admin, ruta + "/dia", supDia(999999999L, lunes, false)).estado())
          .isEqualTo(404);
      assertThat(
              enviar(admin, ruta + "/dia", supDia(s1, LocalDate.now(LIMA).minusDays(1), false))
                  .estado())
          .isEqualTo(400);

      // Supervisores requeridos: de 0 a 20, y queda en la bitácora.
      assertThat(enviar(admin, ruta + "/requeridos", "{\"dia\":21,\"noche\":1}").estado())
          .isEqualTo(400);
      assertThat(enviar(admin, ruta + "/requeridos", "{\"dia\":2,\"noche\":1}").estado())
          .as("sin cambios")
          .isEqualTo(400);
      r = enviar(admin, ruta + "/requeridos", "{\"dia\":3,\"noche\":1}");
      assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
      // Con 3 requeridos, B ya puede volver a trabajar el lunes.
      assertThat(enviar(admin, ruta + "/dia", supDia(s2, lunes, true)).estado()).isEqualTo(200);
      assertThat(
              jdbc.sql(
                      "SELECT count(*) FROM bitacora WHERE accion IN ('SUPERVISOR_DIA_CAMBIADO',"
                          + "'SUPERVISORES_REQUERIDOS_CAMBIADOS') AND (detalle->>'supervisor'"
                          + " LIKE 'Zzsup %' OR detalle->>'de_dia' = '2 → 3')")
                  .query(Long.class)
                  .single())
          .isEqualTo(5L);
    } finally {
      enviar(admin, ruta + "/requeridos", "{\"dia\":2,\"noche\":1}");
      for (long id : List.of(s1, s2, s3)) {
        enviar(
            admin,
            "/api/v1/personal/supervisores/" + id + "/baja",
            "{\"motivo\":\"Fin de la prueba automática\"}");
      }
    }
  }
}
