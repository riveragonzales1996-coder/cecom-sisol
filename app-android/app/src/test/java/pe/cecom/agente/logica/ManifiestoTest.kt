package pe.cecom.agente.logica

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * El manifiesto declara lo que Android exige para lo que usa la app. Sin el permiso de estado de la
 * red, desde Android 14 la app se cerraba al abrirse, al programar el refresco de cada hora (falla
 * de la app 0.3.0, hallazgo 112). Se lee el archivo tal cual: corre aquí y en GitHub.
 */
class ManifiestoTest {

    private val manifiesto: String by lazy {
        val rutas = listOf(
            "src/main/AndroidManifest.xml",
            "app/src/main/AndroidManifest.xml",
            "app-android/app/src/main/AndroidManifest.xml",
        )
        val archivo = rutas.map { File(it) }.firstOrNull { it.isFile }
            ?: throw AssertionError("No se encontró AndroidManifest.xml desde ${File(".").absolutePath}")
        archivo.readText()
    }

    private fun permiso(nombre: String) =
        assertTrue("Falta el permiso $nombre", manifiesto.contains("android:name=\"android.permission.$nombre\""))

    @Test
    fun losPermisosQueExigeAndroid() {
        // El refresco de cada hora espera internet (JobScheduler con red, Android 14+).
        permiso("ACCESS_NETWORK_STATE")
        // ...y sigue después de reiniciar el celular.
        permiso("RECEIVE_BOOT_COMPLETED")
        // Alarmas a su hora, notificaciones y envío en primer plano durante el turno.
        permiso("SCHEDULE_EXACT_ALARM")
        permiso("POST_NOTIFICATIONS")
        permiso("FOREGROUND_SERVICE_LOCATION")
    }

    @Test
    fun loQueNoDebePedirNunca() {
        // Nunca ubicación «todo el tiempo», cámara, contactos ni pantalla completa (diseño F2 §1).
        for (prohibido in listOf("ACCESS_BACKGROUND_LOCATION", "CAMERA", "READ_CONTACTS", "USE_FULL_SCREEN_INTENT")) {
            assertTrue("No debe pedir $prohibido", !manifiesto.contains("android.permission.$prohibido\""))
        }
    }

    @Test
    fun soloAndroidDespiertaLoInterno() {
        val trabajo = Regex("""<service\s+android:name="\.celular\.TrabajoRefresco"[^>]*>""").find(manifiesto)?.value
        assertTrue("El refresco debe estar declarado", trabajo != null)
        assertTrue("El refresco solo lo inicia Android", trabajo!!.contains("android.permission.BIND_JOB_SERVICE"))
        assertTrue(trabajo.contains("android:exported=\"false\""))
        val alarmas = Regex("""<receiver\s+android:name="\.celular\.ReceptorAlarmas"[^>]*>""").find(manifiesto)?.value
        assertTrue("Las alarmas solo las despierta la propia app", alarmas != null && alarmas.contains("android:exported=\"false\""))
    }
}
