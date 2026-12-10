package pe.cecom.agente.celular

import android.Manifest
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

enum class EstadoPunto { BIEN, FALTA, REVISAR, NO_APLICA }

/** Lo que hace el botón de un punto de la revisión. */
sealed interface Accion {
    /** Pedir permisos con el cuadro de Android. [clave] sirve para recordar que ya se pidieron. */
    class PedirPermisos(val clave: String, val permisos: Array<String>) : Accion

    /** Abrir un ajuste del celular: se prueban en orden hasta que uno abra. */
    class AbrirAjustes(val intentos: List<Intent>) : Accion

    /** Que suene la alarma unos segundos, para oírla (D203). */
    object ProbarAlarma : Accion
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

    private fun notificaciones(a: Activity, almacen: Almacen): Punto {
        val titulo = "Notificaciones"
        if (NotificationManagerCompat.from(a).areNotificationsEnabled()) {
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
            return Punto(titulo, EstadoPunto.BIEN, "Permitida mientras usas la app. Nunca «todo el tiempo».")
        }
        val explicacion = if (concedido(a, Manifest.permission.ACCESS_COARSE_LOCATION)) {
            "Diste solo la ubicación aproximada: con ella no se puede comprobar tu llegada. " +
                "Cambia a «Ubicación precisa»."
        } else {
            "Elige «Mientras se usa la app» y deja activada «Ubicación precisa». " +
                "No elijas «Todo el tiempo»: no hace falta."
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
        val energia = a.getSystemService(PowerManager::class.java)
        if (energia != null && energia.isIgnoringBatteryOptimizations(a.packageName)) {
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val gestor = a.getSystemService(AlarmManager::class.java)
            if (gestor == null || !gestor.canScheduleExactAlarms()) {
                return Punto(
                    titulo, EstadoPunto.FALTA,
                    "Sin este permiso, las alertas de tus reportes pueden sonar con minutos de " +
                        "retraso. Activa «Permitir alarmas y recordatorios».",
                    "Permitir alarmas",
                    Accion.AbrirAjustes(
                        listOf(
                            Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + a.packageName)),
                            detallesDeLaApp(a),
                        ),
                    ),
                )
            }
        }
        return Punto(titulo, EstadoPunto.BIEN, "Permitidas: las alertas sonarán a su hora.")
    }

    /** Que las alarmas de las rondas y de la asistencia suenen de verdad (F2.3, D199). */
    private fun sonidoDeLasAlarmas(a: Activity): Punto {
        val titulo = "Sonido de las alarmas"
        Alarmas.crearCanal(a)
        val canal = a.getSystemService(NotificationManager::class.java)?.getNotificationChannel(Alarmas.CANAL)
        if (canal == null || canal.importance < NotificationManager.IMPORTANCE_DEFAULT || canal.sound == null) {
            val ajuste = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, a.packageName)
                .putExtra(Settings.EXTRA_CHANNEL_ID, Alarmas.CANAL)
            return Punto(
                titulo, EstadoPunto.FALTA,
                "Las alarmas de tus reportes y de tu asistencia están silenciadas. Activa el sonido de " +
                    "«Reportes y asistencia».",
                "Abrir ajustes",
                Accion.AbrirAjustes(listOf(ajuste, detallesDeLaApp(a))),
            )
        }
        val audio = a.getSystemService(AudioManager::class.java)
        if (audio != null && audio.getStreamVolume(AudioManager.STREAM_ALARM) == 0) {
            return Punto(
                titulo, EstadoPunto.FALTA,
                "El volumen de alarma de tu celular está en cero: súbelo, o no escucharás tus reportes.",
                "Abrir sonido",
                Accion.AbrirAjustes(listOf(Intent(Settings.ACTION_SOUND_SETTINGS))),
            )
        }
        // Que el celular la deje sonar no se puede comprobar desde la app: el agente la oye (hallazgo 114).
        return Punto(
            titulo, EstadoPunto.BIEN,
            "Suenan fuerte, como despertador, aunque el celular esté en silencio o en vibrador. " +
                "Pruébala: debe oírse fuerte y vibrar.",
            "Probar la alarma (5 segundos)",
            Accion.ProbarAlarma,
        )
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
