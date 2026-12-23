package pe.cecom.agente.celular

import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationManager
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import pe.cecom.agente.BuildConfig
import pe.cecom.agente.celular.EnvioDeUbicaciones.Salida
import pe.cecom.agente.datos.Almacen
import pe.cecom.agente.datos.ColaUbicaciones
import pe.cecom.agente.datos.ResultadoLlegada
import pe.cecom.agente.datos.siLaBaseDeja
import pe.cecom.agente.logica.Cola
import pe.cecom.agente.logica.Horas
import pe.cecom.agente.logica.Pendiente
import pe.cecom.agente.logica.Registro
import pe.cecom.agente.logica.Servidor
import pe.cecom.agente.logica.Textos

/**
 * Envío de la ubicación durante el turno (F2.2). Corre en primer plano, con su notificación fija.
 * Basta el permiso «mientras se usa la app» (nunca «todo el tiempo», docs/DISENO_F2.md §9) si
 * empieza con la app a la vista. Android no siempre lo impide: en Android 11, 12 y 13 lo deja
 * empezar con la app oculta, pero sin darle ninguna ubicación. Por eso lo cuida quien lo llama
 * (hallazgo 280, [pe.cecom.agente.logica.Botones.puedeEmpezarEnvio]).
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
         * Segunda revisión de la auditoría (sobre el hallazgo 233): si fue el SERVIDOR quien terminó
         * el envío (respondió «sin turno», por ejemplo a quien ya entregó su puesto, o que falta
         * responder un aviso nuevo). El turno que la pantalla tiene en memoria es anterior a ese
         * corte: mientras esta marca esté puesta, el envío no vuelve a empezar solo con ese turno
         * viejo ([pe.cecom.agente.logica.Botones.empezarSinRespuesta]). Vive en memoria, igual que
         * ese turno, y la quita [olvidarCorte].
         */
        @Volatile
        var cortadoPorServidor: Boolean = false
            private set

        /** La pantalla acaba de leer el inicio: lo que tiene en memoria ya es lo que el servidor dice ahora. */
        fun olvidarCorte() {
            cortadoPorServidor = false
        }

        /**
         * Si se puede guardar la ubicación. Lo abre [iniciar] (aviso aceptado y turno en curso) y lo
         * cierran [detener] y [detenerYBorrar]: con esto cerrado ninguna ubicación se guarda, ni
         * siquiera la de una vuelta que ya estaba en camino (regla 8).
         */
        @Volatile
        private var permitido = false

        /**
         * Empieza el envío. Aquí NO se mira si la app está a la vista: lo comprueba antes la pantalla
         * (hallazgo 280, [pe.cecom.agente.logica.Botones.puedeEmpezarEnvio]). Si el envío ya
         * funciona, repite el arranque sin duplicar nada ([onStartCommand]).
         *
         * @return false si Android no dejó arrancarlo
         */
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
            Avisos.quitarDobleTurno(c)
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

    /**
     * La última que se guardó para enviar. Es una sola variable a propósito: la hora, el origen (GPS o
     * red) y la cuenta del intervalo siempre son de la misma ubicación (hallazgo 291).
     */
    @Volatile private var ultimaGuardada: Cola.Guardada? = null

    @Volatile private var ultimoEnvioReloj: Long? = null

    /** Búsqueda larga del GPS en curso (hallazgo 299), y cuántas vueltas seguidas van sin GPS. */
    @Volatile private var buscandoGps = false

    @Volatile private var vueltasSinGps = 0

    @Volatile private var intervaloSeg: Int = Cola.INTERVALO_POR_DEFECTO_SEG

    @Volatile private var seguir = true

    @Volatile private var escuchando = false

    @Volatile private var intervaloEscuchado = 0

    /** Desde cuándo se escucha al GPS (reloj interno): al empezar, todavía no hay ubicación. */
    @Volatile private var escuchandoDesde: Long? = null

    private val oyenteGps = LocationListenerCompat { recibirDelGps(it) }
    private val oyenteBusqueda = LocationListenerCompat { recibirDelGps(it) }
    private val oyenteRed = LocationListenerCompat { recibir(it) }

    /**
     * Hallazgo 217: el oyente de la ráfaga del GPS (una ubicación por segundo, 8 segundos como
     * máximo). Se retira SIEMPRE: al terminar la ráfaga, en [dejarDeEscuchar] y al cerrar el servicio.
     */
    private val oyenteRafaga = LocationListenerCompat { recibir(it) }

    /** Las ubicaciones del GPS de la ráfaga en curso. Solo se toca en el hilo de la pantalla. */
    private val lecturasDeRafaga = mutableListOf<Location>()

    @Volatile private var enRafaga = false

    /** Desde cuándo corre la ráfaga (reloj interno). */
    @Volatile private var rafagaDesde = 0L

    /** Se completa cuando la ráfaga termina: la vuelta del reloj la espera para guardar la elegida. */
    @Volatile private var finDeRafaga: CompletableDeferred<Unit>? = null

    /** El corte de la ráfaga a los 8 segundos, aunque el GPS no entregue nada más. */
    private var corteDeRafaga: Job? = null

    /** Hallazgo 256: la subida de ocurrencias con fotos que está en curso (una a la vez). */
    @Volatile private var subida: Job? = null

    /**
     * Hallazgo 254: desde cuándo (reloj interno) no se puede leer el secreto; null si se lee bien.
     * Solo se toca dentro de una vuelta (van de una en una).
     */
    @Volatile private var sinLeerDesde: Long? = null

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
        // Hallazgo 280: si el arranque se repite, el aviso fijo sigue diciendo cómo va el envío de
        // verdad (sin señal, sin GPS…), no «se envía cada 2 min».
        val modo = if (empezado) estadoInterno.value.modo else Textos.Envio.ENVIANDO
        val enPrimerPlano = try {
            ServiceCompat.startForeground(
                this,
                Avisos.ID_TURNO,
                Avisos.turno(this, textoDelAviso(modo, guardadasAlArrancar())),
                tipoUbicacion(),
            )
            true
        } catch (e: SecurityException) {
            false
        } catch (e: IllegalStateException) {
            false
        }
        // Hallazgo 280: un arranque repetido que Android no aceptó no detiene el envío que ya corría.
        if (!permitido || (!empezado && (!enPrimerPlano || !Celular.tienePrecisa(this)))) {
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
                it.copy(activo = true, modo = Textos.Envio.ENVIANDO, guardadas = guardadasAlArrancar(), intervaloSeg = intervaloSeg)
            }
            Avisos.quitarContinuar(this)
            bloqueo = getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "cecom:turno")
                ?.apply { setReferenceCounted(false) }
            // Hallazgo 214: se escucha al GPS y a la red desde el arranque. Antes se empezaba recién
            // al terminar la primera vuelta: bajo techo, la primera ubicación salía dos minutos y
            // medio después de abrir la app. Aquí ya es el hilo de la pantalla y el permiso se acaba
            // de comprobar. Si el turno que la app conoce ya terminó, no se escucha (regla 8).
            if (!pasoElFin()) escuchar()
            alcance.launch { bucle() }
        } else {
            // Arranque repetido: ni otro bucle ni otros oyentes, solo una vuelta ahora. El agente
            // volvió a la app: si el GPS no respondía, la próxima vuelta lo busca largo (hallazgo 299).
            vueltasSinGps = 0
            pedirVuelta()
        }
        // Si Android cierra la app, no se reinicia sola: sin estar a la vista no podría usar la
        // ubicación. El vigía avisa al agente para que la abra (Vigia.kt).
        return START_NOT_STICKY
    }

    /**
     * Hallazgo 287: cuántas ubicaciones hay guardadas, solo para lo que se muestra al arrancar. Si la
     * base no se deja leer (celular lleno), 0: antes ese error podía cerrar la app al empezar el envío.
     */
    private fun guardadasAlArrancar(): Int {
        var guardadas = 0
        siLaBaseDeja { guardadas = cola.cuantas() }
        return guardadas
    }

    /**
     * Hallazgo 220: el agente quitó la app de las recientes. En algunos celulares (Xiaomi, Redmi)
     * eso cierra también este servicio, y el envío no puede volver solo: sin la app a la vista no se
     * puede usar la ubicación. Si el turno sigue, el vigía se adelanta a 1 minuto para avisarle que
     * la abra (antes podía tardar 5). Si la app sobrevive, el vigía solo pide una vuelta más.
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        // Hallazgo 288: con la hora del servidor, como en [pasoElFin]; la del celular puede estar mal.
        val ahoraServidor = almacen.horaServidorMs(SystemClock.elapsedRealtime(), Celular.arranque(this))
            ?: System.currentTimeMillis()
        if (Horas.adelantarVigia(permitido && !terminado, almacen.finTurnoMs, ahoraServidor)) {
            Vigia.programar(this, Vigia.TRAS_CERRAR_MS)
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        terminado = true
        dejarDeEscuchar()
        bloqueo?.let { if (it.isHeld) it.release() }
        activo = false
        if (instancia === this) instancia = null
        // Hallazgo 293: la tarjeta «Llegada validada» del inicio es de este turno. Si el agente no tocó
        // «Entendido», al turno siguiente volvía a salir encima de «Reportar mi llegada».
        estadoInterno.update { it.copy(activo = false, modo = Textos.Envio.DETENIDO, llegada = null) }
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
            // Hallazgo 213: se pide al GPS y a la red a la vez, y cada una se anota apenas llega: bajo
            // techo la de la red ya es de estos segundos (antes salía con hasta 2 minutos, hallazgo 214).
            // Hallazgo 216: pasado el fin del turno ya no se pide ninguna (regla 8).
            if (seguir && !terminado && !pasoElFin() && Cola.necesitaFresca(edadGpsMs())) {
                withTimeoutOrNull(Cola.ESPERA_FRESCA_MS) { ubicacionActual(Cola.ESPERA_FRESCA_MS, conRafaga = true) }
                // Hallazgo 217: si esa ubicación del GPS abrió una ráfaga, la vuelta espera a que
                // termine (8 segundos como máximo) para guardar la elegida.
                finDeRafaga?.let { fin -> withTimeoutOrNull(Cola.RAFAGA_MAXIMA_MS + 2_000L) { fin.await() } }
                // Hallazgo 299: si ni así respondió, se lo sigue buscando mientras sale esta vuelta.
                vueltasSinGps = Cola.vueltasSinGps(vueltasSinGps, respondio = !Cola.necesitaFresca(edadGpsMs()))
                if (Cola.tocaBuscarGps(vueltasSinGps)) withContext(Dispatchers.Main) { empezarBusqueda() }
            }
            val espera = vueltaSegura(forzado = false)
            if (espera == null) {
                terminar()
                return
            }
            delay(espera - esperarBusqueda(espera))
        }
    }

    /**
     * Hallazgo 299: si el GPS no respondió en la espera de la vuelta, se lo sigue buscando sin soltarlo
     * (como máximo [Cola.BUSQUEDA_MS], ver [esperarBusqueda]). Se empieza antes de la vuelta, para que
     * el envío al servidor no deje al GPS sin búsqueda; la vuelta sale igual con la de la red. No se
     * busca en espera ni pasado el fin del turno (regla 8). En el hilo de la pantalla.
     *
     * Con un oyente propio, como la ráfaga: el pedido normal de cada 2 minutos no se toca. En Android 8,
     * 9 y 10, volver a pedir con el mismo oyente podía dejar encendido el anterior todo el turno.
     */
    @SuppressLint("MissingPermission")
    private fun empezarBusqueda() {
        val g = gestor ?: return
        if (buscandoGps || !escuchando || !seguir || terminado || pasoElFin() || !Celular.tienePrecisa(this)) return
        val pedido = LocationRequestCompat.Builder(Cola.RAFAGA_CADA_MS)
            .setQuality(LocationRequestCompat.QUALITY_HIGH_ACCURACY)
            .build()
        try {
            LocationManagerCompat.requestLocationUpdates(g, LocationManager.GPS_PROVIDER, pedido, ContextCompat.getMainExecutor(this), oyenteBusqueda)
            buscandoGps = true
        } catch (e: SecurityException) {
            // Quitaron el permiso en ese instante: la vuelta siguiente lo comprueba.
        } catch (e: IllegalArgumentException) {
            // El celular no tiene GPS.
        }
    }

    /** Termina la búsqueda larga: queda solo el pedido normal. En el hilo de la pantalla. */
    private fun soltarBusqueda() {
        if (!buscandoGps) return
        buscandoGps = false
        val g = gestor ?: return
        try {
            LocationManagerCompat.removeUpdates(g, oyenteBusqueda)
        } catch (e: SecurityException) {
            // Sin el permiso ya no hay nada que escuchar.
        }
    }

    /**
     * Espera a que la búsqueda larga dé una ubicación, o la suelta al cumplirse su tiempo.
     *
     * @return cuánto se usó de la espera de la vuelta siguiente, para no correr el ritmo de envío
     */
    private suspend fun esperarBusqueda(espera: Long): Long {
        val desde = SystemClock.elapsedRealtime()
        val hasta = desde + minOf(Cola.BUSQUEDA_MS, espera)
        try {
            while (buscandoGps && !terminado && !pasoElFin() && SystemClock.elapsedRealtime() < hasta) delay(1_000L)
        } finally {
            withContext(NonCancellable + Dispatchers.Main) { soltarBusqueda() }
        }
        return (SystemClock.elapsedRealtime() - desde).coerceIn(0L, espera)
    }

    /**
     * Llega una ubicación del GPS por el oyente normal o por el de la búsqueda. La búsqueda se suelta
     * después de atenderla: si abrió la ráfaga, el GPS no se queda ni un instante sin pedido.
     */
    private fun recibirDelGps(ubicacion: Location) {
        recibir(ubicacion)
        vueltasSinGps = 0
        soltarBusqueda()
    }

    /** Una vuelta fuera de turno (llegó una ubicación del GPS, la app volvió a la vista o sonó el vigía). */
    private fun pedirVuelta() {
        if (terminado) return
        bloqueo?.acquire(BLOQUEO_MS) // que el celular no se duerma antes de terminar la vuelta
        alcance.launch { if (vueltaSegura(forzado = false) == null) terminar() }
    }

    private suspend fun ahora(esperaMs: Long): Boolean {
        if (terminado) return false
        vueltasSinGps = 0 // el agente la necesita: la próxima vuelta busca largo si hace falta (299)
        // D244: con espera 0 no se pide una ubicación nueva (la del GPS ya es de este momento).
        // D248: pero esa ubicación del GPS se guarda y se envía sí o sí, para que el servidor
        // decida con la de este momento y no con la última enviada (que puede tener 2 minutos).
        val alTocar = SystemClock.elapsedRealtimeNanos() / 1_000_000
        val fresca = when {
            // Hallazgo 216: pasado el fin del turno no se toma ninguna ubicación más (regla 8).
            pasoElFin() -> null
            // Hallazgo 213: al GPS y a la red a la vez; vale la tomada después de tocar. La ráfaga
            // del GPS (hallazgo 217) no se usa aquí: no debe alargar la espera del agente. Si la
            // espera se corta, vale la que ya se había anotado después de tocar.
            esperaMs > 0 ->
                withTimeoutOrNull(esperaMs) { ubicacionActual(esperaMs, conRafaga = false) } ?: anotadaDesde(alTocar)
            else -> ultimaGps?.takeUnless { Cola.necesitaFresca(edadGpsMs()) }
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
        val secreto = when (val leido = almacen.leerSecreto()) {
            is Almacen.Lectura.Listo -> {
                sinLeerDesde = null
                leido.secreto
            }
            // Hallazgo 254: hay registro, pero no se pudo leer en este momento (falla pasajera del
            // almacén de llaves). Antes esto cerraba el envío y el centro de control dejaba de ver
            // al agente; ahora se espera y se vuelve a intentar. Con tope, para no dar vueltas sin fin.
            Almacen.Lectura.NoSePudoAhora -> {
                val ahora = SystemClock.elapsedRealtime()
                val desde = sinLeerDesde ?: ahora.also { sinLeerDesde = it }
                return Registro.esperaSinLeer(ahora - desde, ESPERA_TRAS_ERROR_MS)
            }
            // Sin registro, o ya no se podrá leer nunca: no hay con qué enviar.
            Almacen.Lectura.SinSesion, Almacen.Lectura.Perdido -> return null
        }
        // Hallazgo 216 (regla 8): pasado el fin del turno que la app conoce no se guarda ninguna
        // ubicación más. Antes, sin señal, se seguía guardando el recorrido del agente hasta una
        // hora después del turno. Lo guardado dentro del turno sí se sigue enviando.
        val pasadoAlEmpezar = pasoElFin()
        // Hallazgo 287: con el almacenamiento del celular lleno la base no deja guardar. Antes ese
        // error cortaba la vuelta aquí: no salía nada (ni lo que ya estaba en la cola) y el aviso
        // seguía diciendo que se enviaba. Ahora la vuelta sigue y el aviso lo dice.
        var seGuardo = true
        if (!pasadoAlEmpezar) {
            seGuardo = siLaBaseDeja {
                if (nueva != null) {
                    guardar(nueva, forzar = true)
                } else if (forzado) {
                    // Hallazgo 213: el agente la pidió y no llegó ninguna nueva: se guarda la más reciente
                    // que el celular ya entregó (del GPS o de la red), si es posterior a la última guardada.
                    masRecienteSinGuardar()?.let { guardar(it, forzar = true) }
                }
                // Hallazgo 217: mientras dura la ráfaga del GPS no se guarda otra por su cuenta; al
                // terminar, la ráfaga pide su propia vuelta con la elegida.
                if (!enRafaga) mejorUbicacion()?.let { guardar(it, forzar = false) }
            }
        }

        val relojAhora = SystemClock.elapsedRealtime()
        val arranque = Celular.arranque(this)
        // (Hallazgo 287: si la base no deja borrar las vencidas ahora, se borran en otra vuelta.)
        siLaBaseDeja {
            cola.quitar(Cola.vencidas(cola.todas(), relojAhora, arranque, System.currentTimeMillis()).map { it.uuid })
        }

        val ultimo = ultimoEnvioReloj
        val toca = forzado || ultimo == null || cola.cuantas() > 0 ||
            relojAhora - ultimo >= intervaloSeg * 800L
        var sinSenal = false
        if (toca) {
            when (val salida = enviar(base, secreto)) {
                Salida.Terminar -> {
                    // Lo cortó el servidor (falta responder un aviso nuevo): no vuelve a empezar solo.
                    cortadoPorServidor = true
                    return null
                }
                Salida.SinRegistro -> {
                    perderRegistro()
                    return null
                }
                Salida.SinSenal -> sinSenal = true
                is Salida.Bien -> {
                    val r = salida.respuesta.recibido
                    // D273: el envío termina más abajo, como con cualquier «sin turno».
                    if (r.faltaMarcar) Avisos.marcarDobleTurno(this)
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
                    // La emergencia que esperaba señal (F2.4): es pequeña y va dentro de la vuelta.
                    if (!EnviosGuardados.enviarEmergencia(this, base, secreto)) {
                        perderRegistro()
                        return null
                    }
                    // Hallazgo 256: las ocurrencias con fotos van aparte, fuera de la vuelta. Con mala
                    // señal una foto puede tardar minutos, y mientras tanto no salía ninguna ubicación
                    // y «Reportar mi llegada» y «Enviar mi reporte» se quedaban esperando.
                    subirOcurrencias(base, secreto)
                    // Sin turno ahora (regla 8): se termina, apenas no quede nada por enviar.
                    if (!r.seguir && r.finTurno == null && cola.cuantas() == 0) {
                        // Lo cortó el servidor (por ejemplo, ya entregó su puesto): no vuelve a empezar solo.
                        cortadoPorServidor = true
                        return null
                    }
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
        // Hallazgo 216: pasado el fin (por ejemplo, sin señal), se sigue solo para enviar lo guardado.
        val pasado = Cola.pasoElFin(fin, ahoraServidor)
        // Doblete: el servidor acaba de decir que el turno sigue (otro fin). La ubicación que no se
        // guardó al empezar esta vuelta sale en otra, ahora mismo.
        if (pasadoAlEmpezar && !pasado && seguir) pedirVuelta()

        val sigueSeguir = seguir
        // Recién encendido, el GPS tarda en dar la primera ubicación: no es «sin GPS» todavía.
        val recienEmpezado = escuchandoDesde?.let { SystemClock.elapsedRealtime() - it < intervaloSeg * 1000L } ?: true
        val modo = when {
            // Hallazgo 287: va primero, haya señal o no: lo que no se pudo guardar no sale después.
            // (En espera no hace falta guardar ninguna.)
            !seGuardo && sigueSeguir -> Textos.Envio.SIN_ESPACIO
            sinSenal -> Textos.Envio.SIN_SENAL
            !sigueSeguir -> Textos.Envio.ESPERA
            // (Durante la ráfaga la ubicación del GPS ya llegó: se guarda al terminar.)
            mejorUbicacion() == null && !recienEmpezado && !enRafaga -> Textos.Envio.SIN_GPS
            else -> Textos.Envio.ENVIANDO
        }
        val guardadas = cola.cuantas()
        // En el hilo de la pantalla, igual que el cierre del servicio: así nada se cruza con él.
        val sigue = withContext(Dispatchers.Main) {
            if (terminado) return@withContext false
            // Pasado el fin del turno no se escucha más al GPS ni a la red (hallazgo 216, regla 8).
            if (sigueSeguir && !pasado) escuchar() else dejarDeEscuchar()
            // Por si el corte de la ráfaga no llegó a correr: nunca queda escuchando de más.
            if (enRafaga && Cola.rafagaTermina(SystemClock.elapsedRealtime() - rafagaDesde - 2_000L, null)) terminarRafaga()
            estadoInterno.update { it.copy(activo = true, modo = modo, guardadas = guardadas, intervaloSeg = intervaloSeg) }
            Avisos.actualizarTurno(this@ServicioTurno, textoDelAviso(modo, guardadas))
            Vigia.programar(this@ServicioTurno)
            true
        }
        if (!sigue) return null
        if (sigueSeguir) return intervaloSeg * 1000L
        // En espera no hace falta tener el celular despierto: el vigía despierta la siguiente vuelta.
        // (Salvo que haya una subida de fotos en curso: antes iba dentro de la vuelta, con el celular
        // despierto. El bloqueo se suelta en la vuelta siguiente o vence solo a los 10 minutos.)
        if (subida?.isActive != true) bloqueo?.let { if (it.isHeld) it.release() }
        return ESPERA_SIN_SEGUIR_MS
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
        // Hallazgo 255: si había una emergencia esperando, el agente se entera de que NO salió
        // antes de que se borre con el registro.
        EnvioDeEmergencia.avisarSiQuedaSinSalir(this)
        almacen.borrarSesion()
        Avisos.registroPerdido(this)
    }

    /**
     * Envía lo guardado, por lotes, con el estado del celular. Sin nada guardado, solo el estado.
     * Hallazgo 258: el envío mismo está en [EnvioDeUbicaciones], que también usa el refresco fuera
     * del turno; aquí queda lo que es solo del turno (la hora del último envío y el aviso de llegada).
     */
    private fun enviar(base: String, secreto: String): Salida =
        EnvioDeUbicaciones.enviar(this, cola, base, secreto) { datos ->
            ultimoEnvioReloj = SystemClock.elapsedRealtime()
            estadoInterno.update { it.copy(ultimoEnvioMs = System.currentTimeMillis()) }
            datos.llegada?.takeIf { it.codigo == "DENTRO" && !terminado }?.let { llegada ->
                Avisos.llegada(this, llegada.mensaje)
                estadoInterno.update { it.copy(llegada = llegada) }
            }
        }

    // ------------------------------------------------------------------ ubicaciones

    /** Llega una ubicación de los oyentes del turno. Siempre en el hilo de la pantalla. */
    private fun recibir(ubicacion: Location) {
        if (terminado) return
        if (ubicacion.provider != LocationManager.GPS_PROVIDER) {
            // La de la red solo sirve si el GPS no responde: la toma la vuelta siguiente.
            ultimaRed = ubicacion
            return
        }
        if (enRafaga) {
            lecturasDeRafaga.add(ubicacion)
            if (Cola.rafagaTermina(SystemClock.elapsedRealtime() - rafagaDesde, precisionDe(ubicacion))) terminarRafaga()
            return
        }
        val reloj = ubicacion.elapsedRealtimeNanos / 1_000_000
        // Hallazgo 291: si la última guardada fue de la red, la del GPS no espera el ciclo siguiente.
        if (!Cola.tocaEscuchar(ultimaGuardada, reloj, Cola.Fuente.GPS, intervaloSeg)) {
            // Todavía no toca guardar otra (el GPS a veces entrega varias seguidas): solo se anota.
            ultimaGps = ubicacion
            return
        }
        // Es la primera del GPS de este ciclo. Hallazgo 217: recién encendido, el GPS entrega primero
        // su ubicación menos precisa; se escucha una ráfaga corta y se guarda UNA sola, la de menor
        // margen de error declarado, tal como llegó (regla 2). Si ya declara 10 m o menos, se envía
        // apenas llega, como antes. Pasado el fin del turno no se abre ninguna ráfaga (regla 8).
        val yaEsBuena = Cola.rafagaTermina(0L, precisionDe(ubicacion))
        if (yaEsBuena || !seguir || pasoElFin() || !empezarRafaga(ubicacion)) {
            ultimaGps = ubicacion
            pedirVuelta()
        }
    }

    // ------------------------------------------------------------------ ráfaga del GPS (hallazgo 217)

    /** El margen de error que declara esa ubicación (metros); null si el celular no lo informa. */
    private fun precisionDe(ubicacion: Location): Double? =
        if (ubicacion.hasAccuracy()) ubicacion.accuracy.toDouble() else null

    /**
     * Empieza la ráfaga con la primera ubicación del GPS del ciclo. false si no se pudo escuchar
     * (entonces esa primera se guarda como antes). En el hilo de la pantalla; el permiso se comprueba
     * justo antes y, si lo quitan en ese instante, se atrapa el error.
     */
    @SuppressLint("MissingPermission")
    private fun empezarRafaga(primera: Location): Boolean {
        val g = gestor ?: return false
        if (!Celular.tienePrecisa(this)) return false
        val pedido = LocationRequestCompat.Builder(Cola.RAFAGA_CADA_MS)
            .setQuality(LocationRequestCompat.QUALITY_HIGH_ACCURACY)
            .build()
        try {
            LocationManagerCompat.requestLocationUpdates(
                g,
                LocationManager.GPS_PROVIDER,
                pedido,
                ContextCompat.getMainExecutor(this),
                oyenteRafaga,
            )
        } catch (e: SecurityException) {
            return false
        } catch (e: IllegalArgumentException) {
            return false
        }
        bloqueo?.acquire(BLOQUEO_MS) // que el celular no se duerma antes del corte de la ráfaga
        lecturasDeRafaga.clear()
        lecturasDeRafaga.add(primera)
        rafagaDesde = SystemClock.elapsedRealtime()
        finDeRafaga = CompletableDeferred()
        enRafaga = true
        corteDeRafaga = alcance.launch(Dispatchers.Main) {
            delay(Cola.RAFAGA_MAXIMA_MS)
            terminarRafaga()
        }
        return true
    }

    /**
     * Termina la ráfaga: deja de escuchar, elige UNA ubicación (la de menor margen de error
     * declarado, [Cola.mejorDeRafaga]) y pide la vuelta que la guarda y la envía. La elegida va tal
     * como la entregó el celular, con su propia hora (reglas 2 y 4). En el hilo de la pantalla.
     */
    private fun terminarRafaga() {
        if (!enRafaga) return
        quitarOyenteDeRafaga()
        val elegida = Cola.mejorDeRafaga(lecturasDeRafaga.map { precisionDe(it) })?.let { lecturasDeRafaga[it] }
        cerrarRafaga()
        if (elegida == null || terminado) return
        // Si mientras tanto el agente pidió una («Reportar mi llegada»), esa es más nueva y ya salió.
        val anotada = ultimaGps
        if (anotada == null || elegida.elapsedRealtimeNanos >= anotada.elapsedRealtimeNanos) ultimaGps = elegida
        pedirVuelta()
    }

    /** Deja la ráfaga cerrada sin guardar nada (por ejemplo, el turno terminó a media ráfaga). */
    private fun cancelarRafaga() {
        quitarOyenteDeRafaga()
        cerrarRafaga()
    }

    private fun cerrarRafaga() {
        lecturasDeRafaga.clear()
        enRafaga = false
        corteDeRafaga?.cancel()
        corteDeRafaga = null
        finDeRafaga?.complete(Unit)
        finDeRafaga = null
    }

    private fun quitarOyenteDeRafaga() {
        val g = gestor ?: return
        try {
            LocationManagerCompat.removeUpdates(g, oyenteRafaga)
        } catch (e: SecurityException) {
            // Sin el permiso ya no hay nada que escuchar.
        }
    }

    // ------------------------------------------------------------------ fin del turno (hallazgo 216)

    /**
     * Si ya pasó el fin del turno que la app conoce (hora del servidor; si no se conoce, la del
     * celular). Desde ahí no se toma ni se guarda ninguna ubicación más (regla 8).
     */
    private fun pasoElFin(): Boolean {
        val ahoraServidor = almacen.horaServidorMs(SystemClock.elapsedRealtime(), Celular.arranque(this))
            ?: System.currentTimeMillis()
        return Cola.pasoElFin(almacen.finTurnoMs, ahoraServidor)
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

    /** La ubicación anotada (del GPS o de la red) que se tomó después de ese momento; null si no hay. */
    private fun anotadaDesde(alTocarMs: Long): Location? {
        val gps = ultimaGps
        val red = ultimaRed
        return when (Cola.nuevaAlTocar(alTocarMs, gps?.let { relojDe(it) }, red?.let { relojDe(it) })) {
            Cola.Fuente.GPS -> gps
            Cola.Fuente.RED -> red
            null -> null
        }
    }

    /** La más reciente de las anotadas, si es posterior a la última guardada ([Cola.masRecienteSinGuardar]). */
    private fun masRecienteSinGuardar(): Location? {
        val gps = ultimaGps
        val red = ultimaRed
        return when (Cola.masRecienteSinGuardar(gps?.let { relojDe(it) }, red?.let { relojDe(it) }, ultimaGuardada?.relojMs)) {
            Cola.Fuente.GPS -> gps
            Cola.Fuente.RED -> red
            null -> null
        }
    }

    private fun relojDe(ubicacion: Location): Long = ubicacion.elapsedRealtimeNanos / 1_000_000

    private fun fuenteDe(ubicacion: Location): Cola.Fuente =
        if (ubicacion.provider == LocationManager.GPS_PROVIDER) Cola.Fuente.GPS else Cola.Fuente.RED

    private fun guardar(ubicacion: Location, forzar: Boolean) {
        val reloj = ubicacion.elapsedRealtimeNanos / 1_000_000
        val ultima = ultimaGuardada
        if (reloj == ultima?.relojMs) return
        val precision = if (ubicacion.hasAccuracy()) ubicacion.accuracy.toDouble() else SIN_PRECISION
        val fuente = fuenteDe(ubicacion)
        if (!forzar && !Cola.tocaGuardar(ultima, reloj, fuente, precision, intervaloSeg)) return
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
        ultimaGuardada = Cola.trasGuardar(ultima, reloj, fuente, precision, intervaloSeg, forzada = forzar)
    }

    // Siempre en el hilo de la pantalla. El permiso se comprueba justo antes (Celular.tienePrecisa);
    // si lo quitan en ese instante, se atrapa el error.
    @SuppressLint("MissingPermission")
    private fun escuchar() {
        val g = gestor ?: return
        if (escuchando && intervaloEscuchado == intervaloSeg) return
        // Cambió el intervalo: se vuelve a pedir con el nuevo (la ráfaga en curso, si hay, sigue).
        if (escuchando) quitarOyentes()
        if (!Celular.tienePrecisa(this)) {
            soltarBusqueda()
            cancelarRafaga()
            return
        }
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
            escuchandoDesde = SystemClock.elapsedRealtime()
            escuchando = true
            intervaloEscuchado = intervaloSeg
        } catch (e: SecurityException) {
            escuchando = false
            soltarBusqueda()
            cancelarRafaga()
        } catch (e: IllegalArgumentException) {
            escuchando = false
            soltarBusqueda()
            cancelarRafaga()
        }
    }

    /**
     * Deja de escuchar al GPS y a la red, también la ráfaga (hallazgo 217): fuera del turno no queda
     * ningún oyente de ubicación encendido (regla 8). Siempre en el hilo de la pantalla.
     */
    private fun dejarDeEscuchar() {
        quitarOyentes()
        soltarBusqueda()
        cancelarRafaga()
    }

    private fun quitarOyentes() {
        escuchando = false
        escuchandoDesde = null
        val g = gestor ?: return
        try {
            LocationManagerCompat.removeUpdates(g, oyenteGps)
            LocationManagerCompat.removeUpdates(g, oyenteRed)
        } catch (e: SecurityException) {
            // Sin el permiso ya no hay nada que escuchar.
        }
    }

    /**
     * Una ubicación de este momento. Hallazgo 213: se pide al GPS y a la red A LA VEZ (antes solo
     * al GPS si estaba encendido: bajo techo no respondía y a la red nunca se le preguntaba). Vale
     * la del GPS tomada después de pedirla; si el GPS no dio una nueva, la de la red. Cada una se
     * anota apenas llega, tal como la entregó el celular (regla 2).
     *
     * @param esperaMs la espera total de quien llama; a cada uno se le espera un poco menos, para
     *     que el corte no se lleve la de la red que ya había llegado
     * @param conRafaga si una ubicación del GPS puede abrir la ráfaga del ciclo (hallazgo 217); no
     *     cuando el agente está esperando en pantalla
     * @return null si no llegó ninguna tomada después de pedirla
     */
    private suspend fun ubicacionActual(esperaMs: Long, conRafaga: Boolean): Location? {
        val g = gestor ?: return null
        if (!Celular.tienePrecisa(this)) return null
        return UbicacionDeLlegada.pedirLasDos(this, g, Cola.esperaDeCadaProveedor(esperaMs)) {
            if (conRafaga) recibirDeLaVuelta(it) else recibirSinVuelta(it)
        }.nueva()
    }

    /**
     * Llegó la ubicación que pidió la vuelta del reloj (en el hilo de la pantalla). La del GPS sigue
     * el mismo camino que la de los oyentes: si es la primera del ciclo, abre la ráfaga. La vuelta
     * que la pidió viene enseguida, así que aquí no hace falta pedir otra.
     */
    private fun recibirDeLaVuelta(ubicacion: Location) {
        if (terminado) return
        val delGps = ubicacion.provider == LocationManager.GPS_PROVIDER
        if (delGps && enRafaga) {
            recibir(ubicacion)
            return
        }
        val primeraDelCiclo = delGps && seguir && !pasoElFin() &&
            Cola.tocaEscuchar(ultimaGuardada, relojDe(ubicacion), Cola.Fuente.GPS, intervaloSeg) &&
            !Cola.rafagaTermina(0L, precisionDe(ubicacion))
        if (!primeraDelCiclo || !empezarRafaga(ubicacion)) recibirSinVuelta(ubicacion)
    }

    private fun recibirSinVuelta(ubicacion: Location) {
        if (ubicacion.provider == LocationManager.GPS_PROVIDER) ultimaGps = ubicacion else ultimaRed = ubicacion
    }

    // ------------------------------------------------------------------ ocurrencias con fotos (hallazgo 256)

    /**
     * Sube las ocurrencias guardadas en una tarea aparte, fuera del candado de las vueltas: así una
     * foto lenta no detiene el envío de la ubicación. De a una subida a la vez: si ya hay una en
     * curso, no se lanza otra. Si el servicio termina a media subida, lo que falte lo retoma el
     * trabajo de fondo (TrabajoRefresco).
     */
    private fun subirOcurrencias(base: String, secreto: String) {
        if (!EnviosGuardados.hayOcurrencias(this) || subida?.isActive == true) return
        subida = alcance.launch {
            val registrado = try {
                EnviosGuardados.enviarOcurrencias(this@ServicioTurno, base, secreto)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                true // un error inesperado (por ejemplo, memoria llena) no es «celular sin registro»
            }
            if (!registrado) {
                // El mismo trato del 401 que en la vuelta, y en un solo sitio: con el candado de las
                // vueltas, para no borrar el registro a media vuelta. Se hace aunque el servicio ya
                // se esté cerrando.
                withContext(NonCancellable) {
                    turnoUnico.withLock { if (almacen.tieneSesion()) perderRegistro() }
                    terminar()
                }
            }
        }
    }

    // ------------------------------------------------------------------ aviso fijo del turno

    /** El texto del aviso fijo; avisa si el «Ahorro de batería» puede cortar la ubicación (hallazgo 219). */
    private fun textoDelAviso(modo: Textos.Envio, guardadas: Int): String =
        Textos.avisoDelTurno(Textos.envio(modo, guardadas, intervaloSeg), Celular.ahorroCortaUbicacion(this))
}
