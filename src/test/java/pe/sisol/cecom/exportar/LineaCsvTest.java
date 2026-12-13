package pe.sisol.cecom.exportar;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Las tablas grandes de «Descargar todo el sistema» salen en CSV, que Excel abre. */
class LineaCsvTest {

  static String linea(Object... celdas) {
    return new String(ServicioExportacion.lineaCsv(Arrays.asList(celdas)), StandardCharsets.UTF_8);
  }

  @Test
  @DisplayName("Hallazgo 145: ningún texto se abre como fórmula en Excel")
  void sinFormulas() {
    // Los cuatro signos de siempre, la tabulación y el retorno (Excel los salta al inicio) y los
    // signos de ancho completo: todos quedan con un apóstrofo delante.
    for (String malo :
        List.of(
            "=1+1", "+51999", "-2+3", "@SUM(A1)", "\t=1+1", "\r=1+1", "＝1+1", "＋1", "－1", "＠A")) {
      assertThat(linea(malo)).as(malo).startsWith("\"'");
    }
    assertThat(linea("=HYPERLINK(\"http://x\")"))
        .isEqualTo("\"'=HYPERLINK(\"\"http://x\"\")\"\r\n");
  }

  @Test
  @DisplayName("Los números, los textos normales y las celdas vacías salen tal cual")
  void valoresNormales() {
    assertThat(linea(-12L, "Pérez; \"Ñaupari\"", null, "S. Mirones"))
        .isEqualTo("\"-12\";\"Pérez; \"\"Ñaupari\"\"\";;\"S. Mirones\"\r\n");
  }
}
