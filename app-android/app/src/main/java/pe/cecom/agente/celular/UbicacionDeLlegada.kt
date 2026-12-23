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

/** Cuándo se tomó una ubicación, con el reloj interno del celular (milisegundos). */
private fun Location.relojMs(): Long = elapsedRealtimeNanos / 1_000_000

/**
 * La ubicación para marcar la llegada antes de que empiece el envío del turno (D265): una sola, con
 * la app a la vista y solo porque el agente tocó «Reportar mi llegada». Nunca es un rastreo
 * (regla 8): no queda guardada en el celular ni pasa por la cola del turno.
 *
 * La forma de pedirla ([pedirLasDos]: al GPS y a la red a la vez) es la misma que usa el envío del
 * turno cuando necesita una ubicación de este momento (hallazgo 213).
 */
object UbicacionDeLlegada {

    private val PROVEEDOR = Regex("^[a-z_]{1,20}$")

    /** Lo que se envía cuando el celular no informa la precisión (el servidor la trata con cuidado). */
    private const val SIN_PRECISION = 9999.0

    /** Cuánto se espera una ubicación nueva cuando el celular entregó una que ya tenía. */
    private const val ESPERA_NUEVA_MS = 8_000L

    /**
     * Lo que entregó cada uno (GPS y red) al pedirles la ubicación de este momento, tal como llegó
     * (regla 2). Cuál vale lo deciden las reglas de [Cola], que se prueban en la PC.
     *
     * @param alTocarMs el reloj interno al pedirlas
     */
    class Tomas(private val alTocarMs: Long, private val gps: Location?, private val red: Location?) {

        private fun elegida(fuente: Cola.Fuente?): Location? = when (fuente) {
            Cola.Fuente.GPS -> gps
            Cola.Fuente.RED -> red
            null -> null
        }

        /** La tomada después de pedirla: la del GPS o, si no dio una nueva, la de la red. */
        fun nueva(): Location? = elegida(Cola.nuevaAlTocar(alTocarMs, gps?.relojMs(), red?.relojMs()))

        /** Para la llegada antes de hora: la nueva; si no hay, la que el celular haya entregado. */
        fun paraLaLlegada(): Location? = elegida(Cola.paraLaLlegada(alTocarMs, gps?.relojMs(), red?.relojMs()))
    }

    /**
     * La ubicación que se envía para la llegada antes de hora.
     *
     * @param esNueva si se tomó después de tocar el botón (hallazgo 289); con false es una que el
     *     celular ya tenía. Se envía igual y decide el servidor: solo cambia lo que se le dice al agente
     */
    class Toma(val ubicacion: Pendiente, val esNueva: Boolean)

    /**
     * La del GPS. Si no responde en [esperaMs] (por ejemplo, bajo techo), la de la red, que se pidió
     * al mismo tiempo: igual que en el turno. null si el celular no dio ninguna.
     */
    suspend fun tomar(c: Context, esperaMs: Long): Toma? {
        val gestor = c.getSystemService(LocationManager::class.java) ?: return null
        return deLasTomas(c, pedirLasDos(c, gestor, esperaMs))
    }

    /** Lo que se envía de lo que entregó el celular, y si es de después de tocar (hallazgo 289). */
    internal fun deLasTomas(c: Context, tomas: Tomas): Toma? =
        tomas.paraLaLlegada()?.let { convertir(c, it) }?.let { Toma(it, esNueva = tomas.nueva() != null) }

    /**
     * Hallazgo 213: la ubicación de este momento, pedida al GPS y a la red A LA VEZ. La usan la
     * llegada antes de hora y el envío del turno («Reportar mi llegada», «Enviar mi reporte» y la
     * que se pide antes de cada vuelta). Antes, en el turno solo se le preguntaba al GPS: bajo techo
     * no respondía y el servidor decidía con una ubicación vieja.
     *
     * Android puede entregar una ubicación que ya tenía, de hasta 30 segundos antes: a quien se
     * acercó a la sede y volvió a tocar le saldría otra vez «fuera» (hallazgo 200). Si la de uno es
     * de antes de pedirla, se espera un poco la siguiente de ese mismo.
     *
     * Cuando termina no queda nada escuchando (regla 8): fue una sola toma, no un rastreo.
     *
     * @param esperaMs cuánto se espera a cada uno, como máximo
     * @param alLlegar recibe cada ubicación apenas llega, en el hilo de la pantalla: así quien llama
     *     ya la tiene aunque corte la espera antes de que esto termine
     */
    suspend fun pedirLasDos(
        c: Context,
        gestor: LocationManager,
        esperaMs: Long,
        alLlegar: (Location) -> Unit = {},
    ): Tomas = coroutineScope {
        val alTocar = SystemClock.elapsedRealtimeNanos() / 1_000_000
        val red = async { deUno(c, gestor, LocationManager.NETWORK_PROVIDER, alTocar, esperaMs, alLlegar) }
        val gps = deUno(c, gestor, LocationManager.GPS_PROVIDER, alTocar, esperaMs, alLlegar)
        if (Cola.esDeDespuesDeTocar(gps?.relojMs(), alTocar)) {
            // Con una del GPS de este momento ya no hace falta esperar a la red.
            red.cancel()
            Tomas(alTocar, gps, null)
        } else {
            Tomas(alTocar, gps, red.await())
        }
    }

    /**
     * La ubicación de ese proveedor (GPS o red). Si es de antes de pedirla, se espera un poco la
     * siguiente; si no llega (por ejemplo, bajo techo), se devuelve esa, y las reglas deciden si vale.
     */
    private suspend fun deUno(
        c: Context,
        gestor: LocationManager,
        proveedor: String,
        alTocarMs: Long,
        esperaMs: Long,
        alLlegar: (Location) -> Unit,
    ): Location? {
        val desde = SystemClock.elapsedRealtime()
        val primera = pedir(c, gestor, proveedor, esperaMs, alLlegar) ?: return null
        if (Cola.esDeDespuesDeTocar(primera.relojMs(), alTocarMs)) return primera
        // Sin pasarse del tiempo que tiene este proveedor.
        val queda = minOf(ESPERA_NUEVA_MS, esperaMs - (SystemClock.elapsedRealtime() - desde))
        if (queda <= 0) return primera
        return siguiente(c, gestor, proveedor, alTocarMs, queda, alLlegar) ?: primera
    }

    /** La primera ubicación de ese proveedor tomada después de pedirla; null si no llega en ese rato. */
    @SuppressLint("MissingPermission")
    private suspend fun siguiente(
        c: Context,
        gestor: LocationManager,
        proveedor: String,
        alTocarMs: Long,
        esperaMs: Long,
        alLlegar: (Location) -> Unit,
    ): Location? {
        val pedido = LocationRequestCompat.Builder(1_000L)
            .setQuality(LocationRequestCompat.QUALITY_HIGH_ACCURACY)
            .build()
        val nueva = CompletableDeferred<Location>()
        val oyente = LocationListenerCompat {
            if (it.relojMs() >= alTocarMs && !nueva.isCompleted) {
                alLlegar(it)
                nueva.complete(it)
            }
        }
        return try {
            LocationManagerCompat.requestLocationUpdates(
                gestor,
                proveedor,
                pedido,
                ContextCompat.getMainExecutor(c),
                oyente,
            )
            withTimeoutOrNull(esperaMs) { nueva.await() }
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
    private suspend fun pedir(
        c: Context,
        gestor: LocationManager,
        proveedor: String,
        esperaMs: Long,
        alLlegar: (Location) -> Unit,
    ): Location? {
        if (!Celular.tienePrecisa(c) || !gestor.isProviderEnabled(proveedor)) return null
        return withTimeoutOrNull(esperaMs) {
            suspendCancellableCoroutine<Location?> { continuacion ->
                val cancelar = CancellationSignal()
                continuacion.invokeOnCancellation { cancelar.cancel() }
                try {
                    LocationManagerCompat.getCurrentLocation(gestor, proveedor, cancelar, ContextCompat.getMainExecutor(c)) { ubicacion ->
                        if (continuacion.isActive) {
                            // Se anota antes de seguir: es el hilo de la pantalla y quien llama puede cortar la espera.
                            if (ubicacion != null) alLlegar(ubicacion)
                            continuacion.resume(ubicacion)
                        }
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
