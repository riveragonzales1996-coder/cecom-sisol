package pe.cecom.agente.datos

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import pe.cecom.agente.logica.Agenda

/**
 * Lo que el celular guarda para sonar aunque la app esté cerrada (F2.3): solo horas, nunca una
 * ubicación. Todo en milisegundos de la hora del servidor.
 */
object AgendaGuardada {

    /**
     * La confirmación de asistencia guardada.
     *
     * @param clave fecha y turno: si cambia (otro turno), se empieza de nuevo
     * @param texto lo que dice el aviso, por ejemplo «tu turno de las 07:00 (S14 · MIRONES)»
     */
    data class AsistenciaGuardada(val clave: String, val datos: Agenda.Asistencia, val texto: String)

    /**
     * Un reporte hecho sin señal (D198): se envía solo al volver la señal, con la demora medida por
     * el reloj interno del celular (sin la hora del celular, D168).
     *
     * @param ronda la ronda en la que se hizo (hora del servidor)
     * @param arranque el número de arranque del celular: si se reinició, la demora ya no se puede medir
     */
    data class ReportePendiente(
        val uuid: String,
        val horaCelularMs: Long,
        val relojInternoMs: Long,
        val arranque: Int?,
        val ronda: Long,
    )

    /** Como mucho, los de un turno largo: lo demás se descarta (algo anda mal). */
    const val MAXIMO_PENDIENTES = 10

    fun rondasAJson(r: Agenda.Rondas): String = JSONObject()
        .put("rondas", JSONArray(r.rondas))
        .put("tolerancia", r.toleranciaMs)
        .put("hechas", JSONArray(r.hechas.toList()))
        .put("hasta", r.hastaMs)
        .toString()

    fun rondasDeJson(texto: String?): Agenda.Rondas? = leer(texto) { o ->
        Agenda.Rondas(
            rondas = numeros(o.getJSONArray("rondas")),
            toleranciaMs = o.getLong("tolerancia"),
            hechas = numeros(o.getJSONArray("hechas")).toSet(),
            hastaMs = o.getLong("hasta"),
        )
    }

    fun asistenciaAJson(a: AsistenciaGuardada): String = JSONObject()
        .put("clave", a.clave)
        .put("inicio", a.datos.inicio)
        .put("abre", a.datos.abre)
        .put("alerta", a.datos.alerta)
        .put("respondida", a.datos.respondida)
        .put("sonadas", a.datos.sonadas)
        .put("ultima", a.datos.ultima)
        .put("texto", a.texto)
        .toString()

    fun asistenciaDeJson(texto: String?): AsistenciaGuardada? = leer(texto) { o ->
        AsistenciaGuardada(
            clave = o.getString("clave"),
            datos = Agenda.Asistencia(
                inicio = o.getLong("inicio"),
                abre = o.getLong("abre"),
                alerta = o.getLong("alerta"),
                respondida = o.getBoolean("respondida"),
                // Lo que guardó una app anterior no los trae (D280).
                sonadas = o.optInt("sonadas", 0),
                ultima = o.optLong("ultima", 0L),
            ),
            texto = o.getString("texto"),
        )
    }

    fun pendientesAJson(lista: List<ReportePendiente>): String {
        val arreglo = JSONArray()
        for (p in lista.takeLast(MAXIMO_PENDIENTES)) {
            val o = JSONObject()
                .put("uuid", p.uuid)
                .put("horaCelular", p.horaCelularMs)
                .put("reloj", p.relojInternoMs)
                .put("ronda", p.ronda)
            p.arranque?.let { o.put("arranque", it) }
            arreglo.put(o)
        }
        return arreglo.toString()
    }

    fun pendientesDeJson(texto: String?): List<ReportePendiente> {
        if (texto.isNullOrBlank()) return emptyList()
        return try {
            val arreglo = JSONArray(texto)
            (0 until arreglo.length()).map {
                val o = arreglo.getJSONObject(it)
                ReportePendiente(
                    uuid = o.getString("uuid"),
                    horaCelularMs = o.getLong("horaCelular"),
                    relojInternoMs = o.getLong("reloj"),
                    arranque = if (o.has("arranque")) o.getInt("arranque") else null,
                    ronda = o.getLong("ronda"),
                )
            }
        } catch (e: JSONException) {
            emptyList()
        }
    }

    /**
     * Cuánto tardó en enviarse un reporte guardado, con el reloj interno; null si el celular se
     * reinició entre medias (la demora ya no se puede medir).
     */
    fun demora(p: ReportePendiente, relojAhoraMs: Long, arranqueAhora: Int?): Long? =
        if (p.arranque == null || arranqueAhora == null || p.arranque != arranqueAhora) {
            null
        } else {
            (relojAhoraMs - p.relojInternoMs).takeIf { it >= 0 }
        }

    private fun numeros(arreglo: JSONArray): List<Long> = (0 until arreglo.length()).map { arreglo.getLong(it) }

    private fun <T> leer(texto: String?, convertir: (JSONObject) -> T): T? {
        if (texto.isNullOrBlank()) return null
        return try {
            convertir(JSONObject(texto))
        } catch (e: JSONException) {
            null
        }
    }
}
