package pe.cecom.agente.datos

import java.time.LocalDate
import java.time.YearMonth
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Lo que la app recibe en la F2.5: «Mi semana» y «Mis horas». Los ejemplos siguen las respuestas
 * del servidor (prueba AppSemanaYHorasIT).
 */
class SemanaYHorasTest {

    private val semana = """
        {"hoy":"2025-09-15","dias":[
          {"fecha":"2025-09-14","que":"TURNO","texto":"Turno de noche","turno":"NOCTURNO","inicio":"19:00",
           "fin":"07:00","sede":"SISOL Mirones","direccion":"Av. Prueba 123","zona":null,"feriado":null},
          {"fecha":"2025-09-15","que":"RETEN","texto":"Retén de día","turno":"DIURNO","inicio":"07:00",
           "fin":"19:00","sede":null,"direccion":null,"zona":"Centro","feriado":null},
          {"fecha":"2025-09-16","que":"FERIADO_LIBRE","texto":"Feriado libre","turno":null,"inicio":null,
           "fin":null,"sede":null,"direccion":null,"zona":null,"feriado":"Feriado de prueba"},
          {"fecha":"2025-09-17","que":"SIN_PROGRAMAR","texto":"Sin programar","turno":null,"inicio":null,
           "fin":null,"sede":null,"direccion":null,"zona":null,"feriado":null}]}
    """.trimIndent()

    private val horas = """
        {"mes":"2025-08","hoy":"2025-08-20","horasPorDia":12,
         "semanas":[
          {"desde":"2025-08-18","hasta":"2025-08-20","trabajados":1,"horasNormales":12,"horasExtras":4,"dias":[
            {"fecha":"2025-08-18","estado":"TRABAJADO","texto":"Trabajó","turno":"DIURNO","sede":"S. Mirones",
             "ingreso":"07:02","salida":"23:00","salidaEstimada":false,"horasNormales":12,"horasExtras":4,
             "sedeExtra":null,"feriado":null,"corregido":false},
            {"fecha":"2025-08-19","estado":"FALTA","texto":"Falta","turno":"DIURNO","sede":"S. Mirones",
             "ingreso":null,"salida":null,"salidaEstimada":false,"horasNormales":0,"horasExtras":null,
             "sedeExtra":null,"feriado":null,"corregido":true},
            {"fecha":"2025-08-20","estado":null,"texto":"Sin registro","turno":null,"sede":null,"ingreso":null,
             "salida":null,"salidaEstimada":false,"horasNormales":0,"horasExtras":null,"sedeExtra":null,
             "feriado":null,"corregido":false}]}],
         "totales":{"trabajados":1,"horasNormales":12,"horasExtras":4,"faltas":1,"descansos":0,"permisos":0,
                    "descansosMedicos":0,"vacaciones":0,"feriadosLibres":0,"feriadosTrabajados":0}}
    """.trimIndent()

    @Test
    fun miSemana() {
        val s = Modelos.semana(JSONObject(semana))!!
        assertEquals(LocalDate.parse("2025-09-15"), s.hoy)
        assertEquals(4, s.dias.size)
        val noche = s.dias[0]
        assertEquals("TURNO", noche.que)
        assertEquals("19:00", noche.inicio)
        assertEquals("07:00", noche.fin)
        assertEquals("SISOL Mirones", noche.sede)
        assertNull(noche.zona)
        assertEquals("Centro", s.dias[1].zona)
        assertNull(s.dias[1].sede)
        assertEquals("Feriado de prueba", s.dias[2].feriado)
        assertNull(s.dias[3].inicio)
        // Algo roto: la pantalla dice que no lo entiende (no se cae).
        assertNull(Modelos.semana(JSONObject(semana.replace("\"hoy\":\"2025-09-15\"", "\"hoy\":\"ayer\""))))
        assertNull(Modelos.semana(JSONObject("{}")))
    }

    @Test
    fun misHoras() {
        val h = Modelos.horas(JSONObject(horas))!!
        assertEquals(YearMonth.of(2025, 8), h.mes)
        assertEquals(12, h.horasPorDia)
        assertEquals(1, h.semanas.size)
        val s = h.semanas[0]
        assertEquals(LocalDate.parse("2025-08-18"), s.desde)
        assertEquals(4, s.horasExtras)
        val trabajo = s.dias[0]
        assertEquals("07:02", trabajo.ingreso)
        assertEquals(4, trabajo.horasExtras)
        assertFalse(trabajo.corregido)
        val falta = s.dias[1]
        assertNull(falta.horasExtras)
        assertTrue(falta.corregido)
        assertNull(s.dias[2].estado)
        assertEquals("Sin registro", s.dias[2].texto)
        assertEquals(1, h.totales.faltas)
        assertEquals(12, h.totales.horasNormales)
        assertNull(Modelos.horas(JSONObject(horas.replace("\"mes\":\"2025-08\"", "\"mes\":\"agosto\""))))
    }
}
