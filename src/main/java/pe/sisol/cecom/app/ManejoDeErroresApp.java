package pe.sisol.cecom.app;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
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
}
