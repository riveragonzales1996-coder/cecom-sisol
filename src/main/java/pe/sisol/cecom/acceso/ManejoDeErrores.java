package pe.sisol.cecom.acceso;

import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Convierte las reglas incumplidas en una respuesta clara, sin detalles internos del servidor. */
@RestControllerAdvice
public class ManejoDeErrores {

  @ExceptionHandler(ErrorDeNegocio.class)
  ResponseEntity<Map<String, String>> regla(ErrorDeNegocio e) {
    return ResponseEntity.status(e.estadoHttp()).body(Map.of("mensaje", e.getMessage()));
  }
}
