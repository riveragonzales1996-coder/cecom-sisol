package pe.cecom.agente.celular

import android.content.ContextWrapper
import android.content.SharedPreferences
import java.io.File
import java.time.Instant
import java.util.Collections
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pe.cecom.agente.datos.Almacen
import pe.cecom.agente.datos.EmergenciaPendiente
import pe.cecom.agente.datos.Pendientes
import pe.cecom.agente.logica.EmergenciaReglas
import pe.cecom.agente.logica.Horas

/**
 * Hallazgo 194: una emergencia que no pudo salir se da por vencida SIN internet, para avisarle al
 * agente que NO salió. Antes, eso solo se notaba cuando volvía la señal. Aquí no hay red ni servidor:
 * solo lo que la app tiene guardado en el celular.
 */
class EmergenciaVencidaTest {

    private val celular = CelularDePrueba()

    private fun emergencia(uuid: String, haceMinutos: Long) = EmergenciaPendiente(
        uuid = uuid,
        texto = "PRUEBA",
        creadaMs = System.currentTimeMillis() - haceMinutos * 60_000L,
        conUbicacion = false,
        ubicacion = null,
    )

    @Test
    fun venceSinInternetYSeAvisaUnaSolaVez() {
        Almacen(celular).emergenciaPendiente = Pendientes.emergenciaAJson(emergencia("uno", haceMinutos = 31))
        assertTrue("Venció: hay que avisar que NO salió", EnvioDeEmergencia.quitarSiVencio(celular))
        assertNull("Ya no se envía tarde, como si fuera nueva", EnvioDeEmergencia.pendiente(celular))
        assertFalse("Nunca cuenta como recibida", EnvioDeEmergencia.entregada(celular, "uno"))
        assertFalse("El aviso sale una sola vez", EnvioDeEmergencia.quitarSiVencio(celular))
        assertNull("No queda ninguna alarma por poner", EnvioDeEmergencia.avisarEnMs(celular))
    }

    @Test
    fun mientrasSeIntentaNoSeAvisa() {
        EnvioDeEmergencia.guardar(celular, emergencia("uno", haceMinutos = 10))
        assertFalse("Todavía se está intentando", EnvioDeEmergencia.quitarSiVencio(celular))
        assertEquals("uno", EnvioDeEmergencia.pendiente(celular)?.uuid)
        seAvisaEn(minutos = 20)
    }

    @Test
    fun laSegundaPulsacionLlevaLoDeLaPrimeraYTieneSusTreintaMinutos() {
        // Hallazgo 193: la primera no se pierde. Hallazgo 201: sale con el número de la segunda.
        val primera = emergencia("uno", haceMinutos = 25)
        EnvioDeEmergencia.guardar(celular, primera)
        EnvioDeEmergencia.guardar(celular, emergencia("dos", haceMinutos = 0).copy(texto = "Entraron dos"))
        val guardada = EnvioDeEmergencia.pendiente(celular)
        assertEquals("dos", guardada?.uuid)
        val hora = Horas.hora(Instant.ofEpochMilli(primera.creadaMs))
        assertEquals("Entraron dos · Pulsó también a las $hora · PRUEBA", guardada?.texto)
        seAvisaEn(minutos = 30)
    }

    @Test
    fun sinEmergenciaNoHayNadaQueAvisar() {
        assertFalse(EnvioDeEmergencia.quitarSiVencio(celular))
        assertNull(EnvioDeEmergencia.avisarEnMs(celular))
    }

    /** La alarma suena a esos minutos más el margen (se aceptan 10 segundos de lo que tarde la prueba). */
    private fun seAvisaEn(minutos: Long) {
        val espera = EnvioDeEmergencia.avisarEnMs(celular)
        assertNotNull("Debe quedar una alarma por poner", espera)
        val exacto = minutos * 60_000L + EmergenciaReglas.MARGEN_AVISO_MS
        assertTrue("Esperado $exacto, fue $espera", espera!! in (exacto - 10_000L)..exacto)
    }
}

/**
 * Un celular de mentira: solo la memoria de la app. Sin red ni servicios de Android.
 *
 * @param carpeta la carpeta privada de la app, para las pruebas que guardan fotos; null si no hace falta
 */
internal class CelularDePrueba(private val carpeta: File? = null) : ContextWrapper(null) {

    private val memoria = MemoriaDePrueba()

    override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = memoria

    override fun getFilesDir(): File? = carpeta
}

/** Lo que la app guarda, en memoria. */
private class MemoriaDePrueba : SharedPreferences, SharedPreferences.Editor {

    private val datos: MutableMap<String?, Any?> = Collections.synchronizedMap(mutableMapOf())

    private fun poner(clave: String?, valor: Any?): SharedPreferences.Editor {
        if (valor == null) datos.remove(clave) else datos[clave] = valor
        return this
    }

    override fun getAll(): MutableMap<String, *> = datos.mapKeys { it.key.orEmpty() }.toMutableMap()
    override fun contains(key: String?): Boolean = datos.containsKey(key)
    override fun getString(key: String?, defValue: String?): String? = datos[key] as? String ?: defValue
    override fun getInt(key: String?, defValue: Int): Int = datos[key] as? Int ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = datos[key] as? Long ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float = datos[key] as? Float ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = datos[key] as? Boolean ?: defValue
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit

    override fun edit(): SharedPreferences.Editor = this
    override fun putString(key: String?, value: String?): SharedPreferences.Editor = poner(key, value)
    override fun putInt(key: String?, value: Int): SharedPreferences.Editor = poner(key, value)
    override fun putLong(key: String?, value: Long): SharedPreferences.Editor = poner(key, value)
    override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = poner(key, value)
    override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = poner(key, value)
    override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = poner(key, values)
    override fun remove(key: String?): SharedPreferences.Editor = poner(key, null)
    override fun clear(): SharedPreferences.Editor {
        datos.clear()
        return this
    }
    override fun commit(): Boolean = true
    override fun apply() = Unit
}
