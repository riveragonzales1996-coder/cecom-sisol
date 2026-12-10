package pe.cecom.agente.celular

import android.content.Context
import java.time.Instant
import pe.cecom.agente.datos.Almacen
import pe.cecom.agente.datos.Api
import pe.cecom.agente.datos.EmergenciaPendiente
import pe.cecom.agente.datos.Modelos
import pe.cecom.agente.datos.Pendientes
import pe.cecom.agente.datos.ResultadoEmergencia
import pe.cecom.agente.datos.UbicacionEmergencia
import pe.cecom.agente.logica.EmergenciaReglas

/**
 * Envío de la emergencia (F2.4). Se guarda antes de enviarla: si no hay señal o la app se cierra,
 * se sigue intentando sola (al abrir la app, con el envío de ubicaciones del turno o con el
 * refresco de cada hora) hasta 30 minutos; después ya no, porque llegaría como nueva. La ubicación
 * va solo si toca (D204), aparte de las del turno.
 */
object EnvioDeEmergencia {

    private const val RUTA = "/api/app/v1/emergencia"

    private val candado = Any()

    sealed interface Intento {
        data object SinPendiente : Intento
        data object SinConexion : Intento
        data object SinRegistro : Intento
        data class Enviada(val resultado: ResultadoEmergencia) : Intento

        /** El servidor no la aceptó (por ejemplo, demasiadas seguidas): no se reintenta. */
        data class Rechazada(val mensaje: String) : Intento
    }

    fun guardar(c: Context, e: EmergenciaPendiente) {
        synchronized(candado) { Almacen(c).emergenciaPendiente = Pendientes.emergenciaAJson(e) }
    }

    fun pendiente(c: Context): EmergenciaPendiente? = Pendientes.emergenciaDeJson(Almacen(c).emergenciaPendiente)

    /** Llegó una ubicación mientras la emergencia esperaba señal: sale con ella. */
    fun conUbicacion(c: Context, uuid: String, u: UbicacionEmergencia) {
        synchronized(candado) {
            val almacen = Almacen(c)
            val e = Pendientes.emergenciaDeJson(almacen.emergenciaPendiente) ?: return
            if (e.uuid != uuid || !EmergenciaReglas.mejor(e.ubicacion?.precisionM, u.precisionM)) return
            almacen.emergenciaPendiente = Pendientes.emergenciaAJson(e.copy(ubicacion = u))
        }
    }

    /** Envía la emergencia guardada, si hay una y todavía vale. Fuera del hilo de la pantalla. */
    fun enviarPendiente(c: Context, base: String, secreto: String): Intento {
        synchronized(candado) {
            val almacen = Almacen(c)
            val e = Pendientes.emergenciaDeJson(almacen.emergenciaPendiente) ?: return Intento.SinPendiente
            if (!EmergenciaReglas.vigente(e.creadaMs, System.currentTimeMillis())) {
                almacen.emergenciaPendiente = null
                return Intento.SinPendiente
            }
            val cuerpo = Modelos.cuerpoEmergencia(
                e.uuid,
                e.texto,
                Instant.ofEpochMilli(e.creadaMs),
                if (e.conUbicacion) e.ubicacion else null,
            )
            return when (val r = Api(base, secreto).post(RUTA, cuerpo)) {
                is Api.Respuesta.Bien -> {
                    almacen.emergenciaPendiente = null
                    val resultado = Modelos.resultadoEmergencia(r.cuerpo)
                        ?: ResultadoEmergencia("RECIBIDA", "El centro de control recibió tu emergencia.", null)
                    Intento.Enviada(resultado)
                }
                is Api.Respuesta.Rechazo -> when {
                    r.estado == 401 -> {
                        almacen.emergenciaPendiente = null
                        Intento.SinRegistro
                    }
                    // Ocupado o «espera un minuto»: no se pierde, se sigue intentando.
                    EmergenciaReglas.seReintenta(r.estado, r.codigo) -> Intento.SinConexion
                    else -> {
                        almacen.emergenciaPendiente = null
                        Intento.Rechazada(r.mensaje.ifBlank { "El servidor no aceptó la emergencia (código ${r.estado})." })
                    }
                }
                is Api.Respuesta.SinConexion -> Intento.SinConexion
            }
        }
    }

    /**
     * Una ubicación mejor de una emergencia que ya salió. false si no se pudo enviar (sin señal). Fuera
     * del hilo de la pantalla.
     */
    fun enviarUbicacion(base: String, secreto: String, uuid: String, u: UbicacionEmergencia): Boolean =
        when (val r = Api(base, secreto).post("$RUTA/$uuid/ubicacion", Modelos.cuerpoUbicacion(u))) {
            is Api.Respuesta.Bien -> true
            // Rechazada (por ejemplo, la emergencia ya pasó): no se insiste. Ocupado o «espera un
            // minuto»: se intenta después.
            is Api.Respuesta.Rechazo -> !EmergenciaReglas.seReintenta(r.estado, r.codigo)
            is Api.Respuesta.SinConexion -> false
        }
}
