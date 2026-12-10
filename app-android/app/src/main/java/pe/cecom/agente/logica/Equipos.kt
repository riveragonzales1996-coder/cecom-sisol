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
