package pe.sisol.cecom.config;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.Properties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;

class VerificacionArranqueTest {

  static final String[] PROD = {"prod"};

  @Test
  @DisplayName("Producción con simulador activo: se niega a arrancar")
  void simuladorEnProduccion() {
    assertThrows(
        IllegalStateException.class,
        () -> VerificacionArranque.revisar(List.of("prod"), PROD, true));
    // Sin perfil indicado, el perfil por defecto es prod: también se niega.
    assertThrows(
        IllegalStateException.class, () -> VerificacionArranque.revisar(List.of(), PROD, true));
  }

  @Test
  @DisplayName("Producción mezclada con dev/test: se niega a arrancar")
  void perfilesMezclados() {
    assertThrows(
        IllegalStateException.class,
        () -> VerificacionArranque.revisar(List.of("prod", "test"), PROD, false));
  }

  @Test
  @DisplayName("Perfil mal escrito o desconocido: se niega a arrancar")
  void perfilDesconocido() {
    assertThrows(
        IllegalStateException.class,
        () -> VerificacionArranque.revisar(List.of("Prod"), PROD, false));
    assertThrows(
        IllegalStateException.class,
        () -> VerificacionArranque.revisar(List.of("produccion"), PROD, false));
  }

  @Test
  @DisplayName("Desarrollo sin simulador y producción limpia: permitido")
  void combinacionesValidas() {
    assertDoesNotThrow(() -> VerificacionArranque.revisar(List.of("dev"), PROD, false));
    assertDoesNotThrow(() -> VerificacionArranque.revisar(List.of("prod"), PROD, false));
    assertDoesNotThrow(() -> VerificacionArranque.revisar(List.of(), PROD, false));
  }

  @Test
  @DisplayName("Pruebas con simulador: permitido")
  void simuladorEnPruebas() {
    assertDoesNotThrow(() -> VerificacionArranque.revisar(List.of("test"), PROD, true));
  }

  @Test
  @DisplayName("application.yml: perfil por defecto = prod y simulador apagado en prod")
  void configuracionPorDefecto() {
    YamlPropertiesFactoryBean y = new YamlPropertiesFactoryBean();
    y.setResources(new ClassPathResource("application.yml"));
    Properties p = y.getObject();
    assertEquals("prod", p.getProperty("spring.profiles.default"));
    assertEquals("false", p.getProperty("cecom.simulador.habilitado"));
  }
}
