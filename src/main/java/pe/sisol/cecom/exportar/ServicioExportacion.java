package pe.sisol.cecom.exportar;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.dominio.TextoSeguro;
import pe.sisol.cecom.dominio.Turnos;
import pe.sisol.cecom.excel.LibroExcel;
import pe.sisol.cecom.registro.Bitacora;
import pe.sisol.cecom.tareo.ServicioTareo;

/**
 * «Descargar todo el sistema» (D220): un ZIP con un Excel por cada tabla de la base, el tareo de
 * cada mes ya armado, las fotos de las ocurrencias que todavía se guardan y un LEEME. Solo el
 * administrador. Nunca lleva claves ni secretos (sus columnas se dejan fuera). Todo se lee en una
 * sola foto de la base (lectura repetible), así los archivos cuadran entre sí.
 */
@Service
public class ServicioExportacion {

  /** Tablas internas que no son datos del sistema. */
  private static final Set<String> TABLAS_FUERA =
      Set.of("flyway_schema_history", "spring_session", "spring_session_attributes");

  /** Columnas que nunca salen: claves, secretos, huellas y las imágenes (van aparte, en fotos/). */
  private static boolean columnaFuera(String c) {
    String n = c.toLowerCase(java.util.Locale.ROOT);
    return n.contains("hash")
        || n.contains("secreto")
        || n.contains("huella")
        || n.contains("clave")
        || n.contains("token")
        || n.equals("imagen");
  }

  /**
   * Hasta aquí, la tabla va en Excel. Las más grandes (las ubicaciones de los celulares) van en
   * CSV, que Excel también abre, para no llenar la memoria del servidor.
   */
  static final int MAX_FILAS_EXCEL = 200_000;

  private static final DateTimeFormatter NOMBRE =
      DateTimeFormatter.ofPattern("yyyy-MM-dd'_'HHmm").withZone(Turnos.LIMA);

  private final JdbcClient jdbc;

  /** Para las tablas grandes: lee de a 2000 filas, sin cargarlas todas en memoria. */
  private final JdbcTemplate porPartes;

  private final ServicioTareo tareo;
  private final Bitacora bitacora;
  private final Clock reloj;

  public ServicioExportacion(
      JdbcClient jdbc, DataSource fuente, ServicioTareo tareo, Bitacora bitacora, Clock reloj) {
    this.jdbc = jdbc;
    this.porPartes = new JdbcTemplate(fuente);
    this.porPartes.setFetchSize(2000);
    this.tareo = tareo;
    this.bitacora = bitacora;
    this.reloj = reloj;
  }

  public static void exigirPermiso(UsuarioActual quien) {
    if (!"ADMIN".equals(quien.rol()) || !quien.puede("EXPORTAR")) {
      throw new ErrorDeNegocio(403, "Solo el administrador descarga todo el sistema.");
    }
  }

  public String nombreArchivo() {
    return "cecom-todo-" + NOMBRE.format(reloj.instant()) + ".zip";
  }

  /** Escribe el ZIP completo en la salida. */
  @Transactional(isolation = Isolation.REPEATABLE_READ)
  public void escribir(UsuarioActual quien, OutputStream salida) throws IOException {
    exigirPermiso(quien);
    Map<String, Integer> conteo = new LinkedHashMap<>();
    try (ZipOutputStream zip = new ZipOutputStream(salida, StandardCharsets.UTF_8)) {
      for (String tabla : tablas()) {
        conteo.put(tabla, tabla(zip, tabla));
      }
      int meses = meses(zip, quien);
      int fotos = fotos(zip);
      leeme(zip, quien, conteo, meses, fotos);
    }
    Map<String, String> d = new LinkedHashMap<>();
    d.put("tablas", String.valueOf(conteo.size()));
    d.put("filas", String.valueOf(conteo.values().stream().mapToInt(Integer::intValue).sum()));
    bitacora.deUsuario(quien, "EXPORTACION_COMPLETA", d);
  }

  private List<String> tablas() {
    return jdbc
        .sql(
            "SELECT c.relname FROM pg_catalog.pg_class c"
                + " JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace"
                + " WHERE n.nspname = 'public' AND c.relkind IN ('r', 'p')"
                + " AND has_table_privilege(c.oid, 'SELECT') ORDER BY c.relname")
        .query(String.class)
        .list()
        .stream()
        .filter(t -> !TABLAS_FUERA.contains(t))
        .toList();
  }

  /** Una tabla en un Excel, o en CSV si es muy grande. Devuelve cuántas filas tiene. */
  private int tabla(ZipOutputStream zip, String tabla) throws IOException {
    if (!tabla.matches("[a-z_][a-z0-9_]{0,62}")) {
      return 0;
    }
    // El nombre sale de information_schema y se comprobó arriba: no viene del usuario.
    String sql = "SELECT * FROM \"" + tabla + "\"";
    long cuantas = jdbc.sql("SELECT count(*) FROM \"" + tabla + "\"").query(Long.class).single();
    List<String> nombres = new ArrayList<>();
    List<Integer> usar = new ArrayList<>();
    int[] total = {0};
    if (cuantas > MAX_FILAS_EXCEL) {
      zip.putNextEntry(new ZipEntry("tablas/" + tabla + ".csv"));
      zip.write(
          new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF}); // para que Excel lea las tildes
      porPartes.query(
          sql,
          (RowCallbackHandler)
              rs -> {
                try {
                  if (nombres.isEmpty()) {
                    columnas(rs.getMetaData(), nombres, usar);
                    zip.write(lineaCsv(new ArrayList<>(nombres)));
                  }
                  List<Object> f = new ArrayList<>(usar.size());
                  for (int i : usar) {
                    f.add(valor(rs, i));
                  }
                  zip.write(lineaCsv(f));
                  total[0]++;
                } catch (IOException e) {
                  throw new java.io.UncheckedIOException(e);
                }
              });
      zip.closeEntry();
      return total[0];
    }
    List<List<Object>> filas = new ArrayList<>();
    jdbc.sql(sql)
        .query(
            (ResultSet rs) -> {
              if (nombres.isEmpty()) {
                columnas(rs.getMetaData(), nombres, usar);
                filas.add(new ArrayList<>(nombres));
              }
              List<Object> f = new ArrayList<>(usar.size());
              for (int i : usar) {
                f.add(valor(rs, i));
              }
              filas.add(f);
              total[0]++;
            });
    if (filas.isEmpty()) {
      filas.add(List.of("(tabla vacía)"));
    }
    List<Integer> anchos = new ArrayList<>();
    for (int i = 0; i < Math.max(1, nombres.size()); i++) {
      anchos.add(18);
    }
    LibroExcel libro = new LibroExcel().hoja(tabla, filas, anchos, 1, 0);
    zip.putNextEntry(new ZipEntry("tablas/" + tabla + ".xlsx"));
    zip.write(libro.bytes());
    zip.closeEntry();
    return total[0];
  }

  private static void columnas(ResultSetMetaData m, List<String> nombres, List<Integer> usar)
      throws SQLException {
    for (int i = 1; i <= m.getColumnCount(); i++) {
      int tipo = m.getColumnType(i);
      if (!columnaFuera(m.getColumnName(i))
          && tipo != Types.BINARY
          && tipo != Types.VARBINARY
          && tipo != Types.LONGVARBINARY) {
        nombres.add(m.getColumnName(i));
        usar.add(i);
      }
    }
  }

  /** Una línea de CSV con punto y coma (lo que usa Excel en español), entre comillas. */
  static byte[] lineaCsv(List<?> celdas) {
    StringBuilder b = new StringBuilder();
    for (int i = 0; i < celdas.size(); i++) {
      if (i > 0) {
        b.append(';');
      }
      Object c = celdas.get(i);
      if (c != null) {
        // Un texto que empieza con =, +, - o @ se abriría como fórmula en Excel. Se usa la misma
        // regla que en los Excel del sistema (TextoSeguro), que cubre también la tabulación, el
        // retorno y los signos de ancho completo (auditoría del 13/12, hallazgo 145).
        String t = c instanceof Number ? c.toString() : TextoSeguro.celdaExcel(c.toString());
        b.append('"').append(t.replace("\"", "\"\"")).append('"');
      }
    }
    b.append("\r\n");
    return b.toString().getBytes(StandardCharsets.UTF_8);
  }

  private static Object valor(ResultSet rs, int i) throws SQLException {
    Object o = rs.getObject(i);
    if (o == null) {
      return null;
    }
    if (o instanceof Integer || o instanceof Short || o instanceof Long) {
      return ((Number) o).longValue();
    }
    String t =
        o instanceof java.sql.Array a
            ? java.util.Arrays.toString((Object[]) a.getArray())
            : o.toString();
    return t.length() > 32_000 ? t.substring(0, 32_000) : t;
  }

  /** El tareo de cada mes con programación, ya armado como lo descarga Tareo. */
  private int meses(ZipOutputStream zip, UsuarioActual quien) throws IOException {
    LocalDate primero =
        jdbc.sql("SELECT min(fecha_operativa) FROM asignacion")
            .query(LocalDate.class)
            .optional()
            .orElse(null);
    if (primero == null) {
      return 0;
    }
    YearMonth hoy = YearMonth.from(reloj.instant().atZone(Turnos.LIMA));
    int n = 0;
    for (YearMonth m = primerMes(primero, hoy); !m.isAfter(hoy); m = m.plusMonths(1)) {
      ServicioTareo.Archivo a = tareo.excel(quien, m.toString());
      zip.putNextEntry(new ZipEntry("tareo/" + a.nombre()));
      zip.write(a.contenido());
      zip.closeEntry();
      n++;
    }
    return n;
  }

  /**
   * El primer mes de tareo que entra en la descarga: el del primer día programado, pero nunca más
   * de 6 años atrás (más de lo que la ley pide guardar, 5) ni antes del primer mes que el tareo
   * sabe armar. Auditoría del 13/12 (hallazgo 149): sin el segundo tope, un día programado más
   * antiguo hacía fallar el tareo de ese mes y con él TODA la descarga del sistema.
   */
  static YearMonth primerMes(LocalDate primerDiaProgramado, YearMonth hoy) {
    YearMonth m = YearMonth.from(primerDiaProgramado);
    if (m.isBefore(hoy.minusMonths(71))) {
      m = hoy.minusMonths(71);
    }
    if (m.isBefore(ServicioTareo.PRIMER_MES)) {
      m = ServicioTareo.PRIMER_MES;
    }
    return m;
  }

  /** Las fotos de las ocurrencias que todavía se guardan (se borran a los 90 días, D218). */
  private int fotos(ZipOutputStream zip) {
    int[] n = {0};
    jdbc.sql(
            "SELECT novedad_id, orden, imagen FROM ocurrencia_foto WHERE imagen IS NOT NULL"
                + " ORDER BY novedad_id, orden")
        .query(
            (ResultSet rs) -> {
              try {
                zip.putNextEntry(
                    new ZipEntry(
                        "fotos/ocurrencia-"
                            + rs.getLong("novedad_id")
                            + "-foto-"
                            + rs.getInt("orden")
                            + ".jpg"));
                zip.write(rs.getBytes("imagen"));
                zip.closeEntry();
                n[0]++;
              } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
              }
            });
    return n[0];
  }

  private void leeme(
      ZipOutputStream zip, UsuarioActual quien, Map<String, Integer> conteo, int meses, int fotos)
      throws IOException {
    StringBuilder t = new StringBuilder();
    t.append("CECOM SISOL: copia de todo el sistema\r\n");
    t.append("Generada el ")
        .append(
            DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
                .withZone(Turnos.LIMA)
                .format(reloj.instant()))
        .append(" (hora de Lima) por ")
        .append(quien.nombre())
        .append(".\r\n\r\n");
    t.append("CONTIENE DATOS PERSONALES: guárdala en un lugar seguro y no la envíes por chat.\r\n");
    t.append("No lleva claves ni secretos.\r\n\r\n");
    t.append("tareo/   El tareo de cada mes, igual que el Excel de la pestaña Tareo (")
        .append(meses)
        .append(" meses).\r\n");
    t.append("fotos/   Las fotos de las ocurrencias que aún se guardan (")
        .append(fotos)
        .append("). Se borran a los 90 días.\r\n");
    t.append("tablas/  Un Excel por cada tabla de la base, con todas sus filas:\r\n");
    for (Map.Entry<String, Integer> e : conteo.entrySet()) {
      t.append("         ").append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
    }
    zip.putNextEntry(new ZipEntry("LEEME.txt"));
    zip.write(t.toString().getBytes(StandardCharsets.UTF_8));
    zip.closeEntry();
  }
}
