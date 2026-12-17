package pe.cecom.agente.logica

/**
 * Una ubicación tomada en el turno que todavía no llegó al servidor (envío sin señal, D168).
 *
 * @param horaCelularMs la hora que dice el celular al tomarla (se envía tal cual, regla 4)
 * @param relojInternoMs el reloj interno (SystemClock.elapsedRealtime) al tomarla: con él el
 *     servidor sabe cuánto tiempo pasó, aunque alguien cambie la hora del celular
 * @param arranque número de arranque del celular al tomarla; si el celular se reinició, el reloj
 *     interno empezó de cero y la edad ya no se puede medir
 */
data class Pendiente(
    val uuid: String,
    val latitud: Double,
    val longitud: Double,
    val precision: Double,
    val bateria: Int?,
    val horaCelularMs: Long,
    val relojInternoMs: Long,
    val arranque: Int?,
    val secuencia: Int,
    val simulada: Boolean,
    val proveedor: String?,
)

/** Reglas del envío de ubicaciones, sin Android: se prueban en la PC. */
object Cola {

    /** Como máximo se envían estas ubicaciones por vez (el servidor no acepta más). */
    const val MAXIMO_POR_ENVIO = 50

    /** Lo que el celular guarda sin señal: unas 66 horas a una ubicación cada 2 minutos. */
    const val MAXIMO_GUARDADAS = 2000

    /** Lo guardado de más de un día ya no se envía (el servidor tampoco acepta edades mayores). */
    const val EDAD_MAXIMA_MS = 24L * 60 * 60 * 1000

    const val INTERVALO_POR_DEFECTO_SEG = 120
    private const val INTERVALO_MINIMO_SEG = 30
    private const val INTERVALO_MAXIMO_SEG = 240

    /**
     * Cuánto tiempo pasó desde que se tomó la ubicación, medido con el reloj interno. null si no se
     * puede saber con certeza (el celular se reinició, o falta el número de arranque).
     */
    fun edadMs(p: Pendiente, relojInternoAhoraMs: Long, arranqueAhora: Int?): Long? {
        if (p.arranque == null || arranqueAhora == null || p.arranque != arranqueAhora) return null
        val edad = relojInternoAhoraMs - p.relojInternoMs
        if (edad < 0 || edad > EDAD_MAXIMA_MS) return null
        return edad
    }

    /**
     * Las más antiguas primero, hasta el máximo por envío. El orden es el de la [Pendiente.secuencia]
     * (el reloj interno vuelve a cero si el celular se reinicia).
     */
    fun lote(pendientes: List<Pendiente>): List<Pendiente> =
        pendientes.sortedBy { it.secuencia }.take(MAXIMO_POR_ENVIO)

    /**
     * Las que ya no tiene sentido enviar: tomadas hace más de un día (por el reloj interno si el
     * celular no se reinició; si no, por la hora del celular).
     */
    fun vencidas(
        pendientes: List<Pendiente>,
        relojInternoAhoraMs: Long,
        arranqueAhora: Int?,
        horaCelularAhoraMs: Long,
    ): List<Pendiente> = pendientes.filter { p ->
        val edad = edadMs(p, relojInternoAhoraMs, arranqueAhora)
        if (edad != null) {
            false
        } else if (p.arranque != null && p.arranque == arranqueAhora) {
            true // mismo arranque y edad fuera de rango: más de un día
        } else {
            horaCelularAhoraMs - p.horaCelularMs > EDAD_MAXIMA_MS
        }
    }

    /** La precisión más grande que acepta el servidor (metros). */
    const val PRECISION_MAXIMA_M = 100_000.0

    /**
     * Si los números de una ubicación tienen sentido (los mismos límites que el servidor). Una que
     * no los cumple no se guarda: nunca se corrige ni se mueve (regla 2).
     */
    fun valida(latitud: Double, longitud: Double, precisionM: Double): Boolean =
        latitud.isFinite() && longitud.isFinite() && precisionM.isFinite() &&
            latitud in -90.0..90.0 && longitud in -180.0..180.0 && precisionM in 0.0..PRECISION_MAXIMA_M

    /** Cada cuántos segundos enviar: lo dice el servidor, siempre entre 30 y 240 (D168). */
    fun intervaloSeg(delServidor: Int?): Int =
        (delServidor ?: INTERVALO_POR_DEFECTO_SEG).coerceIn(INTERVALO_MINIMO_SEG, INTERVALO_MAXIMO_SEG)

    /**
     * D228: lo que se envía tiene que ser de este momento. Si la última ubicación del GPS tiene más
     * de esto, antes de enviar se pide una nueva.
     */
    const val FRESCA_MAXIMA_MS = 30_000L

    /** D228: cuánto se espera esa ubicación nueva (bajo techo el GPS puede no responder). */
    const val ESPERA_FRESCA_MS = 20_000L

    /** D228: si hay que pedir una ubicación de este momento antes de enviar. */
    fun necesitaFresca(edadGpsMs: Long?): Boolean = edadGpsMs == null || edadGpsMs > FRESCA_MAXIMA_MS

    /**
     * D244: cuánto esperar una ubicación nueva al tocar «Enviar mi reporte». Si la del GPS ya es de
     * este momento (D228), no se espera nada: antes se esperaba siempre y la pantalla parecía
     * trabada. Si no, se espera lo de siempre.
     */
    fun esperaAntesDelReporte(edadGpsMs: Long?, esperaMs: Long): Long =
        if (necesitaFresca(edadGpsMs)) esperaMs.coerceAtLeast(0L) else 0L

    /** D244: los segundos que faltan de esa espera, para decírselo al agente (nunca menos de 0). */
    fun segundosQueFaltan(esperaMs: Long, pasadoMs: Long): Int =
        ((esperaMs - pasadoMs.coerceAtLeast(0L) + 999L) / 1000L).coerceAtLeast(0L).toInt()

    /**
     * Si una ubicación nueva vale la pena guardarla: la primera, o la que llega pasado el 80 % del
     * intervalo desde la última guardada (el GPS a veces entrega varias seguidas).
     */
    fun conviene(ultimaGuardadaRelojMs: Long?, nuevaRelojMs: Long, intervaloSeg: Int): Boolean =
        ultimaGuardadaRelojMs == null || nuevaRelojMs - ultimaGuardadaRelojMs >= intervaloSeg * 800L
}
