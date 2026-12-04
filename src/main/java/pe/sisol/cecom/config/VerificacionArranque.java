package pe.sisol.cecom.config;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.EnvironmentAware;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Se niega a arrancar en producción si hay una configuración peligrosa.
 *
 * <p>Corre ANTES de crear cualquier otra pieza del sistema (es un "BeanFactoryPostProcessor"): así,
 * si alguien mezcla perfiles por error, el sistema se detiene antes de que Flyway cargue datos de
 * prueba en la base de producción y antes de abrir el puerto web.
 */
@Component
public class VerificacionArranque implements BeanFactoryPostProcessor, EnvironmentAware {

  /** Únicos perfiles válidos. Un nombre mal escrito (p. ej. "Prod") detiene el arranque. */
  static final Set<String> PERFILES_VALIDOS = Set.of("dev", "test", "prod");

  private Environment entorno;

  @Override
  public void setEnvironment(Environment entorno) {
    this.entorno = entorno;
  }

  @Override
  public void postProcessBeanFactory(ConfigurableListableBeanFactory fabrica) {
    revisar(
        Arrays.asList(entorno.getActiveProfiles()),
        entorno.getDefaultProfiles(),
        entorno.getProperty("cecom.simulador.habilitado", Boolean.class, Boolean.FALSE));
  }

  /** Lógica separada para poder probarla sin arrancar el sistema. */
  static void revisar(List<String> activos, String[] porDefecto, boolean simulador) {
    for (String perfil : activos) {
      if (!PERFILES_VALIDOS.contains(perfil)) {
        throw new IllegalStateException(
            "Perfil desconocido: '" + perfil + "'. Use solo dev, test o prod.");
      }
    }
    boolean prod =
        activos.contains("prod")
            || (activos.isEmpty() && Arrays.asList(porDefecto).contains("prod"));
    if (prod && simulador) {
      throw new IllegalStateException(
          "El simulador de agentes NO puede estar activo en producción");
    }
    if (prod && (activos.contains("dev") || activos.contains("test"))) {
      throw new IllegalStateException("Perfiles de desarrollo/pruebas mezclados con producción");
    }
  }
}
