package pe.cecom.agente.celular

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationCompat
import androidx.core.location.LocationManagerCompat
import java.time.Instant
import kotlin.coroutines.resume
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import pe.cecom.agente.datos.UbicacionEmergencia
import pe.cecom.agente.logica.Cola
import pe.cecom.agente.logica.EmergenciaReglas

/**
 * La ubicación de ese momento para una emergencia (D204): una sola, con la app a la vista (el
 * permiso es «mientras se usa la app»). Nunca es un rastreo y no pasa por la cola del turno: va
 * aparte, con la emergencia.
 */
object UbicacionDeEmergencia {

    private val PROVEEDOR = Regex("[a-z]{1,20}")

    /** Si la app puede pedir la ubicación (precisa o aproximada: en una emergencia sirve cualquiera). */
    fun permitida(c: Context): Boolean =
        ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** La última que el celular ya conoce, si es así de reciente: sirve para salir enseguida. */
    @SuppressLint("MissingPermission")
    fun reciente(c: Context, maxEdadMs: Long): UbicacionEmergencia? {
        if (!permitida(c)) return null
        val g = c.getSystemService(LocationManager::class.java) ?: return null
        val ahora = SystemClock.elapsedRealtimeNanos()
        val candidatas = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).mapNotNull {
            try {
                if (it in g.allProviders) g.getLastKnownLocation(it) else null
            } catch (e: SecurityException) {
                null
            } catch (e: IllegalArgumentException) {
                null
            }
        }
        return candidatas
            .filter { (ahora - it.elapsedRealtimeNanos) / 1_000_000 in 0..maxEdadMs }
            .minByOrNull { if (it.hasAccuracy()) it.accuracy else Float.MAX_VALUE }
            ?.let { convertir(it) }
    }

    /** Pide una ubicación nueva y espera hasta [esperaMs]. null si no llega a tiempo o no se puede. */
    suspend fun nueva(c: Context, esperaMs: Long): UbicacionEmergencia? =
        withTimeoutOrNull(esperaMs) { actual(c, esperaMs) }?.let { convertir(it) }

    /**
     * Hallazgo 215: se pide al GPS y a la red A LA VEZ. Antes, con el GPS encendido solo se le
     * preguntaba al GPS: bajo techo no respondía y la emergencia salía sin ubicación, aunque la red
     * la habría dado en pocos segundos. Si llega la del GPS, vale esa; si no, la de la red. Va tal
     * como la entregó el celular, con su proveedor y su margen de error (regla 2). Con el permiso
     * solo «aproximada», igual que antes: solo la red.
     */
    private suspend fun actual(c: Context, esperaMs: Long): Location? {
        if (!permitida(c)) return null
        val g = c.getSystemService(LocationManager::class.java) ?: return null
        val conGps = g.isProviderEnabled(LocationManager.GPS_PROVIDER) &&
            ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val conRed = g.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        if (!conGps && !conRed) return null
        // Cada pedido con su propio tiempo, menor que el total: el corte de [nueva] no se lleva la
        // de la red que ya había llegado mientras se esperaba al GPS.
        return coroutineScope {
            val red = if (conRed) {
                async { pedir(c, g, LocationManager.NETWORK_PROVIDER, EmergenciaReglas.esperaDeLaRedMs(esperaMs)) }
            } else {
                null
            }
            val gps = if (conGps) {
                pedir(c, g, LocationManager.GPS_PROVIDER, EmergenciaReglas.esperaDelGpsMs(esperaMs, conRed))
            } else {
                null
            }
            gps?.also { red?.cancel() } ?: red?.await()
        }
    }

    /** Una sola ubicación de ese proveedor; al terminar (o al cortarse) no queda nada escuchando (regla 8). */
    @SuppressLint("MissingPermission")
    private suspend fun pedir(c: Context, g: LocationManager, proveedor: String, esperaMs: Long): Location? =
        withTimeoutOrNull(esperaMs) {
            suspendCancellableCoroutine<Location?> { continuacion ->
                val cancelar = CancellationSignal()
                continuacion.invokeOnCancellation { cancelar.cancel() }
                try {
                    LocationManagerCompat.getCurrentLocation(g, proveedor, cancelar, ContextCompat.getMainExecutor(c)) { ubicacion ->
                        if (continuacion.isActive) continuacion.resume(ubicacion)
                    }
                } catch (e: SecurityException) {
                    if (continuacion.isActive) continuacion.resume(null)
                } catch (e: IllegalArgumentException) {
                    if (continuacion.isActive) continuacion.resume(null)
                }
            }
        }

    /** Tal como la tomó el celular (regla 2); una con números imposibles no se envía. */
    private fun convertir(l: Location): UbicacionEmergencia? {
        val precision = if (l.hasAccuracy()) l.accuracy.toDouble() else SIN_PRECISION
        if (!Cola.valida(l.latitude, l.longitude, precision)) return null
        return UbicacionEmergencia(
            latitud = l.latitude,
            longitud = l.longitude,
            precisionM = precision,
            horaToma = Instant.ofEpochMilli(if (l.time > 0) l.time else System.currentTimeMillis()),
            proveedor = l.provider?.lowercase()?.takeIf { PROVEEDOR.matches(it) },
            simulada = LocationCompat.isMock(l),
        )
    }

    /** Lo que se envía cuando el celular no informa la precisión (el servidor la trata con cuidado). */
    private const val SIN_PRECISION = 9999.0
}
