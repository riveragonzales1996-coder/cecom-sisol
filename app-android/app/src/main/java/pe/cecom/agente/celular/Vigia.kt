package pe.cecom.agente.celular

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import pe.cecom.agente.datos.Almacen
import pe.cecom.agente.logica.Horas

/**
 * Vigía del turno. Si Android cierra la app en pleno turno (algunas marcas lo hacen aunque se pida
 * que no) o si el celular se reinicia, el envío no puede volver solo: sin la app a la vista no se
 * puede usar la ubicación. Entonces el vigía muestra «Tu turno sigue: toca para continuar».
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
     * Recordatorio poco antes del próximo turno, para que el agente abra la app (sin la app a la
     * vista no puede empezar el envío de su ubicación). Se cuenta con el reloj interno: cambiar la
     * hora del celular no lo mueve.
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

    /**
     * Suena el recordatorio: si el envío no empezó todavía, se avisa al agente. D289: mientras no toque
     * «Empezar mi turno» se repite cada 10 minutos, hasta media hora después de la hora de su turno
     * ([Horas.insistirEn]).
     */
    fun recordar(c: Context) {
        val almacen = Almacen(c)
        if (!almacen.tieneSesion()) return
        val ahoraMs = ahoraMs(c, almacen)
        val inicioMs = almacen.inicioRecordadoMs
        // Primero se programa el siguiente: si el envío del turno anterior todavía funciona, no se pierde.
        Horas.insistirEn(ahoraMs, inicioMs)?.let { recordarInicio(c, it) }
        // Si ya lo empezó y Android cerró la app, de eso avisa «Tu turno sigue».
        if (ServicioTurno.activo || (turnoVigente(c) && !almacen.faltaEmpezar)) return
        Avisos.crearCanales(c)
        Avisos.empezarTurno(c, pronto = inicioMs == 0L || ahoraMs < inicioMs, sueneOtraVez = true)
    }

    /**
     * Si hay un turno en curso guardado. Solo sirve para avisar: no toma ni guarda ubicaciones.
     *
     * Hallazgo 288: con la hora del servidor contada con el reloj interno, igual que el fin del turno
     * en el envío. Antes se miraba la hora del celular: muy adelantada, el aviso «Tu turno sigue» no
     * salía; atrasada, salía después del turno. Si el celular se reinició y la del servidor no se
     * conoce, queda la del celular.
     */
    fun turnoVigente(c: Context): Boolean {
        val almacen = Almacen(c)
        return almacen.tieneSesion() && almacen.finTurnoMs > ahoraMs(c, almacen)
    }

    private fun ahoraMs(c: Context, almacen: Almacen): Long =
        almacen.horaServidorMs(SystemClock.elapsedRealtime(), Celular.arranque(c)) ?: System.currentTimeMillis()

    /**
     * Si el envío está funcionando, le pide una vuelta (en espera el celular puede dormirse). Si no
     * está funcionando y el turno sigue, avisa al agente y vuelve a revisar. El aviso dice qué falta:
     * empezar el turno (D289) o continuarlo.
     */
    fun revisar(c: Context) {
        if (ServicioTurno.activo) {
            ServicioTurno.despertar()
            return
        }
        val almacen = Almacen(c)
        if (!turnoVigente(c)) {
            // Terminó sin que lo empezara: ese aviso ya no es cierto.
            if (almacen.faltaEmpezar) Avisos.quitarEmpezar(c)
            almacen.faltaEmpezar = false
            return
        }
        Avisos.crearCanales(c)
        if (almacen.faltaEmpezar) {
            Avisos.empezarTurno(c, pronto = false, sueneOtraVez = false)
        } else {
            Avisos.continuarTurno(c)
        }
        programar(c)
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
 * Al encender el celular: si el turno sigue, se avisa al agente para que abra la app, y apenas haya
 * internet se vuelven a programar las alarmas (el reinicio las borra). Si una emergencia esperaba
 * señal, se avisa que NO salió o se vuelve a vigilar (hallazgo 194). Si cambian la hora o la zona
 * del celular, las alarmas se vuelven a calcular (se cuentan con la hora del servidor, D168).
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
