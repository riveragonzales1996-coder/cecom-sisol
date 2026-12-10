package pe.cecom.agente.logica

/**
 * Cuándo se muestra el aviso de uso de la ubicación (D202). La respuesta la guarda el servidor por
 * agente y por versión del texto; aquí solo se decide qué se ve.
 *
 * - Sale solo cuando el agente todavía no respondió la versión vigente: la primera vez, o cuando
 *   cambia el texto (hay que aceptar el texto nuevo).
 * - Con el aviso aceptado, en el inicio basta un enlace al final: puede leerlo o retirar su
 *   consentimiento cuando quiera (Ley 29733). Si no aceptó, la tarjeta sigue a la vista porque
 *   explica por qué la app no usa su ubicación.
 * - No se ofrece repetir la respuesta que ya está registrada.
 */
object RespuestaAviso {

    const val ACEPTO = "ACEPTO"
    const val NO_ACEPTO = "NO_ACEPTO"
    const val PENDIENTE = "PENDIENTE"

    /** Si la pantalla del aviso debe abrirse sola al entrar a la app. */
    fun mostrarSolo(respuesta: String?): Boolean = respuesta == PENDIENTE

    /** Si el inicio muestra la tarjeta del aviso; si no, solo el enlace al final. */
    fun tarjetaEnElInicio(respuesta: String?): Boolean = respuesta != ACEPTO

    /** «Acepto»: no si ya aceptó esta versión. */
    fun ofrecerAcepto(respuesta: String?): Boolean = respuesta != ACEPTO

    /** «No acepto» o «Ya no acepto»: no si ya respondió que no acepta. */
    fun ofrecerNoAcepto(respuesta: String?): Boolean = respuesta != NO_ACEPTO
}
