package pe.cecom.agente.celular

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import pe.cecom.agente.datos.Almacen
import pe.cecom.agente.logica.Reanudacion

/**
 * Vigía del turno. Si Android cierra la app en pleno turno (algunas marcas lo hacen aunque se pida
 * que no) o si el celular se reinicia, el vigía muestra «Tu turno sigue: toca para continuar».
 *
 * D269: si el agente dio el permiso opcional «Permitir todo el tiempo», antes de mostrar ese aviso
 * el vigía intenta que el envío vuelva solo. Solo dentro del turno guardado, con la hora del
 * servidor conocida y con el aviso aceptado (regla 8); si no se puede, sale el aviso de siempre.
 */
object Vigia {

    private const val CADA_MS = 5L * 60 * 1000
    private const val RECORDAR = "pe.cecom.agente.RECORDAR_TURNO"

    /**
     * Hallazgo 220: cuando el agente quita la app de las recientes en pleno turno, la revisión se
     * adelanta a un minuto: si el celular cerró la app, el aviso para abrirla llega enseguida.
     */
    const val TRAS_CERRAR_MS = 60L * 1000

    /**
     * Programa la próxima revisión (el envío la vuelve a programar en cada vuelta).
     *
     * @param dentroDeMs cuánto falta para la revisión (5 minutos si no se dice otra cosa)
     */
    fun programar(c: Context, dentroDeMs: Long = CADA_MS) {
        val gestor = c.getSystemService(AlarmManager::class.java) ?: return
        val cuando = SystemClock.elapsedRealtime() + dentroDeMs
        val pendiente = pendiente(c)
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || gestor.canScheduleExactAlarms()) {
                gestor.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, cuando, pendiente)
            } else {
                gestor.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, cuando, pendiente)
            }
        } catch (e: SecurityException) {
            gestor.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, cuando, pendiente)
        }
    }

    fun cancelar(c: Context) {
        c.getSystemService(AlarmManager::class.java)?.cancel(pendiente(c))
    }

    /**
     * Recordatorio poco antes del próximo turno, para que el agente abra la app: el envío de cada
     * turno empieza siempre con la app a la vista (D269 solo lo hace volver si se corta en pleno
     * turno). Se cuenta con el reloj interno: cambiar la hora del celular no lo mueve.
     *
     * @param dentroDeMs cuánto falta para que suene
     */
    fun recordarInicio(c: Context, dentroDeMs: Long) {
        if (dentroDeMs <= 0) return
        val gestor = c.getSystemService(AlarmManager::class.java) ?: return
        val cuando = SystemClock.elapsedRealtime() + dentroDeMs
        val pendiente = recordatorio(c)
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || gestor.canScheduleExactAlarms()) {
                gestor.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, cuando, pendiente)
            } else {
                gestor.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, cuando, pendiente)
            }
        } catch (e: SecurityException) {
            gestor.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, cuando, pendiente)
        }
    }

    fun cancelarRecordatorio(c: Context) {
        c.getSystemService(AlarmManager::class.java)?.cancel(recordatorio(c))
    }

    /** Suena el recordatorio: si el envío no empezó todavía, se avisa al agente. */
    fun recordar(c: Context) {
        if (ServicioTurno.activo || !Almacen(c).tieneSesion()) return
        Avisos.crearCanales(c)
        Avisos.turnoPronto(c)
    }

    /**
     * Si hay un turno en curso guardado, con la hora del celular: basta para avisar. Para que el
     * envío vuelva solo se exige más ([reanudarSolo]).
     */
    fun turnoVigente(c: Context): Boolean {
        val almacen = Almacen(c)
        return almacen.tieneSesion() && almacen.finTurnoMs > System.currentTimeMillis()
    }

    /**
     * Si el envío está funcionando, le pide una vuelta (en espera el celular puede dormirse). Si no
     * está funcionando y el turno sigue, intenta que vuelva solo (D269) o avisa al agente, y vuelve
     * a revisar.
     */
    fun revisar(c: Context) {
        if (ServicioTurno.activo) {
            ServicioTurno.despertar()
            return
        }
        if (!turnoVigente(c)) return
        Avisos.crearCanales(c)
        if (!reanudarSolo(c)) Avisos.continuarTurno(c)
        programar(c)
    }

    /**
     * D269: hace que el envío vuelva solo, si se cumple TODO lo que pide
     * [Reanudacion.debeReanudarSolo]: el turno guardado sigue, con la hora del celular y con la del
     * servidor (si esta no se conoce, por ejemplo tras reiniciar el celular, no vuelve solo), la app
     * dejó el envío abierto con el aviso aceptado, y el agente dio la ubicación precisa y el permiso
     * «Permitir todo el tiempo». Un error inesperado cuenta como «no se pudo»: sale el aviso de
     * siempre y la app no se cierra.
     *
     * @return false si no corresponde o si Android no dejó arrancar el envío
     */
    private fun reanudarSolo(c: Context): Boolean = try {
        val almacen = Almacen(c)
        val debe = Reanudacion.debeReanudarSolo(
            envioActivo = ServicioTurno.activo,
            tieneSesion = almacen.tieneSesion(),
            finTurnoMs = almacen.finTurnoMs,
            ahoraCelularMs = System.currentTimeMillis(),
            ahoraServidorMs = almacen.horaServidorMs(SystemClock.elapsedRealtime(), Celular.arranque(c)),
            envioAbierto = almacen.envioAbierto,
            intentoSinConfirmar = almacen.reanudacionSinConfirmar,
            ubicacionPrecisa = Celular.tienePrecisa(c),
            segundoPlano = Celular.tieneSegundoPlano(c),
        )
        if (debe) {
            // Queda anotado antes de intentarlo: si el envío arranca y no llega a funcionar, la
            // próxima revisión no insiste y muestra el aviso.
            almacen.reanudacionSinConfirmar = true
            val arranco = ServicioTurno.reanudar(c)
            // Android no lo dejó ni arrancar: no quedó nada a medias. Sale el aviso, y la próxima
            // revisión puede intentarlo otra vez (por ejemplo, si ya tiene «Alarmas y recordatorios»).
            if (!arranco) almacen.reanudacionSinConfirmar = false
            arranco
        } else {
            false
        }
    } catch (e: RuntimeException) {
        false
    }

    private fun pendiente(c: Context): PendingIntent = PendingIntent.getBroadcast(
        c,
        0,
        Intent(c, ReceptorVigia::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun recordatorio(c: Context): PendingIntent = PendingIntent.getBroadcast(
        c,
        1,
        Intent(c, ReceptorVigia::class.java).setAction(RECORDAR),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun esRecordatorio(intent: Intent): Boolean = intent.action == RECORDAR
}

/** Lo despiertan las alarmas del vigía (solo la propia app puede enviarle esto). */
class ReceptorVigia : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        if (Vigia.esRecordatorio(intent)) Vigia.recordar(c) else Vigia.revisar(c)
    }
}

/**
 * Al encender el celular: si el turno guardado sigue, se avisa al agente para que abra la app
 * («Tu turno sigue»), y apenas haya internet se vuelven a programar las alarmas (el reinicio las
 * borra). En ese momento el envío NO vuelve solo, ni con el permiso «Permitir todo el tiempo»
 * (D269): tras reiniciar no se conoce la hora del servidor, y con la sola hora del celular y el
 * turno que quedó guardado no se decide (regla 8). El refresco de arranque lee el inicio y guarda
 * la hora del servidor y si el turno sigue; con eso, la revisión siguiente del vigía (5 minutos)
 * ya puede hacer que vuelva solo.
 *
 * Si una emergencia esperaba señal, se avisa que NO salió o se vuelve a vigilar (hallazgo 194). Si
 * cambian la hora o la zona del celular, las alarmas se vuelven a calcular (se cuentan con la hora
 * del servidor, D168).
 */
class ReceptorArranque : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED -> {
                Vigia.revisar(c)
                VigiaEmergencia.revisar(c)
                if (Almacen(c).tieneSesion()) TrabajoRefresco.alArrancar(c)
            }
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED ->
                try {
                    Alarmas.programar(c)
                } catch (e: RuntimeException) {
                    // Se vuelven a programar la próxima vez que la app hable con el servidor.
                }
        }
    }
}
