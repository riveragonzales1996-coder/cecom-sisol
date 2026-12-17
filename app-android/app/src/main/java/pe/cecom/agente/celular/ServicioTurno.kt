package pe.cecom.agente.celular

import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.location.LocationCompat
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.location.LocationRequestCompat
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import pe.cecom.agente.BuildConfig
import pe.cecom.agente.datos.Almacen
import pe.cecom.agente.datos.Api
import pe.cecom.agente.datos.ColaUbicaciones
import pe.cecom.agente.datos.Modelos
import pe.cecom.agente.datos.RespuestaEnvio
import pe.cecom.agente.datos.ResultadoLlegada
import pe.cecom.agente.logica.Cola
import pe.cecom.agente.logica.Pendiente
import pe.cecom.agente.logica.Servidor
import pe.cecom.agente.logica.Textos

/**
 * Envío de la ubicación durante el turno (F2.2). Corre en primer plano, con su notificación fija,
 * y Android solo deja empezarlo con la app a la vista: así basta el permiso «mientras se usa la
 * app» (nunca «todo el tiempo», docs/DISENO_F2.md §9).
 *
 * Cada vuelta guarda la mejor ubicación reciente, envía lo guardado (también lo que se tomó sin
 * señal) junto con el estado del celular, y hace lo que diga el servidor: seguir, esperar o
 * terminar (regla 8: solo durante el turno). La app nunca decide si el agente llegó: lo decide el
 * servidor con su hora (D168).
 */
class ServicioTurno : Service() {

    /** Cómo va el envío (lo muestra la pantalla de inicio). */
    data class EstadoEnvio(
        val activo: Boolean,
        val modo: Textos.Envio,
        val guardadas: Int,
        val intervaloSeg: Int,
        val ultimoEnvioMs: Long?,
        val llegada: ResultadoLlegada?,
    )

    companion object {
        private const val RUTA_LECTURAS = "/api/app/v1/lecturas"

        /** Sin precisión informada, la lectura queda como de baja confianza en el servidor. */
        private const val SIN_PRECISION = 9999.0
        private const val ESPERA_SIN_SEGUIR_MS = 180_000L
        private const val ESPERA_TRAS_ERROR_MS = 60_000L
        private const val MARGEN_FIN_MS = 15L * 60 * 1000
        private const val MAXIMO_TRAS_FIN_MS = 60L * 60 * 1000
        private const val BLOQUEO_MS = 10L * 60 * 1000
        private val PROVEEDOR = Regex("^[a-z_]{1,20}$")

        private val estadoInterno = MutableStateFlow(
            EstadoEnvio(false, Textos.Envio.DETENIDO, 0, Cola.INTERVALO_POR_DEFECTO_SEG, null, null),
        )
        val estado: StateFlow<EstadoEnvio> = estadoInterno.asStateFlow()

        /** Si el envío está funcionando en este momento (en este mismo proceso). */
        @Volatile
        var activo: Boolean = false
            private set

        @Volatile
        private var instancia: ServicioTurno? = null

        /**
         * Si se puede guardar la ubicación. Lo abre [iniciar] (aviso aceptado y turno en curso) y lo
         * cierran [detener] y [detenerYBorrar]: con esto cerrado ninguna ubicación se guarda, ni
         * siquiera la de una vuelta que ya estaba en camino (regla 8).
         */
        @Volatile
        private var permitido = false

        /** Empieza el envío. Solo con la app a la vista: Android lo exige para usar la ubicación. */
        fun iniciar(c: Context): Boolean {
            permitido = true
            return try {
                ContextCompat.startForegroundService(c, Intent(c, ServicioTurno::class.java))
                true
            } catch (e: IllegalStateException) {
                false
            } catch (e: SecurityException) {
                false
            }
        }

        /** Detiene el envío y conserva lo guardado (por ejemplo, falta responder un aviso nuevo). */
        fun detener(c: Context) {
            permitido = false
            c.stopService(Intent(c, ServicioTurno::class.java))
        }

        /**
         * Detiene el envío y borra lo que quedaba por enviar: el agente no aceptó el aviso, quitó su
         * cuenta o el celular dejó de estar registrado (regla 8). Tampoco quedan avisos del turno.
         */
        fun detenerYBorrar(c: Context) {
            val cola = ColaUbicaciones.de(c)
            synchronized(cola) {
                permitido = false
                cola.vaciar()
            }
            Almacen(c).finTurnoMs = 0L
            Vigia.cancelar(c)
            Vigia.cancelarRecordatorio(c)
            Avisos.quitarContinuar(c)
            c.stopService(Intent(c, ServicioTurno::class.java))
        }

        /**
         * Toma una ubicación de este momento y la envía (antes de «Reportar mi llegada»). false si el
         * envío no está funcionando o si no hubo ubicación a tiempo.
         */
        suspend fun enviarAhora(esperaMs: Long): Boolean = instancia?.ahora(esperaMs) ?: false

        /**
         * D244: cuánto va a esperar «Enviar mi reporte» una ubicación nueva: nada si la del GPS ya
         * es de este momento.
         */
        fun esperaDelReporte(esperaMs: Long): Long =
            instancia?.let { Cola.esperaAntesDelReporte(it.edadGpsMs(), esperaMs) } ?: 0L

        /** La app volvió a la vista o sonó el vigía: una vuelta ahora (por ejemplo, para salir de la espera). */
        fun despertar() {
            instancia?.pedirVuelta()
        }

        /** El agente ya vio el aviso de su llegada validada. */
        fun olvidarLlegada() {
            estadoInterno.update { it.copy(llegada = null) }
        }
    }

    private val alcance = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val turnoUnico = Mutex()
    private lateinit var almacen: Almacen
    private lateinit var cola: ColaUbicaciones
    private var gestor: LocationManager? = null
    private var bloqueo: PowerManager.WakeLock? = null
    private var empezado = false

    /** Se marca al cerrar el servicio (en el hilo de la pantalla): desde ahí nada vuelve a escuchar ni a avisar. */
    @Volatile private var terminado = false

    @Volatile private var ultimaGps: Location? = null

    @Volatile private var ultimaRed: Location? = null

    @Volatile private var ultimaGuardadaReloj: Long? = null

    @Volatile private var ultimoEnvioReloj: Long? = null

    @Volatile private var intervaloSeg: Int = Cola.INTERVALO_POR_DEFECTO_SEG

    @Volatile private var seguir = true

    @Volatile private var escuchando = false

    @Volatile private var intervaloEscuchado = 0

    /** Desde cuándo se escucha al GPS (reloj interno): al empezar, todavía no hay ubicación. */
    @Volatile private var escuchandoDesde: Long? = null

    private val oyenteGps = LocationListenerCompat { recibir(it) }
    private val oyenteRed = LocationListenerCompat { recibir(it) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        almacen = Almacen(this)
        cola = ColaUbicaciones.de(this)
        gestor = getSystemService(LocationManager::class.java)
        Avisos.crearCanales(this)
        intervaloSeg = Cola.intervaloSeg(almacen.intervaloSeg.takeIf { it > 0 })
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Android exige mostrar la notificación de inmediato, aunque después el envío no empiece.
        val enPrimerPlano = try {
            ServiceCompat.startForeground(
                this,
                Avisos.ID_TURNO,
                Avisos.turno(this, Textos.envio(Textos.Envio.ENVIANDO, cola.cuantas(), intervaloSeg)),
                tipoUbicacion(),
            )
            true
        } catch (e: SecurityException) {
            false
        } catch (e: IllegalStateException) {
            false
        }
        if (!enPrimerPlano || !permitido || !Celular.tienePrecisa(this)) {
            // Si el turno sigue, el vigía le avisará al agente que abra la app.
            if (permitido) Vigia.programar(this)
            stopSelf()
            return START_NOT_STICKY
        }
        if (!empezado) {
            empezado = true
            activo = true
            instancia = this
            estadoInterno.update {
                it.copy(activo = true, modo = Textos.Envio.ENVIANDO, guardadas = cola.cuantas(), intervaloSeg = intervaloSeg)
            }
            Avisos.quitarContinuar(this)
            bloqueo = getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "cecom:turno")
                ?.apply { setReferenceCounted(false) }
            alcance.launch { bucle() }
        } else {
            pedirVuelta()
        }
        // Si Android cierra la app, no se reinicia sola: sin estar a la vista no podría usar la
        // ubicación. El vigía avisa al agente para que la abra (Vigia.kt).
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        terminado = true
        dejarDeEscuchar()
        bloqueo?.let { if (it.isHeld) it.release() }
        activo = false
        if (instancia === this) instancia = null
        estadoInterno.update { it.copy(activo = false, modo = Textos.Envio.DETENIDO) }
        alcance.cancel()
        super.onDestroy()
    }

    // ServiceCompat no usa el tipo antes de Android 10: la constante sirve en todas las versiones.
    @SuppressLint("InlinedApi")
    private fun tipoUbicacion(): Int = ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION

    // ------------------------------------------------------------------ vueltas

    private suspend fun bucle() {
        while (currentCoroutineContext().isActive) {
            // D228: que lo que se envía sea de este momento. Si la última ubicación del GPS ya es
            // vieja (por ejemplo, bajo techo), se pide una nueva; si no llega a tiempo, sirve la de
            // la red, como antes.
            if (seguir && !terminado && Cola.necesitaFresca(edadGpsMs())) {
                withTimeoutOrNull(Cola.ESPERA_FRESCA_MS) { ubicacionActual() }
            }
            val espera = vueltaSegura(forzado = false)
            if (espera == null) {
                terminar()
                return
            }
            delay(espera)
        }
    }

    /** Una vuelta fuera de turno (llegó una ubicación del GPS, la app volvió a la vista o sonó el vigía). */
    private fun pedirVuelta() {
        if (terminado) return
        bloqueo?.acquire(BLOQUEO_MS) // que el celular no se duerma antes de terminar la vuelta
        alcance.launch { if (vueltaSegura(forzado = false) == null) terminar() }
    }

    private suspend fun ahora(esperaMs: Long): Boolean {
        if (terminado) return false
        // D244: con espera 0 no se pide una ubicación nueva (la del GPS ya es de este momento).
        // D248: pero esa ubicación del GPS se guarda y se envía sí o sí, para que el servidor
        // decida con la de este momento y no con la última enviada (que puede tener 2 minutos).
        val fresca = if (esperaMs > 0) {
            withTimeoutOrNull(esperaMs) { ubicacionActual() }
        } else {
            ultimaGps?.takeUnless { Cola.necesitaFresca(edadGpsMs()) }
        }
        val espera = withContext(Dispatchers.IO) { vueltaSegura(forzado = true, nueva = fresca) }
        if (espera == null) terminar()
        return fresca != null
    }

    /** Una vuelta, sin que un error inesperado (por ejemplo, memoria del celular llena) detenga el turno. */
    private suspend fun vueltaSegura(forzado: Boolean, nueva: Location? = null): Long? = try {
        turnoUnico.withLock { vuelta(forzado, nueva) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        ESPERA_TRAS_ERROR_MS
    }

    private suspend fun terminar() {
        withContext(Dispatchers.Main) {
            Alarmas.quitarAvisoFueraDePuesto(this@ServicioTurno)
            if (!terminado) {
                ServiceCompat.stopForeground(this@ServicioTurno, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    /**
     * Una vuelta: guarda la mejor ubicación reciente, envía lo guardado y decide qué sigue.
     *
     * @param nueva una ubicación de este momento que hay que guardar sí o sí («Reportar mi llegada»)
     * @return cuánto esperar hasta la siguiente vuelta, o null para terminar el envío
     */
    private suspend fun vuelta(forzado: Boolean, nueva: Location?): Long? {
        if (terminado) return null
        bloqueo?.acquire(BLOQUEO_MS)
        val base = Servidor.vigente(BuildConfig.SERVIDOR, almacen.servidor, BuildConfig.SERVIDOR_EDITABLE) ?: return null
        val secreto = almacen.secreto() ?: return null
        if (nueva != null) guardar(nueva, forzar = true)
        mejorUbicacion()?.let { guardar(it, forzar = false) }

        val relojAhora = SystemClock.elapsedRealtime()
        val arranque = Celular.arranque(this)
        cola.quitar(Cola.vencidas(cola.todas(), relojAhora, arranque, System.currentTimeMillis()).map { it.uuid })

        val ultimo = ultimoEnvioReloj
        val toca = forzado || ultimo == null || cola.cuantas() > 0 ||
            relojAhora - ultimo >= intervaloSeg * 800L
        var sinSenal = false
        if (toca) {
            when (val salida = enviar(base, secreto)) {
                Salida.Terminar -> return null
                Salida.SinRegistro -> {
                    perderRegistro()
                    return null
                }
                Salida.SinSenal -> sinSenal = true
                is Salida.Bien -> {
                    val r = salida.respuesta.recibido
                    intervaloSeg = Cola.intervaloSeg(r.intervaloSeg)
                    almacen.intervaloSeg = intervaloSeg
                    almacen.finTurnoMs = r.finTurno?.toEpochMilli() ?: 0L
                    // Las rondas que le tocan (F2.3): para que la alarma suene a tiempo.
                    Alarmas.guardarRondas(this, salida.respuesta.reportes, r.finTurno)
                    // D229: la alerta de salida es solo para el centro de control.
                    Alarmas.quitarAvisoFueraDePuesto(this)
                    // Los reportes hechos sin señal, después de las ubicaciones (D198).
                    if (!EnvioDeReportes.enviarPendientes(this, base, secreto)) {
                        perderRegistro()
                        return null
                    }
                    // La emergencia y las ocurrencias que esperaban señal (F2.4).
                    if (EnviosGuardados.hay(this) && !EnviosGuardados.enviar(this, base, secreto)) {
                        perderRegistro()
                        return null
                    }
                    // Sin turno ahora (regla 8): se termina, apenas no quede nada por enviar.
                    if (!r.seguir && r.finTurno == null && cola.cuantas() == 0) return null
                    seguir = r.seguir
                }
            }
        }

        // Pasado el fin del turno (hora del servidor si se conoce), se termina.
        val fin = almacen.finTurnoMs
        val ahoraServidor = almacen.horaServidorMs(SystemClock.elapsedRealtime(), arranque)
            ?: System.currentTimeMillis()
        if (fin > 0 && ahoraServidor > fin + MAXIMO_TRAS_FIN_MS) return null
        if (fin > 0 && ahoraServidor > fin + MARGEN_FIN_MS && cola.cuantas() == 0) return null

        val sigueSeguir = seguir
        // Recién encendido, el GPS tarda en dar la primera ubicación: no es «sin GPS» todavía.
        val recienEmpezado = escuchandoDesde?.let { SystemClock.elapsedRealtime() - it < intervaloSeg * 1000L } ?: true
        val modo = when {
            sinSenal -> Textos.Envio.SIN_SENAL
            !sigueSeguir -> Textos.Envio.ESPERA
            mejorUbicacion() == null && !recienEmpezado -> Textos.Envio.SIN_GPS
            else -> Textos.Envio.ENVIANDO
        }
        val guardadas = cola.cuantas()
        // En el hilo de la pantalla, igual que el cierre del servicio: así nada se cruza con él.
        val sigue = withContext(Dispatchers.Main) {
            if (terminado) return@withContext false
            if (sigueSeguir) escuchar() else dejarDeEscuchar()
            estadoInterno.update { it.copy(activo = true, modo = modo, guardadas = guardadas, intervaloSeg = intervaloSeg) }
            Avisos.actualizarTurno(this@ServicioTurno, Textos.envio(modo, guardadas, intervaloSeg))
            Vigia.programar(this@ServicioTurno)
            true
        }
        if (!sigue) return null
        if (sigueSeguir) return intervaloSeg * 1000L
        // En espera no hace falta tener el celular despierto: el vigía despierta la siguiente vuelta.
        bloqueo?.let { if (it.isHeld) it.release() }
        return ESPERA_SIN_SEGUIR_MS
    }

    private sealed interface Salida {
        data class Bien(val respuesta: RespuestaEnvio) : Salida

        data object SinSenal : Salida

        /** Falta que el agente responda un aviso nuevo: se termina y se conserva lo guardado. */
        data object Terminar : Salida

        /** El servidor ya no reconoce este celular (bloqueado o con otro celular activo). */
        data object SinRegistro : Salida
    }

    /**
     * Como en la pantalla (EstadoApp): si el servidor ya no reconoce este celular, se borran en el
     * acto el secreto y lo que quedaba por enviar (por ejemplo, un celular robado que la base bloqueó).
     */
    private fun perderRegistro() {
        FotosDeOcurrencia.borrarTodo(this)
        detenerYBorrar(this)
        Alarmas.cancelarTodo(this)
        TrabajoRefresco.cancelar(this)
        almacen.borrarSesion()
        Avisos.registroPerdido(this)
    }

    /** Envía lo guardado, por lotes, con el estado del celular. Sin nada guardado, solo el estado. */
    private fun enviar(base: String, secreto: String): Salida {
        val api = Api(base, secreto)
        var ultima: RespuestaEnvio? = null
        repeat(10) {
            val relojAhora = SystemClock.elapsedRealtime()
            val arranque = Celular.arranque(this)
            val lote = Cola.lote(cola.todas())
            val cuerpo = Modelos.cuerpoLecturas(lote, { Cola.edadMs(it, relojAhora, arranque) }, Celular.estado(this))
            when (val r = api.post(RUTA_LECTURAS, cuerpo)) {
                is Api.Respuesta.Bien -> {
                    val datos = Modelos.respuestaEnvio(r.cuerpo) ?: return Salida.SinSenal
                    cola.quitar(lote.map { it.uuid })
                    ultimoEnvioReloj = SystemClock.elapsedRealtime()
                    estadoInterno.update { it.copy(ultimoEnvioMs = System.currentTimeMillis()) }
                    datos.llegada?.takeIf { it.codigo == "DENTRO" && !terminado }?.let { llegada ->
                        Avisos.llegada(this, llegada.mensaje)
                        estadoInterno.update { it.copy(llegada = llegada) }
                    }
                    ultima = datos
                    if (lote.size < Cola.MAXIMO_POR_ENVIO) return Salida.Bien(datos)
                }
                is Api.Respuesta.Rechazo -> when {
                    r.estado == 401 -> return Salida.SinRegistro
                    r.codigo == "AVISO_PENDIENTE" -> return Salida.Terminar
                    // El servidor no acepta ese lote: reenviarlo no lo arreglaría.
                    r.estado == 400 && lote.isNotEmpty() -> {
                        cola.quitar(lote.map { it.uuid })
                        return ultima?.let { Salida.Bien(it) } ?: Salida.SinSenal
                    }
                    else -> return Salida.SinSenal
                }
                is Api.Respuesta.SinConexion -> return Salida.SinSenal
            }
        }
        return ultima?.let { Salida.Bien(it) } ?: Salida.SinSenal
    }

    // ------------------------------------------------------------------ ubicaciones

    private fun recibir(ubicacion: Location) {
        if (ubicacion.provider == LocationManager.GPS_PROVIDER) {
            ultimaGps = ubicacion
            // Cada ubicación del GPS se envía apenas llega. La de la red solo sirve si el GPS no
            // responde: la toma la vuelta siguiente.
            val reloj = ubicacion.elapsedRealtimeNanos / 1_000_000
            if (Cola.conviene(ultimaGuardadaReloj, reloj, intervaloSeg)) pedirVuelta()
        } else {
            ultimaRed = ubicacion
        }
    }

    /** Hace cuánto tomó el GPS su última ubicación (reloj interno); null si todavía no dio ninguna. */
    private fun edadGpsMs(): Long? =
        ultimaGps?.let { (SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos) / 1_000_000 }

    /** La del GPS si es reciente; si no, la de la red. null si ninguna es de este intervalo. */
    private fun mejorUbicacion(): Location? {
        val limite = SystemClock.elapsedRealtimeNanos() - intervaloSeg * 1_000_000_000L
        val gps = ultimaGps?.takeIf { it.elapsedRealtimeNanos >= limite }
        val red = ultimaRed?.takeIf { it.elapsedRealtimeNanos >= limite }
        return gps ?: red
    }

    private fun guardar(ubicacion: Location, forzar: Boolean) {
        val reloj = ubicacion.elapsedRealtimeNanos / 1_000_000
        if (reloj == ultimaGuardadaReloj) return
        if (!forzar && !Cola.conviene(ultimaGuardadaReloj, reloj, intervaloSeg)) return
        val precision = if (ubicacion.hasAccuracy()) ubicacion.accuracy.toDouble() else SIN_PRECISION
        // Una ubicación con números imposibles no se guarda (el servidor tampoco la aceptaría).
        if (!Cola.valida(ubicacion.latitude, ubicacion.longitude, precision)) return
        val bateria = Celular.bateria(this)
        val arranque = Celular.arranque(this)
        synchronized(cola) {
            if (!permitido || terminado) return
            cola.agregar(
                Pendiente(
                    uuid = UUID.randomUUID().toString(),
                    latitud = ubicacion.latitude,
                    longitud = ubicacion.longitude,
                    precision = precision,
                    bateria = bateria,
                    horaCelularMs = if (ubicacion.time > 0) ubicacion.time else System.currentTimeMillis(),
                    relojInternoMs = reloj,
                    arranque = arranque,
                    // El número se da solo a lo que se guarda: un salto le dice al servidor que algo se perdió.
                    secuencia = almacen.siguienteSecuencia(),
                    simulada = LocationCompat.isMock(ubicacion),
                    proveedor = ubicacion.provider?.lowercase()?.takeIf { PROVEEDOR.matches(it) },
                ),
            )
        }
        ultimaGuardadaReloj = reloj
    }

    // Siempre en el hilo de la pantalla. El permiso se comprueba justo antes (Celular.tienePrecisa);
    // si lo quitan en ese instante, se atrapa el error.
    @SuppressLint("MissingPermission")
    private fun escuchar() {
        val g = gestor ?: return
        if (escuchando && intervaloEscuchado == intervaloSeg) return
        if (escuchando) dejarDeEscuchar()
        if (!Celular.tienePrecisa(this)) return
        val pedido = LocationRequestCompat.Builder(intervaloSeg * 1000L)
            .setQuality(LocationRequestCompat.QUALITY_HIGH_ACCURACY)
            .setMinUpdateIntervalMillis(intervaloSeg * 500L)
            .build()
        val ejecutor = ContextCompat.getMainExecutor(this)
        try {
            val proveedores = g.allProviders
            if (LocationManager.GPS_PROVIDER in proveedores) {
                LocationManagerCompat.requestLocationUpdates(g, LocationManager.GPS_PROVIDER, pedido, ejecutor, oyenteGps)
            }
            if (LocationManager.NETWORK_PROVIDER in proveedores) {
                LocationManagerCompat.requestLocationUpdates(g, LocationManager.NETWORK_PROVIDER, pedido, ejecutor, oyenteRed)
            }
            if (!escuchando) escuchandoDesde = SystemClock.elapsedRealtime()
            escuchando = true
            intervaloEscuchado = intervaloSeg
        } catch (e: SecurityException) {
            escuchando = false
        } catch (e: IllegalArgumentException) {
            escuchando = false
        }
    }

    private fun dejarDeEscuchar() {
        val g = gestor ?: return
        try {
            LocationManagerCompat.removeUpdates(g, oyenteGps)
            LocationManagerCompat.removeUpdates(g, oyenteRed)
        } catch (e: SecurityException) {
            // Sin el permiso ya no hay nada que escuchar.
        }
        escuchando = false
        escuchandoDesde = null
    }

    /** Una ubicación de este momento (del GPS, o de la red si el GPS no está encendido). */
    @SuppressLint("MissingPermission")
    private suspend fun ubicacionActual(): Location? {
        val g = gestor ?: return null
        if (!Celular.tienePrecisa(this)) return null
        val proveedor = when {
            g.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
            g.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
            else -> return null
        }
        return suspendCancellableCoroutine { continuacion ->
            val cancelar = CancellationSignal()
            continuacion.invokeOnCancellation { cancelar.cancel() }
            try {
                LocationManagerCompat.getCurrentLocation(g, proveedor, cancelar, ContextCompat.getMainExecutor(this)) { ubicacion ->
                    if (continuacion.isActive) {
                        if (ubicacion != null) recibirSinVuelta(ubicacion)
                        continuacion.resume(ubicacion)
                    }
                }
            } catch (e: SecurityException) {
                if (continuacion.isActive) continuacion.resume(null)
            }
        }
    }

    private fun recibirSinVuelta(ubicacion: Location) {
        if (ubicacion.provider == LocationManager.GPS_PROVIDER) ultimaGps = ubicacion else ultimaRed = ubicacion
    }
}
