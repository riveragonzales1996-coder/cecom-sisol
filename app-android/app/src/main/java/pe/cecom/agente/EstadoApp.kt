package pe.cecom.agente

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import pe.cecom.agente.datos.Almacen
import pe.cecom.agente.datos.Api
import pe.cecom.agente.datos.Inicio
import pe.cecom.agente.datos.Modelos
import pe.cecom.agente.logica.RelojServidor
import pe.cecom.agente.logica.Validacion

/** Las pantallas de la app (F2.1). */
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

    private suspend fun cargarInicio(trasActivar: Boolean) {
        val base = servidor ?: return
        val secreto = almacen.secreto()
        if (secreto == null) {
            perderRegistro("Los datos de registro de este celular ya no se pueden leer. Pide un código nuevo al administrador.")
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
                reloj = RelojServidor(datos.ahora, SystemClock.elapsedRealtime())
                pantalla = when {
                    datos.versionMinima > BuildConfig.VERSION_CODE -> Pantalla.Actualizar(datos.versionMinima)
                    datos.aviso?.respuesta == "PENDIENTE" -> Pantalla.Aviso
                    trasActivar || !almacen.revisionVista -> Pantalla.Revision
                    pantalla == Pantalla.Aviso || pantalla == Pantalla.Revision -> pantalla
                    else -> Pantalla.Inicio
                }
            }
            is Api.Respuesta.Rechazo -> manejarRechazo(r)
            is Api.Respuesta.SinConexion ->
                if (inicio == null) {
                    pantalla = Pantalla.SinConexion(textoSinConexion(base))
                } else {
                    mostrarError(textoSinConexion(base))
                }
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
        if (inicio == null) arrancar()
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
    }
}
