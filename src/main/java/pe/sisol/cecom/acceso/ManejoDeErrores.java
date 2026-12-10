package pe.sisol.cecom.acceso;

import java.sql.SQLException;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Convierte las reglas incumplidas en una respuesta clara, sin detalles internos del servidor. */
@RestControllerAdvice
public class ManejoDeErrores {

  private static final Logger LOG = LoggerFactory.getLogger(ManejoDeErrores.class);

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
    String nota = notaParaElRegistro(e);
    if (nota != null) {
      LOG.warn("La base rechazó una operación que no es un candado previsto: {}", nota);
    }
    return ResponseEntity.status(409).body(Map.of("mensaje", mensajeDeLaBase(e)));
  }

  /**
   * Lo que se anota en el registro del servidor cuando la base rechaza algo que NO es uno de los
   * candados previstos, para poder diagnosticarlo. Nunca lleva datos de personas: el código del
   * error y, solo si es una regla de integridad (familia 23), la primera línea, que nombra la tabla
   * y la regla. La línea de detalle, que trae los valores de la fila, no se anota.
   *
   * @return la nota, o null si el rechazo es uno de los previstos
   */
  public static String notaParaElRegistro(DataAccessException e) {
    if (e instanceof DuplicateKeyException) {
      return null;
    }
    Throwable causa = e.getMostSpecificCause();
    String texto = causa == null || causa.getMessage() == null ? "" : causa.getMessage();
    if (CANDADO.matcher(texto).find()) {
      return null;
    }
    String estado = causa instanceof SQLException s ? s.getSQLState() : null;
    StringBuilder nota = new StringBuilder(e.getClass().getSimpleName());
    nota.append(", código ").append(estado == null ? "desconocido" : estado);
    if (estado != null && estado.startsWith("23")) {
      String linea = texto.lines().findFirst().orElse("").replaceAll("\\p{Cntrl}", " ").strip();
      nota.append(": ").append(linea.length() > 200 ? linea.substring(0, 200) : linea);
    }
    return nota.toString();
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
