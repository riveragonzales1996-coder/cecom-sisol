package pe.cecom.agente.logica

/**
 * Lo que la app está haciendo porque el agente tocó un botón (hallazgos 236 y 245). Mientras hay
 * una tarea en curso los demás botones quedan apagados, como siempre; lo que cambia es el texto:
 * antes TODOS los botones mostraban su texto de avance con cualquier tarea, y el de la ronda decía
 * «Enviando tu reporte…» cuando en realidad se subía una ocurrencia o se tocó «Actualizar».
 */
enum class Tarea {
    /** Probar la dirección del servidor (solo la versión de depuración). */
    SERVIDOR,
    ACTIVAR,

    /** «Actualizar» del inicio. */
    ACTUALIZAR,

    /** «Reportar mi llegada». */
    LLEGADA,

    /** «Enviar relevo de equipos». */
    EQUIPOS,

    /** «Enviar mi reporte» de la ronda. */
    REPORTE,

    /** «Sí, asistiré» y «No asistiré». */
    ASISTENCIA,

    /** Achicar y guardar la foto que dejó la cámara. */
    FOTO,

    /** Guardar la ocurrencia en el celular (la subida ya no cuenta: sigue sola). */
    OCURRENCIA,

    /** Leer «Mi semana» o «Mis horas». */
    CONSULTA,

    /** Responder el aviso de uso de la ubicación. */
    AVISO,

    /** Quitar la cuenta del celular. */
    SALIR,
}

object Tareas {

    /**
     * El texto de un botón. El de avance («Enviando tu reporte…») solo si lo que está en curso es
     * LO SUYO; con cualquier otra tarea, o sin ninguna, su texto normal (el botón queda apagado
     * aparte, mientras haya alguna tarea).
     *
     * @param enCurso la tarea que la app está haciendo ahora; null si ninguna
     * @param propia la tarea que empieza este botón
     */
    fun texto(enCurso: Tarea?, propia: Tarea, normal: String, avance: String): String =
        if (enCurso == propia) avance else normal
}
