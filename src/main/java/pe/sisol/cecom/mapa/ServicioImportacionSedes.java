package pe.sisol.cecom.mapa;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.dominio.TextoSeguro;
import pe.sisol.cecom.excel.LectorExcel;
import pe.sisol.cecom.excel.LibroExcel;
import pe.sisol.cecom.registro.Bitacora;

/**
 * Importar sedes desde Excel (D138). Igual que con los agentes (D131): primero una VISTA PREVIA que
 * no guarda nada y dice, fila por fila, qué se cargaría; después la carga, que vuelve a revisar el
 * mismo archivo y crea solo las sedes nuevas y sin observaciones. Una sede que ya existe nunca se
 * modifica desde el Excel. Cada sede necesita su punto (latitud y longitud): sin punto no hay
 * geocerca. El punto se puede afinar después en la pestaña Mapa.
 */
@Service
public class ServicioImportacionSedes {

  static final int MAXIMO_FILAS = 100;
  static final int RADIO_POR_DEFECTO = 80;
  private static final List<String> TITULOS =
      List.of("Nombre", "Zona", "Dirección", "Latitud", "Longitud", "Radio");
  private static final List<String> ZONAS = List.of("NORTE", "SUR", "ESTE", "CENTRO");

  /** El archivo que sube la persona: su nombre y su contenido en base64. */
  public record Subida(String nombre, String contenido, String huella, Integer nuevos) {}

  /** Una fila del Excel tal como quedaría. estado: NUEVO, REPETIDO, YA_EXISTE o ERROR. */
  public record FilaVista(
      int fila, String sede, String zona, String punto, String estado, List<String> avisos) {}

  public record Vista(
      String archivo,
      String huella,
      int total,
      int nuevos,
      int repetidos,
      int existentes,
      int errores,
      List<FilaVista> filas) {}

  /** Un archivo para descargar. */
  public record Plantilla(String nombre, byte[] contenido) {
    public Plantilla {
      contenido = contenido.clone();
    }

    @Override
    public byte[] contenido() {
      return contenido.clone();
    }
  }

  private record Leida(
      int fila,
      String nombre,
      String zona,
      String direccion,
      Double latitud,
      Double longitud,
      Integer radio,
      String estado,
      List<String> avisos) {}

  private final ServicioGeocercas geocercas;
  private final Bitacora bitacora;
  private final JdbcClient jdbc;

  public ServicioImportacionSedes(ServicioGeocercas geocercas, Bitacora bitacora, JdbcClient jdbc) {
    this.geocercas = geocercas;
    this.bitacora = bitacora;
    this.jdbc = jdbc;
  }

  private static void exigir(UsuarioActual quien) {
    if (!quien.puede("SEDES_GESTIONAR") || !quien.puede("IMPORTAR")) {
      throw new ErrorDeNegocio(403, "Solo el administrador importa sedes desde Excel.");
    }
  }

  /** Texto en mayúsculas, sin tildes y con espacios simples, para comparar. */
  static String llano(String texto) {
    return Normalizer.normalize(texto == null ? "" : texto, Normalizer.Form.NFD)
        .replaceAll("\\p{M}", "")
        .toUpperCase(Locale.ROOT)
        .replaceAll("\\s+", " ")
        .trim();
  }

  // ------------------------------------------------------------------ plantilla

  public Plantilla plantilla(UsuarioActual quien) {
    exigir(quien);
    List<List<Object>> sedes = new ArrayList<>();
    sedes.add(new ArrayList<>(TITULOS));
    List<List<Object>> ayuda = new ArrayList<>();
    ayuda.add(List.of("Columna", "Qué va"));
    ayuda.add(List.of("Nombre", "El nombre de la sede (de 2 a 80 letras)."));
    ayuda.add(List.of("Zona", "Norte, Sur, Este o Centro."));
    ayuda.add(List.of("Dirección", "Opcional."));
    ayuda.add(
        List.of(
            "Latitud",
            "El punto de la sede, primer número. En Lima es negativo y empieza con -11 o -12."
                + " Ejemplo: -12.046374"));
    ayuda.add(
        List.of(
            "Longitud",
            "El punto de la sede, segundo número. En Lima empieza con -76 o -77."
                + " Ejemplo: -77.042793"));
    ayuda.add(
        List.of(
            "Radio",
            "Opcional. Metros de la geocerca, de "
                + ServicioGeocercas.RADIO_MIN
                + " a "
                + ServicioGeocercas.RADIO_MAX
                + ". Si lo dejas vacío, "
                + RADIO_POR_DEFECTO
                + "."));
    ayuda.add(List.of("", ""));
    ayuda.add(
        List.of(
            "Reglas",
            "Una fila por sede, desde la fila 2 de la hoja Sedes. Máximo "
                + MAXIMO_FILAS
                + " filas."));
    ayuda.add(
        List.of("", "Primero verás una vista previa: nada se guarda hasta que pulses «Cargar»."));
    ayuda.add(
        List.of(
            "",
            "Una sede que ya existe (mismo nombre) no se modifica. Lo repetido se marca y no se"
                + " carga."));
    ayuda.add(
        List.of(
            "",
            "Después de cargar, revisa cada punto en la pestaña Mapa y define en Programación"
                + " cuántos agentes pide cada sede."));
    ayuda.add(List.of("", "No uses fórmulas: escribe los valores."));
    byte[] bytes =
        new LibroExcel()
            .hoja("Sedes", sedes, List.of(34, 10, 40, 14, 14, 8), 1, 0)
            .hoja("Instrucciones", ayuda, List.of(14, 100), 1, 0)
            .bytes();
    return new Plantilla("plantilla-sedes.xlsx", bytes);
  }

  // ------------------------------------------------------------------ leer y revisar

  private static byte[] bytes(Subida s) {
    if (s == null || s.contenido() == null || s.contenido().isBlank()) {
      throw ErrorDeNegocio.invalido("Elige el archivo de Excel.");
    }
    if (s.contenido().length() > LectorExcel.MAXIMO_ARCHIVO * 4 / 3 + 8) {
      throw ErrorDeNegocio.invalido("El archivo es demasiado grande (máximo 600 KB).");
    }
    try {
      return Base64.getDecoder().decode(s.contenido().trim());
    } catch (IllegalArgumentException e) {
      throw ErrorDeNegocio.invalido("El archivo no llegó completo. Vuelve a elegirlo.");
    }
  }

  private static String huella(byte[] bytes) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  private static String celda(List<String> fila, Integer columna) {
    return columna == null || columna >= fila.size() ? "" : fila.get(columna).trim();
  }

  /** Un número escrito con punto o con coma decimal. null si no es un número. */
  static Double numero(String texto) {
    String t = texto.replace(" ", "").replace(',', '.');
    if (!t.matches("-?\\d{1,3}(\\.\\d{1,17})?")) {
      return null;
    }
    return Double.valueOf(t);
  }

  private List<Leida> leer(byte[] bytes) {
    List<List<String>> hoja;
    try {
      hoja = LectorExcel.primeraHoja(bytes, MAXIMO_FILAS + 1);
    } catch (LectorExcel.ArchivoInvalido e) {
      throw ErrorDeNegocio.invalido(e.getMessage());
    }
    if (hoja.isEmpty()) {
      throw ErrorDeNegocio.invalido("El archivo está vacío.");
    }
    Map<String, Integer> col = new HashMap<>();
    List<String> cab = hoja.get(0);
    for (int i = 0; i < cab.size(); i++) {
      col.putIfAbsent(llano(cab.get(i)), i);
    }
    for (String t : List.of("NOMBRE", "ZONA", "LATITUD", "LONGITUD")) {
      if (!col.containsKey(t)) {
        throw ErrorDeNegocio.invalido(
            "La primera fila debe tener los títulos de la plantilla (falta «"
                + t
                + "»). Descarga la plantilla de sedes y llénala.");
      }
    }
    if (hoja.size() == 1) {
      throw ErrorDeNegocio.invalido("El archivo no tiene sedes: llena desde la fila 2.");
    }
    Set<String> vigentes = new HashSet<>();
    for (String n : jdbc.sql("SELECT nombre FROM sede WHERE activa").query(String.class).list()) {
      vigentes.add(llano(n));
    }

    List<Leida> filas = new ArrayList<>();
    Map<String, Integer> veces = new HashMap<>();
    for (int i = 1; i < hoja.size(); i++) {
      List<String> f = hoja.get(i);
      List<String> avisos = new ArrayList<>();
      boolean error = false;
      String nombre = celda(f, col.get("NOMBRE"));
      String zona = llano(celda(f, col.get("ZONA")));
      if (!ZONAS.contains(zona)) {
        avisos.add("Zona desconocida: escribe Norte, Sur, Este o Centro.");
        error = true;
      }
      Double lat = numero(celda(f, col.get("LATITUD")));
      Double lon = numero(celda(f, col.get("LONGITUD")));
      if (lat == null || lon == null) {
        avisos.add(
            "Falta el punto de la sede o no es un número: latitud y longitud, por ejemplo"
                + " -12.046374 y -77.042793.");
        error = true;
      }
      Integer radio = RADIO_POR_DEFECTO;
      String radioTexto = celda(f, col.get("RADIO"));
      if (!radioTexto.isEmpty()) {
        Double r = numero(radioTexto);
        if (r == null || r != Math.rint(r)) {
          avisos.add("El radio debe ser un número entero de metros.");
          error = true;
        } else {
          radio = r.intValue();
        }
      }
      String direccion = celda(f, col.get("DIRECCION"));
      if (!error) {
        String motivo = geocercas.revisarSede(nombre, zona, direccion, lat, lon, radio);
        if (motivo != null) {
          avisos.add(
              motivo.replace(
                  " Pulsa en el mapa donde está la sede.",
                  " Revisa la latitud y la longitud (¿están cambiadas?)."));
          error = true;
        }
      }
      String estado = error ? "ERROR" : "NUEVO";
      if (!error) {
        if (vigentes.contains(llano(nombre))) {
          estado = "YA_EXISTE";
          avisos.add("Ya hay una sede vigente con ese nombre: no se modifica.");
        }
        veces.merge(llano(nombre), 1, Integer::sum);
      }
      filas.add(new Leida(i + 1, nombre, zona, direccion, lat, lon, radio, estado, avisos));
    }
    // Repetidas dentro del mismo archivo: se marcan todas sus filas y ninguna se carga.
    List<Leida> r = new ArrayList<>();
    for (Leida l : filas) {
      String estado = l.estado();
      List<String> avisos = new ArrayList<>(l.avisos());
      if (!"ERROR".equals(estado) && veces.getOrDefault(llano(l.nombre()), 0) > 1) {
        avisos.add("El mismo nombre está en más de una fila del archivo.");
        estado = "YA_EXISTE".equals(estado) ? estado : "REPETIDO";
      }
      r.add(
          new Leida(
              l.fila(),
              l.nombre(),
              l.zona(),
              l.direccion(),
              l.latitud(),
              l.longitud(),
              l.radio(),
              estado,
              avisos));
    }
    return r;
  }

  private static int contar(List<Leida> filas, String estado) {
    int n = 0;
    for (Leida l : filas) {
      if (estado.equals(l.estado())) {
        n++;
      }
    }
    return n;
  }

  private static String nombreDeArchivo(Subida s) {
    String n = TextoSeguro.limpiar(s.nombre() == null ? "" : s.nombre(), 120);
    return n.isEmpty() ? "sedes.xlsx" : n;
  }

  /** Vista previa: no guarda nada. */
  @Transactional(readOnly = true)
  public Vista revisar(UsuarioActual quien, Subida s) {
    exigir(quien);
    byte[] bytes = bytes(s);
    List<Leida> filas = leer(bytes);
    List<FilaVista> vista = new ArrayList<>();
    for (Leida l : filas) {
      String punto =
          l.latitud() == null || l.longitud() == null
              ? ""
              : String.format(
                  Locale.ROOT, "%.6f, %.6f · %d m", l.latitud(), l.longitud(), l.radio());
      vista.add(
          new FilaVista(
              l.fila(),
              TextoSeguro.limpiar(l.nombre(), 80).toUpperCase(Locale.ROOT),
              TextoSeguro.limpiar(l.zona(), 12),
              punto,
              l.estado(),
              l.avisos()));
    }
    return new Vista(
        nombreDeArchivo(s),
        huella(bytes),
        filas.size(),
        contar(filas, "NUEVO"),
        contar(filas, "REPETIDO"),
        contar(filas, "YA_EXISTE"),
        contar(filas, "ERROR"),
        vista);
  }

  /** Crea las sedes nuevas del MISMO archivo que se revisó. Todo o nada. */
  @Transactional
  public String cargar(UsuarioActual quien, Subida s) {
    exigir(quien);
    byte[] bytes = bytes(s);
    String huella = huella(bytes);
    if (s.huella() == null || !s.huella().equals(huella)) {
      throw ErrorDeNegocio.conflicto(
          "El archivo no es el mismo que revisaste. Vuelve a pulsar «Revisar archivo».");
    }
    List<Leida> filas = leer(bytes);
    int nuevos = contar(filas, "NUEVO");
    if (s.nuevos() == null || s.nuevos() != nuevos) {
      throw ErrorDeNegocio.conflicto(
          "Los datos del sistema cambiaron desde la vista previa. Revisa el archivo otra vez.");
    }
    if (nuevos == 0) {
      throw ErrorDeNegocio.invalido("No hay sedes nuevas que cargar en ese archivo.");
    }
    for (Leida l : filas) {
      if ("NUEVO".equals(l.estado())) {
        geocercas.crearSede(
            quien, l.nombre(), l.zona(), l.direccion(), l.latitud(), l.longitud(), l.radio());
      }
    }
    String archivo = nombreDeArchivo(s);
    jdbc.sql(
            """
            INSERT INTO importacion (tipo, archivo_nombre, archivo_sha256, usuario_id, filas_total,
                   filas_ok, filas_error, estado)
            VALUES ('SEDES', :n, :h, :u, :t, :ok, :e, 'CONFIRMADA')
            """)
        .param("n", archivo)
        .param("h", huella)
        .param("u", quien.id())
        .param("t", filas.size())
        .param("ok", nuevos)
        .param("e", filas.size() - nuevos)
        .update();
    Map<String, String> det = new LinkedHashMap<>();
    det.put("archivo", archivo);
    det.put("sedes_cargadas", String.valueOf(nuevos));
    det.put("filas_no_cargadas", String.valueOf(filas.size() - nuevos));
    bitacora.deUsuario(quien, "SEDES_IMPORTADAS", det);
    return "Se "
        + (nuevos == 1 ? "creó 1 sede nueva" : "crearon " + nuevos + " sedes nuevas")
        + " desde «"
        + archivo
        + "»."
        + (filas.size() > nuevos
            ? " "
                + (filas.size() - nuevos)
                + " filas no se cargaron (repetidas, ya registradas o con error)."
            : "")
        + " Revisa cada punto en el Mapa y define en Programación cuántos agentes pide cada"
        + " sede.";
  }
}
