package pe.cecom.agente.celular

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import pe.cecom.agente.BuildConfig
import pe.cecom.agente.datos.Almacen
import pe.cecom.agente.datos.Api
import pe.cecom.agente.datos.Inicio
import pe.cecom.agente.datos.Modelos

/**
 * Refresco periódico (F2.3): cada hora, con internet, la app pregunta al servidor por su próximo
 * turno y sus rondas, para que las alarmas suenen a tiempo aunque la app esté cerrada (la de la
 * asistencia suena antes del turno). No usa la ubicación (regla 8). También envía los reportes que
 * quedaron guardados sin señal.
 */
class TrabajoRefresco : JobService() {

    @Volatile private var hilo: Thread? = null

    override fun onStartJob(parametros: JobParameters): Boolean {
        val c = applicationContext
        if (!Almacen(c).tieneSesion()) {
            cancelar(c)
            return false
        }
        hilo = Thread {
            val bien = try {
                Refresco.ahora(c)
            } catch (e: RuntimeException) {
                false
            }
            jobFinished(parametros, !bien)
        }.apply { start() }
        return true
    }

    override fun onStopJob(parametros: JobParameters): Boolean {
        hilo?.interrupt()
        return true
    }

    companion object {
        private const val PERIODICO = 3001
        private const val AL_ARRANCAR = 3002
        private const val CADA_MS = 60L * 60 * 1000
        private const val MARGEN_MS = 15L * 60 * 1000

        /** Cada hora, con internet; sigue después de reiniciar el celular. */
        fun programar(c: Context) {
            val planificador = c.getSystemService(JobScheduler::class.java) ?: return
            if (planificador.getPendingJob(PERIODICO) != null) return
            planificador.schedule(
                JobInfo.Builder(PERIODICO, ComponentName(c, TrabajoRefresco::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPeriodic(CADA_MS, MARGEN_MS)
                    .setPersisted(true)
                    .build(),
            )
        }

        /** Al encender el celular: apenas haya internet (las alarmas se perdieron con el reinicio). */
        fun alArrancar(c: Context) {
            val planificador = c.getSystemService(JobScheduler::class.java) ?: return
            planificador.schedule(
                JobInfo.Builder(AL_ARRANCAR, ComponentName(c, TrabajoRefresco::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .build(),
            )
        }

        fun cancelar(c: Context) {
            val planificador = c.getSystemService(JobScheduler::class.java) ?: return
            planificador.cancel(PERIODICO)
            planificador.cancel(AL_ARRANCAR)
        }
    }
}

/** Pregunta al servidor por el inicio del agente y reprograma las alarmas (sin la pantalla). */
object Refresco {

    private const val RUTA_INICIO = "/api/app/v1/inicio"

    /** false si no hubo conexión (se reintenta más tarde). Se llama fuera del hilo de la pantalla. */
    fun ahora(c: Context): Boolean {
        val almacen = Almacen(c)
        val base = almacen.servidor ?: BuildConfig.SERVIDOR.ifEmpty { null } ?: return true
        val secreto = almacen.secreto() ?: return true
        return when (val r = Api(base, secreto).get(RUTA_INICIO)) {
            is Api.Respuesta.Bien -> {
                val datos = Modelos.inicio(r.cuerpo) ?: return true
                almacen.guardarRelojServidor(datos.ahora.toEpochMilli(), SystemClock.elapsedRealtime(), Celular.arranque(c))
                guardar(c, datos)
                if (!EnvioDeReportes.enviarPendientes(c, base, secreto)) perderRegistro(c)
                true
            }
            is Api.Respuesta.Rechazo -> {
                if (r.estado == 401) perderRegistro(c)
                true
            }
            is Api.Respuesta.SinConexion -> false
        }
    }

    /** Guarda lo que necesitan las alarmas: sus rondas y la confirmación de su próximo turno. */
    fun guardar(c: Context, datos: Inicio) {
        Alarmas.guardarRondas(c, datos.reportes, datos.turno?.fin)
        Alarmas.guardarAsistencia(c, datos.asistencia)
    }

    /** Como en la pantalla: si el servidor ya no reconoce este celular, se borra todo en el acto. */
    fun perderRegistro(c: Context) {
        ServicioTurno.detenerYBorrar(c)
        Alarmas.cancelarTodo(c)
        TrabajoRefresco.cancelar(c)
        Almacen(c).borrarSesion()
        Avisos.registroPerdido(c)
    }
}
