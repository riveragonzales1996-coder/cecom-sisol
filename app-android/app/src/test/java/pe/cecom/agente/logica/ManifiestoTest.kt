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

    private fun archivo(relativo: String): File {
        val rutas = listOf("src/main/$relativo", "app/src/main/$relativo", "app-android/app/src/main/$relativo")
        return rutas.map { File(it) }.firstOrNull { it.isFile }
            ?: throw AssertionError("No se encontró $relativo desde ${File(".").absolutePath}")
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
        // La alarma la toca la propia app, con su vibración (D203).
        permiso("FOREGROUND_SERVICE_SYSTEM_EXEMPTED")
        permiso("VIBRATE")
    }

    @Test
    fun lasFotosSoloLasVeLaCamara() {
        // F2.4: la cámara del sistema deja la foto en una carpeta de la app. El proveedor no se abre a
        // otras apps y solo comparte la carpeta de captura (res/xml/rutas_fotos.xml).
        val proveedor = Regex("""<provider\s+android:name="androidx\.core\.content\.FileProvider"[^>]*>""").find(manifiesto)?.value
        assertTrue("El proveedor de fotos debe estar declarado", proveedor != null)
        assertTrue(proveedor!!.contains("android:exported=\"false\""))
        assertTrue(proveedor.contains("android:grantUriPermissions=\"true\""))
        val rutas = String(archivo("res/xml/rutas_fotos.xml").readBytes())
        assertTrue("Solo la carpeta de captura", rutas.contains("path=\"ocurrencias/captura/\""))
        assertTrue("Nada de la raíz de la app", !rutas.contains("path=\".\"") && !rutas.contains("path=\"/\""))
    }

    @Test
    fun laAlarmaSuenaComoDespertador() {
        // Algunos celulares no tocan el sonido de las notificaciones en vibrador (hallazgo 114): la
        // alarma la toca un servicio de la app, declarado con su tipo, y con su propio sonido.
        val servicio = Regex("""<service\s+android:name="\.celular\.ServicioAlarma"[^>]*>""").find(manifiesto)?.value
        assertTrue("La alarma debe estar declarada", servicio != null)
        // D286: el tipo de alarma y, si falta el permiso de alarmas exactas, el servicio corto.
        assertTrue(servicio!!.contains("android:foregroundServiceType=\"systemExempted|shortService\""))
        assertTrue("Solo la inicia la propia app", servicio.contains("android:exported=\"false\""))
        val sonido = archivo("res/raw/alarma_cecom.wav").readBytes()
        assertTrue("El sonido debe ser un WAV", String(sonido, 0, 4) == "RIFF" && String(sonido, 8, 4) == "WAVE")
        assertTrue("El sonido debe durar al menos medio segundo", sonido.size > 44_100)
    }

    @Test
    fun elAvisoDeLaEmergenciaNoEsperaInternet() {
        // Sin señal, el agente no se enteraba de que su emergencia NO salió: el aviso dependía de un
        // trabajo que espera internet (hallazgo 194). Ahora lo despierta una alarma del celular, que
        // se pone al guardar la emergencia, al encender el celular y al volver a la app.
        val receptor = Regex("""<receiver\s+android:name="\.celular\.ReceptorEmergencia"[^>]*>""").find(manifiesto)?.value
        assertTrue("El aviso de la emergencia debe estar declarado", receptor != null)
        assertTrue("Solo lo despierta la propia app", receptor!!.contains("android:exported=\"false\""))
        for (ruta in listOf("celular/EnvioDeEmergencia.kt", "celular/Vigia.kt", "EstadoApp.kt")) {
            val codigo = archivo("java/pe/cecom/agente/$ruta").readText()
            assertTrue("$ruta debe vigilar la emergencia", codigo.contains("VigiaEmergencia.revisar("))
        }
    }

    @Test
    fun loQueExigeGooglePlay() {
        // D286: la marca de las apps con las que una empresa sigue a su personal.
        val marca = Regex("""<meta-data\s+android:name="isMonitoringTool"\s+android:value="enterprise_management"\s*/>""")
        assertTrue("Falta la marca de app de seguimiento", marca.containsMatchIn(manifiesto))
        // Google Play no deja pedir la excepción de batería con un cuadro, y reserva la «reproducción
        // de medios» a las apps de música y video.
        for (prohibido in listOf("REQUEST_IGNORE_BATTERY_OPTIMIZATIONS", "FOREGROUND_SERVICE_MEDIA_PLAYBACK")) {
            assertTrue("No debe pedir $prohibido", !manifiesto.contains("android.permission.$prohibido\""))
        }
        val revision = archivo("java/pe/cecom/agente/celular/Revision.kt").readText()
        assertTrue("La revisión no debe pedirla", !revision.contains("ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS"))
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

    @Test
    fun tocarUnAvisoNoReiniciaLaPantalla() {
        // Hallazgos 229 y 249: los avisos abren la app con NEW_TASK y CLEAR_TOP. Sin «singleTop»,
        // Android cierra la pantalla abierta y crea otra: se perdía lo que el agente escribía, se
        // cortaba «Reportar mi llegada» a medias y, sin señal, la app quedaba en «Sin conexión»
        // justo cuando el agente tocaba la alarma de la ronda para enviar su reporte.
        val pantalla = Regex("""<activity\s+android:name="\.MainActivity"[^>]*>""").find(manifiesto)?.value
        assertTrue("La pantalla de la app debe estar declarada", pantalla != null)
        assertTrue("MainActivity debe ser singleTop", pantalla!!.contains("android:launchMode=\"singleTop\""))
        // De refuerzo, todo lo que arma el «abrir la app» de un aviso pide lo mismo (SINGLE_TOP).
        val carpeta = archivo("java/pe/cecom/agente/celular/Avisos.kt").parentFile!!
        var sitios = 0
        for (fuente in carpeta.listFiles().orEmpty().filter { it.name.endsWith(".kt") }) {
            val codigo = fuente.readText()
            var desde = codigo.indexOf("MainActivity::class.java")
            while (desde >= 0) {
                sitios++
                val banderas = codigo.substring(desde, minOf(codigo.length, desde + 300))
                assertTrue("${fuente.name} debe abrir la app con SINGLE_TOP", banderas.contains("Intent.FLAG_ACTIVITY_SINGLE_TOP"))
                desde = codigo.indexOf("MainActivity::class.java", desde + 1)
            }
        }
        assertTrue("Los avisos y la alarma abren la app", sitios >= 2)
    }

    @Test
    fun elEnvioDelTurnoSeEnteraSiQuitanLaAppDeLasRecientes() {
        // Hallazgo 220: con stopWithTask, Android cerraría el servicio sin avisarle (onTaskRemoved) y
        // el vigía no podría adelantarse a 1 minuto.
        val turno = Regex("""<service\s+android:name="\.celular\.ServicioTurno"[^>]*>""").find(manifiesto)?.value
        assertTrue("El envío del turno debe estar declarado", turno != null)
        assertTrue(!turno!!.contains("stopWithTask=\"true\""))
        val servicio = String(archivo("java/pe/cecom/agente/celular/ServicioTurno.kt").readBytes())
        assertTrue("El servicio debe atender onTaskRemoved", servicio.contains("override fun onTaskRemoved("))
        assertTrue(servicio.contains("Vigia.programar(this, Vigia.TRAS_CERRAR_MS)"))
    }
}
