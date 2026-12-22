package pe.cecom.agente.logica

import java.time.Instant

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

    /** Cuánto se espera una ubicación nueva, en total (la emergencia ya salió antes). */
    const val ESPERA_UBICACION_MS = 30_000L

    /** Lo que se deja libre de esa espera para que la respuesta no se pierda con el corte. */
    private const val MARGEN_DE_LA_ESPERA_MS = 2_000L

    /**
     * Hallazgo 215: cuánto se espera al GPS. Cuando también se le pregunta a la red, dos tercios
     * del total (20 de los 30 segundos): bajo techo el GPS no responde, y si se le esperaba todo el
     * tiempo, el corte se llevaba también la ubicación de la red que ya había llegado. Sin red a
     * quien preguntar, casi todo el total.
     */
    fun esperaDelGpsMs(totalMs: Long, tambienLaRed: Boolean): Long =
        if (tambienLaRed) totalMs * 2 / 3 else esperaDeLaRedMs(totalMs)

    /** Hallazgo 215: cuánto se espera a la red: casi todo el total, pero siempre menos. */
    fun esperaDeLaRedMs(totalMs: Long): Long =
        (totalMs - MARGEN_DE_LA_ESPERA_MS).coerceAtLeast(totalMs / 2).coerceAtLeast(0L)

    /** Sin señal se reintenta cada 5 segundos mientras la pantalla está abierta. */
    const val REINTENTO_MS = 5_000L

    /**
     * Una emergencia que no pudo salir se sigue intentando sola hasta 30 minutos. Después ya no:
     * llegaría como si fuera nueva y confundiría al centro de control; el agente debe llamar.
     */
    const val VENCE_MS = 30 * 60_000L

    /**
     * Margen del aviso de que NO salió (hallazgo 194): un envío que empezó justo antes de los 30
     * minutos puede tardar 30 segundos en saber si llegó (10 para conectar y 20 para la respuesta).
     */
    const val MARGEN_AVISO_MS = 45_000L

    /** Mientras espera que la atiendan, con la app abierta, pregunta cada 20 segundos (D205). */
    const val CONSULTA_MS = 20_000L

    /** Si llega una ubicación nueva, se envía solo si es mejor que la que ya salió. */
    fun mejor(precisionEnviada: Double?, precisionNueva: Double): Boolean =
        precisionEnviada == null || precisionNueva < precisionEnviada

    /**
     * Si la ubicación nueva reemplaza a la que ya salió (o a la guardada): es mejor, o la otra quedó
     * de una pulsación anterior. Esa puede tener media hora y el agente pudo moverse (hallazgo 201).
     * En una misma pulsación, entre las dos nunca pasan más de esos 2 minutos y medio.
     */
    fun reemplaza(precisionAntes: Double?, horaAntesMs: Long?, precisionNueva: Double, horaNuevaMs: Long): Boolean =
        mejor(precisionAntes, precisionNueva) ||
            (horaAntesMs != null && horaNuevaMs - horaAntesMs > UBICACION_RAPIDA_MS + ESPERA_UBICACION_MS)

    /**
     * Lo que dice la pantalla de su ubicación. Mientras la emergencia no llega al servidor (por
     * ejemplo, sin señal), la ubicación todavía no se envió: «irá con la emergencia» (falla vista en
     * la prueba del usuario el 10/12: decía «se envió» sin señal).
     */
    fun textoUbicacion(precisionM: Double, enviada: Boolean): String {
        val precision = "precisión ±${Math.round(precisionM)} m"
        return if (enviada) "Tu ubicación se envió ($precision)." else "Tu ubicación irá con la emergencia ($precision)."
    }

    /**
     * Lo que se le dice al agente cuando él elige si va su ubicación (D204). Hallazgo 230: «No
     * aceptaste el aviso» solo si de verdad respondió que no. Si la app todavía no pudo leer su
     * respuesta (se abrió sin conexión) o le falta responder un aviso nuevo, el texto no lo afirma.
     *
     * @param respuestaAviso su respuesta al aviso de ubicación según el servidor; null si no se sabe
     */
    fun textoElige(respuestaAviso: String?): String = when (respuestaAviso) {
        RespuestaAviso.ACEPTO ->
            "Estás fuera de tu turno: tú eliges si va tu ubicación de este momento. Es solo esta vez, no un rastreo."
        RespuestaAviso.NO_ACEPTO ->
            "No aceptaste el aviso de ubicación: tú eliges si va tu ubicación de este momento. Es solo esta vez, no un rastreo."
        else -> "Tú eliges si va tu ubicación de este momento. Es solo esta vez, no un rastreo."
    }

    /** Lo que contesta el servidor cuando el celular pasó su tope de pedidos por minuto. */
    const val ESPERA_UN_MINUTO = "DEMASIADAS_PETICIONES"

    /** La sexta emergencia en 10 minutos (D206): el único «espera» que es un rechazo. */
    const val DEMASIADAS_EMERGENCIAS = "DEMASIADAS_EMERGENCIAS"

    /**
     * Si con esta respuesta la emergencia (o su ubicación mejor) se sigue intentando en vez de darse
     * por rechazada: el servidor está ocupado (500 o más) o pidió esperar (429). Revisión de la F2:
     * antes, ese «espera» la daba por rechazada y la emergencia no llegaba. Hallazgo 188: cualquier
     * 429 es «espera» (también el tope por conexión, que comparten los celulares de una misma red),
     * salvo la sexta emergencia en 10 minutos (D206), que sí es un rechazo: el agente ve «Si sigues
     * en peligro, llama a la central».
     */
    fun seReintenta(estado: Int, codigo: String): Boolean =
        estado >= 500 || (estado == 429 && codigo != DEMASIADAS_EMERGENCIAS)

    /**
     * Hallazgo 261: si esa respuesta del servidor confirma que el centro de control tiene la
     * emergencia. Solo sus dos códigos de éxito: RECIBIDA y YA_LA_TIENEN (tenía otra sin atender).
     * Una respuesta sin código (vacía, o de un equipo intermedio de la red) NO es una confirmación:
     * antes bastaba cualquier respuesta 200 y la app decía «recibida» por su cuenta.
     */
    fun confirmada(codigo: String?): Boolean = codigo == "RECIBIDA" || codigo == "YA_LA_TIENEN"

    private const val SEPARADOR = " · "

    /**
     * El texto de una emergencia que lleva también lo de la anterior, porque esa todavía no salió
     * (hallazgos 193 y 201). Primero lo que el agente acaba de escribir, para que nunca sea eso lo
     * que se corta; después, a qué hora pulsó antes y lo que escribió entonces.
     */
    fun textoJunto(nuevo: String?, anterior: String?, horaAnterior: String, maximo: Int): String =
        (listOfNotNull(nuevo, "Pulsó también a las $horaAnterior") + anterior.orEmpty().split(SEPARADOR))
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(SEPARADOR)
            .take(maximo)

    /** Lo que pueden diferir la hora que el celular calcula del servidor y la del servidor. */
    private const val TOLERANCIA_S = 120L

    /**
     * Si el centro de control atendió ESTA emergencia. No cuenta lo que atendió antes de que el
     * agente la enviara, ni mientras todavía no le llegó (hallazgo 206: con otra atendida hacía
     * menos de dos minutos y sin señal, la pantalla decía «Atendida» de una que no había salido).
     *
     * @param recibida si el centro de control ya tiene esta emergencia
     * @param atendidaEn cuándo atendió la última que el celular conoce (null: no está atendida)
     * @param atendidaAntes la atención que el celular ya conocía cuando el agente pulsó: es de otra
     * @param desde cuándo pulsó (hora del servidor)
     */
    fun atendida(recibida: Boolean, atendidaEn: Instant?, atendidaAntes: Instant?, desde: Instant): Boolean =
        recibida && atendidaEn != null && atendidaEn != atendidaAntes && !atendidaEn.isBefore(desde.minusSeconds(TOLERANCIA_S))

    /**
     * Cuándo pulsó el agente, para [atendida]: con la hora del servidor siempre que se pueda.
     *
     * Segunda revisión de la auditoría (sobre el hallazgo 230): la emergencia enviada desde «Sin
     * conexión» sale antes de leer el inicio, sin la hora del servidor en memoria. Antes se tomaba
     * ahí la hora del celular: con el celular adelantado, lo que el centro de control atendía
     * después quedaba «antes» de la pulsación y la pantalla no pasaba nunca a «Atendida». Ahora se
     * usa primero la hora del servidor que el celular guardó en su última respuesta, contada con
     * su reloj interno (D168); la hora del celular, solo si tampoco hay esa.
     *
     * @param enMemoria la hora del servidor que lleva la pantalla (null: todavía no leyó el inicio)
     * @param guardadaMs la hora del servidor contada desde su última respuesta guardada (null: no
     *     hay, o el celular se reinició desde entonces)
     * @param celular la hora del celular
     */
    fun desde(enMemoria: Instant?, guardadaMs: Long?, celular: Instant): Instant =
        enMemoria ?: guardadaMs?.let(Instant::ofEpochMilli) ?: celular

    /** Si la emergencia guardada todavía vale la pena enviarla. */
    fun vigente(creadaMs: Long, ahoraMs: Long): Boolean = vigenteConEdad(ahoraMs - creadaMs)

    /** Si una emergencia guardada hace [edadMs] todavía vale la pena enviarla. */
    fun vigenteConEdad(edadMs: Long): Boolean = edadMs in 0..VENCE_MS

    /**
     * Cuánto lleva guardada una emergencia (hallazgo 186). Si el celular no se reinició desde que se
     * guardó, se mide con su reloj interno: un cambio de la hora del celular (por ejemplo, la que
     * corrige la red al volver la señal) no la hace vencer ni la deja vigente de más. Si se reinició
     * (o es una guardada por una versión anterior de la app), con la hora del celular.
     */
    fun edadMs(creadaMs: Long, ahoraMs: Long, relojCreadaMs: Long?, relojAhoraMs: Long, mismoArranque: Boolean): Long =
        if (relojCreadaMs != null && mismoArranque) relojAhoraMs - relojCreadaMs else ahoraMs - creadaMs

    /**
     * Cuánto falta para la alarma que le avisa al agente que su emergencia, guardada hace [edadMs],
     * NO salió (hallazgo 194). Suena siempre cuando ya venció: antes todavía se está intentando.
     */
    fun esperaDelAvisoMs(edadMs: Long): Long = (VENCE_MS - edadMs).coerceIn(0L, VENCE_MS) + MARGEN_AVISO_MS
}
