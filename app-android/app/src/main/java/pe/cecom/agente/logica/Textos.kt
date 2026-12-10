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

    /** Cómo se ve la respuesta de «Reportar mi llegada». */
    enum class Tono { BIEN, ATENCION, MAL, NEUTRO }

    fun tonoLlegada(codigo: String): Tono = when (codigo) {
        "DENTRO", "YA_VALIDADO" -> Tono.BIEN
        "FUERA", "GPS_DEBIL", "SIN_LECTURA", "LECTURA_TARDIA", "FUERA_DE_VENTANA",
        "LO_DECIDE_EL_OPERADOR", "SIN_CONEXION" -> Tono.ATENCION
        "UBICACION_SIMULADA" -> Tono.MAL
        else -> Tono.NEUTRO
    }

    fun tituloLlegada(codigo: String): String = when (codigo) {
        "DENTRO" -> "Llegada validada"
        "YA_VALIDADO" -> "Tu llegada ya está registrada"
        "FUERA" -> "Todavía estás fuera de la zona de la sede"
        "GPS_DEBIL" -> "Tu GPS no está preciso"
        "SIN_LECTURA" -> "Esperando tu ubicación"
        "LECTURA_TARDIA" -> "Tu ubicación llegó con retraso"
        "UBICACION_SIMULADA" -> "Ubicación simulada"
        "FUERA_DE_VENTANA" -> "Fuera del horario de llegada"
        "LO_DECIDE_EL_OPERADOR" -> "Avisa al operador"
        "SIN_PUESTO" -> "Sin puesto en este turno"
        "SIN_CONEXION" -> "Sin conexión"
        else -> "Respuesta del servidor"
    }

    /** Cómo se ve la respuesta de «Enviar mi reporte» (F2.3). */
    fun tonoReporte(codigo: String): Tono = when (codigo) {
        "ACEPTADO", "YA_REGISTRADO" -> Tono.BIEN
        "FUERA_GEOCERCA", "LECTURA_ANTIGUA", "SIN_LECTURA", "BAJA_PRECISION", "SIN_CONEXION",
        "LO_DECIDE_EL_OPERADOR", "SIN_RONDA" -> Tono.ATENCION
        else -> Tono.NEUTRO
    }

    fun tituloReporte(codigo: String): String = when (codigo) {
        "ACEPTADO" -> "Reporte registrado"
        "YA_REGISTRADO" -> "Tu reporte ya estaba registrado"
        "FUERA_GEOCERCA" -> "Estás fuera de la zona de la sede"
        "LECTURA_ANTIGUA", "SIN_LECTURA" -> "Falta tu ubicación"
        "BAJA_PRECISION" -> "Tu GPS no está preciso"
        "SIN_CONEXION" -> "Reporte guardado sin señal"
        "LO_DECIDE_EL_OPERADOR" -> "Tu reporte llegó tarde"
        "SIN_RONDA" -> "Todavía no toca reportarse"
        "SIN_SERVICIO" -> "Todavía no estás en servicio"
        else -> "Respuesta del servidor"
    }

    /** Si «Intentar de nuevo» puede arreglarlo en la misma ronda (volver al puesto, esperar el GPS). */
    fun reintentarReporte(codigo: String): Boolean =
        codigo in setOf("FUERA_GEOCERCA", "LECTURA_ANTIGUA", "SIN_LECTURA", "BAJA_PRECISION")

    /** Cómo va el envío de la ubicación durante el turno (pantalla y notificación). */
    enum class Envio { ENVIANDO, SIN_SENAL, SIN_GPS, ESPERA, DETENIDO }

    fun envio(modo: Envio, guardadas: Int, intervaloSeg: Int): String {
        val cada = if (intervaloSeg % 60 == 0) "${intervaloSeg / 60} min" else "$intervaloSeg s"
        val pendientes = when (guardadas) {
            0 -> ""
            1 -> " · 1 ubicación guardada para enviar"
            else -> " · $guardadas ubicaciones guardadas para enviar"
        }
        return when (modo) {
            Envio.ENVIANDO -> "Turno en curso: tu ubicación se envía cada $cada$pendientes"
            Envio.SIN_SENAL -> "Sin conexión con el servidor: se guarda y se envía al volver la señal$pendientes"
            Envio.SIN_GPS -> "Sin ubicación del GPS: sal a un lugar abierto y revisa que esté encendido$pendientes"
            Envio.ESPERA -> "En espera: todavía no hace falta enviar tu ubicación$pendientes"
            Envio.DETENIDO -> "El envío de tu ubicación está detenido$pendientes"
        }
    }
}
