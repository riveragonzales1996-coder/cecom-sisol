package pe.cecom.agente.celular

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationCompat
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.location.LocationRequestCompat
import java.util.UUID
import kotlin.coroutines.resume
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import pe.cecom.agente.datos.Almacen
import pe.cecom.agente.logica.Cola
import pe.cecom.agente.logica.Pendiente

/**
 * La ubicación para marcar la llegada antes de que empiece el envío del turno (D265): una sola, con
 * la app a la vista y solo porque el agente tocó «Reportar mi llegada». Nunca es un rastreo
 * (regla 8): no queda guardada en el celular ni pasa por la cola del turno.
 */
object UbicacionDeLlegada {

    private val PROVEEDOR = Regex("^[a-z_]{1,20}$")

    /** Lo que se envía cuando el celular no informa la precisión (el servidor la trata con cuidado). */
    private const val SIN_PRECISION = 9999.0

    /** Hasta estos segundos antes de tocar el botón, la ubicación todavía es «la de este momento». */
    private const val ANTES_DE_TOCAR_NS = 3_000_000_000L

    /** Cuánto se espera una ubicación nueva cuando el celular entregó una que ya tenía. */
    private const val ESPERA_NUEVA_MS = 8_000L

    /**
     * La del GPS. Si no responde en [esperaMs] (por ejemplo, bajo techo), la de la red, que se pidió
     * al mismo tiempo: igual que en el turno. null si el celular no dio ninguna.
     */
    suspend fun tomar(c: Context, esperaMs: Long): Pendiente? {
        val gestor = c.getSystemService(LocationManager::class.java) ?: return null
        val ubicacion = coroutineScope {
            val red = async { pedir(c, gestor, LocationManager.NETWORK_PROVIDER, esperaMs) }
            delGps(c, gestor, esperaMs)?.also { red.cancel() } ?: red.await()
        }
        return ubicacion?.let { convertir(c, it) }
    }

    /**
     * Android puede entregar una ubicación que ya tenía, de hasta 30 segundos antes: a quien se
     * acercó a la sede y volvió a tocar le saldría otra vez «fuera» (hallazgo 200). Si es de antes de
     * tocar, se espera un poco la siguiente del GPS; si no llega (por ejemplo, bajo techo), vale esa.
     */
    private suspend fun delGps(c: Context, gestor: LocationManager, esperaMs: Long): Location? {
        val alTocar = SystemClock.elapsedRealtimeNanos()
        val primera = pedir(c, gestor, LocationManager.GPS_PROVIDER, esperaMs) ?: return null
        if (primera.elapsedRealtimeNanos >= alTocar - ANTES_DE_TOCAR_NS) return primera
        return siguienteDelGps(c, gestor, alTocar) ?: primera
    }

    /** La primera ubicación del GPS tomada después de tocar; null si no llega en ese rato. */
    @SuppressLint("MissingPermission")
    private suspend fun siguienteDelGps(c: Context, gestor: LocationManager, alTocar: Long): Location? {
        val pedido = LocationRequestCompat.Builder(1_000L)
            .setQuality(LocationRequestCompat.QUALITY_HIGH_ACCURACY)
            .build()
        val nueva = CompletableDeferred<Location>()
        val oyente = LocationListenerCompat { if (it.elapsedRealtimeNanos >= alTocar) nueva.complete(it) }
        return try {
            LocationManagerCompat.requestLocationUpdates(
                gestor,
                LocationManager.GPS_PROVIDER,
                pedido,
                ContextCompat.getMainExecutor(c),
                oyente,
            )
            withTimeoutOrNull(ESPERA_NUEVA_MS) { nueva.await() }
        } catch (e: SecurityException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        } finally {
            // Se deja de escuchar siempre: fue una sola ubicación, no un rastreo (regla 8).
            try {
                LocationManagerCompat.removeUpdates(gestor, oyente)
            } catch (e: SecurityException) {
                // Sin el permiso ya no hay nada que escuchar.
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun pedir(c: Context, gestor: LocationManager, proveedor: String, esperaMs: Long): Location? {
        if (!Celular.tienePrecisa(c) || !gestor.isProviderEnabled(proveedor)) return null
        return withTimeoutOrNull(esperaMs) {
            suspendCancellableCoroutine<Location?> { continuacion ->
                val cancelar = CancellationSignal()
                continuacion.invokeOnCancellation { cancelar.cancel() }
                try {
                    LocationManagerCompat.getCurrentLocation(gestor, proveedor, cancelar, ContextCompat.getMainExecutor(c)) { ubicacion ->
                        if (continuacion.isActive) continuacion.resume(ubicacion)
                    }
                } catch (e: SecurityException) {
                    if (continuacion.isActive) continuacion.resume(null)
                } catch (e: IllegalArgumentException) {
                    if (continuacion.isActive) continuacion.resume(null)
                }
            }
        }
    }

    /** Tal como la tomó el celular (regla 2); una con números imposibles no se envía. */
    private fun convertir(c: Context, l: Location): Pendiente? {
        val precision = if (l.hasAccuracy()) l.accuracy.toDouble() else SIN_PRECISION
        if (!Cola.valida(l.latitude, l.longitude, precision)) return null
        return Pendiente(
            uuid = UUID.randomUUID().toString(),
            latitud = l.latitude,
            longitud = l.longitude,
            precision = precision,
            bateria = Celular.bateria(c),
            horaCelularMs = if (l.time > 0) l.time else System.currentTimeMillis(),
            relojInternoMs = l.elapsedRealtimeNanos / 1_000_000,
            arranque = Celular.arranque(c),
            secuencia = Almacen(c).siguienteSecuencia(),
            simulada = LocationCompat.isMock(l),
            proveedor = l.provider?.lowercase()?.takeIf { PROVEEDOR.matches(it) },
        )
    }
}
