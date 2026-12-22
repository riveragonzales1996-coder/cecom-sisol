package pe.cecom.agente.celular

import android.content.Context
import android.os.SystemClock
import pe.cecom.agente.datos.Api
import pe.cecom.agente.datos.ColaDeEnvio
import pe.cecom.agente.datos.Modelos
import pe.cecom.agente.datos.RespuestaEnvio
import pe.cecom.agente.logica.Cola

/**
 * Envío de la cola de ubicaciones al servidor, por lotes y tal como están guardadas (regla 2: nada
 * se mueve ni se corrige; cada una va con su hora real, regla 4). Aquí no se toma ninguna ubicación.
 *
 * Hallazgo 258: lo comparten el envío del turno ([ServicioTurno]) y, fuera del turno, el refresco
 * ([Refresco]). Antes solo el turno vaciaba la cola: si el turno terminaba con una ubicación sin
 * enviar, ahí se quedaba, y los reportes guardados esperaban detrás de ella hasta vencer.
 */
object EnvioDeUbicaciones {

    private const val RUTA_LECTURAS = "/api/app/v1/lecturas"

    /** Como máximo estos lotes por vez (500 ubicaciones): lo demás sale en la vuelta siguiente. */
    private const val MAXIMO_DE_LOTES = 10

    /**
     * Un lote a la vez en toda la app: el turno y el refresco nunca envían las mismas ubicaciones al
     * mismo tiempo. La pantalla no usa este candado.
     */
    private val candado = Any()

    sealed interface Salida {
        data class Bien(val respuesta: RespuestaEnvio) : Salida

        data object SinSenal : Salida

        /** Falta que el agente responda un aviso nuevo: se termina y se conserva lo guardado. */
        data object Terminar : Salida

        /** El servidor ya no reconoce este celular (bloqueado o con otro celular activo). */
        data object SinRegistro : Salida
    }

    /**
     * Hallazgo 258: fuera del turno nadie vaciaba la cola de ubicaciones. Si el turno terminaba con
     * una sin enviar (la última ronda sin señal), los reportes guardados esperaban detrás de ella
     * hasta el turno siguiente, y al día se descartaban. Ahora el refresco, si el envío del turno no
     * está funcionando, quita las vencidas con la misma regla de la vuelta ([Cola.vencidas]) y envía
     * el resto tal como está. NO se toma ninguna ubicación nueva: son las del turno, con su hora real
     * (reglas 2, 4 y 8). Si el envío del turno está funcionando, lo hace él.
     *
     * @param turnoActivo si el envío del turno está funcionando (las pruebas ponen el suyo)
     * @return false si el servidor ya no reconoce este celular (401)
     */
    fun enviarFueraDelTurno(
        c: Context,
        cola: ColaDeEnvio,
        base: String,
        secreto: String,
        turnoActivo: () -> Boolean = { ServicioTurno.activo },
    ): Boolean {
        if (turnoActivo()) return true
        val vencidas = Cola.vencidas(cola.todas(), SystemClock.elapsedRealtime(), Celular.arranque(c), System.currentTimeMillis())
        cola.quitar(vencidas.map { it.uuid })
        if (cola.todas().isEmpty()) return true
        // Si el turno empieza mientras tanto, el refresco se aparta y sigue el envío del turno.
        return enviar(c, cola, base, secreto, sigue = { !turnoActivo() }) != Salida.SinRegistro
    }

    /**
     * Envía lo guardado, por lotes, con el estado del celular. Sin nada guardado, solo el estado.
     *
     * @param sigue se pregunta antes de cada lote; con false se deja ahí (el refresco lo usa para
     *     apartarse apenas empieza el envío del turno)
     * @param alLlegar lo que hace quien llama con cada respuesta buena del servidor
     */
    fun enviar(
        c: Context,
        cola: ColaDeEnvio,
        base: String,
        secreto: String,
        sigue: () -> Boolean = { true },
        alLlegar: (RespuestaEnvio) -> Unit = {},
    ): Salida {
        val api = Api(base, secreto)
        var ultima: RespuestaEnvio? = null
        repeat(MAXIMO_DE_LOTES) {
            if (!sigue()) return ultima?.let { Salida.Bien(it) } ?: Salida.SinSenal
            // El lote se lee, se envía y se quita con el candado tomado: quien venga detrás lee la
            // cola ya sin lo que llegó.
            val (datos, enviadas) = synchronized(candado) {
                val relojAhora = SystemClock.elapsedRealtime()
                val arranque = Celular.arranque(c)
                val lote = Cola.lote(cola.todas())
                val cuerpo = Modelos.cuerpoLecturas(lote, { Cola.edadMs(it, relojAhora, arranque) }, Celular.estado(c))
                when (val r = api.post(RUTA_LECTURAS, cuerpo)) {
                    is Api.Respuesta.Bien -> {
                        val datos = Modelos.respuestaEnvio(r.cuerpo) ?: return Salida.SinSenal
                        cola.quitar(lote.map { it.uuid })
                        Pair(datos, lote.size)
                    }
                    is Api.Respuesta.Rechazo -> when {
                        r.estado == 401 -> return Salida.SinRegistro
                        r.codigo == "AVISO_PENDIENTE" -> return Salida.Terminar
                        // El servidor no acepta ese lote: reenviarlo no lo arreglaría.
                        r.estado == 400 && lote.isNotEmpty() -> {
                            cola.quitar(lote.map { it.uuid })
                            return ultima?.let { Salida.Bien(it) } ?: Salida.SinSenal
                        }
                        else -> return Salida.SinSenal
                    }
                    is Api.Respuesta.SinConexion -> return Salida.SinSenal
                }
            }
            alLlegar(datos)
            ultima = datos
            if (enviadas < Cola.MAXIMO_POR_ENVIO) return Salida.Bien(datos)
        }
        return ultima?.let { Salida.Bien(it) } ?: Salida.SinSenal
    }
}
