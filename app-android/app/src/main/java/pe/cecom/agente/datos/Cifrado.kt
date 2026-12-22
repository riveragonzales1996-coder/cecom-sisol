package pe.cecom.agente.datos

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Lo que pasó al descifrar el secreto guardado (hallazgo 254). Antes había una sola respuesta para
 * todo lo que salía mal, y una falla de un instante del almacén de llaves se tomaba por «registro
 * perdido».
 */
sealed interface Descifrado {
    data class Texto(val texto: String) : Descifrado

    /** Perdido para siempre: la llave ya no existe, o lo guardado no es válido o no corresponde a la llave. */
    data object Perdido : Descifrado

    /** No se pudo ahora (el almacén de llaves no respondió bien): se puede volver a intentar. */
    data object NoSePudoAhora : Descifrado
}

/** Lo que [Almacen] necesita del cifrado. Separado para probarlo sin el almacén de llaves de Android. */
interface CifradoDelSecreto {
    fun cifrar(texto: String): String

    fun descifrar(guardado: String): Descifrado

    fun borrarLlave()
}

/**
 * Cifra el secreto del celular con una llave del Android Keystore. La llave se crea dentro del
 * equipo y no se puede sacar de él: una copia de los datos de la app no sirve en otro celular.
 */
object Cifrado : CifradoDelSecreto {

    private const val ALMACEN = "AndroidKeyStore"
    private const val ALIAS = "cecom_agente_secreto"
    private const val TRANSFORMACION = "AES/GCM/NoPadding"
    private const val LARGO_IV = 12
    private const val LARGO_ETIQUETA_BITS = 128
    private const val ANDROID_12 = 31

    private fun almacen(): KeyStore = KeyStore.getInstance(ALMACEN).apply { load(null) }

    /** La llave que ya existe; null si Android dice que no hay ninguna con ese nombre. */
    private fun llaveExistente(): SecretKey? = almacen().getKey(ALIAS, null) as? SecretKey

    /** La llave para cifrar: la que existe o, si no hay, una nueva (solo al guardar un registro). */
    private fun llave(): SecretKey {
        llaveExistente()?.let { return it }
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
    override fun cifrar(texto: String): String {
        val cifrador = Cipher.getInstance(TRANSFORMACION)
        cifrador.init(Cipher.ENCRYPT_MODE, llave())
        val datos = cifrador.doFinal(texto.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cifrador.iv + datos, Base64.NO_WRAP)
    }

    /**
     * El texto original, o por qué no se pudo leer (hallazgo 254).
     *
     * Usa SOLO la llave que ya existe. Antes, si Android no la mostraba un instante, aquí se creaba
     * una llave nueva en su lugar y el secreto quedaba ilegible para siempre.
     */
    override fun descifrar(guardado: String): Descifrado {
        val todo = try {
            Base64.decode(guardado, Base64.NO_WRAP)
        } catch (e: IllegalArgumentException) {
            return Descifrado.Perdido // el texto guardado no es Base64
        }
        if (todo.size <= LARGO_IV) return Descifrado.Perdido
        return try {
            val llave = llaveExistente() ?: return sinLlave(Build.VERSION.SDK_INT)
            val cifrador = Cipher.getInstance(TRANSFORMACION)
            cifrador.init(
                Cipher.DECRYPT_MODE,
                llave,
                GCMParameterSpec(LARGO_ETIQUETA_BITS, todo.copyOfRange(0, LARGO_IV)),
            )
            Descifrado.Texto(String(cifrador.doFinal(todo.copyOfRange(LARGO_IV, todo.size)), Charsets.UTF_8))
        } catch (e: GeneralSecurityException) {
            clasificar(e)
        } catch (e: IOException) {
            Descifrado.NoSePudoAhora
        } catch (e: RuntimeException) {
            // ProviderException y otras fallas del almacén de llaves en algunos equipos: se
            // reintenta; ya no se da el registro por perdido ni se cierra la app por esto.
            Descifrado.NoSePudoAhora
        }
    }

    /**
     * Qué significa un error de seguridad al descifrar. Solo son definitivos el que dice que lo
     * guardado no corresponde a la llave ([AEADBadTagException]) y el que dice que la llave quedó
     * anulada para siempre; todo lo demás (el almacén de llaves ocupado, una llave que no se pudo
     * cargar en este momento) puede ser pasajero y se reintenta. Separado para probarlo sin un celular.
     */
    fun clasificar(e: GeneralSecurityException): Descifrado =
        if (e is AEADBadTagException || e is KeyPermanentlyInvalidatedException) Descifrado.Perdido else Descifrado.NoSePudoAhora

    /**
     * Android respondió que no hay ninguna llave con ese nombre. Desde Android 12 eso es seguro: la
     * llave ya no existe (cualquier otra falla llega como error). En los Android anteriores la misma
     * respuesta sale también cuando el almacén de llaves no contesta: ahí no se da por perdido a la
     * primera, se reintenta (y si pasa en varias aperturas seguidas, se pide activar de nuevo).
     *
     * @param android la versión de Android del celular (su número de API)
     */
    fun sinLlave(android: Int): Descifrado =
        if (android >= ANDROID_12) Descifrado.Perdido else Descifrado.NoSePudoAhora

    /** Borra la llave: lo que se cifró con ella ya no se puede leer. */
    override fun borrarLlave() {
        try {
            almacen().deleteEntry(ALIAS)
        } catch (e: GeneralSecurityException) {
            // Si no se puede borrar, el secreto cifrado ya se quitó de las preferencias.
        } catch (e: IOException) {
            // Igual que arriba.
        } catch (e: RuntimeException) {
            // Igual que arriba: una falla del almacén de llaves al borrar no debe cerrar la app.
        }
    }
}
