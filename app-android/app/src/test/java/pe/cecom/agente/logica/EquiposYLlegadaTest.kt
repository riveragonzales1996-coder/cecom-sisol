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

    private fun fuente(relativo: String): String {
        val rutas = listOf("src/main/", "app/src/main/", "app-android/app/src/main/").map { it + "java/pe/cecom/agente/" + relativo }
        return (rutas.map { File(it) }.firstOrNull { it.isFile } ?: throw AssertionError("No se encontró $relativo")).readText()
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
        // Hallazgo 279. En un doble turno autorizado el servidor ya manda la hora de fin (hallazgo
        // 267), pero la pantalla de inicio todavía no muestra ese turno: si Android cerraba la app,
        // el vigía repetía «Tu turno sigue» cada 5 minutos y tocarlo no reanudaba nada. Lo mismo con
        // quien ya entregó su puesto. Cuando el servidor acaba de responder sin turno en servicio y
        // el envío no está funcionando, el fin guardado se olvida: el vigía solo avisa si ese fin es
        // mayor que la hora actual. Con los datos de memoria, que pueden ser viejos, no se borra nada.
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
        // Y el vigía sigue mirando ese fin para decidir si avisa.
        assertTrue(fuente("celular/Vigia.kt").contains("almacen.finTurnoMs > System.currentTimeMillis()"))
    }
}
