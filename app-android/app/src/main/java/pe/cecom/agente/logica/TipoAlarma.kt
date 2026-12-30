package pe.cecom.agente.logica

/**
 * Con qué tipo de servicio suena la alarma (D286), sin Android: se prueba en la PC. Antes era
 * «reproducción de medios», que Google Play reserva a las apps de música y video.
 */
object TipoAlarma {

    /** Android 14: desde ahí Android comprueba que la app pueda usar el tipo que pide. */
    const val ANDROID_14 = 34

    /** Android 17: desde ahí un servicio corto queda mudo con la app cerrada. */
    const val ANDROID_17 = 37

    // Los tipos, con los números de Android (ServiceInfo.FOREGROUND_SERVICE_TYPE_*).

    /** El de las apps con el permiso «Alarmas y recordatorios». */
    const val DE_ALARMA = 1024

    /** El servicio corto: hasta 3 minutos, sin ningún permiso. La alarma suena 30 segundos. */
    const val CORTO = 2048

    /**
     * Los tipos que se intentan, en orden, hasta que Android acepte uno. Si no acepta ninguno, suena
     * la notificación de alarma.
     *
     * Desde Android 14 el tipo de alarma exige que el agente haya dado el permiso «Alarmas y
     * recordatorios». Muchos no lo dieron: con la batería sin restricciones, Android responde que las
     * alarmas están permitidas y la revisión nunca se lo pidió. A ellos les suena igual que antes con
     * el servicio corto. En Android 17 no sirve, porque quedaría mudo sin avisar: suena la notificación,
     * y la revisión pide el permiso ([RevisionAlarmas.alarmasExactas]).
     *
     * @param android la versión de Android del celular (su número de API)
     */
    fun intentos(android: Int): List<Int> =
        if (android in ANDROID_14 until ANDROID_17) listOf(DE_ALARMA, CORTO) else listOf(DE_ALARMA)
}
