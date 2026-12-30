package pe.sisol.cecom.integracion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;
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
import pe.sisol.cecom.ocurrencias.ServicioOcurrencias;
import pe.sisol.cecom.ocurrencias.SimuladorDeOcurrenciaController;
import pe.sisol.cecom.programacion.ProgramacionRepositorio;
import pe.sisol.cecom.programacion.ServicioTurnosSinNadie;
import pe.sisol.cecom.programacion.ServicioTurnosSinNadie.TurnoSinNadie;

/**
 * D231: el muro de Inicio, con el sistema completo y un PostgreSQL REAL. Junta lo que mandan los
 * agentes (ocurrencias con fotos, emergencias y reportes de ronda) con la sede bien a la vista.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class MuroIT extends ConBaseDeDatos {

  static final String CLAVE = "Clave-De-Prueba-88";
  static final AtomicInteger SERIE = new AtomicInteger(3000);
  @Autowired MockMvc mvc;
  @Autowired JdbcClient jdbc;
  @Autowired PasswordEncoder codificador;
  @Autowired ServicioOcurrencias ocurrencias;
  @Autowired ServicioTurnosSinNadie sinNadie;
  @Autowired ProgramacionRepositorio programacion;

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
    String ip = "10.17." + (SERIE.incrementAndGet() % 250) + "." + (SERIE.incrementAndGet() % 250);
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

  Respuesta leer(Cookie c, String ruta) throws Exception {
    var pedido = get(ruta);
    if (c != null) {
      pedido = pedido.cookie(c);
    }
    MvcResult r = mvc.perform(pedido).andReturn();
    return new Respuesta(
        r.getResponse().getStatus(), r.getResponse().getContentAsString(StandardCharsets.UTF_8));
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

  @Test
  @DisplayName(
      "D231: el muro junta ocurrencias (con fotos livianas), emergencias y reportes de ronda con"
          + " la sede a la vista; las fotos solo con permiso y quedan en la bitácora")
  void muro() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    Cookie supervisor = sesion("SUPERVISOR", "SUR");
    Cookie pantalla = sesion("PANTALLA", null);
    long agente =
        jdbc.sql(
                "INSERT INTO agente (dni, nombres, apellidos, zona_id, tipo, sede_id, turno) SELECT"
                    + " '49410001', 'De Prueba', 'Muro Uno', s.zona_id, 'TITULAR', s.id,"
                    + " 'DIURNO' FROM sede s WHERE s.codigo = 'S12' RETURNING id")
            .query(Long.class)
            .single();
    short sede = jdbc.sql("SELECT id FROM sede WHERE codigo = 'S12'").query(Short.class).single();
    String zona =
        jdbc.sql("SELECT z.codigo FROM sede s JOIN zona z ON z.id = s.zona_id WHERE s.id = :s")
            .param("s", sede)
            .query(String.class)
            .single();

    // Una ocurrencia con dos fotos (como la manda la app), una emergencia y dos reportes de ronda.
    long ocurrencia =
        ocurrencias
            .registrar(
                agente,
                UUID.randomUUID(),
                "Puerta lateral abierta, la cerré",
                List.of(
                    SimuladorDeOcurrenciaController.fotoDePrueba(1),
                    SimuladorDeOcurrenciaController.fotoDePrueba(2)),
                Instant.now())
            .id();
    jdbc.sql(
            "INSERT INTO alerta (tipo, clave_unica, sede_id, zona_id, agente_id, inicio, detalle)"
                + " VALUES ('EMERGENCIA', :c, :s, (SELECT zona_id FROM sede WHERE id = :s), :a,"
                + " now(), 'Botón de emergencia')")
        .param("c", "EMERGENCIA-MURO:" + UUID.randomUUID())
        .param("s", sede)
        .param("a", agente)
        .update();
    for (boolean aceptado : List.of(true, false)) {
      jdbc.sql(
              "INSERT INTO pulso (uuid, agente_id, sede_id, fecha_operativa, turno, ronda,"
                  + " hora_celular, hora_recepcion, aceptado, motivo_rechazo, origen) VALUES (:u,"
                  + " :a, :s, current_date, 'DIURNO', :r, now(), now(), :ok, :m, 'APP')")
          .param("u", UUID.randomUUID())
          .param("a", agente)
          .param("s", sede)
          .param("r", java.time.LocalTime.of(aceptado ? 10 : 13, 0))
          .param("ok", aceptado)
          .param("m", aceptado ? null : "FUERA_GEOCERCA", Types.VARCHAR)
          .update();
    }
    // Una ocurrencia de hace dos días, ya atendida: no entra (solo las últimas 24 horas).
    long vieja =
        jdbc.sql(
                "INSERT INTO novedad (uuid, agente_id, sede_id, tipo, texto, hora_celular,"
                    + " hora_recepcion) VALUES (:u, :a, :s, 'NOVEDAD', 'Ocurrencia vieja atendida',"
                    + " now() - interval '2 days', now() - interval '2 days') RETURNING id")
            .param("u", UUID.randomUUID())
            .param("a", agente)
            .param("s", sede)
            .query(Long.class)
            .single();
    enviar(admin, "/api/v1/ocurrencias/" + vieja + "/atender", "{\"respuesta\":\"Revisado ok\"}");

    Respuesta r = leer(admin, "/api/v1/muro");
    assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
    String mia = "$.mensajes[?(@.agente == 'Muro Uno, De Prueba')]";
    List<String> tipos = r.json(mia + ".tipo");
    assertThat(tipos).containsExactlyInAnyOrder("OCURRENCIA", "EMERGENCIA");
    List<String> textos = r.json(mia + ".texto");
    assertThat(textos).doesNotContain("Ocurrencia vieja atendida");
    List<String> cortas = r.json(mia + ".sedeCorta");
    assertThat(cortas).containsOnly("S. V. Salvador");
    List<String> zonas = r.json(mia + ".zona");
    assertThat(zonas).containsOnly(zona);
    List<Integer> fotos = r.json("$.mensajes[?(@.clave == 'O" + ocurrencia + "')].fotos");
    assertThat(fotos).containsExactly(2);
    List<String> estados = r.json(mia + ".estado");
    assertThat(estados).containsOnly("SIN_ATENDER");
    List<Boolean> validos = r.json("$.reportes[?(@.agente == 'Muro Uno, De Prueba')].valido");
    assertThat(validos).containsExactly(false, true); // lo más nuevo primero
    List<String> motivos =
        r.json("$.reportes[?(@.agente == 'Muro Uno, De Prueba' && @.valido == false)].motivo");
    assertThat(motivos).containsExactly("FUERA_GEOCERCA");
    assertThat(r.<Boolean>json("$.puedoVerFotos")).isTrue();
    assertThat(r.<Integer>json("$.resumen.ocurrenciasSinAtender")).isGreaterThanOrEqualTo(1);
    assertThat(r.<Integer>json("$.resumen.emergenciasSinAtender")).isGreaterThanOrEqualTo(1);

    // Las fotos del muro son livianas (lado pedido) y la apertura queda en la bitácora.
    long antes =
        jdbc.sql("SELECT count(*) FROM bitacora WHERE accion = 'OCURRENCIA_FOTOS_VISTAS'")
            .query(Long.class)
            .single();
    Respuesta f = enviar(admin, "/api/v1/ocurrencias/" + ocurrencia + "/fotos?lado=320", "{}");
    assertThat(f.estado()).as(f.cuerpo()).isEqualTo(200);
    List<String> datos = f.json("$[*].datos");
    assertThat(datos).hasSize(2);
    for (String d : datos) {
      byte[] jpeg = Base64.getDecoder().decode(d.substring(d.indexOf(',') + 1));
      BufferedImage img = ImageIO.read(new ByteArrayInputStream(jpeg));
      assertThat(Math.max(img.getWidth(), img.getHeight())).isLessThanOrEqualTo(320);
    }
    assertThat(
            jdbc.sql("SELECT count(*) FROM bitacora WHERE accion = 'OCURRENCIA_FOTOS_VISTAS'")
                .query(Long.class)
                .single())
        .isEqualTo(antes + 1);
    assertThat(enviar(admin, "/api/v1/ocurrencias/" + ocurrencia + "/fotos?lado=5", "{}").estado())
        .isEqualTo(400);

    // El supervisor también abre las fotos (D155); el televisor y quien no ingresó, no entran.
    Respuesta s = leer(supervisor, "/api/v1/muro");
    assertThat(s.estado()).isEqualTo(200);
    assertThat(s.<Boolean>json("$.puedoVerFotos")).isTrue();
    assertThat(
            enviar(supervisor, "/api/v1/ocurrencias/" + ocurrencia + "/fotos?lado=320", "{}")
                .estado())
        .isEqualTo(200);
    assertThat(
            enviar(pantalla, "/api/v1/ocurrencias/" + ocurrencia + "/fotos?lado=320", "{}")
                .estado())
        .isEqualTo(403);
    assertThat(leer(pantalla, "/api/v1/muro").estado()).isEqualTo(403);
    assertThat(leer(null, "/api/v1/muro").estado()).isEqualTo(401);

    // Lo atendido cambia de estado en el muro.
    enviar(
        admin, "/api/v1/ocurrencias/" + ocurrencia + "/atender", "{\"respuesta\":\"Se revisó\"}");
    Respuesta despues = leer(admin, "/api/v1/muro");
    List<String> ya = despues.json("$.mensajes[?(@.clave == 'O" + ocurrencia + "')].estado");
    assertThat(ya).containsExactly("ATENDIDA");
    assertThat(ChronoUnit.HOURS.between(Instant.parse(despues.json("$.ahora")), Instant.now()))
        .isLessThan(1);
  }

  /** Cómo sale esta sede en el aviso de ese turno (EN_CURSO, SIGUIENTE…), o null si no sale. */
  static String avisada(List<TurnoSinNadie> avisos, String turno, String fecha, String codigo) {
    for (TurnoSinNadie t : avisos) {
      if (t.turno().equals(turno)
          && t.fecha().equals(fecha)
          && t.sedes().stream().anyMatch(s -> s.codigo().equals(codigo))) {
        return t.cuando();
      }
    }
    return null;
  }

  private Map<ProgramacionRepositorio.Plaza, Boolean> decididasEn(LocalDate dia) {
    return programacion.plazasDecididas(dia, dia).getOrDefault(dia, Map.of());
  }

  @Test
  @DisplayName(
      "D283: Inicio avisa los turnos sin nadie programado; deja de avisar al programar a alguien,"
          + " y ni el retén ni un turno cancelado cuentan")
  void turnosSinNadie() throws Exception {
    Cookie admin = sesion("ADMIN", null);
    long quien =
        jdbc.sql("SELECT max(id) FROM usuario WHERE usuario LIKE 'admin.m%'")
            .query(Long.class)
            .single();
    Cookie supervisor = sesion("SUPERVISOR", "SUR");
    Respuesta alta =
        enviar(
            admin,
            "/api/v1/mapa/sedes",
            "{\"nombre\":\"SEDE MURO SIN NADIE\",\"zona\":\"NORTE\",\"direccion\":\"Av. De Prueba"
                + " 283\",\"latitud\":-11.9500,\"longitud\":-77.0600,\"radioM\":80}");
    assertThat(alta.estado()).as(alta.cuerpo()).isEqualTo(200);
    short sede =
        jdbc.sql("SELECT id FROM sede WHERE nombre = 'SEDE MURO SIN NADIE'")
            .query(Short.class)
            .single();
    String codigo =
        jdbc.sql("SELECT codigo FROM sede WHERE id = :s")
            .param("s", sede)
            .query(String.class)
            .single();
    try {
      // La sede recién creada pide un agente de día y nadie de noche.
      jdbc.sql(
              "UPDATE sede SET dot_diurno_con_arma = 0, dot_diurno_sin_arma = 1,"
                  + " dot_nocturno_con_arma = 0, dot_nocturno_sin_arma = 0 WHERE id = :s")
          .param("s", sede)
          .update();

      // Un miércoles que ninguna otra prueba usa, a las 09:00 de Lima.
      String f = "2024-05-15";
      Instant manana = Instant.parse(f + "T14:00:00Z");
      assertThat(avisada(sinNadie.mirar(manana), "DIURNO", f, codigo)).isEqualTo("EN_CURSO");
      assertThat(avisada(sinNadie.mirar(manana), "NOCTURNO", f, codigo)).isNull();
      assertThat(
              avisada(sinNadie.mirar(Instant.parse("2024-05-15T06:00:00Z")), "DIURNO", f, codigo))
          .as("a la 01:00 es el turno siguiente")
          .isEqualTo("SIGUIENTE");

      long agente =
          jdbc.sql(
                  "INSERT INTO agente (dni, nombres, apellidos, zona_id, tipo, sede_id, turno)"
                      + " SELECT '49410283', 'De Prueba', 'Muro Sin Nadie', s.zona_id, 'TITULAR',"
                      + " s.id, 'DIURNO' FROM sede s WHERE s.id = :s RETURNING id")
              .param("s", sede)
              .query(Long.class)
              .single();
      String turno =
          "INSERT INTO asignacion (agente_id, tipo, sede_id, zona_id, fecha_operativa, turno,"
              + " inicio, fin, creado_por) SELECT :a, :t, CASE WHEN :t = 'RETEN' THEN NULL ELSE"
              + " s.id END, s.zona_id, DATE '2024-05-15', 'DIURNO', TIMESTAMPTZ '2024-05-15"
              + " 07:00:00-05', TIMESTAMPTZ '2024-05-15 19:00:00-05', :u FROM sede s WHERE s.id ="
              + " :s RETURNING id";
      for (String tipo : List.of("RETEN", "TITULAR")) {
        long id =
            jdbc.sql(turno)
                .param("a", agente)
                .param("t", tipo)
                .param("u", quien)
                .param("s", sede)
                .query(Long.class)
                .single();
        assertThat(avisada(sinNadie.mirar(manana), "DIURNO", f, codigo))
            .as(tipo)
            .isEqualTo("RETEN".equals(tipo) ? "EN_CURSO" : null);
        jdbc.sql("UPDATE asignacion SET estado = 'CANCELADA' WHERE id = :id")
            .param("id", id)
            .update();
        assertThat(avisada(sinNadie.mirar(manana), "DIURNO", f, codigo))
            .as(tipo + " cancelado")
            .isEqualTo("EN_CURSO");
      }

      // Una plaza está decidida si todos sus titulares vigentes tienen día libre o un turno.
      LocalDate dia = LocalDate.parse(f);
      var plaza = new ProgramacionRepositorio.Plaza(sede, "DIURNO");
      assertThat(decididasEn(dia)).doesNotContainKey(plaza);
      jdbc.sql(
              "INSERT INTO feriado (fecha, nombre) VALUES (DATE '2024-05-15', 'De prueba')"
                  + " ON CONFLICT DO NOTHING")
          .update();
      programacion.ponerLibre(agente, dia, "FERIADO", quien);
      assertThat(decididasEn(dia)).containsEntry(plaza, true);
      assertThat(avisada(sinNadie.mirar(manana), "DIURNO", f, codigo))
          .as("libre, pero la sede sigue sin nadie")
          .isEqualTo("EN_CURSO");
      jdbc.sql(
              "UPDATE feriado SET activo = false, actualizado_por = :u WHERE fecha = :f AND activo")
          .param("u", quien)
          .param("f", dia)
          .update();
      assertThat(decididasEn(dia)).as("quitado el feriado, se trabaja").doesNotContainKey(plaza);
      programacion.ponerLibre(agente, dia, "VACACIONES", quien);
      assertThat(decididasEn(dia)).containsEntry(plaza, false);
      jdbc.sql(
              "INSERT INTO agente (dni, nombres, apellidos, zona_id, tipo, sede_id, turno)"
                  + " SELECT '49410284', 'Otra De Prueba', 'Muro Sin Nadie', s.zona_id, 'TITULAR',"
                  + " s.id, 'DIURNO' FROM sede s WHERE s.id = :s")
          .param("s", sede)
          .update();
      assertThat(decididasEn(dia))
          .as("su compañera no tiene nada decidido")
          .doesNotContainKey(plaza);
      long companera =
          jdbc.sql("SELECT id FROM agente WHERE dni = '49410284'").query(Long.class).single();
      long reten =
          jdbc.sql(turno)
              .param("a", companera)
              .param("t", "RETEN")
              .param("u", quien)
              .param("s", sede)
              .query(Long.class)
              .single();
      assertThat(decididasEn(dia)).as("libre una y de retén la otra").containsEntry(plaza, false);
      jdbc.sql("UPDATE asignacion SET estado = 'CANCELADA' WHERE id = :id")
          .param("id", reten)
          .update();
      assertThat(decididasEn(dia)).as("retén quitado").doesNotContainKey(plaza);
      jdbc.sql(
              "UPDATE agente SET activo = false, baja_motivo = 'Baja de prueba del muro',"
                  + " baja_por = :u WHERE dni = '49410284'")
          .param("u", quien)
          .update();
      assertThat(decididasEn(dia)).as("quien ya no está no cuenta").containsKey(plaza);
      programacion.quitarLibre(agente, dia, quien);
      assertThat(decididasEn(dia)).doesNotContainKey(plaza);

      // Cuenta igual que el tope de la programación, en todas las sedes y los días cercanos.
      LocalDate hoy = LocalDate.now(Turnos.LIMA);
      var programadas = programacion.plazasProgramadas(hoy.minusDays(2), hoy.plusDays(4));
      for (LocalDate d = hoy.minusDays(2); !d.isAfter(hoy.plusDays(4)); d = d.plusDays(1)) {
        for (ProgramacionRepositorio.Sede s : programacion.sedes()) {
          for (String t : List.of("DIURNO", "NOCTURNO")) {
            assertThat(
                    programadas
                        .getOrDefault(d, Set.of())
                        .contains(new ProgramacionRepositorio.Plaza(s.id(), t)))
                .as(s.codigo() + " " + d + " " + t)
                .isEqualTo(programacion.ocupadas(s.id(), d, t) > 0);
          }
        }
      }

      // Llega a la pantalla: la ven quienes ven el muro, y la sede de prueba sale en su turno.
      for (Cookie c : List.of(admin, supervisor)) {
        Respuesta r = leer(c, "/api/v1/muro");
        assertThat(r.estado()).as(r.cuerpo()).isEqualTo(200);
        List<String> cuando =
            r.json(
                "$.turnosSinNadie[?(@.turno == 'DIURNO' && @.cuando != 'DESPUES')]"
                    + ".sedes[?(@.codigo == '"
                    + codigo
                    + "')].corta");
        assertThat(cuando).containsExactly("S. S. M. S. Nadie");
      }
    } finally {
      jdbc.sql(
              "UPDATE sede SET dot_diurno_con_arma = 0, dot_diurno_sin_arma = 0,"
                  + " dot_nocturno_con_arma = 0, dot_nocturno_sin_arma = 0 WHERE id = :s")
          .param("s", sede)
          .update();
    }
  }
}
