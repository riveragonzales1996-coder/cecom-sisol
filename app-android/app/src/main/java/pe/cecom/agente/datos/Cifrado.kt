package pe.cecom.agente.datos

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Cifra el secreto del celular con una llave del Android Keystore. La llave se crea dentro del
 * equipo y no se puede sacar de él: una copia de los datos de la app no sirve en otro celular.
 */
object Cifrado {

    private const val ALMACEN = "AndroidKeyStore"
    private const val ALIAS = "cecom_agente_secreto"
    private const val TRANSFORMACION = "AES/GCM/NoPadding"
    private const val LARGO_IV = 12
    private const val LARGO_ETIQUETA_BITS = 128

    private fun almacen(): KeyStore = KeyStore.getInstance(ALMACEN).apply { load(null) }

    private fun llave(): SecretKey {
        val existente = almacen().getKey(ALIAS, null)
        if (existente is SecretKey) return existente
        val generador = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ALMACEN)
        generador.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generador.generateKey()
    }

    /**
     * El texto cifrado, con su vector inicial delante, en Base64.
     *
     * Puede fallar con [GeneralSecurityException], [IOException] o [ProviderException].
     */
    fun cifrar(texto: String): String {
        val cifrador = Cipher.getInstance(TRANSFORMACION)
        cifrador.init(Cipher.ENCRYPT_MODE, llave())
        val datos = cifrador.doFinal(texto.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cifrador.iv + datos, Base64.NO_WRAP)
    }

    /** El texto original; null si no se puede descifrar (por ejemplo, si la llave ya no existe). */
    fun descifrar(guardado: String): String? = try {
        val todo = Base64.decode(guardado, Base64.NO_WRAP)
        if (todo.size <= LARGO_IV) {
            null
        } else {
            val cifrador = Cipher.getInstance(TRANSFORMACION)
            cifrador.init(
                Cipher.DECRYPT_MODE,
                llave(),
                GCMParameterSpec(LARGO_ETIQUETA_BITS, todo.copyOfRange(0, LARGO_IV)),
            )
            String(cifrador.doFinal(todo.copyOfRange(LARGO_IV, todo.size)), Charsets.UTF_8)
        }
    } catch (e: GeneralSecurityException) {
        null
    } catch (e: IllegalArgumentException) {
        null // el texto guardado no es Base64
    } catch (e: IOException) {
        null
    } catch (e: ProviderException) {
        null // falla del Keystore en algunos equipos: se pide activar de nuevo
    }

    /** Borra la llave: lo que se cifró con ella ya no se puede leer. */
    fun borrarLlave() {
        try {
            almacen().deleteEntry(ALIAS)
        } catch (e: GeneralSecurityException) {
            // Si no se puede borrar, el secreto cifrado ya se quitó de las preferencias.
        } catch (e: IOException) {
            // Igual que arriba.
        }
    }
}
