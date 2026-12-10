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
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import pe.cecom.agente.datos.UbicacionEmergencia
import pe.cecom.agente.logica.Cola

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
        withTimeoutOrNull(esperaMs) { actual(c) }?.let { convertir(it) }

    @SuppressLint("MissingPermission")
    private suspend fun actual(c: Context): Location? {
        if (!permitida(c)) return null
        val g = c.getSystemService(LocationManager::class.java) ?: return null
        val proveedor = when {
            g.isProviderEnabled(LocationManager.GPS_PROVIDER) &&
                ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ->
                LocationManager.GPS_PROVIDER
            g.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
            else -> return null
        }
        return suspendCancellableCoroutine { continuacion ->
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
