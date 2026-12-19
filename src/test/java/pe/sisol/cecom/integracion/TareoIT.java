package pe.sisol.cecom.integracion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.sql.Types;
import java.util.List;
import java.util.Locale;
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

/**
 * Fase F1.6 (primera parte): tareo de asistencia con el sistema completo y un PostgreSQL REAL. Arma
 * un mes pasado (marzo de 2025) con dos agentes propios en la sede S19 y comprueba cada día.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class TareoIT extends ConBaseDeDatos {

  static final String CLAVE = "Clave-De-Prueba-88";
  static final AtomicInteger SERIE = new AtomicInteger(300);

  @Autowired MockMvc mvc;
  @Autowired JdbcClient jdbc;
  @Autowired PasswordEncoder codificador;

  String ultimoUsuario;

  Cookie sesion(String rol, String zona) throws Exception {
    String usuario = rol.toLowerCase(Locale.ROOT) + ".t" + SERIE.incrementAndGet();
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
    String ip = "10.6." + (SERIE.incrementAndGet() % 250) + "." + (SERIE.incrementAndGet() % 250);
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

  String correccion(long agente, String fecha, String estado, String extra, String motivo) {
    return "{\"agenteId\":"
        + agente
        + ",\"fecha\":\""
        + fecha
        + "\",\"estado\":\""
        + estado
        + "\""
        + extra
        + ",\"motivo\":\""
        + motivo
        + "\"}";
  }

  Respuesta leer(Cookie c, String ruta) throws Exception {
    MvcResult r = mvc.perform(get(ruta).cookie(c)).andReturn();
    return new Respuesta(
        r.getResponse().getStatus(), r.getResponse().getContentAsString(StandardCharsets.UTF_8));
  }

  long agente(String dni, String apellidos, String turno) {
    return jdbc.sql(
            "INSERT INTO agente (dni, nombres, apellidos, zona_id, tipo, sede_id, turno) SELECT :d,"
                + " 'De Prueba', :a, s.zona_id, 'TITULAR', s.id, :t FROM sede s"
                + " WHERE s.codigo = 'S19' RETURNING id")
        .param("d", dni)
        .param("a", apellidos)
        .param("t", turno)
        .query(Long.class)
        .single();
  }

  /** Programa un turno pasado en S19 y, si se indica la hora, valida su relevo a esa hora. */
  void turno(long agente, String fecha, String turno, String validadoEn, long admin) {
    boolean diurno = "DIURNO".equals(turno);
    long asignacion =
        jdbc.sql(
                "INSERT INTO asignacion (agente_id, tipo, sede_id, zona_id, fecha_operativa, turno,"
                    + " inicio, fin, creado_por) SELECT :a, 'TITULAR', s.id, s.zona_id,"
                    + " CAST(:f AS date), :t, CAST(:ini AS timestamptz),"
                    + " CAST(:ini AS timestamptz) + interval '12 hours', :u FROM sede s"
                    + " WHERE s.codigo = 'S19' RETURNING id")
            .param("a", agente)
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
          .param("id", asignacion)
          .update();
    }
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

  @Test
  @DisplayName(
      "Tareo del mes: ingreso y salida de cada día trabajado, faltas, días libres, feriado trabajado y totales; cada rol ve lo que le toca")
  void tareoDelMes() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    long adminId =
        jdbc.sql("SELECT id FROM usuario WHERE usuario = :u")
            .param("u", ultimoUsuario)
            .query(Long.class)
            .single();
    String zonaS19 =
        jdbc.sql(
                "SELECT z.codigo FROM sede s JOIN zona z ON z.id = s.zona_id WHERE s.codigo = 'S19'")
            .query(String.class)
            .single();
    String otraZona = "NORTE".equals(zonaS19) ? "SUR" : "NORTE";
    short s19 = jdbc.sql("SELECT id FROM sede WHERE codigo = 'S19'").query(Short.class).single();
    long a = agente("49500001", "Zztareo A", "DIURNO");
    long n = agente("49500002", "Zztareo N", "NOCTURNO");
    jdbc.sql("INSERT INTO feriado (fecha, nombre) VALUES (DATE '2025-03-10', 'Feriado de prueba')")
        .update();
    try {
      // A: trabaja el 3 (lo releva N a las 19:04), falta el 4, días libres del 5 al 8 y trabaja
      // el feriado del 10 sin que nadie lo releve.
      turno(a, "2025-03-03", "DIURNO", "2025-03-03 07:02:00-05", adminId);
      turno(n, "2025-03-03", "NOCTURNO", "2025-03-03 19:04:00-05", adminId);
      turno(a, "2025-03-04", "DIURNO", null, adminId);
      libre(a, "2025-03-05", "DESCANSO", adminId);
      libre(a, "2025-03-06", "PERMISO", adminId);
      libre(a, "2025-03-07", "DESCANSO_MEDICO", adminId);
      libre(a, "2025-03-08", "VACACIONES", adminId);
      turno(a, "2025-03-10", "DIURNO", "2025-03-10 07:00:00-05", adminId);
      libre(n, "2025-03-10", "FERIADO", adminId);

      Respuesta t = leer(admin, "/api/v1/tareo?mes=2025-03&sede=" + s19);
      assertThat(t.estado()).as(t.cuerpo()).isEqualTo(200);
      assertThat(t.<Boolean>json("$.detalleCompleto")).isTrue();
      List<Integer> dias = t.json("$.dias[*].numero");
      assertThat(dias).hasSize(31);
      String feriado = t.json("$.dias[9].feriado");
      String filaA = "$.filas[?(@.id == " + a + ")]";
      String filaN = "$.filas[?(@.id == " + n + ")]";
      // Día 3: ingreso 07:02 y salida cuando llegó su relevo (19:04).
      List<String> estado3 = t.json(filaA + ".dias[2].estado");
      List<String> ingreso3 = t.json(filaA + ".dias[2].ingreso");
      List<String> salida3 = t.json(filaA + ".dias[2].salida");
      List<Boolean> estimada3 = t.json(filaA + ".dias[2].salidaEstimada");
      assertThat(estado3).containsExactly("TRABAJADO");
      assertThat(ingreso3).containsExactly("07:02");
      assertThat(salida3).containsExactly("19:04");
      assertThat(estimada3).containsExactly(false);
      // Día 4: tenía turno y no llegó.
      List<String> estado4 = t.json(filaA + ".dias[3].estado");
      assertThat(estado4).containsExactly("FALTA");
      // Días libres, con su tipo exacto para quien corrige el tareo.
      List<String> libres = t.json(filaA + ".dias[4,5,6,7].estado");
      assertThat(libres).containsExactly("DESCANSO", "PERMISO", "DESCANSO_MEDICO", "VACACIONES");
      // Día 10: feriado trabajado; nadie lo relevó: la salida es el fin del turno, estimada.
      List<Boolean> feriado10 = t.json(filaA + ".dias[9].feriado");
      List<String> salida10 = t.json(filaA + ".dias[9].salida");
      List<Boolean> estimada10 = t.json(filaA + ".dias[9].salidaEstimada");
      assertThat(feriado10).containsExactly(true);
      assertThat(salida10).containsExactly("19:00");
      assertThat(estimada10).containsExactly(true);
      // Totales de A.
      List<java.util.Map<String, Object>> totales = t.json(filaA + ".totales");
      assertThat(totales).hasSize(1);
      assertThat(totales.get(0))
          .containsEntry("trabajados", 2)
          .containsEntry("faltas", 1)
          .containsEntry("descansos", 1)
          .containsEntry("permisos", 1)
          .containsEntry("descansosMedicos", 1)
          .containsEntry("vacaciones", 1)
          .containsEntry("feriadosLibres", 0)
          .containsEntry("feriadosTrabajados", 1)
          .containsEntry("doblesTurnos", 0)
          .containsEntry("totalDias", 2);
      // N: trabajó la noche del 3 (salida al fin de su turno: A faltó el 4) y tuvo feriado libre.
      List<String> salidaN = t.json(filaN + ".dias[2].salida");
      List<String> feriadoN = t.json(filaN + ".dias[9].estado");
      assertThat(salidaN).containsExactly("07:00");
      assertThat(feriadoN).containsExactly("FERIADO_LIBRE");
      // El tareo no lleva DNI ni celular.
      assertThat(t.cuerpo()).doesNotContain("49500001", "\"dni\"", "\"celular\"");
      assertThat(feriado).isEqualTo("Feriado de prueba");

      // El operador lo ve completo, pero sin distinguir permiso de descanso médico.
      Respuesta op = leer(sesion("OPERADOR", null), "/api/v1/tareo?mes=2025-03&sede=" + s19);
      assertThat(op.estado()).isEqualTo(200);
      assertThat(op.<Boolean>json("$.detalleCompleto")).isFalse();
      List<String> unidos = op.json(filaA + ".dias[5,6].estado");
      assertThat(unidos).containsExactly("PERMISO_O_MEDICO", "PERMISO_O_MEDICO");
      List<Integer> juntos = op.json(filaA + ".totales.permisosYMedicos");
      assertThat(juntos).containsExactly(2);
      assertThat(op.cuerpo()).doesNotContain("DESCANSO_MEDICO");

      // El supervisor ve el tareo de TODAS las sedes (D128), sin el tipo exacto de día libre.
      Respuesta ajena = leer(sesion("SUPERVISOR", otraZona), "/api/v1/tareo?mes=2025-03");
      List<Integer> todos = ajena.json("$.filas[*].id");
      assertThat(todos).contains((int) a, (int) n);
      assertThat(ajena.<Boolean>json("$.puedoCorregir")).isFalse();
      assertThat(ajena.cuerpo()).doesNotContain("DESCANSO_MEDICO", "49500001");

      // Una persona registrada dos veces (mismo nombre) sale marcada en las dos filas (D129).
      assertThat(t.<List<String>>json(filaA + ".repetido")).containsExactly((String) null);
      long doble = agente("49500003", "Zztareo A", "NOCTURNO");
      Respuesta conDoble = leer(admin, "/api/v1/tareo?mes=2025-03&sede=" + s19);
      assertThat(conDoble.<List<String>>json(filaA + ".repetido")).containsExactly("NOMBRE");
      assertThat(conDoble.<List<String>>json("$.filas[?(@.id == " + doble + ")].repetido"))
          .containsExactly("NOMBRE");
      assertThat(conDoble.<List<String>>json(filaN + ".repetido")).containsExactly((String) null);

      // Filtros y datos inválidos.
      List<Integer> descanseros =
          leer(admin, "/api/v1/tareo?mes=2025-03&sede=DESC").json("$.filas[*].id");
      assertThat(descanseros).doesNotContain((int) a);
      assertThat(leer(admin, "/api/v1/tareo?mes=marzo").estado()).isEqualTo(400);
      assertThat(leer(admin, "/api/v1/tareo?mes=2019-01").estado()).isEqualTo(400);
      assertThat(leer(admin, "/api/v1/tareo?mes=2025-03&sede=xyz").estado()).isEqualTo(400);
      assertThat(leer(admin, "/api/v1/tareo").estado()).as("mes actual").isEqualTo(200);
      // El televisor no lo ve; sin sesión, tampoco.
      assertThat(leer(sesion("PANTALLA", null), "/api/v1/tareo").estado()).isEqualTo(403);
      assertThat(mvc.perform(get("/api/v1/tareo")).andReturn().getResponse().getStatus())
          .isEqualTo(401);

      // ---- Correcciones (D123): solo el administrador, con motivo, sin tocar las horas.
      String rutaC = "/api/v1/tareo/correcciones";
      String motivo = "Sí trabajó: firmó el cuaderno de la sede";
      String enS19 = ",\"sedeId\":" + s19 + ",\"turno\":\"DIURNO\"";
      String falta4 = correccion(a, "2025-03-04", "TRABAJADO", enS19, motivo);
      Cookie operador = sesion("OPERADOR", null);
      assertThat(enviar(operador, rutaC, falta4).estado()).isEqualTo(403);
      assertThat(enviar(sesion("SUPERVISOR", zonaS19), rutaC, falta4).estado()).isEqualTo(403);
      assertThat(leer(operador, rutaC + "?agenteId=" + a + "&fecha=2025-03-04").estado())
          .isEqualTo(403);
      assertThat(
              enviar(admin, rutaC, correccion(a, "2025-03-04", "TRABAJADO", enS19, "corto"))
                  .estado())
          .isEqualTo(400);
      assertThat(
              enviar(admin, rutaC, correccion(a, "2025-03-04", "TRABAJADO", "", motivo)).estado())
          .as("trabajó sin sede")
          .isEqualTo(400);
      assertThat(enviar(admin, rutaC, correccion(a, "2025-03-04", "FALTA", "", motivo)).estado())
          .as("ya figura como falta")
          .isEqualTo(400);
      assertThat(
              enviar(admin, rutaC, correccion(a, "2025-03-04", "FERIADO_LIBRE", "", motivo))
                  .estado())
          .as("no es feriado")
          .isEqualTo(400);
      assertThat(enviar(admin, rutaC, correccion(a, "2025-03-04", "ORIGINAL", "", motivo)).estado())
          .as("nada que quitar")
          .isEqualTo(400);
      String manana = java.time.LocalDate.now(java.time.ZoneId.of("America/Lima")).toString();
      assertThat(enviar(admin, rutaC, correccion(a, manana, "FALTA", "", motivo)).estado())
          .as("el día de hoy aún no termina")
          .isEqualTo(409);
      // La falta del 4 pasa a trabajado (sin horas); el día 3 trabajado pasa a descanso médico.
      Respuesta c1 = enviar(admin, rutaC, falta4);
      assertThat(c1.estado()).as(c1.cuerpo()).isEqualTo(200);
      Respuesta c2 =
          enviar(admin, rutaC, correccion(a, "2025-03-03", "DESCANSO_MEDICO", "", motivo));
      assertThat(c2.estado()).as(c2.cuerpo()).isEqualTo(200);
      t = leer(admin, "/api/v1/tareo?mes=2025-03&sede=" + s19);
      assertThat(t.<List<String>>json(filaA + ".dias[3].estado")).containsExactly("TRABAJADO");
      assertThat(t.<List<Boolean>>json(filaA + ".dias[3].corregido")).containsExactly(true);
      assertThat(t.<List<String>>json(filaA + ".dias[3].ingreso")).containsExactly((String) null);
      assertThat(t.<List<String>>json(filaA + ".dias[3].sede"))
          .containsExactly("S. F. Amancaes Amb.");
      assertThat(t.<List<String>>json(filaA + ".dias[3].correccion").get(0))
          .contains("Antes: Falta", motivo);
      assertThat(t.<List<String>>json(filaA + ".dias[2].estado"))
          .containsExactly("DESCANSO_MEDICO");
      assertThat(t.<List<Integer>>json(filaA + ".totales.faltas")).containsExactly(0);
      assertThat(t.<List<Integer>>json(filaA + ".totales.descansosMedicos")).containsExactly(2);
      // Quien no corrige ve la marca, pero no el motivo ni el tipo exacto.
      op = leer(operador, "/api/v1/tareo?mes=2025-03&sede=" + s19);
      assertThat(op.<List<String>>json(filaA + ".dias[2].estado"))
          .containsExactly("PERMISO_O_MEDICO");
      assertThat(op.<List<Boolean>>json(filaA + ".dias[2].corregido")).containsExactly(true);
      assertThat(op.cuerpo()).doesNotContain(motivo, "DESCANSO_MEDICO");
      // Historial y bitácora (sin el motivo ni el tipo exacto del día libre).
      Respuesta h = leer(admin, rutaC + "?agenteId=" + a + "&fecha=2025-03-03");
      assertThat(h.<List<String>>json("$[*].estado")).containsExactly("Descanso médico");
      assertThat(
              jdbc.sql(
                      "SELECT string_agg(detalle::text, ' | ') FROM bitacora"
                          + " WHERE accion = 'TAREO_CORREGIDO'")
                  .query(String.class)
                  .single())
          .contains("Permiso o descanso médico", "Zztareo A")
          .doesNotContain(motivo, "Descanso médico\"");
      // Quitar la corrección del día 3: vuelve a lo que calcula el sistema, con sus horas.
      Respuesta c3 = enviar(admin, rutaC, correccion(a, "2025-03-03", "ORIGINAL", "", motivo));
      assertThat(c3.estado()).as(c3.cuerpo()).isEqualTo(200);
      t = leer(admin, "/api/v1/tareo?mes=2025-03&sede=" + s19);
      assertThat(t.<List<String>>json(filaA + ".dias[2].estado")).containsExactly("TRABAJADO");
      assertThat(t.<List<String>>json(filaA + ".dias[2].ingreso")).containsExactly("07:02");
      assertThat(t.<List<Boolean>>json(filaA + ".dias[2].corregido")).containsExactly(false);
      h = leer(admin, rutaC + "?agenteId=" + a + "&fecha=2025-03-03");
      assertThat(h.<List<String>>json("$[*].estado")).hasSize(2);

      // ---- Excel del mes (D56): todo el personal con DNI; solo el administrador.
      assertThat(leer(operador, "/api/v1/tareo/excel?mes=2025-03").estado()).isEqualTo(403);
      assertThat(leer(sesion("SUPERVISOR", otraZona), "/api/v1/tareo/excel?mes=2025-03").estado())
          .isEqualTo(403);
      // Se cuenta lo que esta descarga agrega a la bitácora: «Descargar todo el sistema» (otra
      // prueba, que puede correr antes) también deja una línea por cada mes de tareo.
      int descargasAntes =
          jdbc.sql("SELECT count(*) FROM bitacora WHERE accion = 'TAREO_EXPORTADO'")
              .query(Integer.class)
              .single();
      MvcResult x = mvc.perform(get("/api/v1/tareo/excel?mes=2025-03").cookie(admin)).andReturn();
      assertThat(x.getResponse().getStatus()).isEqualTo(200);
      assertThat(x.getResponse().getContentType()).contains("spreadsheetml.sheet");
      assertThat(x.getResponse().getHeader("Content-Disposition"))
          .isEqualTo("attachment; filename=\"tareo-2025-03.xlsx\"");
      java.util.Map<String, String> partes = new java.util.HashMap<>();
      try (java.util.zip.ZipInputStream zip =
          new java.util.zip.ZipInputStream(
              new java.io.ByteArrayInputStream(x.getResponse().getContentAsByteArray()))) {
        for (java.util.zip.ZipEntry e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) {
          partes.put(e.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
        }
      }
      assertThat(partes.get("xl/workbook.xml"))
          .contains("Tareo 2025-03", "Detalle", "Dobles turnos", "Cambios de sede", "Leyenda")
          .contains("Correcciones", "Coberturas");
      assertThat(partes.get("xl/worksheets/sheet1.xml"))
          .contains("REPETIDO: mismo nombre que otra fila", "49500003");
      // Hoja de correcciones: el historial completo (las tres del mes), con su motivo.
      assertThat(partes.get("xl/worksheets/sheet5.xml"))
          .contains("Lo que calcula el sistema", "Descanso médico", motivo);
      // Hoja del tareo: el agente con su DNI, el feriado y el día corregido con asterisco.
      assertThat(partes.get("xl/worksheets/sheet1.xml"))
          .contains("Zztareo A, De Prueba", "49500001", "49500002", "(fer.)", ">T *<", ">FL<");
      // Detalle: con las horas reales y el texto de la corrección.
      assertThat(partes.get("xl/worksheets/sheet2.xml")).contains("07:02", "19:04", motivo);
      assertThat(
              jdbc.sql("SELECT count(*) FROM bitacora WHERE accion = 'TAREO_EXPORTADO'")
                  .query(Integer.class)
                  .single())
          .isEqualTo(descargasAntes + 1);
    } finally {
      // Los agentes de prueba quedan de baja para no entrar en la programación de otras pruebas.
      jdbc.sql(
              "UPDATE agente SET activo = false, baja_por = :u, baja_motivo ="
                  + " 'Fin de la prueba automática' WHERE (id IN (:a, :n)"
                  + " OR dni = '49500003') AND activo")
          .param("u", adminId)
          .param("a", a)
          .param("n", n)
          .update();
    }
  }

  @Test
  @DisplayName(
      "Hallazgo 181: quien ya está de baja aparece en el tareo del mes en que solo tuvo días"
          + " libres (por ejemplo, vacaciones)")
  void deBajaConSoloDiasLibres() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    long adminId =
        jdbc.sql("SELECT id FROM usuario WHERE usuario = :u")
            .param("u", ultimoUsuario)
            .query(Long.class)
            .single();
    short s19 = jdbc.sql("SELECT id FROM sede WHERE codigo = 'S19'").query(Short.class).single();
    long v = agente("49500011", "Zztareo Vacaciones", "DIURNO");
    try {
      libre(v, "2025-05-12", "VACACIONES", adminId);
      jdbc.sql(
              "UPDATE agente SET activo = false, baja_por = :u, baja_motivo ="
                  + " 'Prueba del hallazgo 181' WHERE id = :a")
          .param("u", adminId)
          .param("a", v)
          .update();
      Respuesta t = leer(admin, "/api/v1/tareo?mes=2025-05&sede=" + s19);
      assertThat(t.estado()).as(t.cuerpo()).isEqualTo(200);
      List<String> estado = t.json("$.filas[?(@.id == " + v + ")].dias[11].estado");
      assertThat(estado).containsExactly("VACACIONES");
    } finally {
      jdbc.sql(
              "UPDATE agente SET activo = false, baja_por = :u, baja_motivo ="
                  + " 'Fin de la prueba automática' WHERE id = :a AND activo")
          .param("u", adminId)
          .param("a", v)
          .update();
    }
  }

  @Test
  @DisplayName(
      "D265: si salen dos y llegan dos, la salida de quien se fue es la llegada de quien lo relevó;"
          + " la del otro, la primera que nadie usó")
  void salidaConQuienLoRelevo() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    long adminId =
        jdbc.sql("SELECT id FROM usuario WHERE usuario = :u")
            .param("u", ultimoUsuario)
            .query(Long.class)
            .single();
    short s19 = jdbc.sql("SELECT id FROM sede WHERE codigo = 'S19'").query(Short.class).single();
    long a = agente("49500021", "Zzsale A", "DIURNO");
    long b = agente("49500022", "Zzsale B", "DIURNO");
    long x = agente("49500023", "Zzentra X", "NOCTURNO");
    long y = agente("49500024", "Zzentra Y", "NOCTURNO");
    try {
      turno(a, "2025-06-05", "DIURNO", "2025-06-05 06:58:00-05", adminId);
      turno(b, "2025-06-05", "DIURNO", "2025-06-05 06:59:00-05", adminId);
      turno(x, "2025-06-05", "NOCTURNO", "2025-06-05 18:05:00-05", adminId);
      turno(y, "2025-06-05", "NOCTURNO", "2025-06-05 18:40:00-05", adminId);
      // A se fue a las 18:20 con la llegada de X: lo anota el sistema.
      jdbc.sql(
              "INSERT INTO salida_por_relevo (saliente_id, entrante_id, agente_id, sede_id,"
                  + " fecha_operativa, turno, relevo_llego_en, salida_en) SELECT s.id, e.id, :a,"
                  + " s.sede_id, s.fecha_operativa, s.turno, e.validado_en, e.validado_en"
                  + " + interval '15 minutes' FROM relevo s, relevo e"
                  + " WHERE s.asignacion_id = (SELECT id FROM asignacion WHERE agente_id = :a)"
                  + " AND e.asignacion_id = (SELECT id FROM asignacion WHERE agente_id = :x)")
          .param("a", a)
          .param("x", x)
          .update();

      Respuesta t = leer(admin, "/api/v1/tareo?mes=2025-06&sede=" + s19);
      assertThat(t.estado()).as(t.cuerpo()).isEqualTo(200);
      List<String> salidaA = t.json("$.filas[?(@.id == " + a + ")].dias[4].salida");
      List<String> salidaB = t.json("$.filas[?(@.id == " + b + ")].dias[4].salida");
      assertThat(salidaA).containsExactly("18:05");
      assertThat(salidaB).containsExactly("18:40");
      // Llegar una hora antes no es una tardanza ni cambia el día trabajado.
      List<String> estadoX = t.json("$.filas[?(@.id == " + x + ")].dias[4].estado");
      List<String> ingresoX = t.json("$.filas[?(@.id == " + x + ")].dias[4].ingreso");
      assertThat(estadoX).containsExactly("TRABAJADO");
      assertThat(ingresoX).containsExactly("18:05");
    } finally {
      jdbc.sql(
              "UPDATE agente SET activo = false, baja_por = :u, baja_motivo ="
                  + " 'Fin de la prueba automática' WHERE id IN (:a, :b, :x, :y) AND activo")
          .param("u", adminId)
          .param("a", a)
          .param("b", b)
          .param("x", x)
          .param("y", y)
          .update();
    }
  }
}
