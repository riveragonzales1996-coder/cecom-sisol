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

    /** Qué es un día de «Mi semana» (F2.5): para el color de su etiqueta. */
    enum class Dia { TRABAJA, LIBRE, SIN_PROGRAMAR }

    fun dia(que: String): Dia = when (que) {
        "TURNO", "RETEN" -> Dia.TRABAJA
        "SIN_PROGRAMAR" -> Dia.SIN_PROGRAMAR
        else -> Dia.LIBRE
    }

    /**
     * El detalle de un día de «Mis horas» (F2.5, D210): «07:02 a 19:04 · S. Mirones · 12 h normales
     * · +4 h extras en S. Chorrillos». Lo que falta no se escribe.
     */
    fun detalleHoras(
        ingreso: String?,
        salida: String?,
        salidaEstimada: Boolean,
        sede: String?,
        horasNormales: Int,
        horasExtras: Int?,
        sedeExtra: String?,
        feriado: String?,
        corregido: Boolean,
    ): String {
        val partes = mutableListOf<String>()
        if (ingreso != null) {
            partes += when {
                salida == null -> "Entró a las $ingreso"
                salidaEstimada -> "$ingreso a $salida (salida estimada: nadie registró su relevo)"
                else -> "$ingreso a $salida"
            }
        }
        sede?.let { partes += it }
        if (horasNormales > 0) partes += "$horasNormales h normales"
        if (horasExtras != null && horasExtras > 0) {
            partes += "+$horasExtras h extras" + (sedeExtra?.let { " en $it" } ?: "")
        }
        feriado?.let { partes += "feriado: $it" }
        if (corregido) partes += "corregido por el centro de control"
        return partes.joinToString(" · ")
    }

    /** Los otros días del mes, solo los que hubo: «Faltas: 1 · Descansos: 4». */
    fun resumenMes(
        faltas: Int,
        descansos: Int,
        permisos: Int,
        descansosMedicos: Int,
        vacaciones: Int,
        feriadosLibres: Int,
        feriadosTrabajados: Int,
    ): String? = listOf(
        "Faltas" to faltas,
        "Descansos" to descansos,
        "Permisos" to permisos,
        "Descanso médico" to descansosMedicos,
        "Vacaciones" to vacaciones,
        "Feriados libres" to feriadosLibres,
        "Feriados trabajados" to feriadosTrabajados,
    ).filter { it.second > 0 }
        .joinToString(" · ") { "${it.first}: ${it.second}" }
        .ifEmpty { null }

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

    /** Hallazgo 219: lo que se añade al aviso fijo del turno si el «Ahorro de batería» puede cortar la ubicación. */
    const val AHORRO_DE_BATERIA =
        "Tienes activado el Ahorro de batería: tu ubicación puede dejar de enviarse con la pantalla apagada."

    /**
     * El texto del aviso fijo del turno (la notificación): cómo va el envío ([envio]) y, solo si el
     * celular tiene el «Ahorro de batería» en un modo que corta la ubicación, la advertencia.
     */
    fun avisoDelTurno(envio: String, ahorroCortaUbicacion: Boolean): String =
        if (ahorroCortaUbicacion) "$envio. $AHORRO_DE_BATERIA" else envio

    /** Hallazgo 228: lo que se añade a la respuesta «fuera» si el celular no consiguió una ubicación nueva. */
    const val SIN_UBICACION_NUEVA = "Tu celular no consiguió una ubicación nueva del GPS en este momento."

    /**
     * Lo que se le muestra al agente tras «Reportar mi llegada». Decide el servidor (regla 1) y su
     * mensaje va tal cual. Solo si respondió FUERA y el celular no había conseguido una ubicación
     * nueva, se AÑADE esa nota: el servidor midió con una ubicación anterior, y el agente tiene que
     * saber que conviene salir a un lugar abierto y volver a tocar. No se afirma nada de lo que
     * tiene el servidor.
     */
    fun mensajeLlegada(codigo: String, mensaje: String, huboUbicacionNueva: Boolean): String =
        if (codigo == "FUERA" && !huboUbicacionNueva) "$mensaje $SIN_UBICACION_NUEVA".trim() else mensaje
}
