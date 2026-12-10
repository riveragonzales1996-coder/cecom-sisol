package pe.cecom.agente.celular

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.BatteryManager
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import pe.cecom.agente.BuildConfig
import pe.cecom.agente.datos.EstadoDelCelular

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

    /** Porcentaje de batería; null si el celular no lo informa. */
    fun bateria(c: Context): Int? {
        val gestor = c.getSystemService(BatteryManager::class.java) ?: return null
        val nivel = gestor.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return nivel.takeIf { it in 0..100 }
    }

    fun estado(c: Context): EstadoDelCelular = EstadoDelCelular(
        gpsActivo = gpsActivo(c),
        permiso = permiso(c),
        ahorroBateria = ahorroBateria(c),
        version = BuildConfig.VERSION_NAME,
    )
}
