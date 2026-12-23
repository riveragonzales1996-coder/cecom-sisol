package pe.cecom.agente.datos

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URISyntaxException
import java.util.Timer
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.schedule
import org.json.JSONException
import org.json.JSONObject
import pe.cecom.agente.logica.Registro
import pe.cecom.agente.logica.Subidas

/**
 * Conversación con el servidor (rutas /api/app/v1, contrato en docs/INFORME_PRUEBAS_F2.md).
 * Cada llamada espera la respuesta: se usa siempre fuera del hilo de la pantalla.
 *
 * @param base dirección del servidor, ya revisada (logica/Validacion.kt)
 * @param secreto el secreto de este celular; null para las rutas que no lo piden
 * @param topeArchivoMs lo más que puede tardar la subida de un archivo (hallazgo 256)
 * @param abrir cómo se abre la conexión con una dirección; solo las pruebas ponen otra cosa, para
 *     ver sin un celular qué pasa cuando Android lanza un error que no es de red (hallazgo 262)
 */
class Api(
    private val base: String,
    private val secreto: String?,
    private val topeArchivoMs: Long = Subidas.TOPE_ARCHIVO_MS,
    private val abrir: (String) -> HttpURLConnection = { URI(it).toURL().openConnection() as HttpURLConnection },
) {

    sealed interface Respuesta {
        data class Bien(val cuerpo: JSONObject) : Respuesta

        /** El servidor respondió, pero no con éxito. La app decide por [codigo] y muestra [mensaje]. */
        data class Rechazo(val estado: Int, val codigo: String, val mensaje: String) : Respuesta

        /** No hubo respuesta (sin señal, servidor apagado, dirección equivocada). */
        data class SinConexion(val detalle: String) : Respuesta
    }

    fun get(ruta: String): Respuesta = pedir("GET", ruta, null)

    fun post(ruta: String, cuerpo: JSONObject): Respuesta =
        pedir("POST", ruta, cuerpo.toString().toByteArray(Charsets.UTF_8), "application/json; charset=utf-8")

    /**
     * Un archivo solo en su envío, por ejemplo una foto de una ocurrencia (F2.4, hallazgo 47).
     *
     * Hallazgo 256: con tope de tiempo total. Los límites de siempre solo cuentan al conectar (10 s)
     * y al esperar la respuesta (20 s): la subida misma no tenía ninguno, y con mala señal una foto
     * podía quedarse subiendo sin fin. Si llega al tope, se corta y cuenta como «sin conexión».
     */
    fun postArchivo(ruta: String, bytes: ByteArray, tipo: String): Respuesta =
        pedir("POST", ruta, bytes, tipo, topeArchivoMs)

    private fun pedir(
        metodo: String,
        ruta: String,
        cuerpo: ByteArray?,
        tipo: String? = null,
        topeMs: Long? = null,
    ): Respuesta {
        val conexion = try {
            abrir(base + ruta)
        } catch (e: IOException) {
            return Respuesta.SinConexion(e.javaClass.simpleName)
        } catch (e: URISyntaxException) {
            return Respuesta.SinConexion(e.javaClass.simpleName)
        } catch (e: RuntimeException) {
            // Una dirección mal formada (IllegalArgumentException) o un error inesperado de Android
            // (hallazgo 262, ver más abajo): nunca cierra la app.
            return Respuesta.SinConexion(e.javaClass.simpleName)
        }
        // El tope total: un temporizador que cierra la conexión desde otro hilo. Lo que estuviera
        // esperando (subir o leer) termina con un error de red.
        val cortada = AtomicBoolean(false)
        val corte = topeMs?.let { tope ->
            Timer("cecom-tope-de-subida", true).apply {
                schedule(tope) {
                    cortada.set(true)
                    try {
                        conexion.disconnect()
                    } catch (e: RuntimeException) {
                        // Ya estaba cerrada: no hay nada que cortar.
                    }
                }
            }
        }
        try {
            conexion.requestMethod = metodo
            conexion.connectTimeout = 10_000
            conexion.readTimeout = 20_000
            conexion.instanceFollowRedirects = false
            conexion.useCaches = false
            conexion.setRequestProperty("Accept", "application/json")
            if (secreto != null) conexion.setRequestProperty("Authorization", "Bearer $secreto")
            if (cuerpo != null) {
                conexion.doOutput = true
                conexion.setRequestProperty("Content-Type", tipo ?: "application/octet-stream")
                conexion.setFixedLengthStreamingMode(cuerpo.size)
                conexion.outputStream.use { it.write(cuerpo) }
                // Si el tope cortó a media subida, no se pide la respuesta: no en todos los equipos
                // la escritura cortada da error, y pedirla abriría otra conexión.
                if (cortada.get()) return Respuesta.SinConexion("TopeDeSubida")
            }
            val estado = conexion.responseCode
            val flujo: InputStream? = if (estado >= 400) conexion.errorStream else conexion.inputStream
            val texto = flujo?.use { leer(it) } ?: ""
            return interpretar(estado, texto)
        } catch (e: IOException) {
            return Respuesta.SinConexion(e.javaClass.simpleName)
        } catch (e: RuntimeException) {
            // Hallazgo 262: al conectarse, Android puede lanzar errores que no son de red (por
            // ejemplo, SecurityException si el sistema le niega la red a la app). Antes solo se
            // atrapaba el del corte del tope, y cualquier otro cerraba la app desde la pantalla,
            // también en plena emergencia. Ahora cuenta como «sin conexión»: quien llama reintenta
            // o le dice al agente que no hay señal. En el detalle queda el nombre del error.
            return Respuesta.SinConexion(e.javaClass.simpleName)
        } finally {
            corte?.cancel()
            conexion.disconnect()
        }
    }

    companion object {
        /** Ninguna respuesta de estas rutas pesa tanto: más que esto se trata como error. */
        private const val MAXIMO_BYTES = 512 * 1024

        fun leer(flujo: InputStream): String {
            val salida = ByteArrayOutputStream()
            val bufer = ByteArray(8192)
            var total = 0
            while (true) {
                val leidos = flujo.read(bufer)
                if (leidos < 0) break
                total += leidos
                if (total > MAXIMO_BYTES) throw IOException("Respuesta demasiado grande")
                salida.write(bufer, 0, leidos)
            }
            return String(salida.toByteArray(), Charsets.UTF_8)
        }

        /** Convierte lo que respondió el servidor en un resultado. Separado para probarlo sin red. */
        fun interpretar(estado: Int, texto: String): Respuesta {
            val json = try {
                if (texto.isBlank()) JSONObject() else JSONObject(texto)
            } catch (e: JSONException) {
                null
            }
            if (estado in 200..299) {
                return if (json != null) {
                    Respuesta.Bien(json)
                } else {
                    Respuesta.Rechazo(estado, "RESPUESTA_INVALIDA", "El servidor envió algo que la app no entiende.")
                }
            }
            val codigo = json?.optString("codigo", "") ?: ""
            // Hallazgo 141: un 401 que el sistema no explica con su código no es «celular sin
            // registro», sino un error del servidor: la app no borra su registro por eso.
            if (Registro.estado(estado, codigo) != estado) {
                return Respuesta.Rechazo(Registro.ESTADO_SIN_EXPLICAR, Registro.CODIGO_SIN_EXPLICAR, "")
            }
            return Respuesta.Rechazo(estado, codigo, json?.optString("mensaje", "") ?: "")
        }
    }
}
