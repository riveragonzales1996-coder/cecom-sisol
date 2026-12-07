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
 * Fase F1.5 (primera parte): personal, agentes por sede, supervisores y feriados con el sistema
 * completo y un PostgreSQL REAL. Usa DNI ficticios propios (47…) y la sede S20, y la deja como
 * estaba al terminar.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PersonalIT extends ConBaseDeDatos {

  static final String CLAVE = "Clave-De-Prueba-88";
  static final AtomicInteger SERIE = new AtomicInteger(700);

  @Autowired MockMvc mvc;
  @Autowired JdbcClient jdbc;
  @Autowired PasswordEncoder codificador;

  Cookie sesion(String rol, String zona) throws Exception {
    String usuario = rol.toLowerCase(Locale.ROOT) + ".p" + SERIE.incrementAndGet();
    jdbc.sql(
            "INSERT INTO usuario (usuario, nombre, rol_id, zona_id, hash_clave, debe_cambiar_clave)"
                + " VALUES (:u, 'Persona de Prueba', (SELECT id FROM rol WHERE codigo = :r),"
                + " (SELECT id FROM zona WHERE codigo = :z), :h, false)")
        .param("u", usuario)
        .param("r", rol)
        .param("z", zona, Types.VARCHAR)
        .param("h", codificador.encode(CLAVE))
        .update();
    String ip = "10.9." + (SERIE.incrementAndGet() % 250) + "." + (SERIE.incrementAndGet() % 250);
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
    var pedido = post(ruta).cookie(c).with(csrf());
    if (json != null) {
      pedido = pedido.contentType(MediaType.APPLICATION_JSON).content(json);
    }
    MvcResult r = mvc.perform(pedido).andReturn();
    return new Respuesta(
        r.getResponse().getStatus(), r.getResponse().getContentAsString(StandardCharsets.UTF_8));
  }

  Respuesta leer(Cookie c, String ruta) throws Exception {
    MvcResult r = mvc.perform(get(ruta).cookie(c)).andReturn();
    return new Respuesta(
        r.getResponse().getStatus(), r.getResponse().getContentAsString(StandardCharsets.UTF_8));
  }

  short sede(String codigo) {
    return jdbc.sql("SELECT id FROM sede WHERE codigo = :c")
        .param("c", codigo)
        .query(Short.class)
        .single();
  }

  long agente(String dni) {
    return jdbc.sql("SELECT id FROM agente WHERE dni = :d")
        .param("d", dni)
        .query(Long.class)
        .single();
  }

  int versionAgente(String dni) {
    return jdbc.sql("SELECT version FROM agente WHERE dni = :d")
        .param("d", dni)
        .query(Integer.class)
        .single();
  }

  String texto(String sql, String parametro) {
    return jdbc.sql(sql).param("p", parametro).query(String.class).single();
  }

  static String titular(String dni, String apellidos, Short sedeId, String turno, Integer version) {
    return "{\"dni\":\""
        + dni
        + "\",\"nombres\":\"Rosa María\",\"apellidos\":\""
        + apellidos
        + "\",\"celular\":\"987 654 321\",\"tipo\":\"TITULAR\",\"sedeId\":"
        + sedeId
        + ",\"turno\":"
        + (turno == null ? "null" : "\"" + turno + "\"")
        + ",\"conArma\":false,\"version\":"
        + version
        + "}";
  }

  static String descansero(String dni, String apellidos, String zona, Integer version) {
    return "{\"dni\":\""
        + dni
        + "\",\"nombres\":\"Luis\",\"apellidos\":\""
        + apellidos
        + "\",\"celular\":\"\",\"tipo\":\"DESCANSERO\",\"zona\":"
        + (zona == null ? "null" : "\"" + zona + "\"")
        + ",\"conArma\":true,\"version\":"
        + version
        + "}";
  }

  static String supervisor(
      String dni, String apellidos, String turno, String zonas, String descansos, Integer version) {
    return "{\"dni\":\""
        + dni
        + "\",\"nombres\":\"Sara\",\"apellidos\":\""
        + apellidos
        + "\",\"celular\":\"912345678\",\"turno\":\""
        + turno
        + "\",\"zonas\":"
        + zonas
        + ",\"descansos\":"
        + descansos
        + ",\"version\":"
        + version
        + "}";
  }

  @Test
  @DisplayName("Solo el administrador ve y cambia el personal: operador, supervisor y televisor no")
  void soloElAdministrador() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Respuesta panel = leer(admin, "/api/v1/personal");
    assertThat(panel.estado()).isEqualTo(200);
    List<String> sedes = panel.json("$.sedes[*].codigo");
    assertThat(sedes).contains("S01", "S20", "S32");
    List<Integer> dnis = panel.json("$.agentes[*].id");
    assertThat(dnis).hasSizeGreaterThanOrEqualTo(140);
    assertThat(panel.<Integer>json("$.dotacionMax")).isEqualTo(50);

    for (Cookie otro :
        List.of(
            sesion("OPERADOR", null), sesion("SUPERVISOR", "NORTE"), sesion("PANTALLA", null))) {
      assertThat(leer(otro, "/api/v1/personal").estado()).isEqualTo(403);
      assertThat(
              enviar(
                      otro,
                      "/api/v1/personal/agentes",
                      titular("47000099", "Intento Ajeno", sede("S20"), "DIURNO", null))
                  .estado())
          .isEqualTo(403);
      assertThat(
              enviar(
                      otro,
                      "/api/v1/personal/sedes/" + sede("S20") + "/dotacion",
                      "{\"diurno\":9,\"nocturno\":9,\"version\":0}")
                  .estado())
          .isEqualTo(403);
      assertThat(
              enviar(
                      otro,
                      "/api/v1/personal/supervisores",
                      supervisor("47100099", "Intento Ajeno", "DIURNO", "[\"NORTE\"]", "[]", null))
                  .estado())
          .isEqualTo(403);
      assertThat(
              enviar(
                      otro,
                      "/api/v1/personal/feriados",
                      "{\"fecha\":\"2031-01-02\",\"nombre\":\"Intento ajeno\"}")
                  .estado())
          .isEqualTo(403);
    }
    // Sin sesión no se ve nada.
    assertThat(mvc.perform(get("/api/v1/personal")).andReturn().getResponse().getStatus())
        .isEqualTo(401);
    assertThat(
            jdbc.sql("SELECT count(*) FROM agente WHERE dni = '47000099'")
                .query(Long.class)
                .single())
        .isZero();
  }

  @Test
  @DisplayName(
      "Agentes: alta de titular y descansero, datos inválidos, edición con versión, baja con motivo y reactivación")
  void agentes() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    short s20 = sede("S20");
    String ruta = "/api/v1/personal/agentes";

    // Datos inválidos: nada se guarda.
    assertThat(enviar(admin, ruta, titular("4700001", "Dni Corto", s20, "DIURNO", null)).estado())
        .isEqualTo(400);
    assertThat(
            enviar(
                    admin,
                    ruta,
                    titular("47000001", "<script>alert(1)</script>", s20, "DIURNO", null))
                .estado())
        .isEqualTo(400);
    assertThat(enviar(admin, ruta, titular("47000001", "Sin Sede", null, "DIURNO", null)).estado())
        .isEqualTo(400);
    assertThat(enviar(admin, ruta, titular("47000001", "Sin Turno", s20, null, null)).estado())
        .isEqualTo(400);
    assertThat(enviar(admin, ruta, descansero("47000001", "Sin Zona", null, null)).estado())
        .isEqualTo(400);
    assertThat(
            enviar(
                    admin,
                    ruta,
                    titular("47000001", "Celular Malo", s20, "DIURNO", null)
                        .replace("987 654 321", "12345"))
                .estado())
        .isEqualTo(400);

    // Alta de un titular: queda con su sede, su turno y la zona de la sede.
    Respuesta r = enviar(admin, ruta, titular("47000001", "Quispe Rojas", s20, "NOCTURNO", null));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(
            texto(
                "SELECT a.tipo || '/' || a.turno || '/' || a.celular || '/' || (a.zona_id = s.zona_id)"
                    + " || '/' || (a.creado_por IS NOT NULL) FROM agente a JOIN sede s"
                    + " ON s.id = a.sede_id WHERE a.dni = :p",
                "47000001"))
        .isEqualTo("TITULAR/NOCTURNO/987654321/true/true");
    // En la bitácora el DNI no va completo y el celular no aparece.
    String detalle =
        texto(
            "SELECT detalle::text FROM bitacora WHERE accion = 'AGENTE_CREADO'"
                + " AND detalle->>'agente' = :p ORDER BY id DESC LIMIT 1",
            "Quispe Rojas, Rosa María");
    assertThat(detalle).contains("termina en 001").doesNotContain("47000001", "987654321");
    // El mismo DNI no se registra dos veces.
    assertThat(
            enviar(admin, ruta, titular("47000001", "Otro Nombre", s20, "DIURNO", null)).estado())
        .isEqualTo(409);

    // Alta de un descansero: sin sede fija, en la zona elegida.
    r = enviar(admin, ruta, descansero("47000002", "Mamani Flores", "SUR", null));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(
            texto(
                "SELECT a.tipo || '/' || (a.sede_id IS NULL) || '/' || z.codigo || '/' || a.con_arma"
                    + " FROM agente a JOIN zona z ON z.id = a.zona_id WHERE a.dni = :p",
                "47000002"))
        .isEqualTo("DESCANSERO/true/SUR/true");

    // Edición: exige la versión vigente y que algo cambie.
    long id = agente("47000001");
    int v = versionAgente("47000001");
    String editar = ruta + "/" + id;
    assertThat(
            enviar(admin, editar, titular("47000001", "Quispe Rojas", s20, "NOCTURNO", v)).estado())
        .as("sin cambios")
        .isEqualTo(400);
    assertThat(
            enviar(admin, editar, titular("47000001", "Quispe Rojas", s20, "DIURNO", null))
                .estado())
        .as("sin versión")
        .isEqualTo(400);
    r = enviar(admin, editar, titular("47000003", "Quispe Roca", s20, "DIURNO", v));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(
            enviar(admin, editar, titular("47000003", "Quispe Roca", s20, "NOCTURNO", v)).estado())
        .as("versión vieja")
        .isEqualTo(409);
    assertThat(
            enviar(
                    admin,
                    editar,
                    titular("47000002", "Quispe Roca", s20, "DIURNO", versionAgente("47000003")))
                .estado())
        .as("DNI de otro agente")
        .isEqualTo(409);
    // Pasa a descansero: pierde la sede fija.
    r =
        enviar(
            admin,
            editar,
            descansero("47000003", "Quispe Roca", "ESTE", versionAgente("47000003")));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(
            texto(
                "SELECT tipo || '/' || (sede_id IS NULL) || '/' || (turno IS NULL) FROM agente"
                    + " WHERE dni = :p",
                "47000003"))
        .isEqualTo("DESCANSERO/true/true");

    // Baja: con motivo, y nunca con turnos programados.
    String baja = editar + "/baja";
    assertThat(enviar(admin, baja, "{\"motivo\":\"corto\"}").estado()).isEqualTo(400);
    jdbc.sql(
            "INSERT INTO asignacion (agente_id, tipo, zona_id, fecha_operativa, turno, inicio, fin)"
                + " VALUES (:a, 'RETEN', 3, DATE '2031-03-01', 'DIURNO', now(),"
                + " now() + interval '1 day')")
        .param("a", id)
        .update();
    r = enviar(admin, baja, "{\"motivo\":\"Renunció a la empresa\"}");
    assertThat(r.estado()).isEqualTo(409);
    assertThat(r.<String>json("$.mensaje")).contains("turnos programados");
    jdbc.sql("UPDATE asignacion SET estado = 'CANCELADA' WHERE agente_id = :a")
        .param("a", id)
        .update();
    r = enviar(admin, baja, "{\"motivo\":\"Renunció a la empresa\"}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(enviar(admin, baja, "{\"motivo\":\"Renunció a la empresa\"}").estado())
        .isEqualTo(409);
    assertThat(
            texto(
                "SELECT activo || '/' || baja_motivo || '/' || (baja_en IS NOT NULL) FROM agente"
                    + " WHERE dni = :p",
                "47000003"))
        .isEqualTo("false/Renunció a la empresa/true");
    // De baja no se edita; se reactiva y vuelve a estar vigente.
    assertThat(
            enviar(
                    admin,
                    editar,
                    descansero("47000003", "Quispe Roca", "SUR", versionAgente("47000003")))
                .estado())
        .isEqualTo(409);
    r = enviar(admin, editar + "/reactivar", null);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(enviar(admin, editar + "/reactivar", null).estado()).isEqualTo(409);
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM bitacora WHERE accion IN ('AGENTE_CREADO',"
                        + "'AGENTE_EDITADO','AGENTE_BAJA','AGENTE_REACTIVADO')"
                        + " AND (detalle->>'agente' LIKE 'Quispe Ro%'"
                        + " OR detalle->>'agente' LIKE 'Mamani Flores%')")
                .query(Long.class)
                .single())
        .isEqualTo(6L);
    // Quedan de baja para no contar en las otras pruebas.
    for (String dni : List.of("47000003", "47000002")) {
      r =
          enviar(
              admin,
              ruta + "/" + agente(dni) + "/baja",
              "{\"motivo\":\"Fin de la prueba automática\"}");
      assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    }
  }

  @Test
  @DisplayName("Agentes por sede: de 0 a 50 por turno, con versión; queda en la bitácora")
  void agentesPorSede() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    short s20 = sede("S20");
    String ruta = "/api/v1/personal/sedes/" + s20 + "/dotacion";
    String antes =
        jdbc.sql(
                "SELECT dot_diurno_con_arma || ',' || dot_diurno_sin_arma || ','"
                    + " || dot_nocturno_con_arma || ',' || dot_nocturno_sin_arma FROM sede"
                    + " WHERE id = :s")
            .param("s", s20)
            .query(String.class)
            .single();
    int v =
        jdbc.sql("SELECT version FROM sede WHERE id = :s")
            .param("s", s20)
            .query(Integer.class)
            .single();

    assertThat(enviar(admin, ruta, "{\"diurno\":51,\"nocturno\":1,\"version\":" + v + "}").estado())
        .isEqualTo(400);
    assertThat(enviar(admin, ruta, "{\"diurno\":-1,\"nocturno\":1,\"version\":" + v + "}").estado())
        .isEqualTo(400);
    assertThat(enviar(admin, ruta, "{\"diurno\":8,\"nocturno\":1}").estado()).isEqualTo(400);
    Respuesta r = enviar(admin, ruta, "{\"diurno\":8,\"nocturno\":0,\"version\":" + v + "}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(r.<String>json("$.mensaje")).contains("8 agentes de día", "0 agentes de noche");
    assertThat(enviar(admin, ruta, "{\"diurno\":3,\"nocturno\":3,\"version\":" + v + "}").estado())
        .as("versión vieja")
        .isEqualTo(409);
    assertThat(
            jdbc.sql(
                    "SELECT (dot_diurno_con_arma + dot_diurno_sin_arma) || '/'"
                        + " || (dot_nocturno_con_arma + dot_nocturno_sin_arma) FROM sede"
                        + " WHERE id = :s")
                .param("s", s20)
                .query(String.class)
                .single())
        .isEqualTo("8/0");
    Respuesta panel = leer(admin, "/api/v1/personal");
    List<Integer> diurno = panel.json("$.sedes[?(@.codigo == 'S20')].diurno");
    assertThat(diurno).containsExactly(8);
    assertThat(
            jdbc.sql(
                    "SELECT detalle->>'de_dia' FROM bitacora WHERE accion = 'DOTACION_CAMBIADA'"
                        + " AND sede_id = :s ORDER BY id DESC LIMIT 1")
                .param("s", s20)
                .query(String.class)
                .single())
        .endsWith("→ 8");
    // La sede vuelve a quedar como estaba.
    String[] p = antes.split(",");
    jdbc.sql(
            "UPDATE sede SET dot_diurno_con_arma = :a, dot_diurno_sin_arma = :b,"
                + " dot_nocturno_con_arma = :c, dot_nocturno_sin_arma = :d WHERE id = :s")
        .param("a", Integer.parseInt(p[0]))
        .param("b", Integer.parseInt(p[1]))
        .param("c", Integer.parseInt(p[2]))
        .param("d", Integer.parseInt(p[3]))
        .param("s", s20)
        .update();
  }

  @Test
  @DisplayName(
      "Supervisores: todos sus datos se editan (turno, varias zonas, días de descanso); se quitan con motivo")
  void supervisores() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    String ruta = "/api/v1/personal/supervisores";

    assertThat(
            enviar(admin, ruta, supervisor("47100001", "Sin Zonas", "DIURNO", "[]", "[]", null))
                .estado())
        .isEqualTo(400);
    assertThat(
            enviar(
                    admin,
                    ruta,
                    supervisor("47100001", "Zona Falsa", "DIURNO", "[\"OESTE\"]", "[]", null))
                .estado())
        .isEqualTo(400);
    assertThat(
            enviar(
                    admin,
                    ruta,
                    supervisor(
                        "47100001",
                        "Siempre Descansa",
                        "DIURNO",
                        "[\"SUR\"]",
                        "[1,2,3,4,5,6,7]",
                        null))
                .estado())
        .isEqualTo(400);
    assertThat(
            enviar(
                    admin,
                    ruta,
                    supervisor("47100001", "Dia Falso", "DIURNO", "[\"SUR\"]", "[8]", null))
                .estado())
        .isEqualTo(400);
    assertThat(
            enviar(
                    admin,
                    ruta,
                    supervisor("47100001", "Turno Falso", "TARDE", "[\"SUR\"]", "[]", null))
                .estado())
        .isEqualTo(400);

    Respuesta r =
        enviar(
            admin,
            ruta,
            supervisor("47100001", "Torres Vega", "DIURNO", "[\"ESTE\",\"NORTE\"]", "[7]", null));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(
            enviar(
                    admin,
                    ruta,
                    supervisor("47100001", "Dni Repetido", "DIURNO", "[\"SUR\"]", "[]", null))
                .estado())
        .isEqualTo(409);
    Respuesta panel = leer(admin, "/api/v1/personal");
    List<List<String>> zonas = panel.json("$.supervisores[?(@.dni == '47100001')].zonas");
    assertThat(zonas).containsExactly(List.of("NORTE", "ESTE"));
    List<Integer> ids = panel.json("$.supervisores[?(@.dni == '47100001')].id");
    List<Integer> versiones = panel.json("$.supervisores[?(@.dni == '47100001')].version");
    String editar = ruta + "/" + ids.get(0);
    int v = versiones.get(0);

    // El de noche pasa a tener las cuatro zonas; cambian también el DNI, el nombre y los descansos.
    String noche =
        supervisor(
            "47100002",
            "Torres Vera",
            "NOCTURNO",
            "[\"NORTE\",\"SUR\",\"ESTE\",\"CENTRO\"]",
            "[1,2]",
            v);
    r = enviar(admin, editar, noche);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(enviar(admin, editar, noche.replace("Torres Vera", "Torres Villa")).estado())
        .as("versión vieja")
        .isEqualTo(409);
    assertThat(
            texto(
                "SELECT turno || '/' || array_to_string(zonas, ',') || '/'"
                    + " || array_to_string(descansos, ',') || '/' || apellidos FROM supervisor"
                    + " WHERE dni = :p AND activo",
                "47100002"))
        .isEqualTo("NOCTURNO/1,2,3,4/1,2/Torres Vera");

    // Se quita de la lista con motivo; el registro se conserva.
    String baja = editar + "/baja";
    assertThat(enviar(admin, baja, "{\"motivo\":\"no\"}").estado()).isEqualTo(400);
    r = enviar(admin, baja, "{\"motivo\":\"Dejó de trabajar en SISOL\"}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(enviar(admin, baja, "{\"motivo\":\"Dejó de trabajar en SISOL\"}").estado())
        .isEqualTo(409);
    assertThat(
            texto(
                "SELECT (NOT activo AND baja_en IS NOT NULL)::text FROM supervisor WHERE dni = :p",
                "47100002"))
        .isEqualTo("true");
    String detalle =
        texto(
            "SELECT string_agg(detalle::text, ' ') FROM bitacora WHERE accion LIKE 'SUPERVISOR_%'"
                + " AND detalle->>'supervisor' LIKE :p",
            "Torres Ve%");
    assertThat(detalle)
        .contains("zonas Norte, Sur, Este, Centro", "lunes, martes")
        .doesNotContain("47100001", "47100002", "912345678");
  }

  @Test
  @DisplayName("Feriados: vienen cargados los nacionales; se agregan, se renombran y se quitan")
  void feriados() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    String ruta = "/api/v1/personal/feriados";
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM feriado WHERE activo AND creado_por IS NULL"
                        + " AND fecha BETWEEN DATE '2027-01-01' AND DATE '2027-12-31'")
                .query(Long.class)
                .single())
        .isEqualTo(16L);

    assertThat(
            enviar(admin, ruta, "{\"fecha\":\"18/10/2031\",\"nombre\":\"Fecha mal escrita\"}")
                .estado())
        .isEqualTo(400);
    assertThat(enviar(admin, ruta, "{\"fecha\":\"2031-10-18\",\"nombre\":\"x\"}").estado())
        .isEqualTo(400);
    assertThat(
            enviar(admin, ruta, "{\"fecha\":\"2027-12-25\",\"nombre\":\"Navidad otra vez\"}")
                .estado())
        .isEqualTo(409);
    Respuesta r = enviar(admin, ruta, "{\"fecha\":\"2031-10-18\",\"nombre\":\"Día no laborable\"}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(r.<String>json("$.mensaje")).contains("18/10/2031");
    long id =
        jdbc.sql("SELECT id FROM feriado WHERE activo AND fecha = DATE '2031-10-18'")
            .query(Long.class)
            .single();

    assertThat(
            enviar(admin, ruta + "/" + id, "{\"nombre\":\"Día no laborable\",\"version\":0}")
                .estado())
        .as("mismo nombre")
        .isEqualTo(400);
    r = enviar(admin, ruta + "/" + id, "{\"nombre\":\"Señor de los Milagros\",\"version\":0}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(enviar(admin, ruta + "/" + id + "/quitar", "{\"version\":0}").estado())
        .as("versión vieja")
        .isEqualTo(409);
    r = enviar(admin, ruta + "/" + id + "/quitar", "{\"version\":1}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(enviar(admin, ruta + "/" + id + "/quitar", "{\"version\":2}").estado())
        .isEqualTo(404);
    assertThat(
            jdbc.sql(
                    "SELECT nombre || '/' || activo || '/' || (actualizado_en IS NOT NULL)"
                        + " FROM feriado WHERE id = :id")
                .param("id", id)
                .query(String.class)
                .single())
        .isEqualTo("Señor de los Milagros/false/true");
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM bitacora WHERE accion IN ('FERIADO_AGREGADO',"
                        + "'FERIADO_EDITADO','FERIADO_QUITADO') AND detalle->>'fecha' = '18/10/2031'")
                .query(Long.class)
                .single())
        .isEqualTo(3L);
  }
}
