package pe.sisol.cecom.excel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LectorExcelTest {

  static byte[] zip(String... nombreYContenido) throws Exception {
    ByteArrayOutputStream b = new ByteArrayOutputStream();
    try (ZipOutputStream z = new ZipOutputStream(b)) {
      for (int i = 0; i + 1 < nombreYContenido.length; i += 2) {
        z.putNextEntry(new ZipEntry(nombreYContenido[i]));
        z.write(nombreYContenido[i + 1].getBytes(StandardCharsets.UTF_8));
        z.closeEntry();
      }
    }
    return b.toByteArray();
  }

  static String hoja(String filas) {
    return "<?xml version=\"1.0\"?><worksheet><sheetData>" + filas + "</sheetData></worksheet>";
  }

  @Test
  @DisplayName("Lee lo que escribe el propio sistema: textos, números y celdas vacías")
  void idaYVuelta() {
    byte[] xlsx =
        new LibroExcel()
            .hoja(
                "Agentes",
                List.of(
                    List.of("DNI", "Apellidos", "Nombres"),
                    Arrays.asList("01234567", "Pérez  Ñaupari", null),
                    Arrays.asList(12345678, null, "José")),
                List.of(),
                1,
                0)
            .bytes();
    List<List<String>> filas = LectorExcel.primeraHoja(xlsx, 10);
    assertThat(filas).hasSize(3);
    assertThat(filas.get(1)).containsExactly("01234567", "Pérez Ñaupari");
    assertThat(filas.get(2)).containsExactly("12345678", "", "José");
  }

  @Test
  @DisplayName("Textos compartidos, números con decimales de más y filas vacías")
  void formatosDeExcel() throws Exception {
    byte[] xlsx =
        zip(
            "xl/sharedStrings.xml",
            "<sst><si><t>DNI</t></si><si><r><t>Qui</t></r><r><t>spe</t></r>"
                + "<rPh><t>ruido</t></rPh></si></sst>",
            "xl/worksheets/sheet1.xml",
            hoja(
                "<row r=\"1\"><c r=\"A1\" t=\"s\"><v>0</v></c><c r=\"C1\" t=\"s\"><v>1</v></c></row>"
                    + "<row r=\"2\"><c r=\"A2\"/></row>"
                    + "<row r=\"3\"><c r=\"A3\"><v>1.2345678E7</v></c><c r=\"B3\"><v>7.0</v></c>"
                    + "<c r=\"C3\" t=\"b\"><v>1</v></c></row>"));
    List<List<String>> filas = LectorExcel.primeraHoja(xlsx, 10);
    assertThat(filas).hasSize(2);
    assertThat(filas.get(0)).containsExactly("DNI", "", "Quispe");
    assertThat(filas.get(1)).containsExactly("12345678", "7", "SI");
  }

  @Test
  @DisplayName("Archivos que no se aceptan: falsos, con fórmulas, con DTD, enormes o muy largos")
  void rechazos() throws Exception {
    assertThatThrownBy(() -> LectorExcel.primeraHoja("hola".getBytes(StandardCharsets.UTF_8), 10))
        .isInstanceOf(LectorExcel.ArchivoInvalido.class)
        .hasMessageContaining("no es un Excel");
    assertThatThrownBy(() -> LectorExcel.primeraHoja(zip("otro.txt", "x"), 10))
        .hasMessageContaining("primera hoja");
    byte[] formula =
        zip(
            "xl/worksheets/sheet1.xml",
            hoja("<row r=\"1\"><c r=\"A1\"><f>1+1</f><v>2</v></c></row>"));
    assertThatThrownBy(() -> LectorExcel.primeraHoja(formula, 10)).hasMessageContaining("fórmula");
    byte[] xxe =
        zip(
            "xl/worksheets/sheet1.xml",
            "<?xml version=\"1.0\"?><!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/passwd\">]>"
                + "<worksheet><sheetData><row r=\"1\"><c r=\"A1\" t=\"inlineStr\"><is><t>&e;</t>"
                + "</is></c></row></sheetData></worksheet>");
    assertThatThrownBy(() -> LectorExcel.primeraHoja(xxe, 10))
        .isInstanceOf(LectorExcel.ArchivoInvalido.class);
    byte[] bomba = zip("xl/worksheets/sheet1.xml", hoja(""), "relleno.bin", "0".repeat(13_000_000));
    assertThatThrownBy(() -> LectorExcel.primeraHoja(bomba, 10))
        .hasMessageContaining("ocupa demasiado");
    String fila = "<row><c t=\"inlineStr\"><is><t>a</t></is></c></row>";
    byte[] larga = zip("xl/worksheets/sheet1.xml", hoja(fila.repeat(12)));
    assertThatThrownBy(() -> LectorExcel.primeraHoja(larga, 10))
        .hasMessageContaining("demasiadas filas");
    assertThatThrownBy(() -> LectorExcel.primeraHoja(new byte[700_000], 10))
        .isInstanceOf(LectorExcel.ArchivoInvalido.class);
  }

  @Test
  @DisplayName(
      "Hallazgo 144: un número con un exponente gigante no se desarrolla (agotaría la memoria)")
  void numeroConExponenteGigante() throws Exception {
    byte[] xlsx =
        zip(
            "xl/worksheets/sheet1.xml",
            hoja(
                "<row r=\"1\"><c r=\"A1\"><v>1E999999999</v></c><c r=\"B1\"><v>1E-999999999</v></c>"
                    + "<c r=\"C1\"><v>-9.99E+2000000000</v></c><c r=\"D1\"><v>1.50E2</v></c>"
                    + "<c r=\"E1\"><v>0E-999999999</v></c></row>"));
    List<List<String>> filas =
        org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(
            java.time.Duration.ofSeconds(5), () -> LectorExcel.primeraHoja(xlsx, 10));
    // Los tres primeros quedan como llegaron (la importación los rechazará por no ser un dato
    // válido); los normales se siguen leyendo sin exponente.
    assertThat(filas.get(0))
        .containsExactly("1E999999999", "1E-999999999", "-9.99E+2000000000", "150", "0");
    assertThat(LectorExcel.numeroComoTexto("12345678")).isEqualTo("12345678");
    assertThat(LectorExcel.numeroComoTexto("7.0")).isEqualTo("7");
    assertThat(LectorExcel.numeroComoTexto("-12.046374")).isEqualTo("-12.046374");
    assertThat(LectorExcel.numeroComoTexto("1E40")).isEqualTo("1E40");
    assertThat(LectorExcel.numeroComoTexto("1E39")).hasSize(40).startsWith("1000");
    assertThat(LectorExcel.numeroComoTexto("no es número")).isEqualTo("no es número");
  }

  @Test
  @DisplayName("Columnas por su letra")
  void columnas() {
    assertThat(LectorExcel.columna("A1")).isZero();
    assertThat(LectorExcel.columna("Z9")).isEqualTo(25);
    assertThat(LectorExcel.columna("AB7")).isEqualTo(27);
    assertThat(LectorExcel.columna("ZZZZ1")).isEqualTo(LectorExcel.MAXIMO_COLUMNAS);
  }
}
