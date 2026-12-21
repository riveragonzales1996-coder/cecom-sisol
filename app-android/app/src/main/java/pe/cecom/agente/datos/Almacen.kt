package pe.cecom.agente.datos

import android.content.Context
import android.content.SharedPreferences
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.ProviderException

/**
 * Lo poco que la app guarda en el celular: la dirección del servidor, el secreto del celular
 * (cifrado, ver [Cifrado]) y el nombre del agente. Nada de esto se copia a la nube.
 */
class Almacen(contexto: Context) {

    private val preferencias: SharedPreferences =
        contexto.getSharedPreferences("cecom_agente", Context.MODE_PRIVATE)

    /** Dirección del servidor guardada (solo cuenta en la versión de depuración, D233). */
    var servidor: String?
        get() = preferencias.getString(SERVIDOR, null)
        set(valor) {
            preferencias.edit().putString(SERVIDOR, valor).apply()
        }

    /** Si el agente ya pasó por la revisión del celular después de activar. */
    var revisionVista: Boolean
        get() = preferencias.getBoolean(REVISION_VISTA, false)
        set(valor) {
            preferencias.edit().putBoolean(REVISION_VISTA, valor).apply()
        }

    val nombres: String get() = preferencias.getString(NOMBRES, null) ?: ""

    fun tieneSesion(): Boolean = preferencias.contains(SECRETO)

    /** El secreto del celular; null si no hay o si ya no se puede leer. */
    fun secreto(): String? = preferencias.getString(SECRETO, null)?.let { Cifrado.descifrar(it) }

    /** Guarda el registro de este celular. false si no se pudo guardar de forma segura. */
    fun guardarSesion(secreto: String, nombres: String, apellidos: String): Boolean {
        val cifrado = try {
            Cifrado.cifrar(secreto)
        } catch (e: GeneralSecurityException) {
            return false
        } catch (e: IOException) {
            return false
        } catch (e: ProviderException) {
            return false
        }
        return preferencias.edit()
            .putString(SECRETO, cifrado)
            .putString(NOMBRES, nombres)
            .putString(APELLIDOS, apellidos)
            .putBoolean(REVISION_VISTA, false)
            .commit()
    }

    /** Quita el registro del celular: el secreto y la llave que lo cifraba (y lo de las alarmas). */
    fun borrarSesion(): Boolean {
        val hecho = preferencias.edit().remove(SECRETO).remove(NOMBRES).remove(APELLIDOS)
            .remove(FIN_TURNO).remove(EQUIPOS)
            .remove(AGENDA_RONDAS).remove(AGENDA_ASISTENCIA).remove(REPORTES_PENDIENTES)
            .remove(OCURRENCIAS_PENDIENTES).remove(EMERGENCIA_PENDIENTE)
            .commit()
        Cifrado.borrarLlave()
        return hecho
    }

    // ------------------------------------------------------------------ turno (F2.2)

    /** Hasta cuándo dura el turno en curso, según el servidor (milisegundos); 0 si no hay. */
    var finTurnoMs: Long
        get() = preferencias.getLong(FIN_TURNO, 0L)
        set(valor) {
            preferencias.edit().putLong(FIN_TURNO, valor).apply()
        }

    /** Cada cuántos segundos enviar la ubicación (lo dice el servidor). */
    var intervaloSeg: Int
        get() = preferencias.getInt(INTERVALO, 0)
        set(valor) {
            preferencias.edit().putInt(INTERVALO, valor).apply()
        }

    /** Número de cada ubicación tomada: así el servidor ve si alguna se perdió en el camino. */
    @Synchronized
    fun siguienteSecuencia(): Int {
        val siguiente = (preferencias.getInt(SECUENCIA, 0) + 1).coerceAtLeast(1)
        preferencias.edit().putInt(SECUENCIA, siguiente).apply()
        return siguiente
    }

    /**
     * Guarda la hora del servidor junto con el reloj interno del celular en ese momento, para
     * contar la hora del servidor sin depender de la hora del celular (D168).
     */
    fun guardarRelojServidor(horaServidorMs: Long, relojInternoMs: Long, arranque: Int?) {
        preferencias.edit()
            .putLong(RELOJ_SERVIDOR, horaServidorMs)
            .putLong(RELOJ_INTERNO, relojInternoMs)
            .putInt(RELOJ_ARRANQUE, arranque ?: -1)
            .apply()
    }

    /** La hora del servidor ahora; null si no se sabe (por ejemplo, el celular se reinició). */
    fun horaServidorMs(relojInternoAhoraMs: Long, arranqueAhora: Int?): Long? {
        val base = preferencias.getLong(RELOJ_SERVIDOR, 0L)
        val arranque = preferencias.getInt(RELOJ_ARRANQUE, -1)
        if (base == 0L || arranqueAhora == null || arranque != arranqueAhora) return null
        return base + (relojInternoAhoraMs - preferencias.getLong(RELOJ_INTERNO, 0L))
    }

    /** Si el agente ya envió el relevo de equipos de ese turno (clave: fecha y turno). */
    fun equiposEnviados(clave: String): Boolean = preferencias.getString(EQUIPOS, null) == clave

    fun anotarEquipos(clave: String) {
        preferencias.edit().putString(EQUIPOS, clave).apply()
    }

    // ------------------------------------------------------------------ alarmas (F2.3)

    /** Las rondas que le tocan (lo dijo el servidor), para sonar aunque la app esté cerrada. */
    var agendaRondas: String?
        get() = preferencias.getString(AGENDA_RONDAS, null)
        set(valor) {
            preferencias.edit().putString(AGENDA_RONDAS, valor).apply()
        }

    /** La confirmación de asistencia de su próximo turno. */
    var agendaAsistencia: String?
        get() = preferencias.getString(AGENDA_ASISTENCIA, null)
        set(valor) {
            preferencias.edit().putString(AGENDA_ASISTENCIA, valor).apply()
        }

    /** Reportes hechos sin señal, para enviarlos al volver la señal (D198). */
    var reportesPendientes: String?
        get() = preferencias.getString(REPORTES_PENDIENTES, null)
        set(valor) {
            preferencias.edit().putString(REPORTES_PENDIENTES, valor).commit()
        }

    /** Ocurrencias escritas sin señal, con sus fotos en la carpeta de la app (F2.4). */
    var ocurrenciasPendientes: String?
        get() = preferencias.getString(OCURRENCIAS_PENDIENTES, null)
        set(valor) {
            preferencias.edit().putString(OCURRENCIAS_PENDIENTES, valor).commit()
        }

    /** La emergencia que todavía no llegó al servidor (se reintenta sola hasta 30 minutos, F2.4). */
    var emergenciaPendiente: String?
        get() = preferencias.getString(EMERGENCIA_PENDIENTE, null)
        set(valor) {
            preferencias.edit().putString(EMERGENCIA_PENDIENTE, valor).commit()
        }

    /**
     * La última emergencia que llegó al servidor (su número). Hallazgo 186: así la pantalla sabe si
     * la emergencia que ya no está guardada la envió el fondo o si nunca salió.
     */
    val emergenciaEntregada: String?
        get() = preferencias.getString(EMERGENCIA_ENTREGADA, null)

    /**
     * Precisión (metros) y hora de la ubicación con la que llegó esa última emergencia; null si llegó
     * sin ella. Hallazgo 203: así la pantalla sabe si la que encontró después todavía falta enviarla.
     */
    val entregadaPrecision: Double?
        get() = preferencias.getString(ENTREGADA_PRECISION, null)?.toDoubleOrNull()
    val entregadaHoraMs: Long?
        get() = preferencias.getString(ENTREGADA_HORA, null)?.toLongOrNull()

    fun anotarEntregada(uuid: String, precisionM: Double?, horaMs: Long?) {
        preferencias.edit()
            .putString(EMERGENCIA_ENTREGADA, uuid)
            .putString(ENTREGADA_PRECISION, precisionM?.toString())
            .putString(ENTREGADA_HORA, horaMs?.toString())
            .commit()
    }

    /** Para saber si ya se pidió un permiso (si se negó dos veces, hay que ir a los ajustes). */
    fun yaSePidio(permiso: String): Boolean = preferencias.getBoolean(PEDIDO + permiso, false)

    fun anotarPedido(permiso: String) {
        preferencias.edit().putBoolean(PEDIDO + permiso, true).apply()
    }

    private companion object {
        const val SERVIDOR = "servidor"
        const val SECRETO = "secreto"
        const val NOMBRES = "nombres"
        const val APELLIDOS = "apellidos"
        const val REVISION_VISTA = "revision_vista"
        const val PEDIDO = "pedido_"
        const val FIN_TURNO = "fin_turno_ms"
        const val INTERVALO = "intervalo_seg"
        const val SECUENCIA = "secuencia"
        const val RELOJ_SERVIDOR = "reloj_servidor_ms"
        const val RELOJ_INTERNO = "reloj_interno_ms"
        const val RELOJ_ARRANQUE = "reloj_arranque"
        const val EQUIPOS = "equipos_turno"
        const val AGENDA_RONDAS = "agenda_rondas"
        const val AGENDA_ASISTENCIA = "agenda_asistencia"
        const val REPORTES_PENDIENTES = "reportes_pendientes"
        const val OCURRENCIAS_PENDIENTES = "ocurrencias_pendientes"
        const val EMERGENCIA_PENDIENTE = "emergencia_pendiente"
        const val EMERGENCIA_ENTREGADA = "emergencia_entregada"
        const val ENTREGADA_PRECISION = "emergencia_entregada_precision"
        const val ENTREGADA_HORA = "emergencia_entregada_hora"
    }
}
