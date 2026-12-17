package pe.sisol.cecom.personal;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.dominio.TextoSeguro;
import pe.sisol.cecom.excel.LectorExcel;
import pe.sisol.cecom.excel.LibroExcel;
import pe.sisol.cecom.personal.PersonalRepositorio.Agente;
import pe.sisol.cecom.personal.PersonalRepositorio.Dotacion;
import pe.sisol.cecom.personal.ServicioPersonal.AgenteDatos;
import pe.sisol.cecom.registro.Bitacora;

/**
 * Importar agentes desde Excel (F1.6, D131). Dos pasos: primero una VISTA PREVIA que no guarda nada
 * y dice, fila por fila, qué se cargaría y qué no; después la carga, que vuelve a revisar el mismo
 * archivo y registra solo las filas nuevas y sin observaciones. Lo repetido se marca y no se carga
 * (D129). Un agente que ya existe nunca se modifica desde el Excel.
 */
@Service
public class ServicioImportacion {

  static final int MAXIMO_FILAS = 500;
  private static final List<String> TITULOS =
      List.of(
          "DNI",
          "Apellidos",
          "Nombres",
          "Tipo",
          "Sede",
          "Turno",
          "Zona",
          "Celular",
          "Descansos",
          "Con arma",
          "Documento");
  private static final List<String> DIAS = List.of("LUN", "MAR", "MIE", "JUE", "VIE", "SAB", "DOM");

  /** El archivo que sube la persona: su nombre y su contenido en base64. */
  public record Subida(String nombre, String contenido, String huella, Integer nuevos) {}

  /** Una fila del Excel tal como quedaría. estado: NUEVO, REPETIDO, YA_EXISTE o ERROR. */
  public record FilaVista(
      int fila, String dni, String persona, String puesto, String estado, List<String> avisos) {}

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

  private record Leida(int fila, AgenteDatos datos, String estado, List<String> avisos) {}

  private final PersonalRepositorio repo;
  private final ServicioPersonal personal;
  private final Bitacora bitacora;
  private final JdbcClient jdbc;

  public ServicioImportacion(
      PersonalRepositorio repo, ServicioPersonal personal, Bitacora bitacora, JdbcClient jdbc) {
    this.repo = repo;
    this.personal = personal;
    this.bitacora = bitacora;
    this.jdbc = jdbc;
  }

  private static void exigir(UsuarioActual quien) {
    if (!quien.puede("PERSONAL_GESTIONAR") || !quien.puede("IMPORTAR")) {
      throw new ErrorDeNegocio(403, "Solo el administrador importa personal desde Excel.");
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

  @Transactional(readOnly = true)
  public Plantilla plantilla(UsuarioActual quien) {
    exigir(quien);
    List<List<Object>> agentes = new ArrayList<>();
    agentes.add(new ArrayList<>(TITULOS));
    List<List<Object>> ayuda = new ArrayList<>();
    ayuda.add(List.of("Columna", "Qué va"));
    ayuda.add(
        List.of(
            "DNI",
            "8 dígitos. Escríbelo como texto para no perder los ceros de la izquierda. Si la"
                + " persona es extranjera, aquí va el número de su carnet de extranjería (9 a 12"
                + " dígitos) y en la columna Documento se escribe CE."));
    ayuda.add(List.of("Apellidos", "Como en el DNI."));
    ayuda.add(List.of("Nombres", "Como en el DNI."));
    ayuda.add(List.of("Tipo", "Titular o Descansero."));
    ayuda.add(
        List.of("Sede", "Solo titulares: el código (S05) o el nombre exacto. Ver la hoja Sedes."));
    ayuda.add(List.of("Turno", "Solo titulares: Día o Noche."));
    ayuda.add(List.of("Zona", "Solo descanseros: Norte, Sur, Este o Centro."));
    ayuda.add(List.of("Celular", "Opcional. 9 dígitos."));
    ayuda.add(
        List.of(
            "Descansos",
            "Opcional. Días habituales de descanso: Lun, Mar, Mie, Jue, Vie, Sab, Dom."));
    ayuda.add(List.of("Con arma", "Opcional. Sí o No (dato informativo)."));
    ayuda.add(
        List.of(
            "Documento",
            "Opcional. DNI o CE (carnet de extranjería). Si lo dejas vacío, se toma como DNI."));
    ayuda.add(List.of("", ""));
    ayuda.add(
        List.of(
            "Reglas",
            "Una fila por agente, desde la fila 2 de la hoja Agentes. Máximo 500 filas."));
    ayuda.add(
        List.of("", "Primero verás una vista previa: nada se guarda hasta que pulses «Cargar»."));
    ayuda.add(
        List.of(
            "",
            "Un agente que ya existe (mismo DNI) no se modifica. Lo repetido se marca y no se carga."));
    ayuda.add(List.of("", "No uses fórmulas: escribe los valores."));
    List<List<Object>> sedes = new ArrayList<>();
    sedes.add(List.of("Código", "Sede", "Zona"));
    for (Dotacion d : repo.dotaciones()) {
      sedes.add(List.of(d.codigo(), d.nombre(), d.zona()));
    }
    byte[] bytes =
        new LibroExcel()
            .hoja("Agentes", agentes, List.of(12, 28, 28, 13, 26, 9, 10, 12, 20, 10), 1, 0)
            .hoja("Instrucciones", ayuda, List.of(14, 100), 1, 0)
            .hoja("Sedes", sedes, List.of(9, 36, 10), 1, 0)
            .bytes();
    return new Plantilla("plantilla-agentes.xlsx", bytes);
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
    return columna == null || columna >= fila.size() ? "" : fila.get(columna);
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
    for (String t : List.of("DNI", "APELLIDOS", "NOMBRES", "TIPO")) {
      if (!col.containsKey(t)) {
        throw ErrorDeNegocio.invalido(
            "La primera fila debe tener los títulos de la plantilla (falta «"
                + t
                + "»). Descarga la plantilla y llénala.");
      }
    }
    if (hoja.size() == 1) {
      throw ErrorDeNegocio.invalido("El archivo no tiene agentes: llena desde la fila 2.");
    }
    Map<String, Short> sedePorClave = new HashMap<>();
    for (Dotacion d : repo.dotaciones()) {
      sedePorClave.put(llano(d.codigo()), d.id());
      sedePorClave.putIfAbsent(llano(d.nombre()), d.id());
    }
    Map<String, String> nombreExistente = new HashMap<>();
    for (Agente a : repo.agentes()) {
      nombreExistente.putIfAbsent(llano(a.apellidos() + " " + a.nombres()), a.dni());
    }

    List<Leida> filas = new ArrayList<>();
    Map<String, Integer> vecesDni = new HashMap<>();
    Map<String, Integer> vecesNombre = new HashMap<>();
    for (int i = 1; i < hoja.size(); i++) {
      List<String> f = hoja.get(i);
      List<String> avisos = new ArrayList<>();
      boolean error = false;
      // D252: la columna Documento es opcional; vacía quiere decir DNI.
      String docTexto = llano(celda(f, col.get("DOCUMENTO")));
      String documento = docTexto;
      if (docTexto.isEmpty() || docTexto.equals("DNI")) {
        documento = ServicioPersonal.DOC_DNI;
      } else if (docTexto.equals("CE") || docTexto.startsWith("CARN")) {
        documento = ServicioPersonal.DOC_CARNET;
      }
      boolean conDni = ServicioPersonal.DOC_DNI.equals(documento);
      String dni = celda(f, col.get("DNI")).replace(" ", "");
      if (conDni && dni.matches("\\d{7}")) {
        dni = "0" + dni;
        avisos.add("Al DNI le faltaba un cero a la izquierda: se completó. Revísalo.");
      }
      String tipo = llano(celda(f, col.get("TIPO")));
      String sedeTexto = celda(f, col.get("SEDE"));
      Short sedeId = null;
      if (!sedeTexto.isEmpty()) {
        sedeId = sedePorClave.get(llano(sedeTexto));
        if (sedeId == null) {
          avisos.add(
              "La sede «" + sedeTexto + "» no existe: usa el código (S05) o el nombre exacto.");
          error = true;
        }
      }
      if (tipo.isEmpty()) {
        tipo = sedeTexto.isEmpty() ? "" : "TITULAR";
      } else if (tipo.startsWith("TIT")) {
        tipo = "TITULAR";
      } else if (tipo.startsWith("DESC")) {
        tipo = "DESCANSERO";
      }
      String turnoTexto = llano(celda(f, col.get("TURNO")));
      String turno = null;
      if (turnoTexto.equals("DIA") || turnoTexto.equals("D") || turnoTexto.equals("DIURNO")) {
        turno = "DIURNO";
      } else if (turnoTexto.equals("NOCHE")
          || turnoTexto.equals("N")
          || turnoTexto.equals("NOCTURNO")) {
        turno = "NOCTURNO";
      } else if (!turnoTexto.isEmpty()) {
        avisos.add("Turno desconocido: escribe Día o Noche.");
        error = true;
      }
      List<Integer> descansos = new ArrayList<>();
      for (String d : llano(celda(f, col.get("DESCANSOS"))).split("[,;/ Y]+")) {
        if (d.isEmpty()) {
          continue;
        }
        int dia =
            d.matches("[1-7]")
                ? Integer.parseInt(d)
                : DIAS.indexOf(d.length() >= 3 ? d.substring(0, 3) : d) + 1;
        if (dia < 1) {
          avisos.add(
              "Día de descanso desconocido: «" + d + "». Usa Lun, Mar, Mie, Jue, Vie, Sab, Dom.");
          error = true;
        } else if (!descansos.contains(dia)) {
          descansos.add(dia);
        }
      }
      String arma = llano(celda(f, col.get("CON ARMA")));
      AgenteDatos datos =
          new AgenteDatos(
              dni,
              celda(f, col.get("NOMBRES")),
              celda(f, col.get("APELLIDOS")),
              celda(f, col.get("CELULAR")).replace(" ", ""),
              tipo,
              "TITULAR".equals(tipo) ? sedeId : null,
              "TITULAR".equals(tipo) ? turno : null,
              "DESCANSERO".equals(tipo) ? llano(celda(f, col.get("ZONA"))) : null,
              arma.equals("SI") || arma.equals("X") || arma.equals("1"),
              descansos,
              null,
              documento);
      if (!error) {
        String motivo = personal.revisar(datos);
        if (motivo != null) {
          avisos.add(motivo);
          error = true;
        }
      }
      String estado = error ? "ERROR" : "NUEVO";
      if (!error) {
        Agente existente = repo.agentePorDni(dni).orElse(null);
        if (existente != null) {
          estado = "YA_EXISTE";
          avisos.add(
              existente.activo()
                  ? "Ya está registrado con ese "
                      + ServicioPersonal.nombreDoc(documento)
                      + ": no se modifica."
                  : "Ese "
                      + ServicioPersonal.nombreDoc(documento)
                      + " es de un agente dado de baja: reactívalo en Personal.");
        } else {
          String otro = nombreExistente.get(llano(datos.apellidos() + " " + datos.nombres()));
          if (otro != null) {
            estado = "REPETIDO";
            avisos.add(
                "Ya hay un agente registrado con el mismo nombre y otro documento: revísalo.");
          }
        }
        vecesDni.merge(dni, 1, Integer::sum);
        vecesNombre.merge(llano(datos.apellidos() + " " + datos.nombres()), 1, Integer::sum);
      }
      filas.add(new Leida(i + 1, datos, estado, avisos));
    }
    // Repetidos dentro del mismo archivo: se marcan todas sus filas y ninguna se carga (D129).
    List<Leida> r = new ArrayList<>();
    for (Leida l : filas) {
      String estado = l.estado();
      List<String> avisos = new ArrayList<>(l.avisos());
      if (!"ERROR".equals(estado)) {
        String nombre = llano(l.datos().apellidos() + " " + l.datos().nombres());
        if (vecesDni.getOrDefault(l.datos().dni(), 0) > 1) {
          avisos.add(
              "El mismo "
                  + ServicioPersonal.nombreDoc(l.datos().documento())
                  + " está en más de una fila del archivo.");
          estado = "YA_EXISTE".equals(estado) ? estado : "REPETIDO";
        } else if (vecesNombre.getOrDefault(nombre, 0) > 1) {
          avisos.add("El mismo nombre está en más de una fila del archivo, con otro documento.");
          estado = "YA_EXISTE".equals(estado) ? estado : "REPETIDO";
        }
      }
      r.add(new Leida(l.fila(), l.datos(), estado, avisos));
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
    return n.isEmpty() ? "agentes.xlsx" : n;
  }

  /** Vista previa: no guarda nada. */
  @Transactional(readOnly = true)
  public Vista revisar(UsuarioActual quien, Subida s) {
    exigir(quien);
    byte[] bytes = bytes(s);
    List<Leida> filas = leer(bytes);
    List<FilaVista> vista = new ArrayList<>();
    for (Leida l : filas) {
      AgenteDatos d = l.datos();
      String puesto =
          "TITULAR".equals(d.tipo())
              ? "Titular"
                  + (d.turno() == null ? "" : "NOCTURNO".equals(d.turno()) ? " · noche" : " · día")
              : "DESCANSERO".equals(d.tipo())
                  ? "Descansero" + (d.zona() == null || d.zona().isEmpty() ? "" : " · " + d.zona())
                  : "";
      vista.add(
          new FilaVista(
              l.fila(),
              TextoSeguro.limpiar(
                  (ServicioPersonal.DOC_CARNET.equals(d.documento()) ? "CE " : "") + d.dni(), 16),
              TextoSeguro.limpiar(d.apellidos() + ", " + d.nombres(), 120),
              puesto,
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

  /** Carga las filas nuevas del MISMO archivo que se revisó. Todo o nada. */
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
      throw ErrorDeNegocio.invalido("No hay agentes nuevos que cargar en ese archivo.");
    }
    for (Leida l : filas) {
      if ("NUEVO".equals(l.estado())) {
        personal.crearAgente(quien, l.datos());
      }
    }
    String archivo = nombreDeArchivo(s);
    jdbc.sql(
            """
            INSERT INTO importacion (tipo, archivo_nombre, archivo_sha256, usuario_id, filas_total,
                   filas_ok, filas_error, estado)
            VALUES ('AGENTES', :n, :h, :u, :t, :ok, :e, 'CONFIRMADA')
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
    det.put("agentes_cargados", String.valueOf(nuevos));
    det.put("filas_no_cargadas", String.valueOf(filas.size() - nuevos));
    bitacora.deUsuario(quien, "AGENTES_IMPORTADOS", det);
    return "Se cargaron "
        + nuevos
        + (nuevos == 1 ? " agente nuevo" : " agentes nuevos")
        + " desde «"
        + archivo
        + "»."
        + (filas.size() > nuevos
            ? " "
                + (filas.size() - nuevos)
                + " filas no se cargaron (repetidas, ya registradas o con error)."
            : "");
  }
}
