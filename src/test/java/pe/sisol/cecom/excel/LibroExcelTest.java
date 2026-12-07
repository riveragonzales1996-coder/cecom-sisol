package pe.sisol.cecom.excel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LibroExcelTest {

  static Map<String, String> partes(byte[] xlsx) throws Exception {
    Map<String, String> r = new HashMap<>();
    try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(xlsx))) {
      for (ZipEntry e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) {
        r.put(e.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
      }
    }
    return r;
  }

  @Test
  @DisplayName("El libro trae sus partes y cada una es XML bien formado")
  void estructura() throws Exception {
    byte[] xlsx =
        new LibroExcel()
            .hoja(
                "Tareo", List.of(List.of("N°", "Nombre"), Arrays.asList(1, null)), List.of(5), 1, 1)
            .hoja("Leyenda", List.of(List.of("T", "Trabajó")), List.of(), 0, 0)
            .bytes();
    assertThat(xlsx[0]).isEqualTo((byte) 'P');
    assertThat(xlsx[1]).isEqualTo((byte) 'K');
    Map<String, String> p = partes(xlsx);
    assertThat(p)
        .containsKeys(
            "[Content_Types].xml",
            "_rels/.rels",
            "xl/workbook.xml",
            "xl/_rels/workbook.xml.rels",
            "xl/styles.xml",
            "xl/worksheets/sheet1.xml",
            "xl/worksheets/sheet2.xml");
    DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
    f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
    for (String xml : p.values()) {
      f.newDocumentBuilder().parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    }
    String hoja = p.get("xl/worksheets/sheet1.xml");
    assertThat(hoja).contains("<c r=\"A2\"><v>1</v></c>", "state=\"frozen\"", "s=\"1\"");
    assertThat(hoja).doesNotContain("<c r=\"B2\"");
  }

  @Test
  @DisplayName("Un texto nunca se guarda como fórmula y se escapa para XML")
  void sinFormulas() throws Exception {
    byte[] xlsx =
        new LibroExcel()
            .hoja(
                "Datos",
                List.of(List.of("=1+1", "@cmd|' /C calc'!A0", "<b>&\"x\"</b>", "a\u0001b\nc")),
                List.of(),
                0,
                0)
            .bytes();
    String hoja = partes(xlsx).get("xl/worksheets/sheet1.xml");
    assertThat(hoja).doesNotContain("<f>").doesNotContain("\u0001");
    assertThat(hoja)
        .contains("t=\"inlineStr\"><is><t xml:space=\"preserve\">=1+1</t>")
        .contains("&lt;b&gt;&amp;&quot;x&quot;&lt;/b&gt;")
        .contains(">ab c<");
  }

  @Test
  @DisplayName("Columnas y nombres de hoja")
  void columnasYNombres() {
    assertThat(LibroExcel.columna(0)).isEqualTo("A");
    assertThat(LibroExcel.columna(25)).isEqualTo("Z");
    assertThat(LibroExcel.columna(26)).isEqualTo("AA");
    assertThat(LibroExcel.columna(51)).isEqualTo("AZ");
    assertThat(LibroExcel.columna(52)).isEqualTo("BA");
    assertThat(LibroExcel.nombreDeHoja("Tareo: 2026/12 [x]")).isEqualTo("Tareo  2026 12  x");
    assertThat(LibroExcel.nombreDeHoja("")).isEqualTo("Hoja");
    assertThat(LibroExcel.nombreDeHoja("x".repeat(40))).hasSize(31);
    assertThatThrownBy(() -> new LibroExcel().bytes()).isInstanceOf(IllegalStateException.class);
  }
}
