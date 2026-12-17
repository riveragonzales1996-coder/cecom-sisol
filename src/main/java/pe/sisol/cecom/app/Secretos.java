package pe.sisol.cecom.app;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Lo que se genera al azar para la app: el código de activación (para escribirlo a mano) y el
 * secreto del celular (largo, nunca lo ve una persona). De ninguno se guarda más que su huella.
 */
public final class Secretos {

  /** Letras y números que no se confunden al dictarlos: sin 0, 1, I, L ni O. */
  static final String LETRAS_DEL_CODIGO = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";

  static final int LARGO_DEL_CODIGO = 8;

  /** 32 bytes al azar escritos en base64 para URL, sin relleno: siempre 43 caracteres. */
  static final int LARGO_DEL_SECRETO = 43;

  private static final Pattern FORMATO_CODIGO = Pattern.compile("^[A-HJKMNP-Z2-9]{8}$");
  private static final Pattern FORMATO_SECRETO = Pattern.compile("^[A-Za-z0-9_-]{43}$");
  // D252: DNI (8 números) o carnet de extranjería (9 a 12 números).
  private static final Pattern FORMATO_DNI = Pattern.compile("^[0-9]{8,12}$");

  private Secretos() {}

  /** Código nuevo, sin guion: ocho caracteres. */
  public static String codigo(SecureRandom azar) {
    StringBuilder sb = new StringBuilder(LARGO_DEL_CODIGO);
    for (int i = 0; i < LARGO_DEL_CODIGO; i++) {
      sb.append(LETRAS_DEL_CODIGO.charAt(azar.nextInt(LETRAS_DEL_CODIGO.length())));
    }
    return sb.toString();
  }

  /** Como se le muestra al administrador: «K7PM-4XQ9». */
  public static String conGuion(String codigo) {
    return codigo.substring(0, 4) + "-" + codigo.substring(4);
  }

  /**
   * El código tal como lo escribió el agente, sin espacios ni guiones y en mayúsculas.
   *
   * @return null si no tiene la forma de un código
   */
  public static String codigoEscrito(String texto) {
    if (texto == null || texto.length() > 40) {
      return null;
    }
    String limpio = texto.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
    return FORMATO_CODIGO.matcher(limpio).matches() ? limpio : null;
  }

  /**
   * El DNI o el carnet de extranjería tal como lo escribió el agente (D252).
   *
   * @return null si no son de 8 a 12 dígitos
   */
  public static String dniEscrito(String texto) {
    if (texto == null) {
      return null;
    }
    String limpio = texto.strip();
    return FORMATO_DNI.matcher(limpio).matches() ? limpio : null;
  }

  /** Secreto nuevo del celular. */
  public static String secreto(SecureRandom azar) {
    byte[] bytes = new byte[32];
    azar.nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  public static boolean pareceSecreto(String texto) {
    return texto != null
        && texto.length() == LARGO_DEL_SECRETO
        && FORMATO_SECRETO.matcher(texto).matches();
  }

  /** Huella SHA-256 del secreto: es lo único que guarda la base. */
  public static byte[] huella(String secreto) {
    try {
      return MessageDigest.getInstance("SHA-256")
          .digest(secreto.getBytes(StandardCharsets.US_ASCII));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("Este servidor no tiene SHA-256", e);
    }
  }
}
