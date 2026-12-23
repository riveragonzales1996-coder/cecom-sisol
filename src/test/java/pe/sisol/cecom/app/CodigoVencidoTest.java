package pe.sisol.cecom.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.dominio.Turnos;

/**
 * Hallazgo 296: en Programación → Personal, un código de activación vencido no se ve igual que
 * «todavía no tiene un código».
 */
class CodigoVencidoTest {

  /** 22/12/2026 a las 10:30 en Lima. */
  private static final Instant VENCE = Instant.parse("2026-12-22T15:30:00Z");

  private static final UsuarioActual ADMIN =
      new UsuarioActual(
          1, "admin", "Persona", "ADMIN", null, null, false, Set.of("PERSONAL_GESTIONAR"));

  /** En vez de ir a la base, devuelve un agente con ese código abierto y ese celular revocado. */
  static class RepoDePrueba extends AppRepositorio {
    private final Estado unico;

    RepoDePrueba(Instant codigoVence, Instant revocadoEn) {
      super(null, null);
      String motivo = revocadoEn == null ? null : "SALIDA";
      unico =
          new Estado(
              7,
              codigoVence,
              null,
              null,
              null,
              null,
              null,
              revocadoEn,
              motivo,
              null,
              null,
              null,
              null,
              null,
              null);
    }

    @Override
    public Optional<Aviso> avisoVigente(Instant ahora) {
      return Optional.empty();
    }

    @Override
    public List<Estado> estados(String versionAviso) {
      return List.of(unico);
    }
  }

  static class SinCifrar implements PasswordEncoder {
    @Override
    public String encode(CharSequence texto) {
      return "huella";
    }

    @Override
    public boolean matches(CharSequence texto, String huella) {
      return false;
    }
  }

  private static ServicioAppIngreso.EstadoApp estado(
      Instant codigoVence, Instant revocadoEn, Instant ahora) {
    return new ServicioAppIngreso(
            new RepoDePrueba(codigoVence, revocadoEn),
            new SinCifrar(),
            null,
            Clock.fixed(ahora, Turnos.LIMA))
        .estados(ADMIN)
        .getFirst();
  }

  @Test
  @DisplayName("El código está pendiente hasta su hora exacta; desde ahí, vencido y con su fecha")
  void venceALaHoraExacta() {
    ServicioAppIngreso.EstadoApp antes = estado(VENCE, null, VENCE.minusSeconds(1));
    assertThat(antes.estado()).isEqualTo("CODIGO");
    assertThat(antes.codigoVence()).isEqualTo("22/12 10:30");
    assertThat(antes.codigoVencido()).isNull();

    for (Instant ahora : List.of(VENCE, VENCE.plusSeconds(86_400))) {
      ServicioAppIngreso.EstadoApp e = estado(VENCE, null, ahora);
      assertThat(e.estado()).isEqualTo("CODIGO_VENCIDO");
      assertThat(e.codigoVencido()).isEqualTo("22/12 a las 10:30");
      assertThat(e.codigoVence()).as("ya no es un código pendiente").isNull();
    }
    assertThat(estado(null, null, VENCE).estado()).isEqualTo("SIN_ACTIVAR");
  }

  @Test
  @DisplayName(
      "Con un celular que dejó de estar registrado se muestra lo último que pasó: la salida o el"
          + " vencimiento del código")
  void seMuestraLoUltimoQuePaso() {
    Instant ahora = VENCE.plusSeconds(86_400);
    ServicioAppIngreso.EstadoApp salioDespues = estado(VENCE, VENCE.plusSeconds(3_600), ahora);
    assertThat(salioDespues.estado()).isEqualTo("BLOQUEADA");
    assertThat(salioDespues.codigoVencido()).isNull();
    assertThat(estado(VENCE, VENCE.minusSeconds(3_600), ahora).estado())
        .isEqualTo("CODIGO_VENCIDO");
  }

  /** El texto de una función de la consola: desde su nombre hasta la llave que la cierra. */
  private static String funcion(String js, String nombre) {
    int inicio = js.indexOf("function " + nombre + "(");
    assertThat(inicio).as("la función %s", nombre).isNotNegative();
    return js.substring(inicio, js.indexOf("\n  }\n", inicio));
  }

  @Test
  @DisplayName("La lista y el panel «App…» de Personal dicen «Código vencido» y que genere otro")
  void laConsolaLoDice() throws IOException {
    String js =
        Files.readString(
                Path.of("src/main/resources/static/js/programacion.js"), StandardCharsets.UTF_8)
            .replace("\r\n", "\n");
    assertThat(funcion(js, "textoEstadoApp"))
        .contains("e.estado === 'CODIGO_VENCIDO'")
        .contains("'Código vencido el ' + e.codigoVencido + ': genera otro.'");
    assertThat(funcion(js, "celdaApp"))
        .contains("e.estado === 'CODIGO_VENCIDO'")
        .contains("texto: 'Código vencido'")
        .contains("'Venció el ' + e.codigoVencido + ': genera otro.'");
  }
}
