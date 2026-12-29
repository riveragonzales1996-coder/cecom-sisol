package pe.cecom.agente.logica

/**
 * Cuándo deben sonar las alarmas de la app (F2.3): la de cada ronda y la de la confirmación de
 * asistencia. Todo va en milisegundos de la HORA DEL SERVIDOR, contada con el reloj interno del
 * celular (D168): cambiar la hora del celular no las mueve.
 *
 * Qué rondas le tocan y cuándo se abre la confirmación lo dice el servidor; aquí solo se decide
 * cuándo sonar. La app nunca decide si un reporte vale (regla 1).
 */
object Agenda {

    const val MINUTO_MS = 60_000L

    /** La alarma de la ronda vuelve a sonar cada minuto hasta que el agente envíe su reporte. */
    const val REPETIR_RONDA_MS = MINUTO_MS

    /** La de la asistencia, a los 15 minutos y antes de la alerta del centro de control (D200). */
    const val REPETIR_ASISTENCIA_MS = 15 * MINUTO_MS

    /** Cuántas veces suena, como mucho, la de cada turno: el agente está en su casa (D280). */
    const val VECES_ASISTENCIA = 2

    /** Cuánto suena cada vez, si nadie la toca antes. */
    const val SUENA_RONDA_MS = 30_000L
    const val SUENA_ASISTENCIA_MS = 20_000L

    /**
     * Las rondas del turno que le tocan al agente.
     *
     * @param rondas la hora en que se abre cada una
     * @param hechas las que ya tienen su reporte (aceptado, o enviado sin señal: ya respondió)
     * @param hastaMs fin del turno: después no suena nada aunque quede algo guardado
     */
    data class Rondas(val rondas: List<Long>, val toleranciaMs: Long, val hechas: Set<Long>, val hastaMs: Long)

    /** La ronda abierta ahora que todavía no tiene su reporte; null si no hay. */
    fun rondaPendiente(r: Rondas, ahora: Long): Long? =
        r.rondas.sorted().firstOrNull { it <= ahora && ahora < it + r.toleranciaMs && it !in r.hechas && ahora < r.hastaMs }

    /** Hasta cuándo puede reportarse en esa ronda. */
    fun cierre(r: Rondas, ronda: Long): Long = ronda + r.toleranciaMs

    /**
     * Cuándo despertar la próxima vez por las rondas: si hay una pendiente, en el siguiente minuto
     * de esa ronda (o al cerrarse, para quitar el aviso); si no, cuando se abra la siguiente. null
     * si ya no queda ninguna en el turno.
     *
     * Hallazgo 247: los minutos se cuentan desde la hora de la ronda (1, 2, 3…), igual que la
     * asistencia, y no desde «ahora». Esta cuenta se repite cada vez que la app habla con el
     * servidor (cada envío de ubicación): contando desde «ahora», cada envío aplazaba la alarma
     * otro minuto y, con envíos cada 30 segundos, sonaba una sola vez.
     */
    fun proximaRonda(r: Rondas, ahora: Long): Long? {
        rondaPendiente(r, ahora)?.let { ronda ->
            val siguiente = ronda + ((ahora - ronda) / REPETIR_RONDA_MS + 1) * REPETIR_RONDA_MS
            return minOf(siguiente, cierre(r, ronda))
        }
        return r.rondas.filter { it > ahora && it !in r.hechas && it < r.hastaMs }.minOrNull()
    }

    /**
     * La confirmación de asistencia del próximo turno.
     *
     * @param abre desde cuándo puede responder
     * @param alerta cuándo recibe la alerta el centro de control si no respondió: ahí deja de sonar
     * @param inicio cuándo empieza el turno: hasta ahí puede responder (D148)
     * @param sonadas cuántas veces ya sonó para ese turno (D280)
     * @param ultima cuándo empezó a sonar la última vez: la siguiente va 15 minutos después
     */
    data class Asistencia(
        val inicio: Long,
        val abre: Long,
        val alerta: Long,
        val respondida: Boolean,
        val sonadas: Int = 0,
        val ultima: Long = 0L,
    )

    /**
     * Si ahora toca que empiece a sonar: está en su horario, no llegó a sus veces y pasaron 15 minutos
     * desde la anterior (D280). Sin el permiso de alarmas exactas la primera puede llegar tarde: sin
     * esa espera, las dos sonarían casi juntas.
     */
    fun asistenciaToca(a: Asistencia, ahora: Long): Boolean =
        asistenciaSuena(a, ahora) && a.sonadas < VECES_ASISTENCIA &&
            (a.sonadas == 0 || ahora >= a.ultima + REPETIR_ASISTENCIA_MS)

    /**
     * Si ahora puede estar sonando: desde que se abre hasta la alerta, mientras no responda (D200).
     * No mira cuántas veces sonó: si no, la última vez se callaría apenas empieza.
     */
    fun asistenciaSuena(a: Asistencia, ahora: Long): Boolean =
        !a.respondida && ahora >= a.abre && ahora < a.alerta && ahora < a.inicio

    /** Si debe verse el aviso para responder: desde que se abre hasta que empieza el turno. */
    fun asistenciaPendiente(a: Asistencia, ahora: Long): Boolean =
        !a.respondida && ahora >= a.abre && ahora < a.inicio

    /**
     * Cuándo despertar la próxima vez por la asistencia: al abrirse, otra vez a los 15 minutos si es
     * antes de la alerta, y al empezar el turno (para quitar el aviso). null si ya respondió o el
     * turno empezó.
     */
    fun proximaAsistencia(a: Asistencia, ahora: Long): Long? {
        if (a.respondida || ahora >= a.inicio) return null
        // Aunque ya no suene más, despierta al abrirse para volver a mostrar el aviso.
        if (ahora < a.abre) return a.abre
        if (a.sonadas < VECES_ASISTENCIA && ahora < a.alerta) {
            val enSuHora = a.abre + ((ahora - a.abre) / REPETIR_ASISTENCIA_MS + 1) * REPETIR_ASISTENCIA_MS
            val trasLaAnterior = a.ultima + REPETIR_ASISTENCIA_MS
            val siguiente = if (a.sonadas > 0 && trasLaAnterior > ahora) trasLaAnterior else enSuHora
            if (siguiente < a.alerta) return siguiente
        }
        return a.inicio
    }
}
