package pe.cecom.agente.datos

import android.content.Context
import android.content.SharedPreferences
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.ProviderException
import pe.cecom.agente.logica.Registro

/**
 * Lo poco que la app guarda en el celular: la dirección del servidor, el secreto del celular
 * (cifrado, ver [Cifrado]) y el nombre del agente. Nada de esto se copia a la nube.
 *
 * @param cifrado con qué se cifra el secreto; solo las pruebas ponen otro (sin el almacén de llaves)
 */
class Almacen(contexto: Context, private val cifrado: CifradoDelSecreto = Cifrado) {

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

    /** Lo que pasó al leer el secreto del celular (hallazgos 231 y 254). */
    sealed interface Lectura {
        data class Listo(val secreto: String) : Lectura

        /** No hay registro guardado (nunca se activó, o se borró porque el servidor ya no lo reconoce). */
        data object SinSesion : Lectura

        /** Hay registro, pero ya no se podrá leer nunca (ver [Descifrado.Perdido]). */
        data object Perdido : Lectura

        /** Hay registro y no se pudo leer en este momento, ni reintentando: no se ha perdido nada. */
        data object NoSePudoAhora : Lectura
    }

    /**
     * Lee el secreto del celular. Hallazgos 231 y 254:
     *  - si ya se leyó bien desde que se abrió la app, vale esa copia en memoria: el almacén de
     *    llaves se usa una vez por arranque, no cientos de veces por turno. La copia solo vale para
     *    el mismo registro guardado: si se borró (por ejemplo, el servidor respondió 401) o se activó
     *    otro, no se usa;
     *  - si el almacén de llaves falla un instante, se reintenta ([Registro.INTENTOS_DE_LECTURA]
     *    veces, con una pausa corta) antes de responder «no se pudo ahora».
     */
    fun leerSecreto(): Lectura {
        val guardado = preferencias.getString(SECRETO, null) ?: return Lectura.SinSesion
        copia?.let { if (it.guardado == guardado) return Lectura.Listo(it.secreto) }
        val leido = Registro.leerConReintentos(
            intentos = Registro.INTENTOS_DE_LECTURA,
            pausa = { pausar() },
            noSePudo = { it == Descifrado.NoSePudoAhora },
            leer = { cifrado.descifrar(guardado) },
        )
        return when (leido) {
            is Descifrado.Texto -> {
                copia = Copia(guardado, leido.texto)
                // Si mientras se leía se borró el registro (otro hilo), la copia no se queda en memoria.
                if (preferencias.getString(SECRETO, null) != guardado) copia = null
                Lectura.Listo(leido.texto)
            }
            Descifrado.Perdido -> Lectura.Perdido
            Descifrado.NoSePudoAhora -> Lectura.NoSePudoAhora
        }
    }

    private fun pausar() {
        try {
            Thread.sleep(Registro.PAUSA_ENTRE_LECTURAS_MS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt() // quien esperaba fue cancelado: se deja anotado
        }
    }

    /**
     * Aperturas seguidas de la app en las que no se pudo leer el secreto (hallazgo 254). Vuelve a 0
     * apenas se lee bien.
     */
    var aperturasSinLeer: Int
        get() = preferencias.getInt(APERTURAS_SIN_LEER, 0)
        set(valor) {
            preferencias.edit().putInt(APERTURAS_SIN_LEER, valor).apply()
        }

    /** Guarda el registro de este celular. false si no se pudo guardar de forma segura. */
    fun guardarSesion(secreto: String, nombres: String, apellidos: String): Boolean {
        val textoCifrado = try {
            cifrado.cifrar(secreto)
        } catch (e: GeneralSecurityException) {
            return false
        } catch (e: IOException) {
            return false
        } catch (e: ProviderException) {
            return false
        }
        // Un registro nuevo: la copia en memoria del anterior ya no vale.
        copia = null
        return preferencias.edit()
            .putString(SECRETO, textoCifrado)
            .putString(NOMBRES, nombres)
            .putString(APELLIDOS, apellidos)
            .putBoolean(REVISION_VISTA, false)
            .remove(APERTURAS_SIN_LEER)
            .commit()
    }

    /** Quita el registro del celular: el secreto y la llave que lo cifraba (y lo de las alarmas). */
    fun borrarSesion(): Boolean {
        copia = null
        val hecho = preferencias.edit().remove(SECRETO).remove(NOMBRES).remove(APELLIDOS)
            .remove(FIN_TURNO).remove(DOBLE_TURNO_AVISADO).remove(EQUIPOS)
            .remove(TURNO_EMPEZADO).remove(FALTA_EMPEZAR).remove(INICIO_RECORDADO)
            .remove(AGENDA_RONDAS).remove(AGENDA_ASISTENCIA).remove(REPORTES_PENDIENTES)
            .remove(OCURRENCIAS_PENDIENTES).remove(EMERGENCIA_PENDIENTE).remove(BORRADOR_OCURRENCIA)
            .remove(APERTURAS_SIN_LEER)
            .commit()
        cifrado.borrarLlave()
        return hecho
    }

    // ------------------------------------------------------------------ turno (F2.2)

    /** Hasta cuándo dura el turno en curso, según el servidor (milisegundos); 0 si no hay. */
    var finTurnoMs: Long
        get() = preferencias.getLong(FIN_TURNO, 0L)
        set(valor) {
            preferencias.edit().putLong(FIN_TURNO, valor).apply()
        }

    /** D289: el último turno que el agente empezó (fecha y turno); null si ninguno. */
    var turnoEmpezado: String?
        get() = preferencias.getString(TURNO_EMPEZADO, null)
        set(valor) {
            preferencias.edit().putString(TURNO_EMPEZADO, valor).apply()
        }

    /** D289: si al turno en curso le falta «Empezar mi turno». Solo decide qué aviso se le muestra. */
    var faltaEmpezar: Boolean
        get() = preferencias.getBoolean(FALTA_EMPEZAR, false)
        set(valor) {
            preferencias.edit().putBoolean(FALTA_EMPEZAR, valor).apply()
        }

    /** D289: cuándo empieza el turno del recordatorio (milisegundos); 0 si no hay que insistir. */
    var inicioRecordadoMs: Long
        get() = preferencias.getLong(INICIO_RECORDADO, 0L)
        set(valor) {
            preferencias.edit().putLong(INICIO_RECORDADO, valor).apply()
        }

    /** De qué doble turno por marcar ya se avisó (D273), para no repetirlo en cada refresco; null si de ninguno. */
    var dobleTurnoAvisado: String?
        get() = preferencias.getString(DOBLE_TURNO_AVISADO, null)
        set(valor) {
            preferencias.edit().putString(DOBLE_TURNO_AVISADO, valor).apply()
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

    /** El volumen de alarma por devolver si el celular cierra la app mientras suena (D280). */
    var volumenPorDevolver: String?
        get() = preferencias.getString(VOLUMEN_POR_DEVOLVER, null)
        set(valor) {
            preferencias.edit().putString(VOLUMEN_POR_DEVOLVER, valor).apply()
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

    /**
     * La ocurrencia que el agente está escribiendo (hallazgo 244): su texto y la foto que la cámara
     * está tomando, por si Android cierra la app con la cámara delante. Se borra al enviar o cancelar.
     */
    var borradorOcurrencia: String?
        get() = preferencias.getString(BORRADOR_OCURRENCIA, null)
        set(valor) {
            preferencias.edit().putString(BORRADOR_OCURRENCIA, valor).apply()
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

    /** El secreto ya descifrado, junto al texto cifrado del que salió (para saber si sigue siendo ese). */
    private class Copia(val guardado: String, val secreto: String)

    private companion object {
        /**
         * Hallazgos 231 y 254: el secreto ya leído, mientras viva la app. Es de toda la app (hay un
         * [Almacen] en la pantalla, otro en el envío del turno y otro en el refresco). No baja la
         * seguridad: el secreto ya estaba en memoria en cada envío. Nunca se escribe en ningún lado.
         */
        @Volatile
        var copia: Copia? = null

        const val APERTURAS_SIN_LEER = "aperturas_sin_leer"
        const val SERVIDOR = "servidor"
        const val SECRETO = "secreto"
        const val NOMBRES = "nombres"
        const val APELLIDOS = "apellidos"
        const val REVISION_VISTA = "revision_vista"
        const val PEDIDO = "pedido_"
        const val FIN_TURNO = "fin_turno_ms"
        const val DOBLE_TURNO_AVISADO = "doble_turno_avisado"
        const val TURNO_EMPEZADO = "turno_empezado"
        const val FALTA_EMPEZAR = "falta_empezar"
        const val INICIO_RECORDADO = "inicio_recordado_ms"
        const val INTERVALO = "intervalo_seg"
        const val SECUENCIA = "secuencia"
        const val RELOJ_SERVIDOR = "reloj_servidor_ms"
        const val RELOJ_INTERNO = "reloj_interno_ms"
        const val RELOJ_ARRANQUE = "reloj_arranque"
        const val EQUIPOS = "equipos_turno"
        const val AGENDA_RONDAS = "agenda_rondas"
        const val AGENDA_ASISTENCIA = "agenda_asistencia"
        const val VOLUMEN_POR_DEVOLVER = "volumen_por_devolver"
        const val REPORTES_PENDIENTES = "reportes_pendientes"
        const val OCURRENCIAS_PENDIENTES = "ocurrencias_pendientes"
        const val BORRADOR_OCURRENCIA = "borrador_ocurrencia"
        const val EMERGENCIA_PENDIENTE = "emergencia_pendiente"
        const val EMERGENCIA_ENTREGADA = "emergencia_entregada"
        const val ENTREGADA_PRECISION = "emergencia_entregada_precision"
        const val ENTREGADA_HORA = "emergencia_entregada_hora"
    }
}
