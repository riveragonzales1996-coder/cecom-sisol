package pe.cecom.agente.logica

/**
 * Con qué tipo de servicio suena la alarma (D286), sin Android: se prueba en la PC. Antes era
 * «reproducción de medios», que Google Play reserva a las apps de música y video.
 */
object TipoAlarma {

    /** Android 14: desde ahí Android comprueba que la app pueda usar el tipo que pide. */
    const val ANDROID_14 = 34

    /** Android 17: desde ahí un servicio corto, si es lo único que la app tiene en marcha, queda mudo. */
    const val ANDROID_17 = 37

    // Los tipos, con los números de Android (ServiceInfo.FOREGROUND_SERVICE_TYPE_*).

    /** El de las alarmas: con «Alarmas y recordatorios» o con la batería sin restricciones. */
    const val DE_ALARMA = 1024

    /** El servicio corto: hasta 3 minutos, sin ningún permiso. La alarma suena 30 segundos. */
    const val CORTO = 2048

    /**
     * Los tipos que se intentan, en orden, hasta que Android acepte uno. Si no acepta ninguno, suena
     * la notificación de alarma.
     *
     * Desde Android 14 el tipo de alarma se rechaza si al agente le faltan las dos cosas: el permiso
     * «Alarmas y recordatorios» y la batería sin restricciones. Con el turno en marcha o la app a la
     * vista, antes sonaba igual: para no perderlo se intenta el servicio corto.
     *
     * @param android la versión de Android del celular (su número de API)
     * @param aLaVistaOEnTurno si la app está en la pantalla o enviando la ubicación del turno. En
     *     Android 17 el servicio corto solo se oye así; si no, es mejor la notificación
     */
    fun intentos(android: Int, aLaVistaOEnTurno: Boolean): List<Int> =
        if (android < ANDROID_14 || (android >= ANDROID_17 && !aLaVistaOEnTurno)) {
            listOf(DE_ALARMA)
        } else {
            listOf(DE_ALARMA, CORTO)
        }
}
