package pe.cecom.agente.celular

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import pe.cecom.agente.datos.Almacen

/**
 * Vigía del turno. Si Android cierra la app en pleno turno (algunas marcas lo hacen aunque se pida
 * que no) o si el celular se reinicia, el envío no puede volver solo: sin la app a la vista no se
 * puede usar la ubicación. Entonces el vigía muestra «Tu turno sigue: toca para continuar».
 */
object Vigia {

    private const val CADA_MS = 5L * 60 * 1000

    /** Programa la próxima revisión (el envío la vuelve a programar en cada vuelta). */
    fun programar(c: Context) {
        val gestor = c.getSystemService(AlarmManager::class.java) ?: return
        val cuando = SystemClock.elapsedRealtime() + CADA_MS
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

    /** Si hay un turno en curso guardado (con la hora del celular: solo sirve para avisar). */
    fun turnoVigente(c: Context): Boolean {
        val almacen = Almacen(c)
        return almacen.tieneSesion() && almacen.finTurnoMs > System.currentTimeMillis()
    }

    /** Si el turno sigue y el envío no está funcionando, avisa al agente y vuelve a revisar. */
    fun revisar(c: Context) {
        if (ServicioTurno.activo || !turnoVigente(c)) return
        Avisos.crearCanales(c)
        Avisos.continuarTurno(c)
        programar(c)
    }

    private fun pendiente(c: Context): PendingIntent = PendingIntent.getBroadcast(
        c,
        0,
        Intent(c, ReceptorVigia::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

/** Lo despierta la alarma del vigía (solo la propia app puede enviarle esto). */
class ReceptorVigia : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        Vigia.revisar(c)
    }
}

/** Al encender el celular: si el turno sigue, se avisa al agente para que abra la app. */
class ReceptorArranque : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        Vigia.revisar(c)
    }
}
