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
     * Hallazgo 299: cuánto se busca al GPS sin soltarlo, si no respondió en la espera de la vuelta. Un
     * GPS frío (celular recién encendido, o muchas horas bajo techo) necesita hasta un minuto o más de
     * búsqueda SEGUIDA. Antes se pedía rápido solo 18 segundos y después cada 2 minutos: en la calle
     * podía no engancharse nunca, y el centro de control solo veía la aproximada.
     */
    const val BUSQUEDA_MS = 100_000L

    /**
     * Si en esta vuelta toca esa búsqueda larga: en las 3 primeras sin GPS, y después en una de cada 5
     * (cada 10 minutos), para no gastar la batería de quien trabaja bajo techo.
     *
     * @param vueltasSinGps cuántas vueltas seguidas van sin una ubicación del GPS, contando esta
     */
    fun tocaBuscarGps(vueltasSinGps: Int): Boolean = vueltasSinGps in 1..3 || (vueltasSinGps > 0 && vueltasSinGps % 5 == 0)

    /** Cuántas vueltas seguidas van sin GPS. También vuelve a cero cuando la búsqueda larga lo encuentra. */
    fun vueltasSinGps(antes: Int, respondio: Boolean): Int = if (respondio) 0 else antes + 1

    /**
     * Si una ubicación nueva vale la pena guardarla: la primera, o la que llega pasado el 80 % del
     * intervalo desde la última guardada (el GPS a veces entrega varias seguidas).
     */
    fun conviene(ultimaGuardadaRelojMs: Long?, nuevaRelojMs: Long, intervaloSeg: Int): Boolean =
        ultimaGuardadaRelojMs == null || nuevaRelojMs - ultimaGuardadaRelojMs >= intervaloSeg * 800L

    // ------------------------------------------------------------------ la ubicación «de este momento»

    /** De dónde viene una ubicación: del GPS o de la red (antenas y Wi-Fi). */
    enum class Fuente { GPS, RED }

    // ------------------------------------------------------------------ del Wi-Fi al GPS (hallazgo 291)

    /**
     * Con este margen de error (metros) o menos, el servidor toma la ubicación como confiable: es su
     * valor de fábrica («gps.precision_max_m»).
     */
    const val PRECISION_CONFIABLE_M = 50.0

    /**
     * La última ubicación que se guardó para enviar.
     *
     * @param relojMs cuándo se tomó (reloj interno)
     * @param precisionM su margen de error declarado
     * @param cuentaDesdeMs desde cuándo se cuenta el intervalo normal de envío. Es la hora de esta
     *     ubicación, salvo que sea la extra del GPS ([esRelevo]): esa no vuelve a empezar la cuenta,
     *     para que la siguiente salga cuando le toca y no quede un hueco
     */
    data class Guardada(val relojMs: Long, val fuente: Fuente, val precisionM: Double, val cuentaDesdeMs: Long)

    /**
     * Hallazgo 291: la última guardada fue de la red (Wi-Fi o antenas) y ahora el GPS entregó una más
     * nueva. Antes la del GPS se descartaba porque «ya se había guardado una hace poco»: con un GPS
     * que tardaba más de 18 segundos en responder, el centro de control veía la aproximada durante
     * dos minutos, o todo el turno si tardaba así en cada vuelta. Solo hay una por cada una de la
     * red guardada, y nunca al revés. Se ELIGE entre ubicaciones enteras: nada se mueve (regla 2).
     */
    fun esRelevo(ultima: Guardada?, relojMs: Long, fuente: Fuente): Boolean =
        ultima != null && ultima.fuente == Fuente.RED && fuente == Fuente.GPS && relojMs > ultima.relojMs

    /**
     * El mismo caso, cuando lo que se guardó fue una mala del GPS: el agente tocó «Reportar mi llegada»
     * con el GPS recién encendido, salió su primera lectura (más de 50 m de error) y segundos después
     * la ráfaga dio una buena. El límite es fijo a propósito: si bastara con mejorar a la anterior,
     * bajo techo se encadenarían una tras otra. Después de una confiable ya no hay otra.
     */
    private fun mejoraUnaMalaDelGps(ultima: Guardada?, relojMs: Long, fuente: Fuente, precisionM: Double): Boolean =
        ultima != null && ultima.fuente == Fuente.GPS && fuente == Fuente.GPS && relojMs > ultima.relojMs &&
            ultima.precisionM > PRECISION_CONFIABLE_M && precisionM <= PRECISION_CONFIABLE_M

    /**
     * Si con esta ubicación recién llegada empieza un ciclo (y, si es del GPS, su ráfaga). Aquí no se
     * mira el margen de error: la primera de un GPS frío suele ser mala y mejora en la ráfaga.
     */
    fun tocaEscuchar(ultima: Guardada?, relojMs: Long, fuente: Fuente, intervaloSeg: Int): Boolean =
        conviene(ultima?.cuentaDesdeMs, relojMs, intervaloSeg) || esRelevo(ultima, relojMs, fuente)

    /**
     * Si esta ubicación se guarda: porque ya toca ([conviene]), porque es la del GPS que releva a una
     * de la red ([esRelevo]) o porque es la buena que sigue a una mala del GPS. La extra solo vale si el servidor la puede tomar como confiable, o
     * si no es peor que la de la red: así una mala del GPS (bajo techo) no tapa a una buena.
     */
    fun tocaGuardar(ultima: Guardada?, relojMs: Long, fuente: Fuente, precisionM: Double, intervaloSeg: Int): Boolean =
        conviene(ultima?.cuentaDesdeMs, relojMs, intervaloSeg) ||
            (ultima != null && esRelevo(ultima, relojMs, fuente) && precisionM <= maxOf(PRECISION_CONFIABLE_M, ultima.precisionM)) ||
            mejoraUnaMalaDelGps(ultima, relojMs, fuente, precisionM)

    /**
     * Lo que se anota después de guardar una ubicación. Nunca retrocede: si el agente pidió una y,
     * mientras esperaba su turno para salir, ya se guardó otra más nueva, la última sigue siendo esa
     * (si no, la misma del GPS se guardaría dos veces).
     *
     * @param forzada si la pidió el agente («Reportar mi llegada», «Enviar mi reporte»): esa siempre
     *     vuelve a empezar la cuenta, como antes
     */
    fun trasGuardar(
        ultima: Guardada?,
        relojMs: Long,
        fuente: Fuente,
        precisionM: Double,
        intervaloSeg: Int,
        forzada: Boolean,
    ): Guardada {
        if (ultima != null && relojMs < ultima.relojMs) return ultima
        val esLaExtra = !forzada && ultima != null && !conviene(ultima.cuentaDesdeMs, relojMs, intervaloSeg)
        return Guardada(relojMs, fuente, precisionM, if (esLaExtra) ultima.cuentaDesdeMs else relojMs)
    }

    /**
     * Android puede entregar una ubicación que ya tenía, de hasta 30 segundos antes (hallazgo 200).
     * Hasta estos milisegundos antes de pedirla, todavía es «la de este momento».
     */
    const val ANTES_DE_TOCAR_MS = 3_000L

    /** Si esa ubicación se tomó después de pedirla (todo con el reloj interno, en milisegundos). */
    fun esDeDespuesDeTocar(tomadaRelojMs: Long?, alTocarRelojMs: Long): Boolean =
        tomadaRelojMs != null && tomadaRelojMs >= alTocarRelojMs - ANTES_DE_TOCAR_MS

    /**
     * Hallazgo 213: cuál vale como ubicación nueva cuando se pidió al GPS y a la red a la vez. La
     * del GPS, si se tomó después de pedirla; si el GPS no dio una nueva (por ejemplo, bajo techo),
     * la de la red tomada después de pedirla. null si ninguna es nueva. Solo se ELIGE entre lo que
     * entregó el celular: nada se mueve ni se mezcla (regla 2).
     */
    fun nuevaAlTocar(alTocarRelojMs: Long, gpsRelojMs: Long?, redRelojMs: Long?): Fuente? = when {
        esDeDespuesDeTocar(gpsRelojMs, alTocarRelojMs) -> Fuente.GPS
        esDeDespuesDeTocar(redRelojMs, alTocarRelojMs) -> Fuente.RED
        else -> null
    }

    /**
     * La ubicación para marcar la llegada antes de hora: la nueva ([nuevaAlTocar]). Si ninguna es
     * de después de tocar, vale la que el celular entregó (primero la del GPS), como antes: el
     * servidor recibe su hora real y decide con ella (reglas 1 y 4).
     */
    fun paraLaLlegada(alTocarRelojMs: Long, gpsRelojMs: Long?, redRelojMs: Long?): Fuente? =
        nuevaAlTocar(alTocarRelojMs, gpsRelojMs, redRelojMs) ?: when {
            gpsRelojMs != null -> Fuente.GPS
            redRelojMs != null -> Fuente.RED
            else -> null
        }

    /**
     * Hallazgo 213: el agente tocó «Reportar mi llegada» o «Enviar mi reporte» y no llegó ninguna
     * ubicación nueva. Se guarda la más reciente que el celular ya había entregado (del GPS o de la
     * red), si es posterior a la última guardada: antes se quedaba sin guardar una de la red más
     * nueva, y el servidor decidía con una más vieja. null si no hay ninguna posterior.
     */
    fun masRecienteSinGuardar(gpsRelojMs: Long?, redRelojMs: Long?, ultimaGuardadaRelojMs: Long?): Fuente? {
        val fuente = when {
            gpsRelojMs == null && redRelojMs == null -> return null
            redRelojMs == null -> Fuente.GPS
            gpsRelojMs == null -> Fuente.RED
            // Con la misma hora, la del GPS (suele ser la más precisa).
            gpsRelojMs >= redRelojMs -> Fuente.GPS
            else -> Fuente.RED
        }
        val reloj = if (fuente == Fuente.GPS) gpsRelojMs else redRelojMs
        return fuente.takeIf { ultimaGuardadaRelojMs == null || (reloj != null && reloj > ultimaGuardadaRelojMs) }
    }

    /** Lo que se deja libre de la espera total para que la respuesta no se pierda con el corte. */
    private const val MARGEN_DE_LA_ESPERA_MS = 2_000L

    /**
     * Hallazgo 213: cuánto se espera a cada uno (GPS y red) cuando hay una espera total. Siempre
     * menos que el total: si no, al cortarse la espera se perdía también la ubicación de la red que
     * ya había llegado mientras se esperaba al GPS.
     */
    fun esperaDeCadaProveedor(esperaTotalMs: Long): Long =
        (esperaTotalMs - MARGEN_DE_LA_ESPERA_MS).coerceAtLeast(esperaTotalMs / 2).coerceAtLeast(0L)

    // ------------------------------------------------------------------ fin del turno (regla 8)

    /**
     * Hallazgo 216: si ya pasó el fin del turno que la app conoce (con la hora del servidor). Desde
     * ahí no se toma ni se guarda ninguna ubicación más: solo se envía lo guardado antes. Sin fin
     * conocido (0) no se puede saber: decide el servidor en su siguiente respuesta.
     */
    fun pasoElFin(finTurnoMs: Long, ahoraServidorMs: Long): Boolean =
        finTurnoMs > 0 && ahoraServidorMs > finTurnoMs

    // ------------------------------------------------------------------ ráfaga del GPS (hallazgo 217)

    /**
     * Recién encendido, el GPS entrega primero su ubicación menos precisa y mejora en pocos
     * segundos. Por eso, desde la primera ubicación del GPS de cada ciclo se escucha una ráfaga
     * corta, de este tiempo como máximo, y se guarda UNA sola.
     */
    const val RAFAGA_MAXIMA_MS = 8_000L

    /** Durante la ráfaga se pide una ubicación por segundo. */
    const val RAFAGA_CADA_MS = 1_000L

    /** Con este margen de error declarado (metros) o menos ya no hace falta seguir escuchando. */
    const val RAFAGA_BASTA_M = 10.0

    /**
     * Si la ráfaga ya terminó: pasó su tiempo o llegó una ubicación que declara 10 m o menos.
     *
     * @param pasadoMs cuánto pasó desde la primera ubicación del GPS del ciclo
     * @param precisionM el margen de error que declara la que acaba de llegar; null si no lo informa
     */
    fun rafagaTermina(pasadoMs: Long, precisionM: Double?): Boolean =
        pasadoMs >= RAFAGA_MAXIMA_MS || (precisionM != null && precisionM <= RAFAGA_BASTA_M)

    /**
     * Cuál de las ubicaciones de la ráfaga se guarda: la de menor margen de error declarado (con el
     * mismo margen, la más nueva). Devuelve su posición en la lista, en el orden en que llegaron;
     * null si la lista está vacía. Es una ubicación real, tal como la entregó el celular y con su
     * propia hora: nunca se promedia ni se mueve nada (regla 2).
     *
     * @param precisiones el margen de error declarado de cada una; null si no lo informa (cuenta
     *     como la peor)
     */
    fun mejorDeRafaga(precisiones: List<Double?>): Int? {
        var mejor: Int? = null
        var menor = Double.MAX_VALUE
        precisiones.forEachIndexed { i, p ->
            val margen = p?.takeIf { it.isFinite() && it >= 0.0 } ?: Double.MAX_VALUE
            if (mejor == null || margen <= menor) {
                mejor = i
                menor = margen
            }
        }
        return mejor
    }
}
