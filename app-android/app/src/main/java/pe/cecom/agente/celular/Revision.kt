package pe.cecom.agente.celular

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import pe.cecom.agente.datos.Almacen
import pe.cecom.agente.logica.Marcas
import pe.cecom.agente.logica.Reanudacion
import pe.cecom.agente.logica.RevisionAlarmas

/** [OPCIONAL]: un ajuste que el agente puede dar o no; no cuenta entre los que faltan (D269). */
enum class EstadoPunto { BIEN, FALTA, REVISAR, NO_APLICA, OPCIONAL }

/** Lo que hace el botón de un punto de la revisión. */
sealed interface Accion {
    /** Pedir permisos con el cuadro de Android. [clave] sirve para recordar que ya se pidieron. */
    class PedirPermisos(val clave: String, val permisos: Array<String>) : Accion

    /** Abrir un ajuste del celular: se prueban en orden hasta que uno abra. */
    class AbrirAjustes(val intentos: List<Intent>) : Accion

    /** Que suene la alarma unos segundos, para oírla (D203). */
    object ProbarAlarma : Accion

    /**
     * Explicar para qué es antes de pedirlo (D269): la pantalla muestra el texto y solo si el agente
     * toca «Continuar» hace lo que sigue.
     */
    class Explicar(val titulo: String, val texto: String, val despues: Accion) : Accion
}

class Punto(
    val titulo: String,
    val estado: EstadoPunto,
    val explicacion: String,
    val boton: String? = null,
    val accion: Accion? = null,
)

/**
 * Revisión del celular (docs/DISENO_F2.md §9): lo que necesita la app para funcionar en el turno.
 * Se calcula cada vez que la app vuelve a la vista, porque el agente cambia los ajustes afuera.
 */
object Revision {

    fun puntos(actividad: Activity, almacen: Almacen, usaUbicacion: Boolean, nombreApp: String): List<Punto> {
        val familia = Marcas.familia(Build.MANUFACTURER ?: "", Build.BRAND ?: "")
        val lista = mutableListOf(
            notificaciones(actividad, almacen),
            ubicacion(actividad, almacen, usaUbicacion),
            ubicacionConLaAppCerrada(actividad, almacen, usaUbicacion),
            gps(actividad, usaUbicacion),
            bateria(actividad),
            alarmas(actividad),
            sonidoDeLasAlarmas(actividad),
            horaAutomatica(actividad),
        )
        val pasos = Marcas.pasos(familia, nombreApp)
        if (pasos.isNotEmpty()) {
            lista.add(
                Punto(
                    titulo = "Ajustes propios de ${familia.nombre}",
                    estado = EstadoPunto.REVISAR,
                    explicacion = "Tu marca puede cerrar la app aunque Android la deje funcionar. " +
                        "Revísalo a mano (la app no lo puede comprobar):\n" +
                        pasos.joinToString("\n") { "• $it" },
                    boton = "Abrir los ajustes de la app",
                    accion = Accion.AbrirAjustes(listOf(detallesDeLaApp(actividad))),
                ),
            )
        }
        return lista
    }

    /** Abre el primer ajuste que el celular tenga. false si ninguno se pudo abrir. */
    fun abrir(contexto: Context, intentos: List<Intent>): Boolean {
        for (intento in intentos) {
            try {
                contexto.startActivity(intento)
                return true
            } catch (e: ActivityNotFoundException) {
                // Esta pantalla no existe en este celular: se prueba la siguiente.
            } catch (e: SecurityException) {
                // El fabricante no deja abrirla desde otra app: se prueba la siguiente.
            }
        }
        return false
    }

    private fun concedido(c: Context, permiso: String) =
        ContextCompat.checkSelfPermission(c, permiso) == PackageManager.PERMISSION_GRANTED

    private fun puedePreguntar(a: Activity, almacen: Almacen, permiso: String) =
        !almacen.yaSePidio(permiso) || ActivityCompat.shouldShowRequestPermissionRationale(a, permiso)

    private fun detallesDeLaApp(c: Context) =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", c.packageName, null))

    /**
     * Hallazgo 246: si a este celular le falta algo de lo que la alarma necesita para sonar con la
     * app cerrada: las notificaciones, la batería sin restricciones o las alarmas exactas. Son los
     * mismos datos de los puntos de esta revisión, sin la pantalla: mientras falte alguno, el inicio
     * no promete «A esa hora sonará una alarma».
     */
    fun alarmaPuedeFallar(c: Context): Boolean = RevisionAlarmas.alarmaPuedeFallar(
        notificaciones = notificacionesPermitidas(c),
        bateriaSinRestriccion = bateriaSinRestriccion(c),
        alarmasExactas = alarmasExactas(c),
    )

    private fun notificacionesPermitidas(c: Context): Boolean = NotificationManagerCompat.from(c).areNotificationsEnabled()

    private fun bateriaSinRestriccion(c: Context): Boolean =
        c.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(c.packageName) == true

    /** Si el celular deja programar las alarmas a su hora exacta (el permiso existe desde Android 12). */
    private fun alarmasExactas(c: Context): Boolean {
        val permitidas = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            c.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms()
        } else {
            null
        }
        return RevisionAlarmas.alarmasExactas(Build.VERSION.SDK_INT, permitidas)
    }

    /** El botón que lleva a «Alarmas y recordatorios» (ese ajuste existe desde Android 12). */
    private fun permitirAlarmas(c: Context): Accion {
        val ajuste = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + c.packageName)))
        } else {
            emptyList()
        }
        return Accion.AbrirAjustes(ajuste + detallesDeLaApp(c))
    }

    /**
     * Hallazgo 253: qué hace «No molestar» con las alarmas en este momento. Leer el modo no pide
     * ningún permiso. Solo ve el de ahora, no uno programado para la noche.
     */
    private fun noMolestar(gestor: NotificationManager?): RevisionAlarmas.NoMolestar {
        if (gestor == null) return RevisionAlarmas.NoMolestar.DEJA_SONAR
        val filtro = gestor.currentInterruptionFilter
        val categorias = if (filtro == NotificationManager.INTERRUPTION_FILTER_PRIORITY) {
            try {
                // Lo que «solo prioridad» deja pasar ahora mismo; desde Android 11 se puede pedir
                // ya con los modos programados que estén activos.
                val politica = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    gestor.consolidatedNotificationPolicy
                } else {
                    gestor.notificationPolicy
                }
                politica?.priorityCategories
            } catch (e: RuntimeException) {
                // Algunos celulares no dejan leerlo: entonces no se sabe, y no se afirma nada.
                null
            }
        } else {
            null
        }
        return RevisionAlarmas.noMolestar(filtro, Build.VERSION.SDK_INT, categorias)
    }

    private fun notificaciones(a: Activity, almacen: Almacen): Punto {
        val titulo = "Notificaciones"
        if (notificacionesPermitidas(a)) {
            return Punto(titulo, EstadoPunto.BIEN, "Permitidas: la app podrá avisarte con sonido.")
        }
        val explicacion = "Sin notificaciones no recibirás las alertas de tus reportes ni de tu turno."
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val permiso = Manifest.permission.POST_NOTIFICATIONS
            if (!concedido(a, permiso) && puedePreguntar(a, almacen, permiso)) {
                return Punto(
                    titulo, EstadoPunto.FALTA, explicacion, "Permitir notificaciones",
                    Accion.PedirPermisos(permiso, arrayOf(permiso)),
                )
            }
        }
        val ajuste = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, a.packageName)
        return Punto(
            titulo, EstadoPunto.FALTA, "$explicacion Actívalas en los ajustes de la app.",
            "Abrir ajustes", Accion.AbrirAjustes(listOf(ajuste, detallesDeLaApp(a))),
        )
    }

    private fun ubicacion(a: Activity, almacen: Almacen, usaUbicacion: Boolean): Punto {
        val titulo = "Ubicación precisa"
        if (!usaUbicacion) {
            return Punto(
                titulo, EstadoPunto.NO_APLICA,
                "No aceptaste el aviso de uso de la ubicación: la app no la pedirá ni la usará. " +
                    "Si cambias de opinión, cambia tu respuesta desde el inicio.",
            )
        }
        val fina = Manifest.permission.ACCESS_FINE_LOCATION
        if (concedido(a, fina)) {
            return Punto(titulo, EstadoPunto.BIEN, "Permitida mientras usas la app.")
        }
        val explicacion = if (concedido(a, Manifest.permission.ACCESS_COARSE_LOCATION)) {
            "Diste solo la ubicación aproximada: con ella no se puede comprobar tu llegada. " +
                "Cambia a «Ubicación precisa»."
        } else {
            "Elige «Mientras se usa la app» y deja activada «Ubicación precisa». " +
                "El permiso «todo el tiempo» es opcional: se explica en el punto siguiente."
        }
        return if (puedePreguntar(a, almacen, fina)) {
            Punto(
                titulo, EstadoPunto.FALTA, explicacion, "Permitir ubicación",
                Accion.PedirPermisos(fina, arrayOf(fina, Manifest.permission.ACCESS_COARSE_LOCATION)),
            )
        } else {
            Punto(
                titulo, EstadoPunto.FALTA, "$explicacion Cámbialo en Permisos → Ubicación.",
                "Abrir ajustes", Accion.AbrirAjustes(listOf(detallesDeLaApp(a))),
            )
        }
    }

    /**
     * D269: el permiso opcional «Permitir todo el tiempo», para que el envío vuelva solo si el
     * celular cierra la app en pleno turno. Qué caso sale lo decide [Reanudacion.punto]. Nunca sale
     * como «Falta»: sin él la app funciona igual que antes. Antes de pedirlo se explica para qué es
     * ([Accion.Explicar]); solo se pide cuando ya está la ubicación precisa. En Android 10 lo pide
     * el cuadro de Android; desde Android 11 Android abre su página de ajustes, y ahí el agente
     * elige la opción (su nombre lo da el propio celular).
     */
    private fun ubicacionConLaAppCerrada(a: Activity, almacen: Almacen, usaUbicacion: Boolean): Punto {
        val titulo = Reanudacion.TITULO
        val caso = Reanudacion.punto(
            usaUbicacion = usaUbicacion,
            android = Build.VERSION.SDK_INT,
            precisa = Celular.tienePrecisa(a),
            concedido = Celular.tieneSegundoPlano(a),
            // Antes de Android 10 no hay nada que preguntar ([Reanudacion.punto] ni lo mira).
            puedePreguntar = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                puedePreguntar(a, almacen, Manifest.permission.ACCESS_BACKGROUND_LOCATION),
        )
        val opcion = Reanudacion.opcion(nombreDeLaOpcion(a))
        return when (caso) {
            Reanudacion.Punto.NO_APLICA -> Punto(titulo, EstadoPunto.NO_APLICA, Reanudacion.NO_APLICA)
            Reanudacion.Punto.SIN_PERMISO_APARTE -> Punto(titulo, EstadoPunto.BIEN, Reanudacion.SIN_PERMISO_APARTE)
            Reanudacion.Punto.PRIMERO_LA_PRECISA -> Punto(titulo, EstadoPunto.OPCIONAL, Reanudacion.PRIMERO_LA_PRECISA)
            Reanudacion.Punto.CONCEDIDO -> Punto(titulo, EstadoPunto.BIEN, Reanudacion.concedido(opcion))
            Reanudacion.Punto.PEDIR -> Punto(
                titulo, EstadoPunto.OPCIONAL, Reanudacion.explicacion(opcion), "Dar este permiso (opcional)",
                Accion.Explicar(titulo, Reanudacion.antesDePedir(opcion, enAjustes = false), pedirSegundoPlano()),
            )
            Reanudacion.Punto.IR_A_AJUSTES -> Punto(
                titulo, EstadoPunto.OPCIONAL, Reanudacion.enAjustes(opcion), "Abrir ajustes (opcional)",
                Accion.Explicar(
                    titulo,
                    Reanudacion.antesDePedir(opcion, enAjustes = true),
                    Accion.AbrirAjustes(listOf(detallesDeLaApp(a))),
                ),
            )
        }
    }

    // El permiso existe desde Android 10, y solo desde ahí se llega a pedirlo ([Reanudacion.punto]).
    @SuppressLint("InlinedApi")
    private fun pedirSegundoPlano(): Accion {
        val permiso = Manifest.permission.ACCESS_BACKGROUND_LOCATION
        // Se pide solo, nunca junto con otro: desde Android 11, Android no atiende el pedido si va acompañado.
        return Accion.PedirPermisos(permiso, arrayOf(permiso))
    }

    /** Cómo llama este celular a la opción «Permitir todo el tiempo» (lo dice desde Android 11). */
    private fun nombreDeLaOpcion(c: Context): String? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                c.packageManager.backgroundPermissionOptionLabel.toString()
            } catch (e: RuntimeException) {
                null
            }
        } else {
            null
        }

    private fun gps(a: Activity, usaUbicacion: Boolean): Punto {
        val titulo = "Ubicación del celular encendida"
        if (!usaUbicacion) {
            return Punto(titulo, EstadoPunto.NO_APLICA, "No hace falta: la app no usará tu ubicación.")
        }
        val gestor = a.getSystemService(LocationManager::class.java)
        val encendida = gestor != null && LocationManagerCompat.isLocationEnabled(gestor)
        return if (encendida) {
            Punto(titulo, EstadoPunto.BIEN, "La ubicación del celular está encendida.")
        } else {
            Punto(
                titulo, EstadoPunto.FALTA,
                "Enciende la ubicación del celular (en el panel de arriba o en Ajustes).",
                "Encender la ubicación",
                Accion.AbrirAjustes(listOf(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))),
            )
        }
    }

    private fun bateria(a: Activity): Punto {
        val titulo = "Batería sin restricciones"
        if (bateriaSinRestriccion(a)) {
            return Punto(titulo, EstadoPunto.BIEN, "Android no cerrará la app para ahorrar batería.")
        }
        val pedir = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:" + a.packageName),
        )
        return Punto(
            titulo, EstadoPunto.FALTA,
            "Si el celular ahorra batería con esta app, puede cerrarla en pleno turno. " +
                "Elige «Permitir» o «Sin restricciones».",
            "Quitar la restricción",
            Accion.AbrirAjustes(
                listOf(pedir, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), detallesDeLaApp(a)),
            ),
        )
    }

    private fun alarmas(a: Activity): Punto {
        val titulo = "Alarmas y recordatorios"
        if (!alarmasExactas(a)) {
            // Hallazgo 248: no son «minutos de retraso»: sin este permiso Android puede atrasarla
            // cerca de una hora y, con la app cerrada, no deja arrancar el sonido de despertador.
            return Punto(
                titulo, EstadoPunto.FALTA,
                "Sin este permiso, las alertas de tus reportes con la app cerrada pueden no sonar o " +
                    "sonar muy tarde. Activa «Permitir alarmas y recordatorios».",
                "Permitir alarmas",
                permitirAlarmas(a),
            )
        }
        return Punto(titulo, EstadoPunto.BIEN, "Permitidas: las alertas sonarán a su hora.")
    }

    /**
     * Que las alarmas de las rondas y de la asistencia suenen de verdad (F2.3, D199). Qué caso sale
     * lo decide [RevisionAlarmas.sonido]. Hallazgos 248 y 253: no sale «Listo» si el celular no deja
     * programar alarmas exactas o si «No molestar» las calla; antes salía «Listo» y la prueba sonaba
     * (la app estaba a la vista), pero con la app cerrada la alarma no sonaba.
     */
    private fun sonidoDeLasAlarmas(a: Activity): Punto {
        val titulo = "Sonido de las alarmas"
        Alarmas.crearCanal(a)
        val gestor = a.getSystemService(NotificationManager::class.java)
        val canal = gestor?.getNotificationChannel(Alarmas.CANAL)
        val canalConSonido =
            canal != null && canal.importance >= NotificationManager.IMPORTANCE_DEFAULT && canal.sound != null
        val audio = a.getSystemService(AudioManager::class.java)
        val volumenEnCero = audio != null && audio.getStreamVolume(AudioManager.STREAM_ALARM) == 0
        return when (RevisionAlarmas.sonido(canalConSonido, volumenEnCero, alarmasExactas(a), noMolestar(gestor))) {
            RevisionAlarmas.Sonido.CANAL_SILENCIADO -> {
                val ajuste = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, a.packageName)
                    .putExtra(Settings.EXTRA_CHANNEL_ID, Alarmas.CANAL)
                Punto(
                    titulo, EstadoPunto.FALTA,
                    "Las alarmas de tus reportes y de tu asistencia están silenciadas. Activa el sonido de " +
                        "«Reportes y asistencia».",
                    "Abrir ajustes",
                    Accion.AbrirAjustes(listOf(ajuste, detallesDeLaApp(a))),
                )
            }
            RevisionAlarmas.Sonido.VOLUMEN_EN_CERO -> Punto(
                titulo, EstadoPunto.FALTA,
                "El volumen de alarma de tu celular está en cero: súbelo, o no escucharás tus reportes.",
                "Abrir sonido",
                Accion.AbrirAjustes(listOf(Intent(Settings.ACTION_SOUND_SETTINGS))),
            )
            // Sin la prueba: aquí sonaría (la app está a la vista) y parecería que todo está bien.
            RevisionAlarmas.Sonido.PUEDE_NO_SONAR -> Punto(
                titulo, EstadoPunto.FALTA,
                "Con la app cerrada la alarma puede no sonar o sonar muy tarde. Activa «Alarmas y recordatorios».",
                "Permitir alarmas",
                permitirAlarmas(a),
            )
            RevisionAlarmas.Sonido.NO_MOLESTAR_LAS_CALLA -> Punto(
                titulo, EstadoPunto.FALTA,
                "Tu celular está en «No molestar» y así no deja sonar las alarmas. Apaga «No molestar», " +
                    "o permite las alarmas en ese modo.",
                "Abrir sonido",
                Accion.AbrirAjustes(listOf(Intent(Settings.ACTION_SOUND_SETTINGS))),
            )
            RevisionAlarmas.Sonido.NO_MOLESTAR_SIN_COMPROBAR -> Punto(
                titulo, EstadoPunto.REVISAR,
                "Tu celular está en «No molestar» y la app no puede comprobar si deja sonar las alarmas. " +
                    "Pruébala: si no se oye fuerte, apaga «No molestar» o permite las alarmas en ese modo.",
                "Probar la alarma (5 segundos)",
                Accion.ProbarAlarma,
            )
            // Que el celular la deje sonar no se puede comprobar desde la app: el agente la oye (hallazgo 114).
            RevisionAlarmas.Sonido.BIEN -> Punto(
                titulo, EstadoPunto.BIEN,
                "Suenan fuerte, como despertador, aunque el celular esté en silencio o en vibrador, salvo " +
                    "que actives «No molestar» sin permitir alarmas. Pruébala: debe oírse fuerte y vibrar.",
                "Probar la alarma (5 segundos)",
                Accion.ProbarAlarma,
            )
        }
    }

    private fun horaAutomatica(a: Activity): Punto {
        val titulo = "Fecha y hora automáticas"
        val automatica = Settings.Global.getInt(a.contentResolver, Settings.Global.AUTO_TIME, 0) == 1
        return if (automatica) {
            Punto(titulo, EstadoPunto.BIEN, "El celular toma la hora de la red.")
        } else {
            Punto(
                titulo, EstadoPunto.FALTA,
                "Activa «Fecha y hora automáticas». El sistema decide siempre con la hora del " +
                    "servidor, pero así el celular te muestra la hora correcta.",
                "Abrir fecha y hora",
                Accion.AbrirAjustes(listOf(Intent(Settings.ACTION_DATE_SETTINGS))),
            )
        }
    }
}
