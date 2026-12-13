package pe.cecom.agente.datos

import java.io.ByteArrayInputStream
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Lectura de las respuestas del servidor. Los ejemplos son respuestas reales de la PC de pruebas
 * (2026-12-08), con un agente ficticio.
 */
class DatosTest {

    private val inicioReal = """
        {"ahora":"2026-12-08T20:43:20.932971028Z",
         "agente":{"nombres":"Iván","apellidos":"Aguilar Huamán"},
         "aviso":{"version":"0.1","texto":"BORRADOR PARA REVISIÓN LEGAL. SISOL registrará...",
                  "borrador":true,"respuesta":"PENDIENTE","respondido":null},
         "turno":{"tipo":"TITULAR","fecha":"2026-12-08","turno":"DIURNO",
                  "inicio":"2026-12-08T12:00:00Z","fin":"2026-12-09T00:00:00Z","estado":"EN_CURSO",
                  "sede":"PUNTA HERMOSA","direccion":null,"zona":"SUR","relevo":"PENDIENTE"},
         "parametros":{"versionMinima":1}}
    """.trimIndent()

    @Test
    fun inicioCompleto() {
        val inicio = Modelos.inicio(JSONObject(inicioReal))
        assertNotNull(inicio)
        inicio!!
        assertEquals(Instant.parse("2026-12-08T20:43:20.932971028Z"), inicio.ahora)
        assertEquals("Iván", inicio.nombres)
        val aviso = inicio.aviso!!
        assertEquals("PENDIENTE", aviso.respuesta)
        assertNull(aviso.respondido)
        assertTrue(aviso.borrador)
        val turno = inicio.turno!!
        assertEquals(LocalDate.parse("2026-12-08"), turno.fecha)
        assertEquals("PUNTA HERMOSA", turno.sede)
        // Un nulo del servidor no se convierte en el texto "null".
        assertNull(turno.direccion)
        assertEquals("PENDIENTE", turno.relevo)
        // Un servidor anterior no manda el estado de la llegada: no se muestra ningún botón.
        assertNull(turno.llegada)
        assertFalse(turno.equiposPendientes)
        assertEquals(1, inicio.versionMinima)
    }

    @Test
    fun estadoDeLaLlegada() {
        val o = JSONObject(inicioReal)
        o.getJSONObject("turno").put("llegada", "REGISTRADA").put("equiposPendientes", true)
        val turno = Modelos.inicio(o)!!.turno!!
        assertEquals("REGISTRADA", turno.llegada)
        assertTrue(turno.equiposPendientes)
        o.getJSONObject("turno").put("llegada", JSONObject.NULL).put("equiposPendientes", false)
        val otro = Modelos.inicio(o)!!.turno!!
        assertNull(otro.llegada)
        assertFalse(otro.equiposPendientes)
    }

    @Test
    fun inicioSinTurnoNiAviso() {
        val o = JSONObject(inicioReal)
        o.put("turno", JSONObject.NULL)
        o.remove("aviso")
        val inicio = Modelos.inicio(o)!!
        assertNull(inicio.turno)
        assertNull(inicio.aviso)
    }

    @Test
    fun inicioIncompletoNoSeAcepta() {
        assertNull(Modelos.inicio(JSONObject("""{"ahora":"2026-12-08T20:43:20Z"}""")))
        assertNull(Modelos.inicio(JSONObject("""{"ahora":"ayer","agente":{"nombres":"a","apellidos":"b"}}""")))
    }

    @Test
    fun respuestaAlAviso() {
        val aviso = Modelos.aviso(
            JSONObject(
                """{"version":"0.1","texto":"t","borrador":true,"respuesta":"ACEPTO",
                   "respondido":"2026-12-08T20:43:29.518698Z"}""",
            ),
        )!!
        assertEquals("ACEPTO", aviso.respuesta)
        assertEquals(Instant.parse("2026-12-08T20:43:29.518698Z"), aviso.respondido)
    }

    @Test
    fun respuestasDelServidor() {
        val bien = Api.interpretar(200, """{"minima":1}""")
        assertTrue(bien is Api.Respuesta.Bien)
        assertEquals(1, (bien as Api.Respuesta.Bien).cuerpo.getInt("minima"))

        val bloqueado = Api.interpretar(
            401,
            """{"codigo":"CELULAR_BLOQUEADO","mensaje":"Este celular ya no está registrado."}""",
        )
        assertEquals(Api.Respuesta.Rechazo(401, "CELULAR_BLOQUEADO", "Este celular ya no está registrado."), bloqueado)

        // Hallazgo 141: un 401 sin explicación del sistema (sin cuerpo, o con el cuerpo de un error
        // interno) no es «celular sin registro»: se trata como un error pasajero del servidor.
        val sinExplicar = Api.Respuesta.Rechazo(503, "RESPUESTA_SIN_EXPLICAR", "")
        assertEquals(sinExplicar, Api.interpretar(401, ""))
        assertEquals(sinExplicar, Api.interpretar(401, """{"status":401,"error":"Unauthorized"}"""))
        assertEquals(sinExplicar, Api.interpretar(401, """{"codigo":"REGLA","mensaje":"otra cosa"}"""))
        assertEquals(
            Api.Respuesta.Rechazo(401, "SIN_REGISTRO", "Este celular no está registrado."),
            Api.interpretar(401, """{"codigo":"SIN_REGISTRO","mensaje":"Este celular no está registrado."}"""),
        )
        assertEquals(
            Api.Respuesta.Rechazo(401, "ACTIVACION_RECHAZADA", "El DNI o el código no son correctos."),
            Api.interpretar(401, """{"codigo":"ACTIVACION_RECHAZADA","mensaje":"El DNI o el código no son correctos."}"""),
        )
        // Con algo que no es JSON.
        assertEquals(Api.Respuesta.Rechazo(502, "", ""), Api.interpretar(502, "<html>Bad Gateway</html>"))
        val raro = Api.interpretar(200, "<html>portal del wifi</html>")
        assertTrue(raro is Api.Respuesta.Rechazo)
        assertEquals("RESPUESTA_INVALIDA", (raro as Api.Respuesta.Rechazo).codigo)
    }

    @Test
    fun respuestaDemasiadoGrande() {
        assertEquals("hola", Api.leer(ByteArrayInputStream("hola".toByteArray())))
        var fallo = false
        try {
            Api.leer(ByteArrayInputStream(ByteArray(600 * 1024)))
        } catch (e: IOException) {
            fallo = true
        }
        assertTrue(fallo)
        assertFalse(Api.leer(ByteArrayInputStream("ñandú".toByteArray(Charsets.UTF_8))).contains("?"))
    }
}
