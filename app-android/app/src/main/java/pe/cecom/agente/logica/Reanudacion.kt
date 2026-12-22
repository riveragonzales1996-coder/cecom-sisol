package pe.cecom.agente.logica

import java.time.Instant

/**
 * D269: el permiso de ubicación «Permitir todo el tiempo» y la vuelta sola del envío del turno, sin
 * Android: se prueba en la PC.
 *
 * Qué cambia: si el celular cierra la app en pleno turno, el envío de la ubicación puede volver
 * solo, sin que el agente abra la app. Tras reiniciar el celular no vuelve en el acto: primero la
 * app tiene que saber, por el servidor, que el turno sigue. Qué NO cambia (regla 8): la ubicación se
 * toma solo durante el turno asignado y con el aviso aceptado. El permiso es opcional: sin él todo
 * sigue como antes, con el aviso «Tu turno sigue».
 */
object Reanudacion {

    /** Android 10: desde ahí la ubicación con la app cerrada es un permiso aparte. */
    const val ANDROID_10 = 29

    /** Cómo se llama la opción si el celular no dice su propio nombre (Android 10 no lo informa). */
    const val OPCION_POR_DEFECTO = "Permitir todo el tiempo"

    /**
     * Si el celular deja usar la ubicación con la app cerrada. En Android 8 y 9 ese permiso no
     * existe aparte: va dentro del permiso de ubicación.
     *
     * @param android la versión de Android del celular (su número de API)
     * @param concedido si el agente dio el permiso «Permitir todo el tiempo»
     */
    fun tieneSegundoPlano(android: Int, concedido: Boolean): Boolean = android < ANDROID_10 || concedido

    /**
     * Si el vigía del turno puede hacer que el envío vuelva solo. Tienen que cumplirse TODAS las
     * condiciones; si falta una, se muestra el aviso «Tu turno sigue», como siempre.
     *
     * Regla 6: nunca fuera del turno guardado ni sin el aviso aceptado. El turno guardado es el que
     * dio el servidor; aquí se comprueba que no haya terminado con la hora del celular Y con la del
     * servidor (así, atrasar la hora del celular no alarga el turno). Sin la hora del servidor no
     * vuelve solo: después de reiniciar el celular no se conoce, y la hora del celular sola no basta
     * (puede estar atrasada, o el turno pudo cancelarse con el celular apagado). Ahí sale el aviso
     * «Tu turno sigue»; cuando el refresco de arranque lee el inicio y guarda la hora del servidor
     * ([olvidarFin] quita además el turno que ya no existe), la revisión siguiente del vigía ya
     * puede hacerlo volver. Una vez en marcha, el servicio sigue obedeciendo al servidor: si
     * responde que ya no hay turno o que falta aceptar un aviso nuevo, termina.
     *
     * @param envioActivo si el envío ya está funcionando (entonces no hay nada que reanudar)
     * @param tieneSesion si este celular sigue registrado
     * @param finTurnoMs hasta cuándo dura el turno guardado; 0 si no hay
     * @param ahoraCelularMs la hora del celular
     * @param ahoraServidorMs la hora del servidor; null si no se conoce (por ejemplo, tras reiniciar):
     *     entonces no vuelve solo
     * @param envioAbierto si la app abrió el envío con el aviso aceptado y nada lo cerró después
     * @param intentoSinConfirmar si ya se intentó volver solo y el envío no llegó a funcionar
     * @param ubicacionPrecisa si tiene el permiso de ubicación precisa
     * @param segundoPlano si tiene la ubicación con la app cerrada ([tieneSegundoPlano])
     */
    fun debeReanudarSolo(
        envioActivo: Boolean,
        tieneSesion: Boolean,
        finTurnoMs: Long,
        ahoraCelularMs: Long,
        ahoraServidorMs: Long?,
        envioAbierto: Boolean,
        intentoSinConfirmar: Boolean,
        ubicacionPrecisa: Boolean,
        segundoPlano: Boolean,
    ): Boolean {
        if (envioActivo || !tieneSesion) return false
        // Solo dentro del turno guardado.
        if (finTurnoMs <= 0 || finTurnoMs <= ahoraCelularMs) return false
        // Y solo con la hora del servidor: sin ella (tras reiniciar) no se decide con la del celular.
        if (ahoraServidorMs == null || finTurnoMs <= ahoraServidorMs) return false
        // Solo con el aviso aceptado, y nunca si la app cerró el envío a propósito.
        if (!envioAbierto) return false
        // Si el intento anterior no llegó a funcionar, no se insiste: sale el aviso de siempre.
        if (intentoSinConfirmar) return false
        return ubicacionPrecisa && segundoPlano
    }

    /**
     * Si hay que olvidar el fin del turno guardado, con lo que el servidor acaba de decir en el
     * inicio (lo leen la pantalla, el refresco de cada hora y el de después de reiniciar).
     *
     * El fin guardado es lo que mira el vigía para avisar «Tu turno sigue» y para que el envío
     * vuelva solo. Si el envío no está funcionando y el servidor ya no trae un turno de servicio en
     * este momento (lo cancelaron, terminó o el agente entregó su puesto), ese fin ya no vale: se
     * olvida, y el vigía ni hace volver el envío ni sigue avisando de un turno que ya no existe
     * (regla 8). Con el envío funcionando no se toca: ahí manda lo que el servidor le responde al
     * propio envío. Es la misma regla con la que la pantalla decide si toca enviar
     * ([Horas.deServicio]). No mira el aviso de ubicación: quien tiene un aviso nuevo por responder
     * debe seguir recibiendo «Tu turno sigue», para abrir la app y responder.
     *
     * @param envioActivo si el envío está funcionando en este momento
     * @param ahoraServidor la hora del servidor que vino con el inicio
     * @param inicio cuándo empieza el turno que trae el inicio; null si no trae turno
     * @param fin cuándo termina ese turno; null si no trae turno
     * @param llegada PENDIENTE, REGISTRADA o null, como lo dice el servidor
     */
    fun olvidarFin(
        envioActivo: Boolean,
        ahoraServidor: Instant,
        inicio: Instant?,
        fin: Instant?,
        llegada: String?,
    ): Boolean {
        if (envioActivo) return false
        if (inicio == null || fin == null) return true
        return !Horas.deServicio(ahoraServidor, inicio, fin, llegada)
    }

    /** Lo que sale en el punto «Ubicación con la app cerrada» de la revisión del celular. */
    enum class Punto {
        /** No aceptó el aviso: la app no usa su ubicación. */
        NO_APLICA,

        /** Android 8 y 9: no hay un permiso aparte que pedir. */
        SIN_PERMISO_APARTE,

        /** Todavía no dio la ubicación precisa: primero va esa. */
        PRIMERO_LA_PRECISA,

        /** Ya dio «Permitir todo el tiempo». */
        CONCEDIDO,

        /** Se le puede pedir: Android muestra su cuadro (Android 10) o abre su página de ajustes. */
        PEDIR,

        /** Android ya no deja pedirlo desde la app: se lo cambia a mano en los ajustes. */
        IR_A_AJUSTES,
    }

    /**
     * Qué muestra ese punto. El permiso solo se pide cuando ya tiene el de ubicación normal.
     *
     * @param usaUbicacion si aceptó el aviso de uso de la ubicación
     * @param precisa si ya dio el permiso de ubicación precisa
     * @param concedido si ya dio «Permitir todo el tiempo»
     * @param puedePreguntar si Android todavía deja pedirlo desde la app
     */
    fun punto(usaUbicacion: Boolean, android: Int, precisa: Boolean, concedido: Boolean, puedePreguntar: Boolean): Punto =
        when {
            !usaUbicacion -> Punto.NO_APLICA
            android < ANDROID_10 -> Punto.SIN_PERMISO_APARTE
            !precisa -> Punto.PRIMERO_LA_PRECISA
            concedido -> Punto.CONCEDIDO
            puedePreguntar -> Punto.PEDIR
            else -> Punto.IR_A_AJUSTES
        }

    /** El nombre de la opción tal como la muestra este celular; si no lo dice, el de siempre. */
    fun opcion(etiquetaDelCelular: String?): String = etiquetaDelCelular?.trim()?.takeIf { it.isNotEmpty() } ?: OPCION_POR_DEFECTO

    // ------------------------------------------------------------------ lo que se le dice al agente

    /** El título del punto: dice de entrada que es opcional. */
    const val TITULO = "Ubicación con la app cerrada (opcional)"

    /**
     * Lo que acompaña a cada «vuelve solo»: Android puede no dejar que el envío vuelva (por ejemplo,
     * sin «Alarmas y recordatorios» o con la batería restringida). Entonces sale el aviso de siempre,
     * y el agente tiene que saber que hay que tocarlo.
     */
    const val SI_NO_LO_DEJA =
        "Si el celular no lo deja, te saldrá el aviso «Tu turno sigue»: tócalo para continuar."

    /** Lo que dice el punto mientras no ha dado el permiso: para qué es, antes de pedirlo. */
    fun explicacion(opcion: String): String =
        "Tu ubicación se registra solo durante tu turno. Si das el permiso «$opcion», cuando el celular " +
            "cierre la app en pleno turno el envío de tu ubicación volverá solo, sin que tengas que abrirla. " +
            "$SI_NO_LO_DEJA " +
            "Fuera de tu turno no se registra nada. Es opcional: sin este permiso la app funciona igual y te " +
            "avisa con «Tu turno sigue» para que la abras."

    /**
     * Lo que se le explica justo antes de llevarlo al permiso (Android exige explicar antes de
     * pedir). Dice las tres cosas: solo durante el turno, para qué sirve y que fuera del turno no se
     * registra nada.
     *
     * @param enAjustes si Android ya no deja pedirlo desde la app y hay que buscarlo en los ajustes
     */
    fun antesDePedir(opcion: String, enAjustes: Boolean): String =
        "La app registra tu ubicación solo durante tu turno asignado.\n\n" +
            "Con el permiso «$opcion», si el celular cierra la app en pleno turno, el envío de tu ubicación " +
            "vuelve solo, también con la app cerrada o el celular bloqueado. $SI_NO_LO_DEJA\n\n" +
            "Fuera de tu turno no se registra nada.\n\n" +
            "Es opcional: si no lo das, la app funciona igual. Si quieres darlo, toca «Continuar» y " +
            if (enAjustes) {
                "entra a Permisos → Ubicación. Ahí elige «$opcion»."
            } else {
                "en la pantalla que se abre elige «$opcion»."
            }

    /** Cuando Android ya no deja pedirlo desde la app. */
    fun enAjustes(opcion: String): String =
        explicacion(opcion) + " Para darlo, entra a Permisos → Ubicación y elige «$opcion»."

    const val PRIMERO_LA_PRECISA =
        "Primero da el permiso de «Ubicación precisa» (el punto de arriba). Después podrás dar este, que es opcional."

    fun concedido(opcion: String): String =
        "Permitida también con la app cerrada, solo durante tu turno: si el celular cierra la app en pleno " +
            "turno, el envío de tu ubicación vuelve solo. $SI_NO_LO_DEJA " +
            "Fuera de tu turno no se registra nada. Es opcional: " +
            "puedes quitarlo cuando quieras en los ajustes de la app (Permisos → Ubicación), eligiendo otra " +
            "opción que no sea «$opcion»."

    const val SIN_PERMISO_APARTE =
        "En este celular (Android 8 o 9) no hay un permiso aparte: el permiso de ubicación ya sirve con la " +
            "app cerrada. Si el celular cierra la app en pleno turno, el envío de tu ubicación vuelve solo. " +
            "$SI_NO_LO_DEJA Fuera de tu turno no se registra nada."

    const val NO_APLICA = "No hace falta: la app no usará tu ubicación."
}
