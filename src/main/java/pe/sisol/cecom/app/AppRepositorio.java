package pe.sisol.cecom.app;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import pe.sisol.cecom.dominio.Turnos;
import pe.sisol.cecom.operacion.DobleTurno;

/**
 * Lecturas y escrituras de la app del agente: códigos de activación, celulares registrados, aviso
 * de uso de la ubicación y el turno que le toca. Todas las consultas van con parámetros.
 */
@Repository
public class AppRepositorio {

  /** Agente vigente (no dado de baja). */
  public record Agente(long id, String dni, String nombres, String apellidos, Short sedeId) {}

  /** El código abierto de un agente: ni usado ni anulado (puede estar vencido). */
  public record CodigoAbierto(long id, String huella, Instant venceEn, int intentos) {}

  /** Un celular encontrado por la huella de su secreto. */
  public record Celular(
      long id,
      long agenteId,
      String nombres,
      String apellidos,
      boolean agenteActivo,
      Instant revocadoEn,
      Instant ultimoContacto) {}

  /** Texto vigente del aviso de uso de la ubicación. */
  public record Aviso(String version, String texto, boolean borrador) {}

  /** Última respuesta de un agente a una versión del aviso. */
  public record Respuesta(boolean aceptado, Instant hora) {}

  /** Tipo de turno de quien se queda en un doble turno autorizado (hallazgo 301). */
  public static final String DOBLE_TURNO = "DOBLE_TURNO";

  /**
   * El turno en curso o el próximo de un agente.
   *
   * @param tipo TITULAR, RETEN o DOBLE_TURNO
   * @param relevo estado del relevo de su puesto (null en un retén en espera y en un doble turno)
   */
  public record Turno(
      String tipo,
      String fecha,
      String turno,
      Instant inicio,
      Instant fin,
      String sede,
      String direccion,
      String zona,
      String relevo) {}

  /**
   * Lo que la consola muestra de la app de cada agente.
   *
   * @param codigoVence cuándo vence su código abierto (sin usar ni anular), o cuándo venció
   * @param sinCelularDesde desde cuándo tiene la marca «No tiene celular» (D274); null si no la
   *     tiene
   */
  public record Estado(
      long agenteId,
      Instant codigoVence,
      String modelo,
      String android,
      String appVersion,
      Instant registradoEn,
      Instant ultimoContacto,
      Instant revocadoEn,
      String revocadoMotivo,
      Boolean aviso,
      Instant avisoHora,
      Boolean gpsActivo,
      String permiso,
      Boolean ahorroBateria,
      Instant estadoEn,
      Instant sinCelularDesde,
      String sinCelularMotivo) {

    /** De un agente sin la marca «No tiene celular». */
    public Estado(
        long agenteId,
        Instant codigoVence,
        String modelo,
        String android,
        String appVersion,
        Instant registradoEn,
        Instant ultimoContacto,
        Instant revocadoEn,
        String revocadoMotivo,
        Boolean aviso,
        Instant avisoHora,
        Boolean gpsActivo,
        String permiso,
        Boolean ahorroBateria,
        Instant estadoEn) {
      this(
          agenteId,
          codigoVence,
          modelo,
          android,
          appVersion,
          registradoEn,
          ultimoContacto,
          revocadoEn,
          revocadoMotivo,
          aviso,
          avisoHora,
          gpsActivo,
          permiso,
          ahorroBateria,
          estadoEn,
          null,
          null);
    }
  }

  private final JdbcClient jdbc;
  private final Turnos turnos;

  public AppRepositorio(JdbcClient jdbc, Turnos turnos) {
    this.jdbc = jdbc;
    this.turnos = turnos;
  }

  private static Boolean booleano(ResultSet rs, String columna) throws SQLException {
    boolean v = rs.getBoolean(columna);
    return rs.wasNull() ? null : v;
  }

  private static OffsetDateTime utc(Instant i) {
    return OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
  }

  private static Instant instante(ResultSet rs, String columna) throws SQLException {
    Timestamp v = rs.getTimestamp(columna);
    return v == null ? null : v.toInstant();
  }

  private static Agente leerAgente(ResultSet rs, int n) throws SQLException {
    // wasNull() habla de la ÚLTIMA columna leída: se pregunta justo después de leer la sede.
    short sede = rs.getShort("sede_id");
    Short sedeId = rs.wasNull() ? null : sede;
    return new Agente(
        rs.getLong("id"),
        rs.getString("dni"),
        rs.getString("nombres"),
        rs.getString("apellidos"),
        sedeId);
  }

  /** Un valor de texto de la configuración (vacío si no existe). */
  public Optional<String> texto(String clave) {
    return jdbc.sql("SELECT valor FROM configuracion WHERE clave = :c")
        .param("c", clave)
        .query(String.class)
        .optional();
  }

  public int entero(String clave, int porDefecto) {
    return jdbc.sql("SELECT valor FROM configuracion WHERE clave = :c")
        .param("c", clave)
        .query(String.class)
        .optional()
        .map(Integer::parseInt)
        .orElse(porDefecto);
  }

  // ------------------------------------------------------------------ agentes

  public Optional<Agente> agenteVigente(long id) {
    return jdbc.sql(
            "SELECT id, dni, nombres, apellidos, sede_id FROM agente WHERE id = :i AND activo")
        .param("i", id)
        .query(AppRepositorio::leerAgente)
        .optional();
  }

  public Optional<Agente> agenteVigentePorDni(String dni) {
    return jdbc.sql(
            "SELECT id, dni, nombres, apellidos, sede_id FROM agente WHERE dni = :d AND activo")
        .param("d", dni)
        .query(AppRepositorio::leerAgente)
        .optional();
  }

  // ------------------------------------------------------------------ códigos

  /** Bloquea la fila hasta el fin de la operación: dos intentos a la vez no se pisan. */
  public Optional<CodigoAbierto> codigoAbierto(long agenteId) {
    return jdbc.sql(
            """
            SELECT id, huella_codigo, vence_en, intentos FROM app_activacion
             WHERE agente_id = :a AND usado_en IS NULL AND anulado_en IS NULL
               FOR UPDATE
            """)
        .param("a", agenteId)
        .query(
            (rs, n) ->
                new CodigoAbierto(
                    rs.getLong("id"),
                    rs.getString("huella_codigo"),
                    instante(rs, "vence_en"),
                    rs.getInt("intentos")))
        .optional();
  }

  public int anularCodigoAbierto(long agenteId, String motivo) {
    return jdbc.sql(
            """
            UPDATE app_activacion SET anulado_en = now(), anulado_motivo = :m
             WHERE agente_id = :a AND usado_en IS NULL AND anulado_en IS NULL
            """)
        .param("a", agenteId)
        .param("m", motivo)
        .update();
  }

  /** Guarda la huella del código. La hora de vencimiento la calcula la base. */
  public Instant crearCodigo(long agenteId, String huella, long usuarioId, int minutos) {
    return jdbc.sql(
            """
            INSERT INTO app_activacion (agente_id, huella_codigo, creado_por, vence_en)
            VALUES (:a, :h, :u, now() + make_interval(mins => :m))
            RETURNING vence_en
            """)
        .param("a", agenteId)
        .param("h", huella)
        .param("u", usuarioId)
        .param("m", minutos)
        .query((rs, n) -> instante(rs, "vence_en"))
        .single();
  }

  /**
   * Suma un intento fallido.
   *
   * @return true si con este intento la base anuló el código (quinto fallo)
   */
  public boolean registrarFallo(long codigoId) {
    return jdbc.sql(
            """
            UPDATE app_activacion SET intentos = intentos + 1
             WHERE id = :i AND usado_en IS NULL AND anulado_en IS NULL
            RETURNING anulado_en IS NOT NULL AS anulado
            """)
        .param("i", codigoId)
        .query(Boolean.class)
        .optional()
        .orElse(false);
  }

  public int marcarUsado(long codigoId) {
    return jdbc.sql(
            """
            UPDATE app_activacion SET usado_en = now()
             WHERE id = :i AND usado_en IS NULL AND anulado_en IS NULL
            """)
        .param("i", codigoId)
        .update();
  }

  // ------------------------------------------------------------------ celulares

  public int revocarVigente(long agenteId, String motivo, Long usuarioId) {
    return jdbc.sql(
            """
            UPDATE app_dispositivo SET revocado_en = now(), revocado_motivo = :m, revocado_por = :u
             WHERE agente_id = :a AND revocado_en IS NULL
            """)
        .param("a", agenteId)
        .param("m", motivo)
        .param("u", usuarioId, Types.BIGINT)
        .update();
  }

  public int revocar(long celularId, String motivo) {
    return jdbc.sql(
            """
            UPDATE app_dispositivo SET revocado_en = now(), revocado_motivo = :m
             WHERE id = :i AND revocado_en IS NULL
            """)
        .param("i", celularId)
        .param("m", motivo)
        .update();
  }

  public long registrarCelular(
      long agenteId,
      long codigoId,
      byte[] huella,
      String modelo,
      String android,
      String appVersion) {
    return jdbc.sql(
            """
            INSERT INTO app_dispositivo (agente_id, activacion_id, huella, modelo, android,
                                         app_version)
            VALUES (:a, :c, :h, :m, :n, :v)
            RETURNING id
            """)
        .param("a", agenteId)
        .param("c", codigoId)
        .param("h", huella)
        .param("m", modelo)
        .param("n", android)
        .param("v", appVersion)
        .query(Long.class)
        .single();
  }

  public Optional<Celular> porHuella(byte[] huella) {
    return jdbc.sql(
            """
            SELECT d.id, d.agente_id, a.nombres, a.apellidos, a.activo, d.revocado_en,
                   d.ultimo_contacto
              FROM app_dispositivo d JOIN agente a ON a.id = d.agente_id
             WHERE d.huella = :h
            """)
        .param("h", huella)
        .query(
            (rs, n) ->
                new Celular(
                    rs.getLong("id"),
                    rs.getLong("agente_id"),
                    rs.getString("nombres"),
                    rs.getString("apellidos"),
                    rs.getBoolean("activo"),
                    instante(rs, "revocado_en"),
                    instante(rs, "ultimo_contacto")))
        .optional();
  }

  /** Anota que el celular se conectó ahora. */
  public void anotarContacto(long celularId) {
    jdbc.sql(
            "UPDATE app_dispositivo SET ultimo_contacto = now()"
                + " WHERE id = :i AND revocado_en IS NULL AND ultimo_contacto < now()")
        .param("i", celularId)
        .update();
  }

  /**
   * Estado del celular que informa la app con sus envíos (F2.2): GPS, permiso de ubicación, ahorro
   * de batería y versión de la app. Un dato que no viene no borra el anterior.
   */
  public void anotarEstadoCelular(
      long celularId, Boolean gps, String permiso, Boolean ahorroBateria, String version) {
    jdbc.sql(
            """
            UPDATE app_dispositivo SET gps_activo = coalesce(:g, gps_activo),
                   permiso_ubicacion = coalesce(:p, permiso_ubicacion),
                   ahorro_bateria = coalesce(:b, ahorro_bateria),
                   app_version = coalesce(:v, app_version), estado_en = now()
             WHERE id = :i AND revocado_en IS NULL
            """)
        .param("g", gps, Types.BOOLEAN)
        .param("p", permiso, Types.VARCHAR)
        .param("b", ahorroBateria, Types.BOOLEAN)
        .param("v", version, Types.VARCHAR)
        .param("i", celularId)
        .update();
  }

  /**
   * Relevo de equipos (V27). La base calcula lo faltante; el mismo envío no se repite. Los códigos
   * ya vienen comprobados (solo letras mayúsculas de la lista fija).
   */
  public Optional<List<String>> guardarEquipos(
      java.util.UUID uuid,
      long relevoId,
      long agenteId,
      long celularId,
      List<String> recibidos,
      boolean arma,
      List<String> armaRecibidos,
      String comentario,
      Instant horaCelular) {
    return jdbc.sql(
            """
            INSERT INTO relevo_equipos (uuid, relevo_id, agente_id, sede_id, dispositivo_id,
                   recibidos, arma, arma_recibidos, comentario, hora_celular)
            SELECT :u, r.id, :a, r.sede_id, :c, string_to_array(CAST(:rec AS text), ','), :arma,
                   string_to_array(CAST(:armarec AS text), ','), :com, :h
              FROM relevo r WHERE r.id = :r
            ON CONFLICT (uuid) DO NOTHING RETURNING faltantes
            """)
        .param("u", uuid)
        .param("r", relevoId)
        .param("a", agenteId)
        .param("c", celularId)
        .param("rec", String.join(",", recibidos))
        .param("arma", arma)
        .param("armarec", String.join(",", armaRecibidos))
        .param("com", comentario, Types.VARCHAR)
        .param("h", utc(horaCelular))
        .query((rs, n) -> List.of((String[]) rs.getArray("faltantes").getArray()))
        .optional();
  }

  /** Lo faltante de un relevo de equipos ya guardado (cuando la app repite el envío). */
  /** Si el agente ya registró el relevo de equipos de ese puesto (una vez por puesto y turno). */
  public boolean equiposRegistrados(long relevoId, long agenteId) {
    return jdbc.sql(
            "SELECT EXISTS (SELECT 1 FROM relevo_equipos WHERE relevo_id = :r AND agente_id = :a)")
        .param("r", relevoId)
        .param("a", agenteId)
        .query(Boolean.class)
        .single();
  }

  public Optional<List<String>> faltantesDe(java.util.UUID uuid, long agenteId) {
    return jdbc.sql("SELECT faltantes FROM relevo_equipos WHERE uuid = :u AND agente_id = :a")
        .param("u", uuid)
        .param("a", agenteId)
        .query((rs, n) -> List.of((String[]) rs.getArray("faltantes").getArray()))
        .optional();
  }

  // ------------------------------------------------------------------ sin celular (D274)

  /** Le pone la marca «No tiene celular» desde ahora. Devuelve 0 si ya la tenía. */
  public int ponerSinCelular(long agenteId, String motivo, long usuarioId) {
    return jdbc.sql(
            """
            INSERT INTO agente_sin_celular (agente_id, motivo, puesta_por) VALUES (:a, :m, :u)
            ON CONFLICT DO NOTHING
            """)
        .param("a", agenteId)
        .param("m", motivo)
        .param("u", usuarioId)
        .update();
  }

  /**
   * Le quita la marca «No tiene celular». La fila queda: dice desde y hasta cuándo la tuvo.
   *
   * @param usuarioId quién la quita; null = el sistema, porque el agente acaba de activar su app
   * @return desde cuándo la tenía; vacío si no la tenía
   */
  public Optional<Instant> quitarSinCelular(long agenteId, Long usuarioId) {
    return jdbc.sql(
            """
            UPDATE agente_sin_celular SET hasta = now(), quitada_por = :u
             WHERE agente_id = :a AND hasta IS NULL RETURNING desde
            """)
        .param("u", usuarioId, Types.BIGINT)
        .param("a", agenteId)
        .query((rs, n) -> instante(rs, "desde"))
        .optional();
  }

  // ------------------------------------------------------------------ intentos

  public void intento(String ip, Long agenteId, String resultado) {
    jdbc.sql(
            "INSERT INTO app_intento (ip, agente_id, resultado)"
                + " VALUES (CAST(:ip AS inet), :a, :r)")
        .param("ip", ip, Types.VARCHAR)
        .param("a", agenteId, Types.BIGINT)
        .param("r", resultado)
        .update();
  }

  public long fallosRecientesDe(String ip) {
    return jdbc.sql(
            "SELECT count(*) FROM app_intento WHERE ip = CAST(:ip AS inet)"
                + " AND hora > now() - interval '10 minutes' AND resultado = 'FALLO'")
        .param("ip", ip, Types.VARCHAR)
        .query(Long.class)
        .single();
  }

  // ------------------------------------------------------------------ aviso de ubicación

  public Optional<Aviso> avisoVigente(Instant ahora) {
    return jdbc.sql(
            """
            SELECT version, texto, borrador_legal FROM texto_consentimiento
             WHERE vigente_desde IS NOT NULL AND vigente_desde <= :h
             ORDER BY vigente_desde DESC, version DESC LIMIT 1
            """)
        .param("h", utc(ahora))
        .query(
            (rs, n) ->
                new Aviso(
                    rs.getString("version"),
                    rs.getString("texto"),
                    rs.getBoolean("borrador_legal")))
        .optional();
  }

  public Optional<Respuesta> respuesta(long agenteId, String version) {
    return jdbc.sql(
            """
            SELECT aceptado, hora FROM consentimiento
             WHERE agente_id = :a AND version = :v ORDER BY id DESC LIMIT 1
            """)
        .param("a", agenteId)
        .param("v", version)
        .query((rs, n) -> new Respuesta(rs.getBoolean("aceptado"), instante(rs, "hora")))
        .optional();
  }

  public void guardarRespuesta(long agenteId, String version, boolean aceptado) {
    jdbc.sql(
            "INSERT INTO consentimiento (agente_id, version, aceptado, canal)"
                + " VALUES (:a, :v, :s, 'APP')")
        .param("a", agenteId)
        .param("v", version)
        .param("s", aceptado)
        .update();
  }

  // ------------------------------------------------------------------ turno

  /**
   * El turno en curso del agente o, si no tiene, el próximo que le toca. El que ya entregó a su
   * relevo terminó para él, aunque falten unos minutos para la hora (D265).
   *
   * <p>Hallazgo 301: el doble turno no tiene asignación. Antes, a quien estaba en uno se le decía
   * que no tenía turno (o se le mostraba el próximo) y su app no reanudaba el envío. Va después del
   * turno programado en curso y antes del próximo. Solo si ya lo marcó (D273).
   */
  public Optional<Turno> turno(long agenteId, Instant ahora) {
    Optional<Turno> programado = turnoProgramado(agenteId, ahora, false);
    if (programado.isPresent() && !programado.get().inicio().isAfter(ahora)) {
      return programado;
    }
    return dobleTurno(DobleTurno.DEL_TURNO, agenteId, ahora).or(() -> programado);
  }

  /**
   * El doble turno autorizado que todavía no marca, si lo puede marcar ahora (D273), o la cobertura
   * por horas que tiene que marcar porque ya estaba en esa sede.
   */
  public Optional<Turno> dobleTurnoPorMarcar(long agenteId, Instant ahora) {
    return dobleTurno(DobleTurno.POR_MARCAR, agenteId, ahora)
        .or(() -> turnoProgramado(agenteId, ahora, true).filter(t -> !t.inicio().isAfter(ahora)));
  }

  /**
   * El doble turno de este momento, hasta sus horas.
   *
   * @param cuales {@link DobleTurno#DEL_TURNO} (en el que está) o {@link DobleTurno#POR_MARCAR}
   */
  private Optional<Turno> dobleTurno(String cuales, long agenteId, Instant ahora) {
    Turnos.TurnoOperativo t = turnos.de(ahora);
    return jdbc.sql(
            """
            SELECT CAST(:tipo AS text) AS tipo, d.fecha_operativa, d.turno, d.inicio, d.fin,
                   s.nombre AS sede, s.direccion, z.codigo AS zona, CAST(NULL AS text) AS relevo
              FROM (%s) d
              JOIN sede s ON s.id = d.sede_id
              JOIN zona z ON z.id = d.zona_id
             WHERE d.agente_id = :a AND d.fin > :h
             ORDER BY d.id DESC LIMIT 1
            """
                .formatted(cuales))
        .param("tipo", DOBLE_TURNO)
        .param("a", agenteId)
        .param("h", utc(ahora))
        .param("f", t.fechaOperativa())
        .param("t", t.turno().name())
        .param("ini", utc(turnos.inicio(t)))
        .param("fin", utc(turnos.fin(t)))
        .query(AppRepositorio::leerTurno)
        .optional();
  }

  /**
   * El turno programado en curso o el próximo.
   *
   * @param sinMarcar true para la cobertura por horas que todavía no marca, que no cuenta como su
   *     turno mientras tanto ({@link DobleTurno#COBERTURA_SIN_MARCAR}); false para los demás
   */
  private Optional<Turno> turnoProgramado(long agenteId, Instant ahora, boolean sinMarcar) {
    return jdbc.sql(
            """
            SELECT a.tipo, a.fecha_operativa, a.turno, a.inicio, a.fin, s.nombre AS sede,
                   s.direccion, z.codigo AS zona, r.estado AS relevo
              FROM asignacion a
              JOIN zona z ON z.id = a.zona_id
              LEFT JOIN sede s ON s.id = coalesce(a.sede_despacho_id, a.sede_id)
              LEFT JOIN relevo r ON r.asignacion_id = a.id
             WHERE a.agente_id = :a AND a.estado <> 'CANCELADA' AND a.fin > :h
               AND NOT EXISTS (SELECT 1 FROM salida_por_relevo v
                                WHERE v.agente_id = a.agente_id AND v.turno = a.turno
                                  AND v.fecha_operativa = a.fecha_operativa)
               AND %s = :sinMarcar
             ORDER BY a.inicio LIMIT 1
            """
                .formatted(DobleTurno.COBERTURA_SIN_MARCAR))
        .param("sinMarcar", sinMarcar)
        .param("a", agenteId)
        .param("h", utc(ahora))
        .query(AppRepositorio::leerTurno)
        .optional();
  }

  private static Turno leerTurno(ResultSet rs, int n) throws SQLException {
    return new Turno(
        rs.getString("tipo"),
        rs.getString("fecha_operativa"),
        rs.getString("turno"),
        instante(rs, "inicio"),
        instante(rs, "fin"),
        rs.getString("sede"),
        rs.getString("direccion"),
        rs.getString("zona"),
        rs.getString("relevo"));
  }

  // ------------------------------------------------------------------ consola

  /**
   * Estado de la app de cada agente vigente. Trae también el código abierto que ya venció (hallazgo
   * 296): si sigue valiendo lo decide quien llama, con el reloj del servidor.
   */
  public List<Estado> estados(String versionAviso) {
    return jdbc.sql(
            """
            SELECT a.id, c.vence_en AS codigo_vence, d.modelo, d.android, d.app_version,
                   d.registrado_en, d.ultimo_contacto, u.revocado_en, u.revocado_motivo,
                   k.aceptado AS aviso, k.hora AS aviso_hora, d.gps_activo, d.permiso_ubicacion,
                   d.ahorro_bateria, d.estado_en, sc.desde AS sin_celular_desde,
                   sc.motivo AS sin_celular_motivo
              FROM agente a
              LEFT JOIN app_activacion c ON c.agente_id = a.id AND c.usado_en IS NULL
                                        AND c.anulado_en IS NULL
              LEFT JOIN app_dispositivo d ON d.agente_id = a.id AND d.revocado_en IS NULL
              LEFT JOIN LATERAL (SELECT x.revocado_en, x.revocado_motivo FROM app_dispositivo x
                                  WHERE x.agente_id = a.id AND x.revocado_en IS NOT NULL
                                  ORDER BY x.id DESC LIMIT 1) u ON true
              LEFT JOIN LATERAL (SELECT y.aceptado, y.hora FROM consentimiento y
                                  WHERE y.agente_id = a.id AND y.version = :v
                                  ORDER BY y.id DESC LIMIT 1) k ON true
              LEFT JOIN agente_sin_celular sc ON sc.agente_id = a.id AND sc.hasta IS NULL
             WHERE a.activo
             ORDER BY a.id
            """)
        .param("v", versionAviso, Types.VARCHAR)
        .query(
            (rs, n) -> {
              boolean aviso = rs.getBoolean("aviso");
              Boolean respuesta = rs.wasNull() ? null : aviso;
              return new Estado(
                  rs.getLong("id"),
                  instante(rs, "codigo_vence"),
                  rs.getString("modelo"),
                  rs.getString("android"),
                  rs.getString("app_version"),
                  instante(rs, "registrado_en"),
                  instante(rs, "ultimo_contacto"),
                  instante(rs, "revocado_en"),
                  rs.getString("revocado_motivo"),
                  respuesta,
                  instante(rs, "aviso_hora"),
                  booleano(rs, "gps_activo"),
                  rs.getString("permiso_ubicacion"),
                  booleano(rs, "ahorro_bateria"),
                  instante(rs, "estado_en"),
                  instante(rs, "sin_celular_desde"),
                  rs.getString("sin_celular_motivo"));
            })
        .list();
  }
}
