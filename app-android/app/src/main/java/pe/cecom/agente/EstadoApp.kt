package pe.cecom.agente

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import pe.cecom.agente.celular.Alarmas
import pe.cecom.agente.celular.Avisos
import pe.cecom.agente.celular.Celular
import pe.cecom.agente.celular.EnvioDeEmergencia
import pe.cecom.agente.celular.EnvioDeOcurrencias
import pe.cecom.agente.celular.EnvioDeReportes
import pe.cecom.agente.celular.EnvioDeUbicaciones
import pe.cecom.agente.celular.EnviosGuardados
import pe.cecom.agente.celular.FotosDeOcurrencia
import pe.cecom.agente.celular.Refresco
import pe.cecom.agente.celular.Revision
import pe.cecom.agente.celular.ServicioTurno
import pe.cecom.agente.celular.TrabajoRefresco
import pe.cecom.agente.celular.UbicacionDeEmergencia
import pe.cecom.agente.celular.UbicacionDeLlegada
import pe.cecom.agente.celular.Vigia
import pe.cecom.agente.celular.VigiaEmergencia
import pe.cecom.agente.datos.Almacen
import pe.cecom.agente.datos.Api
import pe.cecom.agente.datos.Asistencia
import pe.cecom.agente.datos.BorradorGuardado
import pe.cecom.agente.datos.ColaUbicaciones
import pe.cecom.agente.datos.EmergenciaPendiente
import pe.cecom.agente.datos.Inicio
import pe.cecom.agente.datos.MisHoras
import pe.cecom.agente.datos.Modelos
import pe.cecom.agente.datos.OcurrenciaPendiente
import pe.cecom.agente.datos.Pendientes
import pe.cecom.agente.datos.ResultadoLlegada
import pe.cecom.agente.datos.ResultadoReporte
import pe.cecom.agente.datos.RondaAbierta
import pe.cecom.agente.datos.Semana
import pe.cecom.agente.datos.UbicacionEmergencia
import pe.cecom.agente.logica.Cola
import pe.cecom.agente.logica.Borradores
import pe.cecom.agente.logica.Botones
import pe.cecom.agente.logica.EmergenciaReglas
import pe.cecom.agente.logica.Equipos
import pe.cecom.agente.logica.Envios
import pe.cecom.agente.logica.Horas
import pe.cecom.agente.logica.Navegacion
import pe.cecom.agente.logica.Registro
import pe.cecom.agente.logica.RelojServidor
import pe.cecom.agente.logica.RespuestaAviso
import pe.cecom.agente.logica.Servidor
import pe.cecom.agente.logica.Tarea
import pe.cecom.agente.logica.Textos
import pe.cecom.agente.logica.Validacion

/** Las pantallas de la app (F2.1 a F2.4). */
sealed interface Pantalla {
    data object Cargando : Pantalla

    /** Solo en la versión de pruebas: escribir la dirección de la PC con el modo Wi-Fi. */
    data object Servidor : Pantalla

    data class SinConexion(val mensaje: String) : Pantalla

    data class Actualizar(val minima: Int) : Pantalla

    data object Activar : Pantalla

    data object Aviso : Pantalla

    data object Revision : Pantalla

    data object Inicio : Pantalla

    /** Respuesta de «Reportar mi llegada» (F2.2). [turno]: de qué turno es (hallazgo 293). */
    data class Llegada(val resultado: ResultadoLlegada, val turno: Navegacion.DelTurno) : Pantalla

    /** Relevo de equipos (D51). [uuid] evita registrarlo dos veces si hay que reintentar. */
    data class RelevoEquipos(val uuid: String) : Pantalla

    /** Respuesta de «Enviar mi reporte» (F2.3). [turno]: de qué turno es (hallazgo 293). */
    data class Reporte(val resultado: ResultadoReporte, val turno: Navegacion.DelTurno) : Pantalla

    /** «No asistiré»: el motivo (D62). [uuid] evita registrarlo dos veces si hay que reintentar. */
    data class NoAsistire(val uuid: String) : Pantalla

    /** Escribir una ocurrencia con sus fotos (F2.4). */
    data object Ocurrencia : Pantalla

    /** Confirmar la emergencia: es el segundo toque (F2.4). */
    data object Emergencia : Pantalla

    /** Cómo va la emergencia que se acaba de enviar (D205). */
    data object EmergenciaEnviada : Pantalla

    /** «Mi semana»: su programación de hoy y los 7 días siguientes (F2.5, D38). */
    data object Semana : Pantalla

    /** «Mis horas»: su mes en curso, semana por semana (F2.5, D46). */
    data object Horas : Pantalla
}

/**
 * Cómo va la emergencia que el agente acaba de enviar.
 *
 * @param ubicacion qué pasó con su ubicación (D204), en palabras sencillas
 */
data class EnvioEmergencia(
    val fase: FaseEmergencia,
    val mensaje: String,
    val ubicacion: String?,
    /** Cuándo la envió (hora del servidor): lo que se atendió antes no es de esta emergencia. */
    val desde: Instant = Instant.now(),
    /** La atención que el celular ya conocía cuando pulsó: es de otra emergencia (hallazgo 206). */
    val atendidaAntes: Instant? = null,
)

enum class FaseEmergencia { ENVIANDO, SIN_SENAL, RECIBIDA, NO_SALIO }

data class Mensaje(val texto: String, val esError: Boolean)

/**
 * Estado de la app y lo que hace cada botón. La pantalla solo muestra lo que hay aquí.
 *
 * Reglas que se cumplen aquí: la app nunca decide nada por su cuenta (el servidor responde con su
 * propia hora y sus reglas); si el servidor dice que el celular ya no está registrado, se borra el
 * secreto en el acto; el secreto viaja solo en la cabecera Authorization.
 */
class EstadoApp(private val contexto: Context, private val alcance: CoroutineScope) {

    val almacen = Almacen(contexto)
    val modoPruebas: Boolean = BuildConfig.MODO_PRUEBAS

    /** Solo la versión de depuración deja ver y cambiar la dirección del servidor (D233). */
    val servidorEditable: Boolean = BuildConfig.SERVIDOR_EDITABLE

    /** Se lee al usarlo: las pruebas de esta clase corren en la PC, donde no hay textos de Android. */
    val nombreApp: String get() = contexto.getString(R.string.app_name)

    var pantalla by mutableStateOf<Pantalla>(Pantalla.Cargando)
        private set

    /**
     * Hallazgos 236 y 245: qué está haciendo la app porque el agente tocó un botón (null: nada).
     * Antes era una sola bandera «ocupado» y todos los botones mostraban su texto de avance a la
     * vez: el de la ronda decía «Enviando tu reporte…» mientras se subía una ocurrencia.
     */
    var tarea by mutableStateOf<Tarea?>(null)
        private set

    /** Si hay una acción en curso: los demás botones quedan apagados, con su texto de siempre. */
    val ocupado: Boolean get() = tarea != null
    var mensaje by mutableStateOf<Mensaje?>(null)
        private set

    /** D244: qué está haciendo la app mientras envía el reporte, para que no parezca trabada. */
    var pasoReporte by mutableStateOf<String?>(null)
        private set
    var inicio by mutableStateOf<Inicio?>(null)
        private set

    /** Lo último que se leyó de «Mi semana» y de «Mis horas» (F2.5); solo en memoria. */
    var semana by mutableStateOf<Semana?>(null)
        private set
    var horas by mutableStateOf<MisHoras?>(null)
        private set

    /** Cambia cada vez que la app vuelve a la vista: la revisión del celular se recalcula. */
    var vueltas by mutableIntStateOf(0)
        private set

    /**
     * Hallazgo 280: si el agente tiene la app delante. Lo ponen [alVolver] y [alOcultarse]. Al abrir
     * la app ya es verdadero antes de la primera lectura del servidor: Android pasa por onResume
     * antes de seguir con lo que [arrancar] dejó pendiente.
     */
    private var aLaVista = false

    /** La app acaba de volver a la vista: el envío que ya funciona se arranca otra vez, una sola vez. */
    private var acabaDeVolver = false

    /**
     * Ya se programó el vigía en este turno desde que la app se ocultó: no se aplaza en cada intento.
     * Vuelve a falso al abrir la app y fuera del turno.
     */
    private var vigiaTrasOcultarse = false

    /** Cuántas veces se pulsó EMERGENCIA desde que se abrió la app: el número de cada pulsación solo sube. */
    private var pulsaciones = 0

    /** La pulsación más nueva que ya lleva ubicación (hallazgo 281). Una anterior nunca le quita el sitio. */
    private var pulsacionConUbicacion = 0

    private var reloj: RelojServidor? = null

    val servidor: String? get() = Servidor.vigente(BuildConfig.SERVIDOR, almacen.servidor, servidorEditable)

    // ------------------------------------------------------------------ arranque

    fun arrancar() {
        limpiarFotosSinDueno()
        limpiarUbicacionesVencidas()
        val base = servidor
        if (base == null) {
            pantalla = if (servidorEditable) {
                Pantalla.Servidor
            } else {
                Pantalla.SinConexion("Esta versión de la app no tiene un servidor configurado.")
            }
            return
        }
        pantalla = Pantalla.Cargando
        conectar(base, sola = false)
    }

    /** Hallazgo 294: si ya hay un intento de conexión en curso (de la app sola o de un botón). */
    private var conectando = false

    /**
     * Pregunta la versión y lee el inicio, como al abrir la app. Una sola vez a la vez: si el agente
     * toca «Reintentar» mientras la app ya lo intenta sola, vale el intento que está en curso.
     *
     * @param sola si lo hace la app sin que el agente toque nada (hallazgo 294): la pantalla «Sin
     *     conexión», con su botón EMERGENCIA, se queda a la vista hasta que haya respuesta
     */
    private fun conectar(base: String, sola: Boolean) {
        if (conectando) return
        conectando = true
        alcance.launch {
            try {
                val r = pedir { Api(base, null).get(RUTA_VERSION) }
                // Mientras llegaba la respuesta, el agente pudo abrir EMERGENCIA desde «Sin conexión».
                if (!Navegacion.abriendo(vista(pantalla))) return@launch
                when (r) {
                    is Api.Respuesta.Bien -> {
                        val minima = r.cuerpo.optInt("minima", 1)
                        when {
                            minima > BuildConfig.VERSION_CODE -> pantalla = Pantalla.Actualizar(minima)
                            almacen.tieneSesion() -> cargarInicio(trasActivar = false, silencioso = sola, alAbrir = true)
                            else -> pantalla = Pantalla.Activar
                        }
                    }
                    is Api.Respuesta.Rechazo ->
                        pantalla = Pantalla.SinConexion(r.mensaje.ifBlank { "El servidor respondió con un error (${r.estado})." })
                    is Api.Respuesta.SinConexion -> pantalla = Pantalla.SinConexion(textoSinConexion(base))
                }
                // Si tocó «Reintentar» durante un intento de la app y no se logró leer el inicio, no se
                // queda en «Cargando» (ahí no hay ningún botón).
                if (pantalla == Pantalla.Cargando) {
                    // El motivo se dice una vez, en esa pantalla: como mensaje aparte seguía en rojo
                    // sobre el inicio aunque la app ya hubiera conectado sola (hallazgo 293).
                    val motivo = mensaje?.takeIf { it.esError }?.texto
                    if (motivo != null) mensaje = null
                    pantalla = Pantalla.SinConexion(motivo ?: textoSinConexion(base))
                }
            } finally {
                conectando = false
            }
        }
    }

    /**
     * Hallazgo 294: «Sin conexión» vuelve a intentar sola. Lo llaman [alVolver] y esa pantalla cada 30
     * segundos; si toca o no, lo dice [Navegacion.reintentaSola]. Es el mismo intento del botón, sin
     * quitar la pantalla. No toma ni guarda ninguna ubicación: el envío empieza, como siempre,
     * cuando el servidor ya dijo cuál es su turno.
     */
    fun reintentarSola() {
        val base = servidor ?: return
        if (Navegacion.reintentaSola(vista(pantalla), aLaVista, ocupado, conectando)) conectar(base, sola = true)
    }

    /** Para hacer la limpieza de fotos una sola vez por apertura de la app. */
    private var fotosLimpiadas = false

    /**
     * Hallazgo 260: al abrir la app se borran las carpetas de fotos que ya no son de nada (por
     * ejemplo, las de una ocurrencia que el agente empezó y ya no va a retomar). Fuera del hilo de
     * la pantalla. Se conservan las de las ocurrencias que esperan señal, la de la que se esté
     * escribiendo y la del borrador anotado (hallazgo 244: se retoma al abrir la app).
     */
    private fun limpiarFotosSinDueno() {
        if (fotosLimpiadas) return
        fotosLimpiadas = true
        val enCurso = borradorUuid
        val anotado = Pendientes.borradorDeJson(almacen.borradorOcurrencia)?.uuid
        val abierta = System.currentTimeMillis()
        alcance.launch(Dispatchers.IO) {
            try {
                val conservar = EnvioDeOcurrencias.pendientes(contexto).map { it.uuid }.toSet() + listOfNotNull(enCurso, anotado)
                FotosDeOcurrencia.limpiarSinDueno(contexto, conservar, abierta)
            } catch (e: RuntimeException) {
                // Es solo una limpieza: si el celular no deja, se intenta la próxima vez que se abra.
            }
        }
    }

    /**
     * Hallazgo 286 (regla 8): al abrir la app se borran las ubicaciones guardadas de hace más de un
     * día, haya o no internet. Antes solo se borraban en el turno o cuando el servidor respondía.
     * Fuera del hilo de la pantalla. No se toma ninguna ubicación.
     */
    private fun limpiarUbicacionesVencidas() {
        alcance.launch(Dispatchers.IO) {
            try {
                EnvioDeUbicaciones.quitarVencidas(contexto, ColaUbicaciones.de(contexto))
            } catch (e: RuntimeException) {
                // Es solo una limpieza: si el celular no deja, la hace el trabajo de cada día.
            }
        }
    }

    /** Solo en la versión de depuración (D233). */
    fun cambiarServidor() {
        if (!servidorEditable) return
        mensaje = null
        pantalla = Pantalla.Servidor
    }

    fun guardarServidor(texto: String) {
        if (!servidorEditable) return
        val base = when (val d = Validacion.direccionServidor(texto, redLocalPermitida = modoPruebas)) {
            is Validacion.Direccion.Invalida -> {
                mostrarError(d.motivo)
                return
            }
            is Validacion.Direccion.Valida -> d.base
        }
        if (ocupado) return
        tarea = Tarea.SERVIDOR
        mensaje = null
        alcance.launch {
            try {
                when (val r = pedir { Api(base, null).get(RUTA_VERSION) }) {
                    is Api.Respuesta.Bien ->
                        if (r.cuerpo.has("minima")) {
                            almacen.servidor = base
                            mensaje = Mensaje("Conexión correcta con $base.", esError = false)
                            arrancar()
                        } else {
                            mostrarError("En esa dirección responde algo, pero no es el sistema CECOM.")
                        }
                    is Api.Respuesta.Rechazo ->
                        mostrarError("En esa dirección responde algo, pero no es el sistema CECOM (código ${r.estado}).")
                    is Api.Respuesta.SinConexion ->
                        mostrarError(
                            "No hay respuesta en $base. Revisa la dirección, que el celular esté en el " +
                                "mismo Wi-Fi que la PC y que el modo Wi-Fi esté encendido en la PC.",
                        )
                }
            } finally {
                tarea = null
            }
        }
    }

    // ------------------------------------------------------------------ activación

    fun activar(dniEscrito: String, codigoEscrito: String) {
        val dni = Validacion.dni(dniEscrito)
        val codigo = Validacion.codigo(codigoEscrito)
        if (dni == null || codigo == null) {
            mostrarError("Revisa el DNI (8 números) o el carnet de extranjería (9 a 12 números) y el código (8 letras y números).")
            return
        }
        val base = servidor ?: return
        if (ocupado) return
        tarea = Tarea.ACTIVAR
        mensaje = null
        alcance.launch {
            try {
                val celular = JSONObject()
                    .put("modelo", modeloDelCelular())
                    .put("android", Build.VERSION.RELEASE ?: "")
                    .put("app", BuildConfig.VERSION_NAME)
                val cuerpo = JSONObject().put("dni", dni).put("codigo", codigo).put("celular", celular)
                when (val r = pedir { Api(base, null).post(RUTA_ACTIVAR, cuerpo) }) {
                    is Api.Respuesta.Bien -> {
                        val secreto = r.cuerpo.optString("secreto", "")
                        if (!Validacion.pareceSecreto(secreto)) {
                            mostrarError("El servidor respondió algo inesperado. Intenta de nuevo.")
                        } else if (!almacen.guardarSesion(
                                secreto,
                                r.cuerpo.optString("nombres", ""),
                                r.cuerpo.optString("apellidos", ""),
                            )
                        ) {
                            mostrarError("No se pudo guardar el registro de forma segura en este celular.")
                        } else {
                            mensaje = Mensaje("Listo: este celular quedó registrado a tu nombre.", esError = false)
                            cargarInicio(trasActivar = true)
                        }
                    }
                    is Api.Respuesta.Rechazo ->
                        mostrarError(r.mensaje.ifBlank { "No se pudo activar (código ${r.estado})." })
                    is Api.Respuesta.SinConexion -> mostrarError(textoSinConexion(base))
                }
            } finally {
                tarea = null
            }
        }
    }

    // ------------------------------------------------------------------ inicio

    fun recargar() {
        if (ocupado) return
        tarea = Tarea.ACTUALIZAR
        alcance.launch {
            try {
                cargarInicio(trasActivar = false)
            } finally {
                tarea = null
            }
        }
    }

    /** Vuelve a leer el inicio sin mostrar errores de conexión (la pantalla se actualiza sola). */
    fun refrescar() {
        if (ocupado || inicio == null || pantalla != Pantalla.Inicio) return
        alcance.launch { cargarInicio(trasActivar = false, silencioso = true) }
    }

    /**
     * @param alAbrir si es la lectura de cuando se abre la app ([arrancar]): solo ahí se puede dar el
     *     registro por perdido si no se logra leer (hallazgos 231 y 254)
     */
    private suspend fun cargarInicio(trasActivar: Boolean, silencioso: Boolean = false, alAbrir: Boolean = false) {
        val base = servidor ?: return
        // Fuera del hilo de la pantalla: si el almacén de llaves falla, se reintenta con pausas.
        val secreto = when (val leido = withContext(Dispatchers.IO) { almacen.leerSecreto() }) {
            is Almacen.Lectura.Listo -> {
                if (almacen.aperturasSinLeer != 0) almacen.aperturasSinLeer = 0
                leido.secreto
            }
            // Ya no hay sesión guardada: la borró el envío del turno porque el servidor no
            // reconoció el celular. Vale el mensaje de siempre («ya no está registrado»).
            Almacen.Lectura.SinSesion -> {
                perderRegistro(null)
                return
            }
            Almacen.Lectura.Perdido, Almacen.Lectura.NoSePudoAhora -> {
                registroSinLeer(perdido = leido == Almacen.Lectura.Perdido, alAbrir = alAbrir, silencioso = silencioso)
                return
            }
        }
        when (val r = pedir { Api(base, secreto).get(RUTA_INICIO) }) {
            is Api.Respuesta.Bien -> {
                val datos = Modelos.inicio(r.cuerpo)
                if (datos == null) {
                    mostrarSinConexion("El servidor envió datos que esta versión de la app no entiende.", silencioso)
                    return
                }
                val turnoAnterior = claveTurno()
                inicio = datos
                // Hallazgo 293: con dos turnos seguidos el envío no se detiene entre uno y otro, y la
                // tarjeta «Llegada validada» del primero quedaba encima del botón del segundo.
                // Si la del turno nuevo ya está registrada, esa tarjeta es la suya: se queda.
                val esDelAnterior = turnoAnterior != null && turnoAnterior != claveTurno() && datos.turno?.llegada != "REGISTRADA"
                if (esDelAnterior) ServicioTurno.olvidarLlegada()
                // El turno en memoria vuelve a ser el que el servidor dice ahora: si antes él había
                // terminado el envío, esa marca ya no vale (segunda revisión, sobre el hallazgo 233).
                ServicioTurno.olvidarCorte()
                val relojInterno = SystemClock.elapsedRealtime()
                reloj = RelojServidor(datos.ahora, relojInterno)
                almacen.guardarRelojServidor(datos.ahora.toEpochMilli(), relojInterno, Celular.arranque(contexto))
                // Lo que el agente está escribiendo o leyendo no se interrumpe (F2.4), y la emergencia
                // va antes que el aviso pendiente y que la revisión (hallazgo 242): ver [Navegacion].
                fun destino() = Navegacion.trasLeerInicio(
                    actual = vista(pantalla),
                    versionVieja = datos.versionMinima > BuildConfig.VERSION_CODE,
                    avisoPendiente = RespuestaAviso.mostrarSolo(datos.aviso?.respuesta),
                    faltaRevision = trasActivar || !almacen.revisionVista,
                    // Hallazgo 293: el «Llegada validada» de ayer no tapa el botón de hoy.
                    resultadoViejo = Navegacion.resultadoDeOtroTurno(vista(pantalla), turnoDelResultado(pantalla), claveTurno(), ahoraMs(), ocupado),
                )
                // Hallazgo 244: si la app se acaba de abrir y quedó anotada una ocurrencia a medio
                // escribir (Android cerró la app con la cámara delante), se retoma en vez de ir al inicio.
                val retomada = Borradores.tocaRetomar(
                    // Hallazgo 294: o desde «Sin conexión», si volvió la señal y la app conectó sola.
                    veniaDeCargando = Navegacion.abriendo(vista(pantalla)),
                    vaAlInicio = destino() == Navegacion.Destino.INICIO,
                    escribiendoOtra = borradorUuid != null,
                ) && retomarBorrador(datos.fotosMax)
                if (!retomada) {
                    // Se decide aquí, con la pantalla de este momento (no con la de antes de mirar el borrador).
                    pantalla = when (destino()) {
                        Navegacion.Destino.ACTUALIZAR -> Pantalla.Actualizar(datos.versionMinima)
                        Navegacion.Destino.AVISO -> Pantalla.Aviso
                        Navegacion.Destino.REVISION -> Pantalla.Revision
                        Navegacion.Destino.INICIO -> Pantalla.Inicio
                        Navegacion.Destino.LA_MISMA -> pantalla
                    }
                }
                if (pantalla is Pantalla.Actualizar) {
                    // Una versión que el servidor ya no acepta no sigue enviando.
                    ServicioTurno.detener(contexto)
                    Alarmas.cancelarTodo(contexto)
                } else {
                    revisarTurno(avisar = false, recienLeido = true)
                    prepararAlarmas(datos)
                    enviarReportesGuardados(base, secreto)
                    enviarGuardados(base, secreto)
                }
            }
            is Api.Respuesta.Rechazo -> {
                if (!silencioso || r.estado == 401) manejarRechazo(r)
                empezarConLoQueSeSabe(r.estado)
            }
            is Api.Respuesta.SinConexion -> {
                if (inicio == null) {
                    mostrarSinConexion(textoSinConexion(base), silencioso)
                } else if (!silencioso) {
                    mostrarError(textoSinConexion(base))
                }
                empezarConLoQueSeSabe(null)
            }
        }
    }

    /**
     * Hallazgo 233: el servidor no respondió (sin señal, o un error suyo) y la app ya tiene en
     * memoria el turno que él mismo le dio. Si con su hora ya toca enviar la ubicación y el envío no
     * está funcionando, se empieza solo: antes había que tocar «Empezar a enviar mi ubicación», y
     * quien llegaba a una sede sin datos no guardaba nada para enviar después. Son los mismos datos
     * que usa ese botón (regla 8: el turno lo dio el servidor y el envío se detiene solo al terminar).
     *
     * Segunda revisión de la auditoría: no si el servidor ya había terminado el envío después de dar
     * ese turno ([ServicioTurno.cortadoPorServidor]): por ejemplo, el agente entregó su puesto a su
     * relevo y abre la app sin señal antes de la hora de fin. Ahí queda el botón, como antes.
     *
     * @param estadoHttp lo que respondió el servidor; null si no hubo respuesta
     */
    private fun empezarConLoQueSeSabe(estadoHttp: Int?) {
        val empieza = Botones.empezarSinRespuesta(
            estadoHttp = estadoHttp,
            turnoActivo = turnoActivo(),
            envioActivo = ServicioTurno.activo,
            servidorCorto = ServicioTurno.cortadoPorServidor,
        )
        // Hallazgo 295: sin el permiso preciso no hay nada que empezar. Y sin respuesta del servidor
        // tampoco se le avisa: ese intento se perdería y el siguiente recién sale a los 10 minutos.
        if (empieza && Celular.tienePrecisa(contexto)) revisarTurno(avisar = false)
    }

    /**
     * Pone la pantalla «Sin conexión» porque una lectura del servidor falló. Hallazgo 230: nunca
     * mientras el agente está en su emergencia (al terminar de enviarla se lee el inicio, y con mala
     * señal esa lectura lo sacaba de la pantalla «Recibida»). Hallazgo 234: tampoco si es una lectura
     * que la app hizo sola mientras él escribe o mira otra cosa. Ver [Navegacion.pasaASinConexion].
     */
    private fun mostrarSinConexion(texto: String, silencioso: Boolean = false) {
        if (Navegacion.pasaASinConexion(vista(pantalla), silencioso)) pantalla = Pantalla.SinConexion(texto)
    }

    /** El nombre de la pantalla para las reglas de [Navegacion], que no conocen Android. */
    private fun vista(p: Pantalla): Navegacion.Vista = when (p) {
        Pantalla.Cargando -> Navegacion.Vista.CARGANDO
        Pantalla.Servidor -> Navegacion.Vista.SERVIDOR
        is Pantalla.SinConexion -> Navegacion.Vista.SIN_CONEXION
        is Pantalla.Actualizar -> Navegacion.Vista.ACTUALIZAR
        Pantalla.Activar -> Navegacion.Vista.ACTIVAR
        Pantalla.Aviso -> Navegacion.Vista.AVISO
        Pantalla.Revision -> Navegacion.Vista.REVISION
        Pantalla.Inicio -> Navegacion.Vista.INICIO
        is Pantalla.Llegada -> Navegacion.Vista.LLEGADA
        is Pantalla.RelevoEquipos -> Navegacion.Vista.EQUIPOS
        is Pantalla.Reporte -> Navegacion.Vista.REPORTE
        is Pantalla.NoAsistire -> Navegacion.Vista.NO_ASISTIRE
        Pantalla.Ocurrencia -> Navegacion.Vista.OCURRENCIA
        Pantalla.Emergencia -> Navegacion.Vista.EMERGENCIA
        Pantalla.EmergenciaEnviada -> Navegacion.Vista.EMERGENCIA_ENVIADA
        Pantalla.Semana -> Navegacion.Vista.SEMANA
        Pantalla.Horas -> Navegacion.Vista.HORAS
    }

    /** Hallazgo 293: de qué turno es el resultado que está a la vista; null en las demás pantallas. */
    private fun turnoDelResultado(p: Pantalla): Navegacion.DelTurno? = when (p) {
        is Pantalla.Llegada -> p.turno
        is Pantalla.Reporte -> p.turno
        else -> null
    }

    /**
     * Hallazgo 230: si la pantalla «Sin conexión» muestra el botón EMERGENCIA. La emergencia no
     * necesita los datos del inicio: queda guardada y se sigue intentando sola.
     */
    fun emergenciaSinConexion(): Boolean = Navegacion.emergenciaSinConexion(almacen.tieneSesion(), servidor != null)

    // ------------------------------------------------------------------ turno (F2.2)

    /**
     * Si es momento de enviar la ubicación (regla 8): el aviso aceptado y el turno en curso, el que
     * empieza dentro de 10 minutos o uno al que ya llegó (con la hora del servidor; ver
     * [Horas.deServicio]). Un doble turno sin marcar, no: todavía no se sabe si se queda (D273).
     */
    fun turnoActivo(): Boolean {
        val datos = inicio ?: return false
        if (datos.aviso?.respuesta != "ACEPTO") return false
        val t = datos.turno ?: return false
        if (Horas.doblePorMarcar(t)) return false
        return Horas.deServicio(horaServidor() ?: datos.ahora, t.inicio, t.fin, t.llegada)
    }

    /**
     * Si ya puede marcar su llegada antes de que empiece el envío del turno (D265): el aviso
     * aceptado y el servidor lo abrió (desde una hora antes; ver [Horas.llegadaTemprana]). El doble
     * turno autorizado se marca igual, con una sola ubicación al tocar, hasta que terminen sus horas (D273).
     */
    fun llegadaTemprana(): Boolean {
        val datos = inicio ?: return false
        if (datos.aviso?.respuesta != "ACEPTO") return false
        val t = datos.turno ?: return false
        val ahora = horaServidor() ?: datos.ahora
        if (Horas.doblePorMarcar(t)) return ahora.isBefore(t.fin)
        return Horas.llegadaTemprana(ahora, t.inicio, t.llegada)
    }

    fun ubicacionPermitida(): Boolean = Celular.tienePrecisa(contexto)

    private fun claveTurno(): String? = inicio?.turno?.let { Horas.clave(it) }

    /** D289: cambia cuando el agente empieza un turno, para que la pantalla lo note enseguida. */
    private var empezados by mutableIntStateOf(0)

    /**
     * D289: el agente empieza este turno: tocó «Empezar mi turno», «Reportar mi llegada» o «Enviar mi
     * reporte». Queda guardado: si el celular se reinicia o Android cierra la app, al abrirla el envío
     * de este mismo turno continúa solo.
     */
    private fun anotarEmpezado() {
        val clave = claveTurno() ?: return
        if (almacen.turnoEmpezado == clave) return
        almacen.turnoEmpezado = clave
        empezados++
    }

    /**
     * D289: si va el botón grande «Empezar mi turno»: ya es hora ([turnoActivo]) y el agente todavía no
     * empezó este turno. Sin el permiso de ubicación va primero el permiso.
     */
    fun faltaEmpezarTurno(): Boolean {
        val sinEmpezar = empezados >= 0 && !Botones.turnoEmpezado(almacen.turnoEmpezado, claveTurno())
        return sinEmpezar && !ServicioTurno.activo && turnoActivo() && ubicacionPermitida()
    }

    /** Hallazgo 293: el turno de este momento y hasta cuándo vale un resultado suyo. */
    private fun esteTurno() = Navegacion.DelTurno(
        claveTurno(),
        Navegacion.vence(listOf(almacen.finTurnoMs, inicio?.turno?.fin?.toEpochMilli() ?: 0L), ahoraMs()),
    )

    /** La hora del servidor contada con el reloj interno; si no se conoce, la del celular. */
    private fun ahoraMs(): Long = horaServidor()?.toEpochMilli() ?: System.currentTimeMillis()

    /**
     * Si se muestra «Reportar mi llegada»: el servidor dice que tiene un puesto al que llegar y que
     * todavía no llegó (cuando ya llegó, el botón desaparece).
     */
    fun llegadaPendiente(enEspera: Boolean): Boolean =
        turnoActivo() && Botones.reportarLlegada(inicio?.turno?.llegada, enEspera)

    /** Si falta el relevo de equipos: el servidor dice que ya llegó y que falta registrarlo. */
    fun equiposPendientes(): Boolean {
        val clave = claveTurno() ?: return false
        val turno = inicio?.turno ?: return false
        return turnoActivo() && Botones.relevoEquipos(turno.equiposPendientes, almacen.equiposEnviados(clave))
    }

    /**
     * El agente toca «Empezar mi turno» (D289) o, con el turno ya empezado, «Empezar a enviar mi
     * ubicación» (por ejemplo, si Android no dejó arrancar el envío).
     */
    fun empezarEnvio() {
        mensaje = null
        anotarEmpezado()
        revisarTurno(avisar = true)
    }

    /**
     * Empieza el envío si toca, o lo detiene si el agente no aceptó el aviso. Con la app oculta no
     * empieza (hallazgo 280), salvo en Android 10 o anterior: ver [Botones.puedeEmpezarEnvio].
     *
     * D289: solo si el agente ya empezó este turno ([anotarEmpezado]). Si no, se le avisa hasta que toque
     * «Empezar mi turno»; mientras tanto, el centro de control lo ve pendiente y sin ubicación.
     */
    private fun revisarTurno(avisar: Boolean, recienLeido: Boolean = false) {
        val datos = inicio ?: return
        // D273: ya lo marcó, se lo retiraron o terminaron sus horas: ese aviso ya no es cierto.
        if (!Horas.doblePorMarcar(datos.turno)) Avisos.quitarDobleTurno(contexto)
        when (datos.aviso?.respuesta) {
            "ACEPTO" -> Unit
            // No acepta: se detiene y se borra lo que quedaba por enviar (regla 8).
            "NO_ACEPTO" -> {
                // Si después acepta en este mismo turno, lo empieza otra vez él (D289).
                almacen.turnoEmpezado = null
                ServicioTurno.detenerYBorrar(contexto)
                return
            }
            // Falta responder un aviso nuevo (o no hay aviso): se detiene hasta que responda.
            else -> {
                ServicioTurno.detener(contexto)
                Vigia.cancelarRecordatorio(contexto)
                return
            }
        }
        if (!turnoActivo()) {
            // El servidor acaba de responder sin un turno en servicio y el envío no está funcionando:
            // no hay nada que continuar. Se olvida el fin guardado para que el vigía no repita «Tu
            // turno sigue» cada 5 minutos sin poder reanudar nada (puesto ya entregado, hallazgo 279; el
            // doble turno en curso ya viene en la respuesta, hallazgo 301). Solo con datos recién
            // leídos: con los de memoria, que pueden ser viejos, no se borra nada.
            if (recienLeido && !ServicioTurno.activo) almacen.finTurnoMs = 0L
            // Fuera del turno el vigía ya no se repite: si la app sigue oculta hasta el próximo, ahí se
            // programa otra vez (hallazgo 280).
            vigiaTrasOcultarse = false
            recordarProximo(datos)
            return
        }
        datos.turno?.let { almacen.finTurnoMs = it.fin.toEpochMilli() }
        // D289: el envío que ya funciona lo empezó el agente (por ejemplo, dos turnos seguidos).
        if (ServicioTurno.activo) anotarEmpezado()
        val falta = !Botones.turnoEmpezado(almacen.turnoEmpezado, claveTurno())
        almacen.faltaEmpezar = falta
        if (ServicioTurno.activo) {
            // Hallazgo 280: si la app acaba de volver a la vista, se repite el arranque (una vez por
            // cada vuelta). Android mira de nuevo si el envío puede usar la ubicación, ahora con la
            // app delante, y así se recupera uno que hubiera quedado sin ella.
            val repetido = acabaDeVolver && ServicioTurno.iniciar(contexto)
            acabaDeVolver = false
            // Si no tocaba o Android no lo dejó, lo de siempre: una vuelta ahora (por ejemplo, un
            // retén al que acaban de enviar). El arranque repetido ya pide la suya.
            if (!repetido) ServicioTurno.despertar()
            return
        }
        if (!Celular.tienePrecisa(contexto)) {
            if (avisar) mostrarError("Falta el permiso de ubicación precisa: actívalo en «Revisión del celular».")
            avisarQueFaltaElPermiso()
            return
        }
        if (falta) {
            // D289: el vigía le repite que toque «Empezar mi turno», también si cierra la app sin tocarlo.
            if (!vigiaTrasOcultarse) {
                vigiaTrasOcultarse = true
                Vigia.programar(contexto)
            }
            return
        }
        if (!Botones.puedeEmpezarEnvio(aLaVista, Build.VERSION.SDK_INT)) {
            // Hallazgo 280: la app está oculta (el inicio se sigue leyendo cada 90 segundos). No se
            // arranca: el recordatorio y el vigía le piden al agente que la abra. El vigía se programa
            // una sola vez por turno mientras siga oculta; si no, cada intento lo aplazaría.
            if (!vigiaTrasOcultarse) {
                vigiaTrasOcultarse = true
                Vigia.programar(contexto)
            }
            return
        }
        if (!ServicioTurno.iniciar(contexto)) {
            // Por ejemplo, la app dejó de estar a la vista justo antes: el vigía le avisará al agente.
            Vigia.programar(contexto)
            if (avisar) mostrarError("No se pudo empezar el envío de tu ubicación. Cierra la app y vuelve a abrirla.")
        }
    }

    /** Hallazgo 295: el último permiso que se le avisó al servidor que falta, y cuándo (reloj interno). */
    private var permisoAvisado: String? = null
    private var permisoAvisadoMs = 0L

    /**
     * Hallazgo 295: falta el permiso de ubicación precisa y el envío del turno no puede empezar. Antes
     * el servidor no se enteraba. Ahora se le manda SOLO el estado del celular, que dice qué permiso
     * tiene. No se toma, no se guarda y no se envía ninguna ubicación (regla 8). Solo lo llama
     * [revisarTurno], con el aviso aceptado y el turno en curso. Sin martillar: ver
     * [Envios.tocaAvisarPermiso].
     */
    private fun avisarQueFaltaElPermiso() {
        val base = servidor ?: return
        val permiso = Celular.permiso(contexto)
        val ahora = SystemClock.elapsedRealtime()
        if (!Envios.tocaAvisarPermiso(permiso, permisoAvisado, ahora - permisoAvisadoMs)) return
        permisoAvisado = permiso
        permisoAvisadoMs = ahora
        alcance.launch {
            val salida = withContext(Dispatchers.IO) {
                (almacen.leerSecreto() as? Almacen.Lectura.Listo)?.let {
                    EnvioDeUbicaciones.enviarSoloEstado(contexto, base, it.secreto)
                }
            }
            // Si no llegó (mala señal, servidor ocupado), se intenta en la siguiente lectura del inicio.
            if (salida !is EnvioDeUbicaciones.Salida.Bien) permisoAvisado = null
            if (salida == EnvioDeUbicaciones.Salida.SinRegistro) perderRegistro(null)
        }
    }

    /**
     * Programa el recordatorio de 9 minutos antes del próximo turno (contado con la hora del
     * servidor), cuando la app ya puede empezar el envío. Si ya no hay un turno próximo, lo quita.
     * Hallazgo 252: la regla es una sola y vive en [Refresco.recordarTurno], que también usan el
     * refresco de cada hora y el de después de reiniciar el celular.
     */
    private fun recordarProximo(datos: Inicio) {
        Refresco.recordarTurno(contexto, datos, horaServidor() ?: datos.ahora)
    }

    /**
     * «Reportar mi llegada»: primero toma y envía una ubicación de este momento; después el servidor
     * decide con sus reglas y su hora (D164). La app nunca decide si el agente llegó.
     */
    fun reportarLlegada() {
        val base = servidor ?: return
        val secreto = secretoParaSeguir() ?: return
        if (ocupado) return
        val antesDeHora = llegadaTemprana()
        if (antesDeHora && !Celular.tienePrecisa(contexto)) {
            mostrarError("Falta el permiso de ubicación precisa: actívalo en «Revisión del celular».")
            return
        }
        tarea = Tarea.LLEGADA
        mensaje = null
        anotarEmpezado()
        alcance.launch {
            try {
                // Hallazgo 228: se anota si el celular consiguió una ubicación de este momento. Se le
                // pregunta al servidor igual (él decide, regla 1), pero si responde «fuera» el
                // agente tiene que saber que midió con una ubicación anterior.
                val (r, huboNueva) = if (antesDeHora) {
                    pedirLlegadaAntesDeHora(base, secreto)
                } else {
                    if (!ServicioTurno.activo) {
                        // Si el envío no estaba funcionando, se empieza (la app está a la vista).
                        revisarTurno(avisar = true)
                        withTimeoutOrNull(ESPERA_INICIO_MS) { while (!ServicioTurno.activo) delay(200) }
                    }
                    val nueva = ServicioTurno.enviarAhora(ESPERA_UBICACION_MS)
                    Pair(pedir { Api(base, secreto).post(RUTA_LLEGADA, JSONObject()) }, nueva)
                }
                when (r) {
                    is Api.Respuesta.Bien -> {
                        val resultado = (
                            Modelos.llegada(r.cuerpo)
                                ?: ResultadoLlegada("RESPUESTA_INVALIDA", "El servidor respondió algo que la app no entiende.", null)
                            ).let { it.copy(mensaje = Textos.mensajeLlegada(it.codigo, it.mensaje, huboNueva)) }
                        if (resultado.codigo == "DENTRO") ServicioTurno.olvidarLlegada()
                        pantalla = Pantalla.Llegada(resultado, esteTurno())
                        // La tarjeta del turno debe decir ya que la llegada quedó registrada.
                        if (resultado.codigo == "DENTRO" || resultado.codigo == "YA_VALIDADO") {
                            cargarInicio(trasActivar = false, silencioso = true)
                        }
                    }
                    is Api.Respuesta.Rechazo -> when {
                        r.estado == 401 -> perderRegistro(r.mensaje.ifBlank { null })
                        r.codigo == "AVISO_PENDIENTE" -> {
                            mostrarError(r.mensaje)
                            pantalla = Pantalla.Aviso
                        }
                        // Hallazgo 241: si el servidor solo estaba ocupado o caído (429, 500 o
                        // más), la pantalla ofrece «Intentar de nuevo»; antes no había cómo reintentar.
                        else -> pantalla = Pantalla.Llegada(
                            ResultadoLlegada(
                                Textos.codigoLlegadaRechazada(r.estado, r.codigo),
                                Textos.mensajeLlegadaRechazada(r.estado, r.mensaje),
                                null,
                            ),
                            esteTurno(),
                        )
                    }
                    is Api.Respuesta.SinConexion -> pantalla = Pantalla.Llegada(
                        ResultadoLlegada(
                            "SIN_CONEXION",
                            textoSinConexion(base) +
                                if (antesDeHora) {
                                    " Tu llegada todavía no quedó registrada: cuando tengas señal, vuelve a " +
                                        "tocar «Reportar mi llegada»."
                                } else {
                                    " Tus ubicaciones quedan guardadas y se envían " +
                                        "solas al volver la señal. Después vuelve a tocar «Reportar mi llegada»."
                                },
                            null,
                        ),
                        esteTurno(),
                    )
                }
            } finally {
                tarea = null
            }
        }
    }

    /**
     * La llegada antes de que empiece el envío del turno (D265): se toma una sola ubicación, la de
     * este momento, y se envía. Si con ella el servidor validó la llegada, esa es la respuesta; si
     * no, se le pregunta qué falta, como siempre. Sin señal no se guarda nada: se vuelve a tocar.
     *
     * @return la respuesta del servidor y si el celular consiguió una ubicación de después de tocar
     *     (hallazgos 228 y 289: una que ya tenía de antes se envía igual, pero no cuenta como nueva)
     */
    private suspend fun pedirLlegadaAntesDeHora(base: String, secreto: String): Pair<Api.Respuesta, Boolean> {
        val toma = UbicacionDeLlegada.tomar(contexto, ESPERA_UBICACION_MS)
        val huboNueva = toma?.esNueva == true
        if (toma != null) {
            val envio = pedir {
                val relojAhora = SystemClock.elapsedRealtime()
                val arranque = Celular.arranque(contexto)
                val cuerpo = Modelos.cuerpoLecturas(
                    listOf(toma.ubicacion),
                    { Cola.edadMs(it, relojAhora, arranque) },
                    Celular.estado(contexto),
                )
                Api(base, secreto).post(RUTA_LECTURAS, cuerpo)
            }
            if (envio !is Api.Respuesta.Bien) return Pair(envio, huboNueva)
            envio.cuerpo.optJSONObject("llegada")?.let { return Pair(Api.Respuesta.Bien(it), huboNueva) }
        }
        return Pair(pedir { Api(base, secreto).post(RUTA_LLEGADA, JSONObject()) }, huboNueva)
    }

    fun abrirEquipos() {
        mensaje = null
        pantalla = Pantalla.RelevoEquipos(UUID.randomUUID().toString())
    }

    /** Envía el relevo de equipos (D51, D70). Lo no marcado queda como faltante; el relevo sigue. */
    fun enviarEquipos(uuid: String, recibidos: Set<String>, arma: Boolean, armaRecibidos: Set<String>, comentario: String) {
        val base = servidor ?: return
        val secreto = secretoParaSeguir() ?: return
        if (ocupado) return
        tarea = Tarea.EQUIPOS
        mensaje = null
        alcance.launch {
            try {
                val cuerpo = Modelos.cuerpoEquipos(
                    uuid,
                    Equipos.marcados(Equipos.EQUIPOS, recibidos),
                    arma,
                    Equipos.marcados(Equipos.DEL_ARMA, armaRecibidos),
                    comentario,
                    Instant.now(),
                )
                when (val r = pedir { Api(base, secreto).post(RUTA_EQUIPOS, cuerpo) }) {
                    is Api.Respuesta.Bien -> {
                        claveTurno()?.let { almacen.anotarEquipos(it) }
                        val registro = Modelos.equipos(r.cuerpo)
                        mensaje = Mensaje(registro?.mensaje?.ifBlank { null } ?: "Relevo de equipos registrado.", esError = false)
                        pantalla = Pantalla.Inicio
                        cargarInicio(trasActivar = false, silencioso = true)
                    }
                    is Api.Respuesta.Rechazo ->
                        if (r.estado == 401) {
                            perderRegistro(r.mensaje.ifBlank { null })
                        } else {
                            mostrarError(r.mensaje.ifBlank { "No se pudo registrar (código ${r.estado})." })
                        }
                    is Api.Respuesta.SinConexion ->
                        mostrarError(
                            textoSinConexion(base) + " Tu relevo de equipos no se envió: vuelve a tocar " +
                                "«Enviar» cuando tengas señal (no se registrará dos veces).",
                        )
                }
            } finally {
                tarea = null
            }
        }
    }

    // ------------------------------------------------------------------ reportes y asistencia (F2.3)

    /**
     * La ronda abierta ahora que le toca (lo dijo el servidor), con su cierre: también una de las
     * próximas que se abrió con la app a la vista. null si no hay ninguna.
     */
    fun rondaAbierta(ahora: Instant? = horaServidor()): RondaAbierta? {
        val r = inicio?.reportes ?: return null
        if (ahora == null) return null
        r.abierta?.let { if (!ahora.isBefore(it.hora) && ahora.isBefore(it.cierra)) return it }
        val tolerancia = Duration.ofMinutes(r.toleranciaMin.toLong())
        return r.proximas.firstOrNull { !ahora.isBefore(it) && ahora.isBefore(it.plus(tolerancia)) }
            ?.let { RondaAbierta(it, it.plus(tolerancia), hecha = false) }
    }

    /** Hallazgo 239: si el reporte de esa ronda sigue guardado en el celular, sin llegar al servidor. */
    fun reporteGuardadoSinEnviar(ronda: RondaAbierta): Boolean =
        EnvioDeReportes.hayPendienteDeRonda(contexto, ronda.hora.toEpochMilli())

    /**
     * Lo que la tarjeta de la ronda dice del reporte: falta, guardado o enviado. Hallazgo 239:
     * antes bastaba con que el servidor lo dijera o con que este celular hubiera marcado la ronda
     * como hecha, y eso también pasa cuando el reporte solo quedó guardado (sin señal). Ahora
     * «enviado» no se dice mientras el reporte siga en el celular. Ver [Textos.ronda].
     */
    fun estadoDeLaRonda(ronda: RondaAbierta): Textos.Ronda = Textos.ronda(
        hechaSegunServidor = ronda.hecha,
        marcadaEnElCelular = Alarmas.rondaHecha(contexto, ronda.hora.toEpochMilli()),
        guardadoSinEnviar = reporteGuardadoSinEnviar(ronda),
    )

    /** La próxima ronda que le toca, para decirle a qué hora sonará. */
    fun proximaRonda(ahora: Instant? = horaServidor()): Instant? {
        if (ahora == null) return null
        return inicio?.reportes?.proximas?.firstOrNull { it.isAfter(ahora) }
    }

    /**
     * El agente tocó «Enviar mi reporte». Como con la llegada, primero se envía una ubicación de
     * ese momento: el servidor decide con ella y con su hora (regla 1). Sin señal, se guarda con la
     * hora en que lo hizo y se envía solo después (D198).
     */
    fun enviarReporte() {
        val base = servidor ?: return
        val secreto = secretoParaSeguir() ?: return
        val abierta = rondaAbierta()
        val ronda = when (Botones.alEnviarReporte(ocupado, hayRondaAbierta = abierta != null)) {
            Botones.AlEnviarReporte.ENVIAR -> abierta ?: return
            // Hallazgos 235 y 240: antes el botón no hacía nada y el agente no sabía por qué. Ahora
            // se le dice que la ronda cerró y qué hacer, y vuelve al inicio: en la pantalla del
            // resultado el botón «Intentar de nuevo» ya no sirve. Primero se vuelve y después va
            // el mensaje, porque volver al inicio limpia el mensaje anterior.
            Botones.AlEnviarReporte.AVISAR_QUE_CERRO -> {
                irAlInicio()
                mostrarError(Textos.RONDA_CERRADA)
                return
            }
            Botones.AlEnviarReporte.NADA -> return
        }
        tarea = Tarea.REPORTE
        mensaje = null
        anotarEmpezado()
        Alarmas.callar(contexto)
        alcance.launch {
            try {
                if (!ServicioTurno.activo) {
                    // Si el envío no estaba funcionando, se empieza (la app está a la vista).
                    revisarTurno(avisar = true)
                    withTimeoutOrNull(ESPERA_INICIO_MS) { while (!ServicioTurno.activo) delay(200) }
                }
                // D244: se dice en pantalla qué se está haciendo y cuánto falta. Si la ubicación
                // del GPS ya es de este momento, no se espera otra.
                val espera = ServicioTurno.esperaDelReporte(ESPERA_UBICACION_MS)
                val cuenta = if (espera > 0) {
                    val desde = SystemClock.elapsedRealtime()
                    launch {
                        while (true) {
                            val faltan = Cola.segundosQueFaltan(espera, SystemClock.elapsedRealtime() - desde)
                            pasoReporte = if (faltan > 0) {
                                "Buscando tu ubicación… puede tardar hasta $faltan segundos. No cierres la app."
                            } else {
                                "Enviando tu ubicación… No cierres la app."
                            }
                            delay(500)
                        }
                    }
                } else {
                    null
                }
                if (cuenta == null) pasoReporte = "Enviando tu ubicación… No cierres la app."
                try {
                    ServicioTurno.enviarAhora(espera)
                } finally {
                    cuenta?.cancel()
                }
                pasoReporte = "Enviando tu reporte… No cierres la app."
                val uuid = UUID.randomUUID().toString()
                val hecho = SystemClock.elapsedRealtime()
                val horaCelular = Instant.now()
                // D244: queda guardado desde ya. Si el agente cierra la app antes de la respuesta,
                // el reporte sale solo en el siguiente envío (el servidor no lo registra dos veces).
                // Hallazgo 232: fuera del hilo de la pantalla (escribe en el celular y usa el candado
                // de los reportes guardados); antes la pantalla podía quedarse congelada aquí.
                withContext(Dispatchers.IO) {
                    EnvioDeReportes.guardar(contexto, uuid, horaCelular, hecho, ronda.hora.toEpochMilli())
                }
                val respuesta = pedir {
                    Api(base, secreto).post(
                        RUTA_REPORTES,
                        Modelos.cuerpoReporte(uuid, horaCelular, SystemClock.elapsedRealtime() - hecho),
                    )
                }
                when (respuesta) {
                    is Api.Respuesta.Bien -> {
                        withContext(Dispatchers.IO) { EnvioDeReportes.quitar(contexto, uuid) }
                        val resultado = Modelos.resultadoReporte(respuesta.cuerpo)
                            ?: ResultadoReporte("RESPUESTA_INVALIDA", false, "El servidor respondió algo que la app no entiende.", null, null)
                        if (resultado.aceptado) Alarmas.marcarRondaHecha(contexto, ronda.hora.toEpochMilli())
                        resultado.reportes?.let { Alarmas.guardarRondas(contexto, it, inicio?.turno?.fin) }
                        pantalla = Pantalla.Reporte(resultado, esteTurno())
                        cargarInicio(trasActivar = false, silencioso = true)
                    }
                    is Api.Respuesta.Rechazo -> if (Envios.seReintenta(respuesta.estado)) {
                        // Hallazgo 235: el servidor estaba ocupado, caído o reiniciando (429, 502,
                        // 503…): no decidió nada sobre el reporte. Antes se borraba el guardado y, si
                        // el agente no reintentaba antes del cierre, la ronda quedaba sin reporte
                        // aunque tocó a tiempo. Ahora sigue guardado, con su hora real (regla 4), y
                        // se envía solo, como cuando no hay señal (el servidor no lo registra dos veces).
                        Alarmas.marcarRondaHecha(contexto, ronda.hora.toEpochMilli())
                        TrabajoRefresco.enviarCuandoHayaRed(contexto)
                        pantalla = Pantalla.Reporte(
                            ResultadoReporte(
                                Textos.GUARDADO,
                                false,
                                "El servidor no pudo recibir tu reporte en este momento. Quedó guardado con la " +
                                    "hora en que lo hiciste y se enviará solo. Si llega después de las " +
                                    "${Horas.hora(ronda.cierra)}, lo revisa el centro de control.",
                                null,
                                null,
                            ),
                            esteTurno(),
                        )
                    } else {
                      // El servidor ya respondió: no se reenvía solo (se decide en pantalla).
                      withContext(Dispatchers.IO) { EnvioDeReportes.quitar(contexto, uuid) }
                      when {
                        respuesta.estado == 401 -> perderRegistro(respuesta.mensaje.ifBlank { null })
                        respuesta.codigo == "AVISO_PENDIENTE" -> {
                            mostrarError(respuesta.mensaje)
                            pantalla = Pantalla.Aviso
                        }
                        else -> pantalla = Pantalla.Reporte(
                            ResultadoReporte(
                                respuesta.codigo.ifBlank { "ERROR" },
                                false,
                                respuesta.mensaje.ifBlank { "El servidor respondió con un error (código ${respuesta.estado})." },
                                null,
                                null,
                            ),
                            esteTurno(),
                        )
                      }
                    }
                    is Api.Respuesta.SinConexion -> {
                        // Sigue guardado (D244, D198): se envía solo al volver la señal.
                        // Ya respondió: deja de sonar.
                        Alarmas.marcarRondaHecha(contexto, ronda.hora.toEpochMilli())
                        // Hallazgo 258: que salga apenas haya internet, aunque el turno ya haya terminado.
                        TrabajoRefresco.enviarCuandoHayaRed(contexto)
                        pantalla = Pantalla.Reporte(
                            ResultadoReporte(
                                "SIN_CONEXION",
                                false,
                                "Sin señal: tu reporte quedó guardado con la hora en que lo hiciste y se " +
                                    "enviará solo cuando vuelva la señal. Si llega después de las " +
                                    "${Horas.hora(ronda.cierra)}, lo revisa el centro de control.",
                                null,
                                null,
                            ),
                            esteTurno(),
                        )
                    }
                }
            } finally {
                pasoReporte = null
                tarea = null
            }
        }
    }

    /** La confirmación de su próximo turno, si ya puede responder (o cambiar su respuesta). */
    fun asistenciaAbierta(ahora: Instant? = horaServidor()): Asistencia? {
        val a = inicio?.asistencia ?: return null
        if (ahora == null) return null
        return a.takeIf { !ahora.isBefore(it.abre) && ahora.isBefore(it.inicio) }
    }

    /** La confirmación que todavía no se abre, para decirle a qué hora le preguntarán. */
    fun asistenciaPorAbrir(ahora: Instant? = horaServidor()): Asistencia? {
        val a = inicio?.asistencia ?: return null
        if (ahora == null) return null
        return a.takeIf { ahora.isBefore(it.abre) && it.respuesta == null }
    }

    /** «Sí, asistiré» (D62). */
    fun confirmarAsistencia() {
        responderAsistencia(UUID.randomUUID().toString(), asistira = true, motivo = null)
    }

    /** «No asistiré»: pide el motivo. */
    fun abrirNoAsistire() {
        mensaje = null
        pantalla = Pantalla.NoAsistire(UUID.randomUUID().toString())
    }

    fun enviarNoAsistire(uuid: String, motivo: String) {
        responderAsistencia(uuid, asistira = false, motivo = motivo)
    }

    /** Envía la respuesta. No usa la ubicación (regla 8): funciona aunque no haya aceptado el aviso. */
    private fun responderAsistencia(uuid: String, asistira: Boolean, motivo: String?) {
        val base = servidor ?: return
        val secreto = secretoParaSeguir() ?: return
        if (ocupado) return
        val texto = motivo?.trim().orEmpty()
        if (!asistira && texto.codePointCount(0, texto.length) < MINIMO_MOTIVO) {
            mostrarError("Escribe por qué no asistirás (al menos $MINIMO_MOTIVO letras).")
            return
        }
        tarea = Tarea.ASISTENCIA
        mensaje = null
        Alarmas.callar(contexto)
        alcance.launch {
            try {
                val cuerpo = Modelos.cuerpoAsistencia(uuid, asistira, texto, Instant.now())
                when (val r = pedir { Api(base, secreto).post(RUTA_ASISTENCIA, cuerpo) }) {
                    is Api.Respuesta.Bien -> {
                        val resultado = Modelos.resultadoAsistencia(r.cuerpo)
                        Alarmas.marcarAsistenciaRespondida(contexto)
                        resultado?.asistencia?.let { a ->
                            inicio = inicio?.copy(asistencia = a)
                            Alarmas.guardarAsistencia(contexto, a)
                        }
                        mensaje = Mensaje(resultado?.mensaje?.ifBlank { null } ?: "Tu respuesta quedó registrada.", esError = false)
                        pantalla = Pantalla.Inicio
                        cargarInicio(trasActivar = false, silencioso = true)
                    }
                    is Api.Respuesta.Rechazo -> when {
                        r.estado == 401 -> perderRegistro(r.mensaje.ifBlank { null })
                        r.codigo == "MOTIVO_CORTO" -> mostrarError(r.mensaje)
                        else -> {
                            mostrarError(r.mensaje.ifBlank { "No se pudo registrar (código ${r.estado})." })
                            pantalla = Pantalla.Inicio
                            cargarInicio(trasActivar = false, silencioso = true)
                        }
                    }
                    is Api.Respuesta.SinConexion ->
                        mostrarError(textoSinConexion(base) + " Tu respuesta no se envió: vuelve a intentarlo cuando tengas señal.")
                }
            } finally {
                tarea = null
            }
        }
    }

    /**
     * Las alarmas de las rondas y de la asistencia (F2.3), y el refresco de cada hora para que suenen
     * aunque la app esté cerrada. Si el celular no deja programarlas, la app sigue funcionando y lo
     * avisa (nunca se cierra por esto: hallazgo 112).
     */
    private fun prepararAlarmas(datos: Inicio) {
        try {
            Refresco.guardar(contexto, datos)
        } catch (e: RuntimeException) {
            if (!avisoAlarmas) {
                avisoAlarmas = true
                mostrarError(
                    "Este celular no dejó programar las alarmas de tus reportes. Revisa «Alarmas y " +
                        "recordatorios» en la revisión del celular y avisa al administrador.",
                )
            }
        }
        // Sin el refresco de cada hora, las alarmas se ponen al día al abrir la app o en el turno.
        TrabajoRefresco.programar(contexto)
        // Hallazgo 286: lo guardado de más de un día se borra aunque no vuelva a haber internet.
        TrabajoRefresco.programarLimpieza(contexto)
    }

    /** Para avisar una sola vez si el celular no deja programar las alarmas. */
    private var avisoAlarmas = false

    /**
     * Hallazgo 246: si las tarjetas del inicio deben advertir que en este celular la alarma puede no
     * sonar, en vez de prometer «A esa hora sonará una alarma». Usa los mismos puntos de la
     * «Revisión del celular» (notificaciones, batería sin restricciones y alarmas exactas).
     */
    fun alarmaPuedeFallar(): Boolean = Revision.alarmaPuedeFallar(contexto)

    /** Los reportes que quedaron guardados sin señal (D198): se envían después de las ubicaciones. */
    /** La emergencia y las ocurrencias que esperaban señal (F2.4). */
    private fun enviarGuardados(base: String, secreto: String) {
        if (!EnviosGuardados.hay(contexto)) return
        alcance.launch {
            val registrado = withContext(Dispatchers.IO) { EnviosGuardados.enviar(contexto, base, secreto) }
            if (!registrado) perderRegistro(null)
        }
    }

    // ------------------------------------------------------------------ ocurrencias (F2.4)

    /** Las fotos de la ocurrencia que el agente está escribiendo, ya achicadas, en orden. */
    var borradorFotos by mutableStateOf<List<File>>(emptyList())
        private set

    /**
     * Lo que lleva escrito de esa ocurrencia. Hallazgo 244: antes vivía en la pantalla y se perdía
     * con ella; aquí se puede anotar en el celular y retomar si Android cierra la app.
     */
    var borradorTexto by mutableStateOf("")
        private set
    private var borradorUuid: String? = null
    private var captura: File? = null

    fun abrirOcurrencia() {
        mensaje = null
        borradorUuid?.let { FotosDeOcurrencia.borrar(contexto, it) }
        borradorUuid = UUID.randomUUID().toString()
        borradorFotos = emptyList()
        borradorTexto = ""
        // Empieza una ocurrencia nueva: lo que quedó anotado de otra ya no se retoma.
        almacen.borradorOcurrencia = null
        FotosDeOcurrencia.limpiarCapturas(contexto)
        pantalla = Pantalla.Ocurrencia
    }

    fun escribirOcurrencia(texto: String) {
        borradorTexto = texto.take(Modelos.MAXIMO_TEXTO_OCURRENCIA)
    }

    /**
     * Hallazgo 244: deja anotado en el celular lo que el agente lleva escrito y la foto que la
     * cámara está por tomar. Si Android cierra la app (con la cámara delante pasa en celulares con
     * poca memoria), al abrirla se retoma ([retomarBorrador]). Las fotos ya tomadas están en su carpeta.
     */
    private fun anotarBorrador() {
        val uuid = borradorUuid ?: return
        almacen.borradorOcurrencia = Pendientes.borradorAJson(
            BorradorGuardado(uuid, borradorTexto, captura?.name, System.currentTimeMillis()),
        )
    }

    /**
     * La app deja de estar a la vista (hallazgo 244): si la ocurrencia que el agente escribe ya
     * quedó anotada al abrir la cámara, se pone al día con lo que escribió después. Así, si se
     * retoma, no vuelve con un texto viejo. No anota una que nunca abrió la cámara (la ficha no lo
     * pide), ni mientras se está guardando para enviarse: esa ya no es un borrador.
     *
     * Hallazgo 280: antes que nada se anota que la app está oculta, esté en la pantalla que esté.
     */
    fun alOcultarse() {
        aLaVista = false
        acabaDeVolver = false
        if (pantalla != Pantalla.Ocurrencia || tarea == Tarea.OCURRENCIA) return
        if (almacen.borradorOcurrencia != null) anotarBorrador()
    }

    /**
     * Hallazgo 244: al abrir la app, vuelve a la ocurrencia que quedó anotada, con su texto y sus
     * fotos. Si la cámara dejó una foto que la app no llegó a recibir, se achica y se agrega como al
     * volver de la cámara ([fotoTomada]). Lo vencido o vacío se descarta ([Borradores.alAbrir]).
     *
     * @return true si la pantalla quedó en la ocurrencia
     */
    private suspend fun retomarBorrador(maximoFotos: Int): Boolean {
        val anotado = Pendientes.borradorDeJson(almacen.borradorOcurrencia) ?: return false
        val archivoCamara = anotado.captura?.let { FotosDeOcurrencia.captura(contexto, it) }
        // Fuera del hilo de la pantalla: se mira la carpeta de sus fotos y lo guardado para enviar.
        val (fotos, tomada, yaGuardada) = withContext(Dispatchers.IO) {
            Triple(
                FotosDeOcurrencia.delBorrador(contexto, anotado.uuid),
                archivoCamara?.takeIf { it.isFile && it.length() > 0L },
                EnvioDeOcurrencias.pendientes(contexto).any { it.uuid == anotado.uuid },
            )
        }
        val que = Borradores.alAbrir(
            anotadoMs = anotado.anotadoMs,
            ahoraMs = System.currentTimeMillis(),
            yaGuardada = yaGuardada,
            texto = anotado.texto,
            fotos = fotos.size,
            fotoDeLaCamara = tomada != null,
        )
        when (que) {
            Borradores.AlAbrir.YA_GUARDADA -> almacen.borradorOcurrencia = null
            Borradores.AlAbrir.DESCARTAR -> {
                almacen.borradorOcurrencia = null
                withContext(Dispatchers.IO) {
                    FotosDeOcurrencia.borrar(contexto, anotado.uuid)
                    archivoCamara?.delete()
                }
            }
            Borradores.AlAbrir.RETOMAR -> {
                // La foto que dejó la cámara se achica antes de mostrar la pantalla: así el agente
                // no puede tocar «Enviar» mientras su foto todavía no está.
                val cabe = tomada != null && fotos.size < maximoFotos
                val nueva = if (tomada != null && cabe) achicarFoto(tomada, anotado.uuid) else null
                // Mientras se miraba la carpeta pudo cambiar algo: solo si la app sigue abriéndose.
                if (borradorUuid != null || !Navegacion.abriendo(vista(pantalla))) return false
                borradorUuid = anotado.uuid
                borradorTexto = anotado.texto.take(Modelos.MAXIMO_TEXTO_OCURRENCIA)
                borradorFotos = (fotos + listOfNotNull(nueva)).take(maximoFotos)
                // Sigue anotada (ya sin foto por recibir) por si Android vuelve a cerrar la app.
                anotarBorrador()
                mensaje = if (cabe && nueva == null) {
                    Mensaje(Textos.BORRADOR_RETOMADO_SIN_FOTO, esError = true)
                } else {
                    Mensaje(Textos.BORRADOR_RETOMADO, esError = false)
                }
                pantalla = Pantalla.Ocurrencia
                return true
            }
        }
        return false
    }

    /** Achica la foto que dejó la cámara y la deja en la carpeta de esa ocurrencia; null si no se pudo. */
    private suspend fun achicarFoto(original: File, uuid: String): File? {
        val destino = File(FotosDeOcurrencia.carpeta(contexto, uuid), "b-" + UUID.randomUUID() + ".jpg")
        return if (withContext(Dispatchers.IO) { FotosDeOcurrencia.preparar(original, destino) }) destino else null
    }

    /** Dónde deja la foto la cámara del sistema; null si no se puede (ya se avisó por qué). */
    fun prepararFoto(): Uri? {
        val maximo = inicio?.fotosMax ?: 3
        if (borradorUuid == null || borradorFotos.size >= maximo) {
            mostrarError("Una ocurrencia lleva como máximo $maximo fotos.")
            return null
        }
        val par = FotosDeOcurrencia.paraLaCamara(contexto)
        if (par == null) {
            mostrarError("No se pudo preparar la foto. Intenta de nuevo.")
            return null
        }
        captura = par.first
        // Hallazgo 244: antes de abrir la cámara queda anotado lo escrito y dónde dejará la foto.
        anotarBorrador()
        return par.second
    }

    /** Volvió de la cámara: si tomó la foto, se achica y se agrega. */
    fun fotoTomada(tomada: Boolean) {
        val original = captura ?: return
        captura = null
        val uuid = borradorUuid
        if (!tomada || uuid == null) {
            original.delete()
            return
        }
        tarea = Tarea.FOTO
        alcance.launch {
            try {
                val destino = achicarFoto(original, uuid)
                when {
                    destino == null -> mostrarError("No se pudo guardar la foto. Toma otra.")
                    uuid == borradorUuid -> borradorFotos = borradorFotos + destino
                    else -> destino.delete()
                }
            } finally {
                tarea = null
            }
        }
    }

    fun quitarFoto(archivo: File) {
        archivo.delete()
        borradorFotos = borradorFotos - archivo
    }

    fun cancelarOcurrencia() {
        borradorUuid?.let { FotosDeOcurrencia.borrar(contexto, it) }
        borradorUuid = null
        borradorFotos = emptyList()
        borradorTexto = ""
        almacen.borradorOcurrencia = null
        irAlInicio()
    }

    /** Ocurrencias escritas que todavía no llegan (sin señal): se envían solas. */
    fun ocurrenciasGuardadas(): Int = EnvioDeOcurrencias.pendientes(contexto).size

    /**
     * «Enviar al centro de control». Primero se guarda en el celular (con sus fotos): sin señal, se
     * envía sola después. No usa la ubicación (D173).
     */
    fun enviarOcurrencia() {
        val uuid = borradorUuid ?: return
        val limpio = borradorTexto.trim()
        if (limpio.codePointCount(0, limpio.length) < Modelos.MINIMO_TEXTO_OCURRENCIA) {
            mostrarError("Escribe qué pasó (al menos 5 letras).")
            return
        }
        val base = servidor ?: return
        val secreto = secretoParaSeguir() ?: return
        if (ocupado) return
        tarea = Tarea.OCURRENCIA
        mensaje = null
        val fotos = borradorFotos
        alcance.launch {
            // Hallazgo 236: la app queda «ocupada» solo mientras la ocurrencia se guarda en el
            // celular. Antes seguía así mientras se subían todas las guardadas con sus fotos (con
            // mala señal, minutos) aunque la pantalla ya había vuelto al inicio, y en ese rato
            // «Enviar mi reporte» y «Reportar mi llegada» no hacían nada.
            val guardada = try {
                val cuantas = withContext(Dispatchers.IO) { ordenarFotos(uuid, fotos) }
                if (cuantas == null) {
                    mostrarError("No se pudieron guardar las fotos. Intenta de nuevo.")
                    false
                } else {
                    // Hallazgo 232: fuera del hilo de la pantalla. Usa el candado de las ocurrencias
                    // guardadas y, si ya no cabe la más antigua, borra sus fotos; antes, si el envío
                    // de fondo estaba subiendo fotos, la pantalla se quedaba congelada aquí.
                    withContext(Dispatchers.IO) {
                        EnvioDeOcurrencias.guardar(
                            contexto,
                            OcurrenciaPendiente(uuid, limpio.take(Modelos.MAXIMO_TEXTO_OCURRENCIA), cuantas, System.currentTimeMillis()),
                        )
                        // Ya quedó guardada para enviarse: no hay borrador que retomar (hallazgo 244).
                        // Se olvida aquí mismo, por si la app se cierra justo en este momento.
                        almacen.borradorOcurrencia = null
                    }
                    borradorUuid = null
                    borradorFotos = emptyList()
                    borradorTexto = ""
                    pantalla = Pantalla.Inicio
                    true
                }
            } finally {
                tarea = null
            }
            if (!guardada) return@launch
            // Desde aquí la subida sigue sola: los botones ya responden. Si otro envío ya las está
            // subiendo (el del turno), este no sube nada y la ocurrencia queda para ese.
            val envio = withContext(Dispatchers.IO) { EnvioDeOcurrencias.enviarPendientes(contexto, base, secreto) }
            if (!envio.registrado) {
                perderRegistro(null)
                return@launch
            }
            // Hallazgo 260: las que ya no se van a enviar (el servidor no las aceptó, o vencieron
            // guardadas) también quedan en un aviso, no solo en el mensaje de esta pantalla.
            EnviosGuardados.avisarRechazadas(contexto, envio.rechazadas)
            val sigue = EnvioDeOcurrencias.pendientes(contexto).any { it.uuid == uuid }
            val resultado = when {
                // Sin señal, o el servidor pidió esperar (tope de ocurrencias por hora).
                sigue -> Mensaje("Tu ocurrencia quedó guardada en el celular y se enviará sola.", esError = false)
                envio.recibidas.isEmpty() && envio.rechazadas.isNotEmpty() -> Mensaje(envio.rechazadas.last(), esError = true)
                else -> Mensaje("Tu ocurrencia llegó al centro de control.", esError = false)
            }
            // Mientras tanto el agente pudo hacer otra cosa: este mensaje no tapa el de esa otra
            // acción ni aparece sobre su emergencia (cómo quedó se ve en «Tus ocurrencias»).
            if (Navegacion.mensajeDeFondo(hayOtroALaVista = mensaje != null, actual = vista(pantalla))) mensaje = resultado
            cargarInicio(trasActivar = false, silencioso = true)
        }
    }

    /** Las fotos quedan como 1.jpg, 2.jpg… en el orden en que se tomaron. null si alguna falló. */
    private fun ordenarFotos(uuid: String, fotos: List<File>): Int? {
        fotos.forEachIndexed { i, f ->
            val destino = FotosDeOcurrencia.foto(contexto, uuid, i + 1)
            if (f != destino && !f.renameTo(destino)) return null
        }
        return fotos.size
    }

    // ------------------------------------------------------------------ emergencia (F2.4)

    /** La emergencia que se acaba de enviar desde esta pantalla (null si ninguna). */
    var emergencia by mutableStateOf<EnvioEmergencia?>(null)
        private set

    /** Qué pasa con la ubicación (D204): en turno va sola; si no, elige el agente. */
    fun ubicacionDeEmergencia(): EmergenciaReglas.Ubicacion = EmergenciaReglas.ubicacion(
        enTurno = turnoActivo(),
        avisoAceptado = inicio?.aviso?.respuesta == "ACEPTO",
        permiso = UbicacionDeEmergencia.permitida(contexto),
    )

    fun abrirEmergencia() {
        mensaje = null
        pantalla = Pantalla.Emergencia
    }

    /** Volver a la emergencia en curso (por ejemplo, desde su tarjeta del inicio). */
    fun verEmergencia() {
        mensaje = null
        pantalla = if (emergencia != null) Pantalla.EmergenciaEnviada else Pantalla.Inicio
    }

    private fun textoUbicacion(u: UbicacionEmergencia, enviada: Boolean): String =
        EmergenciaReglas.textoUbicacion(u.precisionM, enviada)

    /** La emergencia llegó, con esa ubicación (null, sin ella). */
    private fun recibida(mensaje: String, salida: EnvioDeEmergencia.Salida?, ubicar: Boolean): EnvioEmergencia {
        val ubicacion = when {
            salida != null -> EmergenciaReglas.textoUbicacion(salida.precisionM, enviada = true)
            ubicar -> "Buscando tu ubicación…"
            else -> "Va sin tu ubicación."
        }
        return emergencia?.copy(fase = FaseEmergencia.RECIBIDA, mensaje = mensaje, ubicacion = ubicacion)
            ?: EnvioEmergencia(FaseEmergencia.RECIBIDA, mensaje, ubicacion)
    }

    /**
     * El agente confirmó la emergencia. Se guarda primero (si no hay señal o la app se cierra, se
     * sigue intentando sola hasta 30 minutos) y sale enseguida: la ubicación nueva, si toca (D204),
     * se busca al mismo tiempo y se envía después si es mejor.
     */
    fun enviarEmergencia(conUbicacion: Boolean, texto: String) {
        val base = servidor ?: return
        val secreto = when (val leido = almacen.leerSecreto()) {
            is Almacen.Lectura.Listo -> leido.secreto
            // Ya no hay registro (lo borró el envío de fondo porque el servidor no reconoce este
            // celular). Hallazgo 255: además de pedir un código nuevo, se dice que NO salió.
            Almacen.Lectura.SinSesion -> {
                perderRegistro(Textos.EMERGENCIA_SIN_REGISTRO)
                return
            }
            // Hallazgo 254: hay registro, pero no se pudo leer. Antes la app pasaba a la pantalla de
            // activación sin decir nada de la emergencia. Ahora no se borra nada y el agente ve, en
            // la pantalla de la emergencia, que NO salió y que tiene que llamar.
            Almacen.Lectura.Perdido, Almacen.Lectura.NoSePudoAhora -> {
                emergencia = EnvioEmergencia(FaseEmergencia.NO_SALIO, Textos.EMERGENCIA_SIN_LEER, null, horaServidor() ?: Instant.now())
                mensaje = null
                pantalla = Pantalla.EmergenciaEnviada
                return
            }
        }
        val ubicar = conUbicacion && UbicacionDeEmergencia.permitida(contexto)
        val rapida = if (ubicar) UbicacionDeEmergencia.reciente(contexto, EmergenciaReglas.UBICACION_RAPIDA_MS) else null
        val uuid = UUID.randomUUID().toString()
        // Desde aquí la pantalla es de esta emergencia. Va antes de guardarla: el envío de fondo puede
        // salir enseguida, y con la pantalla abierta no debe sonar (hallazgo 204).
        EnvioDeEmergencia.enPantalla = uuid
        val pulsacion = ++pulsaciones
        if (rapida != null) pulsacionConUbicacion = pulsacion
        // Hallazgos 193 y 201: si la anterior todavía no salió, esta lleva también lo suyo.
        val guardada = EnvioDeEmergencia.guardar(
            contexto,
            EmergenciaPendiente(
                uuid = uuid,
                texto = texto.trim().take(Modelos.MAXIMO_TEXTO_EMERGENCIA).ifEmpty { null },
                creadaMs = System.currentTimeMillis(),
                conUbicacion = ubicar,
                ubicacion = rapida,
                relojMs = SystemClock.elapsedRealtime(),
                arranque = Celular.arranque(contexto),
            ),
        )
        val va = if (guardada.conUbicacion) guardada.ubicacion else null
        // Con la hora del servidor también desde «Sin conexión» (la que el celular guardó): ver la regla.
        val desde = EmergenciaReglas.desde(
            enMemoria = horaServidor(),
            guardadaMs = almacen.horaServidorMs(SystemClock.elapsedRealtime(), Celular.arranque(contexto)),
            celular = Instant.now(),
        )
        emergencia = EnvioEmergencia(
            FaseEmergencia.ENVIANDO,
            "Enviando tu emergencia…",
            when {
                va != null -> textoUbicacion(va, enviada = false)
                ubicar -> "Buscando tu ubicación…"
                else -> "Va sin tu ubicación."
            },
            desde,
            atendidaAntes = inicio?.emergencia?.atendida,
        )
        mensaje = null
        pantalla = Pantalla.EmergenciaEnviada
        val nueva = if (ubicar) alcance.async { UbicacionDeEmergencia.nueva(contexto, EmergenciaReglas.ESPERA_UBICACION_MS) } else null
        val envio = alcance.launch {
            // Hallazgo 201: si el agente pulsa otra vez, la pantalla ya es de la nueva: esta no la cambia.
            fun mostrar(e: EnvioEmergencia?) {
                if (EnvioDeEmergencia.enPantalla == uuid) emergencia = e
            }
            // El tiempo de esta pantalla se mide con el reloj interno (no con la hora del celular).
            val desdeReloj = SystemClock.elapsedRealtime()
            // La ubicación que el servidor ya tiene (null: todavía ninguna).
            var salida: EnvioDeEmergencia.Salida? = null
            // La ubicación que va guardada con la emergencia.
            var guardadaCon: UbicacionEmergencia? = va
            while (true) {
                // Si la ubicación nueva ya llegó, sale con la emergencia.
                if (nueva != null && nueva.isCompleted) {
                    nueva.await()?.let {
                        if (guardadaCon != it) {
                            EnvioDeEmergencia.conUbicacion(contexto, uuid, it)
                            guardadaCon = it
                            mostrar(emergencia?.copy(ubicacion = textoUbicacion(it, enviada = false)))
                        }
                    }
                }
                val r = withContext(Dispatchers.IO) {
                    EnvioDeEmergencia.enviarPendiente(contexto, base, secreto, solo = uuid)
                }
                when (r) {
                    is EnvioDeEmergencia.Intento.Enviada -> {
                        salida = r.salida
                        mostrar(recibida(r.resultado.mensaje, salida, ubicar))
                        break
                    }
                    // Hallazgo 201: pulsó otra vez antes de que esta saliera. La nueva lleva lo de esta
                    // y se envía aparte.
                    EnvioDeEmergencia.Intento.Reemplazada -> {
                        nueva?.cancel()
                        return@launch
                    }
                    // Hallazgo 186: pasaron 30 minutos sin poder enviarla. NO es «recibida».
                    EnvioDeEmergencia.Intento.Vencida -> {
                        nueva?.cancel()
                        // Hallazgo 194: puede tener la app abierta y el celular en el bolsillo.
                        Avisos.emergenciaVencida(contexto)
                        mostrar(
                            EnvioEmergencia(
                                FaseEmergencia.NO_SALIO,
                                "Tu emergencia NO salió: pasaron 30 minutos sin señal. Llama a la central o pide ayuda.",
                                null,
                                desde,
                            ),
                        )
                        return@launch
                    }
                    // Ya no está guardada: o la envió el envío de fondo (por ejemplo, el del turno)
                    // mientras tanto, o no salió (venció o el servidor no la aceptó). Hallazgo 186:
                    // solo se dice «recibida» si de verdad llegó.
                    EnvioDeEmergencia.Intento.SinPendiente -> {
                        if (!EnvioDeEmergencia.entregada(contexto, uuid)) {
                            nueva?.cancel()
                            mostrar(
                                EnvioEmergencia(
                                    FaseEmergencia.NO_SALIO,
                                    "Tu emergencia NO salió. Llama a la central o pide ayuda.",
                                    null,
                                    desde,
                                ),
                            )
                            return@launch
                        }
                        // Hallazgo 203: cuenta la ubicación con la que de verdad salió. La que el celular
                        // encontró después se envía más abajo; antes la pantalla decía «se envió» y no salía.
                        salida = EnvioDeEmergencia.salidaEntregada(contexto)
                        mostrar(recibida("El centro de control recibió tu emergencia.", salida, ubicar))
                        break
                    }
                    EnvioDeEmergencia.Intento.SinRegistro -> {
                        nueva?.cancel()
                        // Hallazgo 255: el servidor ya no reconoce este celular y la emergencia NO
                        // salió. Antes solo se leía «ya no está registrado»; ahora también que llame.
                        perderRegistro(Textos.EMERGENCIA_SIN_REGISTRO)
                        return@launch
                    }
                    is EnvioDeEmergencia.Intento.Rechazada -> {
                        nueva?.cancel()
                        mostrar(EnvioEmergencia(FaseEmergencia.NO_SALIO, r.mensaje, null, desde))
                        return@launch
                    }
                    EnvioDeEmergencia.Intento.SinConexion -> {
                        if (!EmergenciaReglas.vigenteConEdad(SystemClock.elapsedRealtime() - desdeReloj)) {
                            nueva?.cancel()
                            mostrar(
                                EnvioEmergencia(
                                    FaseEmergencia.NO_SALIO,
                                    "No se pudo enviar la emergencia: no hay señal. Llama a la central o pide ayuda.",
                                    null,
                                    desde,
                                ),
                            )
                            return@launch
                        }
                        mostrar(
                            emergencia?.copy(
                                fase = FaseEmergencia.SIN_SENAL,
                                mensaje = "Sin señal: se sigue intentando cada 5 segundos. Si puedes, llama a la central.",
                            ),
                        )
                        delay(EmergenciaReglas.REINTENTO_MS)
                    }
                }
            }
            cargarInicio(trasActivar = false, silencioso = true)
            // La ubicación nueva, si es mejor que la que salió (D204): se reintenta unas veces.
            val fresca = nueva?.await() ?: run {
                if (ubicar && salida == null) {
                    mostrar(emergencia?.copy(ubicacion = "No se pudo obtener tu ubicación: el centro de control te llamará."))
                }
                return@launch
            }
            if (!EmergenciaReglas.reemplaza(salida?.precisionM, salida?.horaMs, fresca.precisionM, fresca.horaToma.toEpochMilli())) {
                return@launch
            }
            // Hallazgo 157: si no se guardó, no se dice «se envió».
            val noLlego = if (salida == null) {
                "Tu ubicación no llegó al centro de control: si puedes, llama a la central y di dónde estás."
            } else {
                "Tu ubicación nueva no llegó al centro de control: si te moviste, llama a la central."
            }
            // Hallazgo 281: el centro de control ve la última ubicación que le llegó. Si mientras se
            // reintenta el agente pulsó otra vez y esa emergencia ya lleva una más nueva, esta no sale:
            // con mala señal llegaría después y taparía dónde está ahora.
            if (pulsacionConUbicacion > pulsacion) return@launch
            pulsacionConUbicacion = pulsacion
            repeat(6) {
                if (pulsacionConUbicacion != pulsacion) return@launch
                when (withContext(Dispatchers.IO) { EnvioDeEmergencia.enviarUbicacion(base, secreto, uuid, fresca) }) {
                    EnvioDeEmergencia.EnvioUbicacion.ENVIADA -> {
                        mostrar(emergencia?.copy(ubicacion = textoUbicacion(fresca, enviada = true)))
                        return@launch
                    }
                    EnvioDeEmergencia.EnvioUbicacion.NO_GUARDADA -> {
                        mostrar(emergencia?.copy(ubicacion = noLlego))
                        return@launch
                    }
                    EnvioDeEmergencia.EnvioUbicacion.OTRA_VEZ -> delay(EmergenciaReglas.REINTENTO_MS)
                }
            }
            mostrar(emergencia?.copy(ubicacion = noLlego))
        }
        // Al terminar (o al cerrarse la app), lo que llegue después ya necesita su aviso.
        envio.invokeOnCompletion {
            if (EnvioDeEmergencia.enPantalla == uuid) EnvioDeEmergencia.enPantalla = null
        }
    }

    // ------------------------------------------------------------------ mi semana y mis horas (F2.5)

    fun abrirSemana() = abrirConsulta(RUTA_SEMANA, Pantalla.Semana) { cuerpo ->
        Modelos.semana(cuerpo)?.also { semana = it }
    }

    fun abrirHoras() = abrirConsulta(RUTA_HORAS, Pantalla.Horas) { cuerpo ->
        Modelos.horas(cuerpo)?.also { horas = it }
    }

    /**
     * Muestra la pantalla y lee lo que el servidor tiene del agente. Sin conexión, la pantalla deja
     * a la vista lo último que se leyó (si hay) y dice que no se pudo actualizar.
     */
    private fun abrirConsulta(ruta: String, destino: Pantalla, leer: (JSONObject) -> Any?) {
        val base = servidor ?: return
        val secreto = secretoParaSeguir() ?: return
        if (ocupado) return
        tarea = Tarea.CONSULTA
        mensaje = null
        pantalla = destino
        alcance.launch {
            try {
                when (val r = pedir { Api(base, secreto).get(ruta) }) {
                    is Api.Respuesta.Bien ->
                        if (leer(r.cuerpo) == null) {
                            mostrarError("El servidor envió datos que esta versión de la app no entiende.")
                        }
                    is Api.Respuesta.Rechazo -> manejarRechazo(r)
                    is Api.Respuesta.SinConexion -> mostrarError(textoSinConexion(base))
                }
            } finally {
                tarea = null
            }
        }
    }

    /** Mientras espera que la atiendan, la pantalla pregunta cada tanto (D205). */
    fun consultarEmergencia() {
        if (ocupado) return
        // Hallazgo 230: la emergencia enviada desde «Sin conexión» no tiene los datos del inicio. En
        // su pantalla se siguen pidiendo: con ellos aparecen «Atendida» y el botón de llamar.
        if (inicio == null && !Navegacion.enEmergencia(vista(pantalla))) return
        alcance.launch { cargarInicio(trasActivar = false, silencioso = true) }
    }

    private fun enviarReportesGuardados(base: String, secreto: String) {
        if (!EnvioDeReportes.hayPendientes(contexto)) return
        alcance.launch {
            val registrado = withContext(Dispatchers.IO) { EnvioDeReportes.enviarPendientes(contexto, base, secreto) }
            if (!registrado) perderRegistro(null)
        }
    }

    /** La hora del servidor ahora, contada con el reloj interno desde la última respuesta. */
    fun horaServidor(): Instant? = reloj?.ahora(SystemClock.elapsedRealtime())

    fun verAviso() {
        mensaje = null
        pantalla = Pantalla.Aviso
    }

    fun responderAviso(aceptado: Boolean) {
        val datos = inicio ?: return
        val aviso = datos.aviso ?: return
        val base = servidor ?: return
        val secreto = secretoParaSeguir() ?: return
        if (ocupado) return
        tarea = Tarea.AVISO
        mensaje = null
        alcance.launch {
            try {
                val cuerpo = JSONObject().put("version", aviso.version).put("aceptado", aceptado)
                when (val r = pedir { Api(base, secreto).post(RUTA_AVISO, cuerpo) }) {
                    is Api.Respuesta.Bien -> {
                        Modelos.aviso(r.cuerpo)?.let { inicio = datos.copy(aviso = it) }
                        mensaje = Mensaje(
                            if (aceptado) {
                                "Tu respuesta quedó registrada: aceptas el aviso."
                            } else {
                                "Tu respuesta quedó registrada: no aceptas el aviso. La app no usará tu ubicación."
                            },
                            esError = false,
                        )
                        pantalla = if (almacen.revisionVista) Pantalla.Inicio else Pantalla.Revision
                        if (aceptado) {
                            revisarTurno(avisar = false)
                        } else {
                            // Sin el aviso aceptado no se usa la ubicación: se detiene y se borra lo
                            // que quedaba por enviar (regla 8).
                            ServicioTurno.detenerYBorrar(contexto)
                        }
                    }
                    is Api.Respuesta.Rechazo ->
                        if (r.codigo == "AVISO_DESACTUALIZADO") {
                            mostrarError(r.mensaje)
                            cargarInicio(trasActivar = false)
                        } else {
                            manejarRechazo(r)
                        }
                    is Api.Respuesta.SinConexion -> mostrarError(textoSinConexion(base))
                }
            } finally {
                tarea = null
            }
        }
    }

    fun abrirRevision() {
        mensaje = null
        pantalla = Pantalla.Revision
    }

    fun terminarRevision() {
        almacen.revisionVista = true
        mensaje = null
        pantalla = if (inicio != null) Pantalla.Inicio else Pantalla.Cargando
        if (inicio == null) arrancar() else revisarTurno(avisar = false)
    }

    fun irAlInicio() {
        mensaje = null
        val avisoPendiente = RespuestaAviso.mostrarSolo(inicio?.aviso?.respuesta)
        pantalla = when (Navegacion.alVolverAlInicio(hayDatos = inicio != null, avisoPendiente = avisoPendiente)) {
            Navegacion.Vista.CARGANDO -> Pantalla.Cargando
            // Hallazgo 242: con el aviso pendiente se vuelve al aviso (ahí también está EMERGENCIA):
            // cancelar la emergencia no sirve para saltárselo.
            Navegacion.Vista.AVISO -> Pantalla.Aviso
            else -> Pantalla.Inicio
        }
        // Hallazgo 234: el inicio se lee enseguida. Antes mostraba lo último que tenía (por ejemplo,
        // el turno de ayer) hasta que pasaban 90 segundos, y el envío de la ubicación no empezaba.
        if (inicio == null) arrancar() else refrescar()
    }

    /** El agente quita su cuenta de este celular. Hace falta conexión: así la base lo sabe. */
    fun salir() {
        val base = servidor ?: return
        val secreto = secretoParaSeguir() ?: return
        if (ocupado) return
        tarea = Tarea.SALIR
        mensaje = null
        alcance.launch {
            try {
                when (val r = pedir { Api(base, secreto).post(RUTA_SALIR, JSONObject()) }) {
                    is Api.Respuesta.Bien -> {
                        ServicioTurno.detenerYBorrar(contexto)
                        Alarmas.cancelarTodo(contexto)
                        TrabajoRefresco.cancelar(contexto)
                        FotosDeOcurrencia.borrarTodo(contexto)
                        emergencia = null
                        semana = null
                        horas = null
                        almacen.borrarSesion()
                        inicio = null
                        pantalla = Pantalla.Activar
                        mensaje = Mensaje("Tu cuenta se quitó de este celular.", esError = false)
                    }
                    is Api.Respuesta.Rechazo ->
                        if (r.estado == 401) {
                            perderRegistro("Este celular ya no estaba registrado. Se borraron los datos que quedaban.")
                        } else {
                            mostrarError(r.mensaje.ifBlank { "No se pudo quitar la cuenta (código ${r.estado})." })
                        }
                    is Api.Respuesta.SinConexion ->
                        mostrarError("Necesitas conexión con el servidor para quitar tu cuenta: así la base sabe que este celular ya no la usa.")
                }
            } finally {
                tarea = null
            }
        }
    }

    // ------------------------------------------------------------------ apoyo

    fun alVolver() {
        // Hallazgo 280: lo primero, porque la lectura de abajo puede empezar el envío.
        aLaVista = true
        acabaDeVolver = true
        vigiaTrasOcultarse = false
        vueltas++
        // Con la app a la vista, la alarma deja de sonar (el aviso queda mientras falte responder).
        Alarmas.callar(contexto)
        // Hallazgo 194: si la emergencia venció sin señal y la alarma no sonó, se avisa ahora.
        VigiaEmergencia.revisar(contexto)
        // Hallazgo 293: el turno de ese «Llegada validada» ya terminó, y eso se sabe también sin señal.
        // Se empieza de nuevo: con señal sale el inicio de hoy; sin ella, «Sin conexión», que reintenta.
        if (Navegacion.resultadoVencido(vista(pantalla), turnoDelResultado(pantalla), ahoraMs(), ocupado)) {
            arrancar()
            return
        }
        // Hallazgo 294: en «Sin conexión» se vuelve a intentar, sin quitar esa pantalla.
        reintentarSola()
        // Hallazgo 234: se lee el inicio también si la app quedó en una pantalla de trabajo o de
        // resultado (la lectura deja esa pantalla como está). Antes solo en el inicio: quien dejó la
        // app en «Reporte» seguía con el turno de ayer y su ubicación no empezaba a enviarse.
        if (!leyendoAlVolver && Navegacion.leerAlVolver(vista(pantalla), hayDatos = inicio != null, ocupado = ocupado)) {
            leyendoAlVolver = true
            alcance.launch {
                try {
                    cargarInicio(trasActivar = false, silencioso = true)
                } finally {
                    leyendoAlVolver = false
                }
            }
        }
    }

    /** Para no lanzar dos lecturas seguidas si la app vuelve a la vista dos veces en un instante. */
    private var leyendoAlVolver = false

    /**
     * El agente tocó un aviso de la app (o la alarma) con la app ya abierta. Segunda revisión de la
     * auditoría: el toque es una orden. Desde una pantalla de resultado lo lleva al inicio, donde
     * está lo que el aviso le pide hacer; desde «Sin conexión» reintenta. Lo que esté escribiendo y
     * su emergencia no se tocan: ver [Navegacion.alTocarAviso].
     */
    fun alTocarAviso() {
        when (Navegacion.alTocarAviso(vista(pantalla), ocupado)) {
            Navegacion.AlTocarAviso.IR_AL_INICIO -> irAlInicio()
            Navegacion.AlTocarAviso.REINTENTAR -> arrancar()
            Navegacion.AlTocarAviso.NADA -> Unit
        }
    }

    fun cerrarMensaje() {
        mensaje = null
    }

    fun mostrarError(texto: String) {
        mensaje = Mensaje(texto, esError = true)
    }

    private fun manejarRechazo(r: Api.Respuesta.Rechazo) {
        if (r.estado == 401) {
            perderRegistro(r.mensaje.ifBlank { null })
            return
        }
        val texto = r.mensaje.ifBlank { "El servidor respondió con un error (código ${r.estado})." }
        if (inicio == null) mostrarSinConexion(texto) else mostrarError(texto)
    }

    /**
     * Hallazgos 231 y 254: el único sitio donde los botones piden el secreto del celular. Antes cada
     * botón lo leía por su cuenta del almacén de llaves y, si esa lectura fallaba una sola vez (pasa
     * en algunos equipos), borraba el registro, los reportes y las ocurrencias guardadas y pedía un
     * código nuevo. Ahora [Almacen.leerSecreto] usa la copia en memoria y reintenta, y desde un botón
     * no se borra NADA: solo se avisa.
     *
     * @return el secreto, o null si no se puede seguir (ya se le dijo al agente por qué)
     */
    private fun secretoParaSeguir(): String? = when (val leido = almacen.leerSecreto()) {
        is Almacen.Lectura.Listo -> leido.secreto
        // Ya no hay registro guardado: lo borró el envío de fondo porque el servidor no reconoció
        // el celular. Vale el mensaje de siempre.
        Almacen.Lectura.SinSesion -> {
            perderRegistro(null)
            null
        }
        Almacen.Lectura.Perdido, Almacen.Lectura.NoSePudoAhora -> {
            mostrarError(Textos.REGISTRO_SIN_LEER)
            null
        }
    }

    /** Para contar una sola vez cada apertura de la app en la que no se pudo leer el registro. */
    private var aperturaContada = false

    /**
     * Hallazgos 231 y 254: hay registro guardado, pero no se pudo leer. Solo al abrir la app, y solo
     * si ya no se podrá leer nunca o si van varias aperturas seguidas sin lograrlo
     * ([Registro.alNoLeer]), se da por perdido y se pide un código nuevo. En cualquier otro caso no
     * se borra nada: se le dice al agente que cierre la app y la abra otra vez.
     */
    private fun registroSinLeer(perdido: Boolean, alAbrir: Boolean, silencioso: Boolean) {
        if (alAbrir && !aperturaContada) {
            aperturaContada = true
            almacen.aperturasSinLeer = almacen.aperturasSinLeer + 1
        }
        when (Registro.alNoLeer(perdido, alAbrir, almacen.aperturasSinLeer)) {
            Registro.SinLeer.PEDIR_ACTIVAR -> perderRegistro(Textos.REGISTRO_ILEGIBLE)
            Registro.SinLeer.AVISAR -> when {
                inicio == null -> mostrarSinConexion(Textos.REGISTRO_SIN_LEER_AL_ABRIR, silencioso)
                !silencioso -> mostrarError(Textos.REGISTRO_SIN_LEER)
            }
        }
    }

    /**
     * El servidor ya no reconoce este celular (bloqueado, vencido o con otro celular activo), o el
     * registro guardado ya no se puede leer.
     */
    private fun perderRegistro(texto: String?) {
        // Hallazgo 255: si había una emergencia esperando, ya no podrá salir. El agente se entera
        // (aviso y texto en pantalla) antes de que se borre con el registro.
        val emergenciaSinSalir = EnvioDeEmergencia.avisarSiQuedaSinSalir(contexto)
        FotosDeOcurrencia.borrarTodo(contexto)
        emergencia = null
        semana = null
        horas = null
        ServicioTurno.detenerYBorrar(contexto)
        Alarmas.cancelarTodo(contexto)
        TrabajoRefresco.cancelar(contexto)
        almacen.borrarSesion()
        inicio = null
        reloj = null
        pantalla = Pantalla.Activar
        mostrarError(Textos.registroPerdido(texto, emergenciaSinSalir))
    }

    private fun textoSinConexion(base: String): String =
        "No se pudo conectar con el servidor ($base). Revisa que el celular tenga internet" +
            if (modoPruebas && base.startsWith("http://")) {
                // Solo cuando apunta a la PC (modo Wi-Fi). Con el servidor en internet (https), el
                // consejo de la PC confundía al probar con datos móviles.
                ", que esté en el mismo Wi-Fi que la PC y que el modo Wi-Fi esté encendido."
            } else {
                " (Wi-Fi o datos móviles) y que la app tenga permitido usar los datos móviles."
            }

    /** Nombre del celular para que el administrador lo reconozca en la consola. */
    private fun modeloDelCelular(): String {
        val fabricante = (Build.MANUFACTURER ?: "").trim()
        val modelo = (Build.MODEL ?: "").trim()
        val tecnico = if (modelo.startsWith(fabricante, ignoreCase = true)) modelo else "$fabricante $modelo".trim()
        val visible = Settings.Global.getString(contexto.contentResolver, Settings.Global.DEVICE_NAME)?.trim()
        val texto = if (!visible.isNullOrEmpty() && !visible.equals(tecnico, ignoreCase = true)) {
            "$visible ($tecnico)"
        } else {
            tecnico
        }
        return texto.take(80)
    }

    private suspend fun pedir(llamada: () -> Api.Respuesta): Api.Respuesta =
        withContext(Dispatchers.IO) { llamada() }

    private companion object {
        const val RUTA_VERSION = "/api/app/v1/version"
        const val RUTA_ACTIVAR = "/api/app/v1/activar"
        const val RUTA_INICIO = "/api/app/v1/inicio"
        const val RUTA_AVISO = "/api/app/v1/consentimiento"
        const val RUTA_SALIR = "/api/app/v1/salir"
        const val RUTA_LECTURAS = "/api/app/v1/lecturas"
        const val RUTA_LLEGADA = "/api/app/v1/llegada"
        const val RUTA_EQUIPOS = "/api/app/v1/equipos"
        const val RUTA_REPORTES = "/api/app/v1/reportes"
        const val RUTA_ASISTENCIA = "/api/app/v1/asistencia"
        const val RUTA_SEMANA = "/api/app/v1/semana"
        const val RUTA_HORAS = "/api/app/v1/horas"

        /** Cuánto esperar una ubicación de este momento antes de reportar la llegada. */
        const val ESPERA_UBICACION_MS = 25_000L

        /** Cuánto esperar a que empiece el envío, si no estaba funcionando. */
        const val ESPERA_INICIO_MS = 3_000L

        /** Letras mínimas del motivo de «No asistiré» (lo exige el servidor, D62). */
        const val MINIMO_MOTIVO = 5
    }
}
