package pe.cecom.agente.celular

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.time.Instant
import pe.cecom.agente.MainActivity
import pe.cecom.agente.R
import pe.cecom.agente.datos.AgendaGuardada
import pe.cecom.agente.datos.Almacen
import pe.cecom.agente.datos.Asistencia
import pe.cecom.agente.datos.Reportes
import pe.cecom.agente.logica.Agenda
import pe.cecom.agente.logica.Horas

/**
 * Las alarmas de la app (F2.3): la de cada ronda, que suena hasta que el agente envía su reporte, y
 * la de la confirmación de asistencia, que suena antes de su turno aunque la app esté cerrada.
 * Suenan como despertador, aunque el celular esté en silencio o en vibrador (D199): el sonido lo
 * toca la propia app ([ServicioAlarma], D203). Se cuentan con el reloj interno desde la hora del
 * servidor (D168). No usan la ubicación (regla 8).
 */
object Alarmas {

    /**
     * Canal con el sonido de alarma del celular (Android no deja cambiarlo después de crearlo). Solo
     * se usa si Android no deja sonar a la app: algunos celulares no lo tocan en vibrador.
     */
    const val CANAL = "alarmas"

    /** Canal del aviso mientras suena: sin sonido propio, porque lo toca la app (D203). */
    const val CANAL_SONANDO = "alarma_sonando"

    const val ID_SONANDO = 1006
    private const val ID_RONDA = 1007
    private const val ID_ASISTENCIA = 1008
    private const val ID_FUERA = 1013

    private const val RONDA = "pe.cecom.agente.ALARMA_RONDA"
    private const val ASISTENCIA = "pe.cecom.agente.ALARMA_ASISTENCIA"
    private const val CALLAR = "pe.cecom.agente.ALARMA_CALLAR"

    private val VIBRACION = longArrayOf(0, 900, 500, 900, 500, 900)

    fun crearCanal(c: Context) {
        val gestor = c.getSystemService(NotificationManager::class.java) ?: return
        val audio = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        gestor.createNotificationChannel(
            NotificationChannel(CANAL, "Reportes y asistencia", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Suena como despertador en cada ronda y para confirmar tu asistencia, " +
                    "aunque el celular esté en silencio."
                setSound(Settings.System.DEFAULT_ALARM_ALERT_URI, audio)
                enableVibration(true)
                vibrationPattern = VIBRACION
            },
        )
        gestor.createNotificationChannel(
            NotificationChannel(CANAL_SONANDO, "Alarma sonando", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Se ve mientras suena una alarma de reporte o de asistencia. El sonido y la " +
                    "vibración los pone la app."
                setSound(null, null)
                enableVibration(false)
            },
        )
    }

    // ------------------------------------------------------------------ lo que dice el servidor

    /**
     * Guarda las rondas que le tocan (null: ninguna, por ejemplo si todavía no está en servicio) y
     * vuelve a programar. Lo que este celular ya respondió se conserva.
     */
    @Synchronized
    fun guardarRondas(c: Context, reportes: Reportes?, finTurno: Instant?) {
        val almacen = Almacen(c)
        if (reportes == null) {
            almacen.agendaRondas = null
        } else {
            val anterior = AgendaGuardada.rondasDeJson(almacen.agendaRondas)
            val rondas = (listOfNotNull(reportes.abierta?.hora) + reportes.proximas).map { it.toEpochMilli() }.distinct()
            val delServidor = listOfNotNull(reportes.abierta?.takeIf { it.hecha }?.hora?.toEpochMilli())
            val hechas = (anterior?.hechas.orEmpty() + delServidor).filter { it in rondas }.toSet()
            val tolerancia = reportes.toleranciaMin.coerceIn(1, 60) * Agenda.MINUTO_MS
            val hasta = finTurno?.toEpochMilli() ?: ((rondas.maxOrNull() ?: 0L) + tolerancia)
            almacen.agendaRondas = AgendaGuardada.rondasAJson(Agenda.Rondas(rondas, tolerancia, hechas, hasta))
        }
        programar(c)
    }

    /** Guarda la confirmación de su próximo turno (null: no tiene ninguno) y vuelve a programar. */
    @Synchronized
    fun guardarAsistencia(c: Context, asistencia: Asistencia?) {
        val almacen = Almacen(c)
        val guardada = AgendaGuardada.asistenciaDeJson(almacen.agendaAsistencia)
        almacen.agendaAsistencia = asistencia?.let {
            val texto = "tu turno de las " + Horas.hora(it.inicio) + (it.puesto?.let { p -> " ($p)" } ?: "")
            val clave = "${it.fecha}|${it.turno}"
            // Las veces que ya sonó para ese mismo turno (D280).
            val anterior = guardada?.takeIf { g -> g.clave == clave }?.datos
            AgendaGuardada.asistenciaAJson(
                AgendaGuardada.AsistenciaGuardada(
                    clave = clave,
                    datos = Agenda.Asistencia(
                        inicio = it.inicio.toEpochMilli(),
                        abre = it.abre.toEpochMilli(),
                        alerta = it.alerta.toEpochMilli(),
                        respondida = it.respuesta != null,
                        sonadas = anterior?.sonadas ?: 0,
                        ultima = anterior?.ultima ?: 0L,
                    ),
                    texto = texto,
                ),
            )
        }
        programar(c)
    }

    /** El agente ya envió su reporte de esa ronda (aceptado, o guardado sin señal): deja de sonar. */
    @Synchronized
    fun marcarRondaHecha(c: Context, ronda: Long) {
        val almacen = Almacen(c)
        AgendaGuardada.rondasDeJson(almacen.agendaRondas)?.let {
            almacen.agendaRondas = AgendaGuardada.rondasAJson(it.copy(hechas = it.hechas + ronda))
        }
        callar(c)
        programar(c)
    }

    /** Si este celular ya tiene esa ronda como hecha (aunque el servidor todavía no lo sepa). */
    fun rondaHecha(c: Context, ronda: Long): Boolean =
        AgendaGuardada.rondasDeJson(Almacen(c).agendaRondas)?.hechas?.contains(ronda) == true

    /** El agente respondió la confirmación: deja de sonar. */
    @Synchronized
    fun marcarAsistenciaRespondida(c: Context) {
        val almacen = Almacen(c)
        AgendaGuardada.asistenciaDeJson(almacen.agendaAsistencia)?.let {
            almacen.agendaAsistencia = AgendaGuardada.asistenciaAJson(it.copy(datos = it.datos.copy(respondida = true)))
        }
        callar(c)
        programar(c)
    }

    // ------------------------------------------------------------------ programar y sonar

    /**
     * Programa la próxima alarma de cada tipo según lo guardado, y muestra o quita los avisos fijos
     * («Ronda abierta», «Confirma tu asistencia»). Sin la hora del servidor (por ejemplo, el
     * celular se reinició) no programa nada: espera a que la app vuelva a hablar con el servidor.
     */
    @Synchronized
    fun programar(c: Context) {
        val almacen = Almacen(c)
        val ahora = horaServidor(c, almacen) ?: return
        val rondas = AgendaGuardada.rondasDeJson(almacen.agendaRondas)
        val asistencia = AgendaGuardada.asistenciaDeJson(almacen.agendaAsistencia)

        programarUna(c, RONDA, rondas?.let { Agenda.proximaRonda(it, ahora) }?.minus(ahora))
        val pendiente = rondas?.let { Agenda.rondaPendiente(it, ahora) }
        if (rondas != null && pendiente != null) {
            avisoRonda(c, pendiente, Agenda.cierre(rondas, pendiente))
        } else {
            NotificationManagerCompat.from(c).cancel(ID_RONDA)
        }

        programarUna(c, ASISTENCIA, asistencia?.let { Agenda.proximaAsistencia(it.datos, ahora) }?.minus(ahora))
        val porResponder = asistencia?.takeIf { Agenda.asistenciaPendiente(it.datos, ahora) }
        if (porResponder != null) avisoAsistencia(c, porResponder) else NotificationManagerCompat.from(c).cancel(ID_ASISTENCIA)

        if (pendiente == null && (asistencia == null || !Agenda.asistenciaSuena(asistencia.datos, ahora))) callar(c)
    }

    /** Sonó una alarma de la app: si todavía toca, suena; después se programa la siguiente. */
    @Synchronized
    fun alSonar(c: Context, accion: String?) {
        if (accion == CALLAR) {
            // El agente quitó el aviso de la alarma: deja de sonar (vuelve en la próxima repetición).
            callar(c)
            return
        }
        val almacen = Almacen(c)
        if (!almacen.tieneSesion()) {
            cancelarTodo(c)
            return
        }
        val ahora = horaServidor(c, almacen) ?: return
        when (accion) {
            RONDA -> AgendaGuardada.rondasDeJson(almacen.agendaRondas)?.let { r ->
                Agenda.rondaPendiente(r, ahora)?.let { ronda ->
                    sonar(
                        c,
                        "Ronda de las ${hora(ronda)}: envía tu reporte",
                        "Abre la app y toca «Enviar mi reporte» antes de las ${hora(Agenda.cierre(r, ronda))}.",
                        Agenda.SUENA_RONDA_MS,
                        suave = false,
                    )
                }
            }
            ASISTENCIA -> AgendaGuardada.asistenciaDeJson(almacen.agendaAsistencia)?.let { a ->
                if (Agenda.asistenciaToca(a.datos, ahora)) {
                    val sono = a.datos.copy(sonadas = a.datos.sonadas + 1, ultima = ahora)
                    almacen.agendaAsistencia = AgendaGuardada.asistenciaAJson(a.copy(datos = sono))
                    sonar(
                        c,
                        "¿Asistirás a tu turno?",
                        "Confirma si asistirás a ${a.texto}. Toca para responder.",
                        Agenda.SUENA_ASISTENCIA_MS,
                        suave = true,
                    )
                }
            }
        }
        programar(c)
    }

    /**
     * D229: la alerta «salió de su puesto» es solo para el centro de control. Las versiones 0.6.2 y
     * 0.6.3 dejaban un aviso fijo en el celular: se quita si quedó alguno.
     */
    fun quitarAvisoFueraDePuesto(c: Context) {
        NotificationManagerCompat.from(c).cancel(ID_FUERA)
    }

    /** El agente abrió la app o respondió: deja de sonar (el aviso fijo queda mientras falte responder). */
    fun callar(c: Context) {
        ServicioAlarma.detener(c)
        NotificationManagerCompat.from(c).cancel(ID_SONANDO)
    }

    /** Sin registro (salió, o el servidor ya no reconoce el celular): nada más suena. */
    @Synchronized
    fun cancelarTodo(c: Context) {
        val gestor = c.getSystemService(AlarmManager::class.java)
        gestor?.cancel(pendiente(c, RONDA))
        gestor?.cancel(pendiente(c, ASISTENCIA))
        ServicioAlarma.detener(c)
        val avisos = NotificationManagerCompat.from(c)
        avisos.cancel(ID_SONANDO)
        avisos.cancel(ID_RONDA)
        avisos.cancel(ID_ASISTENCIA)
        avisos.cancel(ID_FUERA)
    }

    private fun horaServidor(c: Context, almacen: Almacen): Long? =
        almacen.horaServidorMs(SystemClock.elapsedRealtime(), Celular.arranque(c))

    private fun hora(ms: Long): String = Horas.hora(Instant.ofEpochMilli(ms))

    /**
     * Programa (o quita, si [dentroDeMs] es null) la alarma de ese tipo. Con el permiso de alarmas
     * exactas, como un despertador: Android la respeta aunque el celular esté en reposo profundo. Sin
     * él, con la app cerrada puede no sonar o sonar muy tarde (hallazgo 248: la revisión del celular
     * y el inicio lo avisan).
     */
    private fun programarUna(c: Context, accion: String, dentroDeMs: Long?) {
        val gestor = c.getSystemService(AlarmManager::class.java) ?: return
        val pendiente = pendiente(c, accion)
        if (dentroDeMs == null) {
            gestor.cancel(pendiente)
            return
        }
        val espera = dentroDeMs.coerceAtLeast(1_000L)
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || gestor.canScheduleExactAlarms()) {
                gestor.setAlarmClock(AlarmManager.AlarmClockInfo(System.currentTimeMillis() + espera, abrirApp(c)), pendiente)
            } else {
                gestor.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + espera, pendiente)
            }
        } catch (e: SecurityException) {
            gestor.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + espera, pendiente)
        }
    }

    private fun pendiente(c: Context, accion: String): PendingIntent = PendingIntent.getBroadcast(
        c,
        if (accion == RONDA) 2001 else 2002,
        Intent(c, ReceptorAlarmas::class.java).setAction(accion),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    // Hallazgos 229 y 249: con SINGLE_TOP (y «singleTop» en el manifiesto) tocar el aviso de la
    // alarma trae al frente la pantalla que ya está abierta; sin él, Android la cerraba y creaba
    // otra, y el agente que la tocaba sin señal ya no podía dejar su reporte guardado.
    internal fun abrirApp(c: Context): PendingIntent = PendingIntent.getActivity(
        c,
        2003,
        Intent(c, MainActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP,
        ),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Quitar el aviso de la alarma la calla. */
    internal fun pedirCallar(c: Context): PendingIntent = PendingIntent.getBroadcast(
        c,
        2004,
        Intent(c, ReceptorAlarmas::class.java).setAction(CALLAR),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /**
     * Suena como despertador hasta que el agente abra la app o pase [duracionMs]. El sonido lo toca
     * la app (D203); si Android no la deja, suena la notificación de alarma.
     *
     * @param suave a la mitad del volumen: la de la asistencia, que suena en su casa (D280)
     */
    private fun sonar(c: Context, titulo: String, texto: String, duracionMs: Long, suave: Boolean) {
        if (!ServicioAlarma.iniciar(c, titulo, texto, duracionMs, suave)) sonarConNotificacion(c, titulo, texto, duracionMs)
    }

    /** La notificación de alarma de antes (F2.3): en algunos celulares no se oye en vibrador. */
    internal fun sonarConNotificacion(c: Context, titulo: String, texto: String, duracionMs: Long) {
        crearCanal(c)
        val n = NotificationCompat.Builder(c, CANAL)
            .setSmallIcon(R.drawable.ic_notificacion)
            .setContentTitle(titulo)
            .setContentText(texto)
            .setStyle(NotificationCompat.BigTextStyle().bigText(texto))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setAutoCancel(true)
            .setTimeoutAfter(duracionMs)
            .setContentIntent(abrirApp(c))
            .build()
        n.flags = n.flags or Notification.FLAG_INSISTENT
        Avisos.publicar(c, ID_SONANDO, n)
    }

    private fun avisoRonda(c: Context, ronda: Long, cierra: Long) {
        val texto = "Abre la app y toca «Enviar mi reporte» antes de las ${hora(cierra)}."
        Avisos.publicar(
            c,
            ID_RONDA,
            NotificationCompat.Builder(c, Avisos.CANAL_AVISOS)
                .setSmallIcon(R.drawable.ic_notificacion)
                .setContentTitle("Ronda de las ${hora(ronda)}: falta tu reporte")
                .setContentText(texto)
                .setStyle(NotificationCompat.BigTextStyle().bigText(texto))
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(abrirApp(c))
                .build(),
        )
    }

    private fun avisoAsistencia(c: Context, a: AgendaGuardada.AsistenciaGuardada) {
        val texto = "Confirma si asistirás a ${a.texto}. Puedes responder hasta las ${hora(a.datos.inicio)}."
        Avisos.publicar(
            c,
            ID_ASISTENCIA,
            NotificationCompat.Builder(c, Avisos.CANAL_AVISOS)
                .setSmallIcon(R.drawable.ic_notificacion)
                .setContentTitle("¿Asistirás a tu turno?")
                .setContentText(texto)
                .setStyle(NotificationCompat.BigTextStyle().bigText(texto))
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(abrirApp(c))
                .build(),
        )
    }
}

/**
 * Lo despiertan las alarmas de las rondas y de la asistencia, y quitar el aviso de la alarma (solo la
 * propia app puede enviarle esto).
 */
class ReceptorAlarmas : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        Alarmas.alSonar(c, intent.action)
    }
}
