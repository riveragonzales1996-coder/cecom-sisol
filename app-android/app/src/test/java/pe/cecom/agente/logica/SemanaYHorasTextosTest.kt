package pe.cecom.agente.logica

import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** F2.5: los textos de «Mi semana», «Mis horas» y la ayuda de cada pantalla (D64). */
class SemanaYHorasTextosTest {

    private val hoy = LocalDate.parse("2025-09-15") // lunes

    @Test
    fun tituloDeCadaDia() {
        assertEquals("Hoy · lunes 15/09", Horas.tituloDia(hoy, hoy))
        assertEquals("Mañana · martes 16/09", Horas.tituloDia(hoy.plusDays(1), hoy))
        // De madrugada, el turno de noche que empezó ayer.
        assertEquals("Ayer · domingo 14/09", Horas.tituloDia(hoy.minusDays(1), hoy))
        assertEquals("Miércoles 17/09", Horas.tituloDia(hoy.plusDays(2), hoy))
    }

    @Test
    fun semanaYMes() {
        assertEquals("14/07 al 20/07", Horas.rango(LocalDate.parse("2031-07-14"), LocalDate.parse("2031-07-20")))
        assertEquals("01/07", Horas.rango(LocalDate.parse("2031-07-01"), LocalDate.parse("2031-07-01")))
        assertEquals("julio de 2031", Horas.mes(YearMonth.of(2031, 7)))
        assertEquals("diciembre de 2026", Horas.mes(YearMonth.of(2026, 12)))
    }

    @Test
    fun queEsCadaDia() {
        assertEquals(Textos.Dia.TRABAJA, Textos.dia("TURNO"))
        assertEquals(Textos.Dia.TRABAJA, Textos.dia("RETEN"))
        assertEquals(Textos.Dia.LIBRE, Textos.dia("DESCANSO_MEDICO"))
        assertEquals(Textos.Dia.LIBRE, Textos.dia("FERIADO_LIBRE"))
        assertEquals(Textos.Dia.SIN_PROGRAMAR, Textos.dia("SIN_PROGRAMAR"))
    }

    @Test
    fun detalleDeUnDiaDeHoras() {
        assertEquals(
            "07:02 a 19:04 · S. Mirones · 12 h normales",
            Textos.detalleHoras("07:02", "19:04", false, "S. Mirones", 12, null, null, null, false),
        )
        assertEquals(
            "07:00 a 23:00 · S. Mirones · 12 h normales · +4 h extras en S. Chorrillos · feriado: Navidad",
            Textos.detalleHoras("07:00", "23:00", false, "S. Mirones", 12, 4, "S. Chorrillos", "Navidad", false),
        )
        // Nadie registró su relevo: la salida es el fin del turno.
        assertTrue(
            Textos.detalleHoras("07:00", "19:00", true, null, 12, null, null, null, false)
                .startsWith("07:00 a 19:00 (salida estimada"),
        )
        // Hoy, todavía en su turno.
        assertEquals("Entró a las 07:05 · 12 h normales", Textos.detalleHoras("07:05", null, false, null, 12, null, null, null, false))
        // Un día corregido por el centro de control (sin quién ni por qué) y un día libre.
        assertEquals(
            "S. Mirones · 12 h normales · corregido por el centro de control",
            Textos.detalleHoras(null, null, false, "S. Mirones", 12, null, null, null, true),
        )
        assertEquals("", Textos.detalleHoras(null, null, false, null, 0, null, null, null, false))
    }

    @Test
    fun resumenDelMesSoloConLoQueHubo() {
        assertEquals("Faltas: 1 · Descanso médico: 2", Textos.resumenMes(1, 0, 0, 2, 0, 0, 0))
        assertNull(Textos.resumenMes(0, 0, 0, 0, 0, 0, 0))
    }

    @Test
    fun cadaPantallaTieneSuAyuda() {
        assertEquals(16, Ayuda.CLAVES.size)
        for (clave in Ayuda.CLAVES) {
            val t = Ayuda.de(clave)!!
            assertTrue(clave, t.paraQue.isNotBlank())
            assertTrue(clave, t.pasos.size >= 3)
            assertFalse(clave, t.pasos.any { it.isBlank() })
        }
        assertNull(Ayuda.de(null))
        assertNull(Ayuda.de("CARGANDO"))
        // Usa los nombres de los botones que ve el agente.
        assertTrue(Ayuda.de(Ayuda.INICIO)!!.pasos.any { "«Mi semana»" in it && "«Mis horas»" in it })
        assertTrue(Ayuda.de(Ayuda.HORAS)!!.pasos.any { "12 horas" in it })
    }
}
