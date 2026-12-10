package pe.cecom.agente.logica

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ColaTest {

    private fun p(reloj: Long, arranque: Int? = 7, secuencia: Int = 1, hora: Long = 1_000_000L) = Pendiente(
        uuid = "u$secuencia-$reloj",
        latitud = -12.0,
        longitud = -77.0,
        precision = 8.0,
        bateria = 80,
        horaCelularMs = hora,
        relojInternoMs = reloj,
        arranque = arranque,
        secuencia = secuencia,
        simulada = false,
        proveedor = "gps",
    )

    @Test
    fun edadConElRelojInterno() {
        assertEquals(60_000L, Cola.edadMs(p(1_000), 61_000, 7))
        // Aunque cambien la hora del celular, la edad no cambia: solo cuenta el reloj interno.
        assertEquals(0L, Cola.edadMs(p(5_000), 5_000, 7))
    }

    @Test
    fun sinEdadSiElCelularSeReinicio() {
        assertNull(Cola.edadMs(p(1_000, arranque = 7), 61_000, 8))
        assertNull(Cola.edadMs(p(1_000, arranque = null), 61_000, 7))
        assertNull(Cola.edadMs(p(1_000, arranque = 7), 61_000, null))
        // Reloj interno «hacia atrás» o más de un día: no se puede confiar.
        assertNull(Cola.edadMs(p(70_000), 61_000, 7))
        assertNull(Cola.edadMs(p(0), Cola.EDAD_MAXIMA_MS + 1, 7))
    }

    @Test
    fun loteLasMasAntiguasPrimeroYHastaCincuenta() {
        val muchas = (1..80).map { p(reloj = 100_000L - it, secuencia = it) }
        val lote = Cola.lote(muchas)
        assertEquals(Cola.MAXIMO_POR_ENVIO, lote.size)
        assertEquals(80, lote.first().secuencia) // la de reloj más bajo
        assertTrue(lote.zipWithNext().all { (a, b) -> a.relojInternoMs <= b.relojInternoMs })
    }

    @Test
    fun vencidasDeMasDeUnDia() {
        val dia = Cola.EDAD_MAXIMA_MS
        val reciente = p(reloj = dia, secuencia = 1)
        val vieja = p(reloj = 0, secuencia = 2)
        // Mismo arranque: decide el reloj interno.
        assertEquals(listOf(vieja), Cola.vencidas(listOf(reciente, vieja), dia + 1, 7, 0))
        // Otro arranque: decide la hora del celular.
        val antesDelReinicio = p(reloj = 5, arranque = 6, secuencia = 3, hora = 0)
        val tambien = p(reloj = 5, arranque = 6, secuencia = 4, hora = dia)
        assertEquals(listOf(antesDelReinicio), Cola.vencidas(listOf(antesDelReinicio, tambien), 10, 7, dia + 1))
    }

    @Test
    fun intervaloEntre30y240Segundos() {
        assertEquals(120, Cola.intervaloSeg(null))
        assertEquals(30, Cola.intervaloSeg(5))
        assertEquals(240, Cola.intervaloSeg(999))
        assertEquals(90, Cola.intervaloSeg(90))
    }

    @Test
    fun noGuardaUbicacionesSeguidas() {
        assertTrue(Cola.conviene(null, 1_000, 120))
        assertFalse(Cola.conviene(0, 95_999, 120))
        assertTrue(Cola.conviene(0, 96_000, 120))
    }
}
