package pe.cecom.agente.datos

import java.time.Instant
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Lo que la app envía y recibe en la F2.4: la ocurrencia con fotos, la emergencia con su ubicación
 * (D204) y lo que el agente ve después (D205). Los ejemplos siguen las respuestas del servidor
 * (prueba AppOcurrenciasYEmergenciaIT).
 */
class OcurrenciasTest {

    private val inicio = """
        {"ahora":"2026-12-10T21:01:30Z",
         "agente":{"nombres":"Iván","apellidos":"Aguilar Huamán"},
         "aviso":null,"turno":null,"reportes":null,"asistencia":null,
         "emergencia":{"estado":"ATENDIDA","recibida":"2026-12-10T21:00:00Z","atendida":"2026-12-10T21:03:00Z",
                       "nota":"Va el supervisor"},
         "ocurrencias":[{"uuid":"0b9c1e2a-1111-4c3a-9a6e-1234567890ab","recibida":"2026-12-10T20:00:00Z",
                         "texto":"Se rompió la luz","fotos":2,"estado":"RECIBIDA","atendida":null,"respuesta":null}],
         "parametros":{"versionMinima":1,"telefonoCentral":"01 234 5678","fotosMax":3}}
    """.trimIndent()

    @Test
    fun inicioConEmergenciaYOcurrencias() {
        val datos = Modelos.inicio(JSONObject(inicio))!!
        val e = datos.emergencia!!
        assertEquals("ATENDIDA", e.estado)
        assertEquals("Va el supervisor", e.nota)
        assertEquals(Instant.parse("2026-12-10T21:03:00Z"), e.atendida)
        assertEquals(1, datos.ocurrencias.size)
        assertEquals(2, datos.ocurrencias[0].fotos)
        assertNull(datos.ocurrencias[0].respuesta)
        assertEquals("01 234 5678", datos.telefonoCentral)
        assertEquals(3, datos.fotosMax)
    }

    @Test
    fun unaParteQueLlegaMalNoImpideEntrar() {
        val roto = inicio.replace("\"recibida\":\"2026-12-10T21:00:00Z\"", "\"recibida\":\"ayer\"")
        val datos = Modelos.inicio(JSONObject(roto))!!
        assertNull(datos.emergencia)
        // Sin teléfono de la central, no hay botón.
        val sinTelefono = inicio.replace("\"telefonoCentral\":\"01 234 5678\"", "\"telefonoCentral\":null")
        assertNull(Modelos.inicio(JSONObject(sinTelefono))!!.telefonoCentral)
    }

    @Test
    fun loQueSeEnvia() {
        val u = UbicacionEmergencia(-12.05, -77.03, 8.5, Instant.parse("2026-12-10T21:00:05Z"), "gps", false)
        val e = Modelos.cuerpoEmergencia("abc", "  ", Instant.parse("2026-12-10T21:00:00Z"), u)
        // Sin texto no se envía el campo; la ubicación va tal como se tomó (regla 2).
        assertFalse(e.has("texto"))
        assertEquals(8.5, e.getJSONObject("ubicacion").getDouble("precisionM"), 0.0)
        assertFalse(Modelos.cuerpoEmergencia("abc", null, Instant.EPOCH, null).has("ubicacion"))
        val o = Modelos.cuerpoOcurrencia("abc", "  Puerta abierta  ", 2, Instant.EPOCH)
        assertEquals("Puerta abierta", o.getString("texto"))
        assertEquals(2, o.getInt("fotos"))
    }

    @Test
    fun respuestasDelServidor() {
        val falta = Modelos.resultadoOcurrencia(
            JSONObject("""{"codigo":"FALTAN_FOTOS","mensaje":"Faltan","faltan":[2,3],"ocurrencias":[]}"""),
        )!!
        assertEquals(listOf(2, 3), falta.faltan)
        val r = Modelos.resultadoEmergencia(
            JSONObject("""{"codigo":"RECIBIDA","mensaje":"Te van a llamar","emergencia":{"estado":"RECIBIDA","recibida":"2026-12-10T21:00:00Z","atendida":null,"nota":null}}"""),
        )!!
        val vista = r.emergencia!!
        assertEquals("RECIBIDA", vista.estado)
        assertNull(vista.atendida)
    }

    @Test
    fun loQueEsperaSenalSeGuardaYSeLee() {
        val lista = listOf(OcurrenciaPendiente("u1", "Puerta abierta", 2, 1000L, setOf(1)))
        val leida = Pendientes.ocurrenciasDeJson(Pendientes.ocurrenciasAJson(lista))
        assertEquals(lista, leida)
        assertNull(Pendientes.ocurrenciasAJson(emptyList()))
        assertTrue(Pendientes.ocurrenciasDeJson("no es json").isEmpty())

        val u = UbicacionEmergencia(-12.05, -77.03, 8.5, Instant.ofEpochMilli(5000L), null, true)
        val e = EmergenciaPendiente("e1", null, 4000L, true, u)
        assertEquals(e, Pendientes.emergenciaDeJson(Pendientes.emergenciaAJson(e)))
        assertNull(Pendientes.emergenciaDeJson("{}"))
    }
}
