package pe.cecom.agente.celular

import android.content.Context
import android.os.SystemClock
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean
import pe.cecom.agente.datos.AgendaGuardada
import pe.cecom.agente.datos.Almacen
import pe.cecom.agente.datos.Api
import pe.cecom.agente.datos.ColaUbicaciones
import pe.cecom.agente.datos.Modelos
import pe.cecom.agente.logica.Envios
import pe.cecom.agente.logica.Horas
import pe.cecom.agente.logica.Pendiente
import pe.cecom.agente.logica.Textos

/**
 * Reportes hechos sin señal (D198): se guardan con la hora en que el agente los hizo (reloj interno
 * del celular, D168) y se envían solos al volver la señal, después de las ubicaciones. Si llegan con
 * la ronda ya cerrada, no se aceptan solos: los revisa el centro de control.
 */
object EnvioDeReportes {

    private const val RUTA = "/api/app/v1/reportes"

    /** Más de un día guardado ya no sirve: se descarta (y se le avisa al agente, hallazgo 260). */
    private const val VENCE_MS = 24L * 60 * 60 * 1000

    /** Protege la lista guardada. Se toma solo para leerla o escribirla: nunca mientras se habla con el servidor. */
    private val candado = Any()

    /**
     * Hallazgo 257: si ya hay un envío en curso. Como el candado ya no se retiene durante el envío,
     * esto impide que dos envíos de fondo (el del turno, el refresco, la app al abrirse) manden los
     * mismos reportes a la vez.
     */
    private val enviando = AtomicBoolean(false)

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

    /**
     * D244: el reporte ya tuvo respuesta del servidor: deja de estar guardado. Se quita por su número
     * de la lista guardada en ese momento (hallazgo 257): lo que se guardó mientras tanto no se toca.
     */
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
     * Hallazgo 239: si el reporte de esa ronda sigue guardado, sin llegar al servidor. Con esto el
     * inicio no dice «Reporte enviado» de un reporte que todavía está en el celular.
     *
     * @param ronda la hora de la ronda (hora del servidor), como se guardó con el reporte
     */
    fun hayPendienteDeRonda(c: Context, ronda: Long): Boolean =
        AgendaGuardada.pendientesDeJson(Almacen(c).reportesPendientes).any { it.ronda == ronda }

    /**
     * Envía los reportes guardados. Cada uno espera solo a las ubicaciones de la cola tomadas antes
     * que él o a la misma hora: el servidor decide con la ubicación de ese momento (regla 1). Sin
     * señal, los conserva para la próxima vez. Se llama fuera del hilo de la pantalla.
     *
     * @return false si el servidor ya no reconoce este celular (401)
     */
    fun enviarPendientes(c: Context, base: String, secreto: String): Boolean =
        enviarPendientes(c, base, secreto) { ColaUbicaciones.de(c).todas() }

    /**
     * Lo mismo, con la cola de ubicaciones a la vista (las pruebas ponen una de mentira).
     *
     * Hallazgo 257: antes todo el envío se hacía con el candado tomado (hasta 30 segundos por
     * reporte), y la pantalla, que usa el mismo candado para guardar un reporte nuevo, se quedaba
     * congelada. Ahora se lee la lista con el candado, se suelta, se habla con el servidor sin él y
     * cada resultado se aplica por número sobre la lista guardada en ese momento.
     */
    internal fun enviarPendientes(c: Context, base: String, secreto: String, cola: () -> List<Pendiente>): Boolean {
        // Otro envío ya los está mandando: este no hace nada (y no los manda dos veces).
        if (!enviando.compareAndSet(false, true)) return true
        try {
            val almacen = Almacen(c)
            val lista = synchronized(candado) { AgendaGuardada.pendientesDeJson(almacen.reportesPendientes) }
            if (lista.isEmpty()) return true
            val api = Api(base, secreto)
            val enCola = cola()
            val descartados = mutableListOf<String>()
            // Lo que el servidor respondió de cada reporte que llegó: si lo aceptó y su mensaje.
            val llegaron = mutableListOf<Pair<Boolean, String>>()
            var registrado = true
            for (p in lista) {
                val demora = AgendaGuardada.demora(p, SystemClock.elapsedRealtime(), Celular.arranque(c))
                if (demora != null && demora > VENCE_MS) {
                    // Hallazgo 260: ya no se envía, y el agente se entera (antes, sin aviso).
                    quitar(c, p.uuid)
                    descartados.add(Textos.reporteDescartado(Horas.hora(Instant.ofEpochMilli(p.horaCelularMs))))
                    continue
                }
                // Hallazgo 258: solo lo frenan las ubicaciones anteriores a él. Los que siguen son
                // más nuevos y esperarían por lo mismo: se deja para la próxima vez.
                if (Envios.reporteEspera(p.relojInternoMs, p.arranque, p.horaCelularMs, enCola)) break
                val cuerpo = Modelos.cuerpoReporte(p.uuid, Instant.ofEpochMilli(p.horaCelularMs), demora)
                when (val r = api.post(RUTA, cuerpo)) {
                    is Api.Respuesta.Bien -> {
                        // Sin una respuesta que la app entienda no se da por enviado: sigue guardado.
                        val resultado = Modelos.resultadoReporte(r.cuerpo) ?: break
                        quitar(c, p.uuid)
                        llegaron.add(resultado.aceptado to resultado.mensaje)
                    }
                    is Api.Respuesta.Rechazo -> when {
                        r.estado == 401 -> {
                            registrado = false
                            break
                        }
                        // Falta aceptar el aviso, el servidor está ocupado o pidió esperar (tope de
                        // reportes seguidos, hallazgo 110): se intenta después.
                        r.estado == 409 || Envios.seReintenta(r.estado) -> Unit
                        // Una respuesta «correcta» que la app no entiende (por ejemplo, la página de
                        // entrada de un Wi-Fi) no es una decisión del servidor: sigue guardado.
                        r.estado in 200..299 -> break
                        // Lo demás sí es un rechazo y no se arregla reenviándolo. Hallazgo 260: antes
                        // se descartaba en silencio; ahora se le avisa al agente.
                        else -> {
                            quitar(c, p.uuid)
                            descartados.add(Textos.reporteDescartado(Horas.hora(Instant.ofEpochMilli(p.horaCelularMs))))
                        }
                    }
                    // Hallazgo 257: sin señal no se insiste con los demás (cada uno esperaría hasta
                    // 30 segundos): quedan guardados para la próxima vez.
                    is Api.Respuesta.SinConexion -> break
                }
            }
            // Segunda revisión de la auditoría (sobre el hallazgo 259): un solo aviso con todos los
            // que llegaron. Antes salía uno por reporte dentro del bucle, todos con el mismo número:
            // el del último borraba a los demás, y el agente no veía que uno anterior NO había quedado
            // aceptado. Va después del bucle: sale también si el envío se cortó a la mitad.
            Avisos.reportesEnviados(c, llegaron)
            if (descartados.isNotEmpty()) Avisos.reporteDescartado(c, descartados.joinToString(" "))
            // Como antes: si el servidor ya no reconoce este celular, no queda nada guardado.
            if (!registrado) synchronized(candado) { almacen.reportesPendientes = null }
            return registrado
        } finally {
            enviando.set(false)
        }
    }
}
