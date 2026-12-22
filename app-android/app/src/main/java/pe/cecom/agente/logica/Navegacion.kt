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

    /**
     * La pantalla que toca después de leer el inicio. Hallazgo 242: la emergencia va ANTES que el
     * aviso de ubicación pendiente y que la revisión del celular. Antes iba después: con el aviso
     * pendiente, la consulta que la pantalla de la emergencia hace cada tanto sacaba al agente de
     * su emergencia y lo dejaba frente al texto legal.
     *
     * @param versionVieja si el servidor ya no acepta esta versión de la app
     * @param avisoPendiente si falta responder el aviso de ubicación vigente
     * @param faltaRevision si acaba de activar el celular o todavía no pasó por su revisión
     */
    fun trasLeerInicio(actual: Vista, versionVieja: Boolean, avisoPendiente: Boolean, faltaRevision: Boolean): Destino =
        when {
            versionVieja -> Destino.ACTUALIZAR
            enEmergencia(actual) -> Destino.LA_MISMA
            avisoPendiente -> Destino.AVISO
            faltaRevision -> Destino.REVISION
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

    /** Donde no hay nada que poner al día: todavía no hay datos, o la app está por leerlos. */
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
