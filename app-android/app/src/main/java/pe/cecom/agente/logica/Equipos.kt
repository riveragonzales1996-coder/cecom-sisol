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
     * @param estadoHttp lo que respondió el servidor; null si no hubo respuesta
     * @param turnoActivo si con el turno en memoria y la hora del servidor ya toca enviar (regla 8)
     */
    fun empezarSinRespuesta(estadoHttp: Int?, turnoActivo: Boolean, envioActivo: Boolean): Boolean =
        (estadoHttp == null || estadoHttp >= 500) && turnoActivo && !envioActivo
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
