package pe.sisol.cecom.app;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import pe.sisol.cecom.acceso.ErrorDeNegocio;

/**
 * Errores de las rutas del celular: siempre con un código fijo además del mensaje, para que la app
 * decida qué mostrar sin leer el texto.
 */
@RestControllerAdvice(assignableTypes = AppController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ManejoDeErroresApp {

  @ExceptionHandler(ErrorDeNegocio.class)
  ResponseEntity<Map<String, String>> regla(ErrorDeNegocio e) {
    Map<String, String> cuerpo = new LinkedHashMap<>();
    cuerpo.put("codigo", e instanceof ErrorDeApp a ? a.codigo() : "REGLA");
    cuerpo.put("mensaje", e.getMessage());
    return ResponseEntity.status(e.estadoHttp()).body(cuerpo);
  }

  /**
   * Hallazgo 180: un corte pasajero de la base (se reinició, se cortó la conexión, una consulta
   * tardó demasiado o dos operaciones se trabaron) no es una regla incumplida: se responde «ocupado»
   * (503) y el celular lo vuelve a intentar. Antes salía 409 («rompe una regla»), y la app daba la
   * emergencia por rechazada y la borraba sin reintentar.
   */
  @ExceptionHandler({
    TransientDataAccessException.class,
    RecoverableDataAccessException.class,
    DataAccessResourceFailureException.class
  })
  ResponseEntity<Map<String, String>> basePasajera(DataAccessException e) {
    Map<String, String> cuerpo = new LinkedHashMap<>();
    cuerpo.put("codigo", "SERVIDOR_OCUPADO");
    cuerpo.put("mensaje", "El servidor está ocupado en este momento. Se intentará de nuevo.");
    return ResponseEntity.status(503).body(cuerpo);
  }
}
