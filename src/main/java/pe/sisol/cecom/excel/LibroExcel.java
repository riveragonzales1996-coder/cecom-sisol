package pe.sisol.cecom.excel;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Escribe un libro de Excel (.xlsx) sencillo, sin librerías externas: hojas con texto y números,
 * encabezados en negrita, anchos de columna y paneles fijos.
 *
 * <p>Seguridad: todo texto se guarda como TEXTO (nunca como fórmula, aunque empiece con «=», «+»,
 * «-» o «@»), se escapa para XML y se le quitan los caracteres de control.
 */
public final class LibroExcel {

  private static final String XML = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>";
  private static final String NS = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
  private static final String REL =
      "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
  private static final String PAQ = "http://schemas.openxmlformats.org/package/2006/relationships";
  private static final String TIPO = "application/vnd.openxmlformats-officedocument.";

  /** Tipo de contenido de un .xlsx, para la respuesta HTTP. */
  public static final String TIPO_MIME = TIPO + "spreadsheetml.sheet";

  private record Hoja(
      String nombre,
      List<List<Object>> filas,
      List<Integer> anchos,
      int encabezados,
      int columnasFijas) {}

  private final List<Hoja> hojas = new ArrayList<>();

  /**
   * Agrega una hoja.
   *
   * @param filas cada celda es un texto, un número entero o null (vacía)
   * @param anchos ancho de cada columna, en caracteres (las que falten usan 12)
   * @param encabezados cuántas filas de arriba van en negrita y quedan fijas al bajar
   * @param columnasFijas cuántas columnas de la izquierda quedan fijas al avanzar
   */
  public LibroExcel hoja(
      String nombre,
      List<List<Object>> filas,
      List<Integer> anchos,
      int encabezados,
      int columnasFijas) {
    if (hojas.size() >= 20) {
      throw new IllegalStateException("Demasiadas hojas");
    }
    List<List<Object>> copia = new ArrayList<>();
    for (List<Object> f : filas) {
      copia.add(new ArrayList<>(f));
    }
    hojas.add(
        new Hoja(nombreDeHoja(nombre), copia, List.copyOf(anchos), encabezados, columnasFijas));
    return this;
  }

  /** El archivo .xlsx completo. */
  public byte[] bytes() {
    if (hojas.isEmpty()) {
      throw new IllegalStateException("El libro no tiene hojas");
    }
    ByteArrayOutputStream salida = new ByteArrayOutputStream();
    try (ZipOutputStream zip = new ZipOutputStream(salida, StandardCharsets.UTF_8)) {
      StringBuilder tipos = new StringBuilder(XML);
      tipos
          .append("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">")
          .append("<Default Extension=\"rels\" ContentType=\"")
          .append("application/vnd.openxmlformats-package.relationships+xml\"/>")
          .append("<Default Extension=\"xml\" ContentType=\"application/xml\"/>")
          .append("<Override PartName=\"/xl/workbook.xml\" ContentType=\"")
          .append(TIPO)
          .append("spreadsheetml.sheet.main+xml\"/>")
          .append("<Override PartName=\"/xl/styles.xml\" ContentType=\"")
          .append(TIPO)
          .append("spreadsheetml.styles+xml\"/>");
      StringBuilder libro = new StringBuilder(XML);
      libro
          .append("<workbook xmlns=\"")
          .append(NS)
          .append("\" xmlns:r=\"")
          .append(REL)
          .append("\"><sheets>");
      StringBuilder rels = new StringBuilder(XML);
      rels.append("<Relationships xmlns=\"").append(PAQ).append("\">");
      for (int i = 0; i < hojas.size(); i++) {
        int n = i + 1;
        tipos
            .append("<Override PartName=\"/xl/worksheets/sheet")
            .append(n)
            .append(".xml\" ContentType=\"")
            .append(TIPO)
            .append("spreadsheetml.worksheet+xml\"/>");
        libro
            .append("<sheet name=\"")
            .append(escapar(hojas.get(i).nombre()))
            .append("\" sheetId=\"")
            .append(n)
            .append("\" r:id=\"rId")
            .append(n)
            .append("\"/>");
        rels.append("<Relationship Id=\"rId")
            .append(n)
            .append("\" Type=\"")
            .append(REL)
            .append("/worksheet\" Target=\"worksheets/sheet")
            .append(n)
            .append(".xml\"/>");
      }
      tipos.append("</Types>");
      libro.append("</sheets></workbook>");
      rels.append("<Relationship Id=\"rId")
          .append(hojas.size() + 1)
          .append("\" Type=\"")
          .append(REL)
          .append("/styles\" Target=\"styles.xml\"/></Relationships>");

      entrada(zip, "[Content_Types].xml", tipos.toString());
      entrada(
          zip,
          "_rels/.rels",
          XML
              + "<Relationships xmlns=\""
              + PAQ
              + "\"><Relationship Id=\"rId1\" Type=\""
              + REL
              + "/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>");
      entrada(zip, "xl/workbook.xml", libro.toString());
      entrada(zip, "xl/_rels/workbook.xml.rels", rels.toString());
      entrada(zip, "xl/styles.xml", estilos());
      for (int i = 0; i < hojas.size(); i++) {
        entrada(zip, "xl/worksheets/sheet" + (i + 1) + ".xml", hojaXml(hojas.get(i)));
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return salida.toByteArray();
  }

  private static void entrada(ZipOutputStream zip, String nombre, String contenido)
      throws IOException {
    ZipEntry e = new ZipEntry(nombre);
    e.setTime(0L);
    zip.putNextEntry(e);
    zip.write(contenido.getBytes(StandardCharsets.UTF_8));
    zip.closeEntry();
  }

  /** Dos estilos: 0 = normal, 1 = negrita con fondo gris (encabezados). */
  private static String estilos() {
    return XML
        + "<styleSheet xmlns=\""
        + NS
        + "\"><fonts count=\"2\"><font><sz val=\"10\"/><name val=\"Calibri\"/></font>"
        + "<font><b/><sz val=\"10\"/><name val=\"Calibri\"/></font></fonts>"
        + "<fills count=\"3\"><fill><patternFill patternType=\"none\"/></fill>"
        + "<fill><patternFill patternType=\"gray125\"/></fill>"
        + "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FFE6EAF0\"/>"
        + "<bgColor indexed=\"64\"/></patternFill></fill></fills>"
        + "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border>"
        + "</borders><cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\""
        + " borderId=\"0\"/></cellStyleXfs><cellXfs count=\"2\">"
        + "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>"
        + "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"2\" borderId=\"0\" xfId=\"0\""
        + " applyFont=\"1\" applyFill=\"1\"/></cellXfs><cellStyles count=\"1\">"
        + "<cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles></styleSheet>";
  }

  private static String hojaXml(Hoja h) {
    StringBuilder x = new StringBuilder(XML);
    x.append("<worksheet xmlns=\"").append(NS).append("\"><sheetViews>");
    x.append("<sheetView workbookViewId=\"0\">");
    if (h.encabezados() > 0 || h.columnasFijas() > 0) {
      x.append("<pane");
      if (h.columnasFijas() > 0) {
        x.append(" xSplit=\"").append(h.columnasFijas()).append('"');
      }
      if (h.encabezados() > 0) {
        x.append(" ySplit=\"").append(h.encabezados()).append('"');
      }
      x.append(" topLeftCell=\"")
          .append(columna(h.columnasFijas()))
          .append(h.encabezados() + 1)
          .append("\" state=\"frozen\"/>");
    }
    x.append("</sheetView></sheetViews>");
    int columnas = h.anchos().size();
    for (List<Object> f : h.filas()) {
      columnas = Math.max(columnas, f.size());
    }
    if (columnas > 0) {
      x.append("<cols>");
      for (int c = 0; c < columnas; c++) {
        int ancho = c < h.anchos().size() ? h.anchos().get(c) : 12;
        x.append("<col min=\"")
            .append(c + 1)
            .append("\" max=\"")
            .append(c + 1)
            .append("\" width=\"")
            .append(Math.max(2, Math.min(120, ancho)))
            .append("\" customWidth=\"1\"/>");
      }
      x.append("</cols>");
    }
    x.append("<sheetData>");
    for (int r = 0; r < h.filas().size(); r++) {
      List<Object> fila = h.filas().get(r);
      x.append("<row r=\"").append(r + 1).append("\">");
      for (int c = 0; c < fila.size(); c++) {
        Object v = fila.get(c);
        if (v == null) {
          continue;
        }
        x.append("<c r=\"").append(columna(c)).append(r + 1).append('"');
        if (r < h.encabezados()) {
          x.append(" s=\"1\"");
        }
        if (v instanceof Integer || v instanceof Long || v instanceof Short) {
          x.append("><v>").append(v).append("</v></c>");
        } else {
          x.append(" t=\"inlineStr\"><is><t xml:space=\"preserve\">")
              .append(escapar(v.toString()))
              .append("</t></is></c>");
        }
      }
      x.append("</row>");
    }
    x.append("</sheetData></worksheet>");
    return x.toString();
  }

  /** Letras de la columna: 0 → A, 25 → Z, 26 → AA. */
  static String columna(int indice) {
    StringBuilder s = new StringBuilder();
    int n = indice;
    do {
      s.insert(0, (char) ('A' + n % 26));
      n = n / 26 - 1;
    } while (n >= 0);
    return s.toString();
  }

  /** Texto seguro para XML: sin caracteres de control y con los signos especiales escapados. */
  static String escapar(String texto) {
    StringBuilder s = new StringBuilder(texto.length() + 16);
    texto
        .codePoints()
        .forEach(
            c -> {
              if (c == '&') {
                s.append("&amp;");
              } else if (c == '<') {
                s.append("&lt;");
              } else if (c == '>') {
                s.append("&gt;");
              } else if (c == '"') {
                s.append("&quot;");
              } else if (c == '\n' || c == '\t') {
                s.append(' ');
              } else if (c >= 0x20 && c != 0xFFFE && c != 0xFFFF && !(c >= 0xD800 && c <= 0xDFFF)) {
                s.appendCodePoint(c);
              }
            });
    return s.toString();
  }

  /** Nombre de hoja válido: hasta 31 caracteres y sin los signos que Excel no acepta. */
  static String nombreDeHoja(String nombre) {
    String limpio = (nombre == null ? "" : nombre).replaceAll("[\\[\\]:*?/\\\\']", " ").trim();
    if (limpio.isEmpty()) {
      limpio = "Hoja";
    }
    return limpio.length() > 31 ? limpio.substring(0, 31) : limpio;
  }
}
