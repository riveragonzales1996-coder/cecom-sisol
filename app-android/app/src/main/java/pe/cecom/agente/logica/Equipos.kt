package pe.cecom.agente.logica

/**
 * Relevo de equipos (D51, D54, D70, D187): lo que el agente recibe al llegar. La misma lista en las
 * 32 sedes. Los códigos son los mismos que guarda el servidor.
 */
/**
 * Qué botones del turno se muestran. Lo decide el servidor (GET /inicio): la app solo obedece.
 * «Reportar mi llegada» aparece solo si el servidor dice que tiene un puesto al que llegar y todavía
 * no llegó; «Relevo de equipos», solo si ya llegó y falta registrarlo (y no se envió desde aquí).
 */
object Botones {
    fun reportarLlegada(llegada: String?, enEspera: Boolean): Boolean =
        llegada == "PENDIENTE" && !enEspera

    fun relevoEquipos(equiposPendientes: Boolean, enviadosDesdeAqui: Boolean): Boolean =
        equiposPendientes && !enviadosDesdeAqui

    /**
     * Hallazgo 233: si el envío de la ubicación empieza solo cuando el servidor no respondió al
     * abrir la app. Solo si no hubo respuesta (sin señal) o fue un error del propio servidor (500 o
     * más), si con los datos que el servidor dio antes ya toca enviar y si el envío no está
     * funcionando. Con cualquier otra respuesta decide el servidor, como siempre.
     *
     * Segunda revisión de la auditoría: nunca si fue el propio servidor quien terminó el envío
     * después de dar ese turno (el agente ya entregó su puesto a su relevo, o falta responder un
     * aviso nuevo). El turno en memoria es anterior a ese corte: con él, el envío volvía a empezar
     * solo y el celular tomaba la ubicación de quien ya se había ido (regla 8). El botón «Empezar a
     * enviar mi ubicación» no pasa por aquí: queda como estaba.
     *
     * @param estadoHttp lo que respondió el servidor; null si no hubo respuesta
     * @param turnoActivo si con el turno en memoria y la hora del servidor ya toca enviar (regla 8)
     * @param servidorCorto si el servidor terminó el envío y desde entonces no se leyó el inicio
     */
    fun empezarSinRespuesta(estadoHttp: Int?, turnoActivo: Boolean, envioActivo: Boolean, servidorCorto: Boolean): Boolean =
        (estadoHttp == null || estadoHttp >= 500) && turnoActivo && !envioActivo && !servidorCorto

    /**
     * D289: si el agente ya empezó ese turno, con «Empezar mi turno» o con «Reportar mi llegada». Sin
     * eso el envío de su ubicación no empieza solo. Ya empezado, si el celular se reinicia o Android
     * cierra la app, al abrirla vuelve a enviar sin pedirle nada.
     *
     * @param empezado el último turno que empezó ([Horas.clave]); null si ninguno
     * @param turno el turno de ahora; null si no tiene
     */
    fun turnoEmpezado(empezado: String?, turno: String?): Boolean = turno != null && empezado == turno

    /** Desde esta versión (Android 11), empezar el envío con la app oculta lo deja sin ubicación. */
    private const val ANDROID_11 = 30

    /**
     * Hallazgo 280: si el envío de la ubicación puede EMPEZAR ahora. Con la app a la vista, siempre.
     * Con la app oculta, solo en Android 10 o anterior, donde la ubicación llega igual. En Android
     * 11, 12 y 13 el envío arrancaba, el aviso decía «Turno en curso» y no llegaba ninguna ubicación
     * al guardar el celular; en Android 14 o más ni siquiera arranca.
     *
     * @param aLaVista si el agente tiene la app delante
     * @param versionAndroid el número de versión del celular (Build.VERSION.SDK_INT)
     */
    fun puedeEmpezarEnvio(aLaVista: Boolean, versionAndroid: Int): Boolean =
        aLaVista || versionAndroid < ANDROID_11

    /** Qué pasa cuando el agente toca «Enviar mi reporte» o «Intentar de nuevo». */
    enum class AlEnviarReporte { NADA, AVISAR_QUE_CERRO, ENVIAR }

    /**
     * Hallazgo 240: el botón puede seguir a la vista unos segundos (o, en la pantalla del
     * resultado, todo el tiempo) después de que la ronda cerró. Antes, al tocarlo no pasaba nada y
     * el agente creía que la app se había colgado. Ahora se le avisa que cerró y qué hacer.
     *
     * @param ocupado si la app ya está haciendo algo que el agente pidió (por ejemplo, este mismo envío)
     * @param hayRondaAbierta si con la hora del servidor hay una ronda abierta ahora
     */
    fun alEnviarReporte(ocupado: Boolean, hayRondaAbierta: Boolean): AlEnviarReporte = when {
        ocupado -> AlEnviarReporte.NADA
        !hayRondaAbierta -> AlEnviarReporte.AVISAR_QUE_CERRO
        else -> AlEnviarReporte.ENVIAR
    }
}

object Equipos {

    data class Equipo(val codigo: String, val nombre: String)

    val EQUIPOS = listOf(
        Equipo("CELULAR", "Celular"),
        Equipo("LINTERNA", "Linterna"),
        Equipo("RADIO", "Radio"),
        Equipo("CUADERNO", "Cuaderno de ocurrencias"),
        Equipo("GARRET", "Garret"),
    )

    val DEL_ARMA = listOf(
        Equipo("MUNICION", "Munición"),
        Equipo("CORREA", "Correa"),
        Equipo("FUNDA", "Funda"),
    )

    /** Hasta 500 letras, como acepta el servidor. */
    const val MAXIMO_COMENTARIO = 500

    /** Lo marcado, solo con códigos de la lista y en su orden. */
    fun marcados(lista: List<Equipo>, marcados: Set<String>): List<String> =
        lista.map { it.codigo }.filter { it in marcados }

    /** Lo que no se marcó: es lo que el servidor registrará como faltante. */
    fun faltantes(recibidos: Set<String>, arma: Boolean, armaRecibidos: Set<String>): List<String> =
        EQUIPOS.map { it.codigo }.filter { it !in recibidos } +
            if (arma) DEL_ARMA.map { it.codigo }.filter { it !in armaRecibidos } else emptyList()

    /** Nombres para el agente («Radio, Garret»). */
    fun nombres(codigos: List<String>): String =
        codigos.joinToString(", ") { codigo ->
            (EQUIPOS + DEL_ARMA).firstOrNull { it.codigo == codigo }?.nombre ?: codigo
        }
}
