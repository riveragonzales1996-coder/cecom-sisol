package pe.sisol.cecom.dominio;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class NombreCortoTest {

  @Test
  @DisplayName("Los dos ejemplos que dio el usuario")
  void ejemplosDelUsuario() {
    assertThat(NombreCorto.deSede("MIRONES")).isEqualTo("S. Mirones");
    assertThat(NombreCorto.deSede("VILLA EL SALVADOR")).isEqualTo("S. V. Salvador");
  }

  @Test
  @DisplayName("Varias palabras: iniciales y la última entera")
  void variasPalabras() {
    assertThat(NombreCorto.deSede("LOS OLIVOS")).isEqualTo("S. L. Olivos");
    assertThat(NombreCorto.deSede("PUENTE PIEDRA")).isEqualTo("S. P. Piedra");
    assertThat(NombreCorto.deSede("SAN JUAN DE LURIGANCHO")).isEqualTo("S. S. J. Lurigancho");
    assertThat(NombreCorto.deSede("VILLA MARIA DEL TRIUNFO")).isEqualTo("S. V. M. Triunfo");
    assertThat(NombreCorto.deSede("MAGDALENA DEL MAR")).isEqualTo("S. Magdalena Mar");
    assertThat(NombreCorto.deSede("Ate")).isEqualTo("S. Ate");
  }

  @Test
  @DisplayName("Siglas, guiones y calificadores")
  void siglasYCalificadores() {
    assertThat(NombreCorto.deSede("SDJ-EXPRES")).isEqualTo("S. SDJ Expres");
    assertThat(NombreCorto.deSede("METRO UNI")).isEqualTo("S. Metro UNI");
    assertThat(NombreCorto.deSede("CM SINCHI ROCA")).isEqualTo("S. CM S. Roca");
    assertThat(NombreCorto.deSede("SURQUILLO ANEXO")).isEqualTo("S. Surquillo Anx.");
    assertThat(NombreCorto.deSede("FLOR DE AMANCAES AMBULANCIA")).isEqualTo("S. F. Amancaes Amb.");
    assertThat(NombreCorto.deSede("SJL ARCHIVO")).isEqualTo("S. SJL Arch.");
    assertThat(NombreCorto.deSede("SAN ISIDRO - ANTONIO PEZET")).isEqualTo("S. S. Isidro A. Pezet");
    assertThat(NombreCorto.deSede("EL NAZARENO - SJM")).isEqualTo("S. E. Nazareno SJM");
    assertThat(NombreCorto.deSede("MANCHAY II")).isEqualTo("S. Manchay II");
    assertThat(NombreCorto.deSede("SECT BARRIOS ALTOS")).isEqualTo("S. SECT B. Altos");
  }

  @Test
  @DisplayName("Sin nombre, sin abreviatura")
  void vacio() {
    assertThat(NombreCorto.deSede(null)).isEmpty();
    assertThat(NombreCorto.deSede("  ")).isEmpty();
  }
}
