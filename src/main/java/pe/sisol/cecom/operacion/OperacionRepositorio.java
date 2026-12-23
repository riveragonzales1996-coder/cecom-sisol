package pe.sisol.cecom.operacion;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import pe.sisol.cecom.dominio.Geo;
import pe.sisol.cecom.dominio.MotivoSinUbicacion;
import pe.sisol.cecom.dominio.ReglasGps;
import pe.sisol.cecom.dominio.Turnos;

/**
 * Consultas de relevos, solicitudes, contingencias y lecturas. Siempre con parámetros: nunca se
 * arma SQL con texto que venga de una persona.
 */
@Repository
public class OperacionRepositorio {

  /**
   * Un puesto del turno con todo lo que la consola necesita mostrar.
   *
   * @param lectura la última lectura del agente en ese turno, de cualquier calidad
   * @param confiable su última lectura CONFIABLE de ese turno (hallazgo 223); puede ser la misma
   * @param solicitudCuentaDesde desde cuándo se cuentan las horas de un doble turno; null = desde
   *     que empezó el turno (D273)
   * @param solicitudSuTurno cuándo empieza el siguiente turno propio de quien se queda en doble
   *     turno, o null
   * @param otroAutorizado quien tiene otro doble turno autorizado para este puesto y todavía lo
   *     puede marcar, si la solicitud que se muestra es más nueva
   * @param faltaQueMarque si es una cobertura por horas que el agente tiene que marcar, porque ya
   *     estaba en esa sede ({@link DobleTurno#COBERTURA_SIN_MARCAR}), y todavía puede
   * @param sinCelular si al titular se le puede registrar a mano ese turno (D275, {@link
   *     IngresoAManoRepositorio#SIN_CELULAR})
   * @param sinApp si el titular no tiene la app activa, con la marca «No tiene celular» o sin ella
   * @param solicitudSinCelular si no tiene celular el agente de la solicitud, que es otra persona
   * @param otroSinCelular el número de la solicitud de «otroAutorizado», si no tiene celular; si
   *     no, null
   * @param otroHoras sus horas
   * @param horasExtra si es una cobertura por horas (D121): se registra a mano solo mientras dura
   * @param inicio cuándo empieza lo que le toca en ese puesto; en una cobertura, sus horas
   * @param fin cuándo termina
   * @param leTocaSuTurno si es una cobertura por horas en la sede donde acaba de trabajar y a esta
   *     hora ya va primero su propio turno: no se registra a mano (D273), ni otra vez si se anula
   * @param suTurno cuándo empieza su propio turno, si es una de esas coberturas y falta marcarla
   */
  public record FilaPuesto(
      long relevoId,
      String estado,
      Double distanciaM,
      String validadoHora,
      String validadoPor,
      short sedeId,
      String sedeCodigo,
      String sedeNombre,
      short zonaId,
      String zona,
      int radioM,
      double sedeLatitud,
      double sedeLongitud,
      long agenteId,
      String agente,
      boolean conArma,
      Lectura lectura,
      Lectura confiable,
      Long solicitudId,
      String solicitudTipo,
      String solicitudEstado,
      String solicitudAgente,
      Integer solicitudHoras,
      String solicitudOrigen,
      String solicitudPor,
      Integer solicitudMinutos,
      boolean solicitudLlegada,
      Instant solicitudCuentaDesde,
      Long solicitudPorId,
      Instant solicitudSuTurno,
      String otroAutorizado,
      boolean faltaQueMarque,
      String coberturaTipo,
      String coberturaAgente,
      String enApoyoA,
      String excepcionMotivo,
      Long retenEnvioId,
      String retenAgente,
      String retenPor,
      Integer retenMinutos,
      Celular celular,
      Equipos equipos,
      boolean sinCelular,
      boolean sinApp,
      boolean solicitudSinCelular,
      Long otroSinCelular,
      Integer otroHoras,
      boolean horasExtra,
      Instant inicio,
      Instant fin,
      boolean leTocaSuTurno,
      Instant suTurno) {}

  /**
   * Estado del celular registrado del agente, tal como lo informó su app (F2.2).
   *
   * @param minutos hace cuántos minutos lo informó (null si nunca)
   */
  public record Celular(
      Boolean gpsActivo, String permiso, Boolean ahorroBateria, String version, Integer minutos) {}

  /** Último relevo de equipos del puesto (D51, D70). */
  public record Equipos(
      List<String> faltantes, boolean arma, String comentario, String agente, String hora) {}

  /** Retén enviado a un puesto (D76): cubre el puesto recién cuando se confirma su llegada. */
  public record EnvioReten(
      long id,
      long relevoId,
      long asignacionId,
      long agenteId,
      String agente,
      short sedeId,
      String estado,
      Instant enviadoEn) {}

  /** Un puesto, para decidir una acción sobre él. */
  public record Relevo(
      long id,
      long asignacionId,
      String estado,
      LocalDate fechaOperativa,
      String turno,
      short sedeId,
      String sedeCodigo,
      String sedeNombre,
      short zonaId,
      double sedeLatitud,
      double sedeLongitud,
      int radioM,
      long titularId,
      String titular) {}

  /** Una lectura de ubicación tal como llegó (nunca se modifica). */
  public record Lectura(
      long id,
      double latitud,
      double longitud,
      double precisionM,
      Instant horaCelular,
      boolean bajaConfianza,
      boolean saltoImposible,
      boolean horaFutura,
      long edadSegundos,
      boolean simulada,
      String proveedor) {

    /** Nunca vale una lectura dudosa ni una que el celular marcó como simulada (F2.2). */
    public boolean confiable() {
      return !bajaConfianza && !saltoImposible && !horaFutura && !simulada;
    }

    /**
     * D246: la tomó la red (Wi-Fi o antenas) y no el GPS: es una ubicación aproximada. Las del
     * simulador de la PC de pruebas no traen proveedor y cuentan como del GPS.
     */
    public boolean aproximada() {
      return proveedor != null && !ServicioUbicacion.PROVEEDOR_GPS.equals(proveedor);
    }
  }

  /**
   * Una solicitud de doble turno o de cambio de sede.
   *
   * @param cuentaDesde desde cuándo se cuentan las horas de un doble turno; null = desde que empezó
   *     el turno (D273)
   * @param terminoHora a qué hora terminó un doble turno y el puesto volvió a pendiente, o null
   * @param cubrio si el doble turno llegó a cubrir el puesto: el agente lo marcó
   * @param fueAutorizada si alguien autorizó ese doble turno, aunque después quedara sin efecto
   * @param laCerroOtro si quedó sin efecto porque otro agente marcó su doble turno en ese puesto:
   *     la cerró el sistema, no quien figura como responsable
   * @param sinCelular si el agente no tiene celular: su doble turno lo registra el operador (D275)
   */
  public record Solicitud(
      long id,
      String tipo,
      long relevoId,
      short sedeId,
      String sedeNombre,
      short zonaId,
      String zona,
      LocalDate fechaOperativa,
      String turno,
      long agenteId,
      String agente,
      Integer horas,
      Short sedeOrigenId,
      String sedeOrigen,
      Long relevoOrigenId,
      String motivo,
      String estado,
      long solicitadoPorId,
      String solicitadoPor,
      String solicitadoHora,
      int minutos,
      String resueltoPor,
      String resueltoHora,
      boolean urgente,
      String motivoResolucion,
      String llegadaHora,
      Double llegadaDistanciaM,
      Instant cuentaDesde,
      String terminoHora,
      boolean cubrio,
      boolean fueAutorizada,
      boolean laCerroOtro,
      boolean sinCelular) {}

  /** Agente que puede cubrir un puesto (doble turno, retén o cambio de sede). */
  public record Opcion(long id, long agenteId, String agente, String detalle) {}

  /** A qué geocerca debe estar un agente en un momento dado (o ninguna). */
  public record Objetivo(
      short sedeId, String sedeNombre, double latitud, double longitud, int radioM) {}

  /**
   * Un doble turno autorizado que el agente todavía no marca (D273). Mientras tanto no cubre el
   * puesto.
   *
   * @param autorizoId quién lo autorizó
   * @param bitacoraId el registro de esa autorización
   * @param autorizadoEn cuándo: solo vale una ubicación recibida después
   * @param fin a qué hora terminan sus horas
   * @param sede la geocerca donde tiene que tocar «Reportar mi llegada»
   */
  public record DoblePorMarcar(
      long solicitudId,
      long relevoId,
      int horas,
      long autorizoId,
      long bitacoraId,
      Instant autorizadoEn,
      Instant fin,
      Objetivo sede) {}

  /**
   * Una cobertura por horas (D121) en la misma sede donde el agente acaba de trabajar y que todavía
   * no marca ({@link DobleTurno#COBERTURA_SIN_MARCAR}).
   *
   * @param fin a qué hora terminan sus horas
   * @param sede la geocerca donde tiene que tocar «Reportar mi llegada»
   */
  public record CoberturaPorMarcar(long relevoId, Instant fin, Objetivo sede) {}

  /** Un doble turno autorizado que nadie marcó y quedó sin efecto (D273). */
  public record SinMarcar(long solicitudId, String agente) {}

  /**
   * Un doble turno del turno que ya terminó, para contar quién cubrió y hasta cuándo.
   *
   * @param relevoId el puesto que cubrió; null si era una plaza sin asignar (D121)
   * @param anulado si terminó porque su autorización se anuló en la bitácora, o si se anuló su
   *     ingreso a mano a una plaza sin asignar (D275): no se paga
   * @param aManoId su ingreso a mano; null si lo marcó con su app o si se anuló (D275)
   */
  public record DobleTerminado(
      short sedeId,
      Long relevoId,
      String agente,
      String desde,
      String hasta,
      int horas,
      boolean anulado,
      Long aManoId) {}

  /**
   * Un doble turno autorizado que el sistema tiene que cerrar: nadie lo marcó y ya no se puede, o
   * se marcó y sus horas terminaron (D273).
   *
   * @param puestoDe el titular del puesto
   * @param marcadoEn cuándo lo marcó el agente; null si no lo marcó
   * @param termina a qué hora terminan sus horas
   * @param anulado si el registro de la autorización se anuló en la bitácora
   * @param puestoCubierto si el puesto ya no está pendiente
   */
  public record DoblePorCerrar(
      long solicitudId,
      long relevoId,
      short sedeId,
      String agente,
      String puestoDe,
      int horas,
      Instant marcadoEn,
      Instant termina,
      boolean anulado,
      boolean puestoCubierto) {}

  /**
   * Una cobertura por horas (D121) cuyo agente llegó y cuyas horas terminaron antes que el turno.
   *
   * @param desde cuándo llegó
   * @param hasta a qué hora terminaron sus horas
   */
  public record CoberturaPorCerrar(
      long asignacionId,
      long relevoId,
      short sedeId,
      String agente,
      int horas,
      Instant desde,
      Instant hasta) {}

  /**
   * Un agente con turno en este momento, la sede contra la que se mide (null para el retén en
   * espera) y su última lectura tomada dentro de ese turno (null si todavía no hay ninguna).
   *
   * @param tipo TITULAR, RETEN o DOBLE_TURNO (ya marcado, sin asignación; hallazgo 303)
   * @param confiable su última lectura CONFIABLE de ese turno (hallazgo 223); puede ser la misma
   * @param app lo que se sabe de su app, para decir por qué no manda su ubicación (hallazgo 300)
   * @param puestoCubierto no vino y otra persona ya cubre su puesto: no se espera su ubicación
   * @param sinCelular está marcado «No tiene celular» (D275): no manda su ubicación
   */
  public record AgenteEnTurno(
      long agenteId,
      String agente,
      String tipo,
      String zona,
      Short sedeId,
      String sedeCodigo,
      String sedeNombre,
      Double sedeLatitud,
      Double sedeLongitud,
      Integer radioM,
      Lectura lectura,
      Lectura confiable,
      MotivoSinUbicacion.SuApp app,
      boolean puestoCubierto,
      boolean sinCelular) {

    /** De un agente sin la marca «No tiene celular». */
    public AgenteEnTurno(
        long agenteId,
        String agente,
        String tipo,
        String zona,
        Short sedeId,
        String sedeCodigo,
        String sedeNombre,
        Double sedeLatitud,
        Double sedeLongitud,
        Integer radioM,
        Lectura lectura,
        Lectura confiable,
        MotivoSinUbicacion.SuApp app,
        boolean puestoCubierto) {
      this(
          agenteId,
          agente,
          tipo,
          zona,
          sedeId,
          sedeCodigo,
          sedeNombre,
          sedeLatitud,
          sedeLongitud,
          radioM,
          lectura,
          confiable,
          app,
          puestoCubierto,
          false);
    }
  }

  private final JdbcClient jdbc;
  private final Turnos turnos;

  public OperacionRepositorio(JdbcClient jdbc, Turnos turnos) {
    this.jdbc = jdbc;
    this.turnos = turnos;
  }

  // ------------------------------------------------------------------ utilidades

  static Double decimal(ResultSet rs, String columna) throws SQLException {
    BigDecimal b = rs.getBigDecimal(columna);
    return b == null ? null : b.doubleValue();
  }

  static Instant instante(ResultSet rs, String columna) throws SQLException {
    OffsetDateTime o = rs.getObject(columna, OffsetDateTime.class);
    return o == null ? null : o.toInstant();
  }

  private static OffsetDateTime utc(Instant i) {
    return OffsetDateTime.ofInstant(i, java.time.ZoneOffset.UTC);
  }

  static Integer entero(ResultSet rs, String columna) throws SQLException {
    int v = rs.getInt(columna);
    return rs.wasNull() ? null : v;
  }

  static Long largo(ResultSet rs, String columna) throws SQLException {
    long v = rs.getLong(columna);
    return rs.wasNull() ? null : v;
  }

  public int configEntero(String nombre, int porDefecto) {
    return jdbc.sql("SELECT valor FROM configuracion WHERE clave = :c")
        .param("c", nombre)
        .query(String.class)
        .optional()
        .map(Integer::parseInt)
        .orElse(porDefecto);
  }

  public double configDecimal(String nombre, double porDefecto) {
    return jdbc.sql("SELECT valor FROM configuracion WHERE clave = :c")
        .param("c", nombre)
        .query(String.class)
        .optional()
        .map(Double::parseDouble)
        .orElse(porDefecto);
  }

  /** Parámetros de GPS vigentes (los edita el administrador en Configuración). */
  public ReglasGps.Parametros parametrosGps() {
    ReglasGps.Parametros d = ReglasGps.Parametros.porDefecto();
    return new ReglasGps.Parametros(
        configDecimal("gps.factor_transito", d.factorTransito()),
        configEntero("gps.sin_senal_min", d.sinSenalMin()),
        configDecimal("gps.precision_max_m", d.precisionMaxM()),
        configEntero("gps.lecturas_fuera_alerta", d.lecturasFueraParaAlerta()),
        configDecimal("gps.velocidad_max_kmh", d.velocidadMaxKmh()),
        configEntero("gps.hora_futura_max_min", d.horaFuturaMaxMin()),
        configEntero("gps.lectura_tardia_min", d.lecturaTardiaMin()));
  }

  // ------------------------------------------------------------------ puestos

  /** Crea el registro de relevo de cada puesto programado del turno (si aún no existe). */
  public int crearRelevosDelTurno(LocalDate fecha, String turno) {
    return jdbc.sql(
            """
            INSERT INTO relevo (asignacion_id, sede_id, fecha_operativa, turno)
            SELECT a.id, a.sede_id, a.fecha_operativa, a.turno FROM asignacion a
             WHERE a.tipo = 'TITULAR' AND a.estado <> 'CANCELADA'
               AND a.fecha_operativa = :f AND a.turno = :t
            ON CONFLICT (asignacion_id) DO NOTHING
            """)
        .param("f", fecha)
        .param("t", turno)
        .update();
  }

  /** Los campos de una lectura (tabla «l»), con esa letra delante del nombre de cada columna. */
  private static String camposLectura(String letra) {
    return ("l.id AS X_id, l.latitud AS X_lat, l.longitud AS X_lon, l.precision_m AS X_prec,"
            + " coalesce(l.hora_toma, l.hora_celular) AS X_hora, l.baja_confianza AS X_baja,"
            + " l.salto_imposible AS X_salto,"
            + " l.hora_futura AS X_futura, coalesce(l.simulada, false) AS X_sim,"
            + " l.proveedor AS X_prov,"
            + " floor(extract(epoch FROM now() - coalesce(l.hora_toma, l.hora_celular)))::bigint"
            + " AS X_edad")
        .replace("X_", letra + "_");
  }

  private static final String CAMPOS_LECTURA = camposLectura("l");

  /**
   * Hallazgo 223: los mismos campos para la última lectura CONFIABLE del turno (letra «c»), que va
   * en la misma fila que la última de cualquier calidad.
   */
  private static final String CAMPOS_CONFIABLE = camposLectura("c");

  /**
   * Lo que hace confiable a una lectura de la tabla «l»: lo mismo que {@link Lectura#confiable}.
   */
  private static final String ES_CONFIABLE =
      "NOT l.baja_confianza AND NOT l.salto_imposible AND NOT l.hora_futura"
          + " AND NOT coalesce(l.simulada, false)";

  static Lectura leerLectura(ResultSet rs) throws SQLException {
    return leerLectura(rs, "l");
  }

  static Lectura leerLectura(ResultSet rs, String letra) throws SQLException {
    Long id = largo(rs, letra + "_id");
    if (id == null) {
      return null;
    }
    return new Lectura(
        id,
        rs.getBigDecimal(letra + "_lat").doubleValue(),
        rs.getBigDecimal(letra + "_lon").doubleValue(),
        rs.getBigDecimal(letra + "_prec").doubleValue(),
        instante(rs, letra + "_hora"),
        rs.getBoolean(letra + "_baja"),
        rs.getBoolean(letra + "_salto"),
        rs.getBoolean(letra + "_futura"),
        rs.getLong(letra + "_edad"),
        rs.getBoolean(letra + "_sim"),
        rs.getString(letra + "_prov"));
  }

  /** Si está marcado «No tiene celular» y no tiene la app activa (D275). */
  public boolean sinCelular(long agenteId) {
    return jdbc.sql("SELECT sin_celular(:a)").param("a", agenteId).query(Boolean.class).single();
  }

  /** Todos los puestos de un turno (de una zona, si zona no es null). */
  public List<FilaPuesto> puestos(LocalDate fecha, String turno, Short zona) {
    return jdbc.sql(
            """
            SELECT r.id, r.estado, r.distancia_m,
                   to_char(r.validado_en AT TIME ZONE 'America/Lima', 'HH24:MI') AS validado_hora,
                   coalesce(uv.usuario, CASE WHEN r.validado_por_sistema THEN 'sistema (app)' END)
                     AS validado_por,
                   s.id AS sede_id, s.codigo AS sede_codigo, s.nombre AS sede_nombre,
                   s.zona_id, z.codigo AS zona, s.radio_m, s.latitud AS s_lat, s.longitud AS s_lon,
                   ag.id AS agente_id, ag.apellidos || ', ' || ag.nombres AS agente, ag.con_arma,
                   lu.*, lc.*,
                   so.id AS so_id, so.tipo AS so_tipo, so.estado AS so_estado,
                   sag.apellidos || ', ' || sag.nombres AS so_agente, so.horas AS so_horas,
                   sor.nombre AS so_origen, sus.usuario AS so_por,
                   floor(extract(epoch FROM now() - so.solicitado_en) / 60)::int AS so_minutos,
                   (so.llegada_en IS NOT NULL) AS so_llegada,
                   so.cuenta_desde AS so_cuenta_desde, so.solicitado_por AS so_por_id,
                   CASE WHEN so.tipo = 'DOBLE_TURNO' THEN (
                     SELECT min(p.inicio) FROM asignacion p
                      WHERE p.agente_id = so.agente_id AND p.estado <> 'CANCELADA'
                        AND p.inicio > greatest(a.inicio, now())) END AS so_su_turno,
                   otro.agente AS otro_autorizado,
                   -- Solo mientras le sale el botón: ni pasadas sus horas ni cerca de su turno.
                   r.estado = 'PENDIENTE' AND a.fin > now() AND %s
                     AND (a.inicio > now() OR NOT %s) AS falta_que_marque,
                   co.tipo AS co_tipo, cag.apellidos || ', ' || cag.nombres AS co_agente,
                   ap.nombre AS en_apoyo_a, ex.motivo AS excepcion,
                   er.id AS er_id, erg.apellidos || ', ' || erg.nombres AS er_agente,
                   eru.usuario AS er_por,
                   floor(extract(epoch FROM now() - er.enviado_en) / 60)::int AS er_minutos,
                   dv.id AS dv_id, dv.gps_activo AS dv_gps, dv.permiso_ubicacion AS dv_permiso,
                   dv.ahorro_bateria AS dv_ahorro, dv.app_version AS dv_version,
                   floor(extract(epoch FROM now() - dv.estado_en) / 60)::int AS dv_minutos,
                   eq.faltantes AS eq_faltantes, eq.arma AS eq_arma, eq.comentario AS eq_comentario,
                   eqa.apellidos || ', ' || eqa.nombres AS eq_agente,
                   to_char(eq.hora_recepcion AT TIME ZONE 'America/Lima', 'HH24:MI') AS eq_hora,
                   %s AS sin_celular, dv.id IS NULL AS sin_app,
                   sin_celular(so.agente_id) AS so_sin_celular,
                   CASE WHEN sin_celular(otro.agente_id) THEN otro.id END AS otro_sin_celular,
                   otro.horas AS otro_horas,
                   EXISTS (SELECT 1 FROM cobertura c WHERE c.asignacion_id = a.id
                              AND c.horas IS NOT NULL) AS horas_extra,
                   a.inicio AS a_inicio, a.fin AS a_fin,
                   r.estado IN ('PENDIENTE', 'VALIDADO') AND a.inicio <= now() AND a.fin > now()
                     AND %s AND %s AS le_toca_su_turno,
                   CASE WHEN r.estado = 'PENDIENTE' AND %s THEN (
                     SELECT min(p.inicio) FROM asignacion p
                      WHERE p.agente_id = a.agente_id AND p.estado <> 'CANCELADA'
                        AND p.inicio > greatest(a.inicio, now())) END AS a_su_turno
              FROM relevo r
              JOIN asignacion a ON a.id = r.asignacion_id
              JOIN agente ag ON ag.id = a.agente_id
              JOIN sede s ON s.id = r.sede_id
              JOIN zona z ON z.id = s.zona_id
              LEFT JOIN usuario uv ON uv.id = r.validado_por
              -- Desde cuándo cuentan sus ubicaciones para este turno (D265). Se calcula una sola
              -- vez por puesto (OFFSET 0), no una por cada lectura.
              CROSS JOIN LATERAL (SELECT ubicaciones_desde(a.id) AS hora OFFSET 0) desde
              -- Solo la última lectura de ESTE turno (hallazgo 105, regla 8), como el mapa. Una
              -- con la hora del celular adelantada no tapa a las reales (hallazgo 151).
              LEFT JOIN LATERAL (
                SELECT %s FROM lectura_ubicacion l
                 WHERE l.agente_id = ag.id
                   AND l.hora_recepcion >= desde.hora
                   AND coalesce(l.hora_toma, l.hora_celular) BETWEEN desde.hora AND a.fin
                   AND NOT l.hora_futura
                 ORDER BY coalesce(l.hora_toma, l.hora_celular) DESC LIMIT 1) lu ON true
              -- Hallazgo 223: además, la última CONFIABLE de este turno. Con ella se decide el
              -- estado; una más nueva pero imprecisa ya no hace «saltar» al agente.
              LEFT JOIN LATERAL (
                SELECT %s FROM lectura_ubicacion l
                 WHERE l.agente_id = ag.id
                   AND l.hora_recepcion >= desde.hora
                   AND coalesce(l.hora_toma, l.hora_celular) BETWEEN desde.hora AND a.fin
                   AND %s
                 ORDER BY coalesce(l.hora_toma, l.hora_celular) DESC LIMIT 1) lc ON true
              LEFT JOIN LATERAL (
                SELECT * FROM solicitud x WHERE x.relevo_id = r.id
                   AND x.estado IN ('PENDIENTE','AUTORIZADA') AND x.termino_en IS NULL
                 ORDER BY x.id DESC LIMIT 1) so ON true
              LEFT JOIN agente sag ON sag.id = so.agente_id
              -- D273: el autorizado que todavía no marcó, cuando ya se pidió a otro.
              LEFT JOIN LATERAL (
                SELECT g.apellidos || ', ' || g.nombres AS agente, y.agente_id, y.id, y.horas
                  FROM solicitud y JOIN agente g ON g.id = y.agente_id
                 WHERE y.relevo_id = r.id AND r.estado = 'PENDIENTE' AND y.id <> so.id
                   AND y.tipo = 'DOBLE_TURNO' AND y.estado = 'AUTORIZADA' AND y.termino_en IS NULL
                   AND NOT EXISTS (SELECT 1 FROM contingencia k WHERE k.solicitud_id = y.id)
                   AND (a.inicio > now() OR NOT %s)
                 LIMIT 1) otro ON true
              LEFT JOIN sede sor ON sor.id = so.sede_origen_id
              LEFT JOIN usuario sus ON sus.id = so.solicitado_por
              -- Solo la que cubre el puesto AHORA: si ya terminó un doble turno puede haber otra
              -- anterior (D273), y el puesto saldría dos veces.
              LEFT JOIN LATERAL (
                SELECT k.tipo, k.agente_que_cubre_id FROM contingencia k
                 WHERE k.relevo_id = r.id AND r.estado IN ('CUBIERTO_DOBLE_TURNO', 'CUBIERTO_RETEN')
                 ORDER BY k.id DESC LIMIT 1) co ON true
              LEFT JOIN agente cag ON cag.id = co.agente_que_cubre_id
              LEFT JOIN LATERAL (
                SELECT sd.nombre FROM solicitud y JOIN sede sd ON sd.id = y.sede_id
                 WHERE y.relevo_origen_id = r.id AND y.estado = 'AUTORIZADA'
                   AND cambio_vigente(y) LIMIT 1) ap ON true
              LEFT JOIN excepcion_relevo ex ON ex.relevo_id = r.id
              LEFT JOIN envio_reten er ON er.relevo_id = r.id AND er.estado = 'EN_CAMINO'
              LEFT JOIN agente erg ON erg.id = er.agente_id
              LEFT JOIN usuario eru ON eru.id = er.enviado_por
              LEFT JOIN app_dispositivo dv ON dv.agente_id = ag.id AND dv.revocado_en IS NULL
              LEFT JOIN LATERAL (
                SELECT q.faltantes, q.arma, q.comentario, q.agente_id, q.hora_recepcion
                  FROM relevo_equipos q WHERE q.relevo_id = r.id
                 ORDER BY q.id DESC LIMIT 1) eq ON true
              LEFT JOIN agente eqa ON eqa.id = eq.agente_id
             WHERE r.fecha_operativa = :f AND r.turno = :t AND a.estado <> 'CANCELADA'
               -- Una cobertura por horas (D121) que ya terminó no ocupa la plaza (D273).
               AND a.termino_en IS NULL
               AND (CAST(:z AS smallint) IS NULL OR s.zona_id = CAST(:z AS smallint))
             ORDER BY s.codigo, ag.apellidos, ag.nombres
            """
                .formatted(
                    DobleTurno.COBERTURA_SIN_MARCAR,
                    DobleTurno.leTocaSuTurno("a.agente_id"),
                    IngresoAManoRepositorio.SIN_CELULAR,
                    DobleTurno.COBERTURA_EN_SU_SEDE,
                    DobleTurno.leTocaSuTurno("a.agente_id"),
                    DobleTurno.COBERTURA_SIN_MARCAR,
                    CAMPOS_LECTURA,
                    CAMPOS_CONFIABLE,
                    ES_CONFIABLE,
                    DobleTurno.leTocaSuTurno("y.agente_id")))
        .param("f", fecha)
        .param("t", turno)
        .param("z", zona, Types.SMALLINT)
        .query(
            (rs, n) ->
                new FilaPuesto(
                    rs.getLong("id"),
                    rs.getString("estado"),
                    decimal(rs, "distancia_m"),
                    rs.getString("validado_hora"),
                    rs.getString("validado_por"),
                    rs.getShort("sede_id"),
                    rs.getString("sede_codigo"),
                    rs.getString("sede_nombre"),
                    rs.getShort("zona_id"),
                    rs.getString("zona"),
                    rs.getInt("radio_m"),
                    rs.getBigDecimal("s_lat").doubleValue(),
                    rs.getBigDecimal("s_lon").doubleValue(),
                    rs.getLong("agente_id"),
                    rs.getString("agente"),
                    rs.getBoolean("con_arma"),
                    leerLectura(rs),
                    leerLectura(rs, "c"),
                    largo(rs, "so_id"),
                    rs.getString("so_tipo"),
                    rs.getString("so_estado"),
                    rs.getString("so_agente"),
                    entero(rs, "so_horas"),
                    rs.getString("so_origen"),
                    rs.getString("so_por"),
                    entero(rs, "so_minutos"),
                    rs.getBoolean("so_llegada"),
                    instante(rs, "so_cuenta_desde"),
                    largo(rs, "so_por_id"),
                    instante(rs, "so_su_turno"),
                    rs.getString("otro_autorizado"),
                    rs.getBoolean("falta_que_marque"),
                    rs.getString("co_tipo"),
                    rs.getString("co_agente"),
                    rs.getString("en_apoyo_a"),
                    rs.getString("excepcion"),
                    largo(rs, "er_id"),
                    rs.getString("er_agente"),
                    rs.getString("er_por"),
                    entero(rs, "er_minutos"),
                    leerCelular(rs),
                    leerEquipos(rs),
                    rs.getBoolean("sin_celular"),
                    rs.getBoolean("sin_app"),
                    rs.getBoolean("so_sin_celular"),
                    largo(rs, "otro_sin_celular"),
                    entero(rs, "otro_horas"),
                    rs.getBoolean("horas_extra"),
                    instante(rs, "a_inicio"),
                    instante(rs, "a_fin"),
                    rs.getBoolean("le_toca_su_turno"),
                    instante(rs, "a_su_turno")))
        .list();
  }

  private static Boolean booleano(ResultSet rs, String columna) throws SQLException {
    boolean v = rs.getBoolean(columna);
    return rs.wasNull() ? null : v;
  }

  private static Celular leerCelular(ResultSet rs) throws SQLException {
    if (largo(rs, "dv_id") == null) {
      return null;
    }
    return new Celular(
        booleano(rs, "dv_gps"),
        rs.getString("dv_permiso"),
        booleano(rs, "dv_ahorro"),
        rs.getString("dv_version"),
        entero(rs, "dv_minutos"));
  }

  private static Equipos leerEquipos(ResultSet rs) throws SQLException {
    java.sql.Array faltantes = rs.getArray("eq_faltantes");
    if (faltantes == null) {
      return null;
    }
    return new Equipos(
        List.of((String[]) faltantes.getArray()),
        rs.getBoolean("eq_arma"),
        rs.getString("eq_comentario"),
        rs.getString("eq_agente"),
        rs.getString("eq_hora"));
  }

  /** Sede activa (para mostrar también las que no tienen puestos en el turno). */
  public record SedeFila(
      short id,
      String codigo,
      String nombre,
      String zona,
      int radioM,
      int pideDiurno,
      int pideNocturno) {}

  /**
   * Supervisores en servicio en un día y turno (D59): los vigentes de ese turno que ese día
   * trabajan. Si su semana no dice nada de ese día, vale su descanso habitual.
   */
  public List<String> supervisoresEnServicio(LocalDate fecha, String turno) {
    return jdbc.sql(
            """
            SELECT p.apellidos || ', ' || p.nombres AS nombre
              FROM supervisor p
              LEFT JOIN supervisor_dia d ON d.supervisor_id = p.id AND d.fecha = :f
             WHERE p.activo AND p.turno = :t
               AND coalesce(d.trabaja, NOT (CAST(extract(isodow FROM CAST(:f AS date)) AS smallint)
                                            = ANY (p.descansos)))
             ORDER BY 1
            """)
        .param("f", fecha)
        .param("t", turno)
        .query(String.class)
        .list();
  }

  /** Sedes activas (de una zona, si zona no es null). */
  public List<SedeFila> sedes(Short zona) {
    return jdbc.sql(
            """
            SELECT s.id, s.codigo, s.nombre, z.codigo AS zona, s.radio_m,
                   s.dot_diurno_con_arma + s.dot_diurno_sin_arma AS pide_diurno,
                   s.dot_nocturno_con_arma + s.dot_nocturno_sin_arma AS pide_nocturno
              FROM sede s
              JOIN zona z ON z.id = s.zona_id
             WHERE s.activa AND (CAST(:z AS smallint) IS NULL OR s.zona_id = CAST(:z AS smallint))
             ORDER BY s.codigo
            """)
        .param("z", zona, Types.SMALLINT)
        .query(
            (rs, n) ->
                new SedeFila(
                    rs.getShort("id"),
                    rs.getString("codigo"),
                    rs.getString("nombre"),
                    rs.getString("zona"),
                    rs.getInt("radio_m"),
                    rs.getInt("pide_diurno"),
                    rs.getInt("pide_nocturno")))
        .list();
  }

  public Optional<Relevo> relevo(long id) {
    return jdbc.sql(
            """
            SELECT r.id, r.asignacion_id, r.estado, r.fecha_operativa, r.turno,
                   s.id AS sede_id, s.codigo, s.nombre, s.zona_id, s.latitud, s.longitud, s.radio_m,
                   ag.id AS agente_id, ag.apellidos || ', ' || ag.nombres AS agente
              FROM relevo r JOIN asignacion a ON a.id = r.asignacion_id
              JOIN agente ag ON ag.id = a.agente_id JOIN sede s ON s.id = r.sede_id
             WHERE r.id = :id AND a.estado <> 'CANCELADA' AND a.termino_en IS NULL
            """)
        .param("id", id)
        .query(
            (rs, n) ->
                new Relevo(
                    rs.getLong("id"),
                    rs.getLong("asignacion_id"),
                    rs.getString("estado"),
                    rs.getObject("fecha_operativa", LocalDate.class),
                    rs.getString("turno"),
                    rs.getShort("sede_id"),
                    rs.getString("codigo"),
                    rs.getString("nombre"),
                    rs.getShort("zona_id"),
                    rs.getBigDecimal("latitud").doubleValue(),
                    rs.getBigDecimal("longitud").doubleValue(),
                    rs.getInt("radio_m"),
                    rs.getLong("agente_id"),
                    rs.getString("agente")))
        .optional();
  }

  /**
   * Última lectura del agente (la más reciente según la hora del celular). Una con la hora del
   * celular adelantada no cuenta como la última: taparía a las reales durante horas (hallazgo 151).
   */
  public Optional<Lectura> ultimaLectura(long agenteId) {
    return jdbc.sql(
            "SELECT "
                + CAMPOS_LECTURA
                + " FROM lectura_ubicacion l WHERE l.agente_id = :a AND NOT l.hora_futura"
                + " ORDER BY coalesce(l.hora_toma, l.hora_celular) DESC LIMIT 1")
        .param("a", agenteId)
        .query((rs, n) -> leerLectura(rs))
        .optional();
  }

  /**
   * Marca un puesto como validado o cubierto. Solo si sigue PENDIENTE: si otra persona lo resolvió
   * un instante antes, no cambia nada y devuelve 0.
   */
  public int cerrarPuesto(
      long relevoId,
      String estado,
      Long lecturaId,
      Double distanciaM,
      Integer fase,
      long usuarioId) {
    return jdbc.sql(
            """
            UPDATE relevo SET estado = :e, lectura_id = :l, distancia_m = :d,
                   fase_al_validar = :f, validado_por = :u, validado_en = now(),
                   version = version + 1
             WHERE id = :id AND estado = 'PENDIENTE'
            """)
        .param("e", estado)
        .param("l", lecturaId, Types.BIGINT)
        .param("d", distanciaM, Types.NUMERIC)
        .param("f", fase, Types.SMALLINT)
        .param("u", usuarioId)
        .param("id", relevoId)
        .update();
  }

  public void registrarExcepcion(
      long relevoId, String motivo, long usuarioId, Double distanciaM, Long lecturaId) {
    jdbc.sql(
            """
            INSERT INTO excepcion_relevo (relevo_id, motivo, operador_id, distancia_m, lectura_id)
            VALUES (:r, :m, :u, :d, :l)
            """)
        .param("r", relevoId)
        .param("m", motivo)
        .param("u", usuarioId)
        .param("d", distanciaM, Types.NUMERIC)
        .param("l", lecturaId, Types.BIGINT)
        .update();
  }

  // ------------------------------------------------------------------ opciones para cubrir

  /**
   * Quienes trabajaron en la sede el turno anterior y hoy no tienen puesto: pueden quedarse.
   * También quien ya se quedó unas horas y las terminó (D273). Avisa quién no tiene la app
   * registrada: el doble turno lo tiene que marcar él mismo con su celular, salvo quien está
   * marcado «No tiene celular», que lo registra el operador (D275).
   */
  public List<Opcion> salientes(
      short sedeId, LocalDate fechaAnterior, String turnoAnterior, LocalDate fecha, String turno) {
    return jdbc.sql(
            """
            SELECT a.id, ag.id AS agente_id, ag.apellidos || ', ' || ag.nombres AS agente,
                   EXISTS (SELECT 1 FROM app_dispositivo d WHERE d.agente_id = ag.id
                              AND d.revocado_en IS NULL) AS con_app,
                   sin_celular(ag.id) AS sin_celular
              FROM asignacion a JOIN agente ag ON ag.id = a.agente_id
             WHERE a.tipo = 'TITULAR' AND a.estado <> 'CANCELADA' AND ag.activo
               AND a.sede_id = :s AND a.fecha_operativa = :fa AND a.turno = :ta
               AND NOT EXISTS (SELECT 1 FROM asignacion b WHERE b.agente_id = ag.id
                                  AND b.estado <> 'CANCELADA' AND b.termino_en IS NULL
                                  AND b.fecha_operativa = :f AND b.turno = :t)
               AND NOT EXISTS (SELECT 1 FROM solicitud x WHERE x.agente_id = ag.id
                                  AND x.fecha_operativa = :f AND x.turno = :t
                                  AND x.estado IN ('PENDIENTE','AUTORIZADA')
                                  AND x.termino_en IS NULL)
             ORDER BY ag.apellidos, ag.nombres
            """)
        .param("s", sedeId)
        .param("fa", fechaAnterior)
        .param("ta", turnoAnterior)
        .param("f", fecha)
        .param("t", turno)
        .query(
            (rs, n) ->
                new Opcion(
                    rs.getLong("id"),
                    rs.getLong("agente_id"),
                    rs.getString("agente"),
                    "Salió de esta sede el turno anterior"
                        + (rs.getBoolean("sin_celular")
                            ? " · No tiene celular: lo registras tú"
                            : rs.getBoolean("con_app") ? "" : " · SIN APP: no podrá marcar")))
        .list();
  }

  /** Retenes de la zona y del turno que aún no fueron enviados a ninguna sede. */
  public List<Opcion> retenesDisponibles(short zonaId, LocalDate fecha, String turno) {
    return jdbc.sql(
            """
            SELECT a.id, ag.id AS agente_id, ag.apellidos || ', ' || ag.nombres AS agente,
                   sin_celular(ag.id) AS sin_celular
              FROM asignacion a JOIN agente ag ON ag.id = a.agente_id
             WHERE a.tipo = 'RETEN' AND a.estado = 'PROGRAMADA' AND ag.activo
               AND a.zona_id = :z AND a.fecha_operativa = :f AND a.turno = :t
             ORDER BY ag.apellidos, ag.nombres
            """)
        .param("z", zonaId)
        .param("f", fecha)
        .param("t", turno)
        .query(
            (rs, n) ->
                new Opcion(
                    rs.getLong("id"),
                    rs.getLong("agente_id"),
                    rs.getString("agente"),
                    "Retén de la zona"
                        + (rs.getBoolean("sin_celular")
                            ? " · NO TIENE CELULAR: no se puede enviar"
                            : "")))
        .list();
  }

  /**
   * Agentes ya validados en OTRA sede que pueden salir en apoyo: su sede se queda con al menos otro
   * agente y no están en otro cambio de sede. Si zona no es null, solo de esa zona. Tampoco quien
   * está en una cobertura por horas: el cambio de sede no tiene hora de fin y se le seguiría el
   * turno completo (hallazgo 306).
   */
  public List<Opcion> candidatosCambio(
      long relevoDestino, LocalDate fecha, String turno, short sedeDestino, Short zona) {
    return jdbc.sql(
            """
            SELECT r.id, ag.id AS agente_id, ag.apellidos || ', ' || ag.nombres AS agente,
                   s.nombre AS sede, z.nombre AS zona, sin_celular(ag.id) AS sin_celular
              FROM relevo r JOIN asignacion a ON a.id = r.asignacion_id
              JOIN agente ag ON ag.id = a.agente_id JOIN sede s ON s.id = r.sede_id
              JOIN zona z ON z.id = s.zona_id
             WHERE r.fecha_operativa = :f AND r.turno = :t AND r.sede_id <> :sd AND r.id <> :rd
               AND r.estado IN ('VALIDADO','VALIDADO_CON_EXCEPCION')
               AND (CAST(:z AS smallint) IS NULL OR s.zona_id = CAST(:z AS smallint))
               AND agentes_que_quedan(r.sede_id, r.fecha_operativa, r.turno, r.id) >= 1
               AND NOT EXISTS (SELECT 1 FROM cobertura c
                                WHERE c.asignacion_id = a.id AND c.horas IS NOT NULL)
               AND NOT EXISTS (SELECT 1 FROM solicitud x WHERE x.agente_id = ag.id
                                  AND x.fecha_operativa = :f AND x.turno = :t
                                  AND x.estado IN ('PENDIENTE','AUTORIZADA'))
             ORDER BY s.codigo, ag.apellidos
            """)
        .param("f", fecha)
        .param("t", turno)
        .param("sd", sedeDestino)
        .param("rd", relevoDestino)
        .param("z", zona, Types.SMALLINT)
        .query(
            (rs, n) ->
                new Opcion(
                    rs.getLong("id"),
                    rs.getLong("agente_id"),
                    rs.getString("agente"),
                    rs.getString("sede")
                        + " ("
                        + rs.getString("zona")
                        + ")"
                        + (rs.getBoolean("sin_celular")
                            ? " · NO TIENE CELULAR: solo se mueve por fuerza mayor"
                            : "")))
        .list();
  }

  // ------------------------------------------------------------------ solicitudes

  public long crearDobleTurno(Relevo r, long agenteId, int horas, long usuarioId) {
    return jdbc.sql(
            """
            INSERT INTO solicitud (tipo, relevo_id, sede_id, zona_id, fecha_operativa, turno,
                                   agente_id, horas, solicitado_por)
            VALUES ('DOBLE_TURNO', :r, :s, :z, :f, :t, :a, :h, :u) RETURNING id
            """)
        .param("r", r.id())
        .param("s", r.sedeId())
        .param("z", r.zonaId())
        .param("f", r.fechaOperativa())
        .param("t", r.turno())
        .param("a", agenteId)
        .param("h", horas)
        .param("u", usuarioId)
        .query(Long.class)
        .single();
  }

  public long crearCambioSede(Relevo destino, Relevo origen, String motivo, long usuarioId) {
    return jdbc.sql(
            """
            INSERT INTO solicitud (tipo, relevo_id, sede_id, zona_id, fecha_operativa, turno,
                                   agente_id, sede_origen_id, relevo_origen_id, motivo,
                                   solicitado_por)
            VALUES ('CAMBIO_SEDE', :r, :s, :z, :f, :t, :a, :so, :ro, :m, :u) RETURNING id
            """)
        .param("r", destino.id())
        .param("s", destino.sedeId())
        .param("z", destino.zonaId())
        .param("f", destino.fechaOperativa())
        .param("t", destino.turno())
        .param("a", origen.titularId())
        .param("so", origen.sedeId())
        .param("ro", origen.id())
        .param("m", motivo)
        .param("u", usuarioId)
        .query(Long.class)
        .single();
  }

  private static final String CAMPOS_SOLICITUD =
      """
      SELECT x.id, x.tipo, x.relevo_id, x.sede_id, s.nombre AS sede, x.zona_id, z.codigo AS zona,
             x.fecha_operativa, x.turno, x.agente_id, ag.apellidos || ', ' || ag.nombres AS agente,
             x.horas, x.sede_origen_id, so.nombre AS sede_origen, x.relevo_origen_id, x.motivo,
             x.estado, x.solicitado_por, us.usuario AS por,
             to_char(x.solicitado_en AT TIME ZONE 'America/Lima', 'DD/MM HH24:MI') AS por_hora,
             floor(extract(epoch FROM now() - x.solicitado_en) / 60)::int AS minutos,
             ur.usuario AS resuelto_por,
             to_char(x.resuelto_en AT TIME ZONE 'America/Lima', 'DD/MM HH24:MI') AS resuelto_hora,
             x.urgente, x.motivo_resolucion,
             to_char(x.llegada_en AT TIME ZONE 'America/Lima', 'HH24:MI') AS llegada_hora,
             x.llegada_distancia_m, x.cuenta_desde,
             to_char(x.termino_en AT TIME ZONE 'America/Lima', 'HH24:MI') AS termino_hora,
             EXISTS (SELECT 1 FROM contingencia c WHERE c.solicitud_id = x.id) AS cubrio,
             x.bitacora_id IS NOT NULL AS fue_autorizada,
             -- Las dos horas son la de la misma operación: la del agente que marcó.
             x.estado = 'SIN_EFECTO' AND EXISTS (
               SELECT 1 FROM contingencia c JOIN solicitud o ON o.id = c.solicitud_id
                WHERE c.relevo_id = x.relevo_id AND c.tipo = 'DOBLE_TURNO'
                  AND c.hora = x.resuelto_en AND o.llegada_en = c.hora) AS la_cerro_otro,
             sin_celular(x.agente_id) AS sin_celular
        FROM solicitud x JOIN sede s ON s.id = x.sede_id JOIN zona z ON z.id = x.zona_id
        JOIN agente ag ON ag.id = x.agente_id JOIN usuario us ON us.id = x.solicitado_por
        LEFT JOIN sede so ON so.id = x.sede_origen_id
        LEFT JOIN usuario ur ON ur.id = x.resuelto_por
      """;

  static Solicitud leerSolicitud(ResultSet rs) throws SQLException {
    short origen = rs.getShort("sede_origen_id");
    Short sedeOrigenId = rs.wasNull() ? null : origen;
    return new Solicitud(
        rs.getLong("id"),
        rs.getString("tipo"),
        rs.getLong("relevo_id"),
        rs.getShort("sede_id"),
        rs.getString("sede"),
        rs.getShort("zona_id"),
        rs.getString("zona"),
        rs.getObject("fecha_operativa", LocalDate.class),
        rs.getString("turno"),
        rs.getLong("agente_id"),
        rs.getString("agente"),
        entero(rs, "horas"),
        sedeOrigenId,
        rs.getString("sede_origen"),
        largo(rs, "relevo_origen_id"),
        rs.getString("motivo"),
        rs.getString("estado"),
        rs.getLong("solicitado_por"),
        rs.getString("por"),
        rs.getString("por_hora"),
        rs.getInt("minutos"),
        rs.getString("resuelto_por"),
        rs.getString("resuelto_hora"),
        rs.getBoolean("urgente"),
        rs.getString("motivo_resolucion"),
        rs.getString("llegada_hora"),
        decimal(rs, "llegada_distancia_m"),
        instante(rs, "cuenta_desde"),
        rs.getString("termino_hora"),
        rs.getBoolean("cubrio"),
        rs.getBoolean("fue_autorizada"),
        rs.getBoolean("la_cerro_otro"),
        rs.getBoolean("sin_celular"));
  }

  public Optional<Solicitud> solicitud(long id) {
    return jdbc.sql(CAMPOS_SOLICITUD + " WHERE x.id = :id")
        .param("id", id)
        .query((rs, n) -> leerSolicitud(rs))
        .optional();
  }

  public boolean tienePendiente(long relevoId) {
    return jdbc.sql(
            "SELECT EXISTS (SELECT 1 FROM solicitud WHERE relevo_id = :r AND estado = 'PENDIENTE')")
        .param("r", relevoId)
        .query(Boolean.class)
        .single();
  }

  /** Cambio de sede autorizado hacia este puesto, aún sin llegada. */
  public Optional<Solicitud> cambioEnCamino(long relevoId) {
    return jdbc.sql(
            CAMPOS_SOLICITUD
                + " WHERE x.relevo_id = :r AND x.tipo = 'CAMBIO_SEDE' AND x.estado = 'AUTORIZADA'"
                + " AND x.llegada_en IS NULL")
        .param("r", relevoId)
        .query((rs, n) -> leerSolicitud(rs))
        .optional();
  }

  /**
   * Solicitudes pendientes y las resueltas en las últimas 24 horas (de una zona, si zona no es
   * null), más recientes primero.
   */
  public List<Solicitud> solicitudesRecientes(Short zona) {
    return jdbc.sql(
            CAMPOS_SOLICITUD
                + " WHERE (x.estado = 'PENDIENTE' OR x.resuelto_en > now() - interval '24 hours')"
                + " AND (CAST(:z AS smallint) IS NULL OR x.zona_id = CAST(:z AS smallint))"
                + " ORDER BY (x.estado = 'PENDIENTE') DESC, x.solicitado_en DESC LIMIT 200")
        .param("z", zona, Types.SMALLINT)
        .query((rs, n) -> leerSolicitud(rs))
        .list();
  }

  /** Pendientes de OTRAS zonas que llevan al menos esos minutos sin respuesta (D69). */
  public List<Solicitud> urgentesDeOtrasZonas(java.util.Set<Short> misZonas, int minutos) {
    return jdbc.sql(
            CAMPOS_SOLICITUD
                + " WHERE x.estado = 'PENDIENTE' AND x.zona_id NOT IN (:z)"
                + " AND x.solicitado_en <= now() - make_interval(mins => CAST(:m AS integer))"
                + " ORDER BY x.solicitado_en")
        .param("z", misZonas)
        .param("m", minutos)
        .query((rs, n) -> leerSolicitud(rs))
        .list();
  }

  /** Decide una solicitud pendiente. Devuelve 0 si ya no estaba pendiente. */
  public int resolver(
      long id, String estado, Long usuarioId, boolean urgente, String motivoResolucion) {
    return jdbc.sql(
            """
            UPDATE solicitud SET estado = :e, resuelto_por = :u, urgente = :g,
                   motivo_resolucion = :m, version = version + 1
             WHERE id = :id AND estado = 'PENDIENTE'
            """)
        .param("e", estado)
        .param("u", usuarioId, Types.BIGINT)
        .param("g", urgente)
        .param("m", motivoResolucion, Types.VARCHAR)
        .param("id", id)
        .update();
  }

  /** Lo pendiente de un puesto que ya se cubrió de otra forma queda sin efecto. */
  public List<Long> dejarSinEfecto(long relevoId, long usuarioId) {
    return jdbc.sql(
            """
            UPDATE solicitud SET estado = 'SIN_EFECTO', resuelto_por = :u, version = version + 1
             WHERE relevo_id = :r AND estado = 'PENDIENTE' RETURNING id
            """)
        .param("u", usuarioId)
        .param("r", relevoId)
        .query(Long.class)
        .list();
  }

  public void registrarLlegada(long solicitudId, double distanciaM, long lecturaId) {
    jdbc.sql(
            """
            UPDATE solicitud SET llegada_en = now(), llegada_distancia_m = :d,
                   llegada_lectura_id = :l, version = version + 1
             WHERE id = :id
            """)
        .param("d", distanciaM)
        .param("l", lecturaId)
        .param("id", solicitudId)
        .update();
  }

  // ------------------------------------------------------------------ doble turno (D273)

  /**
   * El doble turno autorizado que el agente puede marcar a esa hora, si tiene uno: nadie lo marcó,
   * no se anuló, el puesto sigue pendiente y sus horas no terminaron ({@link
   * DobleTurno#POR_MARCAR}).
   */
  public Optional<DoblePorMarcar> doblePorMarcar(
      long agenteId, Turnos.TurnoOperativo t, Instant hora) {
    return jdbc.sql(
            """
            SELECT d.id AS solicitud_id, d.relevo_id, d.horas, d.resuelto_por, d.bitacora_id,
                   d.resuelto_en, d.fin, s.id, s.nombre, s.latitud, s.longitud, s.radio_m
              FROM (%s) d JOIN sede s ON s.id = d.sede_id
             WHERE d.agente_id = :a AND d.fin > CAST(:h AS timestamptz)
             ORDER BY d.id DESC LIMIT 1
            """
                .formatted(DobleTurno.POR_MARCAR))
        .param("a", agenteId)
        .param("f", t.fechaOperativa())
        .param("t", t.turno().name())
        .param("ini", utc(turnos.inicio(t)))
        .param("fin", utc(turnos.fin(t)))
        .param("h", utc(hora))
        .query(
            (rs, n) ->
                new DoblePorMarcar(
                    rs.getLong("solicitud_id"),
                    rs.getLong("relevo_id"),
                    rs.getInt("horas"),
                    rs.getLong("resuelto_por"),
                    rs.getLong("bitacora_id"),
                    instante(rs, "resuelto_en"),
                    instante(rs, "fin"),
                    leerObjetivo(rs, n)))
        .optional();
  }

  /** Guarda en la solicitud cuál es el registro de su autorización en la bitácora. */
  public int anotarAutorizacion(long solicitudId, long bitacoraId) {
    return jdbc.sql(
            """
            UPDATE solicitud SET bitacora_id = :b, version = version + 1
             WHERE id = :id AND estado = 'AUTORIZADA' AND bitacora_id IS NULL
            """)
        .param("b", bitacoraId)
        .param("id", solicitudId)
        .update();
  }

  /**
   * El agente marcó su doble turno. Devuelve 0 si ya lo había marcado o si la autorización dejó de
   * valer. El candado de la base (V42) vuelve a comprobar la ubicación.
   */
  public int marcarDoble(long solicitudId, double distanciaM, long lecturaId) {
    return jdbc.sql(
            """
            UPDATE solicitud SET llegada_en = now(), llegada_distancia_m = :d,
                   llegada_lectura_id = :l, version = version + 1
             WHERE id = :id AND tipo = 'DOBLE_TURNO' AND estado = 'AUTORIZADA'
               AND llegada_en IS NULL AND termino_en IS NULL
            """)
        .param("d", distanciaM)
        .param("l", lecturaId)
        .param("id", solicitudId)
        .update();
  }

  /** Si del agente se guardó alguna ubicación recibida en ese momento o después. */
  public boolean hayLecturaDesde(long agenteId, Instant desde) {
    return jdbc.sql(
            """
            SELECT EXISTS (SELECT 1 FROM lectura_ubicacion
                            WHERE agente_id = :a AND hora_recepcion >= CAST(:d AS timestamptz))
            """)
        .param("a", agenteId)
        .param("d", utc(desde))
        .query(Boolean.class)
        .single();
  }

  /** ¿La lectura llegó al servidor en ese momento o después? */
  public boolean lecturaRecibidaDesde(long lecturaId, Instant desde) {
    return jdbc.sql(
            """
            SELECT EXISTS (SELECT 1 FROM lectura_ubicacion
                            WHERE id = :l AND hora_recepcion >= CAST(:d AS timestamptz))
            """)
        .param("l", lecturaId)
        .param("d", utc(desde))
        .query(Boolean.class)
        .single();
  }

  /**
   * Deja sin efecto el doble turno autorizado de ese puesto que nadie marcó, si hay uno (como mucho
   * uno, lo cuida la base). Se conserva quién y cuándo lo autorizó. Llamar con el puesto ya
   * bloqueado.
   */
  public Optional<SinMarcar> retirarSinMarcar(long relevoId) {
    return retirarSinMarcar(relevoId, null);
  }

  /** Igual, y con solicitud, solo si es esa: si mientras tanto autorizaron a otro, no se toca. */
  public Optional<SinMarcar> retirarSinMarcar(long relevoId, Long solicitudId) {
    return jdbc.sql(
            """
            UPDATE solicitud x SET estado = 'SIN_EFECTO', version = x.version + 1
              FROM agente g
             WHERE g.id = x.agente_id AND x.relevo_id = :r AND x.tipo = 'DOBLE_TURNO'
               AND x.estado = 'AUTORIZADA' AND x.termino_en IS NULL
               AND (CAST(:s AS bigint) IS NULL OR x.id = CAST(:s AS bigint))
               AND NOT EXISTS (SELECT 1 FROM contingencia c WHERE c.solicitud_id = x.id)
            RETURNING x.id, g.apellidos || ', ' || g.nombres AS agente
            """)
        .param("r", relevoId)
        .param("s", solicitudId, Types.BIGINT)
        .query((rs, n) -> new SinMarcar(rs.getLong("id"), rs.getString("agente")))
        .optional();
  }

  /**
   * Si ese puesto ya lo cubrió un doble turno que terminó: entonces las horas de otro se cuentan
   * desde que se pide, porque las de en medio no las trabajó nadie. Uno anulado no cuenta (lo mismo
   * decide la base al guardar la solicitud).
   */
  public boolean reabiertoTrasDoble(long relevoId) {
    return jdbc.sql(
            """
            SELECT EXISTS (SELECT 1 FROM solicitud x JOIN contingencia c ON c.solicitud_id = x.id
                            WHERE x.relevo_id = :r AND x.termino_en IS NOT NULL
                              AND NOT EXISTS (SELECT 1 FROM bitacora an
                                               WHERE an.anula_a = c.bitacora_id))
            """)
        .param("r", relevoId)
        .query(Boolean.class)
        .single();
  }

  /**
   * Si ese agente ya terminó a esa hora un doble turno de ese turno, en cualquier puesto o por una
   * cobertura por horas (D121): entonces las horas de otro se cuentan desde que se pide, o se le
   * pagarían dos veces las mismas. Uno anulado no cuenta (lo mismo decide la base).
   */
  public boolean yaDoblo(long agenteId, LocalDate fecha, String turno, Instant hora) {
    return jdbc.sql(
            """
            SELECT EXISTS (SELECT 1 FROM solicitud x JOIN contingencia c ON c.solicitud_id = x.id
                            WHERE x.agente_id = :a AND x.fecha_operativa = :f AND x.turno = :t
                              AND x.termino_en <= CAST(:h AS timestamptz)
                              AND NOT EXISTS (SELECT 1 FROM bitacora an
                                               WHERE an.anula_a = c.bitacora_id))
                OR EXISTS (SELECT 1 FROM asignacion
                            WHERE agente_id = :a AND fecha_operativa = :f AND turno = :t
                              AND termino_en <= CAST(:h AS timestamptz))
            """)
        .param("a", agenteId)
        .param("f", fecha)
        .param("t", turno)
        .param("h", utc(hora))
        .query(Boolean.class)
        .single();
  }

  /**
   * Si esa asignación es una cobertura por horas (D121) que el agente tiene que marcar tocando
   * «Reportar mi llegada» ({@link DobleTurno#COBERTURA_SIN_MARCAR}).
   */
  public boolean tieneQueMarcar(long asignacionId) {
    return jdbc.sql(
            "SELECT EXISTS (SELECT 1 FROM asignacion a WHERE a.id = :a AND "
                + DobleTurno.COBERTURA_SIN_MARCAR
                + ")")
        .param("a", asignacionId)
        .query(Boolean.class)
        .single();
  }

  /**
   * La cobertura por horas (D121) de este momento que el agente todavía no marca, si la tiene y su
   * puesto sigue pendiente.
   */
  public Optional<CoberturaPorMarcar> coberturaPorMarcar(long agenteId, Instant hora) {
    return jdbc.sql(
            """
            SELECT r.id AS relevo_id, a.fin, s.id, s.nombre, s.latitud, s.longitud, s.radio_m
              FROM asignacion a JOIN relevo r ON r.asignacion_id = a.id
              JOIN sede s ON s.id = a.sede_id
             WHERE a.agente_id = :a AND a.estado <> 'CANCELADA'
               AND a.inicio <= CAST(:h AS timestamptz) AND a.fin > CAST(:h AS timestamptz)
               AND r.estado = 'PENDIENTE' AND %s
             ORDER BY a.id DESC LIMIT 1
            """
                .formatted(DobleTurno.COBERTURA_SIN_MARCAR))
        .param("a", agenteId)
        .param("h", utc(hora))
        .query(
            (rs, n) ->
                new CoberturaPorMarcar(
                    rs.getLong("relevo_id"), instante(rs, "fin"), leerObjetivo(rs, n)))
        .optional();
  }

  /** Cuándo empieza el siguiente turno propio del agente después de esa hora, si tiene uno. */
  public Optional<Instant> proximoTurno(long agenteId, Instant hora) {
    return jdbc.sql(
            """
            SELECT inicio FROM asignacion
             WHERE agente_id = :a AND estado <> 'CANCELADA' AND inicio > CAST(:h AS timestamptz)
             ORDER BY inicio LIMIT 1
            """)
        .param("a", agenteId)
        .param("h", utc(hora))
        .query((rs, n) -> instante(rs, "inicio"))
        .optional();
  }

  /**
   * Si a su propio turno le falta tan poco que ya no se le ofrece marcar un doble turno ({@link
   * DobleTurno#SU_TURNO_VA_PRIMERO}).
   */
  public boolean leTocaSuTurno(long agenteId, Instant hora) {
    return proximoTurno(agenteId, hora)
        .filter(i -> i.isBefore(hora.plus(DobleTurno.SU_TURNO_VA_PRIMERO)))
        .isPresent();
  }

  /**
   * Los dobles turnos de ese turno que ya terminaron, de «Sedes y relevos» y de una plaza sin
   * asignar (D121): quién cubrió, desde y hasta cuándo. También los anulados en la bitácora, para
   * que se entienda por qué el puesto volvió a pendiente.
   */
  public List<DobleTerminado> doblesTerminados(LocalDate fecha, String turno) {
    return jdbc.sql(
            """
            SELECT q.sede_id, q.relevo_id, g.apellidos || ', ' || g.nombres AS agente,
                   to_char(q.desde AT TIME ZONE 'America/Lima', 'HH24:MI') AS desde,
                   to_char(q.hasta AT TIME ZONE 'America/Lima', 'HH24:MI') AS hasta, q.horas,
                   q.anulado, q.a_mano_id
              FROM (
                SELECT x.sede_id, x.relevo_id, x.agente_id, c.hora AS desde, x.termino_en AS hasta,
                       x.horas, EXISTS (SELECT 1 FROM bitacora an
                                         WHERE an.anula_a = c.bitacora_id) AS anulado,
                       x.ingreso_a_mano_id AS a_mano_id
                  FROM solicitud x JOIN contingencia c ON c.solicitud_id = x.id
                 WHERE x.fecha_operativa = :f AND x.turno = :t AND x.termino_en IS NOT NULL
                UNION ALL
                -- Terminada y otra vez pendiente: se anuló su ingreso a mano (D275).
                SELECT a.sede_id, CAST(NULL AS bigint), a.agente_id,
                       coalesce(r.validado_en, a.inicio), a.termino_en,
                       c.horas, r.estado = 'PENDIENTE', r.ingreso_a_mano_id
                  FROM asignacion a JOIN cobertura c ON c.asignacion_id = a.id
                  JOIN relevo r ON r.asignacion_id = a.id
                 WHERE a.fecha_operativa = :f AND a.turno = :t AND a.termino_en IS NOT NULL) q
              JOIN agente g ON g.id = q.agente_id
             ORDER BY q.hasta, q.desde
            """)
        .param("f", fecha)
        .param("t", turno)
        .query(
            (rs, n) ->
                new DobleTerminado(
                    rs.getShort("sede_id"),
                    largo(rs, "relevo_id"),
                    rs.getString("agente"),
                    rs.getString("desde"),
                    rs.getString("hasta"),
                    rs.getInt("horas"),
                    rs.getBoolean("anulado"),
                    largo(rs, "a_mano_id")))
        .list();
  }

  /**
   * Los dobles turnos autorizados de ese turno que nadie marcó y que ya no se pueden marcar: el
   * puesto se cubrió con otro, se anuló su registro o pasaron sus horas.
   */
  public List<DoblePorCerrar> sinMarcarQueYaNoSirven(Turnos.TurnoOperativo t, Instant ahora) {
    return doblesPorCerrar(
        DobleTurno.SIN_MARCAR,
        "r.estado <> 'PENDIENTE' OR d.anulado OR d.fin <= CAST(:h AS timestamptz)",
        t,
        ahora);
  }

  /**
   * Los dobles turnos marcados de ese turno que ya no cubren su puesto aunque el turno siga: sus
   * horas terminaron o se anuló su registro. No está el que llega hasta el fin del turno ni el que
   * ya entregó el puesto a su relevo (D265): esos puestos no se vuelven a abrir.
   */
  public List<DoblePorCerrar> doblesQueTerminaron(Turnos.TurnoOperativo t, Instant ahora) {
    return doblesPorCerrar(
        DobleTurno.MARCADOS,
        """
        r.estado = 'CUBIERTO_DOBLE_TURNO' AND d.termino_en IS NULL
        AND (d.anulado OR (d.termina <= CAST(:h AS timestamptz)
                           AND d.termina < CAST(:fin AS timestamptz)))
        AND NOT EXISTS (SELECT 1 FROM salida_por_relevo v WHERE v.saliente_id = r.id)
        """,
        t,
        ahora);
  }

  private List<DoblePorCerrar> doblesPorCerrar(
      String cuales, String cuando, Turnos.TurnoOperativo t, Instant ahora) {
    return jdbc.sql(
            """
            SELECT d.id, d.relevo_id, d.sede_id, g.apellidos || ', ' || g.nombres AS agente,
                   ti.apellidos || ', ' || ti.nombres AS puesto_de, d.horas, d.marcado_en,
                   d.termina, d.anulado, r.estado <> 'PENDIENTE' AS puesto_cubierto
              FROM (%s) d
              JOIN relevo r ON r.id = d.relevo_id
              JOIN asignacion a ON a.id = r.asignacion_id
              JOIN agente ti ON ti.id = a.agente_id
              JOIN agente g ON g.id = d.agente_id
             WHERE %s
             ORDER BY d.id
            """
                .formatted(cuales, cuando))
        .param("f", t.fechaOperativa())
        .param("t", t.turno().name())
        .param("ini", utc(turnos.inicio(t)))
        .param("fin", utc(turnos.fin(t)))
        .param("h", utc(ahora))
        .query(
            (rs, n) ->
                new DoblePorCerrar(
                    rs.getLong("id"),
                    rs.getLong("relevo_id"),
                    rs.getShort("sede_id"),
                    rs.getString("agente"),
                    rs.getString("puesto_de"),
                    rs.getInt("horas"),
                    instante(rs, "marcado_en"),
                    instante(rs, "termina"),
                    rs.getBoolean("anulado"),
                    rs.getBoolean("puesto_cubierto")))
        .list();
  }

  /**
   * Las coberturas por horas (D121) de ese turno cuyo agente llegó y cuyas horas terminaron antes
   * que el turno. Si nadie llegó, el puesto sigue pendiente y se cubre como cualquier otro.
   */
  public List<CoberturaPorCerrar> coberturasQueTerminaron(Turnos.TurnoOperativo t, Instant ahora) {
    return jdbc.sql(
            """
            SELECT a.id, r.id AS relevo_id, a.sede_id, g.apellidos || ', ' || g.nombres AS agente,
                   c.horas, r.validado_en, a.fin
              FROM asignacion a
              JOIN cobertura c ON c.asignacion_id = a.id AND c.horas IS NOT NULL
              JOIN relevo r ON r.asignacion_id = a.id
              JOIN agente g ON g.id = a.agente_id
             WHERE a.fecha_operativa = :f AND a.turno = :t AND a.estado <> 'CANCELADA'
               AND a.termino_en IS NULL
               AND a.fin <= CAST(:h AS timestamptz) AND a.fin < CAST(:fin AS timestamptz)
               AND r.estado IN ('VALIDADO', 'VALIDADO_CON_EXCEPCION')
               AND NOT EXISTS (SELECT 1 FROM salida_por_relevo v WHERE v.saliente_id = r.id)
             ORDER BY a.id
            """)
        .param("f", t.fechaOperativa())
        .param("t", t.turno().name())
        .param("h", utc(ahora))
        .param("fin", utc(turnos.fin(t)))
        .query(
            (rs, n) ->
                new CoberturaPorCerrar(
                    rs.getLong("id"),
                    rs.getLong("relevo_id"),
                    rs.getShort("sede_id"),
                    rs.getString("agente"),
                    rs.getInt("horas"),
                    instante(rs, "validado_en"),
                    instante(rs, "fin")))
        .list();
  }

  /**
   * Bloquea el puesto hasta el final de la operación y devuelve su estado. Si alguien lo está
   * usando en este instante no espera: devuelve vacío y el sistema lo mira en la siguiente vuelta.
   */
  public Optional<String> bloquearSinEsperar(long relevoId) {
    return jdbc.sql("SELECT estado FROM relevo WHERE id = :id FOR UPDATE SKIP LOCKED")
        .param("id", relevoId)
        .query(String.class)
        .optional();
  }

  /**
   * Anota cuándo terminó un doble turno marcado (una sola vez y nunca en el futuro). Devuelve 0 si
   * ya estaba anotado o si el agente acaba de entregar el puesto a su relevo. Llamar con el puesto
   * ya bloqueado.
   */
  public int terminarDoble(long solicitudId, Instant cuando) {
    return jdbc.sql(
            """
            UPDATE solicitud x SET termino_en = least(CAST(:c AS timestamptz), clock_timestamp()),
                   version = x.version + 1
             WHERE x.id = :id AND x.tipo = 'DOBLE_TURNO' AND x.estado = 'AUTORIZADA'
               AND x.termino_en IS NULL
               AND NOT EXISTS (SELECT 1 FROM salida_por_relevo v WHERE v.saliente_id = x.relevo_id)
            """)
        .param("c", utc(cuando))
        .param("id", solicitudId)
        .update();
  }

  /**
   * El puesto que cubría un doble turno que terminó vuelve a «pendiente», como si nadie lo hubiera
   * cubierto. Quién lo cubrió, desde y hasta cuándo queda en la solicitud, la contingencia y las
   * horas extras. El candado de la base (V42) exige que el fin ya esté anotado.
   */
  public int reabrirPuesto(long relevoId) {
    return jdbc.sql(
            """
            UPDATE relevo SET estado = 'PENDIENTE', lectura_id = NULL, distancia_m = NULL,
                   fase_al_validar = NULL, validado_por = NULL, validado_en = NULL,
                   validado_por_sistema = false, version = version + 1
             WHERE id = :id AND estado = 'CUBIERTO_DOBLE_TURNO'
            """)
        .param("id", relevoId)
        .update();
  }

  /**
   * Anota que una cobertura por horas (D121) terminó a su hora: la plaza vuelve a quedar sin
   * asignar. Su relevo sigue validado (cuenta en el tareo y en el parte).
   */
  public int terminarCobertura(long asignacionId) {
    return jdbc.sql(
            """
            UPDATE asignacion SET termino_en = fin, version = version + 1
             WHERE id = :id AND termino_en IS NULL AND estado <> 'CANCELADA'
            """)
        .param("id", asignacionId)
        .update();
  }

  // ------------------------------------------------------------------ contingencias

  public long registrarContingencia(
      String tipo,
      Relevo r,
      long agenteQueCubre,
      Long asignacionReten,
      Long solicitudId,
      long bitacoraId,
      String detalle,
      long usuarioId) {
    return jdbc.sql(
            """
            INSERT INTO contingencia (tipo, relevo_id, sede_id, fecha_operativa, turno,
                   agente_que_cubre_id, asignacion_reten_id, solicitud_id, bitacora_id, detalle,
                   creado_por)
            VALUES (:tipo, :r, :s, :f, :t, :a, :ar, :so, :b, :d, :u) RETURNING id
            """)
        .param("tipo", tipo)
        .param("r", r.id())
        .param("s", r.sedeId())
        .param("f", r.fechaOperativa())
        .param("t", r.turno())
        .param("a", agenteQueCubre)
        .param("ar", asignacionReten, Types.BIGINT)
        .param("so", solicitudId, Types.BIGINT)
        .param("b", bitacoraId)
        .param("d", detalle, Types.VARCHAR)
        .param("u", usuarioId)
        .query(Long.class)
        .single();
  }

  public void registrarHorasExtra(
      long agenteId, Relevo r, int horas, long contingenciaId, long usuarioId) {
    jdbc.sql(
            """
            INSERT INTO hora_extra (agente_id, fecha_operativa, turno, horas, contingencia_id,
                                    creado_por)
            VALUES (:a, :f, :t, :h, :c, :u)
            """)
        .param("a", agenteId)
        .param("f", r.fechaOperativa())
        .param("t", r.turno())
        .param("h", horas)
        .param("c", contingenciaId)
        .param("u", usuarioId)
        .update();
  }

  /** Retén de la zona y turno del puesto, aún sin despachar. */
  public Optional<Opcion> retenDisponible(long asignacionId, short zonaId, LocalDate f, String t) {
    return retenesDisponibles(zonaId, f, t).stream()
        .filter(o -> o.id() == asignacionId)
        .findFirst();
  }

  public int marcarRetenDespachado(long asignacionId, short sedeId) {
    return jdbc.sql(
            """
            UPDATE asignacion SET estado = 'DESPACHADO', sede_despacho_id = :s,
                   version = version + 1
             WHERE id = :id AND tipo = 'RETEN' AND estado = 'PROGRAMADA'
            """)
        .param("s", sedeId)
        .param("id", asignacionId)
        .update();
  }

  // ------------------------------------------------------------------ pines de geocerca (D91)

  /** Pines adicionales vigentes de una sede (sin el punto principal). */
  public List<Geo.Punto> pinesAdicionales(short sedeId) {
    return jdbc.sql(
            """
            SELECT p.latitud, p.longitud, p.radio_m, p.nombre FROM sede_punto p
             WHERE p.sede_id = :s AND p.activo ORDER BY p.id
            """)
        .param("s", sedeId)
        .query(
            (rs, n) ->
                new Geo.Punto(
                    rs.getBigDecimal("latitud").doubleValue(),
                    rs.getBigDecimal("longitud").doubleValue(),
                    rs.getInt("radio_m"),
                    rs.getString("nombre")))
        .list();
  }

  /** Pines adicionales vigentes de todas las sedes, por sede (para el tablero). */
  public java.util.Map<Short, List<Geo.Punto>> pinesAdicionalesPorSede() {
    java.util.Map<Short, List<Geo.Punto>> porSede = new java.util.HashMap<>();
    jdbc.sql(
            """
            SELECT p.sede_id, p.latitud, p.longitud, p.radio_m, p.nombre FROM sede_punto p
             WHERE p.activo ORDER BY p.id
            """)
        .query(
            (rs, n) -> {
              porSede
                  .computeIfAbsent(rs.getShort("sede_id"), k -> new java.util.ArrayList<>())
                  .add(
                      new Geo.Punto(
                          rs.getBigDecimal("latitud").doubleValue(),
                          rs.getBigDecimal("longitud").doubleValue(),
                          rs.getInt("radio_m"),
                          rs.getString("nombre")));
              return n;
            })
        .list();
    return porSede;
  }

  // ------------------------------------------------------------------ envío de retén (D76)

  /** Retén enviado a este puesto que aún no llega (como mucho uno). */
  public Optional<EnvioReten> retenEnCamino(long relevoId) {
    return jdbc.sql(
            """
            SELECT e.id, e.relevo_id, e.asignacion_reten_id, e.agente_id,
                   g.apellidos || ', ' || g.nombres AS agente, e.sede_id, e.estado, e.enviado_en
              FROM envio_reten e JOIN agente g ON g.id = e.agente_id
             WHERE e.relevo_id = :r AND e.estado = 'EN_CAMINO'
            """)
        .param("r", relevoId)
        .query(
            (rs, n) ->
                new EnvioReten(
                    rs.getLong("id"),
                    rs.getLong("relevo_id"),
                    rs.getLong("asignacion_reten_id"),
                    rs.getLong("agente_id"),
                    rs.getString("agente"),
                    rs.getShort("sede_id"),
                    rs.getString("estado"),
                    instante(rs, "enviado_en")))
        .optional();
  }

  public long crearEnvioReten(Relevo r, Opcion reten, long usuarioId) {
    return jdbc.sql(
            """
            INSERT INTO envio_reten (relevo_id, asignacion_reten_id, agente_id, sede_id, enviado_por)
            VALUES (:r, :a, :g, :s, :u) RETURNING id
            """)
        .param("r", r.id())
        .param("a", reten.id())
        .param("g", reten.agenteId())
        .param("s", r.sedeId())
        .param("u", usuarioId)
        .query(Long.class)
        .single();
  }

  /** ¿La lectura llegó al servidor después del envío? (prueba que el retén está ahí ahora). */
  public boolean lecturaPosteriorAlEnvio(long lecturaId, long envioId) {
    return jdbc.sql(
            """
            SELECT EXISTS (SELECT 1 FROM lectura_ubicacion l, envio_reten e
                            WHERE l.id = :l AND e.id = :e AND l.agente_id = e.agente_id
                              AND l.hora_recepcion >= e.enviado_en)
            """)
        .param("l", lecturaId)
        .param("e", envioId)
        .query(Boolean.class)
        .single();
  }

  public int registrarLlegadaReten(
      long envioId, double distanciaM, long lecturaId, long usuarioId) {
    return jdbc.sql(
            """
            UPDATE envio_reten SET estado = 'LLEGO', llegada_distancia_m = :d, llegada_lectura_id = :l,
                   cerrado_por = :u, version = version + 1
             WHERE id = :id AND estado = 'EN_CAMINO'
            """)
        .param("d", distanciaM)
        .param("l", lecturaId)
        .param("u", usuarioId)
        .param("id", envioId)
        .update();
  }

  /** Cierra un envío en camino como CANCELADO (con motivo) o SIN_EFECTO. El retén queda libre. */
  public int cerrarEnvioReten(long envioId, String estado, long usuarioId, String motivo) {
    return jdbc.sql(
            """
            UPDATE envio_reten SET estado = :e, cerrado_por = :u, motivo_cierre = :m,
                   version = version + 1
             WHERE id = :id AND estado = 'EN_CAMINO'
            """)
        .param("e", estado)
        .param("u", usuarioId)
        .param("m", motivo, Types.VARCHAR)
        .param("id", envioId)
        .update();
  }

  // ------------------------------------------------------------------ ubicación

  /**
   * Geocerca a la que debe estar el agente en ese instante: la del puesto que cubre por un doble
   * turno ya marcado (D273) o un cambio de sede autorizado en ese turno; si no, la de su retén
   * despachado o la de su propio puesto. Ninguna si ya entregó el puesto a su relevo y se fue
   * (D265), ni la de una cobertura por horas en su misma sede mientras no la marque (D273).
   *
   * <p>Hallazgo 302: el puesto del doble turno vale solo hasta sus horas autorizadas ({@link
   * DobleTurno}), no hasta el final del turno completo: después no se le sigue (regla 8).
   *
   * @param minutosAntes desde cuántos minutos antes de su inicio cuenta un turno
   */
  public Optional<Objetivo> objetivo(
      long agenteId, Instant hora, LocalDate fecha, String turno, long minutosAntes) {
    OffsetDateTime h = utc(hora);
    Turnos.TurnoOperativo t = new Turnos.TurnoOperativo(fecha, Turnos.Turno.valueOf(turno));
    Optional<Objetivo> porSolicitud =
        jdbc.sql(
                """
                SELECT s.id, s.nombre, s.latitud, s.longitud, s.radio_m
                  FROM solicitud x JOIN sede s ON s.id = x.sede_id
                 WHERE x.agente_id = :a AND x.estado = 'AUTORIZADA'
                   AND x.fecha_operativa = :f AND x.turno = :t
                   AND (cambio_vigente(x)
                        OR x.id IN (SELECT d.id FROM (%s) d
                                     WHERE d.fin > CAST(:h AS timestamptz)))
                   AND NOT EXISTS (SELECT 1 FROM salida_por_relevo v
                                    WHERE v.agente_id = x.agente_id AND v.turno = x.turno
                                      AND v.fecha_operativa = x.fecha_operativa
                                      AND v.salida_en <= CAST(:h AS timestamptz))
                 ORDER BY x.id DESC LIMIT 1
                """
                    .formatted(DobleTurno.DEL_TURNO))
            .param("a", agenteId)
            .param("f", fecha)
            .param("t", turno)
            .param("ini", utc(turnos.inicio(t)))
            .param("fin", utc(turnos.fin(t)))
            .param("h", h)
            .query(OperacionRepositorio::leerObjetivo)
            .optional();
    if (porSolicitud.isPresent()) {
      return porSolicitud;
    }
    return jdbc.sql(
            """
            SELECT s.id, s.nombre, s.latitud, s.longitud, s.radio_m
              FROM asignacion a
              JOIN sede s ON s.id = coalesce(a.sede_despacho_id, a.sede_id)
             WHERE a.agente_id = :a AND a.estado <> 'CANCELADA'
               AND CAST(:h AS timestamptz)
                   BETWEEN a.inicio - make_interval(mins => CAST(:m AS integer)) AND a.fin
               AND NOT EXISTS (SELECT 1 FROM salida_por_relevo v
                                WHERE v.agente_id = a.agente_id AND v.turno = a.turno
                                  AND v.fecha_operativa = a.fecha_operativa
                                  AND v.salida_en <= CAST(:h AS timestamptz))
               AND NOT %s
             ORDER BY a.inicio DESC LIMIT 1
            """
                .formatted(DobleTurno.COBERTURA_SIN_MARCAR))
        .param("a", agenteId)
        .param("h", h)
        .param("m", minutosAntes)
        .query(OperacionRepositorio::leerObjetivo)
        .optional();
  }

  /** Si el agente ya entregó su puesto de ese turno a quien llegó a relevarlo (D265). */
  public boolean salioPorRelevo(long agenteId, LocalDate fecha, String turno) {
    return jdbc.sql(
            """
            SELECT EXISTS (SELECT 1 FROM salida_por_relevo
                            WHERE agente_id = :a AND fecha_operativa = :f AND turno = :t)
            """)
        .param("a", agenteId)
        .param("f", fecha)
        .param("t", turno)
        .query(Boolean.class)
        .single();
  }

  /**
   * Si a esa hora el agente todavía trabaja ese turno: está programado, o cubre un puesto con una
   * autorización. Hallazgo 304: quien dobló pocas horas y ya las terminó no lo está trabajando.
   * Antes se le contaba el turno completo y no podía marcar su siguiente llegada desde una hora
   * antes. Tampoco quien no marcó su cobertura en la sede donde ya estaba (D273).
   */
  public boolean trabajaEn(long agenteId, Turnos.TurnoOperativo t, Instant hora) {
    return jdbc.sql(
            """
            SELECT EXISTS (SELECT 1 FROM asignacion a
                            WHERE a.agente_id = :a AND a.fecha_operativa = :f AND a.turno = :t
                              AND a.estado <> 'CANCELADA' AND a.fin > CAST(:h AS timestamptz)
                              AND NOT %s)
                OR EXISTS (SELECT 1 FROM solicitud
                            WHERE agente_id = :a AND fecha_operativa = :f AND turno = :t
                              AND estado = 'AUTORIZADA' AND tipo <> 'DOBLE_TURNO')
                OR EXISTS (SELECT 1 FROM (%s) d
                            WHERE d.agente_id = :a AND d.fin > CAST(:h AS timestamptz))
            """
                .formatted(DobleTurno.COBERTURA_SIN_MARCAR, DobleTurno.DEL_TURNO))
        .param("a", agenteId)
        .param("f", t.fechaOperativa())
        .param("t", t.turno().name())
        .param("ini", utc(turnos.inicio(t)))
        .param("fin", utc(turnos.fin(t)))
        .param("h", utc(hora))
        .query(Boolean.class)
        .single();
  }

  static Objetivo leerObjetivo(ResultSet rs, int n) throws SQLException {
    return new Objetivo(
        rs.getShort("id"),
        rs.getString("nombre"),
        rs.getBigDecimal("latitud").doubleValue(),
        rs.getBigDecimal("longitud").doubleValue(),
        rs.getInt("radio_m"));
  }

  /**
   * Los agentes con turno en este momento (desde 10 minutos antes del inicio hasta el fin) y la
   * última lectura de cada uno tomada dentro de ESE turno: nunca una de un turno anterior (regla
   * 8). La sede es la misma con la que el sistema mide sus lecturas ({@link #objetivo}): la de un
   * doble turno o un cambio de sede autorizado, la del despacho del retén o la propia; el retén en
   * espera no tiene. Si alguien tiene dos turnos que se tocan (doble turno), vale el más nuevo.
   *
   * <p>Hallazgo 303: también quien está en un doble turno ya marcado, que no tiene asignación: con
   * la sede que cubre, hasta sus horas autorizadas ({@link DobleTurno}) y solo con las ubicaciones
   * tomadas desde que empezó ese turno.
   *
   * <p>D265: quien ya marcó su llegada aparece desde una hora antes, y quien ya entregó el puesto a
   * su relevo y se fue deja de aparecer.
   *
   * <p>Hallazgo 226: de quien todavía NO tiene su llegada registrada solo se muestran las lecturas
   * tomadas desde 10 minutos antes del inicio. La que envió antes al tocar «Reportar mi llegada»
   * (quizá desde su casa) sigue guardada y «Sedes y relevos» la sigue usando para decidir su
   * llegada, pero no se dibuja en el mapa: todavía no está de turno (regla 8).
   *
   * <p>Hallazgo 223: junto a la última lectura va la última CONFIABLE del mismo turno.
   *
   * <p>Hallazgo 300: en la misma consulta va lo que se sabe de su app (celular registrado, código,
   * respuesta al aviso vigente y lo último que informó su celular), sin DNI, código ni celular.
   */
  public List<AgenteEnTurno> agentesEnTurno(Instant ahora) {
    Turnos.TurnoOperativo t = turnos.de(ahora);
    return jdbc.sql(
            """
            SELECT DISTINCT ON (a.agente_id)
                   ag.id AS agente_id, ag.apellidos || ', ' || ag.nombres AS agente, a.tipo,
                   z.codigo AS zona, s.id AS sede_id, s.codigo AS sede_codigo,
                   s.nombre AS sede_nombre, s.latitud AS s_lat, s.longitud AS s_lon, s.radio_m,
                   -- Para el motivo, el contacto vale desde 10 minutos antes también al doblar: si no,
                   -- los primeros minutos decía «no abrió la app» de quien venía enviando.
                   CASE WHEN a.id IS NULL THEN a.inicio - interval '10 minutes'
                        ELSE desde.hora END AS turno_desde,
                   dv.id IS NOT NULL AS ap_activa,
                   ac.vence_en AS ap_codigo_vence, rv.revocado_en AS ap_revocado,
                   co.aceptado AS ap_aviso, dv.gps_activo AS ap_gps,
                   dv.permiso_ubicacion AS ap_permiso, dv.estado_en AS ap_estado,
                   greatest(dv.ultimo_contacto, dv.estado_en) AS ap_contacto,
                   coalesce(re.estado LIKE 'CUBIERTO%%', false) AND so.sede_id IS NULL
                     AS puesto_cubierto,
                   sin_celular(a.agente_id) AS sin_celular,
                   lu.*, lc.*
              FROM (
                SELECT p.id, p.agente_id, p.tipo, p.zona_id, p.sede_id, p.sede_despacho_id,
                       p.fecha_operativa, p.turno, p.inicio, p.fin
                  FROM asignacion p WHERE p.estado <> 'CANCELADA'
                UNION ALL
                -- Hallazgo 303: los que están en un doble turno (sin asignación, sin número).
                SELECT CAST(NULL AS bigint), d.agente_id, 'DOBLE_TURNO', d.zona_id, d.sede_id,
                       CAST(NULL AS smallint), d.fecha_operativa, d.turno, d.inicio, d.fin
                  FROM (%s) d) a
              JOIN agente ag ON ag.id = a.agente_id
              JOIN zona z ON z.id = a.zona_id
              LEFT JOIN LATERAL (
                SELECT x.sede_id FROM solicitud x
                 WHERE x.agente_id = a.agente_id AND x.estado = 'AUTORIZADA'
                   AND x.fecha_operativa = a.fecha_operativa AND x.turno = a.turno
                   AND cambio_vigente(x)
                 ORDER BY x.id DESC LIMIT 1) so ON true
              LEFT JOIN sede s ON s.id = coalesce(so.sede_id, a.sede_despacho_id, a.sede_id)
              -- El puesto que le tocaba (como mucho uno por turno programado, lo garantiza la base).
              LEFT JOIN relevo re ON re.asignacion_id = a.id
              -- Desde cuándo cuentan sus ubicaciones y si ya llegó: una sola vez por agente
              -- (OFFSET 0), no una por cada lectura. En un doble turno, desde que empieza: las de
              -- antes son del turno que terminó (hallazgo 303, regla 8).
              CROSS JOIN LATERAL (
                SELECT coalesce(ubicaciones_desde(a.id), a.inicio) AS hora,
                       llegada_a_su_turno(a.id) AS llegada
                OFFSET 0) desde
              LEFT JOIN LATERAL (
                SELECT %s FROM lectura_ubicacion l
                 WHERE l.agente_id = a.agente_id
                   AND l.hora_recepcion >= desde.hora
                   AND coalesce(l.hora_toma, l.hora_celular) BETWEEN desde.hora AND a.fin
                   AND NOT l.hora_futura
                   AND (desde.llegada IS NOT NULL
                        OR coalesce(l.hora_toma, l.hora_celular) >= a.inicio - interval '10 minutes')
                 ORDER BY coalesce(l.hora_toma, l.hora_celular) DESC LIMIT 1) lu ON true
              LEFT JOIN LATERAL (
                SELECT %s FROM lectura_ubicacion l
                 WHERE l.agente_id = a.agente_id
                   AND l.hora_recepcion >= desde.hora
                   AND coalesce(l.hora_toma, l.hora_celular) BETWEEN desde.hora AND a.fin
                   AND %s
                   AND (desde.llegada IS NOT NULL
                        OR coalesce(l.hora_toma, l.hora_celular) >= a.inicio - interval '10 minutes')
                 ORDER BY coalesce(l.hora_toma, l.hora_celular) DESC LIMIT 1) lc ON true
              -- Hallazgo 300: su celular registrado y su código sin usar (como mucho uno de cada
              -- uno por agente, lo garantiza la base), cuándo dejó de estar registrado el último y
              -- su última respuesta al aviso vigente.
              LEFT JOIN app_dispositivo dv ON dv.agente_id = a.agente_id AND dv.revocado_en IS NULL
              LEFT JOIN app_activacion ac ON ac.agente_id = a.agente_id AND ac.usado_en IS NULL
                                         AND ac.anulado_en IS NULL
              LEFT JOIN LATERAL (
                SELECT x.revocado_en FROM app_dispositivo x
                 WHERE x.agente_id = a.agente_id AND x.revocado_en IS NOT NULL
                 ORDER BY x.id DESC LIMIT 1) rv ON true
              LEFT JOIN LATERAL (
                SELECT k.aceptado FROM consentimiento k
                 WHERE k.agente_id = a.agente_id
                   AND k.version = (SELECT t.version FROM texto_consentimiento t
                                     WHERE t.vigente_desde IS NOT NULL
                                       AND t.vigente_desde <= CAST(:h AS timestamptz)
                                     ORDER BY t.vigente_desde DESC, t.version DESC LIMIT 1)
                 ORDER BY k.id DESC LIMIT 1) co ON true
             WHERE CAST(:h AS timestamptz)
                   BETWEEN a.inicio - make_interval(mins => CAST(:m AS integer)) AND a.fin
               AND (CAST(:h AS timestamptz) >= a.inicio - interval '10 minutes'
                    OR desde.llegada IS NOT NULL)
               -- Quien falta que marque su doble turno todavía no está de turno (D273).
               AND NOT %s
               AND NOT EXISTS (SELECT 1 FROM salida_por_relevo v
                                WHERE v.agente_id = a.agente_id AND v.turno = a.turno
                                  AND v.fecha_operativa = a.fecha_operativa
                                  AND v.salida_en <= CAST(:h AS timestamptz))
             ORDER BY a.agente_id, a.inicio DESC, a.id NULLS FIRST
            """
                .formatted(
                    DobleTurno.DEL_TURNO,
                    CAMPOS_LECTURA,
                    CAMPOS_CONFIABLE,
                    ES_CONFIABLE,
                    DobleTurno.COBERTURA_SIN_MARCAR))
        .param("h", utc(ahora))
        .param("m", Turnos.LLEGADA_DESDE.toMinutes())
        .param("f", t.fechaOperativa())
        .param("t", t.turno().name())
        .param("ini", utc(turnos.inicio(t)))
        .param("fin", utc(turnos.fin(t)))
        .query(
            (rs, n) -> {
              Short sede = rs.getShort("sede_id");
              boolean conSede = !rs.wasNull();
              return new AgenteEnTurno(
                  rs.getLong("agente_id"),
                  rs.getString("agente"),
                  rs.getString("tipo"),
                  rs.getString("zona"),
                  conSede ? sede : null,
                  rs.getString("sede_codigo"),
                  rs.getString("sede_nombre"),
                  conSede ? rs.getBigDecimal("s_lat").doubleValue() : null,
                  conSede ? rs.getBigDecimal("s_lon").doubleValue() : null,
                  conSede ? rs.getInt("radio_m") : null,
                  leerLectura(rs),
                  leerLectura(rs, "c"),
                  new MotivoSinUbicacion.SuApp(
                      rs.getBoolean("ap_activa"),
                      instante(rs, "ap_codigo_vence"),
                      instante(rs, "ap_revocado"),
                      booleano(rs, "ap_aviso"),
                      booleano(rs, "ap_gps"),
                      rs.getString("ap_permiso"),
                      instante(rs, "ap_estado"),
                      instante(rs, "ap_contacto"),
                      instante(rs, "turno_desde")),
                  rs.getBoolean("puesto_cubierto"),
                  rs.getBoolean("sin_celular"));
            })
        .list();
  }

  /** Última lectura confiable ANTERIOR a esa hora (para detectar saltos imposibles). */
  public Optional<Lectura> anteriorConfiable(long agenteId, Instant hora) {
    return jdbc.sql(
            "SELECT "
                + CAMPOS_LECTURA
                + " FROM lectura_ubicacion l WHERE l.agente_id = :a"
                + " AND coalesce(l.hora_toma, l.hora_celular) < :h"
                + " AND NOT l.baja_confianza AND NOT l.salto_imposible AND NOT l.hora_futura"
                + " AND NOT l.simulada"
                + " ORDER BY coalesce(l.hora_toma, l.hora_celular) DESC LIMIT 1")
        .param("a", agenteId)
        .param("h", OffsetDateTime.ofInstant(hora, java.time.ZoneOffset.UTC))
        .query((rs, n) -> leerLectura(rs))
        .optional();
  }

  /**
   * Datos que solo trae una lectura de la app (F2.2).
   *
   * @param edadMs cuánto tiempo pasó entre la toma y el envío, medido con el reloj interno del
   *     celular (no cambia si se cambia la hora en los ajustes); null si no se pudo medir
   */
  public record DatosApp(
      Integer edadMs, Integer secuencia, boolean simulada, String proveedor, long dispositivoId) {}

  /** Guarda una lectura nueva. Si el mismo envío llega dos veces (mismo uuid), no se duplica. */
  public Optional<Long> guardarLectura(
      java.util.UUID uuid,
      long agenteId,
      double latitud,
      double longitud,
      double precisionM,
      Integer bateria,
      Instant horaCelular,
      ReglasGps.Resultado r,
      String origen) {
    return guardarLectura(
        uuid, agenteId, latitud, longitud, precisionM, bateria, horaCelular, r, origen, null);
  }

  /**
   * Igual, con los datos de la app. La hora de la toma la calcula la base con SU hora (hora de
   * recepción menos la edad que midió el celular): así nunca queda después de la recepción.
   */
  public Optional<Long> guardarLectura(
      java.util.UUID uuid,
      long agenteId,
      double latitud,
      double longitud,
      double precisionM,
      Integer bateria,
      Instant horaCelular,
      ReglasGps.Resultado r,
      String origen,
      DatosApp app) {
    return jdbc.sql(
            """
            INSERT INTO lectura_ubicacion (uuid, agente_id, latitud, longitud, precision_m, bateria,
                   hora_celular, distancia_m, estado, baja_confianza, salto_imposible, hora_futura,
                   tardia, origen, hora_toma, edad_envio_ms, secuencia, simulada, proveedor,
                   dispositivo_id)
            VALUES (:uuid, :a, :lat, :lon, :p, :b, :h, :d, :e, :baja, :salto, :fut, :tar, :o,
                    CASE WHEN CAST(:edad AS integer) IS NULL THEN NULL
                         ELSE now() - make_interval(secs => CAST(:edad AS integer) / 1000.0) END,
                    :edad, :sec, :sim, :prov, :disp)
            ON CONFLICT (uuid) DO NOTHING RETURNING id
            """)
        .param("uuid", uuid)
        .param("a", agenteId)
        .param("lat", BigDecimal.valueOf(latitud).setScale(6, java.math.RoundingMode.HALF_UP))
        .param("lon", BigDecimal.valueOf(longitud).setScale(6, java.math.RoundingMode.HALF_UP))
        .param("p", BigDecimal.valueOf(precisionM).setScale(1, java.math.RoundingMode.HALF_UP))
        .param("b", bateria, Types.SMALLINT)
        .param("h", OffsetDateTime.ofInstant(horaCelular, java.time.ZoneOffset.UTC))
        .param("d", r == null ? null : r.distanciaM(), Types.NUMERIC)
        .param("e", r == null ? null : r.estado().name(), Types.VARCHAR)
        .param("baja", r != null && r.bajaConfianza())
        .param("salto", r != null && r.saltoImposible())
        .param("fut", r != null && r.horaFutura())
        .param("tar", r != null && r.tardia())
        .param("o", origen)
        .param("edad", app == null ? null : app.edadMs(), Types.INTEGER)
        .param("sec", app == null ? null : app.secuencia(), Types.INTEGER)
        .param("sim", app != null && app.simulada())
        .param("prov", app == null ? null : app.proveedor(), Types.VARCHAR)
        .param("disp", app == null ? null : app.dispositivoId(), Types.BIGINT)
        .query(Long.class)
        .optional();
  }

  /** Puesto al que va el agente como retén enviado (en camino) en ese turno, si va a alguno. */
  public Optional<Long> puestoDelRetenEnCamino(long agenteId, LocalDate fecha, String turno) {
    return jdbc.sql(
            """
            SELECT e.relevo_id FROM envio_reten e JOIN relevo r ON r.id = e.relevo_id
             WHERE e.agente_id = :a AND e.estado = 'EN_CAMINO'
               AND r.fecha_operativa = :f AND r.turno = :t
             ORDER BY e.id DESC LIMIT 1
            """)
        .param("a", agenteId)
        .param("f", fecha)
        .param("t", turno)
        .query(Long.class)
        .optional();
  }

  /** Puesto al que va el agente por un cambio de sede autorizado (sin llegada), si va a alguno. */
  public Optional<Long> puestoDelCambioEnCamino(long agenteId, LocalDate fecha, String turno) {
    return jdbc.sql(
            """
            SELECT x.relevo_id FROM solicitud x
             WHERE x.agente_id = :a AND x.tipo = 'CAMBIO_SEDE' AND x.estado = 'AUTORIZADA'
               AND x.llegada_en IS NULL AND x.fecha_operativa = :f AND x.turno = :t
             ORDER BY x.id DESC LIMIT 1
            """)
        .param("a", agenteId)
        .param("f", fecha)
        .param("t", turno)
        .query(Long.class)
        .optional();
  }

  /**
   * Si el agente ya llegó como retén o por cambio de sede en ese turno, o ya marcó su doble turno y
   * no lo terminó (D273).
   */
  public boolean llegoComoCobertura(long agenteId, LocalDate fecha, String turno) {
    return jdbc.sql(
            """
            SELECT EXISTS (SELECT 1 FROM envio_reten e JOIN relevo r ON r.id = e.relevo_id
                            WHERE e.agente_id = :a AND e.estado = 'LLEGO'
                              AND r.fecha_operativa = :f AND r.turno = :t)
                OR EXISTS (SELECT 1 FROM solicitud x
                            WHERE x.agente_id = :a AND x.tipo = 'CAMBIO_SEDE'
                              AND x.estado = 'AUTORIZADA' AND x.llegada_en IS NOT NULL
                              AND x.fecha_operativa = :f AND x.turno = :t)
                OR EXISTS (SELECT 1 FROM solicitud x JOIN contingencia c ON c.solicitud_id = x.id
                            WHERE x.agente_id = :a AND x.tipo = 'DOBLE_TURNO'
                              AND x.estado = 'AUTORIZADA' AND x.termino_en IS NULL
                              AND x.fecha_operativa = :f AND x.turno = :t)
            """)
        .param("a", agenteId)
        .param("f", fecha)
        .param("t", turno)
        .query(Boolean.class)
        .single();
  }

  /**
   * Puesto que ocupa el agente en ese turno, para el relevo de equipos: el que cubre como retén o
   * por cambio de sede (primero), o el suyo de titular ya validado.
   *
   * <p>Hallazgo 306: a esa hora. Una cobertura en doble turno termina a las horas autorizadas:
   * después ya no lo ocupa. Si no, a quien cubrió de 07:00 a 11:00 se le daba por registrada la
   * llegada a su turno de las 19:00.
   */
  public Optional<Long> puestoOcupado(long agenteId, LocalDate fecha, String turno, Instant hora) {
    return jdbc.sql(
            """
            SELECT r.id FROM relevo r JOIN asignacion a ON a.id = r.asignacion_id
             WHERE r.fecha_operativa = :f AND r.turno = :t AND (
                   (r.estado IN ('VALIDADO', 'VALIDADO_CON_EXCEPCION') AND a.agente_id = :a
                    AND a.fin > CAST(:h AS timestamptz))
                OR (r.estado = 'CUBIERTO_RETEN' AND EXISTS (
                      SELECT 1 FROM envio_reten e WHERE e.relevo_id = r.id AND e.estado = 'LLEGO'
                         AND e.agente_id = :a))
                OR (r.estado = 'CUBIERTO_CAMBIO_SEDE' AND EXISTS (
                      SELECT 1 FROM solicitud x WHERE x.relevo_id = r.id
                         AND x.tipo = 'CAMBIO_SEDE' AND x.estado = 'AUTORIZADA'
                         AND x.llegada_en IS NOT NULL AND x.agente_id = :a)))
             ORDER BY (r.estado LIKE 'CUBIERTO%') DESC, r.id DESC LIMIT 1
            """)
        .param("h", utc(hora))
        .param("a", agenteId)
        .param("f", fecha)
        .param("t", turno)
        .query(Long.class)
        .optional();
  }

  /**
   * Bloquea el puesto hasta el final de la operación (otra persona que lo valide al mismo tiempo
   * espera) y dice si sigue pendiente.
   */
  public boolean bloquearSiPendiente(long relevoId) {
    return jdbc.sql("SELECT estado = 'PENDIENTE' FROM relevo WHERE id = :id FOR UPDATE")
        .param("id", relevoId)
        .query(Boolean.class)
        .optional()
        .orElse(false);
  }

  /** El sistema registra la llegada del retén (V27): solo si sigue en camino. */
  public int registrarLlegadaRetenPorSistema(long envioId, double distanciaM, long lecturaId) {
    return jdbc.sql(
            """
            UPDATE envio_reten SET estado = 'LLEGO', llegada_distancia_m = :d, llegada_lectura_id = :l,
                   cerrado_por_sistema = true, version = version + 1
             WHERE id = :id AND estado = 'EN_CAMINO'
            """)
        .param("d", distanciaM)
        .param("l", lecturaId)
        .param("id", envioId)
        .update();
  }

  /** Contingencia del retén cuya llegada registró el sistema (V27). */
  public long registrarContingenciaPorSistema(
      Relevo r, long agenteQueCubre, long asignacionReten, long bitacoraId) {
    return jdbc.sql(
            """
            INSERT INTO contingencia (tipo, relevo_id, sede_id, fecha_operativa, turno,
                   agente_que_cubre_id, asignacion_reten_id, bitacora_id, creado_por,
                   creado_por_sistema)
            VALUES ('DESPACHO_RETEN', :r, :s, :f, :t, :a, :ar, :b, NULL, true) RETURNING id
            """)
        .param("r", r.id())
        .param("s", r.sedeId())
        .param("f", r.fechaOperativa())
        .param("t", r.turno())
        .param("a", agenteQueCubre)
        .param("ar", asignacionReten)
        .param("b", bitacoraId)
        .query(Long.class)
        .single();
  }

  /**
   * Puesto de titular de un agente en un turno, si lo tiene y a esa hora no terminó (una cobertura
   * en doble turno termina a las horas autorizadas, hallazgo 306). No es el de una cobertura por
   * horas en su misma sede que todavía no marca (D273): esa va por {@link #coberturaPorMarcar}.
   */
  public Optional<Long> puestoDelTitular(
      long agenteId, LocalDate fecha, String turno, Instant hora) {
    return jdbc.sql(
            """
            SELECT r.id FROM relevo r JOIN asignacion a ON a.id = r.asignacion_id
             WHERE a.agente_id = :a AND a.tipo = 'TITULAR' AND a.estado <> 'CANCELADA'
               AND r.fecha_operativa = :f AND r.turno = :t
               AND a.fin > CAST(:h AS timestamptz)
               AND NOT %s
             ORDER BY r.id LIMIT 1
            """
                .formatted(DobleTurno.COBERTURA_SIN_MARCAR))
        .param("h", utc(hora))
        .param("a", agenteId)
        .param("f", fecha)
        .param("t", turno)
        .query(Long.class)
        .optional();
  }

  /**
   * Última lectura que envió la app del agente, con lo que hace falta para decidir si su llegada se
   * valida sola.
   */
  public record LecturaDeApp(
      Lectura lectura,
      boolean simulada,
      boolean tardia,
      boolean conHoraDeToma,
      Long dispositivoId) {}

  public Optional<LecturaDeApp> ultimaLecturaDeApp(long agenteId) {
    return jdbc.sql(
            "SELECT "
                + CAMPOS_LECTURA
                + ", l.simulada, l.tardia, l.hora_toma IS NOT NULL AS con_toma, l.dispositivo_id"
                + " FROM lectura_ubicacion l WHERE l.agente_id = :a AND l.origen = 'APP'"
                + " AND NOT l.hora_futura" // hallazgo 151
                + " ORDER BY coalesce(l.hora_toma, l.hora_celular) DESC LIMIT 1")
        .param("a", agenteId)
        .query(
            (rs, n) ->
                new LecturaDeApp(
                    leerLectura(rs),
                    rs.getBoolean("simulada"),
                    rs.getBoolean("tardia"),
                    rs.getBoolean("con_toma"),
                    largo(rs, "dispositivo_id")))
        .optional();
  }

  /**
   * Hallazgo 297: si esa lectura se midió fuera de la geocerca y DESPUÉS se corrigió el punto o el
   * radio de la sede, o se le agregó un pin que sigue vigente. La lectura guarda lo que se midió al
   * recibirla (no se recalcula), y por eso la base no la acepta para una llegada. Solo lee.
   */
  public boolean medidaFueraAntesDeCorregirLaGeocerca(long lecturaId, short sedeId) {
    return jdbc.sql(
            """
            SELECT l.estado <> 'EN_PUESTO'
                   AND (EXISTS (SELECT 1 FROM sede_geocerca_historial h
                                 WHERE h.sede_id = :s AND h.hora > l.hora_recepcion)
                     OR EXISTS (SELECT 1 FROM sede_punto p
                                 WHERE p.sede_id = :s AND p.activo
                                   AND p.creado_en > l.hora_recepcion))
              FROM lectura_ubicacion l WHERE l.id = :l
            """)
        .param("l", lecturaId)
        .param("s", sedeId)
        .query(Boolean.class)
        .optional()
        .orElse(false);
  }

  /**
   * El sistema valida la llegada del titular con la lectura de su app (D164). La base lo vuelve a
   * comprobar con su candado (V26): sin una lectura válida, no se valida.
   */
  public int validarPorSistema(long relevoId, long lecturaId, double distanciaM, Integer fase) {
    return cerrarPorSistema(relevoId, "VALIDADO", lecturaId, distanciaM, fase);
  }

  /**
   * El sistema cierra un puesto pendiente con la llegada que probó la app: del titular (VALIDADO),
   * del retén (CUBIERTO_RETEN), del cambio de sede (CUBIERTO_CAMBIO_SEDE) o de quien se queda en
   * doble turno (CUBIERTO_DOBLE_TURNO, D273). El candado de la base (V26, V27, V42) vuelve a
   * comprobar la lectura.
   */
  public int cerrarPorSistema(
      long relevoId, String estado, long lecturaId, double distanciaM, Integer fase) {
    return jdbc.sql(
            """
            UPDATE relevo SET estado = :e, lectura_id = :l, distancia_m = :d,
                   fase_al_validar = :f, validado_por_sistema = true, validado_en = now(),
                   version = version + 1
             WHERE id = :id AND estado = 'PENDIENTE'
            """)
        .param("e", estado)
        .param("l", lecturaId)
        .param("d", distanciaM)
        .param("f", fase, Types.SMALLINT)
        .param("id", relevoId)
        .update();
  }

  /**
   * Resumen vivo del agente: solo avanza con lecturas más nuevas que la que ya tiene.
   *
   * @param fueraUltimaEn hora real de la última lectura que probó «fuera» (null si no hay)
   */
  public void actualizarEstadoAgente(
      long agenteId,
      long lecturaId,
      Instant horaCelular,
      String estadoGps,
      Double distanciaM,
      double precisionM,
      Integer bateria,
      int fueraConsecutivas,
      Instant fueraUltimaEn) {
    jdbc.sql(
            """
            INSERT INTO estado_agente_actual (agente_id, ultima_lectura_id, hora_ultima_lectura,
                   estado_gps, distancia_m, precision_m, bateria, lecturas_fuera_consecutivas,
                   fuera_ultima_en, actualizado_en)
            VALUES (:a, :l, :h, :e, :d, :p, :b, :c, :fu, now())
            ON CONFLICT (agente_id) DO UPDATE SET ultima_lectura_id = EXCLUDED.ultima_lectura_id,
                   hora_ultima_lectura = EXCLUDED.hora_ultima_lectura,
                   estado_gps = EXCLUDED.estado_gps, distancia_m = EXCLUDED.distancia_m,
                   precision_m = EXCLUDED.precision_m, bateria = EXCLUDED.bateria,
                   lecturas_fuera_consecutivas = EXCLUDED.lecturas_fuera_consecutivas,
                   fuera_ultima_en = EXCLUDED.fuera_ultima_en,
                   actualizado_en = now()
             WHERE estado_agente_actual.hora_ultima_lectura IS NULL
                OR estado_agente_actual.hora_ultima_lectura <= EXCLUDED.hora_ultima_lectura
            """)
        .param("a", agenteId)
        .param("l", lecturaId)
        .param("h", OffsetDateTime.ofInstant(horaCelular, java.time.ZoneOffset.UTC))
        .param("e", estadoGps)
        .param("d", distanciaM, Types.NUMERIC)
        .param("p", BigDecimal.valueOf(precisionM).setScale(1, java.math.RoundingMode.HALF_UP))
        .param("b", bateria, Types.SMALLINT)
        .param("c", fueraConsecutivas)
        .param(
            "fu",
            fueraUltimaEn == null
                ? null
                : OffsetDateTime.ofInstant(fueraUltimaEn, java.time.ZoneOffset.UTC),
            Types.TIMESTAMP_WITH_TIMEZONE)
        .update();
  }

  /**
   * Registra que una persona consultó datos de ubicación (regla 8). Para no llenar el registro con
   * cada actualización automática de la pantalla, se anota una vez cada 30 minutos por persona y
   * recurso.
   */
  public void registrarAccesoUbicacion(long usuarioId, String recurso, Short zonaId) {
    jdbc.sql(
            """
            INSERT INTO acceso_ubicacion_log (usuario_id, recurso, zona_id)
            SELECT :u, :r, :z
             WHERE NOT EXISTS (SELECT 1 FROM acceso_ubicacion_log
                                WHERE usuario_id = :u AND recurso = :r
                                  AND hora > now() - interval '30 minutes')
            """)
        .param("u", usuarioId)
        .param("r", recurso)
        .param("z", zonaId, Types.SMALLINT)
        .update();
  }

  /**
   * La cuenta de lecturas «fuera» seguidas de un agente.
   *
   * @param ultimaEn hora real de la última lectura que probó «fuera» (null si no hay o no se sabe)
   */
  public record FueraSeguidas(int cuenta, Instant ultimaEn) {}

  public FueraSeguidas fueraSeguidas(long agenteId) {
    return jdbc.sql(
            """
            SELECT lecturas_fuera_consecutivas, fuera_ultima_en FROM estado_agente_actual
             WHERE agente_id = :a
            """)
        .param("a", agenteId)
        .query((rs, n) -> new FueraSeguidas(rs.getInt(1), instante(rs, "fuera_ultima_en")))
        .optional()
        .orElse(new FueraSeguidas(0, null));
  }

  /**
   * Hallazgo 221: cuánto tiempo puede pasar entre dos lecturas «fuera» para que cuenten como
   * seguidas (los minutos de Configuración y nunca menos de 3 veces el intervalo de envío).
   */
  public java.time.Duration ventanaFuera() {
    return ReglasGps.ventanaFuera(
        configEntero("gps.fuera_ventana_min", 15), configEntero("gps.intervalo_envio_seg", 120));
  }
}
