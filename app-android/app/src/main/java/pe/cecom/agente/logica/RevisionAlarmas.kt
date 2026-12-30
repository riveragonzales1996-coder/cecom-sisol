package pe.cecom.agente.logica

/**
 * Lo que la revisión del celular decide sobre las alarmas, sin Android: se prueba en la PC
 * (auditoría de la app, hallazgos 246, 248 y 253). La regla de fondo: la app solo dice que la
 * alarma «suena» cuando pudo comprobar lo que depende del celular; si no, dice qué falta.
 */
object RevisionAlarmas {

    /** Android 9: desde ahí el agente puede sacar las alarmas del modo «solo prioridad». */
    const val ANDROID_9 = 28

    /** Android 12: desde ahí existe el permiso «Alarmas y recordatorios». */
    const val ANDROID_12 = 31

    // Los modos de «No molestar», con los números de Android (NotificationManager.INTERRUPTION_FILTER_*).

    /** «Solo prioridad»: pasa lo que el agente eligió. */
    const val SOLO_PRIORIDAD = 2

    /** «Silencio total»: no suena ni vibra nada, tampoco las alarmas. */
    const val SILENCIO_TOTAL = 3

    /** Las alarmas, dentro de lo que deja pasar «solo prioridad» (NotificationManager.Policy.PRIORITY_CATEGORY_ALARMS). */
    const val CATEGORIA_ALARMAS = 32

    /** Qué hace «No molestar» con las alarmas en este momento. */
    enum class NoMolestar { DEJA_SONAR, CALLA, NO_SE_SABE }

    /**
     * Hallazgo 253: la revisión decía «suenan aunque el celular esté en silencio» sin mirar «No
     * molestar». En «silencio total», o en «solo prioridad» sin las alarmas, Android calla también
     * el sonido y la vibración de alarma, que son los que usa la app.
     *
     * @param filtro el modo de «No molestar» de este momento, con el número de Android
     * @param android la versión de Android del celular (su número de API)
     * @param categorias lo que deja pasar «solo prioridad»; null si el celular no deja leerlo
     */
    fun noMolestar(filtro: Int, android: Int, categorias: Int?): NoMolestar = when {
        filtro == SILENCIO_TOTAL -> NoMolestar.CALLA
        filtro != SOLO_PRIORIDAD -> NoMolestar.DEJA_SONAR
        // Antes de Android 9, «solo prioridad» dejaba pasar siempre las alarmas.
        android < ANDROID_9 -> NoMolestar.DEJA_SONAR
        categorias == null -> NoMolestar.NO_SE_SABE
        categorias and CATEGORIA_ALARMAS == 0 -> NoMolestar.CALLA
        else -> NoMolestar.DEJA_SONAR
    }

    /**
     * Si el celular deja programar las alarmas a su hora exacta. Antes de Android 12 no hace falta
     * permiso; desde Android 14 viene apagado en las instalaciones nuevas.
     *
     * Con la batería sin restricciones, Android responde que sí aunque falte el permiso. En Android 17
     * eso ya no alcanza para que la app toque la alarma ([TipoAlarma.intentos]): se exige el permiso.
     *
     * @param permitidas lo que responde el celular; null si no se le puede preguntar
     * @param permiso si el agente dio «Alarmas y recordatorios»; null si no se pudo saber
     */
    fun alarmasExactas(android: Int, permitidas: Boolean?, permiso: Boolean?): Boolean = when {
        android < ANDROID_12 -> true
        android < TipoAlarma.ANDROID_17 -> permitidas == true
        else -> permitidas == true && permiso == true
    }

    /** Lo que sale en el punto «Sonido de las alarmas» de la revisión. */
    enum class Sonido {
        CANAL_SILENCIADO,
        VOLUMEN_EN_CERO,

        /** Hallazgo 248: sin alarmas exactas, con la app cerrada puede no sonar o sonar muy tarde. */
        PUEDE_NO_SONAR,
        NO_MOLESTAR_LAS_CALLA,

        /** «No molestar» está activado y el celular no deja leer si permite las alarmas. */
        NO_MOLESTAR_SIN_COMPROBAR,
        BIEN,
    }

    /**
     * Hallazgos 248 y 253: «Sonido de las alarmas» solo sale «Listo» si además el celular deja
     * programar alarmas exactas y «No molestar» no las calla. Antes bastaba con el sonido del aviso
     * y el volumen: en un Android 14 recién instalado decía «Listo» y, con la app cerrada, la alarma
     * no sonaba.
     */
    fun sonido(canalConSonido: Boolean, volumenEnCero: Boolean, alarmasExactas: Boolean, noMolestar: NoMolestar): Sonido =
        when {
            !canalConSonido -> Sonido.CANAL_SILENCIADO
            volumenEnCero -> Sonido.VOLUMEN_EN_CERO
            !alarmasExactas -> Sonido.PUEDE_NO_SONAR
            noMolestar == NoMolestar.CALLA -> Sonido.NO_MOLESTAR_LAS_CALLA
            noMolestar == NoMolestar.NO_SE_SABE -> Sonido.NO_MOLESTAR_SIN_COMPROBAR
            else -> Sonido.BIEN
        }

    /**
     * Hallazgo 246: si el inicio debe advertir que en este celular la alarma puede no sonar, en vez
     * de prometer «A esa hora sonará una alarma». Basta que falte uno de los tres puntos de la
     * revisión de los que depende que suene con la app cerrada.
     */
    fun alarmaPuedeFallar(notificaciones: Boolean, bateriaSinRestriccion: Boolean, alarmasExactas: Boolean): Boolean =
        !(notificaciones && bateriaSinRestriccion && alarmasExactas)
}
