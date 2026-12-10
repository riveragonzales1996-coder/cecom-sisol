package pe.cecom.agente

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import pe.cecom.agente.celular.Alarmas
import pe.cecom.agente.celular.Celular
import pe.cecom.agente.celular.EnvioDeReportes
import pe.cecom.agente.celular.Refresco
import pe.cecom.agente.celular.ServicioTurno
import pe.cecom.agente.celular.TrabajoRefresco
import pe.cecom.agente.celular.Vigia
import pe.cecom.agente.datos.Almacen
import pe.cecom.agente.datos.Api
import pe.cecom.agente.datos.Asistencia
import pe.cecom.agente.datos.Inicio
import pe.cecom.agente.datos.Modelos
import pe.cecom.agente.datos.ResultadoLlegada
import pe.cecom.agente.datos.ResultadoReporte
import pe.cecom.agente.datos.RondaAbierta
import pe.cecom.agente.logica.Botones
import pe.cecom.agente.logica.Equipos
import pe.cecom.agente.logica.Horas
import pe.cecom.agente.logica.RelojServidor
import pe.cecom.agente.logica.RespuestaAviso
import pe.cecom.agente.logica.Validacion

/** Las pantallas de la app (F2.1 a F2.3). */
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

    /** Respuesta de «Reportar mi llegada» (F2.2). */
    data class Llegada(val resultado: ResultadoLlegada) : Pantalla

    /** Relevo de equipos (D51). [uuid] evita registrarlo dos veces si hay que reintentar. */
    data class RelevoEquipos(val uuid: String) : Pantalla

    /** Respuesta de «Enviar mi reporte» (F2.3). */
    data class Reporte(val resultado: ResultadoReporte) : Pantalla

    /** «No asistiré»: el motivo (D62). [uuid] evita registrarlo dos veces si hay que reintentar. */
    data class NoAsistire(val uuid: String) : Pantalla
}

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
    val nombreApp: String = contexto.getString(R.string.app_name)

    var pantalla by mutableStateOf<Pantalla>(Pantalla.Cargando)
        private set
    var ocupado by mutableStateOf(false)
        private set
    var mensaje by mutableStateOf<Mensaje?>(null)
        private set
    var inicio by mutableStateOf<Inicio?>(null)
        private set

    /** Cambia cada vez que la app vuelve a la vista: la revisión del celular se recalcula. */
    var vueltas by mutableIntStateOf(0)
        private set

    private var reloj: RelojServidor? = null

    val servidor: String? get() = almacen.servidor ?: BuildConfig.SERVIDOR.ifEmpty { null }

    // ------------------------------------------------------------------ arranque

    fun arrancar() {
        val base = servidor
        if (base == null) {
            pantalla = if (modoPruebas) {
                Pantalla.Servidor
            } else {
                Pantalla.SinConexion("Esta versión de la app no tiene un servidor configurado.")
            }
            return
        }
        pantalla = Pantalla.Cargando
        alcance.launch {
            when (val r = pedir { Api(base, null).get(RUTA_VERSION) }) {
                is Api.Respuesta.Bien -> {
                    val minima = r.cuerpo.optInt("minima", 1)
                    when {
                        minima > BuildConfig.VERSION_CODE -> pantalla = Pantalla.Actualizar(minima)
                        almacen.tieneSesion() -> cargarInicio(trasActivar = false)
                        else -> pantalla = Pantalla.Activar
                    }
                }
                is Api.Respuesta.Rechazo ->
                    pantalla = Pantalla.SinConexion(r.mensaje.ifBlank { "El servidor respondió con un error (${r.estado})." })
                is Api.Respuesta.SinConexion -> pantalla = Pantalla.SinConexion(textoSinConexion(base))
            }
        }
    }

    /** Solo en la versión de pruebas. */
    fun cambiarServidor() {
        if (!modoPruebas) return
        mensaje = null
        pantalla = Pantalla.Servidor
    }

    fun guardarServidor(texto: String) {
        val base = when (val d = Validacion.direccionServidor(texto, redLocalPermitida = modoPruebas)) {
            is Validacion.Direccion.Invalida -> {
                mostrarError(d.motivo)
                return
            }
            is Validacion.Direccion.Valida -> d.base
        }
        if (ocupado) return
        ocupado = true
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
                ocupado = false
            }
        }
    }

    // ------------------------------------------------------------------ activación

    fun activar(dniEscrito: String, codigoEscrito: String) {
        val dni = Validacion.dni(dniEscrito)
        val codigo = Validacion.codigo(codigoEscrito)
        if (dni == null || codigo == null) {
            mostrarError("Revisa el DNI (8 números) y el código (8 letras y números).")
            return
        }
        val base = servidor ?: return
        if (ocupado) return
        ocupado = true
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
                ocupado = false
            }
        }
    }

    // ------------------------------------------------------------------ inicio

    fun recargar() {
        if (ocupado) return
        ocupado = true
        alcance.launch {
            try {
                cargarInicio(trasActivar = false)
            } finally {
                ocupado = false
            }
        }
    }

    /** Vuelve a leer el inicio sin mostrar errores de conexión (la pantalla se actualiza sola). */
    fun refrescar() {
        if (ocupado || inicio == null || pantalla != Pantalla.Inicio) return
        alcance.launch { cargarInicio(trasActivar = false, silencioso = true) }
    }

    private suspend fun cargarInicio(trasActivar: Boolean, silencioso: Boolean = false) {
        val base = servidor ?: return
        val secreto = almacen.secreto()
        if (secreto == null) {
            // Si ya no hay sesión guardada, la borró el envío del turno porque el servidor no
            // reconoció el celular: vale el mensaje de siempre («ya no está registrado»).
            perderRegistro(
                if (almacen.tieneSesion()) {
                    "Los datos de registro de este celular ya no se pueden leer. Pide un código nuevo al administrador."
                } else {
                    null
                },
            )
            return
        }
        when (val r = pedir { Api(base, secreto).get(RUTA_INICIO) }) {
            is Api.Respuesta.Bien -> {
                val datos = Modelos.inicio(r.cuerpo)
                if (datos == null) {
                    pantalla = Pantalla.SinConexion("El servidor envió datos que esta versión de la app no entiende.")
                    return
                }
                inicio = datos
                val relojInterno = SystemClock.elapsedRealtime()
                reloj = RelojServidor(datos.ahora, relojInterno)
                almacen.guardarRelojServidor(datos.ahora.toEpochMilli(), relojInterno, Celular.arranque(contexto))
                pantalla = when {
                    datos.versionMinima > BuildConfig.VERSION_CODE -> Pantalla.Actualizar(datos.versionMinima)
                    RespuestaAviso.mostrarSolo(datos.aviso?.respuesta) -> Pantalla.Aviso
                    trasActivar || !almacen.revisionVista -> Pantalla.Revision
                    pantalla == Pantalla.Aviso || pantalla == Pantalla.Revision -> pantalla
                    pantalla is Pantalla.Llegada || pantalla is Pantalla.RelevoEquipos -> pantalla
                    pantalla is Pantalla.Reporte || pantalla is Pantalla.NoAsistire -> pantalla
                    else -> Pantalla.Inicio
                }
                if (pantalla is Pantalla.Actualizar) {
                    // Una versión que el servidor ya no acepta no sigue enviando.
                    ServicioTurno.detener(contexto)
                    Alarmas.cancelarTodo(contexto)
                } else {
                    revisarTurno(avisar = false)
                    prepararAlarmas(datos)
                    enviarReportesGuardados(base, secreto)
                }
            }
            is Api.Respuesta.Rechazo ->
                if (!silencioso || r.estado == 401) manejarRechazo(r)
            is Api.Respuesta.SinConexion ->
                if (inicio == null) {
                    pantalla = Pantalla.SinConexion(textoSinConexion(base))
                } else if (!silencioso) {
                    mostrarError(textoSinConexion(base))
                }
        }
    }

    // ------------------------------------------------------------------ turno (F2.2)

    /**
     * Si es momento de enviar la ubicación (regla 8): el aviso aceptado y el turno en curso, o el
     * que empieza dentro de 10 minutos (con la hora del servidor; ver [Horas.enTurno]).
     */
    fun turnoActivo(): Boolean {
        val datos = inicio ?: return false
        if (datos.aviso?.respuesta != "ACEPTO") return false
        val t = datos.turno ?: return false
        return Horas.enTurno(horaServidor() ?: datos.ahora, t.inicio, t.fin)
    }

    fun ubicacionPermitida(): Boolean = Celular.tienePrecisa(contexto)

    private fun claveTurno(): String? = inicio?.turno?.let { "${it.fecha}|${it.turno}" }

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

    /** El agente toca «Empezar a enviar mi ubicación» (por ejemplo, tras reiniciar el celular). */
    fun empezarEnvio() {
        mensaje = null
        revisarTurno(avisar = true)
    }

    /**
     * Empieza el envío si toca, o lo detiene si el agente no aceptó el aviso. Solo se puede empezar
     * con la app a la vista (Android lo exige para usar la ubicación).
     */
    private fun revisarTurno(avisar: Boolean) {
        val datos = inicio ?: return
        when (datos.aviso?.respuesta) {
            "ACEPTO" -> Unit
            // No acepta: se detiene y se borra lo que quedaba por enviar (regla 8).
            "NO_ACEPTO" -> {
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
            recordarProximo(datos)
            return
        }
        datos.turno?.let { almacen.finTurnoMs = it.fin.toEpochMilli() }
        if (ServicioTurno.activo) {
            // La app volvió a la vista: una vuelta ahora (por ejemplo, un retén al que acaban de enviar).
            ServicioTurno.despertar()
            return
        }
        if (!Celular.tienePrecisa(contexto)) {
            if (avisar) mostrarError("Falta el permiso de ubicación precisa: actívalo en «Revisión del celular».")
            return
        }
        if (!ServicioTurno.iniciar(contexto)) {
            // Por ejemplo, la app dejó de estar a la vista justo antes: el vigía le avisará al agente.
            Vigia.programar(contexto)
            if (avisar) mostrarError("No se pudo empezar el envío de tu ubicación. Cierra la app y vuelve a abrirla.")
        }
    }

    /**
     * Programa el recordatorio de 9 minutos antes del próximo turno (contado con la hora del
     * servidor), cuando la app ya puede empezar el envío. Si ya no hay un turno próximo, lo quita.
     */
    private fun recordarProximo(datos: Inicio) {
        val t = datos.turno
        if (t == null || t.estado != "PROXIMO") {
            Vigia.cancelarRecordatorio(contexto)
            return
        }
        val falta = Horas.faltaParaRecordar(horaServidor() ?: datos.ahora, t.inicio) ?: return
        Vigia.recordarInicio(contexto, falta.toMillis())
    }

    /**
     * «Reportar mi llegada»: primero toma y envía una ubicación de este momento; después el servidor
     * decide con sus reglas y su hora (D164). La app nunca decide si el agente llegó.
     */
    fun reportarLlegada() {
        val base = servidor ?: return
        val secreto = almacen.secreto()
        if (secreto == null) {
            perderRegistro(null)
            return
        }
        if (ocupado) return
        ocupado = true
        mensaje = null
        alcance.launch {
            try {
                if (!ServicioTurno.activo) {
                    // Si el envío no estaba funcionando, se empieza (la app está a la vista).
                    revisarTurno(avisar = true)
                    withTimeoutOrNull(ESPERA_INICIO_MS) { while (!ServicioTurno.activo) delay(200) }
                }
                ServicioTurno.enviarAhora(ESPERA_UBICACION_MS)
                when (val r = pedir { Api(base, secreto).post(RUTA_LLEGADA, JSONObject()) }) {
                    is Api.Respuesta.Bien -> {
                        val resultado = Modelos.llegada(r.cuerpo)
                            ?: ResultadoLlegada("RESPUESTA_INVALIDA", "El servidor respondió algo que la app no entiende.", null)
                        if (resultado.codigo == "DENTRO") ServicioTurno.olvidarLlegada()
                        pantalla = Pantalla.Llegada(resultado)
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
                        else -> pantalla = Pantalla.Llegada(
                            ResultadoLlegada(
                                r.codigo.ifBlank { "ERROR" },
                                r.mensaje.ifBlank { "El servidor respondió con un error (código ${r.estado})." },
                                null,
                            ),
                        )
                    }
                    is Api.Respuesta.SinConexion -> pantalla = Pantalla.Llegada(
                        ResultadoLlegada(
                            "SIN_CONEXION",
                            textoSinConexion(base) + " Tus ubicaciones quedan guardadas y se envían " +
                                "solas al volver la señal. Después vuelve a tocar «Reportar mi llegada».",
                            null,
                        ),
                    )
                }
            } finally {
                ocupado = false
            }
        }
    }

    fun abrirEquipos() {
        mensaje = null
        pantalla = Pantalla.RelevoEquipos(UUID.randomUUID().toString())
    }

    /** Envía el relevo de equipos (D51, D70). Lo no marcado queda como faltante; el relevo sigue. */
    fun enviarEquipos(uuid: String, recibidos: Set<String>, arma: Boolean, armaRecibidos: Set<String>, comentario: String) {
        val base = servidor ?: return
        val secreto = almacen.secreto()
        if (secreto == null) {
            perderRegistro(null)
            return
        }
        if (ocupado) return
        ocupado = true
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
                ocupado = false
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

    /** Si ya tiene su reporte en esa ronda (lo dijo el servidor, o este celular ya lo envió). */
    fun rondaHecha(ronda: RondaAbierta): Boolean =
        ronda.hecha || Alarmas.rondaHecha(contexto, ronda.hora.toEpochMilli())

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
        val secreto = almacen.secreto()
        if (secreto == null) {
            perderRegistro(null)
            return
        }
        val ronda = rondaAbierta() ?: return
        if (ocupado) return
        ocupado = true
        mensaje = null
        Alarmas.callar(contexto)
        alcance.launch {
            try {
                if (!ServicioTurno.activo) {
                    // Si el envío no estaba funcionando, se empieza (la app está a la vista).
                    revisarTurno(avisar = true)
                    withTimeoutOrNull(ESPERA_INICIO_MS) { while (!ServicioTurno.activo) delay(200) }
                }
                ServicioTurno.enviarAhora(ESPERA_UBICACION_MS)
                val uuid = UUID.randomUUID().toString()
                val hecho = SystemClock.elapsedRealtime()
                val horaCelular = Instant.now()
                val respuesta = pedir {
                    Api(base, secreto).post(
                        RUTA_REPORTES,
                        Modelos.cuerpoReporte(uuid, horaCelular, SystemClock.elapsedRealtime() - hecho),
                    )
                }
                when (respuesta) {
                    is Api.Respuesta.Bien -> {
                        val resultado = Modelos.resultadoReporte(respuesta.cuerpo)
                            ?: ResultadoReporte("RESPUESTA_INVALIDA", false, "El servidor respondió algo que la app no entiende.", null, null)
                        if (resultado.aceptado) Alarmas.marcarRondaHecha(contexto, ronda.hora.toEpochMilli())
                        resultado.reportes?.let { Alarmas.guardarRondas(contexto, it, inicio?.turno?.fin) }
                        pantalla = Pantalla.Reporte(resultado)
                        cargarInicio(trasActivar = false, silencioso = true)
                    }
                    is Api.Respuesta.Rechazo -> when {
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
                        )
                    }
                    is Api.Respuesta.SinConexion -> {
                        EnvioDeReportes.guardar(contexto, uuid, horaCelular, hecho, ronda.hora.toEpochMilli())
                        // Ya respondió: deja de sonar.
                        Alarmas.marcarRondaHecha(contexto, ronda.hora.toEpochMilli())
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
                        )
                    }
                }
            } finally {
                ocupado = false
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
        val secreto = almacen.secreto()
        if (secreto == null) {
            perderRegistro(null)
            return
        }
        if (ocupado) return
        val texto = motivo?.trim().orEmpty()
        if (!asistira && texto.codePointCount(0, texto.length) < MINIMO_MOTIVO) {
            mostrarError("Escribe por qué no asistirás (al menos $MINIMO_MOTIVO letras).")
            return
        }
        ocupado = true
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
                ocupado = false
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
    }

    /** Para avisar una sola vez si el celular no deja programar las alarmas. */
    private var avisoAlarmas = false

    /** Los reportes que quedaron guardados sin señal (D198): se envían después de las ubicaciones. */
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
        val secreto = almacen.secreto()
        if (secreto == null) {
            perderRegistro(null)
            return
        }
        if (ocupado) return
        ocupado = true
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
                ocupado = false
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
        pantalla = if (inicio != null) Pantalla.Inicio else Pantalla.Cargando
        if (inicio == null) arrancar()
    }

    /** El agente quita su cuenta de este celular. Hace falta conexión: así la base lo sabe. */
    fun salir() {
        val base = servidor ?: return
        val secreto = almacen.secreto()
        if (secreto == null) {
            perderRegistro(null)
            return
        }
        if (ocupado) return
        ocupado = true
        mensaje = null
        alcance.launch {
            try {
                when (val r = pedir { Api(base, secreto).post(RUTA_SALIR, JSONObject()) }) {
                    is Api.Respuesta.Bien -> {
                        ServicioTurno.detenerYBorrar(contexto)
                        Alarmas.cancelarTodo(contexto)
                        TrabajoRefresco.cancelar(contexto)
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
                ocupado = false
            }
        }
    }

    // ------------------------------------------------------------------ apoyo

    fun alVolver() {
        vueltas++
        // Con la app a la vista, la alarma deja de sonar (el aviso queda mientras falte responder).
        Alarmas.callar(contexto)
        refrescar()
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
        if (inicio == null) pantalla = Pantalla.SinConexion(texto) else mostrarError(texto)
    }

    /** El servidor ya no reconoce este celular (bloqueado, vencido o con otro celular activo). */
    private fun perderRegistro(texto: String?) {
        ServicioTurno.detenerYBorrar(contexto)
        Alarmas.cancelarTodo(contexto)
        TrabajoRefresco.cancelar(contexto)
        almacen.borrarSesion()
        inicio = null
        reloj = null
        pantalla = Pantalla.Activar
        mostrarError(texto ?: "Este celular ya no está registrado. Pide un código nuevo al administrador.")
    }

    private fun textoSinConexion(base: String): String =
        "No se pudo conectar con el servidor ($base). Revisa que el celular tenga internet" +
            if (modoPruebas) {
                ", que esté en el mismo Wi-Fi que la PC y que el modo Wi-Fi esté encendido."
            } else {
                "."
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
        const val RUTA_LLEGADA = "/api/app/v1/llegada"
        const val RUTA_EQUIPOS = "/api/app/v1/equipos"
        const val RUTA_REPORTES = "/api/app/v1/reportes"
        const val RUTA_ASISTENCIA = "/api/app/v1/asistencia"

        /** Cuánto esperar una ubicación de este momento antes de reportar la llegada. */
        const val ESPERA_UBICACION_MS = 25_000L

        /** Cuánto esperar a que empiece el envío, si no estaba funcionando. */
        const val ESPERA_INICIO_MS = 3_000L

        /** Letras mínimas del motivo de «No asistiré» (lo exige el servidor, D62). */
        const val MINIMO_MOTIVO = 5
    }
}
