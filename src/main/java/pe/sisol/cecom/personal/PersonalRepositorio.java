package pe.sisol.cecom.personal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Agentes, supervisores, agentes por sede y feriados (F1.5). Siempre con parámetros: nunca se arma
 * SQL con texto de una persona.
 */
@Repository
public class PersonalRepositorio {

  /** Un agente. Titular: con sede y turno habituales. Descansero: sin sede fija. */
  public record Agente(
      long id,
      String documento,
      String dni,
      String nombres,
      String apellidos,
      String celular,
      String tipo,
      Short sedeId,
      String sede,
      boolean sedeVigente,
      String turno,
      short zonaId,
      String zona,
      boolean conArma,
      List<Short> descansos,
      boolean activo,
      String bajaHora,
      String bajaMotivo,
      int version) {}

  /** Cuántos agentes pide una sede en cada turno y cuántos titulares tiene asignados. */
  public record Dotacion(
      short id,
      String codigo,
      String nombre,
      String zona,
      int diurno,
      int nocturno,
      int diurnoConArma,
      int nocturnoConArma,
      int titularesDiurno,
      int titularesNocturno,
      int version) {}

  /** Una sede vigente, lo justo para asignarle un agente. */
  public record SedeCorta(short id, String codigo, String nombre, short zonaId, String zona) {}

  /** Un supervisor de la lista (D92). Los días de descanso van de 1 (lunes) a 7 (domingo). */
  public record Supervisor(
      long id,
      String dni,
      String nombres,
      String apellidos,
      String celular,
      String turno,
      List<Short> zonas,
      List<Short> descansos,
      boolean activo,
      String bajaHora,
      String bajaMotivo,
      int version) {}

  public record Feriado(long id, String fecha, String nombre, int version) {}

  private final JdbcClient jdbc;

  public PersonalRepositorio(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  // ------------------------------------------------------------------ agentes

  private static final String AGENTE =
      """
      SELECT a.id, a.documento, a.dni, a.nombres, a.apellidos, a.celular, a.tipo, a.sede_id,
             s.codigo || ' · ' || s.nombre AS sede, coalesce(s.activa, true) AS sede_vigente,
             a.turno, a.zona_id, z.codigo AS zona,
             a.con_arma, array_to_string(a.descansos, ',') AS descansos, a.activo,
             to_char(a.baja_en AT TIME ZONE 'America/Lima', 'DD/MM/YYYY HH24:MI') AS baja_hora,
             a.baja_motivo, a.version
        FROM agente a JOIN zona z ON z.id = a.zona_id LEFT JOIN sede s ON s.id = a.sede_id
      """;

  private static Agente leerAgente(ResultSet rs, int n) throws SQLException {
    short sede = rs.getShort("sede_id");
    Short sedeId = rs.wasNull() ? null : sede;
    return new Agente(
        rs.getLong("id"),
        rs.getString("documento"),
        rs.getString("dni"),
        rs.getString("nombres"),
        rs.getString("apellidos"),
        rs.getString("celular"),
        rs.getString("tipo"),
        sedeId,
        rs.getString("sede"),
        rs.getBoolean("sede_vigente"),
        rs.getString("turno"),
        rs.getShort("zona_id"),
        rs.getString("zona"),
        rs.getBoolean("con_arma"),
        numeros(rs.getString("descansos")),
        rs.getBoolean("activo"),
        rs.getString("baja_hora"),
        rs.getString("baja_motivo"),
        rs.getInt("version"));
  }

  /** Todos los agentes: primero los vigentes, por apellidos. */
  public List<Agente> agentes() {
    return jdbc.sql(AGENTE + " ORDER BY a.activo DESC, a.apellidos, a.nombres, a.id")
        .query(PersonalRepositorio::leerAgente)
        .list();
  }

  public Optional<Agente> agente(long id) {
    return jdbc.sql(AGENTE + " WHERE a.id = :id")
        .param("id", id)
        .query(PersonalRepositorio::leerAgente)
        .optional();
  }

  public Optional<Agente> agentePorDni(String dni) {
    return jdbc.sql(AGENTE + " WHERE a.dni = :d")
        .param("d", dni)
        .query(PersonalRepositorio::leerAgente)
        .optional();
  }

  public long crearAgente(
      String documento,
      String dni,
      String nombres,
      String apellidos,
      String celular,
      String tipo,
      Short sedeId,
      String turno,
      short zonaId,
      boolean conArma,
      List<Short> descansos,
      long usuarioId) {
    return jdbc.sql(
            """
            INSERT INTO agente (documento, dni, nombres, apellidos, celular, tipo, sede_id, turno,
                   zona_id, con_arma, descansos, creado_por)
            VALUES (:doc, :d, :n, :a, :c, :t, :s, :tu, :z, :arma, CAST(:de AS smallint[]), :u)
            RETURNING id
            """)
        .param("doc", documento)
        .param("d", dni)
        .param("n", nombres)
        .param("a", apellidos)
        .param("c", celular, Types.VARCHAR)
        .param("t", tipo)
        .param("s", sedeId, Types.SMALLINT)
        .param("tu", turno, Types.VARCHAR)
        .param("z", zonaId)
        .param("arma", conArma)
        .param("de", arreglo(descansos))
        .param("u", usuarioId)
        .query(Long.class)
        .single();
  }

  /** Guarda los datos del agente si nadie lo cambió antes (versión). */
  public int editarAgente(
      long id,
      int version,
      String documento,
      String dni,
      String nombres,
      String apellidos,
      String celular,
      String tipo,
      Short sedeId,
      String turno,
      short zonaId,
      boolean conArma,
      List<Short> descansos) {
    return jdbc.sql(
            """
            UPDATE agente SET documento = :doc, dni = :d, nombres = :n, apellidos = :a,
                   celular = :c, tipo = :t, sede_id = :s, turno = :tu, zona_id = :z,
                   con_arma = :arma, descansos = CAST(:de AS smallint[]), version = version + 1
             WHERE id = :id AND version = :v AND activo
            """)
        .param("doc", documento)
        .param("d", dni)
        .param("n", nombres)
        .param("a", apellidos)
        .param("c", celular, Types.VARCHAR)
        .param("t", tipo)
        .param("s", sedeId, Types.SMALLINT)
        .param("tu", turno, Types.VARCHAR)
        .param("z", zonaId)
        .param("arma", conArma)
        .param("de", arreglo(descansos))
        .param("id", id)
        .param("v", version)
        .update();
  }

  /** ¿Tiene turnos programados ahora o más adelante? (Entonces no se da de baja.) */
  public boolean agenteConTurnos(long id) {
    return jdbc.sql(
            """
            SELECT EXISTS (SELECT 1 FROM asignacion
                            WHERE agente_id = :id AND estado <> 'CANCELADA' AND fin > now())
            """)
        .param("id", id)
        .query(Boolean.class)
        .single();
  }

  /**
   * Quita de la programación los turnos del agente que todavía no empiezan (quedan como historia) y
   * sus días libres futuros. Devuelve cuántos turnos quitó.
   */
  public int quitarProgramacionFutura(long id, long usuarioId) {
    int turnos =
        jdbc.sql(
                """
                UPDATE asignacion SET estado = 'CANCELADA', actualizado_por = :u,
                       version = version + 1
                 WHERE agente_id = :id AND estado <> 'CANCELADA'
                   AND inicio > now() + interval '10 minutes'
                """)
            .param("u", usuarioId)
            .param("id", id)
            .update();
    jdbc.sql(
            """
            UPDATE dia_libre SET activo = false, actualizado_por = :u, version = version + 1
             WHERE agente_id = :id AND activo
               AND fecha > CAST(now() AT TIME ZONE 'America/Lima' AS date)
            """)
        .param("u", usuarioId)
        .param("id", id)
        .update();
    return turnos;
  }

  public int darDeBajaAgente(long id, long usuarioId, String motivo) {
    return jdbc.sql(
            """
            UPDATE agente SET activo = false, baja_por = :u, baja_motivo = :m, version = version + 1
             WHERE id = :id AND activo
            """)
        .param("u", usuarioId)
        .param("m", motivo)
        .param("id", id)
        .update();
  }

  /** Reactiva al agente. Si su sede ya no está vigente, vuelve sin sede. */
  public int reactivarAgente(long id, boolean conservarSede) {
    return jdbc.sql(
            """
            UPDATE agente SET activo = true, baja_por = NULL, baja_en = NULL, baja_motivo = NULL,
                   sede_id = CASE WHEN :conservar THEN sede_id END,
                   turno = CASE WHEN :conservar THEN turno END, version = version + 1
             WHERE id = :id AND NOT activo
            """)
        .param("conservar", conservarSede)
        .param("id", id)
        .update();
  }

  // ------------------------------------------------------------------ sedes y sus agentes

  public Optional<SedeCorta> sedeVigente(short id) {
    return jdbc.sql(
            """
            SELECT s.id, s.codigo, s.nombre, s.zona_id, z.codigo AS zona
              FROM sede s JOIN zona z ON z.id = s.zona_id WHERE s.id = :id AND s.activa
            """)
        .param("id", id)
        .query(
            (rs, n) ->
                new SedeCorta(
                    rs.getShort("id"),
                    rs.getString("codigo"),
                    rs.getString("nombre"),
                    rs.getShort("zona_id"),
                    rs.getString("zona")))
        .optional();
  }

  public Optional<Short> zonaId(String codigo) {
    return jdbc.sql("SELECT id FROM zona WHERE codigo = :c")
        .param("c", codigo)
        .query(Short.class)
        .optional();
  }

  private static final String DOTACION =
      """
      SELECT s.id, s.codigo, s.nombre, z.codigo AS zona,
             s.dot_diurno_con_arma + s.dot_diurno_sin_arma AS diurno,
             s.dot_nocturno_con_arma + s.dot_nocturno_sin_arma AS nocturno,
             s.dot_diurno_con_arma, s.dot_nocturno_con_arma,
             (SELECT count(*) FROM agente a
               WHERE a.sede_id = s.id AND a.activo AND a.turno = 'DIURNO') AS tit_diurno,
             (SELECT count(*) FROM agente a
               WHERE a.sede_id = s.id AND a.activo AND a.turno = 'NOCTURNO') AS tit_nocturno,
             s.version
        FROM sede s JOIN zona z ON z.id = s.zona_id WHERE s.activa
      """;

  private static Dotacion leerDotacion(ResultSet rs, int n) throws SQLException {
    return new Dotacion(
        rs.getShort("id"),
        rs.getString("codigo"),
        rs.getString("nombre"),
        rs.getString("zona"),
        rs.getInt("diurno"),
        rs.getInt("nocturno"),
        rs.getInt("dot_diurno_con_arma"),
        rs.getInt("dot_nocturno_con_arma"),
        rs.getInt("tit_diurno"),
        rs.getInt("tit_nocturno"),
        rs.getInt("version"));
  }

  /** Sedes vigentes con sus agentes por turno, ordenadas por código. */
  public List<Dotacion> dotaciones() {
    return jdbc.sql(DOTACION + " ORDER BY s.codigo")
        .query(PersonalRepositorio::leerDotacion)
        .list();
  }

  public Optional<Dotacion> dotacion(short sedeId) {
    return jdbc.sql(DOTACION + " AND s.id = :id")
        .param("id", sedeId)
        .query(PersonalRepositorio::leerDotacion)
        .optional();
  }

  public int cambiarDotacion(
      short sedeId, int version, int diurnoCon, int diurnoSin, int nocturnoCon, int nocturnoSin) {
    return jdbc.sql(
            """
            UPDATE sede SET dot_diurno_con_arma = :dc, dot_diurno_sin_arma = :ds,
                   dot_nocturno_con_arma = :nc, dot_nocturno_sin_arma = :ns, version = version + 1
             WHERE id = :id AND version = :v AND activa
            """)
        .param("dc", diurnoCon)
        .param("ds", diurnoSin)
        .param("nc", nocturnoCon)
        .param("ns", nocturnoSin)
        .param("id", sedeId)
        .param("v", version)
        .update();
  }

  // ------------------------------------------------------------------ supervisores

  private static final String SUPERVISOR =
      """
      SELECT p.id, p.dni, p.nombres, p.apellidos, p.celular, p.turno,
             array_to_string(p.zonas, ',') AS zonas, array_to_string(p.descansos, ',') AS descansos,
             p.activo,
             to_char(p.baja_en AT TIME ZONE 'America/Lima', 'DD/MM/YYYY HH24:MI') AS baja_hora,
             p.baja_motivo, p.version
        FROM supervisor p
      """;

  private static List<Short> numeros(String lista) {
    List<Short> r = new ArrayList<>();
    if (lista != null && !lista.isEmpty()) {
      for (String x : lista.split(",")) {
        r.add(Short.valueOf(x));
      }
    }
    return List.copyOf(r);
  }

  /** Lista de números validados como literal de arreglo de PostgreSQL: {1,3}. */
  private static String arreglo(List<Short> numeros) {
    StringBuilder sb = new StringBuilder("{");
    for (Short n : numeros) {
      if (sb.length() > 1) {
        sb.append(',');
      }
      sb.append(n.shortValue());
    }
    return sb.append('}').toString();
  }

  private static Supervisor leerSupervisor(ResultSet rs, int n) throws SQLException {
    return new Supervisor(
        rs.getLong("id"),
        rs.getString("dni"),
        rs.getString("nombres"),
        rs.getString("apellidos"),
        rs.getString("celular"),
        rs.getString("turno"),
        numeros(rs.getString("zonas")),
        numeros(rs.getString("descansos")),
        rs.getBoolean("activo"),
        rs.getString("baja_hora"),
        rs.getString("baja_motivo"),
        rs.getInt("version"));
  }

  /** Supervisores: primero los vigentes (los de día antes), por apellidos. */
  public List<Supervisor> supervisores() {
    return jdbc.sql(SUPERVISOR + " ORDER BY p.activo DESC, p.turno, p.apellidos, p.nombres, p.id")
        .query(PersonalRepositorio::leerSupervisor)
        .list();
  }

  public Optional<Supervisor> supervisor(long id) {
    return jdbc.sql(SUPERVISOR + " WHERE p.id = :id")
        .param("id", id)
        .query(PersonalRepositorio::leerSupervisor)
        .optional();
  }

  /** ¿Hay OTRO supervisor vigente con ese DNI? */
  public boolean dniDeSupervisorEnUso(String dni, long excepto) {
    return jdbc.sql(
            "SELECT EXISTS (SELECT 1 FROM supervisor WHERE activo AND dni = :d AND id <> :id)")
        .param("d", dni)
        .param("id", excepto)
        .query(Boolean.class)
        .single();
  }

  public long crearSupervisor(
      String dni,
      String nombres,
      String apellidos,
      String celular,
      String turno,
      List<Short> zonas,
      List<Short> descansos,
      long usuarioId) {
    return jdbc.sql(
            """
            INSERT INTO supervisor (dni, nombres, apellidos, celular, turno, zonas, descansos,
                   creado_por)
            VALUES (:d, :n, :a, :c, :t, CAST(:z AS smallint[]), CAST(:de AS smallint[]), :u)
            RETURNING id
            """)
        .param("d", dni)
        .param("n", nombres)
        .param("a", apellidos)
        .param("c", celular, Types.VARCHAR)
        .param("t", turno)
        .param("z", arreglo(zonas))
        .param("de", arreglo(descansos))
        .param("u", usuarioId)
        .query(Long.class)
        .single();
  }

  public int editarSupervisor(
      long id,
      int version,
      String dni,
      String nombres,
      String apellidos,
      String celular,
      String turno,
      List<Short> zonas,
      List<Short> descansos) {
    return jdbc.sql(
            """
            UPDATE supervisor SET dni = :d, nombres = :n, apellidos = :a, celular = :c, turno = :t,
                   zonas = CAST(:z AS smallint[]), descansos = CAST(:de AS smallint[]),
                   version = version + 1
             WHERE id = :id AND version = :v AND activo
            """)
        .param("d", dni)
        .param("n", nombres)
        .param("a", apellidos)
        .param("c", celular, Types.VARCHAR)
        .param("t", turno)
        .param("z", arreglo(zonas))
        .param("de", arreglo(descansos))
        .param("id", id)
        .param("v", version)
        .update();
  }

  public int darDeBajaSupervisor(long id, long usuarioId, String motivo) {
    return jdbc.sql(
            """
            UPDATE supervisor SET activo = false, baja_por = :u, baja_motivo = :m,
                   version = version + 1
             WHERE id = :id AND activo
            """)
        .param("u", usuarioId)
        .param("m", motivo)
        .param("id", id)
        .update();
  }

  // ------------------------------------------------------------------ feriados

  private static Feriado leerFeriado(ResultSet rs, int n) throws SQLException {
    return new Feriado(
        rs.getLong("id"), rs.getString("fecha"), rs.getString("nombre"), rs.getInt("version"));
  }

  /** Feriados vigentes desde una fecha, en orden. */
  public List<Feriado> feriados(LocalDate desde) {
    return jdbc.sql(
            """
            SELECT id, to_char(fecha, 'YYYY-MM-DD') AS fecha, nombre, version
              FROM feriado WHERE activo AND fecha >= :d ORDER BY fecha
            """)
        .param("d", desde)
        .query(PersonalRepositorio::leerFeriado)
        .list();
  }

  public Optional<Feriado> feriado(long id) {
    return jdbc.sql(
            """
            SELECT id, to_char(fecha, 'YYYY-MM-DD') AS fecha, nombre, version
              FROM feriado WHERE activo AND id = :id
            """)
        .param("id", id)
        .query(PersonalRepositorio::leerFeriado)
        .optional();
  }

  public boolean esFeriado(LocalDate fecha) {
    return jdbc.sql("SELECT EXISTS (SELECT 1 FROM feriado WHERE activo AND fecha = :f)")
        .param("f", fecha)
        .query(Boolean.class)
        .single();
  }

  public long crearFeriado(LocalDate fecha, String nombre, long usuarioId) {
    return jdbc.sql(
            "INSERT INTO feriado (fecha, nombre, creado_por) VALUES (:f, :n, :u) RETURNING id")
        .param("f", fecha)
        .param("n", nombre)
        .param("u", usuarioId)
        .query(Long.class)
        .single();
  }

  public int renombrarFeriado(long id, int version, String nombre, long usuarioId) {
    return jdbc.sql(
            """
            UPDATE feriado SET nombre = :n, actualizado_por = :u, version = version + 1
             WHERE id = :id AND version = :v AND activo
            """)
        .param("n", nombre)
        .param("u", usuarioId)
        .param("id", id)
        .param("v", version)
        .update();
  }

  public int quitarFeriado(long id, int version, long usuarioId) {
    return jdbc.sql(
            """
            UPDATE feriado SET activo = false, actualizado_por = :u, version = version + 1
             WHERE id = :id AND version = :v AND activo
            """)
        .param("u", usuarioId)
        .param("id", id)
        .param("v", version)
        .update();
  }
}
