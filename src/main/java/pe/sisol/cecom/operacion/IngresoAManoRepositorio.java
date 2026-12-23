package pe.sisol.cecom.operacion;

import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Los ingresos que registra una persona a quien no tiene celular (D275). La tabla solo agrega: una
 * corrección o una anulación es otra fila. Nunca llevan ubicación ni distancia. Todas las consultas
 * van con parámetros y la base vuelve a comprobar cada regla (V43).
 */
@Repository
public class IngresoAManoRepositorio {

  /**
   * Entre qué horas pudo llegar el titular a ese puesto.
   *
   * @param desde lo más tarde entre una hora antes del turno y su último cambio por fuerza mayor,
   *     si ya había llegado a la otra sede (al minuto)
   * @param horasExtra si es una cobertura por horas (D121): se registra solo mientras dura
   * @param sinCelular si se le puede registrar a mano ese turno ({@link #SIN_CELULAR})
   */
  public record Limites(
      Instant desde, Instant inicio, Instant fin, boolean horasExtra, boolean sinCelular) {}

  /** El ingreso a mano que vale ahora en un puesto, para corregirlo o anularlo. */
  public record Vigente(
      long id,
      long relevoId,
      long agenteId,
      String agente,
      short sedeId,
      short zonaId,
      Instant llegoEn) {}

  /**
   * Una fila de lo que se registró a mano en un puesto, tal como se muestra.
   *
   * @param doble si es de quien se quedó en doble turno en ese puesto, y no de su titular
   * @param accion REGISTRO, CORRECCION o ANULACION
   * @param llego la hora que se escribió (null en una anulación)
   * @param registrado el día y la hora en que se registró
   * @param vigente si es el que vale ahora
   * @param sede en qué sede fue, si después lo cambiaron por fuerza mayor (D226) y ya no es la del
   *     puesto; si no, null
   */
  public record Registro(
      long id,
      long relevoId,
      boolean doble,
      String accion,
      String llego,
      String registrado,
      String por,
      String motivo,
      boolean vigente,
      String sede) {}

  /**
   * Si al agente de la asignación «a» de otra consulta se le puede registrar a mano ese turno: está
   * marcado «No tiene celular» y no tiene la app activa o, si el turno ya terminó, tuvo la marca en
   * algún momento de ese turno. Es la misma regla de la base (V43).
   */
  static final String SIN_CELULAR =
      "(sin_celular(a.agente_id)"
          + " OR (a.fin <= now() AND estuvo_sin_celular(a.agente_id, a.inicio, a.fin)))";

  private final JdbcClient jdbc;

  public IngresoAManoRepositorio(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  // ------------------------------------------------------------------ antes de registrar

  public Limites limites(long relevoId) {
    return jdbc.sql(
            """
            SELECT greatest(a.inicio - interval '1 hour',
                     (SELECT date_trunc('minute', max(c.hora)) FROM cambio_fuerza_mayor c
                       WHERE c.relevo_id = r.id AND c.estado_antes = 'VALIDADO')) AS desde,
                   a.inicio, a.fin,
                   EXISTS (SELECT 1 FROM cobertura c
                            WHERE c.asignacion_id = a.id AND c.horas IS NOT NULL) AS horas_extra,
                   %s AS sin_celular
              FROM relevo r JOIN asignacion a ON a.id = r.asignacion_id
             WHERE r.id = :r
            """
                .formatted(SIN_CELULAR))
        .param("r", relevoId)
        .query(
            (rs, n) ->
                new Limites(
                    OperacionRepositorio.instante(rs, "desde"),
                    OperacionRepositorio.instante(rs, "inicio"),
                    OperacionRepositorio.instante(rs, "fin"),
                    rs.getBoolean("horas_extra"),
                    rs.getBoolean("sin_celular")))
        .single();
  }

  /**
   * El ingreso a mano, si es el que vale ahora en su puesto. También el de una cobertura por horas
   * que ya terminó. Vacío si otro lo corrigió, si se anuló o si el puesto cambió de sede.
   */
  public Optional<Vigente> vigente(long ingresoId) {
    return jdbc.sql(
            """
            SELECT m.id, m.relevo_id, m.agente_id, g.apellidos || ', ' || g.nombres AS agente,
                   r.sede_id, s.zona_id, m.llego_en
              FROM ingreso_a_mano m
              JOIN relevo r ON r.id = m.relevo_id AND r.ingreso_a_mano_id = m.id
              JOIN sede s ON s.id = r.sede_id
              JOIN agente g ON g.id = m.agente_id
             WHERE m.id = :i
            """)
        .param("i", ingresoId)
        .query(
            (rs, n) ->
                new Vigente(
                    rs.getLong("id"),
                    rs.getLong("relevo_id"),
                    rs.getLong("agente_id"),
                    rs.getString("agente"),
                    rs.getShort("sede_id"),
                    rs.getShort("zona_id"),
                    OperacionRepositorio.instante(rs, "llego_en")))
        .optional();
  }

  /**
   * Si ese ingreso a mano ya se corrigió o se anuló con otro registro. Vacío si no existe (el de un
   * doble turno no se corrige aquí: se anula su autorización en la bitácora, D273).
   */
  public Optional<Boolean> yaCorregido(long ingresoId) {
    return jdbc.sql(
            """
            SELECT EXISTS (SELECT 1 FROM ingreso_a_mano c WHERE c.corrige_a = m.id)
              FROM ingreso_a_mano m WHERE m.id = :i AND m.solicitud_id IS NULL
            """)
        .param("i", ingresoId)
        .query(Boolean.class)
        .optional();
  }

  /**
   * Bloquea el puesto hasta el final de la operación y dice si su ingreso vigente sigue siendo ese:
   * si dos personas lo corrigen a la vez, gana la primera.
   */
  public boolean bloquearVigente(long relevoId, long ingresoId) {
    return jdbc.sql(
            """
            SELECT coalesce(ingreso_a_mano_id = :i, false) FROM relevo WHERE id = :r FOR UPDATE
            """)
        .param("i", ingresoId)
        .param("r", relevoId)
        .query(Boolean.class)
        .optional()
        .orElse(false);
  }

  /** Si el agente de ese puesto tiene un cambio de sede pedido o en curso que sale de ahí. */
  public boolean conCambioDeSede(long relevoId) {
    return jdbc.sql(
            """
            SELECT EXISTS (SELECT 1 FROM solicitud x
                            WHERE x.relevo_origen_id = :r AND cambio_vigente(x))
            """)
        .param("r", relevoId)
        .query(Boolean.class)
        .single();
  }

  // ------------------------------------------------------------------ registrar

  /**
   * Agrega un registro. La hora del registro la pone la base.
   *
   * @param solicitudId el doble turno en el que se quedó; null si es el ingreso del titular
   * @param accion REGISTRO, CORRECCION o ANULACION
   * @param corrigeA el registro que corrige o anula; null en un REGISTRO
   * @param llegoEn la hora que escribió la persona; null en una ANULACION
   */
  public long agregar(
      long relevoId,
      long agenteId,
      Long solicitudId,
      String accion,
      Long corrigeA,
      Instant llegoEn,
      String motivo,
      long usuarioId) {
    return jdbc.sql(
            """
            INSERT INTO ingreso_a_mano (relevo_id, agente_id, solicitud_id, accion, corrige_a,
                                        llego_en, motivo, registrado_por)
            VALUES (:r, :a, :s, :ac, :c, :h, :m, :u) RETURNING id
            """)
        .param("r", relevoId)
        .param("a", agenteId)
        .param("s", solicitudId, Types.BIGINT)
        .param("ac", accion)
        .param("c", corrigeA, Types.BIGINT)
        .param(
            "h",
            llegoEn == null ? null : OffsetDateTime.ofInstant(llegoEn, ZoneOffset.UTC),
            Types.TIMESTAMP_WITH_TIMEZONE)
        .param("m", motivo)
        .param("u", usuarioId)
        .query(Long.class)
        .single();
  }

  /**
   * El puesto pendiente queda validado con la hora escrita, a nombre de quien la registró, sin
   * lectura, sin distancia y sin fase.
   */
  public int cerrar(long relevoId, long ingresoId) {
    return jdbc.sql(
            """
            UPDATE relevo r SET estado = 'VALIDADO', ingreso_a_mano_id = m.id,
                   validado_en = m.llego_en, validado_por = m.registrado_por,
                   version = r.version + 1
              FROM ingreso_a_mano m
             WHERE r.id = :r AND r.estado = 'PENDIENTE' AND m.id = :i AND m.relevo_id = r.id
            """)
        .param("r", relevoId)
        .param("i", ingresoId)
        .update();
  }

  /** El puesto pasa a decir la hora del registro nuevo. */
  public int cambiarHora(long relevoId, long ingresoId, long anterior) {
    return jdbc.sql(
            """
            UPDATE relevo r SET ingreso_a_mano_id = m.id, validado_en = m.llego_en,
                   validado_por = m.registrado_por, version = r.version + 1
              FROM ingreso_a_mano m
             WHERE r.id = :r AND r.ingreso_a_mano_id = :an AND m.id = :i AND m.relevo_id = r.id
            """)
        .param("r", relevoId)
        .param("an", anterior)
        .param("i", ingresoId)
        .update();
  }

  /**
   * El puesto de un ingreso anulado vuelve a «pendiente». La base exige que ya esté la anulación.
   */
  public int reabrir(long relevoId, long anterior) {
    return jdbc.sql(
            """
            UPDATE relevo SET estado = 'PENDIENTE', validado_en = NULL, validado_por = NULL,
                   fase_al_validar = NULL, version = version + 1
             WHERE id = :r AND ingreso_a_mano_id = :an
            """)
        .param("r", relevoId)
        .param("an", anterior)
        .update();
  }

  /**
   * El doble turno autorizado queda marcado con ese registro, sin distancia. Devuelve 0 si ya
   * estaba marcado o si la autorización dejó de valer.
   */
  public int marcarDoble(long solicitudId, long ingresoId) {
    return jdbc.sql(
            """
            UPDATE solicitud SET llegada_en = now(), ingreso_a_mano_id = :i, version = version + 1
             WHERE id = :s AND tipo = 'DOBLE_TURNO' AND estado = 'AUTORIZADA'
               AND llegada_en IS NULL AND termino_en IS NULL
            """)
        .param("i", ingresoId)
        .param("s", solicitudId)
        .update();
  }

  /**
   * El cambio de sede autorizado hacia un puesto que no llegó, porque su titular se registró a
   * mano, queda sin efecto: si no, al volver el puesto a «pendiente» valdría otra vez. La base solo
   * lo acepta junto con la anulación de ese ingreso.
   */
  public int soltarCambio(long solicitudId) {
    return jdbc.sql(
            """
            UPDATE solicitud SET estado = 'SIN_EFECTO', version = version + 1
             WHERE id = :s AND tipo = 'CAMBIO_SEDE' AND estado = 'AUTORIZADA'
               AND llegada_en IS NULL
            """)
        .param("s", solicitudId)
        .update();
  }

  // ------------------------------------------------------------------ avisos

  /**
   * Quién cubría ese puesto en doble turno a esa hora, si ya terminó y no se anuló: sus horas se
   * pagan aunque el titular diga que ya había llegado.
   */
  public Optional<String> quienLoCubria(long relevoId, Instant hora) {
    return jdbc.sql(
            """
            SELECT g.apellidos || ', ' || g.nombres || ' en doble turno (' || x.horas
                   || ' h extras, hasta las '
                   || to_char(x.termino_en AT TIME ZONE 'America/Lima', 'HH24:MI') || ')'
              FROM solicitud x JOIN contingencia c ON c.solicitud_id = x.id
              JOIN agente g ON g.id = x.agente_id
             WHERE x.relevo_id = :r AND x.termino_en > CAST(:h AS timestamptz)
               AND NOT EXISTS (SELECT 1 FROM bitacora an WHERE an.anula_a = c.bitacora_id)
             ORDER BY x.termino_en DESC LIMIT 1
            """)
        .param("r", relevoId)
        .param("h", OffsetDateTime.ofInstant(hora, ZoneOffset.UTC))
        .query(String.class)
        .optional();
  }

  /** Quién se fue de esa sede con la llegada a ese puesto (D265). */
  public Optional<String> quienSeFueCon(long relevoId) {
    return jdbc.sql(
            """
            SELECT g.apellidos || ', ' || g.nombres
              FROM salida_por_relevo v JOIN relevo r ON r.id = v.entrante_id
              JOIN agente g ON g.id = v.agente_id
             WHERE r.id = :r AND v.sede_id = r.sede_id
            """)
        .param("r", relevoId)
        .query(String.class)
        .optional();
  }

  /**
   * Si en la sede de ese puesto, sin contarlo, ya no queda nadie en ese turno porque a otros se les
   * autorizó un cambio de sede: quiénes salieron. Llamar con el puesto ya pendiente.
   */
  public Optional<String> salioYNoQuedaNadie(long relevoId) {
    return jdbc.sql(
            """
            SELECT string_agg(g.apellidos || ', ' || g.nombres, ' y ' ORDER BY g.apellidos, g.id)
              FROM relevo r
              JOIN relevo o ON o.sede_id = r.sede_id AND o.fecha_operativa = r.fecha_operativa
                           AND o.turno = r.turno
              JOIN solicitud s ON s.relevo_origen_id = o.id AND s.estado = 'AUTORIZADA'
                              AND cambio_vigente(s)
              JOIN agente g ON g.id = s.agente_id
             WHERE r.id = :r
               AND agentes_que_quedan(r.sede_id, r.fecha_operativa, r.turno, r.id) = 0
               AND NOT EXISTS (SELECT 1 FROM relevo k
                                WHERE k.sede_id = r.sede_id AND k.turno = r.turno
                                  AND k.fecha_operativa = r.fecha_operativa
                                  AND k.estado LIKE 'CUBIERTO%')
            """)
        .param("r", relevoId)
        .query((rs, n) -> Optional.ofNullable(rs.getString(1)))
        .single();
  }

  // ------------------------------------------------------------------ ver

  /** Todo lo que se registró a mano en los puestos de ese turno, del más antiguo al más nuevo. */
  public List<Registro> delTurno(LocalDate fecha, String turno) {
    return jdbc.sql(
            """
            SELECT m.id, m.relevo_id, m.solicitud_id IS NOT NULL AS doble, m.accion,
                   to_char(m.llego_en AT TIME ZONE 'America/Lima', 'HH24:MI') AS llego,
                   to_char(m.registrado_en AT TIME ZONE 'America/Lima', 'DD/MM HH24:MI')
                     AS registrado,
                   u.usuario AS por, m.motivo,
                   CASE WHEN m.solicitud_id IS NULL THEN coalesce(r.ingreso_a_mano_id = m.id, false)
                        ELSE r.estado = 'CUBIERTO_DOBLE_TURNO' AND x.termino_en IS NULL END
                     AS vigente,
                   CASE WHEN so.id <> r.sede_id THEN so.codigo || ' ' || so.nombre END AS sede
              FROM ingreso_a_mano m JOIN relevo r ON r.id = m.relevo_id
              JOIN usuario u ON u.id = m.registrado_por
              LEFT JOIN solicitud x ON x.id = m.solicitud_id
              -- La sede de ese momento: la que dejó en el primer cambio por fuerza mayor de después.
              LEFT JOIN LATERAL (SELECT c.sede_origen_id FROM cambio_fuerza_mayor c
                                  WHERE c.relevo_id = r.id AND c.hora > m.registrado_en
                                  ORDER BY c.hora LIMIT 1) fm ON true
              LEFT JOIN sede so ON so.id = fm.sede_origen_id
             WHERE r.fecha_operativa = :f AND r.turno = :t
             ORDER BY m.id
            """)
        .param("f", fecha)
        .param("t", turno)
        .query(
            (rs, n) ->
                new Registro(
                    rs.getLong("id"),
                    rs.getLong("relevo_id"),
                    rs.getBoolean("doble"),
                    rs.getString("accion"),
                    rs.getString("llego"),
                    rs.getString("registrado"),
                    rs.getString("por"),
                    rs.getString("motivo"),
                    rs.getBoolean("vigente"),
                    rs.getString("sede")))
        .list();
  }
}
