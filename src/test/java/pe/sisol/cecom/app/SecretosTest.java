package pe.sisol.cecom.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SecretosTest {

  private final SecureRandom azar = new SecureRandom();

  @Test
  @DisplayName("El código de activación: 8 caracteres sin letras que se confunden, y no se repite")
  void codigo() {
    Set<String> vistos = new HashSet<>();
    for (int i = 0; i < 500; i++) {
      String c = Secretos.codigo(azar);
      assertThat(c).matches("^[A-HJKMNP-Z2-9]{8}$").doesNotContain("0", "1", "I", "L", "O");
      assertThat(Secretos.codigoEscrito(c)).isEqualTo(c);
      vistos.add(c);
    }
    assertThat(vistos).hasSize(500);
    assertThat(Secretos.conGuion("K7PM4XQ9")).isEqualTo("K7PM-4XQ9");
  }

  @Test
  @DisplayName("Lo que escribe el agente: se aceptan minúsculas, espacios y guion; lo demás no")
  void loEscrito() {
    assertThat(Secretos.codigoEscrito(" k7pm-4xq9 ")).isEqualTo("K7PM4XQ9");
    assertThat(Secretos.codigoEscrito("k7pm 4xq9")).isEqualTo("K7PM4XQ9");
    assertThat(Secretos.codigoEscrito("K7PM4XQ")).isNull();
    assertThat(Secretos.codigoEscrito("K7PM4XQ90")).isNull();
    assertThat(Secretos.codigoEscrito("K7PM4XQO")).isNull(); // la letra O no existe en un código
    assertThat(Secretos.codigoEscrito("K7PM4XQ1")).isNull();
    assertThat(Secretos.codigoEscrito("K7PM';--")).isNull();
    assertThat(Secretos.codigoEscrito(null)).isNull();
    assertThat(Secretos.codigoEscrito("A".repeat(41))).isNull();
    assertThat(Secretos.dniEscrito(" 40000001 ")).isEqualTo("40000001");
    assertThat(Secretos.dniEscrito("4000000")).isNull();
    assertThat(Secretos.dniEscrito("4000000a")).isNull();
    // D252: el carnet de extranjería tiene de 9 a 12 números.
    assertThat(Secretos.dniEscrito("400000011")).isEqualTo("400000011");
    assertThat(Secretos.dniEscrito("001234567890")).isEqualTo("001234567890");
    assertThat(Secretos.dniEscrito("0012345678901")).isNull();
    assertThat(Secretos.dniEscrito("00123456A")).isNull();
    assertThat(Secretos.dniEscrito(null)).isNull();
  }

  @Test
  @DisplayName("El secreto del celular: 43 caracteres al azar; la huella es SHA-256 (32 bytes)")
  void secreto() {
    String a = Secretos.secreto(azar);
    String b = Secretos.secreto(azar);
    assertThat(a).hasSize(43).matches("^[A-Za-z0-9_-]{43}$").isNotEqualTo(b);
    assertThat(Secretos.pareceSecreto(a)).isTrue();
    assertThat(Secretos.pareceSecreto(a + "x")).isFalse();
    assertThat(Secretos.pareceSecreto(a.substring(1))).isFalse();
    assertThat(Secretos.pareceSecreto(a.substring(1) + "=")).isFalse();
    assertThat(Secretos.pareceSecreto(null)).isFalse();
    assertThat(Secretos.huella(a)).hasSize(32).isEqualTo(Secretos.huella(a));
    assertThat(Secretos.huella(a)).isNotEqualTo(Secretos.huella(b));
  }

  @Test
  @DisplayName("Tope por celular: pasado el máximo del minuto se frena; al minuto siguiente vuelve")
  void limiteDeFrecuencia() {
    LimiteDeFrecuencia limite = new LimiteDeFrecuencia(3);
    Instant t = Instant.parse("2026-12-08T12:00:10Z");
    assertThat(limite.permitir(1, t)).isTrue();
    assertThat(limite.permitir(1, t.plusSeconds(5))).isTrue();
    assertThat(limite.permitir(1, t.plusSeconds(10))).isTrue();
    assertThat(limite.permitir(1, t.plusSeconds(15))).isFalse();
    assertThat(limite.permitir(2, t.plusSeconds(15))).as("otro celular no se ve afectado").isTrue();
    assertThat(limite.permitir(1, t.plusSeconds(60))).as("minuto nuevo").isTrue();
  }
}
