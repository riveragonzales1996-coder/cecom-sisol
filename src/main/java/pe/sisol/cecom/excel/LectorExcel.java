package pe.sisol.cecom.excel;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

/**
 * Lee la primera hoja de un Excel (.xlsx) que sube una persona, sin librerías externas y con
 * límites estrictos: es un archivo ajeno, así que se trata con desconfianza.
 *
 * <ul>
 *   <li>Tamaño máximo del archivo y de lo que ocupa al descomprimirse (contra «bombas» de zip).
 *   <li>XML sin DTD ni entidades externas (contra XXE).
 *   <li>Máximo de filas, columnas y letras por celda.
 *   <li>No se aceptan fórmulas: solo valores escritos.
 * </ul>
 */
public final class LectorExcel {

  /** Tamaño máximo del archivo subido. */
  public static final int MAXIMO_ARCHIVO = 600_000;

  static final int MAXIMO_DESCOMPRIMIDO = 12_000_000;
  static final int MAXIMO_PARTES = 300;
  static final int MAXIMO_COLUMNAS = 30;
  static final int MAXIMO_LETRAS = 200;

  private static final String HOJA = "xl/worksheets/sheet1.xml";
  private static final String TEXTOS = "xl/sharedStrings.xml";

  private LectorExcel() {}

  /** El archivo no es un Excel que el sistema pueda leer; el mensaje es para la persona. */
  public static final class ArchivoInvalido extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public ArchivoInvalido(String mensaje) {
      super(mensaje);
    }
  }

  /**
   * Filas de la primera hoja; cada fila, sus celdas como texto (las vacías, ""). Las filas sin
   * ningún dato se omiten.
   *
   * @param maximoFilas cuántas filas con datos se aceptan (contando el encabezado)
   */
  public static List<List<String>> primeraHoja(byte[] xlsx, int maximoFilas) {
    if (xlsx == null || xlsx.length < 4 || xlsx[0] != 'P' || xlsx[1] != 'K') {
      throw new ArchivoInvalido("El archivo no es un Excel (.xlsx).");
    }
    if (xlsx.length > MAXIMO_ARCHIVO) {
      throw new ArchivoInvalido("El archivo es demasiado grande (máximo 600 KB).");
    }
    byte[] hoja = null;
    byte[] textos = null;
    long total = 0;
    int partes = 0;
    try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(xlsx))) {
      byte[] bloque = new byte[8192];
      for (ZipEntry e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) {
        if (++partes > MAXIMO_PARTES) {
          throw new ArchivoInvalido(
              "El archivo tiene demasiadas partes: no parece un Excel normal.");
        }
        boolean interesa = HOJA.equals(e.getName()) || TEXTOS.equals(e.getName());
        ByteArrayOutputStream guardado = interesa ? new ByteArrayOutputStream() : null;
        for (int n = zip.read(bloque); n > 0; n = zip.read(bloque)) {
          total += n;
          if (total > MAXIMO_DESCOMPRIMIDO) {
            throw new ArchivoInvalido("El archivo ocupa demasiado al abrirse: no se acepta.");
          }
          if (guardado != null) {
            guardado.write(bloque, 0, n);
          }
        }
        if (HOJA.equals(e.getName())) {
          hoja = guardado.toByteArray();
        } else if (TEXTOS.equals(e.getName())) {
          textos = guardado.toByteArray();
        }
      }
    } catch (IOException e) {
      throw new ArchivoInvalido("El archivo está dañado o no es un Excel (.xlsx).");
    }
    if (hoja == null) {
      throw new ArchivoInvalido("No se encontró la primera hoja del Excel.");
    }
    try {
      List<String> compartidos = textos == null ? List.of() : compartidos(textos);
      return filas(hoja, compartidos, maximoFilas);
    } catch (XMLStreamException e) {
      throw new ArchivoInvalido("El archivo está dañado o no es un Excel (.xlsx).");
    }
  }

  private static XMLStreamReader lector(byte[] xml) throws XMLStreamException {
    XMLInputFactory f = XMLInputFactory.newFactory();
    f.setProperty(XMLInputFactory.SUPPORT_DTD, Boolean.FALSE);
    f.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, Boolean.FALSE);
    f.setProperty(XMLInputFactory.IS_COALESCING, Boolean.TRUE);
    return f.createXMLStreamReader(new ByteArrayInputStream(xml));
  }

  /** Los textos compartidos del libro (cada celda de texto guarda solo su número de orden). */
  private static List<String> compartidos(byte[] xml) throws XMLStreamException {
    List<String> r = new ArrayList<>();
    XMLStreamReader x = lector(xml);
    StringBuilder actual = null;
    boolean enT = false;
    int fonetico = 0;
    while (x.hasNext()) {
      int tipo = x.next();
      if (tipo == XMLStreamConstants.START_ELEMENT) {
        String n = x.getLocalName();
        if ("si".equals(n)) {
          actual = new StringBuilder();
        } else if ("rPh".equals(n)) {
          fonetico++;
        } else if ("t".equals(n)) {
          enT = true;
        }
      } else if (tipo == XMLStreamConstants.END_ELEMENT) {
        String n = x.getLocalName();
        if ("si".equals(n) && actual != null) {
          r.add(actual.toString());
          actual = null;
          if (r.size() > 200_000) {
            throw new ArchivoInvalido("El archivo tiene demasiados textos.");
          }
        } else if ("rPh".equals(n)) {
          fonetico--;
        } else if ("t".equals(n)) {
          enT = false;
        }
      } else if (tipo == XMLStreamConstants.CHARACTERS
          && enT
          && fonetico == 0
          && actual != null
          && actual.length() <= MAXIMO_LETRAS) {
        actual.append(x.getText());
      }
    }
    return r;
  }

  private static List<List<String>> filas(byte[] xml, List<String> compartidos, int maximoFilas)
      throws XMLStreamException {
    List<List<String>> r = new ArrayList<>();
    XMLStreamReader x = lector(xml);
    List<String> fila = null;
    int columna = -1;
    String tipoCelda = null;
    String referencia = "";
    StringBuilder valor = null;
    boolean enValor = false;
    while (x.hasNext()) {
      int tipo = x.next();
      if (tipo == XMLStreamConstants.START_ELEMENT) {
        String n = x.getLocalName();
        if ("row".equals(n)) {
          fila = new ArrayList<>();
          columna = -1;
        } else if ("c".equals(n) && fila != null) {
          referencia = x.getAttributeValue(null, "r") == null ? "" : x.getAttributeValue(null, "r");
          tipoCelda = x.getAttributeValue(null, "t");
          columna = referencia.isEmpty() ? columna + 1 : columna(referencia);
          valor = new StringBuilder();
        } else if ("f".equals(n) && valor != null) {
          throw new ArchivoInvalido(
              "La celda " + referencia + " tiene una fórmula. Escribe el valor directamente.");
        } else if (("v".equals(n) || "t".equals(n)) && valor != null) {
          enValor = true;
        }
      } else if (tipo == XMLStreamConstants.END_ELEMENT) {
        String n = x.getLocalName();
        if ("v".equals(n) || "t".equals(n)) {
          enValor = false;
        } else if ("c".equals(n) && fila != null && valor != null) {
          if (columna >= MAXIMO_COLUMNAS) {
            if (!valor.toString().isBlank()) {
              throw new ArchivoInvalido("El archivo tiene demasiadas columnas con datos.");
            }
          } else if (columna >= 0) {
            while (fila.size() <= columna) {
              fila.add("");
            }
            fila.set(columna, texto(valor.toString(), tipoCelda, compartidos));
          }
          valor = null;
        } else if ("row".equals(n) && fila != null) {
          boolean conDatos = false;
          for (String c : fila) {
            conDatos |= !c.isEmpty();
          }
          if (conDatos) {
            r.add(fila);
            if (r.size() > maximoFilas) {
              throw new ArchivoInvalido(
                  "El archivo tiene demasiadas filas (máximo " + (maximoFilas - 1) + ").");
            }
          }
          fila = null;
        }
      } else if (tipo == XMLStreamConstants.CHARACTERS && enValor && valor != null) {
        if (valor.length() <= MAXIMO_LETRAS * 2) {
          valor.append(x.getText());
        }
      }
    }
    return r;
  }

  /** El valor de una celda como texto limpio. Un número entero sale sin decimales ni exponente. */
  private static String texto(String crudo, String tipo, List<String> compartidos) {
    String v = crudo;
    if ("s".equals(tipo)) {
      try {
        v = compartidos.get(Integer.parseInt(crudo.trim()));
      } catch (RuntimeException e) {
        throw new ArchivoInvalido("El archivo está dañado (texto compartido que no existe).");
      }
    } else if (tipo == null || "n".equals(tipo)) {
      String t = crudo.trim();
      if (!t.isEmpty()) {
        v = numeroComoTexto(t);
      }
    } else if ("b".equals(tipo)) {
      v = "1".equals(crudo.trim()) ? "SI" : "NO";
    }
    StringBuilder limpio = new StringBuilder();
    v.codePoints()
        .forEach(
            c -> {
              if (c == '\n' || c == '\t' || c == '\r' || c == 0xA0) {
                limpio.append(' ');
              } else if (!Character.isISOControl(c)) {
                limpio.appendCodePoint(c);
              }
            });
    String s = limpio.toString().trim().replaceAll(" {2,}", " ");
    return s.length() > MAXIMO_LETRAS ? s.substring(0, MAXIMO_LETRAS) : s;
  }

  /** Cifras, enteras o decimales, que se aceptan al escribir un número sin exponente. */
  static final int MAXIMO_CIFRAS = 40;

  /**
   * Un número de Excel escrito sin exponente ni ceros de sobra: «1.50E2» → «150». Si no es un
   * número, o es tan grande o tan pequeño que no puede ser un dato real, queda el texto tal cual.
   *
   * <p>Auditoría del 13/12 (hallazgo 144): una celda con «1E999999999» se convertía en un texto de
   * mil millones de ceros; eso agota la memoria y el sistema se reinicia. Un Excel preparado por
   * otra persona podía tumbar el servidor al subirlo. Ahora solo se desarrolla un número de hasta
   * {@value #MAXIMO_CIFRAS} cifras.
   */
  static String numeroComoTexto(String t) {
    BigDecimal n;
    try {
      n = new BigDecimal(t).stripTrailingZeros();
    } catch (NumberFormatException e) {
      return t;
    }
    // Cifras que tendría escrito sin exponente: las enteras (precisión menos escala) y las
    // decimales (la escala). Se calcula con números largos: la escala puede ser enorme.
    long enteras = Math.max(1L, (long) n.precision() - n.scale());
    long decimales = Math.max(0L, n.scale());
    if (enteras > MAXIMO_CIFRAS || decimales > MAXIMO_CIFRAS) {
      return t;
    }
    return n.toPlainString();
  }

  /** Índice de la columna a partir de la referencia de la celda: «A1» → 0, «AB7» → 27. */
  static int columna(String referencia) {
    int n = 0;
    int letras = 0;
    for (int i = 0; i < referencia.length(); i++) {
      char c = referencia.charAt(i);
      if (c >= 'A' && c <= 'Z') {
        n = n * 26 + (c - 'A' + 1);
        if (++letras > 3) {
          return MAXIMO_COLUMNAS;
        }
      } else {
        break;
      }
    }
    return n - 1;
  }
}
