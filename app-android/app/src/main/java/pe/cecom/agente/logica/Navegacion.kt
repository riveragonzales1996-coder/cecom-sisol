package pe.cecom.agente.logica

/**
 * A qué pantalla va la app y cuándo vuelve a leer del servidor, sin Android: se prueba en la PC.
 *
 * Las reglas de fondo (auditoría de la app, hallazgos 230, 234 y 242): el botón EMERGENCIA está a
 * la vista también sin conexión y con el aviso de ubicación pendiente; una lectura del servidor
 * nunca saca al agente de su emergencia; y lo que la app muestra se pone al día cada vez que vuelve
 * a la vista, esté en la pantalla que esté.
 */
object Navegacion {

    /** Las pantallas de la app, por su nombre (la pantalla en sí es «Pantalla», en EstadoApp). */
    enum class Vista {
        CARGANDO, SERVIDOR, SIN_CONEXION, ACTUALIZAR, ACTIVAR, AVISO, REVISION, INICIO, LLEGADA,
        EQUIPOS, REPORTE, NO_ASISTIRE, OCURRENCIA, EMERGENCIA, EMERGENCIA_ENVIADA, SEMANA, HORAS,
    }

    /** A dónde va la app después de leer el inicio del servidor. */
    enum class Destino { ACTUALIZAR, AVISO, REVISION, INICIO, LA_MISMA }

    /** Si el agente está pidiendo ayuda o mirando cómo va su emergencia. */
    fun enEmergencia(actual: Vista): Boolean = actual == Vista.EMERGENCIA || actual == Vista.EMERGENCIA_ENVIADA

    /** Lo que el agente está haciendo o leyendo: una lectura del servidor no lo saca de ahí. */
    private val SE_CONSERVAN = setOf(
        Vista.AVISO, Vista.REVISION, Vista.OCURRENCIA, Vista.LLEGADA, Vista.EQUIPOS, Vista.REPORTE,
        Vista.NO_ASISTIRE, Vista.SEMANA, Vista.HORAS,
    )

    /** Las que solo dicen cómo salió algo que el agente hizo en un turno. Ahí no escribe nada. */
    private val RESULTADO_DE_UN_TURNO = setOf(Vista.LLEGADA, Vista.REPORTE)

    /**
     * Hallazgo 293: si el resultado que está a la vista («Llegada validada», «Reporte registrado»)
     * es de otro turno. Si Android no cerraba la app, el agente la abría al turno siguiente, veía el
     * «Llegada validada» de ayer, creía que ya había marcado y guardaba el celular.
     *
     * Con una acción del agente en curso no se le cambia la pantalla a medias. Eso cubre también la
     * lectura que la app hace apenas muestra un resultado: ese acaba de salir y se queda.
     *
     * @param delResultado su turno cuando salió ese resultado
     * @param turnoAhora el turno que el servidor acaba de decir; null si ya no tiene ninguno
     */
    fun resultadoDeOtroTurno(actual: Vista, delResultado: DelTurno?, turnoAhora: String?, ahoraMs: Long, ocupado: Boolean): Boolean =
        actual in RESULTADO_DE_UN_TURNO && !ocupado &&
            (delResultado?.clave != turnoAhora || resultadoVencido(actual, delResultado, ahoraMs, ocupado))

    /**
     * De qué turno es un resultado y hasta cuándo vale. En un doble turno la app todavía ve como suyo
     * el PRÓXIMO turno programado: por eso no alcanza con la clave y se guarda también la hora de fin.
     *
     * @param venceMs hora de fin del turno en que salió (del servidor); null si no se conoce
     */
    data class DelTurno(val clave: String?, val venceMs: Long?)

    /** El fin más cercano de los que todavía no pasaron (0 = no se conoce); null si no hay ninguno. */
    fun vence(finesMs: List<Long>, ahoraMs: Long): Long? = finesMs.filter { it > ahoraMs }.minOrNull()

    /** Si el resultado a la vista es de un turno que ya terminó. Se sabe con la hora, también sin señal. */
    fun resultadoVencido(actual: Vista, delResultado: DelTurno?, ahoraMs: Long, ocupado: Boolean): Boolean =
        actual in RESULTADO_DE_UN_TURNO && !ocupado && delResultado?.venceMs != null && ahoraMs >= delResultado.venceMs

    /**
     * La pantalla que toca después de leer el inicio. Hallazgo 242: la emergencia va ANTES que el
     * aviso de ubicación pendiente y que la revisión del celular. Antes iba después: con el aviso
     * pendiente, la consulta que la pantalla de la emergencia hace cada tanto sacaba al agente de
     * su emergencia y lo dejaba frente al texto legal.
     *
     * @param versionVieja si el servidor ya no acepta esta versión de la app
     * @param avisoPendiente si falta responder el aviso de ubicación vigente
     * @param faltaRevision si acaba de activar el celular o todavía no pasó por su revisión
     * @param resultadoViejo si lo que tiene a la vista es un resultado de otro turno (hallazgo 293,
     *     [resultadoDeOtroTurno]): se va al inicio, donde está el botón de hoy
     */
    fun trasLeerInicio(
        actual: Vista,
        versionVieja: Boolean,
        avisoPendiente: Boolean,
        faltaRevision: Boolean,
        resultadoViejo: Boolean,
    ): Destino =
        when {
            versionVieja -> Destino.ACTUALIZAR
            enEmergencia(actual) -> Destino.LA_MISMA
            avisoPendiente -> Destino.AVISO
            faltaRevision -> Destino.REVISION
            resultadoViejo -> Destino.INICIO
            actual in SE_CONSERVAN -> Destino.LA_MISMA
            else -> Destino.INICIO
        }

    /**
     * Si una lectura del servidor que falló puede poner la pantalla «Sin conexión».
     *
     * Hallazgo 230: nunca mientras el agente está en su emergencia. La emergencia se envía también
     * sin los datos del inicio, y al terminar de enviarla la app vuelve a leer el inicio; con mala
     * señal esa lectura lo sacaba de la pantalla «Recibida».
     *
     * Hallazgo 234: tampoco si la lectura la hizo la app sola (al volver a la vista) mientras el
     * agente escribe o mira otra cosa: lo que no se pudo leer no le quita lo que tiene delante.
     *
     * @param silencioso si la lectura la hizo la app sola, sin que el agente tocara nada
     */
    fun pasaASinConexion(actual: Vista, silencioso: Boolean): Boolean = when {
        enEmergencia(actual) -> false
        silencioso && actual in SE_CONSERVAN -> false
        else -> true
    }

    /**
     * Hallazgo 230: si la pantalla «Sin conexión» muestra el botón EMERGENCIA. Solo hace falta que
     * el celular esté registrado y que haya un servidor al que enviarla: la emergencia queda
     * guardada y se sigue intentando sola.
     */
    fun emergenciaSinConexion(tieneRegistro: Boolean, hayServidor: Boolean): Boolean = tieneRegistro && hayServidor

    /** Hallazgo 294: cada cuánto reintenta sola la pantalla «Sin conexión». */
    const val REINTENTO_SIN_CONEXION_MS = 30_000L

    /**
     * Hallazgo 294: si «Sin conexión» vuelve a intentar sola, al volver a la app y cada
     * [REINTENTO_SIN_CONEXION_MS]. Antes esperaba a que el agente tocara «Reintentar»: volvía la señal
     * y la app seguía ahí, sin botón de llegada ni envío. Con la app oculta no se reintenta, y nunca
     * hay dos lecturas a la vez (tampoco con la del botón).
     *
     * @param aLaVista si el agente tiene la app delante (hallazgo 280)
     * @param conectando si ya hay un intento en curso, de la app o del botón
     */
    fun reintentaSola(actual: Vista, aLaVista: Boolean, ocupado: Boolean, conectando: Boolean): Boolean =
        actual == Vista.SIN_CONEXION && aLaVista && !ocupado && !conectando

    /**
     * Si la app todavía se está abriendo: conectando, o en «Sin conexión» esperando la señal. Solo
     * ahí lo que trae un intento de conexión cambia la pantalla: si mientras tanto el agente abrió
     * EMERGENCIA, no se le quita (hallazgo 294).
     */
    fun abriendo(actual: Vista): Boolean = actual == Vista.CARGANDO || actual == Vista.SIN_CONEXION

    /**
     * A dónde lleva «Volver al inicio» (o «Cancelar»). Hallazgo 242: con el aviso de ubicación
     * pendiente se vuelve al aviso, para que cancelar la emergencia no sirva para saltárselo. Sin
     * datos del inicio hay que leerlos de nuevo.
     */
    fun alVolverAlInicio(hayDatos: Boolean, avisoPendiente: Boolean): Vista = when {
        !hayDatos -> Vista.CARGANDO
        avisoPendiente -> Vista.AVISO
        else -> Vista.INICIO
    }

    /**
     * Hallazgo 236: si se pone en pantalla el mensaje de algo que terminó solo, de fondo (la subida
     * de una ocurrencia, que ya no deja la app «ocupada»). Mientras tanto el agente pudo hacer otra
     * cosa: el mensaje no tapa el de esa otra acción ni aparece sobre su emergencia.
     */
    fun mensajeDeFondo(hayOtroALaVista: Boolean, actual: Vista): Boolean = !hayOtroALaVista && !enEmergencia(actual)

    /**
     * Donde no hay nada que poner al día: todavía no hay datos, o la app está por leerlos. «Sin
     * conexión» también, porque tiene su propio reintento ([reintentaSola], hallazgo 294).
     */
    private val SIN_LECTURA_AL_VOLVER = setOf(
        Vista.SERVIDOR, Vista.CARGANDO, Vista.SIN_CONEXION, Vista.ACTIVAR, Vista.ACTUALIZAR,
    )

    /**
     * Hallazgo 234: si al volver la app a la vista se lee otra vez el inicio. Antes solo se hacía
     * en la pantalla de inicio: quien dejaba la app en un resultado («Reporte», «Llegada», «Mi
     * semana»…) seguía con los datos del turno anterior y el envío de su ubicación no empezaba.
     * Ahora también en las pantallas de trabajo y de resultado (la lectura las deja como están).
     *
     * @param hayDatos si la app ya tiene los datos del inicio
     * @param ocupado si hay una acción del agente en curso (esa ya lee al terminar)
     */
    fun leerAlVolver(actual: Vista, hayDatos: Boolean, ocupado: Boolean): Boolean =
        hayDatos && !ocupado && actual !in SIN_LECTURA_AL_VOLVER

    /** Qué hace la app cuando el agente toca uno de sus avisos (o la alarma) con la app ya abierta. */
    enum class AlTocarAviso { IR_AL_INICIO, REINTENTAR, NADA }

    /** Las pantallas que solo muestran un resultado: ahí el agente ya no está haciendo nada. */
    private val DE_RESULTADO = setOf(Vista.REPORTE, Vista.LLEGADA, Vista.SEMANA, Vista.HORAS)

    /**
     * Segunda revisión de la auditoría (sobre los hallazgos 229 y 249): tocar un aviso ya no
     * reinicia la pantalla, y eso está bien para no perder lo que el agente escribe. Pero el toque
     * es una orden: el agente quiere ir a hacer lo que el aviso le pide («Enviar mi reporte»,
     * responder si asistirá…), y eso está en el inicio. Antes, si la app había quedado en un
     * resultado, tocar la alarma de la ronda callaba la alarma y dejaba a la vista el «Reporte
     * registrado · Listo» de la ronda anterior, sin el botón para enviar el de esta.
     *
     * Desde un resultado se va al inicio; desde «Sin conexión» se reintenta, como hacía el toque
     * antes. En todas las demás no cambia nada: lo que el agente escribe, su emergencia, el aviso
     * de ubicación y la revisión del celular se quedan como están.
     *
     * @param ocupado si hay una acción del agente en curso (no se le cambia la pantalla a medias)
     */
    fun alTocarAviso(actual: Vista, ocupado: Boolean): AlTocarAviso = when {
        ocupado -> AlTocarAviso.NADA
        actual in DE_RESULTADO -> AlTocarAviso.IR_AL_INICIO
        actual == Vista.SIN_CONEXION -> AlTocarAviso.REINTENTAR
        else -> AlTocarAviso.NADA
    }
}
