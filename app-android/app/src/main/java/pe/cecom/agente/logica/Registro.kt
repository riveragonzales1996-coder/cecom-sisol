package pe.cecom.agente.logica

/**
 * Cuándo la app da por perdido el registro de este celular (auditoría del 13/12, hallazgo 141).
 *
 * La app borra su registro cuando el servidor responde 401: «ya no reconozco este celular». Pero
 * un 401 solo vale si lo explica el propio sistema CECOM, con uno de sus códigos. Un 401 sin
 * explicación (un error interno del servidor mal informado, una versión antigua del servidor, un
 * equipo intermedio de la red) NO significa que el celular dejó de estar registrado: se trata
 * como un error pasajero del servidor, y el agente no tiene que pedir un código nuevo.
 */
object Registro {

    /** El servidor no conoce el secreto de este celular. */
    const val SIN_REGISTRO = "SIN_REGISTRO"

    /** El celular estuvo registrado y ya no lo está (bloqueado, vencido o con otro celular activo). */
    const val CELULAR_BLOQUEADO = "CELULAR_BLOQUEADO"

    /** El 401 de «activar»: el DNI o el código no son correctos. No hay registro que perder. */
    const val ACTIVACION_RECHAZADA = "ACTIVACION_RECHAZADA"

    /** Como se trata un 401 sin explicación: un error del servidor, que se reintenta después. */
    const val ESTADO_SIN_EXPLICAR = 503

    const val CODIGO_SIN_EXPLICAR = "RESPUESTA_SIN_EXPLICAR"

    /** Si un 401 con ese código lo dijo el sistema CECOM (y por eso se le cree). */
    fun explicado(codigo: String): Boolean =
        codigo == SIN_REGISTRO || codigo == CELULAR_BLOQUEADO || codigo == ACTIVACION_RECHAZADA

    /** El estado con que la app debe tratar la respuesta: el mismo, salvo un 401 sin explicar. */
    fun estado(estado: Int, codigo: String): Int =
        if (estado == 401 && !explicado(codigo)) ESTADO_SIN_EXPLICAR else estado

    // ------------------------------------------------------------------ leer el secreto guardado
    //
    // Hallazgos 231 y 254: el secreto se guarda cifrado con una llave del propio celular. Leerlo
    // puede fallar un instante (el almacén de llaves de Android no responde) sin que se haya perdido
    // nada. Antes, UNA sola falla borraba el registro, la cola de ubicaciones y los reportes,
    // ocurrencias y emergencia guardados. Ahora se reintenta, y solo se pide activar de nuevo cuando
    // de verdad ya no se puede leer.

    /** Cuántas veces se intenta leer el secreto antes de rendirse por esta vez. */
    const val INTENTOS_DE_LECTURA = 3

    /** La pausa entre un intento y el siguiente. */
    const val PAUSA_ENTRE_LECTURAS_MS = 300L

    /**
     * Si la falla no es de las definitivas, se pide activar de nuevo recién a la tercera apertura
     * seguida de la app sin poder leer: así una llave que quedó rota de verdad no deja al agente sin
     * salida, y una falla pasajera no le borra nada.
     */
    const val APERTURAS_SIN_LEER = 3

    /**
     * Cuánto tiempo seguido el envío del turno sigue intentando leer el secreto; después se detiene.
     * Es un tiempo y no un número de vueltas: además de las vueltas de cada minuto hay otras que
     * piden el GPS o la pantalla, y con ellas un número se agotaría en segundos.
     */
    const val TOPE_SIN_LEER_MS = 10L * 60 * 1000

    /**
     * Lee con reintentos: vuelve a intentar mientras el resultado sea «no se pudo ahora», hasta
     * [intentos] veces, con una pausa entre una y otra.
     *
     * @param noSePudo si ese resultado es una falla pasajera (las definitivas no se reintentan)
     */
    fun <T> leerConReintentos(intentos: Int, pausa: () -> Unit, noSePudo: (T) -> Boolean, leer: () -> T): T {
        var resultado = leer()
        var hechos = 1
        while (noSePudo(resultado) && hechos < intentos) {
            pausa()
            resultado = leer()
            hechos++
        }
        return resultado
    }

    /** Qué hace la pantalla cuando no pudo leer el secreto. */
    enum class SinLeer {
        /** Decirle al agente que no se pudo, sin borrar nada: se puede volver a intentar. */
        AVISAR,

        /** Ya no se puede leer: se borra el registro y se pide un código nuevo. */
        PEDIR_ACTIVAR,
    }

    /**
     * Solo al abrir la app se da el registro por perdido, y solo si la falla es definitiva (la llave
     * ya no existe, o lo guardado no corresponde a la llave) o si ya van [APERTURAS_SIN_LEER]
     * aperturas seguidas sin poder leer. Desde un botón o un refresco nunca se borra nada.
     *
     * @param perdido la falla es de las definitivas
     * @param alAbrir es la lectura de cuando se abre la app (no un botón ni un refresco)
     * @param aperturasSinLeer cuántas aperturas seguidas van sin poder leer, contando esta
     */
    fun alNoLeer(perdido: Boolean, alAbrir: Boolean, aperturasSinLeer: Int): SinLeer =
        if (alAbrir && (perdido || aperturasSinLeer >= APERTURAS_SIN_LEER)) SinLeer.PEDIR_ACTIVAR else SinLeer.AVISAR

    /**
     * El envío del turno no pudo leer el secreto en esta vuelta (falla pasajera): espera [esperaMs] y
     * lo vuelve a intentar, en vez de cerrarse. null (detenerse) solo si ya lleva más de
     * [TOPE_SIN_LEER_MS] sin lograrlo, para no quedar dando vueltas sin fin con el celular despierto.
     *
     * @param sinLeerMs cuánto hace que no se puede leer (0 en la primera falla)
     */
    fun esperaSinLeer(sinLeerMs: Long, esperaMs: Long): Long? =
        if (sinLeerMs > TOPE_SIN_LEER_MS) null else esperaMs
}
