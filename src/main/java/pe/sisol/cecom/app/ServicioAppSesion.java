package pe.sisol.cecom.app;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.registro.Bitacora;

/**
 * Reconoce al celular que hace cada petición de la app. No hay sesión guardada ni cookie: en cada
 * petición se busca la huella del secreto y se comprueba que el celular siga registrado y el agente
 * siga vigente.
 */
@Service
public class ServicioAppSesion {

  /** Cada cuánto se anota en la base que el celular se conectó (no en cada petición). */
  static final Duration ANOTAR_CONTACTO_CADA = Duration.ofMinutes(5);

  public enum Estado {
    /** Celular registrado y agente vigente. */
    VIGENTE,
    /** No hay secreto, o no corresponde a ningún celular. */
    DESCONOCIDO,
    /** El celular estuvo registrado y ya no lo está: hace falta un código nuevo. */
    REVOCADO
  }

  public record Resultado(Estado estado, AgenteActual agente) {}

  private final AppRepositorio repo;
  private final Bitacora bitacora;

  public ServicioAppSesion(AppRepositorio repo, Bitacora bitacora) {
    this.repo = repo;
    this.bitacora = bitacora;
  }

  @Transactional
  public Resultado reconocer(String secreto, Instant ahora) {
    if (!Secretos.pareceSecreto(secreto)) {
      return new Resultado(Estado.DESCONOCIDO, null);
    }
    Optional<AppRepositorio.Celular> fila = repo.porHuella(Secretos.huella(secreto));
    if (fila.isEmpty()) {
      return new Resultado(Estado.DESCONOCIDO, null);
    }
    AppRepositorio.Celular c = fila.get();
    if (c.revocadoEn() != null) {
      return new Resultado(Estado.REVOCADO, null);
    }
    if (!c.agenteActivo()) {
      // No debería pasar (la baja del agente revoca su celular en la base); por si acaso.
      repo.revocar(c.id(), "BAJA");
      return new Resultado(Estado.REVOCADO, null);
    }
    int dias = repo.entero("app.sesion_inactividad_dias", 60);
    if (c.ultimoContacto().plus(Duration.ofDays(dias)).isBefore(ahora)) {
      if (repo.revocar(c.id(), "INACTIVIDAD") == 1) {
        Map<String, String> d = new LinkedHashMap<>();
        d.put("agente", c.apellidos() + ", " + c.nombres());
        d.put("motivo", "Sin conexión por más de " + dias + " días");
        bitacora.delSistema("APP_CELULAR_VENCIDO", d);
      }
      return new Resultado(Estado.REVOCADO, null);
    }
    if (c.ultimoContacto().plus(ANOTAR_CONTACTO_CADA).isBefore(ahora)) {
      repo.anotarContacto(c.id());
    }
    return new Resultado(
        Estado.VIGENTE, new AgenteActual(c.agenteId(), c.id(), c.nombres(), c.apellidos()));
  }

  /** El agente quita su cuenta de este celular. Para volver a entrar necesitará un código nuevo. */
  @Transactional
  public void salir(AgenteActual quien) {
    if (repo.revocar(quien.celularId(), "SALIDA") == 1) {
      bitacora.delSistema("APP_SALIDA", Map.of("agente", quien.nombre()));
    }
  }
}
