package pe.cecom.agente.celular

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock

/**
 * Vigía de la emergencia (hallazgo 194): si en 30 minutos no pudo salir, el agente se entera aunque
 * siga sin señal y tenga la app cerrada o el celular guardado. El envío de fondo ([TrabajoRefresco])
 * espera a que haya internet, así que no sirve para avisar: para eso está esta alarma del celular,
 * que no lo necesita. Se cuenta con el reloj interno: cambiar la hora del celular no la mueve.
 *
 * El aviso es una notificación normal, no suena como despertador (D263): respeta el modo silencioso,
 * para no delatar a un agente que está escondido.
 */
object VigiaEmergencia {

    /**
     * Si la emergencia guardada ya venció, la quita y avisa al agente que NO salió. Si todavía se
     * está intentando, deja puesta la alarma para cuando venza. Si no hay ninguna, no hace nada.
     *
     * Se llama al guardarla, cuando suena la alarma, al encender el celular (el reinicio borra las
     * alarmas) y al abrir la app (algunas marcas las borran al cerrarla). No usa internet.
     */
    fun revisar(c: Context) {
        if (EnvioDeEmergencia.quitarSiVencio(c)) {
            Avisos.crearCanales(c)
            Avisos.emergenciaVencida(c)
            return
        }
        val espera = EnvioDeEmergencia.avisarEnMs(c) ?: return
        try {
            programar(c, espera)
        } catch (e: RuntimeException) {
            // Un celular que no deja poner la alarma nunca debe impedir que la emergencia salga.
        }
    }

    /**
     * Con el permiso de alarmas exactas suena a su hora aunque el celular esté en reposo. Sin él,
     * puede sonar con minutos de retraso (la revisión del celular lo avisa).
     */
    private fun programar(c: Context, dentroDeMs: Long) {
        val gestor = c.getSystemService(AlarmManager::class.java) ?: return
        val cuando = SystemClock.elapsedRealtime() + dentroDeMs
        val pendiente = PendingIntent.getBroadcast(
            c,
            0,
            Intent(c, ReceptorEmergencia::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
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
}

/** Lo despierta la alarma de la emergencia (solo la propia app puede enviarle esto). */
class ReceptorEmergencia : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        VigiaEmergencia.revisar(c)
    }
}
