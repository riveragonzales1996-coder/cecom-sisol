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
        val muchas = (1..80).reversed().map { p(reloj = 1_000L + it, secuencia = it) }
        val lote = Cola.lote(muchas)
        assertEquals(Cola.MAXIMO_POR_ENVIO, lote.size)
        assertEquals((1..50).toList(), lote.map { it.secuencia })
    }

    @Test
    fun loteEnOrdenAunqueElCelularSeHayaReiniciado() {
        // Antes del reinicio el reloj interno iba alto; después volvió a empezar de cero.
        val antes = p(reloj = 9_000_000, arranque = 6, secuencia = 10)
        val despues = p(reloj = 5_000, arranque = 7, secuencia = 11)
        assertEquals(listOf(10, 11), Cola.lote(listOf(despues, antes)).map { it.secuencia })
    }

    @Test
    fun ubicacionesConNumerosImposiblesNoSeGuardan() {
        assertTrue(Cola.valida(-12.1285, -76.8642, 8.5))
        assertTrue(Cola.valida(90.0, -180.0, 0.0))
        assertTrue(Cola.valida(-12.0, -77.0, Cola.PRECISION_MAXIMA_M))
        assertFalse(Cola.valida(Double.NaN, -77.0, 5.0))
        assertFalse(Cola.valida(-12.0, Double.POSITIVE_INFINITY, 5.0))
        assertFalse(Cola.valida(-91.0, -77.0, 5.0))
        assertFalse(Cola.valida(-12.0, 181.0, 5.0))
        assertFalse(Cola.valida(-12.0, -77.0, -1.0))
        assertFalse(Cola.valida(-12.0, -77.0, Double.NaN))
        assertFalse(Cola.valida(-12.0, -77.0, Cola.PRECISION_MAXIMA_M + 1))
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
    fun antesDeEnviarPideUnaUbicacionDeEsteMomento() {
        // D228: sin ubicación del GPS, o con una de más de 30 segundos, se pide una nueva.
        assertTrue(Cola.necesitaFresca(null))
        assertTrue(Cola.necesitaFresca(30_001))
        assertTrue(Cola.necesitaFresca(119_000))
        assertFalse(Cola.necesitaFresca(30_000))
        assertFalse(Cola.necesitaFresca(5_000))
    }

    @Test
    fun elReporteNoEsperaSiLaUbicacionYaEsDeEsteMomento() {
        // D244: con una ubicación del GPS de hace 30 segundos o menos, el reporte sale de inmediato.
        assertEquals(0L, Cola.esperaAntesDelReporte(5_000, 25_000))
        assertEquals(0L, Cola.esperaAntesDelReporte(30_000, 25_000))
        // Sin ubicación, o con una vieja, se espera lo de siempre (regla 1: ubicación de ese momento).
        assertEquals(25_000L, Cola.esperaAntesDelReporte(null, 25_000))
        assertEquals(25_000L, Cola.esperaAntesDelReporte(30_001, 25_000))
        assertEquals(0L, Cola.esperaAntesDelReporte(null, -5))
    }

    @Test
    fun laEsperaSeCuentaEnSegundosParaElAgente() {
        assertEquals(25, Cola.segundosQueFaltan(25_000, 0))
        assertEquals(25, Cola.segundosQueFaltan(25_000, 1))
        assertEquals(24, Cola.segundosQueFaltan(25_000, 1_000))
        assertEquals(1, Cola.segundosQueFaltan(25_000, 24_500))
        assertEquals(0, Cola.segundosQueFaltan(25_000, 25_000))
        assertEquals(0, Cola.segundosQueFaltan(25_000, 99_000))
        assertEquals(25, Cola.segundosQueFaltan(25_000, -3))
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
