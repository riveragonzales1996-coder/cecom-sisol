package pe.cecom.agente.datos

import java.time.Instant
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pe.cecom.agente.logica.Pendiente

/**
 * Lo que la app envía y recibe en la F2.2: ubicaciones, llegada y relevo de equipos. Los ejemplos
 * siguen las respuestas del servidor de la F2.2 (pruebas AppUbicacionIT y AppCoberturaIT).
 */
class EnvioTest {

    private val pendiente = Pendiente(
        uuid = "8b6f0d0e-1f1f-4b8f-9a3e-0d0c8f8a1111",
        latitud = -12.1285,
        longitud = -76.8642,
        precision = 8.5,
        bateria = 77,
        horaCelularMs = Instant.parse("2026-12-10T15:00:00Z").toEpochMilli(),
        relojInternoMs = 1_000,
        arranque = 7,
        secuencia = 12,
        simulada = false,
        proveedor = "gps",
    )

    @Test
    fun cuerpoDeLecturasConEstadoDelCelular() {
        val celular = EstadoDelCelular(gpsActivo = true, permiso = "PRECISA", ahorroBateria = false, version = "0.2.0")
        val cuerpo = Modelos.cuerpoLecturas(listOf(pendiente), { 61_000L }, celular)
        val l = cuerpo.getJSONArray("lecturas").getJSONObject(0)
        assertEquals("8b6f0d0e-1f1f-4b8f-9a3e-0d0c8f8a1111", l.getString("uuid"))
        assertEquals(-12.1285, l.getDouble("latitud"), 0.0)
        assertEquals("2026-12-10T15:00:00Z", l.getString("horaCelular"))
        assertEquals(61_000L, l.getLong("edadMs"))
        assertEquals(12, l.getInt("secuencia"))
        assertFalse(l.getBoolean("simulada"))
        assertEquals("gps", l.getString("proveedor"))
        val c = cuerpo.getJSONObject("celular")
        assertTrue(c.getBoolean("gpsActivo"))
        assertEquals("PRECISA", c.getString("permiso"))
        assertEquals("0.2.0", c.getString("version"))
    }

    @Test
    fun sinEdadNiBateriaNoSeInventan() {
        val sin = pendiente.copy(bateria = null, proveedor = null)
        val l = Modelos.cuerpoLecturas(listOf(sin), { null }, null).getJSONArray("lecturas").getJSONObject(0)
        assertFalse(l.has("edadMs"))
        assertFalse(l.has("bateria"))
        assertFalse(l.has("proveedor"))
        val soloEstado = Modelos.cuerpoLecturas(emptyList(), { null }, null)
        assertEquals(0, soloEstado.getJSONArray("lecturas").length())
        assertFalse(soloEstado.has("celular"))
    }

    @Test
    fun respuestaDeUnEnvioQueValidoLaLlegada() {
        val r = Modelos.respuestaEnvio(
            JSONObject(
                """
                {"recibido":{"aceptadas":1,"repetidas":0,"descartadas":0,"seguir":true,"intervaloSeg":120,
                             "finTurno":"2026-12-11T00:00:00Z"},
                 "llegada":{"codigo":"DENTRO","mensaje":"Llegada validada: estás a 10.0 m del punto. Buen turno.",
                            "distanciaM":10.0}}
                """.trimIndent(),
            ),
        )
        assertNotNull(r)
        r!!
        assertTrue(r.recibido.seguir)
        assertEquals(120, r.recibido.intervaloSeg)
        assertEquals(Instant.parse("2026-12-11T00:00:00Z"), r.recibido.finTurno)
        assertEquals("DENTRO", r.llegada?.codigo)
        assertEquals(10.0, r.llegada?.distanciaM ?: 0.0, 0.0)
    }

    @Test
    fun respuestaSinTurnoNiLlegada() {
        val r = Modelos.respuestaEnvio(
            JSONObject(
                """{"recibido":{"aceptadas":0,"repetidas":0,"descartadas":1,"seguir":false,"intervaloSeg":120,
                    "finTurno":null},"llegada":null}""",
            ),
        )!!
        assertFalse(r.recibido.seguir)
        assertNull(r.recibido.finTurno)
        assertNull(r.llegada)
        assertNull(Modelos.respuestaEnvio(JSONObject("""{"otra":1}""")))
    }

    @Test
    fun respuestaDeLaLlegadaYDeLosEquipos() {
        val fuera = Modelos.llegada(
            JSONObject("""{"codigo":"FUERA","mensaje":"Estás a 200.0 m del punto de tu sede","distanciaM":200.0}"""),
        )!!
        assertEquals("FUERA", fuera.codigo)
        assertEquals(200.0, fuera.distanciaM ?: 0.0, 0.0)
        val sinDistancia = Modelos.llegada(JSONObject("""{"codigo":"SIN_LECTURA","mensaje":"Todavía no llega","distanciaM":null}"""))!!
        assertNull(sinDistancia.distanciaM)
        val equipos = Modelos.equipos(
            JSONObject("""{"codigo":"REGISTRADO","faltantes":["LINTERNA","GARRET"],"mensaje":"Equipos registrados."}"""),
        )!!
        assertEquals(listOf("LINTERNA", "GARRET"), equipos.faltantes)
    }

    @Test
    fun cuerpoDelRelevoDeEquipos() {
        val sinArma = Modelos.cuerpoEquipos("u1", listOf("RADIO"), false, listOf("FUNDA"), "  ", Instant.parse("2026-12-10T15:00:00Z"))
        assertEquals(0, sinArma.getJSONArray("armaRecibidos").length())
        assertFalse(sinArma.has("comentario"))
        val conArma = Modelos.cuerpoEquipos("u2", listOf("RADIO"), true, listOf("MUNICION"), "x".repeat(600), Instant.EPOCH)
        assertEquals("MUNICION", conArma.getJSONArray("armaRecibidos").getString(0))
        assertEquals(500, conArma.getString("comentario").length)
        assertTrue(conArma.getBoolean("arma"))
    }
}
