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
import pe.sisol.cecom.mapa.Teselas;

/**
 * Fase F1.4: mapa y geocercas con el sistema completo y un PostgreSQL REAL. Usa sedes que las otras
 * pruebas no tocan (S30, S31 y S32) y deja cada una en su punto original al terminar.
 */
@SpringBootTest(
    properties = {
      // Las pruebas nunca salen a internet: el "proveedor" de mapas no existe.
      "cecom.mapas.teselas-url=https://127.0.0.1:9/{z}/{x}/{y}.png"
    })
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class MapaIT extends ConBaseDeDatos {

  static final String CLAVE = "Clave-De-Prueba-88";
  static final AtomicInteger SERIE = new AtomicInteger(900);

  @Autowired MockMvc mvc;
  @Autowired JdbcClient jdbc;
  @Autowired PasswordEncoder codificador;

  Cookie sesion(String rol, String zona) throws Exception {
    String usuario = rol.toLowerCase(Locale.ROOT) + ".m" + SERIE.incrementAndGet();
    jdbc.sql(
            "INSERT INTO usuario (usuario, nombre, rol_id, zona_id, hash_clave, debe_cambiar_clave)"
                + " VALUES (:u, 'Persona de Prueba', (SELECT id FROM rol WHERE codigo = :r),"
                + " (SELECT id FROM zona WHERE codigo = :z), :h, false)")
        .param("u", usuario)
        .param("r", rol)
        .param("z", zona, Types.VARCHAR)
        .param("h", codificador.encode(CLAVE))
        .update();
    String ip = "10.8." + (SERIE.incrementAndGet() % 250) + "." + (SERIE.incrementAndGet() % 250);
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

  short sede(String codigo) {
    return jdbc.sql("SELECT id FROM sede WHERE codigo = :c")
        .param("c", codigo)
        .query(Short.class)
        .single();
  }

  int version(String codigo) {
    return jdbc.sql("SELECT version FROM sede WHERE codigo = :c")
        .param("c", codigo)
        .query(Integer.class)
        .single();
  }

  String edicion(double lat, double lon, Integer radio, String motivo, int version) {
    return String.format(
        Locale.ROOT,
        "{\"latitud\":%.6f,\"longitud\":%.6f,\"radioM\":%s,\"motivo\":%s,\"version\":%d}",
        lat,
        lon,
        radio,
        motivo == null ? "null" : "\"" + motivo + "\"",
        version);
  }

  @Test
  @DisplayName("Ver el mapa: el supervisor ve todas las sedes (D134); el televisor no ve el mapa")
  void verSoloSuZona() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie sur = sesion("SUPERVISOR", "SUR");
    Cookie tv = sesion("PANTALLA", null);
    List<String> todas = leer(admin, "/api/v1/mapa/sedes").json("$.sedes[*].codigo");
    assertThat(todas).hasSizeGreaterThanOrEqualTo(32).contains("S01", "S32");
    List<String> zonas = leer(sur, "/api/v1/mapa/sedes").json("$.sedes[*].zona");
    assertThat(zonas).contains("SUR", "NORTE", "ESTE", "CENTRO");
    assertThat(leer(tv, "/api/v1/mapa/sedes").estado()).isEqualTo(403);
    // El historial de una sede de otra zona también lo puede mirar (D134).
    assertThat(leer(sur, "/api/v1/mapa/sedes/" + sede("S32") + "/historial").estado())
        .isEqualTo(200);
  }

  @Test
  @DisplayName(
      "Editar geocerca: el supervisor de la zona mueve el punto y el radio con motivo; queda en el historial y la bitácora")
  void editarYRestaurar() throws Exception {
    Cookie sur = sesion("ADMIN", null);
    Cookie op = sesion("OPERADOR", null);
    Cookie admin = sesion("ADMIN", null);
    short s31 = sede("S31");
    String ruta = "/api/v1/mapa/sedes/" + s31 + "/geocerca";
    int v = version("S31");

    // El supervisor, ni en su zona, ya no cambia geocercas (D134): solo mira.
    assertThat(
            enviar(
                    sesion("SUPERVISOR", "SUR"),
                    ruta,
                    edicion(-12.1350, -76.8590, 100, "Ajuste de prueba del punto", v))
                .estado())
        .isEqualTo(403);
    // El operador ve el mapa pero no cambia geocercas.
    assertThat(
            enviar(op, ruta, edicion(-12.1350, -76.8590, 100, "Ajuste de prueba del punto", v))
                .estado())
        .isEqualTo(403);
    // Datos inválidos.
    assertThat(enviar(sur, ruta, edicion(-12.1350, -76.8590, 100, "corto", v)).estado())
        .isEqualTo(400);
    assertThat(
            enviar(sur, ruta, edicion(-12.1350, -76.8590, 301, "Radio fuera del rango", v))
                .estado())
        .isEqualTo(400);
    assertThat(
            enviar(sur, ruta, edicion(-12.1350, -76.8590, 39, "Radio fuera del rango", v)).estado())
        .isEqualTo(400);
    assertThat(
            enviar(sur, ruta, edicion(-13.5000, -76.1000, 100, "Punto fuera de Lima", v)).estado())
        .isEqualTo(400);
    assertThat(enviar(sur, ruta, "{\"latitud\":\"NaN\",\"radioM\":100}").estado()).isEqualTo(400);
    // Una versión vieja: otra persona la cambió mientras tanto.
    assertThat(
            enviar(sur, ruta, edicion(-12.1350, -76.8590, 100, "Ajuste con versión vieja", v - 1))
                .estado())
        .isEqualTo(409);

    Respuesta r =
        enviar(
            sur,
            ruta,
            edicion(-12.1349, -76.8591, 120, "Punto verificado en la puerta principal", v));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(r.cuerpo()).contains("radio 120 m");
    assertThat(version("S31")).isEqualTo(v + 1);
    // Repetir lo mismo con la versión anterior no pisa el cambio.
    assertThat(
            enviar(sur, ruta, edicion(-12.1300, -76.8500, 90, "Otro intento con versión vieja", v))
                .estado())
        .isEqualTo(409);
    // Guardar sin cambios no hace nada.
    assertThat(
            enviar(sur, ruta, edicion(-12.1349, -76.8591, 120, "Mismo punto y mismo radio", v + 1))
                .estado())
        .isEqualTo(400);

    Respuesta h = leer(sur, "/api/v1/mapa/sedes/" + s31 + "/historial");
    assertThat(h.estado()).isEqualTo(200);
    List<Integer> radios = h.json("$[*].radioNuevo");
    assertThat(radios).containsExactly(120);
    List<String> quienes = h.json("$[*].usuario");
    assertThat(quienes.get(0)).startsWith("admin.m");
    long cambioId = ((Number) h.json("$[0].id")).longValue();
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM bitacora WHERE accion = 'GEOCERCA_CAMBIADA' AND sede_id ="
                        + " :s")
                .param("s", s31)
                .query(Long.class)
                .single())
        .isEqualTo(1L);

    // El administrador la cambia otra vez, y el supervisor vuelve a su versión.
    r =
        enviar(
            admin,
            ruta,
            edicion(-12.1355, -76.8585, 150, "Ajuste del administrador por obras", version("S31")));
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    String volver =
        "{\"historialId\":"
            + cambioId
            + ",\"motivo\":\"Las obras terminaron, vuelve el punto anterior\",\"version\":"
            + version("S31")
            + "}";
    r = enviar(sur, "/api/v1/mapa/sedes/" + s31 + "/restaurar", volver);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(
            jdbc.sql("SELECT radio_m FROM sede WHERE id = :s")
                .param("s", s31)
                .query(Integer.class)
                .single())
        .isEqualTo(120);

    // Una versión de OTRA sede no sirve para restaurar esta.
    String ajena =
        "{\"historialId\":999999,\"motivo\":\"Versión que no es de la sede\",\"version\":"
            + version("S31")
            + "}";
    assertThat(enviar(sur, "/api/v1/mapa/sedes/" + s31 + "/restaurar", ajena).estado())
        .isEqualTo(404);

    // Vuelta al punto original (deja la sede como estaba para las demás pruebas).
    String original =
        "{\"original\":true,\"motivo\":\"Volver al punto de la importación\",\"version\":"
            + version("S31")
            + "}";
    r = enviar(sur, "/api/v1/mapa/sedes/" + s31 + "/restaurar", original);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    List<Boolean> enOriginal =
        leer(sur, "/api/v1/mapa/sedes").json("$.sedes[?(@.codigo=='S31')].enOriginal");
    assertThat(enOriginal).containsExactly(true);
    List<Integer> total = leer(sur, "/api/v1/mapa/sedes/" + s31 + "/historial").json("$[*].id");
    assertThat(total).hasSize(4);
  }

  @Test
  @DisplayName("Editar geocerca: el supervisor NO cambia sedes de otra zona")
  void otraZona() throws Exception {
    Cookie sur = sesion("SUPERVISOR", "SUR");
    Respuesta r =
        enviar(
            sur,
            "/api/v1/mapa/sedes/" + sede("S32") + "/geocerca",
            edicion(-12.0518, -77.0152, 150, "Intento sobre otra zona", version("S32")));
    assertThat(r.estado()).isEqualTo(403);
    assertThat(version("S32")).isZero();
  }

  @Test
  @DisplayName(
      "Mapa: solo se sirven cuadritos de Lima, con sesión, y nunca se sale a internet en las pruebas")
  void teselas() throws Exception {
    Cookie op = sesion("OPERADOR", null);
    Cookie tv = sesion("PANTALLA", null);
    int z = 12;
    int x = Teselas.columna(-77.03, z);
    int y = Teselas.fila(-12.05, z);
    assertThat(leer(tv, "/api/v1/mapa/teselas/" + z + "/" + x + "/" + y).estado()).isEqualTo(403);
    // Zoom muy lejano o fuera de Lima: no existe.
    assertThat(leer(op, "/api/v1/mapa/teselas/3/2/4").estado()).isEqualTo(404);
    assertThat(leer(op, "/api/v1/mapa/teselas/12/100/100").estado()).isEqualTo(404);
    // De Lima, pero el "proveedor" de prueba no responde: 502, sin colgarse.
    assertThat(leer(op, "/api/v1/mapa/teselas/" + z + "/" + x + "/" + y).estado()).isEqualTo(502);
    // Sin sesión: 401.
    assertThat(
            mvc.perform(get("/api/v1/mapa/teselas/" + z + "/" + x + "/" + y))
                .andReturn()
                .getResponse()
                .getStatus())
        .isEqualTo(401);
  }

  String sedeNueva(String nombre, String zona, double lat, double lon, int radio) {
    return String.format(
        Locale.ROOT,
        "{\"nombre\":\"%s\",\"zona\":\"%s\",\"latitud\":%.6f,\"longitud\":%.6f,\"radioM\":%d}",
        nombre,
        zona,
        lat,
        lon,
        radio);
  }

  String pin(String nombre, double lat, double lon, int radio, String motivo) {
    return String.format(
        Locale.ROOT,
        "{\"nombre\":\"%s\",\"latitud\":%.6f,\"longitud\":%.6f,\"radioM\":%d,\"motivo\":\"%s\"}",
        nombre,
        lat,
        lon,
        radio,
        motivo);
  }

  @Test
  @DisplayName(
      "Sedes y pines (D90, D91): el administrador crea una sede; el supervisor de la zona le agrega y elimina pines; la sede se da de baja y se reactiva")
  void sedesYPines() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie sur = sesion("SUPERVISOR", "SUR");
    Cookie norte = sesion("SUPERVISOR", "NORTE");
    Cookie op = sesion("OPERADOR", null);
    String nueva = sedeNueva("Sede de prueba IT", "SUR", -12.2000, -76.9500, 90);

    // Solo el administrador crea sedes.
    assertThat(enviar(sur, "/api/v1/mapa/sedes", nueva).estado()).isEqualTo(403);
    assertThat(enviar(op, "/api/v1/mapa/sedes", nueva).estado()).isEqualTo(403);
    // Datos inválidos.
    assertThat(
            enviar(admin, "/api/v1/mapa/sedes", sedeNueva("Sede en Ica", "SUR", -14.07, -75.73, 80))
                .estado())
        .isEqualTo(400);
    assertThat(
            enviar(
                    admin,
                    "/api/v1/mapa/sedes",
                    sedeNueva("Sede sin zona", "OESTE", -12.2, -76.95, 80))
                .estado())
        .isEqualTo(400);
    assertThat(
            enviar(admin, "/api/v1/mapa/sedes", sedeNueva("X", "SUR", -12.2, -76.95, 80)).estado())
        .isEqualTo(400);
    // Hallazgo 146: una zona con caracteres extraños se rechaza con su mensaje, sin llegar a la
    // base (antes la base la rechazaba y salía un 409 sin explicación).
    for (String zonaRara :
        new String[] {"\\u0000SUR", "sur", "SUR'; --", "S", "NORTEEEEEEEEEEEE"}) {
      Respuesta rara =
          enviar(
              admin,
              "/api/v1/mapa/sedes",
              sedeNueva("Sede de zona rara", zonaRara, -12.2, -76.95, 80));
      assertThat(rara.estado()).as(zonaRara).isEqualTo(400);
      assertThat(rara.cuerpo()).as(zonaRara).contains("Elige la zona");
    }
    Respuesta r = enviar(admin, "/api/v1/mapa/sedes", nueva);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(r.cuerpo()).contains("SEDE DE PRUEBA IT");
    // Dos sedes vigentes no llevan el mismo nombre.
    assertThat(enviar(admin, "/api/v1/mapa/sedes", nueva).estado()).isEqualTo(409);
    short id =
        jdbc.sql("SELECT id FROM sede WHERE nombre = 'SEDE DE PRUEBA IT'")
            .query(Short.class)
            .single();
    String base = "/api/v1/mapa/sedes/" + id;

    // Pines: el supervisor de la zona agrega otra puerta a unos 100 m.
    String puerta =
        pin("Puerta 2", -12.1991, -76.9500, 120, "Ingreso del turno noche por la puerta lateral");
    assertThat(enviar(op, base + "/pines", puerta).estado()).isEqualTo(403);
    assertThat(enviar(norte, base + "/pines", puerta).estado()).isEqualTo(403);
    assertThat(enviar(sur, base + "/pines", puerta).estado()).isEqualTo(403);
    assertThat(
            enviar(
                    admin,
                    base + "/pines",
                    pin("Lejos", -12.1900, -76.9500, 80, "Pin a más de un kilómetro"))
                .estado())
        .isEqualTo(400);
    assertThat(
            enviar(admin, base + "/pines", pin("Puerta 3", -12.1995, -76.9500, 80, "corto"))
                .estado())
        .isEqualTo(400);
    r = enviar(admin, base + "/pines", puerta);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(enviar(admin, base + "/pines", puerta).estado()).isEqualTo(409);
    List<String> nombres =
        leer(sur, "/api/v1/mapa/sedes")
            .json("$.sedes[?(@.nombre=='SEDE DE PRUEBA IT')].pines[*].nombre");
    assertThat(nombres).containsExactly("Puerta 2");
    // Mover el punto principal lejos de su pin no se permite.
    assertThat(
            enviar(
                    admin,
                    base + "/geocerca",
                    edicion(-12.2100, -76.9500, 90, "Punto principal muy lejos del pin", 0))
                .estado())
        .isEqualTo(409);
    long pinId =
        jdbc.sql("SELECT id FROM sede_punto WHERE sede_id = :s AND activo")
            .param("s", id)
            .query(Long.class)
            .single();
    String quitar = "{\"motivo\":\"Esa puerta se clausuró\"}";
    assertThat(enviar(norte, base + "/pines/" + pinId + "/eliminar", quitar).estado())
        .isEqualTo(403);
    assertThat(
            enviar(admin, base + "/pines/" + pinId + "/eliminar", "{\"motivo\":\"no\"}").estado())
        .isEqualTo(400);
    r = enviar(admin, base + "/pines/" + pinId + "/eliminar", quitar);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(enviar(admin, base + "/pines/" + pinId + "/eliminar", quitar).estado())
        .isEqualTo(404);
    // Eliminado no es borrado.
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM sede_punto WHERE id = :p AND NOT activo AND baja_en IS NOT NULL")
                .param("p", pinId)
                .query(Long.class)
                .single())
        .isEqualTo(1L);

    // Baja: solo el administrador, con motivo. La sede deja de verse, pero no se borra.
    String motivo = "{\"motivo\":\"Sede creada solo para la prueba\"}";
    // Con un agente programado no se puede, y el mapa lo avisa ANTES de intentarlo.
    String ocupada = "$.sedes[?(@.nombre=='SEDE DE PRUEBA IT')].conAgentesProgramados";
    List<Boolean> libre = leer(admin, "/api/v1/mapa/sedes").json(ocupada);
    assertThat(libre).containsExactly(false);
    jdbc.sql(
            "WITH ag AS (INSERT INTO agente (dni, nombres, apellidos, zona_id) VALUES ('68000001',"
                + " 'Agente', 'De La Sede Nueva', 2) RETURNING id) INSERT INTO asignacion"
                + " (agente_id, tipo, sede_id, zona_id, fecha_operativa, turno, inicio, fin) SELECT"
                + " ag.id, 'TITULAR', :s, 2, DATE '2031-01-01', 'DIURNO', now(), now() + interval"
                + " '1 hour' FROM ag")
        .param("s", id)
        .update();
    List<Boolean> conAgente = leer(admin, "/api/v1/mapa/sedes").json(ocupada);
    assertThat(conAgente).containsExactly(true);
    r = enviar(admin, base + "/baja", motivo);
    assertThat(r.estado()).isEqualTo(409);
    assertThat(r.cuerpo()).contains("agentes programados");
    jdbc.sql("UPDATE asignacion SET estado = 'CANCELADA' WHERE sede_id = :s")
        .param("s", id)
        .update();
    List<Boolean> reprogramada = leer(admin, "/api/v1/mapa/sedes").json(ocupada);
    assertThat(reprogramada).containsExactly(false);
    assertThat(enviar(sur, base + "/baja", motivo).estado()).isEqualTo(403);
    assertThat(enviar(admin, base + "/baja", "{\"motivo\":\"no\"}").estado()).isEqualTo(400);
    r = enviar(admin, base + "/baja", motivo);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(enviar(admin, base + "/baja", motivo).estado()).isEqualTo(409);
    Respuesta mapa = leer(admin, "/api/v1/mapa/sedes");
    List<String> vigentes = mapa.json("$.sedes[*].nombre");
    List<String> deBaja = mapa.json("$.deBaja[*].nombre");
    assertThat(vigentes).doesNotContain("SEDE DE PRUEBA IT");
    assertThat(deBaja).contains("SEDE DE PRUEBA IT");
    // Quien no gestiona sedes no recibe la lista de bajas.
    List<String> paraElSupervisor = leer(sur, "/api/v1/mapa/sedes").json("$.deBaja[*].nombre");
    assertThat(paraElSupervisor).isEmpty();
    // A una sede de baja no se le cambia la geocerca ni se le agregan pines.
    assertThat(enviar(admin, base + "/pines", puerta).estado()).isEqualTo(404);
    // Reactivar y volver a dar de baja (queda de baja para no afectar a las otras pruebas).
    r = enviar(admin, base + "/reactivar", "{\"motivo\":\"Se dio de baja por error\"}");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    r = enviar(admin, base + "/baja", motivo);
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM bitacora WHERE sede_id = :s AND accion IN"
                        + " ('SEDE_CREADA','SEDE_BAJA','SEDE_REACTIVADA','GEOCERCA_PIN_AGREGADO',"
                        + "'GEOCERCA_PIN_ELIMINADO')")
                .param("s", id)
                .query(Long.class)
                .single())
        .isEqualTo(6L);
  }

  static String subida(byte[] xlsx, String huella, Integer nuevos) {
    return "{\"nombre\":\"sedes de prueba.xlsx\",\"contenido\":\""
        + java.util.Base64.getEncoder().encodeToString(xlsx)
        + "\""
        + (huella == null ? "" : ",\"huella\":\"" + huella + "\"")
        + (nuevos == null ? "" : ",\"nuevos\":" + nuevos)
        + "}";
  }

  int importadas(boolean soloVigentes) {
    return jdbc.sql(
            "SELECT count(*) FROM sede WHERE nombre LIKE 'SEDE IMPORTADA%' AND (activa OR NOT :v)")
        .param("v", soloVigentes)
        .query(Integer.class)
        .single();
  }

  @Test
  @DisplayName(
      "Importar sedes desde Excel (D138): plantilla, vista previa que no guarda, repetidas y"
          + " errores marcados, y carga solo de lo nuevo")
  void importarSedesDesdeExcel() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie supervisor = sesion("SUPERVISOR", "SUR");
    Cookie operador = sesion("OPERADOR", null);
    String base = "/api/v1/mapa/importar/sedes";
    try {
      // La plantilla la baja solo el administrador y el propio sistema la sabe leer.
      for (Cookie otro : List.of(supervisor, operador)) {
        assertThat(
                mvc.perform(get(base + "/plantilla").cookie(otro))
                    .andReturn()
                    .getResponse()
                    .getStatus())
            .isEqualTo(403);
      }
      MvcResult p = mvc.perform(get(base + "/plantilla").cookie(admin)).andReturn();
      assertThat(p.getResponse().getStatus()).isEqualTo(200);
      assertThat(
              pe.sisol.cecom.excel.LectorExcel.primeraHoja(
                      p.getResponse().getContentAsByteArray(), 10)
                  .get(0))
          .containsExactly("Nombre", "Zona", "Dirección", "Latitud", "Longitud", "Radio");

      String existente =
          jdbc.sql("SELECT nombre FROM sede WHERE codigo = 'S30'").query(String.class).single();
      List<List<Object>> filas = new java.util.ArrayList<>();
      filas.add(List.of("Nombre", "Zona", "Dirección", "Latitud", "Longitud", "Radio"));
      filas.add(List.of("Sede importada uno", "Sur", "Av. De Prueba 123", -12.21, -76.94, 90));
      // Coma decimal, zona en minúsculas y sin radio: vale, con el radio por defecto.
      filas.add(List.of("Sede importada dos", "norte", "", "-11,95", "-77,06"));
      filas.add(List.of("Sede importada tres", "Oeste", "", "-12.05", "-77.03", "80"));
      filas.add(List.of("Sede importada cuatro", "Este", "", "", "-76.95", "80"));
      // Latitud y longitud cambiadas: el punto cae fuera de Lima.
      filas.add(List.of("Sede importada cinco", "Centro", "", "-77.03", "-12.05", "80"));
      filas.add(List.of(existente.toLowerCase(Locale.ROOT), "Sur", "", "-12.20", "-76.95", "80"));
      filas.add(List.of("Sede importada siete", "Este", "", "-12.03", "-76.93", "80"));
      filas.add(List.of("SEDE IMPORTADA SIETE", "Este", "", "-12.04", "-76.92", "80"));
      filas.add(List.of("Sede importada nueve", "Centro", "", "-12.05", "-77.03", "20"));
      filas.add(List.of("<b>Sede importada diez</b>", "Centro", "", "=1+1", "-77.03", "80"));
      byte[] xlsx =
          new pe.sisol.cecom.excel.LibroExcel().hoja("Sedes", filas, List.of(), 1, 0).bytes();

      // Vista previa: solo el administrador; no guarda nada.
      for (Cookie otro : List.of(supervisor, operador)) {
        assertThat(enviar(otro, base + "/revisar", subida(xlsx, null, null)).estado())
            .isEqualTo(403);
      }
      Respuesta v = enviar(admin, base + "/revisar", subida(xlsx, null, null));
      assertThat(v.estado()).as(v.cuerpo()).isEqualTo(200);
      List<String> estados = v.json("$.filas[*].estado");
      assertThat(estados)
          .as(v.cuerpo())
          .containsExactly(
              "NUEVO",
              "NUEVO",
              "ERROR",
              "ERROR",
              "ERROR",
              "YA_EXISTE",
              "REPETIDO",
              "REPETIDO",
              "ERROR",
              "ERROR");
      assertThat(v.<Integer>json("$.total")).isEqualTo(10);
      assertThat(v.<Integer>json("$.nuevos")).isEqualTo(2);
      assertThat(v.<Integer>json("$.repetidos")).isEqualTo(2);
      assertThat(v.<Integer>json("$.existentes")).isEqualTo(1);
      assertThat(v.<Integer>json("$.errores")).isEqualTo(5);
      assertThat(v.<String>json("$.filas[0].sede")).isEqualTo("SEDE IMPORTADA UNO");
      assertThat(v.<String>json("$.filas[1].punto")).isEqualTo("-11.950000, -77.060000 · 80 m");
      assertThat(v.<Integer>json("$.filas[0].fila")).isEqualTo(2);
      List<String> avisoFueraDeLima = v.json("$.filas[4].avisos[*]");
      assertThat(String.join(" ", avisoFueraDeLima)).contains("Lima", "latitud");
      assertThat(importadas(false)).as("la vista previa no guarda").isZero();
      String huella = v.json("$.huella");

      // Cargar: tiene que ser el mismo archivo y la misma cuenta que se revisó.
      for (Cookie otro : List.of(supervisor, operador)) {
        assertThat(enviar(otro, base + "/cargar", subida(xlsx, huella, 2)).estado()).isEqualTo(403);
      }
      assertThat(enviar(admin, base + "/cargar", subida(xlsx, "0".repeat(64), 2)).estado())
          .isEqualTo(409);
      assertThat(enviar(admin, base + "/cargar", subida(xlsx, huella, 4)).estado()).isEqualTo(409);
      assertThat(importadas(false)).isZero();
      Respuesta c = enviar(admin, base + "/cargar", subida(xlsx, huella, 2));
      assertThat(c.estado()).as(c.cuerpo()).isEqualTo(200);
      assertThat(c.cuerpo()).contains("2 sedes nuevas", "8 filas no se cargaron");
      assertThat(importadas(true)).isEqualTo(2);
      assertThat(
              jdbc.sql(
                      "SELECT z.codigo || '/' || s.radio_m || '/' || s.latitud || '/' || s.longitud"
                          + " FROM sede s JOIN zona z ON z.id = s.zona_id"
                          + " WHERE s.nombre = 'SEDE IMPORTADA DOS'")
                  .query(String.class)
                  .single())
          .isEqualTo("NORTE/80/-11.950000/-77.060000");
      assertThat(
              jdbc.sql(
                      "SELECT tipo || '/' || filas_total || '/' || filas_ok || '/' || estado"
                          + " FROM importacion WHERE archivo_sha256 = :h")
                  .param("h", huella)
                  .query(String.class)
                  .single())
          .isEqualTo("SEDES/10/2/CONFIRMADA");
      assertThat(
              jdbc.sql(
                      "SELECT count(*) FROM bitacora b JOIN sede s ON s.id = b.sede_id"
                          + " WHERE b.accion = 'SEDE_CREADA' AND s.nombre LIKE 'SEDE IMPORTADA%'")
                  .query(Integer.class)
                  .single())
          .isEqualTo(2);
      assertThat(
              jdbc.sql("SELECT count(*) FROM bitacora WHERE accion = 'SEDES_IMPORTADAS'")
                  .query(Integer.class)
                  .single())
          .isEqualTo(1);
      // Las sedes nuevas aparecen en el mapa.
      List<String> enMapa = leer(admin, "/api/v1/mapa/sedes").json("$.sedes[*].nombre");
      assertThat(enMapa).contains("SEDE IMPORTADA UNO", "SEDE IMPORTADA DOS");
      // Repetir la carga no duplica: ya no hay nada nuevo.
      assertThat(enviar(admin, base + "/cargar", subida(xlsx, huella, 2)).estado()).isEqualTo(409);
      assertThat(importadas(false)).isEqualTo(2);
      // Un archivo que no es Excel se rechaza con un mensaje claro.
      Respuesta falso =
          enviar(
              admin,
              base + "/revisar",
              subida("hola".getBytes(StandardCharsets.UTF_8), null, null));
      assertThat(falso.estado()).isEqualTo(400);
      assertThat(falso.cuerpo()).contains("no es un Excel");
    } finally {
      // Las sedes de la prueba quedan de baja para no afectar a las demás pruebas.
      for (Short id :
          jdbc.sql("SELECT id FROM sede WHERE nombre LIKE 'SEDE IMPORTADA%' AND activa")
              .query(Short.class)
              .list()) {
        enviar(
            admin,
            "/api/v1/mapa/sedes/" + id + "/baja",
            "{\"motivo\":\"Fin de la prueba automática de importación\"}");
      }
    }
  }
}
