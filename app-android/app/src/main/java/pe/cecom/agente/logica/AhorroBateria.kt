package pe.cecom.agente.logica

/**
 * Hallazgo 219: el «Ahorro de batería» del celular (muchos lo encienden solos al bajar de 20 %).
 * En algunos de sus modos Android apaga o frena la ubicación cuando la pantalla está apagada: el
 * agente sigue en su puesto, pero el centro de control deja de recibir su ubicación. Aquí solo se
 * decide si hay que avisarlo; no cambia ninguna regla ni toca ningún dato.
 */
object AhorroBateria {

    // Lo que responde Android (PowerManager.getLocationPowerSaveMode, desde Android 9) sobre qué
    // hace el ahorro de batería con la ubicación. La prueba comprueba que son los mismos números.

    /** El ahorro no cambia nada de la ubicación. */
    const val SIN_CAMBIO = 0

    /** Con la pantalla apagada se apaga el GPS. */
    const val GPS_APAGADO_CON_PANTALLA_APAGADA = 1

    /** Con la pantalla apagada se apaga toda la ubicación. */
    const val TODO_APAGADO_CON_PANTALLA_APAGADA = 2

    /** Solo recibe ubicación la app que está a la vista o en primer plano (el envío del turno lo está). */
    const val SOLO_EN_PRIMER_PLANO = 3

    /** Con la pantalla apagada los pedidos de ubicación se frenan. */
    const val PEDIDOS_FRENADOS_CON_PANTALLA_APAGADA = 4

    private val CORTAN = setOf(
        GPS_APAGADO_CON_PANTALLA_APAGADA,
        TODO_APAGADO_CON_PANTALLA_APAGADA,
        PEDIDOS_FRENADOS_CON_PANTALLA_APAGADA,
    )

    /**
     * Si el ahorro de batería puede cortar la ubicación con la pantalla apagada: está encendido Y
     * su modo de ubicación es uno de los tres que la apagan o la frenan. No cuenta «solo en primer
     * plano» ni «sin cambio»: con solo mirar si el ahorro está encendido, la consola marcaría con
     * problema a muchos agentes cuya ubicación sigue llegando.
     *
     * @param modoUbicacion lo que responde Android; null si el celular no lo informa (antes de Android 9)
     */
    fun cortaUbicacion(ahorroEncendido: Boolean, modoUbicacion: Int?): Boolean =
        ahorroEncendido && modoUbicacion != null && modoUbicacion in CORTAN
}
