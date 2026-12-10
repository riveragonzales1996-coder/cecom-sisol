package pe.cecom.agente.logica

/**
 * Reglas de la emergencia en el celular (F2.4). La emergencia nunca se rechaza por estar fuera de
 * turno ni por no haber aceptado el aviso de ubicación (D154, D173): lo único que cambia es la
 * ubicación (D204).
 */
object EmergenciaReglas {

    /** Qué pasa con la ubicación de ese momento. */
    enum class Ubicacion {
        /** En su turno, con el aviso aceptado: va sola. */
        AUTOMATICA,

        /** Fuera de turno (o sin el aviso aceptado): el agente elige al enviarla, solo esa vez. */
        ELIGE,

        /** El celular no tiene permiso de ubicación: va sin ella. */
        SIN_PERMISO,
    }

    fun ubicacion(enTurno: Boolean, avisoAceptado: Boolean, permiso: Boolean): Ubicacion = when {
        !permiso -> Ubicacion.SIN_PERMISO
        enTurno && avisoAceptado -> Ubicacion.AUTOMATICA
        else -> Ubicacion.ELIGE
    }

    /** Una ubicación que el celular ya conoce sirve para salir enseguida si es así de reciente. */
    const val UBICACION_RAPIDA_MS = 2 * 60_000L

    /** Cuánto se espera al GPS para una ubicación nueva (la emergencia ya salió antes). */
    const val ESPERA_UBICACION_MS = 30_000L

    /** Sin señal se reintenta cada 5 segundos mientras la pantalla está abierta. */
    const val REINTENTO_MS = 5_000L

    /**
     * Una emergencia que no pudo salir se sigue intentando sola hasta 30 minutos. Después ya no:
     * llegaría como si fuera nueva y confundiría al centro de control; el agente debe llamar.
     */
    const val VENCE_MS = 30 * 60_000L

    /** Mientras espera que la atiendan, con la app abierta, pregunta cada 20 segundos (D205). */
    const val CONSULTA_MS = 20_000L

    /** Si llega una ubicación nueva, se envía solo si es mejor que la que ya salió. */
    fun mejor(precisionEnviada: Double?, precisionNueva: Double): Boolean =
        precisionEnviada == null || precisionNueva < precisionEnviada

    /**
     * Lo que dice la pantalla de su ubicación. Mientras la emergencia no llega al servidor (por
     * ejemplo, sin señal), la ubicación todavía no se envió: «irá con la emergencia» (falla vista en
     * la prueba del usuario el 10/12: decía «se envió» sin señal).
     */
    fun textoUbicacion(precisionM: Double, enviada: Boolean): String {
        val precision = "precisión ±${Math.round(precisionM)} m"
        return if (enviada) "Tu ubicación se envió ($precision)." else "Tu ubicación irá con la emergencia ($precision)."
    }

    /** Lo que contesta el servidor cuando el celular pasó su tope de pedidos por minuto. */
    const val ESPERA_UN_MINUTO = "DEMASIADAS_PETICIONES"

    /**
     * Si con esta respuesta la emergencia (o su ubicación mejor) se sigue intentando en vez de darse
     * por rechazada: el servidor está ocupado (500 o más) o pidió esperar un minuto (el tope de
     * pedidos por minuto del celular). Revisión de la F2: antes, ese «espera» la daba por rechazada y
     * la emergencia no llegaba. La sexta emergencia en 10 minutos (D206) sí es un rechazo: el agente
     * ve «Si sigues en peligro, llama a la central».
     */
    fun seReintenta(estado: Int, codigo: String): Boolean =
        estado >= 500 || (estado == 429 && codigo == ESPERA_UN_MINUTO)

    /** Si la emergencia guardada todavía vale la pena enviarla. */
    fun vigente(creadaMs: Long, ahoraMs: Long): Boolean = ahoraMs - creadaMs in 0..VENCE_MS
}
