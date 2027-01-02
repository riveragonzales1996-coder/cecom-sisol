package pe.cecom.agente.celular

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import pe.cecom.agente.MainActivity
import pe.cecom.agente.R
import pe.cecom.agente.datos.Almacen
import pe.cecom.agente.datos.Turno
import pe.cecom.agente.logica.Textos

/** Notificaciones de la app: la del turno en curso y los avisos al agente (las alarmas, en Alarmas.kt). */
object Avisos {

    private const val CANAL_TURNO = "turno"
    internal const val CANAL_AVISOS = "avisos"

    const val ID_TURNO = 1001
    private const val ID_CONTINUAR = 1002
    private const val ID_LLEGADA = 1003
    private const val ID_PRONTO = 1004
    private const val ID_REGISTRO = 1005
    private const val ID_REPORTE = 1009
    private const val ID_OCURRENCIA = 1010
    private const val ID_OCURRENCIA_RECHAZADA = 1011
    private const val ID_EMERGENCIA = 1012

    // (1006 a 1008 y 1013 son de las alarmas, en Alarmas.kt: con el mismo número un aviso borraría al otro.)
    private const val ID_REPORTE_DESCARTADO = 1014
    private const val ID_DOBLE_TURNO = 1015
    private const val NO_SE_SABE_CUAL = "?"

    /**
     * Solo para las pruebas automáticas, que corren sin un celular: si se pone, los avisos sencillos
     * (título y mensaje) llegan aquí en vez de mostrarse, para comprobar qué se le dice al agente.
     * La app nunca lo toca: queda en null.
     */
    @Volatile
    internal var paraPruebas: ((titulo: String, mensaje: String) -> Unit)? = null

    /** Crea los canales (Android los conserva; crearlos otra vez no cambia nada). */
    fun crearCanales(c: Context) {
        val gestor = c.getSystemService(NotificationManager::class.java) ?: return
        gestor.createNotificationChannel(
            NotificationChannel(CANAL_TURNO, "Turno en curso", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Se muestra mientras la app envía tu ubicación durante el turno."
                setShowBadge(false)
            },
        )
        gestor.createNotificationChannel(
            NotificationChannel(CANAL_AVISOS, "Avisos del turno", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Tu llegada validada y los avisos para continuar tu turno."
            },
        )
        Alarmas.crearCanal(c)
    }

    // Hallazgos 229 y 249: con SINGLE_TOP (y «singleTop» en el manifiesto) tocar el aviso trae al
    // frente la pantalla que ya está abierta; sin él, Android la cerraba y creaba otra.
    private fun abrirApp(c: Context): PendingIntent = PendingIntent.getActivity(
        c,
        0,
        Intent(c, MainActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP,
        ),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** La notificación fija mientras se envía la ubicación (la exige Android y avisa al agente). */
    fun turno(c: Context, texto: String): Notification =
        NotificationCompat.Builder(c, CANAL_TURNO)
            .setSmallIcon(R.drawable.ic_notificacion)
            .setContentTitle("CECOM · Turno en curso")
            .setContentText(texto)
            .setStyle(NotificationCompat.BigTextStyle().bigText(texto))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(abrirApp(c))
            .build()

    fun actualizarTurno(c: Context, texto: String) = publicar(c, ID_TURNO, turno(c, texto))

    /** Tras reiniciar el celular o si Android cerró la app en pleno turno. */
    fun continuarTurno(c: Context) = publicar(
        c,
        ID_CONTINUAR,
        NotificationCompat.Builder(c, CANAL_AVISOS)
            .setSmallIcon(R.drawable.ic_notificacion)
            .setContentTitle("Tu turno sigue")
            .setContentText("Toca para continuar el envío de tu ubicación.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(abrirApp(c))
            .build(),
    )

    /** Solo «Tu turno sigue». El de «Tu turno empieza pronto» puede ser de su turno siguiente. */
    fun quitarSigue(c: Context) = NotificationManagerCompat.from(c).cancel(ID_CONTINUAR)

    fun quitarContinuar(c: Context) {
        val gestor = NotificationManagerCompat.from(c)
        gestor.cancel(ID_CONTINUAR)
        gestor.cancel(ID_PRONTO)
    }

    /**
     * D273: le autorizaron un doble turno y falta que lo marque. Suena una sola vez por cada uno, aunque
     * el agente borre el aviso o lo toque: si no, el refresco lo repetiría cada hora a quien ya se fue a
     * dormir.
     *
     * @param turno ese doble turno; null desde el envío del turno que termina, que no sabe cuál es
     */
    fun marcarDobleTurno(c: Context, turno: Turno? = null) {
        val almacen = Almacen(c)
        val avisado = almacen.dobleTurnoAvisado
        val este = turno?.let { "${it.inicio}|${it.fin}|${it.sede}" } ?: avisado ?: NO_SE_SABE_CUAL
        almacen.dobleTurnoAvisado = este
        if (avisado == este || avisado == NO_SE_SABE_CUAL) return
        sencillo(
            c,
            ID_DOBLE_TURNO,
            "Te autorizaron un doble turno",
            "Si te quedas, abre la app dentro de la sede y toca «Reportar mi llegada».",
        )
    }

    /** Ya lo marcó, se lo retiraron o terminaron sus horas. Si le autorizan otro, vuelve a avisar. */
    fun quitarDobleTurno(c: Context) {
        NotificationManagerCompat.from(c).cancel(ID_DOBLE_TURNO)
        Almacen(c).dobleTurnoAvisado = null
    }

    /**
     * D289: falta que el agente toque «Empezar mi turno». Es un solo aviso: el nuevo reemplaza al
     * anterior.
     *
     * @param pronto si todavía no es la hora del turno
     * @param sueneOtraVez false si solo se repite: suena otra vez nada más si el agente lo borró
     */
    fun empezarTurno(c: Context, pronto: Boolean, sueneOtraVez: Boolean) {
        val titulo = if (pronto) "Tu turno empieza pronto" else "Falta que empieces tu turno"
        val mensaje = "Abre la app y toca «Empezar mi turno»."
        paraPruebas?.let {
            it(titulo, mensaje)
            return
        }
        publicar(
            c,
            ID_PRONTO,
            NotificationCompat.Builder(c, CANAL_AVISOS)
                .setSmallIcon(R.drawable.ic_notificacion)
                .setContentTitle(titulo)
                .setContentText(mensaje)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setOnlyAlertOnce(!sueneOtraVez)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setAutoCancel(true)
                .setContentIntent(abrirApp(c))
                .build(),
        )
    }

    /** Ese turno terminó o se lo quitaron sin que lo empezara: el aviso ya no es cierto (D289). */
    fun quitarEmpezar(c: Context) = NotificationManagerCompat.from(c).cancel(ID_PRONTO)

    /** El servidor ya no reconoce este celular: el envío se detuvo y se borró el registro. */
    fun registroPerdido(c: Context) = publicar(
        c,
        ID_REGISTRO,
        NotificationCompat.Builder(c, CANAL_AVISOS)
            .setSmallIcon(R.drawable.ic_notificacion)
            .setContentTitle("Este celular ya no está registrado")
            .setContentText("Se detuvo el envío de tu ubicación. Pide un código nuevo al administrador.")
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText("Se detuvo el envío de tu ubicación. Pide un código nuevo al administrador."),
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(abrirApp(c))
            .build(),
    )

    fun llegada(c: Context, mensaje: String) = publicar(
        c,
        ID_LLEGADA,
        NotificationCompat.Builder(c, CANAL_AVISOS)
            .setSmallIcon(R.drawable.ic_notificacion)
            .setContentTitle("Llegada validada")
            .setContentText(mensaje)
            .setStyle(NotificationCompat.BigTextStyle().bigText(mensaje))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(abrirApp(c))
            .build(),
    )

    /**
     * Los reportes guardados sin señal que ya llegaron al servidor en este envío, y lo que respondió
     * de cada uno (D198). Hallazgo 259: el título dice si quedaron aceptados o no
     * ([Textos.tituloReportesGuardados]); antes decía siempre «se envió», también cuando el servidor
     * no lo aceptaba. Es UN solo aviso por envío (segunda revisión de la auditoría): con uno por
     * reporte, como todos llevan el mismo número, cada uno borraba al anterior.
     *
     * @param llegaron por cada reporte, en orden: si el servidor lo aceptó y su mensaje
     */
    fun reportesEnviados(c: Context, llegaron: List<Pair<Boolean, String>>) {
        if (llegaron.isEmpty()) return
        sencillo(
            c,
            ID_REPORTE,
            Textos.tituloReportesGuardados(llegaron.map { it.first }),
            Textos.mensajeReportesGuardados(llegaron.map { it.second }),
        )
    }

    /** Hallazgo 260: un reporte guardado que ya no se va a enviar (venció o el servidor no lo aceptó). */
    fun reporteDescartado(c: Context, mensaje: String) =
        sencillo(c, ID_REPORTE_DESCARTADO, "Tu reporte guardado NO se envió", mensaje)

    /** Una ocurrencia que esperaba señal llegó al centro de control (F2.4). */
    fun ocurrenciaEnviada(c: Context, mensaje: String) = sencillo(c, ID_OCURRENCIA, "Tu ocurrencia guardada se envió", mensaje)

    /** Una ocurrencia que el servidor no aceptó (no se arregla reintentando). */
    fun ocurrenciaRechazada(c: Context, mensaje: String) =
        sencillo(c, ID_OCURRENCIA_RECHAZADA, "Tu ocurrencia no se pudo enviar", mensaje)

    /** La emergencia que esperaba señal llegó al centro de control (F2.4). */
    fun emergenciaEnviada(c: Context, mensaje: String) = sencillo(c, ID_EMERGENCIA, "Tu emergencia llegó", mensaje)

    /** Hallazgo 186: la emergencia guardada NO llegó (venció sin señal o el servidor no la aceptó). */
    fun emergenciaNoSalio(c: Context, mensaje: String) =
        sencillo(c, ID_EMERGENCIA, "Tu emergencia NO salió: llama a la central", mensaje)

    /** Hallazgos 186 y 194: pasaron 30 minutos sin poder enviar la emergencia. */
    fun emergenciaVencida(c: Context) = emergenciaNoSalio(
        c,
        "Pasaron 30 minutos sin poder enviarla y ya no se envía. Si necesitas ayuda, llama a la central.",
    )

    private fun sencillo(c: Context, id: Int, titulo: String, mensaje: String) {
        paraPruebas?.let {
            it(titulo, mensaje)
            return
        }
        publicar(
            c,
            id,
            NotificationCompat.Builder(c, CANAL_AVISOS)
                .setSmallIcon(R.drawable.ic_notificacion)
                .setContentTitle(titulo)
                .setContentText(mensaje)
                .setStyle(NotificationCompat.BigTextStyle().bigText(mensaje))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(abrirApp(c))
                .build(),
        )
    }

    // El permiso se comprueba justo antes: sin él, simplemente no se muestra.
    @SuppressLint("MissingPermission")
    internal fun publicar(c: Context, id: Int, n: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        try {
            NotificationManagerCompat.from(c).notify(id, n)
        } catch (e: SecurityException) {
            // El agente quitó el permiso justo ahora: no se muestra.
        }
    }
}
