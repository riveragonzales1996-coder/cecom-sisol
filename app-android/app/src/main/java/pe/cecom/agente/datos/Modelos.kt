package pe.cecom.agente.datos

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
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

/**
 * Su emergencia más reciente (D205): RECIBIDA (el centro de control la tiene) o ATENDIDA, con lo que
 * escribió el centro de control.
 */
data class EmergenciaVista(val estado: String, val recibida: Instant, val atendida: Instant?, val nota: String?)

/** Una ocurrencia suya reciente (D205): RECIBIDA o ATENDIDA, con la respuesta. */
data class OcurrenciaVista(
    val uuid: String,
    val recibida: Instant,
    val texto: String,
    val fotos: Int,
    val estado: String,
    val atendida: Instant?,
    val respuesta: String?,
)

/** Respuesta de la emergencia (F2.4): RECIBIDA, YA_LA_TIENEN o UBICACION_RECIBIDA. */
data class ResultadoEmergencia(val codigo: String, val mensaje: String, val emergencia: EmergenciaVista?)

/** Respuesta de la ocurrencia: RECIBIDA, YA_REGISTRADA o FALTAN_FOTOS (con cuáles). */
data class ResultadoOcurrencia(
    val codigo: String,
    val mensaje: String,
    val faltan: List<Int>,
    val ocurrencias: List<OcurrenciaVista>,
)

/** Una ubicación de ese momento para la emergencia (D204): una sola, nunca un rastreo. */
data class UbicacionEmergencia(
    val latitud: Double,
    val longitud: Double,
    val precisionM: Double,
    val horaToma: Instant,
    val proveedor: String?,
    val simulada: Boolean,
)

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
    val emergencia: EmergenciaVista? = null,
    val ocurrencias: List<OcurrenciaVista> = emptyList(),
    /** Para «Llamar a la central» (null si no está puesto en la consola, D208). */
    val telefonoCentral: String? = null,
    val fotosMax: Int = 3,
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
    val fueraDeZona: FueraDeZona? = null,
)

/**
 * El agente salió de su puesto y todavía no vuelve (D227): el celular suena una vez por cada salida
 * y deja un aviso fijo hasta que vuelva.
 *
 * @param desde cuándo salió (lo decidió el servidor); identifica la salida
 */
data class FueraDeZona(val sede: String, val desde: Instant)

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

/**
 * Un día de «Mi semana» (F2.5, D38).
 *
 * @param que TURNO, RETEN, DESCANSO, PERMISO, DESCANSO_MEDICO, VACACIONES, FERIADO_LIBRE o
 *     SIN_PROGRAMAR
 * @param inicio hora de entrada (HH:mm, hora de Lima); null si no trabaja
 */
data class DiaSemana(
    val fecha: LocalDate,
    val que: String,
    val texto: String,
    val turno: String?,
    val inicio: String?,
    val fin: String?,
    val sede: String?,
    val direccion: String?,
    val zona: String?,
    val feriado: String?,
)

/** «Mi semana»: hoy y los 7 días siguientes (D209), según la programación de la base. */
data class Semana(val hoy: LocalDate, val dias: List<DiaSemana>)

/**
 * Un día de «Mis horas» (F2.5, D46, D210), con el cálculo del tareo.
 *
 * @param estado el del tareo (TRABAJADO, FALTA, DESCANSO…); null si no hubo nada
 */
data class DiaHoras(
    val fecha: LocalDate,
    val estado: String?,
    val texto: String,
    val sede: String?,
    val ingreso: String?,
    val salida: String?,
    val salidaEstimada: Boolean,
    val horasNormales: Int,
    val horasExtras: Int?,
    val sedeExtra: String?,
    val feriado: String?,
    val corregido: Boolean,
)

data class SemanaHoras(
    val desde: LocalDate,
    val hasta: LocalDate,
    val dias: List<DiaHoras>,
    val trabajados: Int,
    val horasNormales: Int,
    val horasExtras: Int,
)

data class TotalesHoras(
    val trabajados: Int,
    val horasNormales: Int,
    val horasExtras: Int,
    val faltas: Int,
    val descansos: Int,
    val permisos: Int,
    val descansosMedicos: Int,
    val vacaciones: Int,
    val feriadosLibres: Int,
    val feriadosTrabajados: Int,
)

/** «Mis horas»: su mes, del día 1 a hoy, en semanas de lunes a domingo (la de hoy primero). */
data class MisHoras(
    val mes: YearMonth,
    val hoy: LocalDate,
    val horasPorDia: Int,
    val semanas: List<SemanaHoras>,
    val totales: TotalesHoras,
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
                fueraDeZona = opcional {
                    r.optJSONObject("fueraDeZona")?.let { f ->
                        FueraDeZona(f.getString("sede"), Instant.parse(f.getString("desde")))
                    }
                },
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
            emergencia = opcional { o.optJSONObject("emergencia")?.let { leerEmergencia(it) } },
            ocurrencias = opcional { o.optJSONArray("ocurrencias")?.let { leerOcurrencias(it) } } ?: emptyList(),
            telefonoCentral = o.optJSONObject("parametros")?.texto("telefonoCentral"),
            fotosMax = (o.optJSONObject("parametros")?.optInt("fotosMax", 3) ?: 3).coerceIn(0, 5),
        )
    } catch (e: JSONException) {
        null
    } catch (e: DateTimeParseException) {
        null
    }

    // ------------------------------------------------------------------ ocurrencias y emergencia (F2.4)

    fun resultadoEmergencia(o: JSONObject): ResultadoEmergencia? = try {
        ResultadoEmergencia(
            codigo = o.getString("codigo"),
            mensaje = o.optString("mensaje", ""),
            emergencia = opcional { o.optJSONObject("emergencia")?.let { leerEmergencia(it) } },
        )
    } catch (e: JSONException) {
        null
    }

    fun resultadoOcurrencia(o: JSONObject): ResultadoOcurrencia? = try {
        val faltan = o.optJSONArray("faltan")
        ResultadoOcurrencia(
            codigo = o.getString("codigo"),
            mensaje = o.optString("mensaje", ""),
            faltan = if (faltan == null) emptyList() else (0 until faltan.length()).map { faltan.getInt(it) },
            ocurrencias = opcional { o.optJSONArray("ocurrencias")?.let { leerOcurrencias(it) } } ?: emptyList(),
        )
    } catch (e: JSONException) {
        null
    }

    /** Código de la respuesta a una foto: FOTO_RECIBIDA o YA_REGISTRADA. */
    fun codigoFoto(o: JSONObject): String? = o.texto("codigo")

    private fun leerEmergencia(o: JSONObject) = EmergenciaVista(
        estado = o.getString("estado"),
        recibida = Instant.parse(o.getString("recibida")),
        atendida = o.texto("atendida")?.let { Instant.parse(it) },
        nota = o.texto("nota"),
    )

    private fun leerOcurrencias(a: JSONArray): List<OcurrenciaVista> = (0 until a.length()).map {
        val o = a.getJSONObject(it)
        OcurrenciaVista(
            uuid = o.getString("uuid"),
            recibida = Instant.parse(o.getString("recibida")),
            texto = o.optString("texto", ""),
            fotos = o.optInt("fotos", 0),
            estado = o.getString("estado"),
            atendida = o.texto("atendida")?.let { t -> Instant.parse(t) },
            respuesta = o.texto("respuesta"),
        )
    }

    /** Una ubicación tal como la tomó el celular (regla 2: no se corrige). */
    fun cuerpoUbicacion(u: UbicacionEmergencia): JSONObject {
        val cuerpo = JSONObject()
            .put("latitud", u.latitud)
            .put("longitud", u.longitud)
            .put("precisionM", u.precisionM)
            .put("horaToma", u.horaToma.toString())
            .put("simulada", u.simulada)
        u.proveedor?.let { cuerpo.put("proveedor", it) }
        return cuerpo
    }

    /** Cuerpo de POST /emergencia. El mismo [uuid] en un reintento no crea otra. */
    fun cuerpoEmergencia(uuid: String, texto: String?, horaCelular: Instant, ubicacion: UbicacionEmergencia?): JSONObject {
        val cuerpo = JSONObject().put("uuid", uuid).put("horaCelular", horaCelular.toString())
        val t = texto?.trim()?.take(MAXIMO_TEXTO_EMERGENCIA)
        if (!t.isNullOrEmpty()) cuerpo.put("texto", t)
        if (ubicacion != null) cuerpo.put("ubicacion", cuerpoUbicacion(ubicacion))
        return cuerpo
    }

    /** Cuerpo de POST /ocurrencias: las fotos ya viajaron, una por envío. */
    fun cuerpoOcurrencia(uuid: String, texto: String, fotos: Int, horaCelular: Instant): JSONObject = JSONObject()
        .put("uuid", uuid)
        .put("texto", texto.trim().take(MAXIMO_TEXTO_OCURRENCIA))
        .put("fotos", fotos)
        .put("horaCelular", horaCelular.toString())

    /** Lo que guarda el servidor: el resto no se envía. */
    const val MAXIMO_TEXTO_EMERGENCIA = 300
    const val MAXIMO_TEXTO_OCURRENCIA = 1000
    const val MINIMO_TEXTO_OCURRENCIA = 5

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

    // ------------------------------------------------------------------ semana y horas (F2.5)

    fun semana(o: JSONObject): Semana? = try {
        val dias = o.getJSONArray("dias")
        Semana(
            hoy = LocalDate.parse(o.getString("hoy")),
            dias = (0 until dias.length()).map {
                val d = dias.getJSONObject(it)
                DiaSemana(
                    fecha = LocalDate.parse(d.getString("fecha")),
                    que = d.getString("que"),
                    texto = d.getString("texto"),
                    turno = d.texto("turno"),
                    inicio = d.texto("inicio"),
                    fin = d.texto("fin"),
                    sede = d.texto("sede"),
                    direccion = d.texto("direccion"),
                    zona = d.texto("zona"),
                    feriado = d.texto("feriado"),
                )
            },
        )
    } catch (e: JSONException) {
        null
    } catch (e: DateTimeParseException) {
        null
    }

    fun horas(o: JSONObject): MisHoras? = try {
        val semanas = o.getJSONArray("semanas")
        val t = o.getJSONObject("totales")
        MisHoras(
            mes = YearMonth.parse(o.getString("mes")),
            hoy = LocalDate.parse(o.getString("hoy")),
            horasPorDia = o.getInt("horasPorDia"),
            semanas = (0 until semanas.length()).map { leerSemanaHoras(semanas.getJSONObject(it)) },
            totales = TotalesHoras(
                trabajados = t.getInt("trabajados"),
                horasNormales = t.getInt("horasNormales"),
                horasExtras = t.getInt("horasExtras"),
                faltas = t.optInt("faltas", 0),
                descansos = t.optInt("descansos", 0),
                permisos = t.optInt("permisos", 0),
                descansosMedicos = t.optInt("descansosMedicos", 0),
                vacaciones = t.optInt("vacaciones", 0),
                feriadosLibres = t.optInt("feriadosLibres", 0),
                feriadosTrabajados = t.optInt("feriadosTrabajados", 0),
            ),
        )
    } catch (e: JSONException) {
        null
    } catch (e: DateTimeParseException) {
        null
    }

    private fun leerSemanaHoras(o: JSONObject): SemanaHoras {
        val dias = o.getJSONArray("dias")
        return SemanaHoras(
            desde = LocalDate.parse(o.getString("desde")),
            hasta = LocalDate.parse(o.getString("hasta")),
            dias = (0 until dias.length()).map {
                val d = dias.getJSONObject(it)
                DiaHoras(
                    fecha = LocalDate.parse(d.getString("fecha")),
                    estado = d.texto("estado"),
                    texto = d.getString("texto"),
                    sede = d.texto("sede"),
                    ingreso = d.texto("ingreso"),
                    salida = d.texto("salida"),
                    salidaEstimada = d.optBoolean("salidaEstimada", false),
                    horasNormales = d.optInt("horasNormales", 0),
                    horasExtras = if (d.isNull("horasExtras")) null else d.optInt("horasExtras"),
                    sedeExtra = d.texto("sedeExtra"),
                    feriado = d.texto("feriado"),
                    corregido = d.optBoolean("corregido", false),
                )
            },
            trabajados = o.getInt("trabajados"),
            horasNormales = o.getInt("horasNormales"),
            horasExtras = o.getInt("horasExtras"),
        )
    }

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
