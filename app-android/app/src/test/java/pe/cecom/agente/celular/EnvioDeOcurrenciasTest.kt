package pe.cecom.agente.celular

import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import pe.cecom.agente.datos.OcurrenciaPendiente

/**
 * Hallazgo 256: una ocurrencia cuyo envío falló espera unos minutos antes del siguiente intento.
 * Antes se reintentaba entera en cada vuelta del envío del turno (cada 2 minutos), con sus fotos:
 * gastaba datos y batería, y mientras tanto no salía la ubicación. Se prueba contra un servidor de
 * mentira en esta misma máquina que recibe la conexión y la corta sin responder.
 */
class EnvioDeOcurrenciasTest {

    private val celular = CelularDePrueba()
    private val puerta = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    private val base = "http://127.0.0.1:${puerta.localPort}"
    private val conexiones = AtomicInteger(0)

    init {
        thread(isDaemon = true) {
            while (!puerta.isClosed) {
                try {
                    // Como una señal que se cae: la conexión entra y se corta sin respuesta.
                    puerta.accept().use { conexiones.incrementAndGet() }
                } catch (e: IOException) {
                    return@thread
                }
            }
        }
    }

    @After
    fun cerrar() = puerta.close()

    // Sin fotos: así la prueba no necesita la carpeta de la app. El camino del envío es el mismo.
    private fun ocurrencia(uuid: String) = OcurrenciaPendiente(uuid, "Se rompió la luz del pasillo", 0, System.currentTimeMillis())

    @Test(timeout = 60_000)
    fun laQueFalloNoSeReintentaEnSeguidaPeroLasDemasSi() {
        EnvioDeOcurrencias.guardar(celular, ocurrencia("prueba-256-uno"))
        val primero = EnvioDeOcurrencias.enviarPendientes(celular, base, "secreto")
        assertTrue("Sigue registrado: solo falló la señal", primero.registrado)
        assertTrue(primero.recibidas.isEmpty())
        val trasElFallo = conexiones.get()
        assertTrue("El primer intento sí habló con el servidor", trasElFallo >= 1)
        assertEquals("Sigue guardada para después", listOf("prueba-256-uno"), EnvioDeOcurrencias.pendientes(celular).map { it.uuid })

        // La vuelta siguiente del envío del turno: esa ocurrencia todavía espera, no se toca la red.
        EnvioDeOcurrencias.enviarPendientes(celular, base, "secreto")
        EnvioDeOcurrencias.enviarPendientes(celular, base, "secreto")
        assertEquals("No se reintenta antes de la pausa", trasElFallo, conexiones.get())
        assertEquals(listOf("prueba-256-uno"), EnvioDeOcurrencias.pendientes(celular).map { it.uuid })

        // Una ocurrencia nueva no espera por la que falló.
        EnvioDeOcurrencias.guardar(celular, ocurrencia("prueba-256-dos"))
        EnvioDeOcurrencias.enviarPendientes(celular, base, "secreto")
        assertTrue("La nueva sí se intenta", conexiones.get() > trasElFallo)
        assertEquals(
            "Las dos siguen guardadas, en su orden",
            listOf("prueba-256-uno", "prueba-256-dos"),
            EnvioDeOcurrencias.pendientes(celular).map { it.uuid },
        )
    }
}
