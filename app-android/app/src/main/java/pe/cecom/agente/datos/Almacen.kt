package pe.cecom.agente.datos

import android.content.Context
import android.content.SharedPreferences
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.ProviderException

/**
 * Lo poco que la app guarda en el celular: la dirección del servidor, el secreto del celular
 * (cifrado, ver [Cifrado]) y el nombre del agente. Nada de esto se copia a la nube.
 */
class Almacen(contexto: Context) {

    private val preferencias: SharedPreferences =
        contexto.getSharedPreferences("cecom_agente", Context.MODE_PRIVATE)

    /** Dirección del servidor (solo la versión de pruebas la deja cambiar). */
    var servidor: String?
        get() = preferencias.getString(SERVIDOR, null)
        set(valor) {
            preferencias.edit().putString(SERVIDOR, valor).apply()
        }

    /** Si el agente ya pasó por la revisión del celular después de activar. */
    var revisionVista: Boolean
        get() = preferencias.getBoolean(REVISION_VISTA, false)
        set(valor) {
            preferencias.edit().putBoolean(REVISION_VISTA, valor).apply()
        }

    val nombres: String get() = preferencias.getString(NOMBRES, null) ?: ""

    fun tieneSesion(): Boolean = preferencias.contains(SECRETO)

    /** El secreto del celular; null si no hay o si ya no se puede leer. */
    fun secreto(): String? = preferencias.getString(SECRETO, null)?.let { Cifrado.descifrar(it) }

    /** Guarda el registro de este celular. false si no se pudo guardar de forma segura. */
    fun guardarSesion(secreto: String, nombres: String, apellidos: String): Boolean {
        val cifrado = try {
            Cifrado.cifrar(secreto)
        } catch (e: GeneralSecurityException) {
            return false
        } catch (e: IOException) {
            return false
        } catch (e: ProviderException) {
            return false
        }
        return preferencias.edit()
            .putString(SECRETO, cifrado)
            .putString(NOMBRES, nombres)
            .putString(APELLIDOS, apellidos)
            .putBoolean(REVISION_VISTA, false)
            .commit()
    }

    /** Quita el registro del celular: el secreto y la llave que lo cifraba. */
    fun borrarSesion(): Boolean {
        val hecho = preferencias.edit().remove(SECRETO).remove(NOMBRES).remove(APELLIDOS).commit()
        Cifrado.borrarLlave()
        return hecho
    }

    /** Para saber si ya se pidió un permiso (si se negó dos veces, hay que ir a los ajustes). */
    fun yaSePidio(permiso: String): Boolean = preferencias.getBoolean(PEDIDO + permiso, false)

    fun anotarPedido(permiso: String) {
        preferencias.edit().putBoolean(PEDIDO + permiso, true).apply()
    }

    private companion object {
        const val SERVIDOR = "servidor"
        const val SECRETO = "secreto"
        const val NOMBRES = "nombres"
        const val APELLIDOS = "apellidos"
        const val REVISION_VISTA = "revision_vista"
        const val PEDIDO = "pedido_"
    }
}
