package pe.cecom.agente.datos

import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import kotlin.concurrent.thread
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Hallazgo 256: la subida de una foto tiene un tope de tiempo total. Antes solo había límite para
 * conectar y para esperar la respuesta: con mala señal la subida misma podía no terminar nunca, y
 * mientras tanto el envío del turno no guardaba ni enviaba ninguna ubicación. Se prueba contra un
 * servidor de mentira en esta misma máquina que recibe la conexión y no lee nada.
 */
class SubidaConTopeTest {

    private val puerta = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    private val base = "http://127.0.0.1:${puerta.localPort}"
    private val abiertas: MutableList<Socket> = Collections.synchronizedList(mutableListOf())

    /** Lo que hace el servidor con cada conexión que recibe. */
    @Volatile
    private var atender: (Socket) -> Unit = { }

    init {
        thread(isDaemon = true) {
            while (!puerta.isClosed) {
                val conexion = try {
                    puerta.accept()
                } catch (e: IOException) {
                    return@thread
                }
                abiertas.add(conexion)
                thread(isDaemon = true) {
                    try {
                        atender(conexion)
                    } catch (e: IOException) {
                        // El celular cortó: es justo lo que se prueba.
                    }
                }
            }
        }
    }

    @After
    fun cerrar() {
        puerta.close()
        synchronized(abiertas) { abiertas.forEach { it.close() } }
    }

    // Sin el tope, esta prueba no terminaría nunca: por eso lleva su propio límite.
    @Test(timeout = 60_000)
    fun unaFotoQueNoTerminaDeSubirSeCortaAlLlegarAlTope() {
        // El servidor acepta la conexión y no lee: como una señal tan mala que la foto no avanza.
        val foto = ByteArray(48 * 1024 * 1024)
        val desde = System.nanoTime()
        val r = Api(base, "secreto", topeArchivoMs = 1_500).postArchivo("/api/app/v1/ocurrencias/u/fotos/1", foto, "image/jpeg")
        val tardo = (System.nanoTime() - desde) / 1_000_000
        assertTrue("Debe contar como sin conexión, fue $r", r is Api.Respuesta.SinConexion)
        assertTrue("No se corta antes del tope: tardó $tardo ms", tardo >= 1_000)
        assertTrue("Se corta al llegar al tope: tardó $tardo ms", tardo < 20_000)
    }

    @Test(timeout = 60_000)
    fun siLaFotoSubioPeroLaRespuestaNoLlegaTambienSeCorta() {
        // El servidor recibe la foto entera y se queda callado. Con el tope en 1,5 s no se esperan
        // los 20 segundos del límite de lectura.
        atender = { c ->
            val entrada = c.getInputStream()
            val bufer = ByteArray(8192)
            while (entrada.read(bufer) >= 0) Unit
        }
        val desde = System.nanoTime()
        val r = Api(base, "secreto", topeArchivoMs = 1_500).postArchivo("/api/app/v1/ocurrencias/u/fotos/1", ByteArray(10_000), "image/jpeg")
        val tardo = (System.nanoTime() - desde) / 1_000_000
        assertTrue("Debe contar como sin conexión, fue $r", r is Api.Respuesta.SinConexion)
        assertTrue("Se corta al llegar al tope: tardó $tardo ms", tardo in 1_000..15_000)
    }

    @Test(timeout = 60_000)
    fun unaFotoQueSubeATiempoLlegaComoSiempre() {
        atender = { c ->
            // Lee los encabezados y el cuerpo, y responde como el servidor de verdad.
            val entrada = c.getInputStream()
            var largo = 0
            val linea = StringBuilder()
            while (true) {
                val b = entrada.read()
                if (b < 0) break
                if (b == '\n'.code) {
                    val texto = linea.toString().trimEnd('\r')
                    linea.setLength(0)
                    if (texto.isEmpty()) break
                    if (texto.startsWith("Content-Length:", ignoreCase = true)) largo = texto.substringAfter(":").trim().toInt()
                } else {
                    linea.append(b.toChar())
                }
            }
            var leidos = 0
            val bufer = ByteArray(8192)
            while (leidos < largo) {
                val n = entrada.read(bufer, 0, minOf(bufer.size, largo - leidos))
                if (n < 0) break
                leidos += n
            }
            val cuerpo = JSONObject().put("codigo", "FOTO_RECIBIDA").put("bytes", leidos).toString().toByteArray()
            c.getOutputStream().apply {
                write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nConnection: close\r\n".toByteArray())
                write("Content-Length: ${cuerpo.size}\r\n\r\n".toByteArray())
                write(cuerpo)
                flush()
            }
            c.close()
        }
        val r = Api(base, "secreto", topeArchivoMs = 30_000).postArchivo("/api/app/v1/ocurrencias/u/fotos/1", ByteArray(300_000), "image/jpeg")
        assertTrue("Debe llegar, fue $r", r is Api.Respuesta.Bien)
        assertEquals(300_000, (r as Api.Respuesta.Bien).cuerpo.getInt("bytes"))
    }
}
