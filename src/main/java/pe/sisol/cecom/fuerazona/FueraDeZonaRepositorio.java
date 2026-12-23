package pe.sisol.cecom.fuerazona;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import pe.sisol.cecom.dominio.Turnos;
import pe.sisol.cecom.operacion.DobleTurno;

/**
 * Alertas «salió de su puesto» (D227, tipo FUERA_GEOCERCA de la tabla alerta), «ubicación simulada»
 * (D247, tipo UBICACION_SIMULADA) y «sin señal» (D249, tipo SIN_UBICACION): se ven y se atienden en
 * el mismo panel.
 */
@Repository
public class FueraDeZonaRepositorio {

  static final String TIPO = "FUERA_GEOCERCA";
  static final String TIPO_SIMULADA = "UBICACION_SIMULADA";
  static final String TIPO_SIN_UBICACION = "SIN_UBICACION";

  /** Los tres tipos de este panel. */
  private static final String DE_ESTE_PANEL =
      "('FUERA_GEOCERCA', 'UBICACION_SIMULADA', 'SIN_UBICACION')";

  /**
   * D249: lo que se sabe del celular vigente de un agente para la alerta «sin señal».
   *
   * @param ultima cuándo llegó su última ubicación (null si nunca llegó ninguna)
   * @param contacto la última vez que su celular habló con el servidor
   * @param gpsActivo lo último que informó su app (null si no informó)
   * @param permiso PRECISA, APROXIMADA o NINGUNO (null si no informó)
   * @param conCelularDesde cuándo se le quitó su última marca «No tiene celular» (D275); null si
   *     nunca la tuvo
   */
  public record Senal(
      Instant ultima,
      Instant contacto,
      Boolean gpsActivo,
      String permiso,
      Instant conCelularDesde) {}

  /** Una alerta tal como la muestra la consola. */
  public record AlertaFila(
      long id,
      String tipo,
      long agenteId,
      String agente,
      Short sedeId,
      String sede,
      String zona,
      Instant inicio,
      Instant fin,
      Instant regresoEn,
      String detalle,
      Instant atendidaEn,
      String atendidaPor,
      String nota) {}

  /** Dónde estuvo el agente dentro de su geocerca por última vez. */
  public record EnPuesto(short sedeId, Instant hora) {}

  /**
   * D265: una llegada del turno que empieza que todavía no liberó a nadie.
   *
   * @param salienteId el puesto que se entrega
   * @param entranteId el puesto del turno siguiente, en la misma sede, al que ya llegó alguien
   * @param llego cuándo llegó
   */
  public record RelevoLibre(long salienteId, long entranteId, Instant llego) {}

  private final JdbcClient jdbc;

  public FueraDeZonaRepositorio(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  private static OffsetDateTime utc(Instant i) {
    return OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
  }

  private static Instant instante(Timestamp t) {
    return t == null ? null : t.toInstant();
  }

  // ------------------------------------------------------------------ estado del agente

  public Optional<EnPuesto> enPuesto(long agenteId) {
    return jdbc.sql(
            """
            SELECT en_puesto_sede_id, en_puesto_en FROM estado_agente_actual
             WHERE agente_id = :a AND en_puesto_sede_id IS NOT NULL
            """)
        .param("a", agenteId)
        .query(
            (rs, n) -> new EnPuesto(rs.getShort("en_puesto_sede_id"), instante(rs.getTimestamp(2))))
        .optional();
  }

  /** Anota que el agente estuvo dentro de la geocerca de esa sede (nunca retrocede la hora). */
  public void anotarEnPuesto(long agenteId, short sedeId, Instant hora) {
    jdbc.sql(
            """
            UPDATE estado_agente_actual SET en_puesto_sede_id = :s, en_puesto_en = :h
             WHERE agente_id = :a AND (en_puesto_en IS NULL OR en_puesto_en <= :h)
            """)
        .param("a", agenteId)
        .param("s", sedeId)
        .param("h", utc(hora))
        .update();
  }

  /**
   * D228: el agente está fuera de la geocerca (al menos una lectura confiable fuera, seguida)
   * después de haber estado dentro de ESA sede desde esa hora.
   *
   * <p>Hallazgo 221: solo si esa lectura «fuera» es reciente (tomada desde «fueraDesde»). Una
   * lectura «fuera» suelta de hace horas ya no deja al celular enviando cada 30 segundos.
   */
  public boolean fueraTrasEstarEnPuesto(
      long agenteId, short sedeId, Instant desde, Instant fueraDesde) {
    return jdbc.sql(
                """
            SELECT count(*) FROM estado_agente_actual
             WHERE agente_id = :a AND lecturas_fuera_consecutivas >= 1
               AND fuera_ultima_en >= :v
               AND en_puesto_sede_id = :s AND en_puesto_en >= :d
            """)
            .param("a", agenteId)
            .param("s", sedeId)
            .param("d", utc(desde))
            .param("v", utc(fueraDesde))
            .query(Integer.class)
            .single()
        > 0;
  }

  // ------------------------------------------------------------------ quien entrega (D265)

  /** Si el agente ya entregó su puesto de ese turno a quien llegó a relevarlo. */
  public boolean salioPorRelevo(long agenteId, Turnos.TurnoOperativo t) {
    return jdbc.sql(
            """
            SELECT EXISTS (SELECT 1 FROM salida_por_relevo
                            WHERE agente_id = :a AND fecha_operativa = :f AND turno = :t)
            """)
        .param("a", agenteId)
        .param("f", t.fechaOperativa())
        .param("t", t.turno().name())
        .query(Boolean.class)
        .single();
  }

  /**
   * La llegada más antigua del turno siguiente, en la misma sede, que puede liberar al agente que
   * ocupa un puesto en ese turno: registrada a esa hora o antes y sin usar por otro que salió. No
   * cuenta la de alguien que también entrega un puesto en esa sede. Vacío si no hay ninguna, o si
   * el agente sigue en la misma sede en el turno siguiente (no entrega nada). Un doble turno
   * autorizado que todavía no marca no dice que se queda (D273).
   *
   * <p>Hallazgo 304: quien dobló pocas horas en esa sede y ya las terminó no entrega nada a esa
   * hora: cuando vuelve a su turno, su llegada sí libera a un compañero. Antes saltaba «salió de su
   * puesto» contra él.
   *
   * @param inicio cuándo empieza el turno «t», según el horario vigente
   * @param fin cuándo termina
   */
  public Optional<RelevoLibre> relevoLibre(
      long agenteId,
      short sedeId,
      Turnos.TurnoOperativo t,
      Instant inicio,
      Instant fin,
      Instant hora) {
    Turnos.TurnoOperativo siguiente = Turnos.siguiente(t);
    return jdbc.sql(
            """
            SELECT sal.id AS saliente, ent.id AS entrante, ent.validado_en
              FROM relevo sal
              JOIN relevo ent ON ent.sede_id = sal.sede_id
                             AND ent.fecha_operativa = :fs AND ent.turno = :ts
             WHERE sal.sede_id = :s AND sal.fecha_operativa = :f AND sal.turno = :t
               AND ocupante_del_puesto(sal.id) = :a
               AND ent.estado IN ('VALIDADO', 'VALIDADO_CON_EXCEPCION', 'CUBIERTO_RETEN',
                                  'CUBIERTO_CAMBIO_SEDE')
               AND ent.validado_en <= :h
               AND ocupante_del_puesto(ent.id) IS NOT NULL
               -- Nadie se releva a sí mismo (lo mismo exige la base al anotar la salida).
               AND ocupante_del_puesto(ent.id) <> :a
               AND NOT EXISTS (SELECT 1 FROM salida_por_relevo v
                                WHERE v.saliente_id = sal.id OR v.entrante_id = ent.id)
               AND NOT EXISTS (SELECT 1 FROM relevo o
                                WHERE o.sede_id = sal.sede_id AND o.turno = sal.turno
                                  AND o.fecha_operativa = sal.fecha_operativa
                                  AND ocupante_del_puesto(o.id) = ocupante_del_puesto(ent.id)
                                  AND (o.estado <> 'CUBIERTO_DOBLE_TURNO' OR EXISTS (
                                        SELECT 1 FROM (%s) d
                                         WHERE d.agente_id = ocupante_del_puesto(o.id)
                                           AND d.fin > :h))
                                  AND NOT EXISTS (
                                        SELECT 1 FROM asignacion p
                                         WHERE p.id = o.asignacion_id AND p.fin <= :h
                                           AND p.agente_id = ocupante_del_puesto(o.id)))
               AND NOT EXISTS (SELECT 1 FROM asignacion n
                                WHERE n.agente_id = :a AND n.estado <> 'CANCELADA'
                                  AND n.fecha_operativa = :fs AND n.turno = :ts
                                  AND coalesce(n.sede_despacho_id, n.sede_id) = sal.sede_id)
               AND NOT EXISTS (SELECT 1 FROM solicitud n
                                WHERE n.agente_id = :a AND n.estado = 'AUTORIZADA'
                                  AND n.fecha_operativa = :fs AND n.turno = :ts
                                  AND n.tipo = 'DOBLE_TURNO' AND n.sede_id = sal.sede_id
                                  AND EXISTS (SELECT 1 FROM contingencia c
                                               WHERE c.solicitud_id = n.id))
             ORDER BY ent.validado_en, ent.id, sal.id LIMIT 1
            """
                .formatted(DobleTurno.DEL_TURNO))
        .param("ini", utc(inicio))
        .param("fin", utc(fin))
        .param("a", agenteId)
        .param("s", sedeId)
        .param("f", t.fechaOperativa())
        .param("t", t.turno().name())
        .param("fs", siguiente.fechaOperativa())
        .param("ts", siguiente.turno().name())
        .param("h", utc(hora))
        .query(
            (rs, n) ->
                new RelevoLibre(
                    rs.getLong("saliente"),
                    rs.getLong("entrante"),
                    instante(rs.getTimestamp("validado_en"))))
        .optional();
  }

  /**
   * Anota que el agente se fue con esa llegada. Devuelve false si en ese mismo instante la usó otro
   * que también salía (una llegada no libera a dos: lo cuida la base).
   */
  public boolean anotarSalida(long agenteId, RelevoLibre r, Instant hora) {
    return jdbc.sql(
                """
                INSERT INTO salida_por_relevo (saliente_id, entrante_id, agente_id, sede_id,
                       fecha_operativa, turno, relevo_llego_en, salida_en)
                SELECT sal.id, ent.id, :a, sal.sede_id, sal.fecha_operativa, sal.turno,
                       ent.validado_en, :h
                  FROM relevo sal CROSS JOIN relevo ent
                 WHERE sal.id = :sal AND ent.id = :ent
                ON CONFLICT DO NOTHING
                """)
            .param("a", agenteId)
            .param("h", utc(hora))
            .param("sal", r.salienteId())
            .param("ent", r.entranteId())
            .update()
        == 1;
  }

  // ------------------------------------------------------------------ alertas

  /** Número de la alerta del agente que sigue abierta (no volvió) en ese turno, si hay. */
  public Optional<Long> abierta(long agenteId, LocalDate fecha, String turno) {
    return jdbc.sql(
            """
            SELECT id FROM alerta
             WHERE tipo = 'FUERA_GEOCERCA' AND agente_id = :a AND regreso_en IS NULL
               AND fecha_operativa = :f AND turno = :t
             ORDER BY id DESC LIMIT 1
            """)
        .param("a", agenteId)
        .param("f", fecha)
        .param("t", turno)
        .query(Long.class)
        .optional();
  }

  /** Crea la alerta. La clave lleva la lectura que la disparó: un reintento no la duplica. */
  public Optional<Long> abrir(
      String tipo,
      long agenteId,
      short sedeId,
      short zonaId,
      LocalDate fecha,
      String turno,
      Instant inicio,
      long lecturaId,
      String detalle) {
    return abrir(
        tipo, tipo + ":" + lecturaId, agenteId, sedeId, zonaId, fecha, turno, inicio, detalle);
  }

  /** Crea una alerta con esa clave: si ya existe una con la misma, no la duplica. */
  public Optional<Long> abrir(
      String tipo,
      String clave,
      long agenteId,
      short sedeId,
      short zonaId,
      LocalDate fecha,
      String turno,
      Instant inicio,
      String detalle) {
    return jdbc.sql(
            """
            INSERT INTO alerta (tipo, clave_unica, sede_id, zona_id, agente_id, fecha_operativa,
                                turno, inicio, detalle)
            VALUES (:tipo, :c, :s, :z, :a, :f, :t, :i, :d)
            ON CONFLICT (clave_unica) DO NOTHING RETURNING id
            """)
        .param("tipo", tipo)
        .param("c", clave)
        .param("s", sedeId)
        .param("z", zonaId)
        .param("a", agenteId)
        .param("f", fecha)
        .param("t", turno)
        .param("i", utc(inicio))
        .param("d", detalle, Types.VARCHAR)
        .query(Long.class)
        .optional();
  }

  /**
   * El agente volvió: se anota la hora. Si nadie la había atendido, se cierra sola (ya no hace
   * falta llamar). Devuelve cuántas cambiaron.
   */
  public int anotarRegreso(long agenteId, LocalDate fecha, String turno, Instant hora) {
    return jdbc.sql(
            """
            UPDATE alerta SET regreso_en = :h,
                   fin = CASE WHEN silenciada_por IS NULL THEN :h ELSE fin END
             WHERE tipo = 'FUERA_GEOCERCA' AND agente_id = :a AND regreso_en IS NULL
               AND fecha_operativa = :f AND turno = :t
            """)
        .param("a", agenteId)
        .param("f", fecha)
        .param("t", turno)
        .param("h", utc(hora))
        .update();
  }

  /**
   * D247: ¿el agente ya tiene una alerta de ubicación simulada que cubre este momento? Una sin
   * atender (de cualquier turno), o una atendida después de esa hora (el plazo para que la quite).
   */
  public boolean simuladaVigente(long agenteId, Instant atendidaDesde) {
    return jdbc.sql(
            """
            SELECT EXISTS (SELECT 1 FROM alerta
                            WHERE tipo = 'UBICACION_SIMULADA' AND agente_id = :a
                              AND (fin IS NULL OR silenciada_en > :d))
            """)
        .param("a", agenteId)
        .param("d", utc(atendidaDesde))
        .query(Boolean.class)
        .single();
  }

  // ------------------------------------------------------------------ sin señal (D249)

  /**
   * De cada agente con la app activada (un celular vigente): cuándo llegó su última ubicación y qué
   * informó su celular. Quien no tiene la app activada no aparece: no se le puede pedir.
   *
   * <p>Hallazgo 155: tampoco aparece quien no aceptó el aviso de ubicación vigente (o no lo ha
   * respondido): sin él, la app no envía su ubicación (regla 8), y la alerta «sin señal» sería
   * falsa.
   */
  public java.util.Map<Long, Senal> senales(Instant ahora) {
    java.util.Map<Long, Senal> m = new java.util.HashMap<>();
    jdbc.sql(
            """
            SELECT d.agente_id, greatest(ea.hora_ultima_lectura, ea.actualizado_en) AS ultima,
                   d.ultimo_contacto, d.gps_activo, d.permiso_ubicacion,
                   (SELECT max(m.hasta) FROM agente_sin_celular m
                     WHERE m.agente_id = d.agente_id) AS con_celular_desde
              FROM app_dispositivo d
              LEFT JOIN estado_agente_actual ea ON ea.agente_id = d.agente_id
             WHERE d.revocado_en IS NULL
               AND (SELECT k.aceptado FROM consentimiento k
                     WHERE k.agente_id = d.agente_id
                       AND k.version = (SELECT t.version FROM texto_consentimiento t
                                         WHERE t.vigente_desde IS NOT NULL
                                           AND t.vigente_desde <= :h
                                         ORDER BY t.vigente_desde DESC, t.version DESC LIMIT 1)
                     ORDER BY k.id DESC LIMIT 1) IS TRUE
            """)
        .param("h", utc(ahora))
        .query(
            (rs, n) -> {
              boolean gps = rs.getBoolean("gps_activo");
              Boolean gpsActivo = rs.wasNull() ? null : gps;
              m.put(
                  rs.getLong("agente_id"),
                  new Senal(
                      instante(rs.getTimestamp("ultima")),
                      instante(rs.getTimestamp("ultimo_contacto")),
                      gpsActivo,
                      rs.getString("permiso_ubicacion"),
                      instante(rs.getTimestamp("con_celular_desde"))));
              return 0;
            })
        .list();
    return m;
  }

  /** Agentes con una alerta «sin señal» de ese turno a la que todavía no le volvió la señal. */
  public java.util.Set<Long> sinUbicacionAbiertas(LocalDate fecha, String turno) {
    return new java.util.HashSet<>(
        jdbc.sql(
                """
                SELECT agente_id FROM alerta
                 WHERE tipo = 'SIN_UBICACION' AND regreso_en IS NULL
                   AND fecha_operativa = :f AND turno = :t
                """)
            .param("f", fecha)
            .param("t", turno)
            .query(Long.class)
            .list());
  }

  /**
   * Llegó una ubicación del agente: sus alertas «sin señal» anotan la hora y, si nadie las había
   * atendido, se cierran solas. Devuelve cuántas cambiaron.
   */
  public int anotarVueltaDeSenal(long agenteId, Instant hora) {
    return jdbc.sql(
            """
            UPDATE alerta SET regreso_en = :h, fin = coalesce(fin, :h)
             WHERE tipo = 'SIN_UBICACION' AND agente_id = :a AND regreso_en IS NULL
            """)
        .param("a", agenteId)
        .param("h", utc(hora))
        .update();
  }

  /** Minutos sin ubicación para alertar (Configuración). */
  public int sinUbicacionMin() {
    return jdbc.sql("SELECT valor FROM configuracion WHERE clave = 'gps.sin_ubicacion_alerta_min'")
        .query(String.class)
        .optional()
        .map(Integer::valueOf)
        .orElse(10);
  }

  private static final String SELECCION =
      """
      SELECT al.id, al.tipo, al.agente_id, ag.apellidos || ', ' || ag.nombres AS agente, al.sede_id,
             s.codigo || ' · ' || s.nombre AS sede, z.codigo AS zona, al.inicio, al.fin,
             al.regreso_en, al.detalle, al.silenciada_en, u.nombre AS por, al.nota
        FROM alerta al
        JOIN agente ag ON ag.id = al.agente_id
        LEFT JOIN sede s ON s.id = al.sede_id
        LEFT JOIN zona z ON z.id = al.zona_id
        LEFT JOIN usuario u ON u.id = al.silenciada_por
      """;

  private static Short corto(ResultSet rs, String columna) throws SQLException {
    short v = rs.getShort(columna);
    return rs.wasNull() ? null : v;
  }

  private static AlertaFila leer(ResultSet rs, int n) throws SQLException {
    return new AlertaFila(
        rs.getLong("id"),
        rs.getString("tipo"),
        rs.getLong("agente_id"),
        rs.getString("agente"),
        corto(rs, "sede_id"),
        rs.getString("sede"),
        rs.getString("zona"),
        instante(rs.getTimestamp("inicio")),
        instante(rs.getTimestamp("fin")),
        instante(rs.getTimestamp("regreso_en")),
        rs.getString("detalle"),
        instante(rs.getTimestamp("silenciada_en")),
        rs.getString("por"),
        rs.getString("nota"));
  }

  /**
   * Las del turno y, además, las de ubicación simulada que nadie atendió, sean del turno que sean
   * (D247: esas no se cierran solas).
   */
  public List<AlertaFila> alertas(LocalDate fecha, String turno) {
    return jdbc.sql(
            SELECCION
                + " WHERE al.tipo IN "
                + DE_ESTE_PANEL
                + " AND ((al.fecha_operativa = :f AND al.turno = :t)"
                + " OR (al.tipo = 'UBICACION_SIMULADA' AND al.fin IS NULL))"
                + " ORDER BY (al.fin IS NOT NULL), al.inicio DESC, al.id DESC")
        .param("f", fecha)
        .param("t", turno)
        .query(FueraDeZonaRepositorio::leer)
        .list();
  }

  public Optional<AlertaFila> alerta(long id) {
    return jdbc.sql(SELECCION + " WHERE al.tipo IN " + DE_ESTE_PANEL + " AND al.id = :id")
        .param("id", id)
        .query(FueraDeZonaRepositorio::leer)
        .optional();
  }

  /** Marca la alerta como atendida. Devuelve 0 si ya no estaba activa. */
  public int atender(long id, long usuarioId, String nota, Instant ahora) {
    return jdbc.sql(
            """
            UPDATE alerta SET silenciada_por = :u, silenciada_en = :h, fin = :h, nota = :n
             WHERE id = :id AND tipo IN ('FUERA_GEOCERCA', 'UBICACION_SIMULADA', 'SIN_UBICACION')
               AND silenciada_por IS NULL AND fin IS NULL
            """)
        .param("u", usuarioId)
        .param("h", utc(ahora))
        .param("n", nota)
        .param("id", id)
        .update();
  }

  public int sinAtender() {
    return jdbc.sql(
            "SELECT count(*) FROM alerta WHERE tipo IN "
                + DE_ESTE_PANEL
                + " AND silenciada_por IS NULL AND fin IS NULL")
        .query(Integer.class)
        .single();
  }

  /**
   * Al terminar el turno, las de «salió de su puesto» y «sin señal» que nadie atendió dejan de
   * estar activas (las del turno siguiente empiezan de cero). Quedan en la lista de su turno. Las
   * de ubicación simulada no se cierran así (D247): siguen hasta que alguien las atienda.
   */
  public int cerrarDeOtrosTurnos(LocalDate fecha, String turno, Instant ahora) {
    return jdbc.sql(
            """
            UPDATE alerta SET fin = :h
             WHERE tipo IN ('FUERA_GEOCERCA', 'SIN_UBICACION') AND fin IS NULL
               AND NOT (fecha_operativa = :f AND turno = :t)
            """)
        .param("h", utc(ahora))
        .param("f", fecha)
        .param("t", turno)
        .update();
  }

  public short zonaDeSede(short sedeId) {
    return jdbc.sql("SELECT zona_id FROM sede WHERE id = :s")
        .param("s", sedeId)
        .query(Short.class)
        .single();
  }

  public String codigoSede(short sedeId) {
    return jdbc.sql("SELECT codigo || ' · ' || nombre FROM sede WHERE id = :s")
        .param("s", sedeId)
        .query(String.class)
        .single();
  }

  /** Hallazgo 221: minutos entre dos lecturas «fuera» para contar como seguidas (Configuración). */
  public int fueraVentanaMin() {
    return jdbc.sql("SELECT valor FROM configuracion WHERE clave = 'gps.fuera_ventana_min'")
        .query(String.class)
        .optional()
        .map(Integer::valueOf)
        .orElse(15);
  }

  /** Lecturas confiables seguidas fuera antes de alertar (Configuración). */
  public int lecturasParaAlertar() {
    return jdbc.sql("SELECT valor FROM configuracion WHERE clave = 'gps.lecturas_fuera_alerta'")
        .query(String.class)
        .optional()
        .map(Integer::valueOf)
        .orElse(2);
  }
}
