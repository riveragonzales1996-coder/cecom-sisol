package pe.cecom.agente.celular

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import pe.cecom.agente.BuildConfig
import pe.cecom.agente.datos.EstadoDelCelular
import pe.cecom.agente.logica.AhorroBateria
import pe.cecom.agente.logica.Reanudacion

/** Lo que la app sabe de este celular para el turno (D189). Nada de esto es la ubicación. */
object Celular {

    /** Número de arranques del celular: cambia si se reinicia (el reloj interno vuelve a cero). */
    fun arranque(c: Context): Int? = try {
        Settings.Global.getInt(c.contentResolver, Settings.Global.BOOT_COUNT)
    } catch (e: Settings.SettingNotFoundException) {
        null
    }

    fun tienePrecisa(c: Context): Boolean =
        ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    /**
     * D269: si este celular deja usar la ubicación con la app cerrada. Desde Android 10 es el
     * permiso opcional «Permitir todo el tiempo»; en Android 8 y 9 va dentro del permiso de
     * ubicación ([Reanudacion.tieneSegundoPlano]).
     */
    fun tieneSegundoPlano(c: Context): Boolean {
        val concedido = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        return Reanudacion.tieneSegundoPlano(Build.VERSION.SDK_INT, concedido)
    }

    private fun tieneAproximada(c: Context): Boolean =
        ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    /** PRECISA, APROXIMADA o NINGUNO (lo mismo que espera el servidor). */
    fun permiso(c: Context): String = when {
        tienePrecisa(c) -> "PRECISA"
        tieneAproximada(c) -> "APROXIMADA"
        else -> "NINGUNO"
    }

    fun gpsActivo(c: Context): Boolean {
        val gestor = c.getSystemService(LocationManager::class.java) ?: return false
        return LocationManagerCompat.isLocationEnabled(gestor) &&
            gestor.isProviderEnabled(LocationManager.GPS_PROVIDER)
    }

    /** true si Android puede restringir la app para ahorrar batería (puede cortar el envío). */
    fun ahorroBateria(c: Context): Boolean {
        val energia = c.getSystemService(PowerManager::class.java) ?: return true
        return !energia.isIgnoringBatteryOptimizations(c.packageName)
    }

    /**
     * Hallazgo 219: true si el celular tiene encendido el «Ahorro de batería» (muchos lo encienden
     * solos al bajar de 20 %) en un modo que apaga o frena la ubicación con la pantalla apagada.
     * Android lo informa sin pedir ningún permiso; antes de Android 9 no se puede saber y no se
     * marca. Es solo un diagnóstico: no cambia ninguna regla ni toca ningún dato.
     */
    fun ahorroCortaUbicacion(c: Context): Boolean {
        val energia = c.getSystemService(PowerManager::class.java) ?: return false
        val modo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) energia.locationPowerSaveMode else null
        return AhorroBateria.cortaUbicacion(energia.isPowerSaveMode, modo)
    }

    /** Porcentaje de batería; null si el celular no lo informa. */
    fun bateria(c: Context): Int? {
        val gestor = c.getSystemService(BatteryManager::class.java) ?: return null
        val nivel = gestor.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return nivel.takeIf { it in 0..100 }
    }

    fun estado(c: Context): EstadoDelCelular = EstadoDelCelular(
        gpsActivo = gpsActivo(c),
        permiso = permiso(c),
        // La app puede ser restringida, o el «Ahorro de batería» del celular corta la ubicación
        // (hallazgo 219): en los dos casos el envío puede cortarse y el centro de control debe verlo.
        ahorroBateria = ahorroBateria(c) || ahorroCortaUbicacion(c),
        version = BuildConfig.VERSION_NAME,
    )
}
