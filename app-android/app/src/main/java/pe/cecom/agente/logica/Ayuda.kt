package pe.cecom.agente.logica

/**
 * «¿Cómo se usa esta pantalla?» (D64): para qué sirve cada pantalla de la app y los pasos. La
 * pantalla dice su clave; los textos usan los mismos nombres de los botones.
 */
object Ayuda {

    data class Texto(val paraQue: String, val pasos: List<String>)

    const val SERVIDOR = "SERVIDOR"
    const val SIN_CONEXION = "SIN_CONEXION"
    const val ACTUALIZAR = "ACTUALIZAR"
    const val ACTIVAR = "ACTIVAR"
    const val AVISO = "AVISO"
    const val REVISION = "REVISION"
    const val INICIO = "INICIO"
    const val LLEGADA = "LLEGADA"
    const val EQUIPOS = "EQUIPOS"
    const val REPORTE = "REPORTE"
    const val NO_ASISTIRE = "NO_ASISTIRE"
    const val OCURRENCIA = "OCURRENCIA"
    const val EMERGENCIA = "EMERGENCIA"
    const val EMERGENCIA_ENVIADA = "EMERGENCIA_ENVIADA"
    const val SEMANA = "SEMANA"
    const val HORAS = "HORAS"

    private val TEXTOS: Map<String, Texto> = mapOf(
        SERVIDOR to Texto(
            "Conectar esta app de pruebas con la PC del centro de control por el Wi-Fi.",
            listOf(
                "En la PC, haz doble clic en modo-wifi.bat.",
                "Escribe aquí la dirección que te muestra la PC, igual (por ejemplo, http://192.168.1.50:8081).",
                "Toca «Probar y guardar».",
            ),
        ),
        SIN_CONEXION to Texto(
            "La app no pudo comunicarse con el servidor.",
            listOf(
                "Revisa que el celular tenga internet.",
                "Toca «Reintentar».",
                "Si sigue igual, avisa a la base por teléfono o radio.",
            ),
        ),
        ACTUALIZAR to Texto(
            "Esta versión de la app ya no sirve: hace falta la nueva.",
            listOf(
                "Pide la versión nueva al administrador.",
                "Instálala encima de esta: no pierdes tu registro.",
                "Toca «Reintentar».",
            ),
        ),
        ACTIVAR to Texto(
            "Registrar este celular a tu nombre. Se hace una sola vez.",
            listOf(
                "Escribe tu DNI (8 números). Si eres extranjero, el número de tu carnet de extranjería.",
                "Escribe el código que te dio el administrador (8 letras y números). Sirve una sola vez y vence.",
                "Toca «Activar este celular».",
                "Si te equivocas 5 veces, el código se anula y tendrás que pedir otro.",
            ),
        ),
        AVISO to Texto(
            "Saber cómo usa la app tu ubicación y decidir si aceptas.",
            listOf(
                "Lee el aviso completo.",
                "Marca «He leído y entiendo este aviso».",
                "Toca «Acepto» o «No acepto».",
                "Si no aceptas, la emergencia y la confirmación de asistencia siguen funcionando. Puedes cambiar tu respuesta cuando quieras desde el inicio.",
            ),
        ),
        REVISION to Texto(
            "Dejar el celular listo para que la app funcione durante tu turno.",
            listOf(
                "Mira cada punto: «Listo», «Falta» o «Revisar a mano».",
                "En los que faltan, toca su botón, cambia el ajuste y vuelve a la app.",
                "Toca «Probar la alarma (5 segundos)» para comprobar que suena fuerte.",
                "Toca «Continuar». Puedes volver aquí desde el inicio con «Revisión del celular».",
            ),
        ),
        INICIO to Texto(
            "Tu pantalla principal: tu turno y lo que te toca hacer ahora.",
            listOf(
                "Si estás en peligro, toca el botón rojo «EMERGENCIA».",
                "Arriba aparece lo que debes responder ahora: el reporte de la ronda o la confirmación de asistencia.",
                "A la hora de tu turno (desde 10 minutos antes), toca «Empezar mi turno»: la app envía tu ubicación hasta que termine.",
                "En «Tu turno» ves tu sede y tu horario. Al llegar a tu puesto, toca «Reportar mi llegada».",
                "«Mi semana» muestra tus próximos turnos y «Mis horas», lo que llevas trabajado este mes.",
                "Para contar algo que pasó en tu puesto, toca «Reportar una ocurrencia».",
            ),
        ),
        LLEGADA to Texto(
            "El resultado de «Reportar mi llegada». Lo decide el servidor con su hora y tu ubicación.",
            listOf(
                "Lee lo que dice el servidor.",
                "Si aparece «Intentar de nuevo», acércate a tu puesto, espera unos segundos y tócalo.",
                "Si no aparece y tu llegada no quedó validada, avisa al operador: él decide.",
                "Si te autorizaron un doble turno y te quedas, toca «Reportar mi llegada» dentro de la sede: recién ahí cubres el puesto y cuentan tus horas extras.",
                "Toca «Volver al inicio».",
            ),
        ),
        EQUIPOS to Texto(
            "Anotar los equipos que recibiste al llegar a tu puesto.",
            listOf(
                "Marca cada equipo que recibiste.",
                "Responde si recibes arma y, si la recibes, marca sus accesorios.",
                "Si quieres, escribe un comentario.",
                "Toca «Enviar relevo de equipos». Lo que no marques se avisa a la base como faltante.",
            ),
        ),
        REPORTE to Texto(
            "El resultado de «Enviar mi reporte» de la ronda.",
            listOf(
                "Lee lo que dice el servidor.",
                "Si aparece «Intentar de nuevo», tócalo desde tu puesto.",
                "Toca «Volver al inicio».",
            ),
        ),
        NO_ASISTIRE to Texto(
            "Avisar que no asistirás a tu próximo turno, para que cubran tu puesto a tiempo.",
            listOf(
                "Escribe el motivo: es obligatorio.",
                "Toca «Enviar mi aviso».",
                "Este aviso no reemplaza el permiso formal.",
            ),
        ),
        OCURRENCIA to Texto(
            "Contar al centro de control algo que pasó en tu puesto, con fotos si ayudan.",
            listOf(
                "Escribe qué pasó (al menos 5 letras).",
                "Si ayuda, toca «Tomar una foto».",
                "Toca «Enviar al centro de control».",
                "Sin señal se guarda en el celular y se envía sola. La respuesta aparece en el inicio, en «Tus ocurrencias».",
            ),
        ),
        EMERGENCIA to Texto(
            "Pedir ayuda al centro de control ante un peligro real.",
            listOf(
                "Si puedes, escribe qué pasa (no es obligatorio).",
                "Toca el botón rojo para enviarla. Fuera de tu turno eliges si va tu ubicación.",
                "El centro de control recibe la alerta y te llama.",
                "Si aparece «Llamar a la central», también puedes llamar tú.",
            ),
        ),
        EMERGENCIA_ENVIADA to Texto(
            "Ver si tu emergencia llegó y si ya la atendieron.",
            listOf(
                "«Recibida»: el centro de control la tiene y te va a llamar.",
                "«Sin señal»: la app sigue intentando sola, hasta 30 minutos.",
                "«Atendida»: verás lo que escribió el centro de control.",
                "Toca «Volver al inicio» cuando quieras.",
            ),
        ),
        SEMANA to Texto(
            "Ver tus turnos de hoy y de los próximos 7 días.",
            listOf(
                "Cada día dice si trabajas (de día o de noche, con tu sede y tu horario), si eres retén o si es tu día libre.",
                "Si un día dice «Sin programar», consulta con la base.",
                "La base puede cambiar la programación: toca «Actualizar» para ver lo último.",
            ),
        ),
        HORAS to Texto(
            "Ver lo que llevas trabajado este mes, semana por semana.",
            listOf(
                "Cada día trabajado cuenta 12 horas normales; las horas extras son las de los dobles turnos autorizados en los que quedó registrada tu llegada.",
                "Ves tu hora de ingreso y de salida, tus faltas y tus días libres, igual que en el tareo.",
                "Si ves un error, consúltalo con tu supervisor: el centro de control puede corregirlo.",
                "Toca «Actualizar» para ver lo último.",
            ),
        ),
    )

    /** Todas las claves con texto. */
    val CLAVES: Set<String> get() = TEXTOS.keys

    /** El texto de una pantalla; null si esa pantalla no tiene ayuda (por ejemplo, «Cargando»). */
    fun de(clave: String?): Texto? = clave?.let { TEXTOS[it] }
}
