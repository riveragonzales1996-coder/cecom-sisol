package pe.sisol.cecom.config;

import java.util.Arrays;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/** Se niega a arrancar en producción si hay una configuración peligrosa. */
@Component
public class VerificacionArranque {

  private final Environment entorno;
  private final boolean simulador;

  public VerificacionArranque(Environment entorno, @Value("${cecom.simulador.habilitado}") boolean simulador) {
    this.entorno = entorno;
    this.simulador = simulador;
  }

  @EventListener(ApplicationReadyEvent.class)
  public void verificar() {
    revisar(Arrays.asList(entorno.getActiveProfiles()), entorno.getDefaultProfiles(), simulador);
  }

  /** Lógica separada para poder probarla sin arrancar el sistema. */
  static void revisar(java.util.List<String> activos, String[] porDefecto, boolean simulador) {
    boolean prod = activos.contains("prod") || (activos.isEmpty() && Arrays.asList(porDefecto).contains("prod"));
    if (prod && simulador) {
      throw new IllegalStateException("El simulador de agentes NO puede estar activo en producción");
    }
    if (prod && (activos.contains("dev") || activos.contains("test"))) {
      throw new IllegalStateException("Perfiles de desarrollo/pruebas mezclados con producción");
    }
  }
}
