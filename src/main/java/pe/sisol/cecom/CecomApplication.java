package pe.sisol.cecom;

import java.time.Clock;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import pe.sisol.cecom.dominio.Turnos;

@SpringBootApplication
public class CecomApplication {

  public static void main(String[] args) {
    SpringApplication.run(CecomApplication.class, args);
  }

  /** Reloj del SERVIDOR. Todas las horas del sistema salen de aquí (en pruebas se reemplaza). */
  @Bean
  Clock reloj() {
    return Clock.systemUTC();
  }

  @Bean
  Turnos turnos() {
    return Turnos.porDefecto();
  }
}
