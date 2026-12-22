package pe.cecom.agente.celular

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.util.Collections
import kotlin.concurrent.thread
import org.json.JSONObject

/**
 * Un servidor de mentira en esta misma máquina, para probar los envíos guardados sin un celular
 * (auditoría de la app, paquete A2): anota cada pedido (ruta y cuerpo) y responde lo que diga
 * [atender]. Con null corta la conexión sin contestar, como cuando se pierde la señal.
 */
internal class ServidorFalso {

    class Pedido(val ruta: String, val texto: String) {
        val json: JSONObject get() = JSONObject(texto)
    }

    class Respuesta(val estado: Int, val cuerpo: String)

    private val puerta = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    val base = "http://127.0.0.1:${puerta.localPort}"
    val pedidos: MutableList<Pedido> = Collections.synchronizedList(mutableListOf())

    /** Lo que responde el servidor a cada pedido. Puede tardar: así se prueba un servidor colgado. */
    @Volatile
    var atender: (Pedido) -> Respuesta? = { null }

    init {
        thread(isDaemon = true) {
            while (!puerta.isClosed) {
                val conexion = try {
                    puerta.accept()
                } catch (e: IOException) {
                    return@thread
                }
                thread(isDaemon = true) {
                    try {
                        conexion.use { c ->
                            val pedido = leer(BufferedInputStream(c.getInputStream()))
                            pedidos.add(pedido)
                            atender(pedido)?.let { r ->
                                val cuerpo = r.cuerpo.toByteArray()
                                c.getOutputStream().apply {
                                    write("HTTP/1.1 ${r.estado} X\r\nContent-Type: application/json\r\nConnection: close\r\n".toByteArray())
                                    write("Content-Length: ${cuerpo.size}\r\n\r\n".toByteArray())
                                    write(cuerpo)
                                    flush()
                                }
                            }
                        }
                    } catch (e: IOException) {
                        // El celular cortó la conexión: no hay a quién responder.
                    }
                }
            }
        }
    }

    /** Las rutas que se pidieron, en orden. */
    fun rutas(): List<String> = synchronized(pedidos) { pedidos.map { it.ruta } }

    private fun leer(entrada: InputStream): Pedido {
        val ruta = linea(entrada).split(" ").getOrElse(1) { "" }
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
        return Pedido(ruta, String(cuerpo, Charsets.UTF_8))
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

/**
 * Una conexión de mentira que responde lo que se le diga, sin red. Hace falta para probar el 401
 * («este celular ya no está registrado»): fuera del celular, Java no deja leer la explicación de un
 * 401 cuando el pedido lleva cuerpo, y la app lo tomaría por un error pasajero.
 *
 * @param falla si se pone, la conexión lanza ese error al usarse (hallazgo 262)
 */
internal class ConexionFalsa(
    private val estado: Int,
    private val cuerpo: String,
    private val falla: RuntimeException? = null,
) : HttpURLConnection(URI("http://prueba.invalid/").toURL()) {

    val enviado = ByteArrayOutputStream()

    override fun connect() {
        falla?.let { throw it }
    }

    override fun disconnect() = Unit

    override fun usingProxy(): Boolean = false

    override fun getOutputStream(): OutputStream {
        falla?.let { throw it }
        return enviado
    }

    override fun getResponseCode(): Int {
        falla?.let { throw it }
        return estado
    }

    override fun getInputStream(): InputStream = cuerpo.byteInputStream()

    override fun getErrorStream(): InputStream = cuerpo.byteInputStream()
}
