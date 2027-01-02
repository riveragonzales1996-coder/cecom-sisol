package pe.cecom.agente.celular

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import java.time.Instant
import pe.cecom.agente.BuildConfig
import pe.cecom.agente.datos.Almacen
import pe.cecom.agente.datos.Api
import pe.cecom.agente.datos.ColaUbicaciones
import pe.cecom.agente.datos.Inicio
import pe.cecom.agente.datos.Modelos
import pe.cecom.agente.logica.Botones
import pe.cecom.agente.logica.Horas
import pe.cecom.agente.logica.RespuestaAviso
import pe.cecom.agente.logica.Servidor

/**
 * Refresco periódico (F2.3): cada hora, con internet, la app pregunta al servidor por su próximo
 * turno y sus rondas, para que las alarmas suenen a tiempo aunque la app esté cerrada (la de la
 * asistencia suena antes del turno). No toma ninguna ubicación (regla 8). También envía lo que quedó
 * guardado sin señal: la emergencia, las ocurrencias, los reportes y, si el envío del turno ya no
 * está funcionando, las ubicaciones del turno que quedaron en la cola (hallazgo 258).
 *
 * Aparte, un trabajo de cada día que NO necesita internet y que solo borra del celular las
 * ubicaciones de hace más de un día (hallazgo 286, regla 8).
 */
class TrabajoRefresco : JobService() {

    @Volatile private var hilo: Thread? = null

    override fun onStartJob(parametros: JobParameters): Boolean {
        val c = applicationContext
        if (!Almacen(c).tieneSesion()) {
            cancelar(c)
            return false
        }
        if (parametros.jobId == LIMPIEZA) {
            // Hallazgo 286: solo la limpieza. No habla con el servidor ni toma ninguna ubicación.
            hilo = Thread {
                try {
                    EnvioDeUbicaciones.quitarVencidas(c, ColaUbicaciones.de(c))
                } catch (e: RuntimeException) {
                    // Es solo una limpieza: si el celular no deja, se intenta al día siguiente.
                }
                jobFinished(parametros, false)
            }.apply { start() }
            return true
        }
        hilo = Thread {
            val bien = try {
                Refresco.ahora(c)
            } catch (e: RuntimeException) {
                false
            }
            // Hallazgo 187: el envío de lo guardado sin señal se repite mientras quede algo.
            val quedaAlgo = EnviosGuardados.hay(c)
            // Hallazgo 205: al encender el celular o en el refresco de cada hora se intentaba una sola
            // vez; si fallaba, la emergencia vencía sin otro intento. Ahora sigue el que sí insiste.
            if (quedaAlgo && parametros.jobId != ENVIOS) enviarCuandoHayaRed(c)
            jobFinished(parametros, !bien || (quedaAlgo && parametros.jobId == ENVIOS))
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
        private const val ENVIOS = 3003
        private const val LIMPIEZA = 3004
        private const val CADA_MS = 60L * 60 * 1000
        private const val MARGEN_MS = 15L * 60 * 1000
        private const val CADA_DIA_MS = 24L * 60 * 60 * 1000
        private const val MARGEN_DEL_DIA_MS = 6L * 60 * 60 * 1000
        private const val REINTENTO_MS = 30L * 1000

        /**
         * Hallazgo 187: lo que quedó guardado sin señal (la emergencia, una ocurrencia) sale apenas
         * Android vea internet, aunque la app esté cerrada y el agente fuera de turno: no espera al
         * refresco de cada hora. Mientras quede algo por enviar, Android lo vuelve a intentar.
         */
        fun enviarCuandoHayaRed(c: Context): Boolean = seguro {
            val planificador = c.getSystemService(JobScheduler::class.java) ?: return@seguro false
            planificador.schedule(
                JobInfo.Builder(ENVIOS, ComponentName(c, TrabajoRefresco::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setBackoffCriteria(REINTENTO_MS, JobInfo.BACKOFF_POLICY_LINEAR)
                    .build(),
            ) == JobScheduler.RESULT_SUCCESS
        }

        /**
         * Cada hora, con internet; sigue después de reiniciar el celular. false si el celular no lo
         * dejó programar: la app sigue funcionando (sin el refresco, las alarmas se ponen al día
         * cuando se abre la app o durante el turno).
         */
        fun programar(c: Context): Boolean = seguro {
            val planificador = c.getSystemService(JobScheduler::class.java) ?: return@seguro false
            if (planificador.getPendingJob(PERIODICO) != null) return@seguro true
            planificador.schedule(
                JobInfo.Builder(PERIODICO, ComponentName(c, TrabajoRefresco::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPeriodic(CADA_MS, MARGEN_MS)
                    .setPersisted(true)
                    .build(),
            ) == JobScheduler.RESULT_SUCCESS
        }

        /**
         * Hallazgo 286: una vez al día, haya o no internet, se borran las ubicaciones guardadas de
         * hace más de un día. Sigue después de reiniciar el celular. Va aparte del refresco porque
         * ese espera internet: en un celular que no vuelve a conectarse no corría nunca.
         */
        fun programarLimpieza(c: Context): Boolean = seguro {
            val planificador = c.getSystemService(JobScheduler::class.java) ?: return@seguro false
            if (planificador.getPendingJob(LIMPIEZA) != null) return@seguro true
            planificador.schedule(
                JobInfo.Builder(LIMPIEZA, ComponentName(c, TrabajoRefresco::class.java))
                    .setPeriodic(CADA_DIA_MS, MARGEN_DEL_DIA_MS)
                    .setPersisted(true)
                    .build(),
            ) == JobScheduler.RESULT_SUCCESS
        }

        /** Al encender el celular: apenas haya internet (las alarmas se perdieron con el reinicio). */
        fun alArrancar(c: Context): Boolean = seguro {
            val planificador = c.getSystemService(JobScheduler::class.java) ?: return@seguro false
            planificador.schedule(
                JobInfo.Builder(AL_ARRANCAR, ComponentName(c, TrabajoRefresco::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .build(),
            ) == JobScheduler.RESULT_SUCCESS
        }

        fun cancelar(c: Context) {
            seguro {
                val planificador = c.getSystemService(JobScheduler::class.java) ?: return@seguro false
                planificador.cancel(PERIODICO)
                planificador.cancel(AL_ARRANCAR)
                planificador.cancel(ENVIOS)
                planificador.cancel(LIMPIEZA)
                true
            }
        }

        /** Un trabajo que Android no deja programar nunca debe cerrar la app. */
        private inline fun seguro(accion: () -> Boolean): Boolean = try {
            accion()
        } catch (e: SecurityException) {
            false
        } catch (e: IllegalArgumentException) {
            false
        } catch (e: IllegalStateException) {
            false
        }
    }
}

/** Pregunta al servidor por el inicio del agente y reprograma las alarmas (sin la pantalla). */
object Refresco {

    private const val RUTA_INICIO = "/api/app/v1/inicio"

    /** false si no hubo conexión (se reintenta más tarde). Se llama fuera del hilo de la pantalla. */
    fun ahora(c: Context): Boolean {
        val almacen = Almacen(c)
        val base = Servidor.vigente(BuildConfig.SERVIDOR, almacen.servidor, BuildConfig.SERVIDOR_EDITABLE) ?: return true
        val secreto = when (val leido = almacen.leerSecreto()) {
            is Almacen.Lectura.Listo -> leido.secreto
            // Hallazgo 254: no se pudo leer en este momento (falla pasajera): se reintenta más tarde.
            Almacen.Lectura.NoSePudoAhora -> return false
            Almacen.Lectura.SinSesion, Almacen.Lectura.Perdido -> return true
        }
        // Hallazgo 187: la emergencia y las ocurrencias guardadas salen primero.
        if (EnviosGuardados.hay(c) && !EnviosGuardados.enviar(c, base, secreto)) {
            perderRegistro(c)
            return true
        }
        return when (val r = Api(base, secreto).get(RUTA_INICIO)) {
            is Api.Respuesta.Bien -> {
                val datos = Modelos.inicio(r.cuerpo) ?: return true
                almacen.guardarRelojServidor(datos.ahora.toEpochMilli(), SystemClock.elapsedRealtime(), Celular.arranque(c))
                guardar(c, datos)
                avisarDobleTurno(c, datos)
                // Hallazgo 258: primero la cola de ubicaciones que quedó del turno; después los
                // reportes, que el servidor decide con esas ubicaciones (regla 1).
                val sigueRegistrado = EnvioDeUbicaciones.enviarFueraDelTurno(c, ColaUbicaciones.de(c), base, secreto) &&
                    EnvioDeReportes.enviarPendientes(c, base, secreto)
                if (!sigueRegistrado) perderRegistro(c)
                true
            }
            is Api.Respuesta.Rechazo -> {
                if (r.estado == 401) perderRegistro(c)
                true
            }
            is Api.Respuesta.SinConexion -> false
        }
    }

    /**
     * Guarda lo que necesitan las alarmas: sus rondas y la confirmación de su próximo turno. Y pone
     * al día el recordatorio «Tu turno empieza pronto» (hallazgo 252): pasan por aquí la pantalla,
     * el refresco de cada hora y el de después de reiniciar el celular.
     */
    fun guardar(c: Context, datos: Inicio) {
        Alarmas.guardarRondas(c, datos.reportes, datos.turno?.fin)
        Alarmas.guardarAsistencia(c, datos.asistencia)
        recordarTurno(c, datos, datos.ahora)
    }

    /**
     * Hallazgo 252: programa, mueve o quita el recordatorio de 9 minutos antes del próximo turno,
     * según lo que el servidor acaba de decir ([Horas.recordatorio]). Antes solo lo hacía la
     * pantalla: si le cambiaban el turno con la app cerrada, sonaba igual, y si el celular se
     * reiniciaba, se perdía. No usa la ubicación (regla 8).
     *
     * @param ahora la hora del servidor en este momento
     */
    fun recordarTurno(c: Context, datos: Inicio, ahora: Instant) {
        val turno = datos.turno
        val aceptado = datos.aviso?.respuesta == RespuestaAviso.ACEPTO
        // En un doble turno el servidor muestra ese y no el próximo: el recordatorio del próximo sigue
        // puesto, con la hora que viene en la confirmación de asistencia (hallazgo 301).
        val proximo = datos.asistencia?.inicio?.takeIf { turno?.tipo == Horas.DOBLE_TURNO }
        val estado = if (proximo != null) "PROXIMO" else turno?.estado
        val inicio = proximo ?: turno?.inicio
        when (val r = Horas.recordatorio(aceptado, estado, inicio, ahora)) {
            is Horas.Recordatorio.Programar -> {
                // D289: se insiste hasta que toque «Empezar mi turno». A quien avisó que no irá, no.
                val noIra = datos.asistencia?.let { it.inicio == inicio && it.respuesta == "NO_IRA" } == true
                Almacen(c).inicioRecordadoMs = if (noIra || inicio == null) 0L else inicio.toEpochMilli()
                Vigia.recordarInicio(c, r.dentroDeMs)
            }
            Horas.Recordatorio.Quitar -> Vigia.cancelarRecordatorio(c)
            Horas.Recordatorio.Dejar -> Unit
        }
    }

    /**
     * Hallazgo 301: si el doble turno se autoriza cuando el turno ya terminó (lo normal: el relevo no
     * llegó), el envío ya se detuvo y nadie le decía al agente que abriera la app. Aquí solo se guarda
     * hasta cuándo dura y se deja listo el aviso «Tu turno sigue». No se toma ninguna ubicación.
     *
     * D273: si todavía no lo marcó, primero se le avisa que lo marque si se queda. Solo con el aviso de
     * ubicación aceptado: sin él no tiene el botón.
     */
    private fun avisarDobleTurno(c: Context, datos: Inicio) {
        val aceptado = datos.aviso?.respuesta == RespuestaAviso.ACEPTO
        if (aceptado && Horas.doblePorMarcar(datos.turno)) {
            Avisos.crearCanales(c)
            Avisos.marcarDobleTurno(c, datos.turno)
        } else {
            Avisos.quitarDobleTurno(c)
        }
        // Sin ningún turno en curso (terminó, el doble turno se anuló o falta marcarlo), «Tu turno sigue»
        // no es cierto: se olvida el fin guardado y se quita ese aviso. La misma regla de la pantalla.
        if (Horas.nadaEnCurso(datos.turno, datos.ahora, ServicioTurno.activo)) {
            if (Almacen(c).faltaEmpezar) Avisos.quitarEmpezar(c)
            Almacen(c).faltaEmpezar = false
            Almacen(c).finTurnoMs = 0L
            Vigia.cancelar(c)
            Avisos.quitarSigue(c)
            return
        }
        val fin = Horas.dobleTurnoPorAvisar(datos.turno, aceptado, ServicioTurno.activo) ?: return
        Almacen(c).faltaEmpezar = !Botones.turnoEmpezado(Almacen(c).turnoEmpezado, datos.turno?.let { Horas.clave(it) })
        Almacen(c).finTurnoMs = fin.toEpochMilli()
        Vigia.programar(c)
    }

    /** Como en la pantalla: si el servidor ya no reconoce este celular, se borra todo en el acto. */
    fun perderRegistro(c: Context) {
        FotosDeOcurrencia.borrarTodo(c)
        ServicioTurno.detenerYBorrar(c)
        Alarmas.cancelarTodo(c)
        TrabajoRefresco.cancelar(c)
        // Hallazgo 255: si había una emergencia esperando, el agente se entera de que NO salió
        // antes de que se borre con el registro.
        EnvioDeEmergencia.avisarSiQuedaSinSalir(c)
        Almacen(c).borrarSesion()
        Avisos.registroPerdido(c)
    }
}
