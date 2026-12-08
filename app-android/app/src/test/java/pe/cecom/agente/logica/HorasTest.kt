package pe.cecom.agente.logica

import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HorasTest {

    @Test
    fun horaDeLimaSinImportarLaZonaDelCelular() {
        // 12:00 UTC son las 07:00 en Lima (UTC-5, sin horario de verano).
        assertEquals("07:00", Horas.hora(Instant.parse("2026-12-08T12:00:00Z")))
        assertEquals("09/12 19:00", Horas.fechaYHora(Instant.parse("2026-12-10T00:00:00Z")))
        assertEquals("08/12 15:43", Horas.fechaYHora(Instant.parse("2026-12-08T20:43:29.518698Z")))
    }

    @Test
    fun diaEnPalabras() {
        assertEquals("martes 08/12", Horas.dia(LocalDate.parse("2026-12-08")))
        assertEquals("domingo 13/12", Horas.dia(LocalDate.parse("2026-12-13")))
        assertEquals("miércoles 01/01", Horas.dia(LocalDate.parse("2025-01-01")))
    }

    @Test
    fun horaCambiadaEnElCelular() {
        val servidor = Instant.parse("2026-12-08T20:00:00Z")
        assertEquals(10, Horas.desfaseMinutos(servidor, servidor.plusSeconds(600)))
        assertEquals(-3, Horas.desfaseMinutos(servidor, servidor.minusSeconds(200)))
        assertNull(Horas.textoDesfase(1))
        assertNull(Horas.textoDesfase(-1))
        assertEquals("La hora de tu celular está adelantada 10 minutos.", Horas.textoDesfase(10))
        assertEquals("La hora de tu celular está atrasada 3 minutos.", Horas.textoDesfase(-3))
    }

    @Test
    fun relojDelServidorConElRelojInterno() {
        val reloj = RelojServidor(Instant.parse("2026-12-08T20:00:00Z"), 1_000_000)
        assertEquals(Instant.parse("2026-12-08T20:01:30Z"), reloj.ahora(1_090_000))
    }
}
