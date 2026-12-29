package pe.cecom.agente.datos

import java.time.Instant
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pe.cecom.agente.logica.Agenda

/**
 * Lo que la app envía y recibe en la F2.3: las rondas que le tocan, la confirmación de asistencia,
 * los reportes y lo que guarda para sonar con la app cerrada. Los ejemplos siguen las respuestas del
 * servidor de la F2.3 (prueba AppReportesIT).
 */
class ReportesTest {

    private val inicio = """
        {"ahora":"2026-12-10T15:01:30Z",
         "agente":{"nombres":"Iván","apellidos":"Aguilar Huamán"},
         "aviso":{"version":"0.1","texto":"BORRADOR","borrador":true,"respuesta":"ACEPTO","respondido":"2026-12-10T11:58:00Z"},
         "turno":{"tipo":"TITULAR","fecha":"2026-12-10","turno":"DIURNO","inicio":"2026-12-10T12:00:00Z",
                  "fin":"2026-12-11T00:00:00Z","estado":"EN_CURSO","sede":"PRUEBA","direccion":null,"zona":"CENTRO",
                  "relevo":"VALIDADO","llegada":"REGISTRADA","equiposPendientes":false},
         "reportes":{"abierta":{"hora":"2026-12-10T15:00:00Z","cierra":"2026-12-10T15:10:00Z","hecha":false},
                     "proximas":["2026-12-10T18:00:00Z","2026-12-10T21:00:00Z"],"toleranciaMin":10},
         "asistencia":{"fecha":"2026-12-11","turno":"DIURNO","inicio":"2026-12-11T12:00:00Z","puesto":"S35 · PRUEBA",
                       "abre":"2026-12-11T10:00:00Z","alerta":"2026-12-11T11:10:00Z","abierta":false,
                       "respuesta":null,"respondida":null,"motivo":null},
         "parametros":{"versionMinima":1}}
    """.trimIndent()

    @Test
    fun inicioConRondasYConfirmacion() {
        val datos = Modelos.inicio(JSONObject(inicio))!!
        val r = datos.reportes!!
        val abierta = r.abierta!!
        assertEquals(Instant.parse("2026-12-10T15:00:00Z"), abierta.hora)
        assertEquals(Instant.parse("2026-12-10T15:10:00Z"), abierta.cierra)
        assertFalse(abierta.hecha)
        assertEquals(2, r.proximas.size)
        assertEquals(10, r.toleranciaMin)
        val a = datos.asistencia!!
        assertEquals(Instant.parse("2026-12-11T10:00:00Z"), a.abre)
        assertEquals("S35 · PRUEBA", a.puesto)
        assertFalse(a.abierta)
        assertNull(a.respuesta)
        assertNull(a.respondida)
    }

    @Test
    fun sinRondasNiConfirmacionOMalFormadasLaAppSigue() {
        val o = JSONObject(inicio)
        o.put("reportes", JSONObject.NULL)
        o.remove("asistencia")
        val datos = Modelos.inicio(o)!!
        assertNull(datos.reportes)
        assertNull(datos.asistencia)
        // Una parte nueva que llega mal no impide entrar: solo no suena.
        o.put("asistencia", JSONObject().put("fecha", "ayer"))
        val otra = Modelos.inicio(o)
        assertNotNull(otra)
        assertNull(otra!!.asistencia)
    }

    @Test
    fun respuestaDeUnEnvioConLasRondas() {
        val r = Modelos.respuestaEnvio(
            JSONObject(
                """{"recibido":{"aceptadas":1,"repetidas":0,"descartadas":0,"seguir":true,"intervaloSeg":120,
                   "finTurno":"2026-12-11T00:00:00Z"},"llegada":null,
                   "reportes":{"abierta":null,"proximas":["2026-12-10T18:00:00Z"],"toleranciaMin":10}}""",
            ),
        )!!
        val reportes = r.reportes!!
        assertNull(reportes.abierta)
        assertEquals(listOf(Instant.parse("2026-12-10T18:00:00Z")), reportes.proximas)
    }

    @Test
    fun cuerposYRespuestas() {
        val hora = Instant.parse("2026-12-10T15:01:28Z")
        val reporte = Modelos.cuerpoReporte("u1", hora, 1500)
        assertEquals("u1", reporte.getString("uuid"))
        assertEquals(1500L, reporte.getLong("edadMs"))
        // Sin la demora (celular reiniciado) no se inventa.
        assertFalse(Modelos.cuerpoReporte("u2", hora, null).has("edadMs"))

        val si = Modelos.cuerpoAsistencia("u3", true, "no debería ir", hora)
        assertTrue(si.getBoolean("asistira"))
        assertFalse(si.has("motivo"))
        val no = Modelos.cuerpoAsistencia("u4", false, "  Tengo un problema familiar  ", hora)
        assertEquals("Tengo un problema familiar", no.getString("motivo"))
        assertFalse(no.has("latitud"))

        val aceptado = Modelos.resultadoReporte(
            JSONObject(
                """{"codigo":"ACEPTADO","aceptado":true,"mensaje":"Tu reporte de las 10:00 quedó registrado.",
                   "ronda":"10:00","reportes":{"abierta":{"hora":"2026-12-10T15:00:00Z","cierra":"2026-12-10T15:10:00Z","hecha":true},
                   "proximas":[],"toleranciaMin":10}}""",
            ),
        )!!
        assertTrue(aceptado.aceptado)
        assertTrue(aceptado.reportes!!.abierta!!.hecha)
        val tarde = Modelos.resultadoReporte(
            JSONObject("""{"codigo":"LO_DECIDE_EL_OPERADOR","aceptado":false,"mensaje":"Llegó tarde.","ronda":"13:00","reportes":null}"""),
        )!!
        assertFalse(tarde.aceptado)
        assertNull(tarde.reportes)
        val confirmada = Modelos.resultadoAsistencia(
            JSONObject("""{"codigo":"CONFIRMADA","mensaje":"Listo.","asistencia":null}"""),
        )!!
        assertEquals("CONFIRMADA", confirmada.codigo)
        assertNull(Modelos.resultadoReporte(JSONObject("{}")))
    }

    @Test
    fun loQueSeGuardaParaSonarConLaAppCerrada() {
        val rondas = Agenda.Rondas(listOf(1_000L, 2_000L), 600L, setOf(1_000L), 9_000L)
        assertEquals(rondas, AgendaGuardada.rondasDeJson(AgendaGuardada.rondasAJson(rondas)))
        val a = AgendaGuardada.AsistenciaGuardada("2026-12-11|DIURNO", Agenda.Asistencia(10L, 5L, 7L, false), "tu turno de las 07:00")
        assertEquals(a, AgendaGuardada.asistenciaDeJson(AgendaGuardada.asistenciaAJson(a)))
        // D280: también cuántas veces sonó; lo que guardó una app anterior cuenta como ninguna.
        val sono = a.copy(datos = a.datos.copy(sonadas = 2, ultima = 6L))
        assertEquals(sono, AgendaGuardada.asistenciaDeJson(AgendaGuardada.asistenciaAJson(sono)))
        val deAntes = JSONObject(AgendaGuardada.asistenciaAJson(sono)).apply { remove("sonadas"); remove("ultima") }.toString()
        assertEquals(a, AgendaGuardada.asistenciaDeJson(deAntes))
        assertNull(AgendaGuardada.rondasDeJson("no es json"))
        assertNull(AgendaGuardada.asistenciaDeJson(null))
    }

    @Test
    fun reportesGuardadosSinSenal() {
        val p = AgendaGuardada.ReportePendiente("u1", 1_000L, 5_000L, 3, 900L)
        val sinArranque = p.copy(uuid = "u2", arranque = null)
        val lista = AgendaGuardada.pendientesDeJson(AgendaGuardada.pendientesAJson(listOf(p, sinArranque)))
        assertEquals(listOf(p, sinArranque), lista)
        // La demora se mide con el reloj interno, solo si el celular no se reinició.
        assertEquals(7_000L, AgendaGuardada.demora(p, 12_000L, 3))
        assertNull(AgendaGuardada.demora(p, 12_000L, 4))
        assertNull(AgendaGuardada.demora(sinArranque, 12_000L, 3))
        // Como mucho se guardan los últimos 10.
        val muchos = (1..15).map { p.copy(uuid = "u$it") }
        assertEquals(10, AgendaGuardada.pendientesDeJson(AgendaGuardada.pendientesAJson(muchos)).size)
        assertTrue(AgendaGuardada.pendientesDeJson("[").isEmpty())
    }
}
