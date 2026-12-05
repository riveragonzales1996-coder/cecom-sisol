package pe.sisol.cecom.acceso;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Convierte las reglas incumplidas en una respuesta clara, sin detalles internos del servidor. */
@RestControllerAdvice
public class ManejoDeErrores {

  /**
   * Candados de la base (V5, V6, V7): sus mensajes empiezan con un código en mayúsculas y siguen
   * con una explicación escrita para la persona. Solo esa explicación sale del servidor.
   */
  private static final Pattern CANDADO =
      Pattern.compile("ERROR:\\s+([A-Z][A-Z_]{3,40}):\\s+([^\\n]{1,300})");

  @ExceptionHandler(ErrorDeNegocio.class)
  ResponseEntity<Map<String, String>> regla(ErrorDeNegocio e) {
    return ResponseEntity.status(e.estadoHttp()).body(Map.of("mensaje", e.getMessage()));
  }

  @ExceptionHandler(DataAccessException.class)
  ResponseEntity<Map<String, String>> base(DataAccessException e) {
    return ResponseEntity.status(409).body(Map.of("mensaje", mensajeDeLaBase(e)));
  }

  static String mensajeDeLaBase(DataAccessException e) {
    if (e instanceof DuplicateKeyException) {
      return "Ya existe un registro igual. Puede que otra persona lo haya hecho al mismo tiempo:"
          + " actualiza la pantalla.";
    }
    Throwable causa = e.getMostSpecificCause();
    String texto = causa == null ? null : causa.getMessage();
    if (texto != null) {
      Matcher m = CANDADO.matcher(texto);
      if (m.find()) {
        String explicacion = m.group(2).strip();
        return Character.toUpperCase(explicacion.charAt(0)) + explicacion.substring(1) + ".";
      }
    }
    return "La operación no se guardó porque rompe una regla del sistema. Actualiza la pantalla e"
        + " inténtalo de nuevo.";
  }
}
