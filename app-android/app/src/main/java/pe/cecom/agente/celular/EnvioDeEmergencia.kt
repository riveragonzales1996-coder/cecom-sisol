package pe.cecom.agente.celular

import android.content.Context
import android.os.SystemClock
import java.time.Instant
import pe.cecom.agente.datos.Almacen
import pe.cecom.agente.datos.Api
import pe.cecom.agente.datos.EmergenciaPendiente
import pe.cecom.agente.datos.Modelos
import pe.cecom.agente.datos.Pendientes
import pe.cecom.agente.datos.ResultadoEmergencia
import pe.cecom.agente.datos.UbicacionEmergencia
import pe.cecom.agente.logica.EmergenciaReglas
import pe.cecom.agente.logica.Horas
import pe.cecom.agente.logica.Textos

/**
 * Envío de la emergencia (F2.4). Se guarda antes de enviarla: si no hay señal o la app se cierra,
 * se sigue intentando sola (al abrir la app, con el envío de ubicaciones del turno, apenas Android
 * vea internet y con el refresco de cada hora) hasta 30 minutos; después ya no, porque llegaría como
 * nueva, y el agente recibe el aviso de que NO salió, aunque siga sin señal ([VigiaEmergencia]). La
 * ubicación va solo si toca (D204), aparte de las del turno.
 */
object EnvioDeEmergencia {

    private const val RUTA = "/api/app/v1/emergencia"

    private val candado = Any()

    /**
     * La emergencia que la pantalla le está mostrando al agente: la última que pulsó, mientras se
     * envía (null si no hay ninguna a la vista). La pone la pantalla; el envío de fondo solo la lee.
     */
    @Volatile
    var enPantalla: String? = null

    /** La ubicación con la que una emergencia llegó al servidor: su precisión y cuándo se tomó. */
    data class Salida(val precisionM: Double, val horaMs: Long)

    sealed interface Intento {
        data object SinPendiente : Intento
        data object SinConexion : Intento
        data object SinRegistro : Intento

        /**
         * Llegó al servidor; [salida] es la ubicación con la que salió (null, sin ella). [avisar]: la
         * envió el fondo y la pantalla no se lo está mostrando al agente. Hallazgo 204: con la
         * pantalla de la emergencia abierta no suena nada, para no delatar a un agente escondido.
         */
        data class Enviada(
            val resultado: ResultadoEmergencia,
            val salida: Salida?,
            val avisar: Boolean,
        ) : Intento

        /** Hallazgo 201: el agente pulsó otra vez; la guardada es esa, que lleva también lo de esta. */
        data object Reemplazada : Intento

        /** El servidor no la aceptó (por ejemplo, demasiadas seguidas): no se reintenta. */
        data class Rechazada(val mensaje: String) : Intento

        /**
         * Pasaron 30 minutos sin poder enviarla: ya no se envía. Hallazgo 186: no es «recibida». Quien
         * llama muestra [Avisos.emergenciaVencida].
         */
        data object Vencida : Intento
    }

    /**
     * Guarda la emergencia que se va a enviar y devuelve la que quedó guardada. Hallazgo 193: si la
     * anterior todavía no salió, la nueva lleva también su texto, su hora y su ubicación: pulsar otra
     * vez sin señal no borra la primera.
     *
     * Hallazgo 201: sale con el número y la hora de la NUEVA, y con sus propios 30 minutos. Con el
     * número de la anterior, si el servidor ya la tenía (solo se perdió la respuesta) y la central ya
     * la había atendido, la segunda no sonaba y el agente leía «recibida». Si la anterior sigue sin
     * atender, el servidor no hace sonar otra alarma (D154).
     *
     * Hallazgo 187: pide a Android que la envíe apenas haya internet, aunque la app se cierre.
     */
    fun guardar(c: Context, e: EmergenciaPendiente): EmergenciaPendiente {
        val guardada = synchronized(candado) {
            val almacen = Almacen(c)
            val anterior = Pendientes.emergenciaDeJson(almacen.emergenciaPendiente)?.takeIf { vigente(c, it) }
            val junta = if (anterior == null) {
                e
            } else {
                e.copy(
                    texto = EmergenciaReglas.textoJunto(
                        nuevo = e.texto,
                        anterior = anterior.texto,
                        horaAnterior = Horas.hora(Instant.ofEpochMilli(anterior.creadaMs)),
                        maximo = Modelos.MAXIMO_TEXTO_EMERGENCIA,
                    ),
                    conUbicacion = anterior.conUbicacion || e.conUbicacion,
                    ubicacion = e.ubicacion ?: anterior.ubicacion,
                )
            }
            almacen.emergenciaPendiente = Pendientes.emergenciaAJson(junta)
            junta
        }
        TrabajoRefresco.enviarCuandoHayaRed(c)
        // Hallazgo 194: ese envío espera internet; el aviso de que NO salió no puede depender de él.
        VigiaEmergencia.revisar(c)
        return guardada
    }

    fun pendiente(c: Context): EmergenciaPendiente? = Pendientes.emergenciaDeJson(Almacen(c).emergenciaPendiente)

    /**
     * Hallazgo 255: la app va a borrar su registro (el servidor ya no reconoce este celular) y con él
     * la emergencia guardada, que ya no podrá salir. Si hay una, el agente recibe ANTES el aviso de
     * que NO salió: una vez borrada, el aviso de los 30 minutos ya no tendría nada que avisar. Lo
     * llaman los tres sitios que borran el registro (la pantalla, el envío del turno y el refresco).
     *
     * @return si había una emergencia esperando
     */
    fun avisarSiQuedaSinSalir(c: Context): Boolean {
        if (pendiente(c) == null) return false
        Avisos.emergenciaNoSalio(c, Textos.EMERGENCIA_SIN_REGISTRO)
        return true
    }

    /**
     * Hallazgo 194: quita la emergencia guardada si ya venció, sin hablar con el servidor. Si
     * devuelve true, quien llama le avisa al agente que NO salió: una sola vez, porque la siguiente
     * revisión ya no la encuentra.
     */
    fun quitarSiVencio(c: Context): Boolean = synchronized(candado) {
        val almacen = Almacen(c)
        val guardada = Pendientes.emergenciaDeJson(almacen.emergenciaPendiente)
        val vencio = guardada != null && !vigente(c, guardada)
        if (vencio) almacen.emergenciaPendiente = null
        vencio
    }

    /** Cuánto falta para la alarma del aviso de que NO salió; null si no hay ninguna esperando. */
    fun avisarEnMs(c: Context): Long? = pendiente(c)?.let { EmergenciaReglas.esperaDelAvisoMs(edadMs(c, it)) }

    /** Si la emergencia con ese número ya llegó al servidor (la envió la pantalla o el fondo). */
    fun entregada(c: Context, uuid: String): Boolean = Almacen(c).emergenciaEntregada == uuid

    /** La ubicación con la que llegó la última emergencia entregada (null, sin ella). */
    fun salidaEntregada(c: Context): Salida? {
        val almacen = Almacen(c)
        val precision = almacen.entregadaPrecision ?: return null
        val hora = almacen.entregadaHoraMs ?: return null
        return Salida(precision, hora)
    }

    /**
     * Anota que esta emergencia llegó, tal como salió, y la quita de las guardadas. Solo si todavía es
     * la guardada: la respuesta tardía de una anterior no toca a la nueva (hallazgo 201). Devuelve si
     * la anotó este envío: la pantalla y el fondo pueden estar enviando la misma a la vez.
     */
    private fun anotarEntregada(c: Context, e: EmergenciaPendiente): Boolean = synchronized(candado) {
        val almacen = Almacen(c)
        val esLaGuardada = Pendientes.emergenciaDeJson(almacen.emergenciaPendiente)?.uuid == e.uuid
        if (esLaGuardada) {
            val salida = salida(e)
            almacen.anotarEntregada(e.uuid, salida?.precisionM, salida?.horaMs)
            almacen.emergenciaPendiente = null
        }
        esLaGuardada
    }

    private fun salida(e: EmergenciaPendiente): Salida? =
        e.ubicacion?.takeIf { e.conUbicacion }?.let { Salida(it.precisionM, it.horaToma.toEpochMilli()) }

    /** Llegó una ubicación mientras la emergencia esperaba señal: sale con ella. */
    fun conUbicacion(c: Context, uuid: String, u: UbicacionEmergencia) {
        synchronized(candado) {
            val almacen = Almacen(c)
            val e = Pendientes.emergenciaDeJson(almacen.emergenciaPendiente) ?: return
            val antes = e.ubicacion
            val reemplaza = EmergenciaReglas.reemplaza(
                antes?.precisionM,
                antes?.horaToma?.toEpochMilli(),
                u.precisionM,
                u.horaToma.toEpochMilli(),
            )
            if (e.uuid != uuid || !reemplaza) return
            almacen.emergenciaPendiente = Pendientes.emergenciaAJson(e.copy(ubicacion = u))
        }
    }

    /**
     * Envía la emergencia guardada, si hay una y todavía vale. Fuera del hilo de la pantalla.
     *
     * Hallazgo 190: el candado no se retiene mientras se habla con el servidor (puede tardar hasta
     * 30 segundos): guardar otra emergencia desde la pantalla no queda esperando. Si dos envíos salen
     * a la vez, el servidor reconoce el mismo número y no la duplica.
     *
     * @param solo la pantalla pide enviar la suya y ninguna otra (hallazgo 201); null: la que haya
     * @param api con qué se habla con el servidor; solo las pruebas ponen otro
     */
    fun enviarPendiente(
        c: Context,
        base: String,
        secreto: String,
        solo: String? = null,
        api: Api = Api(base, secreto),
    ): Intento {
        val almacen = Almacen(c)
        val e = synchronized(candado) {
            val guardada = Pendientes.emergenciaDeJson(almacen.emergenciaPendiente) ?: return Intento.SinPendiente
            if (solo != null && guardada.uuid != solo) return Intento.Reemplazada
            if (!vigente(c, guardada)) {
                almacen.emergenciaPendiente = null
                return Intento.Vencida
            }
            guardada
        }
        val cuerpo = Modelos.cuerpoEmergencia(
            e.uuid,
            e.texto,
            Instant.ofEpochMilli(e.creadaMs),
            if (e.conUbicacion) e.ubicacion else null,
        )
        return when (val r = api.post(RUTA, cuerpo)) {
            is Api.Respuesta.Bien -> {
                // Hallazgo 261: solo cuenta como entregada si el servidor lo confirma con su código.
                // Antes bastaba cualquier respuesta 200, aunque viniera vacía, y la app armaba el
                // «recibida» por su cuenta. Sin la confirmación no se anota ni se borra: se sigue
                // intentando y, si no sale, a los 30 minutos el agente recibe el aviso de que NO salió.
                val resultado = Modelos.resultadoEmergencia(r.cuerpo)
                if (resultado == null || !EmergenciaReglas.confirmada(resultado.codigo)) {
                    Intento.SinConexion
                } else {
                    val laAnoto = anotarEntregada(c, e)
                    Intento.Enviada(resultado, salida(e), avisar = laAnoto && enPantalla != e.uuid)
                }
            }
            is Api.Respuesta.Rechazo -> when {
                r.estado == 401 -> {
                    // Hallazgo 255: el servidor ya no reconoce este celular. Antes de borrarla, el
                    // agente tiene que saber que su pedido de ayuda NO salió: antes solo veía «este
                    // celular ya no está registrado» y nada le decía que llamara a la central.
                    Avisos.emergenciaNoSalio(c, Textos.EMERGENCIA_SIN_REGISTRO)
                    synchronized(candado) { quitar(almacen, e.uuid) }
                    Intento.SinRegistro
                }
                // Ocupado o «espera»: no se pierde, se sigue intentando.
                EmergenciaReglas.seReintenta(r.estado, r.codigo) -> Intento.SinConexion
                // Hallazgo 261: una respuesta «correcta» que no es del sistema (por ejemplo, la
                // página de entrada de un Wi-Fi) no confirma ni rechaza nada: se sigue intentando.
                r.estado in 200..299 -> Intento.SinConexion
                else -> {
                    synchronized(candado) { quitar(almacen, e.uuid) }
                    Intento.Rechazada(r.mensaje.ifBlank { "El servidor no aceptó la emergencia (código ${r.estado})." })
                }
            }
            is Api.Respuesta.SinConexion -> Intento.SinConexion
        }
    }

    /** Qué pasó con una ubicación mejor de una emergencia que ya salió. */
    enum class EnvioUbicacion {
        /** El centro de control la tiene. */
        ENVIADA,

        /**
         * No se guardó (la emergencia ya tiene todas las que admite o ya pasó): no se insiste y la
         * pantalla no dice «se envió» (hallazgo 157).
         */
        NO_GUARDADA,

        /** Sin señal, ocupado o «espera»: se intenta después. */
        OTRA_VEZ,
    }

    /** Una ubicación mejor de una emergencia que ya salió. Fuera del hilo de la pantalla. */
    fun enviarUbicacion(base: String, secreto: String, uuid: String, u: UbicacionEmergencia): EnvioUbicacion =
        when (val r = Api(base, secreto).post("$RUTA/$uuid/ubicacion", Modelos.cuerpoUbicacion(u))) {
            is Api.Respuesta.Bien ->
                if (Modelos.resultadoEmergencia(r.cuerpo)?.codigo == UBICACION_NO_GUARDADA) {
                    EnvioUbicacion.NO_GUARDADA
                } else {
                    EnvioUbicacion.ENVIADA
                }
            is Api.Respuesta.Rechazo ->
                if (EmergenciaReglas.seReintenta(r.estado, r.codigo)) EnvioUbicacion.OTRA_VEZ else EnvioUbicacion.NO_GUARDADA
            is Api.Respuesta.SinConexion -> EnvioUbicacion.OTRA_VEZ
        }

    /** Lo que responde el servidor si la ubicación nueva no se guardó (hallazgo 157). */
    private const val UBICACION_NO_GUARDADA = "UBICACION_NO_GUARDADA"

    /** Si la emergencia guardada todavía vale la pena enviarla (30 minutos, medidos con el reloj interno). */
    private fun vigente(c: Context, e: EmergenciaPendiente): Boolean = EmergenciaReglas.vigenteConEdad(edadMs(c, e))

    /** Cuánto lleva guardada. */
    private fun edadMs(c: Context, e: EmergenciaPendiente): Long = EmergenciaReglas.edadMs(
        creadaMs = e.creadaMs,
        ahoraMs = System.currentTimeMillis(),
        relojCreadaMs = e.relojMs,
        relojAhoraMs = SystemClock.elapsedRealtime(),
        mismoArranque = e.arranque != null && e.arranque == Celular.arranque(c),
    )

    /** Quita la emergencia guardada solo si sigue siendo esa. Con el candado tomado. */
    private fun quitar(almacen: Almacen, uuid: String) {
        if (Pendientes.emergenciaDeJson(almacen.emergenciaPendiente)?.uuid == uuid) {
            almacen.emergenciaPendiente = null
        }
    }
}
