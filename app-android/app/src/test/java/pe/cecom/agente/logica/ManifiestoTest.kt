package pe.cecom.agente.logica

import java.io.File
import org.junit.Assert.assertEquals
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
        permiso("FOREGROUND_SERVICE_MEDIA_PLAYBACK")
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
        assertTrue(servicio!!.contains("android:foregroundServiceType=\"mediaPlayback\""))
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
    fun loQueNoDebePedirNunca() {
        // D269: la ubicación «todo el tiempo» SÍ se declara, como permiso opcional, para que el envío
        // vuelva solo si el celular cierra la app en pleno turno. Sin declararla, Android no deja ni
        // pedirla, y desde Android 14 no deja arrancar el envío con la app cerrada.
        permiso("ACCESS_BACKGROUND_LOCATION")
        // Nunca cámara, contactos ni pantalla completa (diseño F2 §1).
        for (prohibido in listOf("CAMERA", "READ_CONTACTS", "USE_FULL_SCREEN_INTENT")) {
            assertTrue("No debe pedir $prohibido", !manifiesto.contains("android.permission.$prohibido\""))
        }
    }

    @Test
    fun elEnvioSoloVuelveSoloSiLoDecideLaReglaYSiNoSaleElAviso() {
        // D269 (regla 8): el vigía no arranca el envío por su cuenta; pregunta a la regla probada
        // (ReanudacionTest) con el turno guardado, el aviso aceptado y los permisos, y si no se
        // puede muestra «Tu turno sigue», como antes.
        val vigia = archivo("java/pe/cecom/agente/celular/Vigia.kt").readText()
        assertTrue("El vigía debe preguntar a la regla", vigia.contains("Reanudacion.debeReanudarSolo("))
        assertTrue("Si no vuelve solo, sale el aviso", vigia.contains("if (!reanudarSolo(c)) Avisos.continuarTurno(c)"))
        assertTrue("Primero se comprueba que el turno guardado siga", vigia.contains("if (!turnoVigente(c)) return"))
        for (dato in listOf(
            "finTurnoMs = almacen.finTurnoMs",
            // La hora del servidor contada con el reloj interno: tras reiniciar no se conoce (null),
            // y entonces la regla dice que no vuelve solo (ReanudacionTest).
            "ahoraServidorMs = almacen.horaServidorMs(SystemClock.elapsedRealtime(), Celular.arranque(c))",
            "envioAbierto = almacen.envioAbierto",
            "intentoSinConfirmar = almacen.reanudacionSinConfirmar",
            "ubicacionPrecisa = Celular.tienePrecisa(c)",
            "segundoPlano = Celular.tieneSegundoPlano(c)",
        )) {
            assertTrue("El vigía debe pasar a la regla: $dato", vigia.contains(dato))
        }
        // El envío solo se arranca desde dos sitios: la pantalla (iniciar) y el vigía (reanudar).
        val servicio = archivo("java/pe/cecom/agente/celular/ServicioTurno.kt").readText()
        assertEquals(
            "Nadie más arranca el envío",
            1,
            Regex("""startForegroundService\(""").findAll(servicio).count(),
        )
        assertEquals("Solo el vigía lo hace volver", 1, Regex("""ServicioTurno\.reanudar\(""").findAll(vigia).count())
        // Si Android no lo deja (app cerrada), no se cierra la app: responde que no se pudo.
        val arrancar = servicio.substringAfter("private fun arrancar(").substringBefore("fun detener(")
        assertTrue(arrancar.contains("catch (e: IllegalStateException)"))
        assertTrue(arrancar.contains("catch (e: SecurityException)"))
        // Android también puede descartar el arranque sin error: entonces no devuelve nada (null).
        // Eso no cuenta como «arrancó»: si contara, el vigía no mostraría el aviso «Tu turno sigue».
        assertTrue(
            "arrancar solo responde que sí si Android devolvió el servicio",
            arrancar.contains("c.startForegroundService(") && arrancar.contains("!= null"),
        )
        // Si el servicio arranca y no puede seguir (Android no lo dejó, o falta el permiso), el aviso
        // sale en el acto: el vigía ya no lo va a mostrar, porque le respondieron que arrancó.
        val alArrancar = servicio.substringAfter("override fun onStartCommand(").substringBefore("override fun onTaskRemoved(")
        val noSigue = alArrancar.substringAfter("if (!enPrimerPlano || !permitido").substringBefore("return START_NOT_STICKY")
        assertTrue(
            "Si el envío que volvía solo no puede seguir, sale el aviso",
            noSigue.contains("getBooleanExtra(REANUDADO, false) == true) Avisos.continuarTurno(this)"),
        )
        // Todo lo que detiene el envío a propósito lo deja cerrado: no vuelve solo.
        val detener = servicio.substringAfter("fun detener(c: Context)").substringBefore("fun detenerYBorrar(")
        assertTrue("detener debe cerrar el envío", detener.contains("cerrarEnvio()"))
        val borrar = servicio.substringAfter("fun detenerYBorrar(c: Context)").substringBefore("Vigia.cancelar(c)")
        assertTrue("detenerYBorrar debe cerrar el envío", borrar.contains("cerrarEnvio()"))
        val avisoPendiente = servicio.substringAfter("Salida.Terminar -> {").substringBefore("Salida.SinRegistro")
        assertTrue("Si falta aceptar el aviso, el envío queda cerrado", avisoPendiente.contains("almacen.cerrarEnvio()"))
        // Y cerrado quiere decir escrito en el acto (commit), no «cuando se pueda» (apply): tiene que
        // quedar guardado aunque el celular cierre la app un instante después. El almacén de mentira
        // de las pruebas no distingue una cosa de la otra, así que se comprueba aquí.
        val almacen = archivo("java/pe/cecom/agente/datos/Almacen.kt").readText()
        val cerrar = almacen.substringAfter("fun cerrarEnvio()").substringBefore("var reanudacionSinConfirmar")
        assertTrue("cerrarEnvio debe escribir en el acto", cerrar.contains("edit(commit = true)"))
        // También cuando lo dice el servidor con la app cerrada (refresco de cada hora y tras reiniciar).
        val refresco = archivo("java/pe/cecom/agente/celular/TrabajoRefresco.kt").readText()
        assertTrue(
            "Sin el aviso aceptado, el refresco deja el envío cerrado",
            refresco.contains("if (datos.aviso?.respuesta != RespuestaAviso.ACEPTO) Almacen(c).cerrarEnvio()"),
        )
    }

    @Test
    fun siElServidorYaNoTraeTurnoLoGuardadoNoHaceVolverElEnvio() {
        // D269 (regla 8): con el envío apagado, quien se entera de que el turno se canceló, terminó o
        // se entregó es el inicio (la pantalla, el refresco de cada hora y el de después de
        // reiniciar). Los tres pasan por Refresco.guardar, que pregunta a la regla probada
        // (ReanudacionTest) y olvida el fin guardado: sin él, el vigía ni hace volver el envío ni
        // sigue mostrando «Tu turno sigue».
        val refresco = archivo("java/pe/cecom/agente/celular/TrabajoRefresco.kt").readText()
        val guardar = refresco.substringAfter("fun guardar(c: Context, datos: Inicio)").substringBefore("fun recordarTurno(")
        val regla = "Reanudacion.olvidarFin(ServicioTurno.activo, datos.ahora, turno?.inicio, turno?.fin, turno?.llegada)"
        assertTrue("guardar debe preguntar a la regla con lo que dijo el servidor", guardar.contains(regla))
        assertTrue("guardar mira el turno que trae el inicio", guardar.contains("val turno = datos.turno"))
        val olvidar = guardar.substringAfter(regla).substringBefore("Alarmas.guardarRondas(")
        assertTrue("Si la regla dice que sí, se olvida el fin guardado", olvidar.contains("Almacen(c).finTurnoMs = 0L"))
        // Las dos cosas van antes de las alarmas: si el celular no deja programarlas, guardar se
        // corta ahí (EstadoApp.prepararAlarmas lo contempla) y esto ya tiene que haber quedado hecho.
        val antesDeLasAlarmas = guardar.substringBefore("Alarmas.guardarRondas(")
        assertTrue(antesDeLasAlarmas.contains("Almacen(c).cerrarEnvio()"))
        assertTrue(antesDeLasAlarmas.contains("finTurnoMs = 0L"))
        // La pantalla y los dos refrescos pasan por ahí.
        val pantalla = archivo("java/pe/cecom/agente/EstadoApp.kt").readText()
        assertTrue(pantalla.contains("Refresco.guardar(contexto, datos)"))
        assertTrue(refresco.substringAfter("fun ahora(c: Context)").substringBefore("fun guardar(").contains("guardar(c, datos)"))
    }

    @Test
    fun elEnvioQueVuelveSoloNoDejaDormirAlCelularAntesDelPrimerEnvio() {
        // Cuando el envío vuelve solo la pantalla está apagada y el seguro del vigía dura 10 segundos.
        // El del turno se toma al crearlo, antes de empezar a escuchar: si se tomara recién en la
        // primera vuelta, el celular podía dormirse mientras se espera la primera ubicación.
        val servicio = archivo("java/pe/cecom/agente/celular/ServicioTurno.kt").readText()
        val alArrancar = servicio.substringAfter("override fun onStartCommand(").substringBefore("override fun onTaskRemoved(")
        assertTrue(alArrancar.contains("\"cecom:turno\""))
        val alCrearlo = alArrancar.substringAfter("\"cecom:turno\"").substringBefore("escuchar()")
        assertTrue("El seguro del turno se toma al crearlo", alCrearlo.contains("acquire(BLOQUEO_MS)"))
        // Con vencimiento, y se suelta al cerrar el servicio: nunca queda tomado fuera del turno.
        assertTrue(servicio.contains("private const val BLOQUEO_MS = 10L * 60 * 1000"))
        val alCerrar = servicio.substringAfter("override fun onDestroy()").substringBefore("private fun tipoUbicacion()")
        assertTrue(alCerrar.contains("bloqueo?.let { if (it.isHeld) it.release() }"))
    }

    @Test
    fun elPermisoTodoElTiempoSePideAparteYDespuesDeExplicarlo() {
        // D269: es opcional y se pide solo en «Revisión del celular», nunca junto con otro permiso
        // (Android 11+ no atiende el pedido si va acompañado) y siempre después de explicarlo.
        val revision = archivo("java/pe/cecom/agente/celular/Revision.kt").readText()
        assertEquals(
            "El permiso se nombra en dos sitios: para saber si se puede pedir y para pedirlo solo",
            2,
            Regex("""Manifest\.permission\.ACCESS_BACKGROUND_LOCATION""").findAll(revision).count(),
        )
        val pedir = revision.substringAfter("private fun pedirSegundoPlano()").substringBefore("private fun nombreDeLaOpcion(")
        assertTrue("Se pide solo", pedir.contains("Accion.PedirPermisos(permiso, arrayOf(permiso))"))
        val punto = revision.substringAfter("private fun ubicacionConLaAppCerrada(").substringBefore("private fun pedirSegundoPlano()")
        assertEquals(
            "Las dos formas de darlo pasan antes por la explicación",
            2,
            Regex("""Accion\.Explicar\(""").findAll(punto).count(),
        )
        assertTrue("Nunca sale como «Falta»", !punto.contains("EstadoPunto.FALTA"))
        // El permiso de siempre se sigue pidiendo sin el nuevo.
        val normal = revision.substringAfter("private fun ubicacion(").substringBefore("private fun ubicacionConLaAppCerrada(")
        assertTrue(!normal.contains("ACCESS_BACKGROUND_LOCATION"))
        // Fuera de la revisión, la app no lo pide en ningún otro sitio.
        val carpeta = archivo("java/pe/cecom/agente/EstadoApp.kt").parentFile!!
        val otros = carpeta.walkTopDown()
            .filter { it.isFile && it.name.endsWith(".kt") && it.name != "Revision.kt" && it.name != "Celular.kt" }
            .filter { it.readText().contains("ACCESS_BACKGROUND_LOCATION") }
            .map { it.name }
            .toList()
        assertTrue("Solo la revisión pide el permiso y solo Celular lo consulta: $otros", otros.isEmpty())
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
