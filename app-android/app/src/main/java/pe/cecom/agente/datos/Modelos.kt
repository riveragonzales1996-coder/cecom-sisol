package pe.cecom.agente.datos

import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeParseException
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import pe.cecom.agente.logica.Cola
import pe.cecom.agente.logica.Equipos
import pe.cecom.agente.logica.Pendiente

/** Aviso de uso de la ubicación y la última respuesta del agente (ACEPTO, NO_ACEPTO o PENDIENTE). */
data class Aviso(
    val version: String,
    val texto: String,
    val borrador: Boolean,
    val respuesta: String,
    val respondido: Instant?,
)

/** El turno en curso del agente o el próximo (estado EN_CURSO o PROXIMO). */
data class Turno(
    val tipo: String,
    val fecha: LocalDate,
    val turno: String,
    val inicio: Instant,
    val fin: Instant,
    val estado: String,
    val sede: String?,
    val direccion: String?,
    val zona: String?,
    val relevo: String?,
    /** PENDIENTE (tiene un puesto al que llegar), REGISTRADA (ya llegó) o null. Lo dice el servidor. */
    val llegada: String? = null,
    /** Si ya llegó y falta registrar el relevo de equipos de ese puesto. Lo dice el servidor. */
    val equiposPendientes: Boolean = false,
)

/** La ronda abierta (F2.3): desde cuándo, hasta cuándo puede reportarse y si ya lo hizo. */
data class RondaAbierta(val hora: Instant, val cierra: Instant, val hecha: Boolean)

/**
 * Las rondas de su turno que le tocan. Lo dice el servidor, y solo si está en servicio (D141) y
 * aceptó el aviso de ubicación (D173).
 */
data class Reportes(val abierta: RondaAbierta?, val proximas: List<Instant>, val toleranciaMin: Int)

/**
 * La confirmación de asistencia de su próximo turno (D62). No usa la ubicación.
 *
 * @param abierta si ya puede responder (desde que se abre hasta que empieza el turno)
 * @param respuesta CONFIRMO, NO_IRA o null si todavía no respondió
 */
data class Asistencia(
    val fecha: LocalDate,
    val turno: String,
    val inicio: Instant,
    val puesto: String?,
    val abre: Instant,
    val alerta: Instant,
    val abierta: Boolean,
    val respuesta: String?,
    val respondida: Instant?,
    val motivo: String?,
)

/** Respuesta de «Enviar mi reporte» (F2.3). */
data class ResultadoReporte(
    val codigo: String,
    val aceptado: Boolean,
    val mensaje: String,
    val ronda: String?,
    val reportes: Reportes?,
)

/** Respuesta de la confirmación de asistencia (F2.3). */
data class ResultadoAsistencia(val codigo: String, val mensaje: String, val asistencia: Asistencia?)

/** Todo lo que muestra la pantalla de inicio (GET /api/app/v1/inicio). */
data class Inicio(
    val ahora: Instant,
    val nombres: String,
    val apellidos: String,
    val aviso: Aviso?,
    val turno: Turno?,
    val versionMinima: Int,
    val reportes: Reportes? = null,
    val asistencia: Asistencia? = null,
)

/**
 * Respuesta a un envío de ubicaciones (POST /api/app/v1/lecturas).
 *
 * @param seguir si hay que seguir enviando (el agente está en su turno y tiene a dónde ir)
 * @param finTurno cuándo termina su turno, según el servidor; null si no tiene turno ahora
 */
data class Recibido(
    val aceptadas: Int,
    val repetidas: Int,
    val descartadas: Int,
    val seguir: Boolean,
    val intervaloSeg: Int,
    val finTurno: Instant?,
)

/** Respuesta de «Reportar mi llegada» (o de un envío que validó la llegada). */
data class ResultadoLlegada(val codigo: String, val mensaje: String, val distanciaM: Double?)

data class RespuestaEnvio(val recibido: Recibido, val llegada: ResultadoLlegada?, val reportes: Reportes? = null)

/** Respuesta del relevo de equipos: lo que faltó (códigos de logica/Equipos.kt). */
data class RegistroEquipos(val codigo: String, val faltantes: List<String>, val mensaje: String)

/**
 * Estado del celular que se envía con las ubicaciones (D189).
 *
 * @param permiso PRECISA, APROXIMADA o NINGUNO
 */
data class EstadoDelCelular(
    val gpsActivo: Boolean,
    val permiso: String,
    val ahorroBateria: Boolean,
    val version: String,
)

/** Lectura de lo que envía el servidor. Si falta algo obligatorio, devuelve null. */
object Modelos {

    fun respuestaEnvio(o: JSONObject): RespuestaEnvio? = try {
        val r = o.getJSONObject("recibido")
        RespuestaEnvio(
            recibido = Recibido(
                aceptadas = r.optInt("aceptadas", 0),
                repetidas = r.optInt("repetidas", 0),
                descartadas = r.optInt("descartadas", 0),
                seguir = r.getBoolean("seguir"),
                intervaloSeg = r.optInt("intervaloSeg", Cola.INTERVALO_POR_DEFECTO_SEG),
                finTurno = r.texto("finTurno")?.let { Instant.parse(it) },
            ),
            llegada = if (o.isNull("llegada")) null else o.optJSONObject("llegada")?.let { leerLlegada(it) },
            reportes = opcional { o.optJSONObject("reportes")?.let { leerReportes(it) } },
        )
    } catch (e: JSONException) {
        null
    } catch (e: DateTimeParseException) {
        null
    }

    fun llegada(o: JSONObject): ResultadoLlegada? = try {
        leerLlegada(o)
    } catch (e: JSONException) {
        null
    }

    fun equipos(o: JSONObject): RegistroEquipos? = try {
        val lista = o.getJSONArray("faltantes")
        RegistroEquipos(
            codigo = o.getString("codigo"),
            faltantes = (0 until lista.length()).map { lista.getString(it) },
            mensaje = o.optString("mensaje", ""),
        )
    } catch (e: JSONException) {
        null
    }

    private fun leerLlegada(o: JSONObject) = ResultadoLlegada(
        codigo = o.getString("codigo"),
        mensaje = o.optString("mensaje", ""),
        distanciaM = if (o.isNull("distanciaM") || !o.has("distanciaM")) null else o.optDouble("distanciaM"),
    )

    /** Cuerpo de POST /lecturas: el lote de ubicaciones y, si se tiene, el estado del celular. */
    fun cuerpoLecturas(lote: List<Pendiente>, edadMs: (Pendiente) -> Long?, celular: EstadoDelCelular?): JSONObject {
        val lecturas = JSONArray()
        for (p in lote) {
            val l = JSONObject()
                .put("uuid", p.uuid)
                .put("latitud", p.latitud)
                .put("longitud", p.longitud)
                .put("precision", p.precision)
                .put("horaCelular", Instant.ofEpochMilli(p.horaCelularMs).toString())
                .put("secuencia", p.secuencia)
                .put("simulada", p.simulada)
            p.bateria?.let { l.put("bateria", it) }
            edadMs(p)?.let { l.put("edadMs", it) }
            p.proveedor?.let { l.put("proveedor", it) }
            lecturas.put(l)
        }
        val cuerpo = JSONObject().put("lecturas", lecturas)
        if (celular != null) {
            cuerpo.put(
                "celular",
                JSONObject()
                    .put("gpsActivo", celular.gpsActivo)
                    .put("permiso", celular.permiso)
                    .put("ahorroBateria", celular.ahorroBateria)
                    .put("version", celular.version),
            )
        }
        return cuerpo
    }

    /** Cuerpo de POST /equipos. El mismo [uuid] en un reintento evita registrarlo dos veces. */
    fun cuerpoEquipos(
        uuid: String,
        recibidos: List<String>,
        arma: Boolean,
        armaRecibidos: List<String>,
        comentario: String,
        horaCelular: Instant,
    ): JSONObject {
        val cuerpo = JSONObject()
            .put("uuid", uuid)
            .put("recibidos", JSONArray(recibidos))
            .put("arma", arma)
            .put("armaRecibidos", JSONArray(if (arma) armaRecibidos else emptyList<String>()))
            .put("horaCelular", horaCelular.toString())
        val texto = comentario.trim().take(Equipos.MAXIMO_COMENTARIO)
        if (texto.isNotEmpty()) cuerpo.put("comentario", texto)
        return cuerpo
    }

    fun inicio(o: JSONObject): Inicio? = try {
        val agente = o.getJSONObject("agente")
        Inicio(
            ahora = Instant.parse(o.getString("ahora")),
            nombres = agente.getString("nombres"),
            apellidos = agente.getString("apellidos"),
            aviso = o.optJSONObject("aviso")?.let { leerAviso(it) },
            turno = o.optJSONObject("turno")?.let { leerTurno(it) },
            versionMinima = o.optJSONObject("parametros")?.optInt("versionMinima", 1) ?: 1,
            // Si una parte nueva llega mal, la app sigue funcionando sin ella (no suena, pero entra).
            reportes = opcional { o.optJSONObject("reportes")?.let { leerReportes(it) } },
            asistencia = opcional { o.optJSONObject("asistencia")?.let { leerAsistencia(it) } },
        )
    } catch (e: JSONException) {
        null
    } catch (e: DateTimeParseException) {
        null
    }

    fun aviso(o: JSONObject): Aviso? = try {
        leerAviso(o)
    } catch (e: JSONException) {
        null
    } catch (e: DateTimeParseException) {
        null
    }

    private fun leerAviso(o: JSONObject) = Aviso(
        version = o.getString("version"),
        texto = o.getString("texto"),
        borrador = o.optBoolean("borrador", true),
        respuesta = o.texto("respuesta") ?: "PENDIENTE",
        respondido = o.texto("respondido")?.let { Instant.parse(it) },
    )

    private fun leerTurno(o: JSONObject) = Turno(
        tipo = o.getString("tipo"),
        fecha = LocalDate.parse(o.getString("fecha")),
        turno = o.getString("turno"),
        inicio = Instant.parse(o.getString("inicio")),
        fin = Instant.parse(o.getString("fin")),
        estado = o.getString("estado"),
        sede = o.texto("sede"),
        direccion = o.texto("direccion"),
        zona = o.texto("zona"),
        relevo = o.texto("relevo"),
        llegada = o.texto("llegada"),
        equiposPendientes = o.optBoolean("equiposPendientes", false),
    )

    fun resultadoReporte(o: JSONObject): ResultadoReporte? = try {
        ResultadoReporte(
            codigo = o.getString("codigo"),
            aceptado = o.optBoolean("aceptado", false),
            mensaje = o.optString("mensaje", ""),
            ronda = o.texto("ronda"),
            reportes = opcional { o.optJSONObject("reportes")?.let { leerReportes(it) } },
        )
    } catch (e: JSONException) {
        null
    }

    fun resultadoAsistencia(o: JSONObject): ResultadoAsistencia? = try {
        ResultadoAsistencia(
            codigo = o.getString("codigo"),
            mensaje = o.optString("mensaje", ""),
            asistencia = opcional { o.optJSONObject("asistencia")?.let { leerAsistencia(it) } },
        )
    } catch (e: JSONException) {
        null
    }

    /**
     * Cuerpo de POST /reportes. [edadMs]: cuánto tardó desde que el agente lo hizo, medido con el
     * reloj interno (D168); null si el celular se reinició entre medias.
     */
    fun cuerpoReporte(uuid: String, horaCelular: Instant, edadMs: Long?): JSONObject {
        val cuerpo = JSONObject().put("uuid", uuid).put("horaCelular", horaCelular.toString())
        if (edadMs != null) cuerpo.put("edadMs", edadMs)
        return cuerpo
    }

    /** Cuerpo de POST /asistencia. Sin ubicación (regla 8). */
    fun cuerpoAsistencia(uuid: String, asistira: Boolean, motivo: String?, horaCelular: Instant): JSONObject {
        val cuerpo = JSONObject()
            .put("uuid", uuid)
            .put("asistira", asistira)
            .put("horaCelular", horaCelular.toString())
        val texto = motivo?.trim()?.take(MAXIMO_MOTIVO)
        if (!asistira && !texto.isNullOrEmpty()) cuerpo.put("motivo", texto)
        return cuerpo
    }

    /** Lo que dice el servidor (300 letras): el resto no se envía. */
    const val MAXIMO_MOTIVO = 300

    private fun leerReportes(o: JSONObject): Reportes {
        val lista = o.optJSONArray("proximas")
        return Reportes(
            abierta = o.optJSONObject("abierta")?.let {
                RondaAbierta(Instant.parse(it.getString("hora")), Instant.parse(it.getString("cierra")), it.optBoolean("hecha", false))
            },
            proximas = if (lista == null) emptyList() else (0 until lista.length()).map { Instant.parse(lista.getString(it)) },
            toleranciaMin = o.optInt("toleranciaMin", 10),
        )
    }

    private fun leerAsistencia(o: JSONObject) = Asistencia(
        fecha = LocalDate.parse(o.getString("fecha")),
        turno = o.getString("turno"),
        inicio = Instant.parse(o.getString("inicio")),
        puesto = o.texto("puesto"),
        abre = Instant.parse(o.getString("abre")),
        alerta = Instant.parse(o.getString("alerta")),
        abierta = o.optBoolean("abierta", false),
        respuesta = o.texto("respuesta"),
        respondida = o.texto("respondida")?.let { Instant.parse(it) },
        motivo = o.texto("motivo"),
    )

    /** Una parte que, si llega mal, se ignora sin perder el resto. */
    private fun <T> opcional(leer: () -> T?): T? = try {
        leer()
    } catch (e: JSONException) {
        null
    } catch (e: DateTimeParseException) {
        null
    }

    /** El texto de un campo; null si falta, es nulo o está vacío (org.json convierte el nulo en "null"). */
    private fun JSONObject.texto(clave: String): String? =
        if (isNull(clave)) null else optString(clave, "").ifBlank { null }
}
