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
        "LO_DECIDE_EL_OPERADOR", "SIN_RONDA", GUARDADO -> Tono.ATENCION
        else -> Tono.NEUTRO
    }

    fun tituloReporte(codigo: String): String = when (codigo) {
        "ACEPTADO" -> "Reporte registrado"
        "YA_REGISTRADO" -> "Tu reporte ya estaba registrado"
        "FUERA_GEOCERCA" -> "Estás fuera de la zona de la sede"
        "LECTURA_ANTIGUA", "SIN_LECTURA" -> "Falta tu ubicación"
        "BAJA_PRECISION" -> "Tu GPS no está preciso"
        "SIN_CONEXION" -> "Reporte guardado sin señal"
        GUARDADO -> "Reporte guardado"
        "LO_DECIDE_EL_OPERADOR" -> "Tu reporte llegó tarde"
        "SIN_RONDA" -> "Todavía no toca reportarse"
        "SIN_SERVICIO" -> "Todavía no estás en servicio"
        else -> "Respuesta del servidor"
    }

    /**
     * Hallazgo 235: el código (de la app, no del servidor) de un reporte que el servidor no pudo
     * recibir en ese momento (ocupado, caído o reiniciando) y quedó guardado para enviarse solo. No
     * se titula «sin señal»: señal sí había.
     */
    const val GUARDADO = "GUARDADO"

    /**
     * Hallazgo 259: el título del aviso cuando un reporte guardado por fin llegó al servidor. El
     * servidor también responde cuando NO lo acepta (llegó tarde y lo decide el operador, fuera de la
     * zona, baja precisión…): antes el título decía siempre «se envió» y el agente lo descartaba
     * tranquilo. No dice «NO se aceptó» a secas: si lo decide el operador, todavía puede aceptarse.
     * Debajo va el mensaje del servidor, tal cual.
     */
    fun tituloReporteGuardado(aceptado: Boolean): String =
        if (aceptado) "Tu reporte guardado quedó registrado" else "Tu reporte guardado llegó, pero NO quedó aceptado"

    /**
     * Hallazgo 260: lo que se le dice al agente cuando un reporte guardado ya no se va a enviar
     * (pasó un día guardado o el servidor no lo aceptó). Antes se descartaba sin avisar.
     *
     * @param hora la hora en que lo hizo, por ejemplo «02:03»
     */
    fun reporteDescartado(hora: String): String =
        "Tu reporte guardado de las $hora no se pudo enviar. Avisa al operador."

    /**
     * Hallazgo 260: lo que se le dice cuando una ocurrencia guardada ya no se va a enviar (pasó una
     * semana guardada, o se guardaron más de las que caben). Antes desaparecía sin avisar.
     *
     * @param fecha cuándo la escribió, por ejemplo «08/12 15:43»
     */
    fun ocurrenciaDescartada(fecha: String): String =
        "Tu ocurrencia del $fecha no se pudo enviar y ya no se enviará. Avisa al centro de control."

    /** Hallazgo 255: el servidor ya no reconoce el celular y había una emergencia que no llegó a salir. */
    const val EMERGENCIA_SIN_REGISTRO =
        "Este celular ya no está registrado y tu emergencia NO salió. Llama a la central o pide ayuda."

    /** Hallazgos 231 y 254: al tocar «Enviar emergencia» no se pudo leer el registro del celular. */
    const val EMERGENCIA_SIN_LEER =
        "Tu emergencia NO salió: no se pudo leer el registro de este celular. Llama a la central o pide ayuda."

    /** Hallazgo 244: Android cerró la app mientras escribía una ocurrencia y al abrirla se retomó. */
    const val BORRADOR_RETOMADO =
        "Se recuperó la ocurrencia que estabas escribiendo. Revísala y envíala, o toca «Cancelar»."

    /** Hallazgo 244: se retomó, pero la foto que estaba tomando la cámara no se pudo guardar. */
    const val BORRADOR_RETOMADO_SIN_FOTO =
        "Se recuperó la ocurrencia que estabas escribiendo, pero la última foto no se pudo guardar: toma otra."

    /** Hallazgos 231 y 254: al abrir la app no se pudo leer el registro (no se borra nada). */
    const val REGISTRO_SIN_LEER_AL_ABRIR =
        "No se pudo leer el registro de este celular. Cierra la app y ábrela otra vez."

    /** Hallazgos 231 y 254: lo mismo desde un botón (no se borra nada). */
    const val REGISTRO_SIN_LEER =
        "No se pudo leer el registro de este celular. Vuelve a intentar; si sigue igual, cierra la app y ábrela otra vez."

    /** El registro guardado ya no se puede leer nunca más: hace falta un código nuevo. */
    const val REGISTRO_ILEGIBLE =
        "Los datos de registro de este celular ya no se pueden leer. Pide un código nuevo al administrador."

    /**
     * Lo que se lee en pantalla cuando la app borra su registro. Hallazgo 255: si en ese momento
     * había una emergencia guardada que ya no podrá salir, el texto lo dice (además del aviso).
     *
     * @param motivo lo que explicó el servidor o la app; null para el texto de siempre
     */
    fun registroPerdido(motivo: String?, emergenciaSinSalir: Boolean): String {
        val base = motivo ?: "Este celular ya no está registrado. Pide un código nuevo al administrador."
        return if (emergenciaSinSalir && "NO salió" !in base) {
            "$base Tu emergencia NO salió: llama a la central o pide ayuda."
        } else {
            base
        }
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
