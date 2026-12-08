package pe.cecom.agente.logica

/** Los códigos que envía el servidor, en palabras para el agente. */
object Textos {

    fun turno(codigo: String): String = when (codigo) {
        "DIURNO" -> "Turno de día"
        "NOCTURNO" -> "Turno de noche"
        else -> codigo.lowercase()
    }

    fun tipo(codigo: String): String = when (codigo) {
        "TITULAR" -> "Titular del puesto"
        "RETEN" -> "Retén"
        else -> codigo.lowercase()
    }

    fun zona(codigo: String): String =
        codigo.lowercase().replaceFirstChar { it.uppercase() }

    /** Estado del relevo de ese puesto. null si no hay relevo (por ejemplo, un retén en espera). */
    fun relevo(codigo: String?): String? = when (codigo) {
        null -> null
        "PENDIENTE" -> "Tu llegada todavía no está registrada."
        "VALIDADO" -> "Tu llegada está registrada."
        "VALIDADO_CON_EXCEPCION" -> "Tu llegada está registrada (con una excepción del operador)."
        "CUBIERTO_DOBLE_TURNO" -> "El puesto lo cubre un compañero en doble turno."
        "CUBIERTO_RETEN" -> "El puesto lo cubre un retén."
        "CUBIERTO_CAMBIO_SEDE" -> "El puesto lo cubre un compañero de otra sede."
        else -> "Estado del relevo: " + codigo.lowercase()
    }
}
