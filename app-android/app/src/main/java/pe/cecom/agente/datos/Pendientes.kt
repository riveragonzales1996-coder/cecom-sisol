package pe.cecom.agente.datos

import java.time.Instant
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Una ocurrencia escrita en el celular que todavía no llegó entera al servidor (F2.4). Sus fotos,
 * ya achicadas, están en la carpeta de la app (ocurrencias/[uuid]/1.jpg…) hasta que llega.
 *
 * @param subidas las fotos que el servidor ya recibió (no se vuelven a enviar)
 */
data class OcurrenciaPendiente(
    val uuid: String,
    val texto: String,
    val fotos: Int,
    val horaCelularMs: Long,
    val subidas: Set<Int> = emptySet(),
)

/**
 * La emergencia que todavía no llegó al servidor (F2.4). Se reintenta sola hasta 30 minutos.
 *
 * @param conUbicacion si va con la ubicación de ese momento (D204)
 * @param ubicacion la que se tenga al enviarla (puede llegar después)
 * @param relojMs el reloj interno del celular (elapsedRealtime) al crearla, y [arranque] el número
 *   de encendido: con ellos se mide su edad aunque cambie la hora del celular (hallazgo 186)
 */
data class EmergenciaPendiente(
    val uuid: String,
    val texto: String?,
    val creadaMs: Long,
    val conUbicacion: Boolean,
    val ubicacion: UbicacionEmergencia?,
    val relojMs: Long? = null,
    val arranque: Int? = null,
)

/**
 * La ocurrencia que el agente está escribiendo, anotada por si Android cierra la app (hallazgo 244).
 * Sus fotos ya achicadas están en la carpeta de la app (ocurrencias/[uuid]).
 *
 * @param captura el nombre del archivo donde la cámara está dejando una foto; null si no hay cámara abierta
 * @param anotadoMs cuándo se anotó (hora del celular): pasado un turno ya no se retoma
 */
data class BorradorGuardado(
    val uuid: String,
    val texto: String,
    val captura: String?,
    val anotadoMs: Long,
)

/** Lo que espera señal en el celular, guardado como texto JSON. */
object Pendientes {

    fun borradorAJson(b: BorradorGuardado): String {
        val o = JSONObject().put("uuid", b.uuid).put("texto", b.texto).put("anotado", b.anotadoMs)
        b.captura?.let { o.put("captura", it) }
        return o.toString()
    }

    /** El número de una ocurrencia lo pone la app (un UUID): solo letras, números y guiones. */
    private val NUMERO_DE_OCURRENCIA = Regex("[0-9a-fA-F-]{1,64}")

    /** null si no hay nada anotado o no se entiende (se trata como si no hubiera borrador). */
    fun borradorDeJson(texto: String?): BorradorGuardado? {
        if (texto.isNullOrBlank()) return null
        return try {
            val o = JSONObject(texto)
            val uuid = o.optString("uuid", "")
            // Ese número se usa como nombre de la carpeta de sus fotos: si no lo parece, no se usa.
            if (!NUMERO_DE_OCURRENCIA.matches(uuid)) {
                null
            } else {
                BorradorGuardado(
                    uuid = uuid,
                    texto = o.optString("texto", ""),
                    captura = if (o.isNull("captura")) null else o.optString("captura", "").ifBlank { null },
                    anotadoMs = o.optLong("anotado", 0L),
                )
            }
        } catch (e: JSONException) {
            null
        }
    }

    /** Más de esto no se guarda: las más antiguas se descartan. */
    const val MAXIMO_OCURRENCIAS = 10

    /**
     * Hallazgo 260: las que ya no caben y salen de la lista al guardarla (las más antiguas). Antes
     * desaparecían sin aviso y sus fotos quedaban en el celular: quien guarda la lista usa esto para
     * borrar sus fotos y avisarle al agente.
     */
    fun ocurrenciasQueSalen(lista: List<OcurrenciaPendiente>): List<OcurrenciaPendiente> =
        lista.dropLast(MAXIMO_OCURRENCIAS)

    fun ocurrenciasAJson(lista: List<OcurrenciaPendiente>): String? {
        if (lista.isEmpty()) return null
        val a = JSONArray()
        for (p in lista.takeLast(MAXIMO_OCURRENCIAS)) {
            a.put(
                JSONObject()
                    .put("uuid", p.uuid)
                    .put("texto", p.texto)
                    .put("fotos", p.fotos)
                    .put("hora", p.horaCelularMs)
                    .put("subidas", JSONArray(p.subidas.sorted())),
            )
        }
        return a.toString()
    }

    fun ocurrenciasDeJson(texto: String?): List<OcurrenciaPendiente> {
        if (texto.isNullOrBlank()) return emptyList()
        return try {
            val a = JSONArray(texto)
            (0 until a.length()).mapNotNull {
                val o = a.getJSONObject(it)
                val subidas = o.optJSONArray("subidas")
                val uuid = o.optString("uuid", "")
                if (uuid.isEmpty()) {
                    null
                } else {
                    OcurrenciaPendiente(
                        uuid = uuid,
                        texto = o.optString("texto", ""),
                        fotos = o.optInt("fotos", 0).coerceIn(0, 5),
                        horaCelularMs = o.optLong("hora", 0L),
                        subidas = if (subidas == null) emptySet() else (0 until subidas.length()).map { i -> subidas.getInt(i) }.toSet(),
                    )
                }
            }
        } catch (e: JSONException) {
            emptyList()
        }
    }

    fun emergenciaAJson(e: EmergenciaPendiente?): String? {
        if (e == null) return null
        val o = JSONObject()
            .put("uuid", e.uuid)
            .put("creada", e.creadaMs)
            .put("conUbicacion", e.conUbicacion)
        e.texto?.let { o.put("texto", it) }
        e.relojMs?.let { o.put("reloj", it) }
        e.arranque?.let { o.put("arranque", it) }
        e.ubicacion?.let {
            o.put(
                "ubicacion",
                JSONObject()
                    .put("latitud", it.latitud)
                    .put("longitud", it.longitud)
                    .put("precisionM", it.precisionM)
                    .put("hora", it.horaToma.toEpochMilli())
                    .put("proveedor", it.proveedor ?: "")
                    .put("simulada", it.simulada),
            )
        }
        return o.toString()
    }

    fun emergenciaDeJson(texto: String?): EmergenciaPendiente? {
        if (texto.isNullOrBlank()) return null
        return try {
            val o = JSONObject(texto)
            val u = o.optJSONObject("ubicacion")
            EmergenciaPendiente(
                uuid = o.getString("uuid"),
                texto = if (o.isNull("texto")) null else o.optString("texto", "").ifBlank { null },
                creadaMs = o.getLong("creada"),
                conUbicacion = o.optBoolean("conUbicacion", false),
                ubicacion = u?.let {
                    UbicacionEmergencia(
                        latitud = it.getDouble("latitud"),
                        longitud = it.getDouble("longitud"),
                        precisionM = it.getDouble("precisionM"),
                        horaToma = Instant.ofEpochMilli(it.getLong("hora")),
                        proveedor = it.optString("proveedor", "").ifBlank { null },
                        simulada = it.optBoolean("simulada", false),
                    )
                },
                relojMs = if (o.has("reloj")) o.getLong("reloj") else null,
                arranque = if (o.has("arranque")) o.getInt("arranque") else null,
            )
        } catch (e: JSONException) {
            null
        }
    }
}
