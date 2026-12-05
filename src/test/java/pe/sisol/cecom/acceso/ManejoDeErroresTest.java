package pe.sisol.cecom.acceso;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.SQLException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;

/** Los mensajes de la base llegan a la persona sin detalles internos. */
class ManejoDeErroresTest {

  @Test
  @DisplayName("Un candado de la base se muestra solo con su explicación")
  void candado() {
    var e =
        new DataIntegrityViolationException(
            "x",
            new SQLException(
                "ERROR: ORIGEN_SIN_AGENTES: la sede de origen se quedaría sin ningún agente\n"
                    + "  Where: PL/pgSQL function solicitud_reglas() line 80 at RAISE"));
    assertEquals(
        "La sede de origen se quedaría sin ningún agente.",
        ManejoDeErrores.mensajeDeLaBase(e));
  }

  @Test
  @DisplayName("Cualquier otro error de la base no revela nombres de tablas ni funciones")
  void generico() {
    var e =
        new DataIntegrityViolationException(
            "x",
            new SQLException(
                "ERROR: null value in column \"agente_id\" of relation \"relevo\" violates"));
    String m = ManejoDeErrores.mensajeDeLaBase(e);
    assertFalse(m.contains("relevo"));
    assertFalse(m.contains("agente_id"));
    assertTrue(m.startsWith("La operación no se guardó"));
  }

  @Test
  @DisplayName("Un duplicado pide actualizar la pantalla")
  void duplicado() {
    assertTrue(
        ManejoDeErrores.mensajeDeLaBase(new DuplicateKeyException("dup"))
            .contains("actualiza la pantalla"));
  }
}
