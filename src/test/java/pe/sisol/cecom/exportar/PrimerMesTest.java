package pe.sisol.cecom.exportar;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.YearMonth;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pe.sisol.cecom.tareo.ServicioTareo;

/** Desde qué mes lleva tareo «Descargar todo el sistema». */
class PrimerMesTest {

  static final YearMonth HOY = YearMonth.of(2026, 12);

  @Test
  @DisplayName("Empieza en el mes del primer día programado")
  void elMesDelPrimerDia() {
    assertThat(ServicioExportacion.primerMes(LocalDate.of(2026, 12, 13), HOY)).isEqualTo(HOY);
    assertThat(ServicioExportacion.primerMes(LocalDate.of(2025, 3, 31), HOY))
        .isEqualTo(YearMonth.of(2025, 3));
    assertThat(ServicioExportacion.primerMes(LocalDate.of(2024, 1, 1), HOY))
        .isEqualTo(ServicioTareo.PRIMER_MES);
  }

  @Test
  @DisplayName("Hallazgo 149: nunca antes del primer mes que el tareo sabe armar")
  void nuncaAntesDelPrimerMesDelTareo() {
    assertThat(ServicioExportacion.primerMes(LocalDate.of(2023, 12, 31), HOY))
        .isEqualTo(ServicioTareo.PRIMER_MES);
    assertThat(ServicioExportacion.primerMes(LocalDate.of(2019, 6, 10), HOY))
        .isEqualTo(ServicioTareo.PRIMER_MES);
  }

  @Test
  @DisplayName("Con los años, no más de 6 años atrás")
  void noMasDeSeisAnios() {
    YearMonth despues = YearMonth.of(2033, 5);
    assertThat(ServicioExportacion.primerMes(LocalDate.of(2024, 1, 1), despues))
        .isEqualTo(YearMonth.of(2027, 6));
    // Un mes programado a futuro (hasta dos meses adelante) no arma nada todavía.
    assertThat(ServicioExportacion.primerMes(LocalDate.of(2027, 1, 4), HOY))
        .isEqualTo(YearMonth.of(2027, 1));
  }
}
