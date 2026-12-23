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
        "DOBLE_TURNO" -> "Doble turno" // hallazgo 301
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

    /**
     * Hallazgo 238: qué tiene que hacer el agente con su llegada, en una frase para la tarjeta «Tu
     * turno». Antes la tarjeta solo decía «Tu llegada todavía no está registrada»; si el botón
     * «Reportar mi llegada» no estaba a la vista, el agente no sabía por qué ni cuándo iba a
     * aparecer, creía que la app fallaba y llamaba a la base.
     *
     * La app no decide nada (regla 1) ni calcula horas: solo explica lo que el servidor ya dijo.
     * null si no hay nada que añadir (por ejemplo, el puesto ya lo cubre un compañero).
     *
     * @param respuestaAviso su respuesta al aviso de uso de la ubicación (sin «Acepto» no hay botón);
     *   null si el servidor no tiene un aviso vigente
     * @param llegada lo que el servidor dice de SU llegada: PENDIENTE, REGISTRADA o null
     * @param estadoTurno PROXIMO o EN_CURSO
     * @param relevo el estado del relevo de su puesto (null si no tiene, como un retén)
     * @param retenSinSede si es retén y todavía no lo enviaron a ninguna sede
     */
    fun pasoLlegada(
        respuestaAviso: String?,
        llegada: String?,
        estadoTurno: String,
        relevo: String?,
        retenSinSede: Boolean,
    ): String? = when {
        llegada == "REGISTRADA" -> "Tu llegada está registrada."
        // Sin un aviso vigente no hay nada que aceptar ni botón que prometer: eso ya lo dice la
        // tarjeta del aviso («No hay un aviso vigente»).
        respuestaAviso == null -> null
        respuestaAviso != RespuestaAviso.ACEPTO ->
            "Para marcar tu llegada desde el celular tienes que aceptar el aviso de uso de la ubicación (más abajo)."
        llegada == "PENDIENTE" -> "Ya puedes marcar tu llegada: toca «Reportar mi llegada»."
        // A un retén el botón no le aparece por la hora, sino cuando lo envían a una sede.
        retenSinSede ->
            (if (estadoTurno == "PROXIMO") "En este turno serás retén. " else "Estás de retén en espera. ") +
                "Cuando el centro de control te envíe a una sede, aquí aparecerá el botón «Reportar mi llegada»."
        // Solo si todavía tiene un puesto al que llegar: si ya lo cubre otro, el botón no va a aparecer.
        estadoTurno == "PROXIMO" && (relevo == null || relevo == "PENDIENTE") ->
            "El botón «Reportar mi llegada» aparecerá aquí cuando se acerque tu turno (normalmente desde una hora antes)."
        else -> null
    }

    /**
     * Hallazgo 238: lo que la tarjeta «Tu turno» dice de la llegada, en orden: el estado del relevo
     * de su puesto ([relevo]) y qué hacer ahora ([pasoLlegada]). Lo que el servidor dice de la
     * llegada del agente va por encima del estado de su puesto: quien ya la tiene registrada en la
     * sede a la que lo enviaron no debe leer «todavía no está registrada». Sin frases repetidas.
     *
     * @param dobleTurno si es un doble turno. Con la llegada PENDIENTE falta que lo marque (D273). Si no,
     *   ya está en el puesto y no tiene otra llegada que marcar, así que no se dice nada de ella, tampoco a
     *   quien no aceptó el aviso (hallazgo 301)
     */
    fun notasDeLlegada(
        respuestaAviso: String?,
        llegada: String?,
        estadoTurno: String,
        relevo: String?,
        retenSinSede: Boolean,
        dobleTurno: Boolean = false,
    ): List<String> {
        if (dobleTurno) {
            if (llegada != "PENDIENTE") return emptyList()
            // Sin el aviso aceptado no hay botón: se le dice por qué, como en su turno.
            if (respuestaAviso == RespuestaAviso.ACEPTO) return listOf(FALTA_MARCAR_DOBLE_TURNO)
            return listOfNotNull(pasoLlegada(respuestaAviso, llegada, estadoTurno, relevo, retenSinSede))
        }
        val registrada = llegada == "REGISTRADA"
        val delPuesto = relevo(relevo).takeUnless { registrada && relevo == "PENDIENTE" }
        // El estado del puesto ya dice que su llegada está registrada (y si fue con una excepción).
        val yaLoDice = registrada && (relevo == "VALIDADO" || relevo == "VALIDADO_CON_EXCEPCION")
        val paso = pasoLlegada(respuestaAviso, llegada, estadoTurno, relevo, retenSinSede).takeUnless { yaLoDice }
        return listOfNotNull(delPuesto, paso)
    }

    /** D273: autorizar el doble turno no cubre el puesto; lo cubre su llegada, que decide el servidor. */
    const val FALTA_MARCAR_DOBLE_TURNO =
        "Falta que marques: el puesto no queda cubierto hasta que toques «Reportar mi llegada»."

    /** Cómo se ve la respuesta de «Reportar mi llegada». */
    enum class Tono { BIEN, ATENCION, MAL, NEUTRO }

    fun tonoLlegada(codigo: String): Tono = when (codigo) {
        "DENTRO", "YA_VALIDADO" -> Tono.BIEN
        "FUERA", "GPS_DEBIL", "SIN_LECTURA", "LECTURA_TARDIA", "FUERA_DE_VENTANA",
        "LO_DECIDE_EL_OPERADOR", "SIN_CONEXION", ERROR_SERVIDOR -> Tono.ATENCION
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
        ERROR_SERVIDOR -> "El servidor no pudo responder"
        else -> "Respuesta del servidor"
    }

    /**
     * Hallazgo 241: el código (de la app, no del servidor) de una llegada que el servidor no pudo
     * atender en ese momento (ocupado, caído o reiniciando). No decidió nada: volver a tocar sí sirve.
     */
    const val ERROR_SERVIDOR = "ERROR_SERVIDOR"

    /**
     * Hallazgo 241: el código con que se muestra una llegada que el servidor no respondió con
     * éxito. Si solo estaba ocupado o caído ([Envios.seReintenta]) es [ERROR_SERVIDOR], diga lo que
     * diga; si no, el código del servidor (o «ERROR» si no mandó ninguno).
     */
    fun codigoLlegadaRechazada(estado: Int, codigo: String): String =
        if (Envios.seReintenta(estado)) ERROR_SERVIDOR else codigo.ifBlank { "ERROR" }

    /**
     * Hallazgo 241: lo que se le dice cuando el servidor rechazó la llegada: su mensaje, tal cual.
     * Si no mandó ninguno y solo estaba ocupado o caído, se le dice qué hacer.
     */
    fun mensajeLlegadaRechazada(estado: Int, mensaje: String): String = when {
        mensaje.isNotBlank() -> mensaje
        Envios.seReintenta(estado) ->
            "El servidor no pudo responder en este momento (código $estado). Espera un momento y toca «Intentar de nuevo»."
        else -> "El servidor respondió con un error (código $estado)."
    }

    /**
     * Hallazgo 241: si «Intentar de nuevo» puede arreglar esa respuesta de la llegada (acercarse,
     * esperar el GPS, recuperar la señal, o que el servidor vuelva a responder). Antes el botón salía
     * con todo lo que fuera «Atención», también con «Avisa al operador» y «Fuera del horario de
     * llegada», donde volver a tocar nunca cambia nada; y no salía si el servidor fallaba.
     */
    fun reintentarLlegada(codigo: String): Boolean =
        codigo in setOf("FUERA", "GPS_DEBIL", "SIN_LECTURA", "LECTURA_TARDIA", "SIN_CONEXION", ERROR_SERVIDOR)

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
     * Segunda revisión de la auditoría (sobre el hallazgo 259): el título del aviso cuando en un
     * mismo envío llegaron varios reportes guardados. Antes salía un aviso por cada uno y cada uno
     * borraba al anterior: solo quedaba el del último, que suele ser el que sí llegó a tiempo, y el
     * agente no se enteraba de que el de la ronda anterior NO había quedado aceptado. Ahora es un
     * solo aviso, y su título lo dice si alguno no quedó aceptado. Con uno solo, el de siempre.
     *
     * @param aceptados por cada reporte que llegó, en orden, si el servidor lo aceptó
     */
    fun tituloReportesGuardados(aceptados: List<Boolean>): String = when {
        aceptados.size == 1 -> tituloReporteGuardado(aceptados.single())
        aceptados.all { it } -> "Tus reportes guardados quedaron registrados"
        aceptados.none { it } -> "Tus reportes guardados llegaron, pero NO quedaron aceptados"
        else -> "Tus reportes guardados llegaron, pero no todos quedaron aceptados"
    }

    /**
     * Lo que va debajo de ese título: lo que el servidor respondió de cada reporte, tal cual y en
     * orden, del más antiguo al más nuevo (sus respuestas suelen decir la hora de la ronda), una
     * por línea.
     */
    fun mensajeReportesGuardados(mensajes: List<String>): String = mensajes.joinToString("\n")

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

    /** Hallazgo 240: lo que se le dice si toca «Enviar mi reporte» o «Intentar de nuevo» con la ronda ya cerrada. */
    const val RONDA_CERRADA =
        "La ronda ya cerró: este reporte ya no se puede enviar. Si estabas en tu puesto, avisa al centro de control."

    /** Qué dice la tarjeta de la ronda abierta sobre el reporte del agente. */
    enum class Ronda { FALTA, GUARDADO, ENVIADO }

    /**
     * Hallazgo 239: la etiqueta de la ronda abierta. Antes decía «Reporte enviado» en verde también
     * cuando el reporte solo estaba guardado en el celular (sin señal, o con el servidor caído): el
     * celular marca la ronda como hecha para callar la alarma, pero al centro de control todavía no
     * le llegó nada. «Enviado» es lo que dice el servidor; si no lo dijo y el reporte sigue
     * guardado, se dice «guardado».
     *
     * @param hechaSegunServidor si el servidor ya tiene el reporte de esa ronda
     * @param marcadaEnElCelular si este celular la dio por respondida (deja de sonar la alarma)
     * @param guardadoSinEnviar si hay un reporte de esa ronda guardado, todavía sin enviar
     */
    fun ronda(hechaSegunServidor: Boolean, marcadaEnElCelular: Boolean, guardadoSinEnviar: Boolean): Ronda = when {
        hechaSegunServidor -> Ronda.ENVIADO
        // Sin marcar sigue como siempre: falta el reporte (o se está enviando en este momento).
        !marcadaEnElCelular -> Ronda.FALTA
        guardadoSinEnviar -> Ronda.GUARDADO
        else -> Ronda.ENVIADO
    }

    /** Hallazgo 239: la etiqueta ámbar del reporte que sigue guardado. No dice «sin señal»: también se guarda si el servidor no pudo recibirlo. */
    const val REPORTE_GUARDADO = "Reporte guardado: todavía no llega al centro de control"

    /**
     * Hallazgo 239: lo que va debajo de esa etiqueta, para que el agente no se quede tranquilo.
     *
     * @param cierra la hora en que cierra la ronda, por ejemplo «02:10»
     */
    fun notaReporteGuardado(cierra: String): String =
        "Se enviará solo cuando vuelva la conexión con el servidor. Si llega después de las $cierra, " +
            "lo revisa el centro de control."

    /**
     * Hallazgo 243: la tarjeta de su emergencia mientras el servidor la tiene y nadie la marcó como
     * atendida. Antes decía «la están atendiendo» y «Te van a llamar»: «recibida» solo significa que
     * el servidor la guardó, y el agente esperaba una llamada que nadie había prometido.
     */
    const val EMERGENCIA_RECIBIDA = "Recibida por el centro de control"

    /** Hallazgo 243: lo que va debajo, con lo que tiene que hacer. */
    const val EMERGENCIA_SIN_ATENDER = "Todavía no figura como atendida. Si no te llaman pronto, llama tú a la central."

    /** Lo que las tarjetas del inicio prometen cuando el celular deja sonar las alarmas. */
    const val ALARMA_SONARA = "A esa hora sonará una alarma."

    /** Hallazgo 246: lo que dicen en su lugar si a la revisión del celular le falta algo de las alarmas. */
    const val ALARMA_PUEDE_FALLAR =
        "En este celular la alarma puede no sonar: completa la «Revisión del celular» (el botón está más abajo)."

    /**
     * Hallazgo 246: la frase sobre la alarma en las tarjetas de reportes y de asistencia. Antes
     * prometían siempre «A esa hora sonará una alarma», también en un celular que no la deja sonar.
     */
    fun notaAlarma(puedeFallar: Boolean): String = if (puedeFallar) ALARMA_PUEDE_FALLAR else ALARMA_SONARA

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
    enum class Envio { ENVIANDO, SIN_SENAL, SIN_GPS, SIN_ESPACIO, ESPERA, DETENIDO }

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
            // Hallazgo 287: con el celular lleno. Sin contar las guardadas: puede que ya hayan salido
            // y que el celular tampoco deje borrarlas.
            Envio.SIN_ESPACIO -> "No se pudo guardar tu ubicación: libera espacio en el celular"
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
