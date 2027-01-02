package pe.cecom.agente.celular

import android.app.ActivityManager
import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.io.IOException
import pe.cecom.agente.R
import pe.cecom.agente.datos.Almacen
import pe.cecom.agente.logica.Agenda
import pe.cecom.agente.logica.TipoAlarma
import pe.cecom.agente.logica.VolumenAlarma

/**
 * La alarma que suena (D203). La propia app toca un sonido fuerte de alarma y vibra, como un
 * despertador. No depende del sonido de las notificaciones, que algunos celulares no tocan en modo
 * vibrador aunque el canal sea de alarma (Xiaomi, hallazgo 114). Suena con el volumen de alarma,
 * que el modo vibrador y el silencio no apagan; mientras suena, lo pone al máximo (a la mitad si es la
 * de la asistencia, D280) y al callarse lo deja como estaba. Se calla sola al pasar su tiempo, al
 * abrir la app, al enviar el reporte o al quitar el aviso. No usa la ubicación (regla 8).
 */
class ServicioAlarma : Service() {

    companion object {
        private const val TITULO = "titulo"
        private const val TEXTO = "texto"
        private const val DURACION = "duracion"
        private const val SUAVE = "suave"

        /** Vibra 0,8 segundos, para 0,4 y repite. */
        private val VIBRACION = longArrayOf(0, 800, 400)

        private val ATRIBUTOS: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        // Todo esto corre en el hilo principal (alarmas, pantallas y el servicio).
        /** Se pidió que suene y todavía no está en primer plano. */
        private var pedido = false

        /** Está sonando. */
        @Volatile private var sonando = false

        /** La mandaron callar antes de que empezara: empieza y se detiene enseguida. */
        private var callarAlEmpezar = false

        /**
         * Hace sonar la alarma durante [duracionMs]. false si Android no deja empezarla: entonces
         * suena la notificación de alarma de siempre (que puede no oírse en vibrador).
         */
        fun iniciar(c: Context, titulo: String, texto: String, duracionMs: Long, suave: Boolean): Boolean {
            // Que el celular no se duerma antes de que el servicio empiece a sonar.
            mantenerDespierto(c, "cecom:alarma-inicio", 10_000L)
            return try {
                ContextCompat.startForegroundService(
                    c,
                    Intent(c, ServicioAlarma::class.java)
                        .putExtra(TITULO, titulo)
                        .putExtra(TEXTO, texto)
                        .putExtra(DURACION, duracionMs)
                        .putExtra(SUAVE, suave),
                )
                pedido = true
                callarAlEmpezar = false
                true
            } catch (e: IllegalStateException) {
                false
            } catch (e: SecurityException) {
                false
            }
        }

        /** Revisión del celular: que el agente oiga cómo suena, 5 segundos. */
        fun probar(c: Context): Boolean = iniciar(
            c,
            "Prueba de la alarma",
            "Así sonarán las alarmas de tus reportes. La de tu asistencia suena más bajo.",
            5_000L,
            suave = false,
        )

        /** Deja de sonar. */
        fun detener(c: Context) {
            when {
                sonando -> c.stopService(Intent(c, ServicioAlarma::class.java))
                // Android exige que empiece en primer plano antes de detenerse: se detendrá solo.
                pedido -> callarAlEmpezar = true
                else -> recuperarVolumen(c)
            }
        }

        /**
         * D280: si el celular cerró la app mientras sonaba, el volumen de alarma quedó como lo puso la
         * app. Se devuelve la próxima vez que la app hace algo, salvo que el agente ya lo haya movido.
         */
        private fun recuperarVolumen(c: Context) {
            val almacen = Almacen(c)
            val guardado = almacen.volumenPorDevolver ?: return
            val audio = c.getSystemService(AudioManager::class.java) ?: return
            try {
                VolumenAlarma.recuperar(guardado, audio.getStreamVolume(AudioManager.STREAM_ALARM))
                    ?.let { audio.setStreamVolume(AudioManager.STREAM_ALARM, it, 0) }
                almacen.volumenPorDevolver = null
            } catch (e: SecurityException) {
                // Con «No molestar», algunos celulares no lo dejan cambiar: se intenta la próxima vez.
            }
        }

        private fun mantenerDespierto(c: Context, etiqueta: String, ms: Long): PowerManager.WakeLock? {
            val energia = c.getSystemService(PowerManager::class.java) ?: return null
            return energia.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, etiqueta).apply {
                setReferenceCounted(false)
                acquire(ms)
            }
        }
    }

    private val reloj = Handler(Looper.getMainLooper())
    private val callarse = Runnable { stopSelf() }
    private var reproductor: MediaPlayer? = null
    private var vibrando = false
    private var volumenAntes: Int? = null
    private var volumenPuesto: Int? = null

    /** Hasta cuándo suena, en el reloj interno del celular. */
    private var termina = 0L
    private var despierto: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val titulo = intent?.getStringExtra(TITULO) ?: "Alarma de CECOM"
        val texto = intent?.getStringExtra(TEXTO) ?: "Abre la app."
        val duracion = (intent?.getLongExtra(DURACION, Agenda.SUENA_RONDA_MS) ?: Agenda.SUENA_RONDA_MS)
            .coerceIn(1_000L, 120_000L)
        // Android exige mostrar la notificación de inmediato, aunque después no suene.
        val aviso = aviso(titulo, texto)
        val enPrimerPlano = TipoAlarma.intentos(Build.VERSION.SDK_INT, aLaVistaOEnTurno()).any { pasarAPrimerPlano(aviso, it) }
        pedido = false
        if (!enPrimerPlano) {
            // Sin primer plano no puede sonar con la app cerrada: suena la notificación de siempre.
            Alarmas.sonarConNotificacion(this, titulo, texto, duracion)
            stopSelf()
            return START_NOT_STICKY
        }
        if (callarAlEmpezar) {
            callarAlEmpezar = false
            stopSelf()
            return START_NOT_STICKY
        }
        sonando = true
        // Si ya sonaba, vuelve a contar desde ahora, sin acortar la que estaba: una ronda y la
        // asistencia pueden tocar a la misma hora.
        val ahora = SystemClock.elapsedRealtime()
        termina = maxOf(termina, ahora + duracion)
        despierto?.release()
        despierto = mantenerDespierto(this, "cecom:alarma-sonando", termina - ahora + 5_000L)
        ponerVolumen(suave = intent?.getBooleanExtra(SUAVE, false) ?: false)
        if (reproductor == null) {
            reproductor = crearReproductor()
            try {
                reproductor?.start()
            } catch (e: IllegalStateException) {
                reproductor?.release()
                reproductor = null
            }
        }
        if (!vibrando) vibrando = vibrar()
        reloj.removeCallbacks(callarse)
        reloj.postDelayed(callarse, termina - ahora)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        reloj.removeCallbacks(callarse)
        reproductor?.let {
            try {
                it.stop()
            } catch (e: IllegalStateException) {
                // Ya estaba detenido.
            }
            it.release()
        }
        reproductor = null
        if (vibrando) vibrador()?.cancel()
        vibrando = false
        devolverVolumen()
        despierto?.release()
        despierto = null
        sonando = false
        pedido = false
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun aLaVistaOEnTurno(): Boolean {
        if (ServicioTurno.activo) return true
        val estado = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(estado)
        return estado.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    /**
     * false si Android no acepta ese [tipo] en este celular (D286). Antes de Android 14 estos tipos no
     * existen y ServiceCompat los quita: el servicio empieza sin tipo, que ahí está permitido.
     */
    private fun pasarAPrimerPlano(aviso: Notification, tipo: Int): Boolean = try {
        ServiceCompat.startForeground(this, Alarmas.ID_SONANDO, aviso, tipo)
        true
    } catch (e: SecurityException) {
        false
    } catch (e: IllegalStateException) {
        false
    }

    /** Android 14 en adelante: se acabaron los 3 minutos del servicio corto. Si no parara, Android cerraría la app. */
    override fun onTimeout(startId: Int) {
        stopSelf()
    }

    private fun aviso(titulo: String, texto: String): Notification {
        Alarmas.crearCanal(this)
        return NotificationCompat.Builder(this, Alarmas.CANAL_SONANDO)
            .setSmallIcon(R.drawable.ic_notificacion)
            .setContentTitle(titulo)
            .setContentText(texto)
            .setStyle(NotificationCompat.BigTextStyle().bigText(texto))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setOngoing(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(Alarmas.abrirApp(this))
            .setDeleteIntent(Alarmas.pedirCallar(this))
            .build()
    }

    /** El sonido propio de la app; si no se pudo abrir, el de alarma del celular. */
    private fun crearReproductor(): MediaPlayer? {
        val sesion = getSystemService(AudioManager::class.java)?.generateAudioSessionId()
            ?: AudioManager.AUDIO_SESSION_ID_GENERATE
        val propio = try {
            MediaPlayer.create(this, R.raw.alarma_cecom, ATRIBUTOS, sesion)
        } catch (e: RuntimeException) {
            null
        }
        return (propio ?: delCelular())?.apply {
            isLooping = true
            setVolume(1f, 1f)
            setWakeMode(this@ServicioAlarma, PowerManager.PARTIAL_WAKE_LOCK)
        }
    }

    private fun delCelular(): MediaPlayer? {
        val sonido = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) ?: return null
        val r = MediaPlayer()
        return try {
            r.setAudioAttributes(ATRIBUTOS)
            r.setDataSource(this, sonido)
            r.prepare()
            r
        } catch (e: IOException) {
            r.release()
            null
        } catch (e: RuntimeException) {
            r.release()
            null
        }
    }

    private fun vibrador(): Vibrator? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            getSystemService(Vibrator::class.java)
        }

    private fun vibrar(): Boolean {
        val v = vibrador()?.takeIf { it.hasVibrator() } ?: return false
        val efecto = VibrationEffect.createWaveform(VIBRACION, 0)
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                v.vibrate(efecto, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(efecto, ATRIBUTOS)
            }
            true
        } catch (e: RuntimeException) {
            false
        }
    }

    private fun ponerVolumen(suave: Boolean) {
        val audio = getSystemService(AudioManager::class.java) ?: return
        if (volumenAntes == null) recuperarVolumen(this)
        val actual = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        val nuevo = VolumenAlarma.poner(volumenPuesto, audio.getStreamMaxVolume(AudioManager.STREAM_ALARM), suave) ?: return
        try {
            if (actual != nuevo) audio.setStreamVolume(AudioManager.STREAM_ALARM, nuevo, 0)
            val antes = VolumenAlarma.recordar(volumenAntes, actual, volumenPuesto)
            volumenAntes = antes
            volumenPuesto = nuevo
            Almacen(this).volumenPorDevolver = VolumenAlarma.guardar(antes, nuevo)
        } catch (e: SecurityException) {
            // Con «No molestar», algunos celulares no lo dejan cambiar: suena con el volumen que tenga.
        }
    }

    private fun devolverVolumen() {
        val antes = volumenAntes ?: return
        val puesto = volumenPuesto
        volumenAntes = null
        volumenPuesto = null
        Almacen(this).volumenPorDevolver = null
        val audio = getSystemService(AudioManager::class.java) ?: return
        val volver = VolumenAlarma.devolver(
            antes,
            audio.getStreamVolume(AudioManager.STREAM_ALARM),
            puesto,
        ) ?: return
        try {
            audio.setStreamVolume(AudioManager.STREAM_ALARM, volver, 0)
        } catch (e: SecurityException) {
            // Queda como lo puso la app: el agente lo puede cambiar.
        }
    }
}
