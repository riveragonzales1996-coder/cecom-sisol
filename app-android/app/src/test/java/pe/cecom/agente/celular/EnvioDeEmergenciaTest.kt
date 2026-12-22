package pe.cecom.agente.celular

import java.io.BufferedInputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.time.Instant
import java.util.Collections
import kotlin.concurrent.thread
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pe.cecom.agente.datos.EmergenciaPendiente
import pe.cecom.agente.datos.UbicacionEmergencia

/**
 * El envío de la emergencia con mala señal, contra un servidor de mentira en esta misma máquina que
 * recibe, pierde la respuesta o contesta tarde (hallazgos 201, 203 y 204, revisión del 19/12), o
 * contesta sin confirmar nada (hallazgo 261).
 */
class EnvioDeEmergenciaTest {

    private val celular = CelularDePrueba()
    private val servidor = ServidorDePrueba()

    @After
    fun terminar() {
        EnvioDeEmergencia.enPantalla = null
        servidor.cerrar()
    }

    private fun emergencia(uuid: String, texto: String, haceMinutos: Long = 0, conUbicacion: Boolean = false) =
        EmergenciaPendiente(
            uuid = uuid,
            texto = texto,
            creadaMs = System.currentTimeMillis() - haceMinutos * 60_000L,
            conUbicacion = conUbicacion,
            ubicacion = null,
        )

    private fun ubicacion(precisionM: Double, haceMinutos: Long = 0) = UbicacionEmergencia(
        latitud = -12.05,
        longitud = -77.03,
        precisionM = precisionM,
        horaToma = Instant.now().minusSeconds(haceMinutos * 60),
        proveedor = "gps",
        simulada = false,
    )

    private fun enviar(solo: String? = null) = EnvioDeEmergencia.enviarPendiente(celular, servidor.base, "secreto", solo)

    @Test
    fun siElServidorYaTeniaLaPrimeraLaSegundaLlegaConSuPropioNumero() {
        // La primera llega, pero la respuesta se pierde: el celular cree que no salió.
        servidor.responder = { null }
        EnvioDeEmergencia.guardar(celular, emergencia("uno", "Me amenazan", haceMinutos = 10))
        assertEquals(EnvioDeEmergencia.Intento.SinConexion, enviar(solo = "uno"))
        assertTrue("El servidor sí la recibió", servidor.recibidas.isNotEmpty())

        // La central la atiende y el agente, que sigue sin señal, pulsa otra vez.
        EnvioDeEmergencia.guardar(celular, emergencia("dos", "Entraron dos con arma"))
        servidor.recibidas.clear()
        servidor.responder = { RECIBIDA }
        assertEquals("La pantalla de la primera ya no envía nada", EnvioDeEmergencia.Intento.Reemplazada, enviar(solo = "uno"))
        assertTrue(servidor.recibidas.isEmpty())
        assertTrue(enviar(solo = "dos") is EnvioDeEmergencia.Intento.Enviada)

        // Con el número de la primera, el servidor la habría tomado por un reintento y no sonaba.
        val recibida = servidor.recibidas.single()
        assertEquals("dos", recibida.getString("uuid"))
        assertTrue(recibida.getString("texto").startsWith("Entraron dos con arma · Pulsó también a las "))
        assertTrue(recibida.getString("texto").endsWith(" · Me amenazan"))
        assertTrue(EnvioDeEmergencia.entregada(celular, "dos"))
        assertNull(EnvioDeEmergencia.pendiente(celular))
    }

    @Test
    fun laRespuestaTardiaDeLaPrimeraNoTocaALaSegunda() {
        EnvioDeEmergencia.guardar(celular, emergencia("uno", "Me amenazan", haceMinutos = 1))
        // Mientras la primera está en camino, el agente pulsa otra vez.
        servidor.responder = {
            EnvioDeEmergencia.guardar(celular, emergencia("dos", "Entraron dos"))
            RECIBIDA
        }
        val intento = enviar() as EnvioDeEmergencia.Intento.Enviada
        assertFalse("No suena por la primera: sigue la segunda", intento.avisar)
        assertEquals("dos", EnvioDeEmergencia.pendiente(celular)?.uuid)
        assertFalse(EnvioDeEmergencia.entregada(celular, "dos"))
    }

    @Test
    fun laUbicacionQueLlegoTardeNoCuentaComoEnviada() {
        // El envío de fondo salió sin ubicación y el GPS la encontró mientras viajaba.
        EnvioDeEmergencia.guardar(celular, emergencia("uno", "Ayuda", conUbicacion = true))
        servidor.responder = {
            EnvioDeEmergencia.conUbicacion(celular, "uno", ubicacion(precisionM = 8.0))
            RECIBIDA
        }
        val intento = enviar() as EnvioDeEmergencia.Intento.Enviada
        assertTrue("Salió sin ella", servidor.recibidas.single().isNull("ubicacion"))
        assertNull(intento.salida)
        // La pantalla se entera de que salió, y de que su ubicación todavía falta.
        assertEquals(EnvioDeEmergencia.Intento.SinPendiente, enviar(solo = "uno"))
        assertTrue(EnvioDeEmergencia.entregada(celular, "uno"))
        assertNull(EnvioDeEmergencia.salidaEntregada(celular))
    }

    @Test
    fun laUbicacionDeUnaPulsacionAnteriorSeReemplaza() {
        EnvioDeEmergencia.guardar(
            celular,
            emergencia("uno", "Ayuda", haceMinutos = 20, conUbicacion = true).copy(ubicacion = ubicacion(5.0, haceMinutos = 20)),
        )
        EnvioDeEmergencia.guardar(celular, emergencia("dos", "Sigo aquí", conUbicacion = true))
        assertEquals("No se pierde", 5.0, EnvioDeEmergencia.pendiente(celular)?.ubicacion?.precisionM ?: 0.0, 0.0)
        // La nueva es menos precisa, pero es dónde está ahora.
        EnvioDeEmergencia.conUbicacion(celular, "dos", ubicacion(precisionM = 30.0))
        servidor.responder = { RECIBIDA }
        val intento = enviar(solo = "dos") as EnvioDeEmergencia.Intento.Enviada
        assertEquals(30.0, intento.salida?.precisionM ?: 0.0, 0.0)
        assertEquals(30.0, servidor.recibidas.single().getJSONObject("ubicacion").getDouble("precisionM"), 0.0)
        assertEquals(intento.salida, EnvioDeEmergencia.salidaEntregada(celular))
    }

    @Test
    fun elEnvioDeFondoSoloAvisaSiLaPantallaNoLoMuestra() {
        servidor.responder = { RECIBIDA }
        EnvioDeEmergencia.enPantalla = "uno"
        EnvioDeEmergencia.guardar(celular, emergencia("uno", "Ayuda"))
        assertFalse("Con la pantalla abierta no suena nada", (enviar() as EnvioDeEmergencia.Intento.Enviada).avisar)

        EnvioDeEmergencia.enPantalla = null
        EnvioDeEmergencia.guardar(celular, emergencia("dos", "Ayuda"))
        assertTrue("Con la app cerrada, el agente se entera", (enviar() as EnvioDeEmergencia.Intento.Enviada).avisar)
    }

    @Test
    fun siLaPantallaLlegoPrimeroElEnvioDeFondoTampocoAvisa() {
        EnvioDeEmergencia.guardar(celular, emergencia("uno", "Ayuda"))
        // Los dos envían la misma a la vez: la pantalla termina antes y se cierra.
        servidor.responder = {
            servidor.responder = { RECIBIDA }
            assertTrue(enviar(solo = "uno") is EnvioDeEmergencia.Intento.Enviada)
            RECIBIDA
        }
        assertFalse((enviar() as EnvioDeEmergencia.Intento.Enviada).avisar)
        assertEquals("Las dos llevan el mismo número", setOf("uno"), servidor.recibidas.map { it.getString("uuid") }.toSet())
    }

    // ------------------------------------------------------------------ hallazgo 261

    /** La emergencia sigue guardada, sin anotarse como recibida, y se intentará de nuevo. */
    private fun sigueSinSalir(uuid: String) {
        assertEquals("Sigue guardada para el siguiente intento", uuid, EnvioDeEmergencia.pendiente(celular)?.uuid)
        assertFalse("No se anota como recibida", EnvioDeEmergencia.entregada(celular, uuid))
    }

    @Test
    fun unaRespuestaVaciaNoCuentaComoRecibida() {
        // Antes bastaba cualquier respuesta 200: la app armaba el «recibida» por su cuenta.
        EnvioDeEmergencia.guardar(celular, emergencia("vacia", "Ayuda"))
        servidor.responder = { "" }
        assertEquals(EnvioDeEmergencia.Intento.SinConexion, enviar(solo = "vacia"))
        assertTrue("El pedido sí salió del celular", servidor.recibidas.isNotEmpty())
        sigueSinSalir("vacia")
    }

    @Test
    fun unaRespuestaSinElCodigoDelServidorNoCuentaComoRecibida() {
        EnvioDeEmergencia.guardar(celular, emergencia("sin-codigo", "Ayuda"))
        servidor.responder = { "{}" }
        assertEquals(EnvioDeEmergencia.Intento.SinConexion, enviar())
        sigueSinSalir("sin-codigo")
        // Un código que no es de «recibida» tampoco confirma nada.
        servidor.responder = { """{"codigo":"UBICACION_RECIBIDA","mensaje":"x"}""" }
        assertEquals(EnvioDeEmergencia.Intento.SinConexion, enviar())
        sigueSinSalir("sin-codigo")
    }

    @Test
    fun laPaginaDeUnWifiNoConfirmaNiRechazaLaEmergencia() {
        // Un equipo intermedio de la red responde «bien» con su propia página.
        EnvioDeEmergencia.guardar(celular, emergencia("portal", "Ayuda"))
        servidor.responder = { "<html><body>Inicie sesión para navegar</body></html>" }
        assertEquals(EnvioDeEmergencia.Intento.SinConexion, enviar())
        sigueSinSalir("portal")
    }

    @Test
    fun cuandoElServidorSiConfirmaSeAnotaComoRecibida() {
        EnvioDeEmergencia.guardar(celular, emergencia("confirmada", "Ayuda"))
        servidor.responder = { "{}" }
        assertEquals(EnvioDeEmergencia.Intento.SinConexion, enviar())
        // En el intento siguiente el servidor responde de verdad.
        servidor.responder = { """{"codigo":"YA_LA_TIENEN","mensaje":"El centro de control ya tiene tu emergencia."}""" }
        val intento = enviar() as EnvioDeEmergencia.Intento.Enviada
        assertEquals("El mensaje es el del servidor, no uno armado por la app", "El centro de control ya tiene tu emergencia.", intento.resultado.mensaje)
        assertTrue(EnvioDeEmergencia.entregada(celular, "confirmada"))
        assertNull(EnvioDeEmergencia.pendiente(celular))
    }

    private companion object {
        const val RECIBIDA = """{"codigo":"RECIBIDA","mensaje":"El centro de control recibió tu emergencia."}"""
    }
}

/**
 * Un servidor mínimo: guarda lo que le llega y contesta lo que diga [responder]. Con null corta la
 * conexión sin contestar, como cuando se pierde la señal justo después de enviar.
 */
private class ServidorDePrueba {

    private val puerta = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    val base = "http://127.0.0.1:${puerta.localPort}"
    val recibidas: MutableList<JSONObject> = Collections.synchronizedList(mutableListOf())

    @Volatile
    var responder: () -> String? = { null }

    init {
        thread(isDaemon = true) {
            while (!puerta.isClosed) {
                val conexion = try {
                    puerta.accept()
                } catch (e: java.io.IOException) {
                    return@thread
                }
                thread(isDaemon = true) {
                    conexion.use { c ->
                        recibidas.add(JSONObject(leer(BufferedInputStream(c.getInputStream()))))
                        responder()?.let { texto ->
                            val cuerpo = texto.toByteArray()
                            c.getOutputStream().apply {
                                write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nConnection: close\r\n".toByteArray())
                                write("Content-Length: ${cuerpo.size}\r\n\r\n".toByteArray())
                                write(cuerpo)
                                flush()
                            }
                        }
                    }
                }
            }
        }
    }

    private fun leer(entrada: InputStream): String {
        var largo = 0
        while (true) {
            val linea = linea(entrada)
            if (linea.isEmpty()) break
            if (linea.startsWith("Content-Length:", ignoreCase = true)) largo = linea.substringAfter(":").trim().toInt()
        }
        val cuerpo = ByteArray(largo)
        var leidos = 0
        while (leidos < largo) {
            val n = entrada.read(cuerpo, leidos, largo - leidos)
            if (n < 0) break
            leidos += n
        }
        return String(cuerpo, Charsets.UTF_8)
    }

    private fun linea(entrada: InputStream): String {
        val texto = StringBuilder()
        while (true) {
            val b = entrada.read()
            if (b < 0 || b == '\n'.code) return texto.toString().trimEnd('\r')
            texto.append(b.toChar())
        }
    }

    fun cerrar() = puerta.close()
}
