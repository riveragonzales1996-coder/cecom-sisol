package pe.sisol.cecom.configuracion;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.dominio.TextoSeguro;
import pe.sisol.cecom.dominio.Turnos;
import pe.sisol.cecom.registro.Bitacora;

/**
 * Horario de los turnos editable (D219). Solo el administrador lo cambia, con motivo, y el cambio
 * vale desde una fecha futura (mañana o después): los turnos de hoy y los pasados conservan su
 * horario, así el tareo y la bitácora no cambian. Los horarios viven en la tabla horario_turno y se
 * cargan en {@link Turnos}, de donde sale toda la hora de los turnos del sistema.
 */
@Service
public class ServicioHorarios {

  /** Un turno dura entre 8 y 16 horas. */
  static final Duration MINIMO = Duration.ofHours(8);

  static final Duration MAXIMO = Duration.ofHours(16);

  public record Vigente(String desde, String dia, String noche, String porQuien, String motivo) {}

  public record Pantalla(
      String dia,
      String noche,
      List<Vigente> horarios,
      String primeraFecha,
      boolean puedoCambiar) {}

  public record Cambio(String desde, String dia, String noche, String motivo) {}

  private final JdbcClient jdbc;
  private final Turnos turnos;
  private final Bitacora bitacora;
  private final Clock reloj;

  public ServicioHorarios(JdbcClient jdbc, Turnos turnos, Bitacora bitacora, Clock reloj) {
    this.jdbc = jdbc;
    this.turnos = turnos;
    this.bitacora = bitacora;
    this.reloj = reloj;
  }

  /** Carga los horarios al arrancar y cada 5 minutos (por si otro proceso los cambió). */
  @EventListener(ApplicationReadyEvent.class)
  @Scheduled(initialDelay = 300_000, fixedDelay = 300_000)
  public void cargar() {
    Map<LocalDate, Turnos.Horario> m = new TreeMap<>();
    jdbc.sql("SELECT vigente_desde, inicio_diurno, inicio_nocturno FROM horario_turno")
        .query(
            (rs, n) ->
                m.put(
                    rs.getObject("vigente_desde", LocalDate.class),
                    new Turnos.Horario(
                        rs.getObject("inicio_diurno", LocalTime.class),
                        rs.getObject("inicio_nocturno", LocalTime.class))))
        .list();
    turnos.usar(m);
  }

  private LocalDate hoy() {
    return reloj.instant().atZone(Turnos.LIMA).toLocalDate();
  }

  @Transactional(readOnly = true)
  public Pantalla pantalla(UsuarioActual quien) {
    LocalDate hoy = hoy();
    Turnos.Horario h = turnos.horario(hoy);
    List<Vigente> lista = new ArrayList<>();
    jdbc.sql(
            "SELECT to_char(h.vigente_desde, 'DD/MM/YYYY') AS desde,"
                + " to_char(h.inicio_diurno, 'HH24:MI') AS dia,"
                + " to_char(h.inicio_nocturno, 'HH24:MI') AS noche,"
                + " coalesce(u.nombre, 'Sistema') AS quien, coalesce(h.motivo, '') AS motivo"
                + " FROM horario_turno h LEFT JOIN usuario u ON u.id = h.creado_por"
                + " WHERE h.vigente_desde >= (SELECT max(vigente_desde) FROM horario_turno"
                + " WHERE vigente_desde <= :hoy) ORDER BY h.vigente_desde")
        .param("hoy", hoy)
        .query(
            (rs, n) ->
                lista.add(
                    new Vigente(
                        rs.getString("desde"),
                        rs.getString("dia"),
                        rs.getString("noche"),
                        rs.getString("quien"),
                        rs.getString("motivo"))))
        .list();
    return new Pantalla(
        h.inicioDiurno().toString(),
        h.inicioNocturno().toString(),
        lista,
        hoy.plusDays(1).toString(),
        quien.puede("CONFIG_EDITAR"));
  }

  /** Horario de hoy, para los textos de la consola («Día (07:00 a 19:00)»). */
  public Turnos.Horario deHoy() {
    return turnos.horario(hoy());
  }

  @Transactional
  public String cambiar(UsuarioActual quien, Cambio c) {
    if (!quien.puede("CONFIG_EDITAR")) {
      throw new ErrorDeNegocio(403, "Solo el administrador cambia el horario de los turnos.");
    }
    if (c == null) {
      throw ErrorDeNegocio.invalido("Faltan los datos del horario.");
    }
    LocalDate desde;
    LocalTime dia;
    LocalTime noche;
    try {
      desde = LocalDate.parse(c.desde() == null ? "" : c.desde());
      dia = LocalTime.parse(c.dia() == null ? "" : c.dia());
      noche = LocalTime.parse(c.noche() == null ? "" : c.noche());
    } catch (DateTimeParseException e) {
      throw ErrorDeNegocio.invalido("Escribe la fecha (AAAA-MM-DD) y las horas (HH:MM).");
    }
    LocalDate hoy = hoy();
    if (!desde.isAfter(hoy)) {
      throw ErrorDeNegocio.invalido(
          "El nuevo horario vale desde mañana o después: los turnos de hoy no se cambian.");
    }
    if (desde.isAfter(hoy.plusDays(366))) {
      throw ErrorDeNegocio.invalido("Elige una fecha dentro del próximo año.");
    }
    if (dia.getSecond() != 0 || noche.getSecond() != 0 || dia.getNano() != 0) {
      throw ErrorDeNegocio.invalido("Las horas van sin segundos.");
    }
    if (dia.getMinute() % 15 != 0 || noche.getMinute() % 15 != 0) {
      throw ErrorDeNegocio.invalido("Las horas van en punto, y cuarto, y media o menos cuarto.");
    }
    if (!dia.isBefore(noche)) {
      throw ErrorDeNegocio.invalido("El turno de día debe empezar antes que el de noche.");
    }
    Duration largoDia = Duration.between(dia, noche);
    Duration largoNoche = Duration.ofHours(24).minus(largoDia);
    if (largoDia.compareTo(MINIMO) < 0
        || largoDia.compareTo(MAXIMO) > 0
        || largoNoche.compareTo(MINIMO) < 0
        || largoNoche.compareTo(MAXIMO) > 0) {
      throw ErrorDeNegocio.invalido("Cada turno debe durar entre 8 y 16 horas.");
    }
    String motivo = TextoSeguro.limpiar(c.motivo() == null ? "" : c.motivo().trim(), 300);
    if (motivo.codePointCount(0, motivo.length()) < 5) {
      throw ErrorDeNegocio.invalido("Escribe el motivo del cambio (al menos 5 letras).");
    }
    Turnos.Horario antes = turnos.horario(desde);
    jdbc.sql(
            "INSERT INTO horario_turno (vigente_desde, inicio_diurno, inicio_nocturno, creado_por,"
                + " motivo) VALUES (:d, :hd, :hn, :u, :m)"
                + " ON CONFLICT (vigente_desde) DO UPDATE SET inicio_diurno = EXCLUDED.inicio_diurno,"
                + " inicio_nocturno = EXCLUDED.inicio_nocturno, creado_por = EXCLUDED.creado_por,"
                + " motivo = EXCLUDED.motivo, creado_en = now()")
        .param("d", desde)
        .param("hd", dia)
        .param("hn", noche)
        .param("u", quien.id())
        .param("m", motivo)
        .update();
    Map<String, String> d = new LinkedHashMap<>();
    d.put("desde", desde.toString());
    d.put("dia_antes", antes.inicioDiurno().toString());
    d.put("noche_antes", antes.inicioNocturno().toString());
    d.put("dia", dia.toString());
    d.put("noche", noche.toString());
    d.put("motivo", motivo);
    bitacora.deUsuario(quien, "HORARIO_TURNOS_CAMBIADO", d);
    cargar();
    return "Horario guardado: desde el "
        + desde.getDayOfMonth()
        + "/"
        + desde.getMonthValue()
        + ", el turno de día empieza a las "
        + dia
        + " y el de noche a las "
        + noche
        + ". Quedó en la bitácora.";
  }
}
