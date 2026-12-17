package pe.cecom.agente.celular

import android.content.Context
import android.os.SystemClock
import java.time.Instant
import pe.cecom.agente.datos.AgendaGuardada
import pe.cecom.agente.datos.Almacen
import pe.cecom.agente.datos.Api
import pe.cecom.agente.datos.ColaUbicaciones
import pe.cecom.agente.datos.Modelos

/**
 * Reportes hechos sin señal (D198): se guardan con la hora en que el agente los hizo (reloj interno
 * del celular, D168) y se envían solos al volver la señal, después de las ubicaciones. Si llegan con
 * la ronda ya cerrada, no se aceptan solos: los revisa el centro de control.
 */
object EnvioDeReportes {

    private const val RUTA = "/api/app/v1/reportes"

    /** Más de un día guardado ya no sirve: se descarta. */
    private const val VENCE_MS = 24L * 60 * 60 * 1000

    private val candado = Any()

    /** Guarda un reporte que no se pudo enviar. */
    fun guardar(c: Context, uuid: String, horaCelular: Instant, relojInternoMs: Long, ronda: Long) {
        synchronized(candado) {
            val almacen = Almacen(c)
            val lista = AgendaGuardada.pendientesDeJson(almacen.reportesPendientes)
            if (lista.any { it.uuid == uuid }) return
            almacen.reportesPendientes = AgendaGuardada.pendientesAJson(
                lista + AgendaGuardada.ReportePendiente(uuid, horaCelular.toEpochMilli(), relojInternoMs, Celular.arranque(c), ronda),
            )
        }
    }

    /** D244: el reporte ya tuvo respuesta del servidor: deja de estar guardado. */
    fun quitar(c: Context, uuid: String) {
        synchronized(candado) {
            val almacen = Almacen(c)
            val lista = AgendaGuardada.pendientesDeJson(almacen.reportesPendientes)
            if (lista.none { it.uuid == uuid }) return
            almacen.reportesPendientes = AgendaGuardada.pendientesAJson(lista.filter { it.uuid != uuid })
        }
    }

    fun hayPendientes(c: Context): Boolean = AgendaGuardada.pendientesDeJson(Almacen(c).reportesPendientes).isNotEmpty()

    /**
     * Envía los reportes guardados. Solo cuando ya no queda ninguna ubicación por enviar: el servidor
     * decide con la ubicación de ese momento (regla 1). Sin señal, los conserva para la próxima vez.
     * Se llama fuera del hilo de la pantalla.
     *
     * @return false si el servidor ya no reconoce este celular (401)
     */
    fun enviarPendientes(c: Context, base: String, secreto: String): Boolean {
        if (ColaUbicaciones.de(c).cuantas() > 0) return true
        synchronized(candado) {
            val almacen = Almacen(c)
            val lista = AgendaGuardada.pendientesDeJson(almacen.reportesPendientes)
            if (lista.isEmpty()) return true
            val api = Api(base, secreto)
            val quedan = mutableListOf<AgendaGuardada.ReportePendiente>()
            var registrado = true
            for (p in lista) {
                if (!registrado) break
                val reloj = SystemClock.elapsedRealtime()
                val demora = AgendaGuardada.demora(p, reloj, Celular.arranque(c))
                if (demora != null && demora > VENCE_MS) continue
                val cuerpo = Modelos.cuerpoReporte(p.uuid, Instant.ofEpochMilli(p.horaCelularMs), demora)
                when (val r = api.post(RUTA, cuerpo)) {
                    is Api.Respuesta.Bien ->
                        Modelos.resultadoReporte(r.cuerpo)?.let { Avisos.reporteEnviado(c, it.mensaje) }
                    is Api.Respuesta.Rechazo -> when {
                        r.estado == 401 -> registrado = false
                        // Falta aceptar el aviso, el servidor está ocupado o pidió esperar (tope de
                        // reportes seguidos, hallazgo 110): se intenta después.
                        r.estado == 409 || r.estado == 429 || r.estado >= 500 -> quedan.add(p)
                        // Lo demás no se arregla reenviándolo.
                        else -> Unit
                    }
                    is Api.Respuesta.SinConexion -> quedan.add(p)
                }
            }
            almacen.reportesPendientes = if (registrado) AgendaGuardada.pendientesAJson(quedan) else null
            return registrado
        }
    }
}
