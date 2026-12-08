package pe.cecom.agente.datos

import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeParseException
import org.json.JSONException
import org.json.JSONObject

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
)

/** Todo lo que muestra la pantalla de inicio (GET /api/app/v1/inicio). */
data class Inicio(
    val ahora: Instant,
    val nombres: String,
    val apellidos: String,
    val aviso: Aviso?,
    val turno: Turno?,
    val versionMinima: Int,
)

/** Lectura de lo que envía el servidor. Si falta algo obligatorio, devuelve null. */
object Modelos {

    fun inicio(o: JSONObject): Inicio? = try {
        val agente = o.getJSONObject("agente")
        Inicio(
            ahora = Instant.parse(o.getString("ahora")),
            nombres = agente.getString("nombres"),
            apellidos = agente.getString("apellidos"),
            aviso = o.optJSONObject("aviso")?.let { leerAviso(it) },
            turno = o.optJSONObject("turno")?.let { leerTurno(it) },
            versionMinima = o.optJSONObject("parametros")?.optInt("versionMinima", 1) ?: 1,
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
    )

    /** El texto de un campo; null si falta, es nulo o está vacío (org.json convierte el nulo en "null"). */
    private fun JSONObject.texto(clave: String): String? =
        if (isNull(clave)) null else optString(clave, "").ifBlank { null }
}
