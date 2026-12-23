package pe.cecom.agente.logica

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EquiposYLlegadaTest {

    @Test
    fun faltanLosNoMarcados() {
        assertEquals(
            listOf("LINTERNA", "CUADERNO", "GARRET"),
            Equipos.faltantes(setOf("CELULAR", "RADIO"), arma = false, armaRecibidos = setOf("FUNDA")),
        )
        assertEquals(
            listOf("CORREA", "FUNDA"),
            Equipos.faltantes(Equipos.EQUIPOS.map { it.codigo }.toSet(), arma = true, armaRecibidos = setOf("MUNICION")),
        )
        assertEquals("Linterna, Cuaderno de ocurrencias", Equipos.nombres(listOf("LINTERNA", "CUADERNO")))
    }

    @Test
    fun marcadosSoloDeLaListaYEnOrden() {
        assertEquals(listOf("CELULAR", "GARRET"), Equipos.marcados(Equipos.EQUIPOS, setOf("GARRET", "TELEVISOR", "CELULAR")))
    }

    @Test
    fun botonesDelTurno() {
        // «Reportar mi llegada»: solo si el servidor dice que falta llegar y no está en espera.
        assertTrue(Botones.reportarLlegada("PENDIENTE", enEspera = false))
        assertFalse(Botones.reportarLlegada("REGISTRADA", enEspera = false))
        assertFalse(Botones.reportarLlegada(null, enEspera = false))
        assertFalse(Botones.reportarLlegada("PENDIENTE", enEspera = true))
        // «Relevo de equipos»: solo si ya llegó, falta registrarlo y no se envió desde aquí.
        assertTrue(Botones.relevoEquipos(equiposPendientes = true, enviadosDesdeAqui = false))
        assertFalse(Botones.relevoEquipos(equiposPendientes = true, enviadosDesdeAqui = true))
        assertFalse(Botones.relevoEquipos(equiposPendientes = false, enviadosDesdeAqui = false))
    }

    @Test
    fun respuestasDelReporte() {
        assertEquals(Textos.Tono.BIEN, Textos.tonoReporte("ACEPTADO"))
        assertEquals(Textos.Tono.ATENCION, Textos.tonoReporte("FUERA_GEOCERCA"))
        assertEquals(Textos.Tono.ATENCION, Textos.tonoReporte("LO_DECIDE_EL_OPERADOR"))
        assertEquals(Textos.Tono.NEUTRO, Textos.tonoReporte("SIN_SERVICIO"))
        assertEquals("Reporte registrado", Textos.tituloReporte("ACEPTADO"))
        // Solo vale la pena volver a intentar lo que se arregla en la misma ronda.
        assertTrue(Textos.reintentarReporte("FUERA_GEOCERCA"))
        assertFalse(Textos.reintentarReporte("LO_DECIDE_EL_OPERADOR"))
        assertFalse(Textos.reintentarReporte("ACEPTADO"))
    }

    @Test
    fun respuestasDeLaLlegada() {
        assertEquals(Textos.Tono.BIEN, Textos.tonoLlegada("DENTRO"))
        assertEquals(Textos.Tono.ATENCION, Textos.tonoLlegada("FUERA"))
        assertEquals(Textos.Tono.MAL, Textos.tonoLlegada("UBICACION_SIMULADA"))
        assertEquals(Textos.Tono.NEUTRO, Textos.tonoLlegada("SIN_PUESTO"))
        assertEquals("Llegada validada", Textos.tituloLlegada("DENTRO"))
    }

    @Test
    fun textoDelEnvio() {
        assertEquals("Turno en curso: tu ubicación se envía cada 2 min", Textos.envio(Textos.Envio.ENVIANDO, 0, 120))
        assertTrue(Textos.envio(Textos.Envio.SIN_SENAL, 3, 90).endsWith("3 ubicaciones guardadas para enviar"))
        assertTrue(Textos.envio(Textos.Envio.ENVIANDO, 1, 45).contains("cada 45 s · 1 ubicación guardada"))
    }

    @Test
    fun siElCelularNoConsiguioUbicacionNuevaYSalioFueraSeLeAvisa() {
        val delServidor = "Estás a 250 m del punto de tu sede."
        // Hallazgo 228: el servidor midió con una ubicación anterior; se AÑADE la nota, no se reemplaza.
        assertEquals(
            "Estás a 250 m del punto de tu sede. Tu celular no consiguió una ubicación nueva del GPS en este momento.",
            Textos.mensajeLlegada("FUERA", delServidor, huboUbicacionNueva = false),
        )
        // Con ubicación nueva, o con cualquier otra respuesta, el texto del servidor va tal cual.
        assertEquals(delServidor, Textos.mensajeLlegada("FUERA", delServidor, huboUbicacionNueva = true))
        val dentro = "Llegada validada: estás a 12 m del punto. Buen turno."
        assertEquals(dentro, Textos.mensajeLlegada("DENTRO", dentro, huboUbicacionNueva = false))
        assertEquals("Tu GPS no está preciso.", Textos.mensajeLlegada("GPS_DEBIL", "Tu GPS no está preciso.", huboUbicacionNueva = false))
        assertEquals(Textos.SIN_UBICACION_NUEVA, Textos.mensajeLlegada("FUERA", "", huboUbicacionNueva = false))
    }

    @Test
    fun sinRespuestaDelServidorElEnvioEmpiezaSoloConElTurnoQueYaSeConoce() {
        // Hallazgo 233: sin señal al volver a la app, en la ventana del turno y con el envío detenido.
        assertTrue(Botones.empezarSinRespuesta(estadoHttp = null, turnoActivo = true, envioActivo = false, servidorCorto = false))
        // También si el servidor respondió con un error suyo.
        assertTrue(Botones.empezarSinRespuesta(estadoHttp = 500, turnoActivo = true, envioActivo = false, servidorCorto = false))
        assertTrue(Botones.empezarSinRespuesta(estadoHttp = 503, turnoActivo = true, envioActivo = false, servidorCorto = false))
        // Fuera del turno nunca se empieza (regla 8), ni si ya está funcionando.
        assertFalse(Botones.empezarSinRespuesta(estadoHttp = null, turnoActivo = false, envioActivo = false, servidorCorto = false))
        assertFalse(Botones.empezarSinRespuesta(estadoHttp = null, turnoActivo = true, envioActivo = true, servidorCorto = false))
        // Con cualquier otra respuesta decide el servidor (por ejemplo, 401: celular sin registro).
        assertFalse(Botones.empezarSinRespuesta(estadoHttp = 401, turnoActivo = true, envioActivo = false, servidorCorto = false))
        assertFalse(Botones.empezarSinRespuesta(estadoHttp = 409, turnoActivo = true, envioActivo = false, servidorCorto = false))
    }

    @Test
    fun siElServidorYaHabiaTerminadoElEnvioNoVuelveAEmpezarSolo() {
        // Segunda revisión de la auditoría: el agente entregó su puesto a su relevo y el servidor
        // terminó el envío. El turno que la pantalla tiene en memoria todavía no llega a su hora de
        // fin; antes, al abrir la app sin señal (o con un error 500), el envío empezaba otra vez y
        // el celular tomaba la ubicación de quien ya se había ido.
        assertFalse(Botones.empezarSinRespuesta(estadoHttp = null, turnoActivo = true, envioActivo = false, servidorCorto = true))
        assertFalse(Botones.empezarSinRespuesta(estadoHttp = 500, turnoActivo = true, envioActivo = false, servidorCorto = true))
        assertFalse(Botones.empezarSinRespuesta(estadoHttp = 503, turnoActivo = true, envioActivo = false, servidorCorto = true))
        // Y nunca abre lo que ya estaba cerrado por otra razón.
        assertFalse(Botones.empezarSinRespuesta(estadoHttp = null, turnoActivo = false, envioActivo = false, servidorCorto = true))
        assertFalse(Botones.empezarSinRespuesta(estadoHttp = 401, turnoActivo = true, envioActivo = false, servidorCorto = true))
    }

    @Test
    fun conLaAppOcultaElEnvioSoloEmpiezaEnAndroid10OAnterior() {
        // Hallazgo 280: en Android 11, 12 y 13 el envío arrancaba con la app oculta, el aviso decía
        // «Turno en curso» y al guardar el celular no llegaba ninguna ubicación.
        val android10 = 29
        for (version in listOf(30, 31, 32, 33, 34, 36)) {
            assertTrue("A la vista siempre puede empezar ($version)", Botones.puedeEmpezarEnvio(aLaVista = true, versionAndroid = version))
            assertFalse("Oculta no empieza ($version)", Botones.puedeEmpezarEnvio(aLaVista = false, versionAndroid = version))
        }
        // Android 8, 9 y 10: oculta también funciona hoy, y no se le quita.
        for (version in 26..android10) {
            assertTrue(Botones.puedeEmpezarEnvio(aLaVista = true, versionAndroid = version))
            assertTrue(Botones.puedeEmpezarEnvio(aLaVista = false, versionAndroid = version))
        }
    }

    private fun fuente(relativo: String): String {
        val rutas = listOf("src/main/", "app/src/main/", "app-android/app/src/main/").map { it + "java/pe/cecom/agente/" + relativo }
        return (rutas.map { File(it) }.firstOrNull { it.isFile } ?: throw AssertionError("No se encontró $relativo")).readText()
    }

    /** El código entre esas dos marcas, sin las líneas que son solo comentario. */
    private fun tramo(codigo: String, desde: String, hasta: String): String {
        val inicio = codigo.indexOf(desde)
        assertTrue("No se encontró «$desde»", inicio >= 0)
        val fin = codigo.indexOf(hasta, inicio + desde.length)
        assertTrue("No se encontró «$hasta» después de «$desde»", fin > inicio)
        return codigo.substring(inicio, fin).lines()
            .filterNot { it.trim().startsWith("//") || it.trim().startsWith("*") || it.trim().startsWith("/*") }
            .joinToString("\n")
    }

    @Test
    fun elEnvioNoEmpiezaSinMirarSiLaAppEstaALaVista() {
        // Hallazgo 280. La regla de arriba no sirve si la app no la usa.
        val estado = fuente("EstadoApp.kt")
        val revisar = tramo(estado, "private fun revisarTurno(", "private fun recordarProximo(")
        val activo = tramo(revisar, "if (ServicioTurno.activo) {", "if (!Celular.tienePrecisa(contexto)) {")
        val arranque = revisar.substring(revisar.indexOf("if (!Celular.tienePrecisa(contexto)) {"))

        // Con el envío detenido: primero la regla, y si dice que no, se sale sin arrancar.
        val regla = arranque.indexOf("if (!Botones.puedeEmpezarEnvio(aLaVista, Build.VERSION.SDK_INT)) {")
        val iniciar = arranque.indexOf("ServicioTurno.iniciar(contexto)")
        assertTrue("Antes de arrancar se consulta la regla", regla in 0 until iniciar)
        val oculta = arranque.substring(regla, iniciar)
        assertTrue("Con la app oculta se sale", Regex("""\n {12}return\n""").containsMatchIn(oculta))
        assertFalse("…sin mostrar ningún error", oculta.contains("mostrarError"))
        // El vigía, una sola vez por turno mientras siga oculta: si no, cada intento lo aplazaría.
        assertTrue(
            Regex("""if \(!vigiaTrasOcultarse\) \{\s+vigiaTrasOcultarse = true\s+Vigia\.programar\(contexto\)\s+}""").containsMatchIn(oculta),
        )
        assertEquals(1, Regex("""Vigia\.programar\(""").findAll(oculta).count())
        // Fuera del turno esa marca se quita: con la app oculta de un día para otro, el turno siguiente
        // también necesita su vigía.
        val sinTurno = tramo(revisar, "if (!turnoActivo()) {", "datos.turno?.let { almacen.finTurnoMs")
        assertTrue(sinTurno.indexOf("vigiaTrasOcultarse = false") in 0 until sinTurno.indexOf("return"))

        // Con el envío funcionando, el arranque se repite solo si la app acaba de volver, una vez; si
        // Android no lo deja, queda lo de siempre: ni error ni nada detenido.
        assertTrue(
            Regex(
                """val repetido = acabaDeVolver && ServicioTurno\.iniciar\(contexto\)\s+acabaDeVolver = false\s+""" +
                    """if \(!repetido\) ServicioTurno\.despertar\(\)\s+return""",
            ).containsMatchIn(activo),
        )
        assertFalse(activo.contains("mostrarError") || activo.contains("detener"))

        // Y no hay otro sitio en toda la app que arranque el envío.
        val carpeta = listOf("src/main/", "app/src/main/", "app-android/app/src/main/")
            .map { File(it + "java/pe/cecom/agente") }.first { it.isDirectory }
        val arranques = carpeta.walkTopDown().filter { it.name.endsWith(".kt") }
            .sumOf { Regex("""ServicioTurno\.iniciar\(""").findAll(it.readText()).count() }
        assertEquals("El envío solo se arranca desde esos dos sitios de revisarTurno", 2, arranques)
    }

    @Test
    fun laAppAnotaCuandoSeOcultaYCuandoVuelve() {
        // Hallazgo 280: alOcultarse tiene una salida temprana (solo le importa la ocurrencia a medio
        // escribir). Que la app se ocultó se anota antes, esté en la pantalla que esté.
        val estado = fuente("EstadoApp.kt")
        val ocultarse = tramo(estado, "fun alOcultarse() {", "private suspend fun retomarBorrador(")
        val anota = ocultarse.indexOf("aLaVista = false")
        assertTrue("Al ocultarse se anota, y antes de cualquier salida", anota in 0 until ocultarse.indexOf("return"))
        assertTrue(ocultarse.indexOf("acabaDeVolver = false") in 0 until ocultarse.indexOf("return"))
        // Al volver se anota antes de leer el inicio, que es lo que puede empezar el envío.
        val volver = tramo(estado, "fun alVolver() {", "private var leyendoAlVolver")
        for (linea in listOf("aLaVista = true", "acabaDeVolver = true", "vigiaTrasOcultarse = false")) {
            assertTrue("«$linea» va antes de la lectura", volver.indexOf(linea) in 0 until volver.indexOf("alcance.launch"))
        }
        assertEquals("Solo al volver se da por visible", 1, Regex("aLaVista = true").findAll(estado).count())
        assertTrue("Mientras Android no diga que se ve, no se ve", estado.contains("private var aLaVista = false"))
        // Los dos avisos los da la pantalla de verdad.
        val pantalla = fuente("MainActivity.kt")
        assertTrue(tramo(pantalla, "override fun onResume() {", "override fun onStop() {").contains("estado.alVolver()"))
        assertTrue(tramo(pantalla, "override fun onStop() {", "override fun onDestroy() {").contains("estado.alOcultarse()"))
    }

    @Test
    fun repetirElArranqueNoDuplicaElEnvioNiCambiaLoQueDiceElAviso() {
        // Hallazgo 280: al volver a la app se repite el arranque del envío que ya funciona.
        val arranque = tramo(fuente("celular/ServicioTurno.kt"), "override fun onStartCommand(", "override fun onTaskRemoved(")
        val primera = arranque.substring(arranque.indexOf("if (!empezado) {"), arranque.indexOf("} else {", arranque.indexOf("if (!empezado) {")))
        for (unaVez in listOf("alcance.launch { bucle() }", "escuchar()", "newWakeLock(")) {
            assertEquals("«$unaVez» solo en el primer arranque", 1, arranque.split(unaVez).size - 1)
            assertTrue("«$unaVez» solo en el primer arranque", primera.contains(unaVez))
        }
        val repetido = arranque.substring(arranque.indexOf(primera) + primera.length)
        assertTrue("El repetido solo pide una vuelta", Regex("""} else \{\s+vueltasSinGps = 0\s+pedirVuelta\(\)\s+}""").containsMatchIn(repetido))
        // El aviso fijo dice cómo va el envío de verdad, no «Enviando» a quien está sin señal.
        assertTrue(arranque.contains("val modo = if (empezado) estadoInterno.value.modo else Textos.Envio.ENVIANDO"))
        assertTrue(arranque.contains("Avisos.turno(this, textoDelAviso(modo, guardadasAlArrancar()))"))
        // Y si Android no acepta el repetido, el envío que ya corría no se detiene.
        assertTrue(arranque.contains("if (!permitido || (!empezado && (!enPrimerPlano || !Celular.tienePrecisa(this)))) {"))
    }

    @Test
    fun laLlegadaAntesDeHoraUsaSiLaUbicacionEsNueva() {
        // Hallazgo 289: antes bastaba con que hubiera una ubicación, aunque el celular ya la tuviera.
        val pedir = tramo(fuente("EstadoApp.kt"), "private suspend fun pedirLlegadaAntesDeHora(", "fun abrirEquipos()")
        assertTrue(pedir.contains("val huboNueva = toma?.esNueva == true"))
        // La ubicación se envía igual, sea nueva o no: decide el servidor (regla 1).
        assertTrue(Regex("""if \(toma != null\) \{\s+val envio = pedir""").containsMatchIn(pedir))
        assertTrue(pedir.contains("listOf(toma.ubicacion)"))
    }

    @Test
    fun laMarcaDelCorteDelServidorSePoneSeUsaYSeQuita() {
        // La regla de arriba no sirve si la app no la usa. El envío del turno anota los dos cortes
        // que decide el servidor: «sin turno» y «falta responder un aviso nuevo».
        val servicio = fuente("celular/ServicioTurno.kt")
        val vuelta = servicio.substring(servicio.indexOf("private suspend fun vuelta("), servicio.indexOf("private fun perderRegistro("))
        val sinTurno = vuelta.substring(vuelta.indexOf("if (!r.seguir && r.finTurno == null && cola.cuantas() == 0) {"))
        assertTrue(
            "«Sin turno» deja la marca antes de terminar",
            sinTurno.indexOf("cortadoPorServidor = true") in 0 until sinTurno.indexOf("return null"),
        )
        val avisoPendiente = vuelta.substring(vuelta.indexOf("Salida.Terminar -> {"))
        assertTrue(
            "«Falta responder un aviso» deja la marca antes de terminar",
            avisoPendiente.indexOf("cortadoPorServidor = true") in 0 until avisoPendiente.indexOf("return null"),
        )
        assertEquals("Solo esos dos cortes son decisión del servidor", 2, Regex("cortadoPorServidor = true").findAll(servicio).count())

        val estado = fuente("EstadoApp.kt")
        // Sin respuesta del servidor, la pantalla mira la marca antes de empezar sola.
        val sinRespuesta = estado.substring(estado.indexOf("private fun empezarConLoQueSeSabe("), estado.indexOf("private fun mostrarSinConexion("))
        assertTrue(sinRespuesta.contains("servidorCorto = ServicioTurno.cortadoPorServidor"))
        // Y la quita solo cuando el servidor le da los datos de nuevo: si no, el envío dejaría de
        // empezar solo en el turno siguiente (hallazgo 233).
        val cargar = estado.substring(estado.indexOf("private suspend fun cargarInicio("), estado.indexOf("private fun empezarConLoQueSeSabe("))
        val buena = cargar.substring(cargar.indexOf("inicio = datos"), cargar.indexOf("is Api.Respuesta.Rechazo ->"))
        assertTrue(buena.contains("ServicioTurno.olvidarCorte()"))
        assertEquals("La marca se quita en un solo sitio", 1, Regex("""ServicioTurno\.olvidarCorte\(\)""").findAll(estado).count())
        // El botón «Empezar a enviar mi ubicación» queda como estaba: no mira la marca.
        val boton = estado.substring(estado.indexOf("fun empezarEnvio()"), estado.indexOf("private fun revisarTurno("))
        assertFalse(boton.contains("cortadoPorServidor"))
    }

    @Test
    fun sinTurnoEnServicioYSinEnvioSeOlvidaElFinGuardado() {
        // Hallazgo 279. En un doble turno autorizado el servidor ya mandaba la hora de fin (hallazgo
        // 267), pero la pantalla de inicio no mostraba ese turno (desde el hallazgo 301, sí): si
        // Android cerraba la app, el vigía repetía «Tu turno sigue» cada 5 minutos y tocarlo no
        // reanudaba nada. Lo mismo con quien ya entregó su puesto. Cuando el servidor acaba de
        // responder sin turno en servicio y el envío no está funcionando, el fin guardado se olvida:
        // el vigía solo avisa si ese fin es mayor que la hora actual. Con los datos de memoria, que
        // pueden ser viejos, no se borra nada.
        val estado = fuente("EstadoApp.kt")
        val revisar = estado.substring(estado.indexOf("private fun revisarTurno("))
        val sinTurno = revisar.substring(revisar.indexOf("if (!turnoActivo()) {"), revisar.indexOf("datos.turno?.let { almacen.finTurnoMs"))
        assertTrue(
            "Sin turno en servicio y sin envío funcionando, se olvida el fin guardado",
            sinTurno.contains("if (recienLeido && !ServicioTurno.activo) almacen.finTurnoMs = 0L"),
        )
        assertTrue("…antes de salir de la revisión", sinTurno.indexOf("almacen.finTurnoMs = 0L") < sinTurno.indexOf("return"))
        // Con el envío funcionando, o con datos de memoria, no se toca: todo borrado de ese tramo
        // lleva las dos condiciones delante (se mira el código sin sus comentarios).
        val sinComentarios = sinTurno.lines().filterNot { it.trim().startsWith("//") }.joinToString("\n")
        assertEquals(
            Regex(Regex.escape("almacen.finTurnoMs = 0L")).findAll(sinComentarios).count(),
            Regex(Regex.escape("if (recienLeido && !ServicioTurno.activo) almacen.finTurnoMs = 0L")).findAll(sinComentarios).count(),
        )
        // «Recién leído» solo lo dice el camino que acaba de recibir la respuesta del servidor.
        assertTrue(revisar.contains("private fun revisarTurno(avisar: Boolean, recienLeido: Boolean = false) {"))
        assertEquals(1, Regex("recienLeido = true").findAll(estado).count())
        // Ese camino es la lectura de /inicio, y la llamada va después de guardar la respuesta: antes
        // de eso la pantalla todavía tiene los datos de memoria (revisión cruzada del hallazgo 279).
        val cargar = estado.substring(estado.indexOf("private suspend fun cargarInicio("), estado.indexOf("private fun empezarConLoQueSeSabe("))
        val alLeer = cargar.substring(cargar.indexOf("inicio = datos"), cargar.indexOf("is Api.Respuesta.Rechazo ->"))
        val llamada = alLeer.indexOf("revisarTurno(avisar = false, recienLeido = true)")
        assertTrue("La llamada va después de «inicio = datos», al leer /inicio", llamada > 0)
        assertTrue("…y antes de preparar las alarmas", llamada < alLeer.indexOf("prepararAlarmas(datos)"))
        // Y el vigía sigue mirando ese fin para decidir si avisa (con qué hora: VigiaTest, hallazgo 288).
        assertTrue(fuente("celular/Vigia.kt").contains("almacen.finTurnoMs > ahoraMs"))
    }
}
