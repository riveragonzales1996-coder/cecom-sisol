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

    // ------------------------------------------------------------------ la ubicación «de este momento»

    @Test
    fun alTocarValeLaDelGpsDeEseMomentoYSiNoLaDeLaRed() {
        val alTocar = 100_000L
        // El GPS respondió después de tocar: vale esa, aunque la de la red sea más nueva.
        assertEquals(Cola.Fuente.GPS, Cola.nuevaAlTocar(alTocar, gpsRelojMs = 102_000, redRelojMs = 104_000))
        // Hasta 3 segundos antes de tocar todavía es «de este momento».
        assertEquals(Cola.Fuente.GPS, Cola.nuevaAlTocar(alTocar, gpsRelojMs = 97_000, redRelojMs = null))
        // Hallazgo 213: bajo techo el GPS no responde, pero la red sí: antes no se le preguntaba.
        assertEquals(Cola.Fuente.RED, Cola.nuevaAlTocar(alTocar, gpsRelojMs = null, redRelojMs = 103_000))
        // Android entregó una del GPS que ya tenía, de 20 segundos antes (hallazgo 200): no es nueva.
        assertEquals(Cola.Fuente.RED, Cola.nuevaAlTocar(alTocar, gpsRelojMs = 80_000, redRelojMs = 103_000))
        // Ninguna es de después de tocar: no hubo ubicación nueva.
        assertNull(Cola.nuevaAlTocar(alTocar, gpsRelojMs = 80_000, redRelojMs = 75_000))
        assertNull(Cola.nuevaAlTocar(alTocar, gpsRelojMs = null, redRelojMs = null))
        assertTrue(Cola.esDeDespuesDeTocar(alTocar - Cola.ANTES_DE_TOCAR_MS, alTocar))
        assertFalse(Cola.esDeDespuesDeTocar(alTocar - Cola.ANTES_DE_TOCAR_MS - 1, alTocar))
        assertFalse(Cola.esDeDespuesDeTocar(null, alTocar))
    }

    @Test
    fun enLaLlegadaAntesDeHoraUnaDelGpsViejaNoLeGanaAUnaDeLaRedNueva() {
        val alTocar = 100_000L
        // Hallazgo 213: antes valía la del GPS de antes de tocar aunque la de la red fuera posterior.
        assertEquals(Cola.Fuente.RED, Cola.paraLaLlegada(alTocar, gpsRelojMs = 80_000, redRelojMs = 103_000))
        assertEquals(Cola.Fuente.GPS, Cola.paraLaLlegada(alTocar, gpsRelojMs = 101_000, redRelojMs = 103_000))
        // Si ninguna es nueva, vale la que el celular entregó (primero la del GPS), como antes.
        assertEquals(Cola.Fuente.GPS, Cola.paraLaLlegada(alTocar, gpsRelojMs = 80_000, redRelojMs = 85_000))
        assertEquals(Cola.Fuente.RED, Cola.paraLaLlegada(alTocar, gpsRelojMs = null, redRelojMs = 85_000))
        assertNull(Cola.paraLaLlegada(alTocar, gpsRelojMs = null, redRelojMs = null))
    }

    @Test
    fun siNoLlegoNadaNuevoSeGuardaLaMasRecienteQueNoSeHabiaGuardado() {
        // Hallazgo 213: la última guardada es la del GPS de hace 90 s; la red dio una hace 10 s. Antes
        // no se guardaba nada y el servidor decidía con la de hace 90 s.
        assertEquals(Cola.Fuente.RED, Cola.masRecienteSinGuardar(gpsRelojMs = 10_000, redRelojMs = 90_000, ultimaGuardadaRelojMs = 10_000))
        assertEquals(Cola.Fuente.GPS, Cola.masRecienteSinGuardar(gpsRelojMs = 95_000, redRelojMs = 90_000, ultimaGuardadaRelojMs = 10_000))
        // Con la misma hora, la del GPS.
        assertEquals(Cola.Fuente.GPS, Cola.masRecienteSinGuardar(gpsRelojMs = 90_000, redRelojMs = 90_000, ultimaGuardadaRelojMs = null))
        // La más reciente ya es la guardada: no hay nada que añadir.
        assertNull(Cola.masRecienteSinGuardar(gpsRelojMs = 10_000, redRelojMs = 5_000, ultimaGuardadaRelojMs = 10_000))
        assertNull(Cola.masRecienteSinGuardar(gpsRelojMs = null, redRelojMs = null, ultimaGuardadaRelojMs = null))
        assertEquals(Cola.Fuente.RED, Cola.masRecienteSinGuardar(gpsRelojMs = null, redRelojMs = 5_000, ultimaGuardadaRelojMs = null))
    }

    @Test
    fun aCadaProveedorSeLeEsperaMenosQueElTotal() {
        // Hallazgo 213: con la misma espera para el GPS y para el total, el corte se llevaba la de la
        // red que ya había llegado. 25 s es «Reportar mi llegada»; 20 s, la de antes de cada vuelta.
        assertEquals(23_000L, Cola.esperaDeCadaProveedor(25_000))
        assertEquals(18_000L, Cola.esperaDeCadaProveedor(Cola.ESPERA_FRESCA_MS))
        for (total in listOf(1_000L, 3_000L, 8_000L, 20_000L, 25_000L, 30_000L)) {
            assertTrue(Cola.esperaDeCadaProveedor(total) < total)
            assertTrue(Cola.esperaDeCadaProveedor(total) > 0)
        }
        assertEquals(0L, Cola.esperaDeCadaProveedor(0))
    }

    // ------------------------------------------------------------------ fin del turno (regla 8)

    @Test
    fun pasadoElFinDelTurnoNoSeTomaNiSeGuardaMas() {
        val fin = 1_000_000L
        // Hallazgo 216: sin señal, la app seguía guardando el recorrido hasta una hora después.
        assertFalse(Cola.pasoElFin(fin, fin - 1))
        assertFalse(Cola.pasoElFin(fin, fin))
        assertTrue(Cola.pasoElFin(fin, fin + 1))
        assertTrue(Cola.pasoElFin(fin, fin + 20 * 60_000L))
        // Sin fin conocido no se puede saber: lo dice el servidor en su siguiente respuesta.
        assertFalse(Cola.pasoElFin(0, fin))
        // Doblete: el servidor dio un fin nuevo (más tarde) y se vuelve a guardar.
        assertFalse(Cola.pasoElFin(fin + 12 * 3_600_000L, fin + 30_000))
    }

    // ------------------------------------------------------------------ ráfaga del GPS (hallazgo 217)

    @Test
    fun deLaRafagaSeGuardaUnaSolaLaDeMenorMargenDeError() {
        // Recién encendido el GPS declara 45 m; a los pocos segundos baja. Antes se guardaba la primera.
        assertEquals(2, Cola.mejorDeRafaga(listOf(45.0, 30.0, 12.0, 18.0)))
        assertEquals(0, Cola.mejorDeRafaga(listOf(8.0)))
        // Con el mismo margen, la más nueva.
        assertEquals(3, Cola.mejorDeRafaga(listOf(20.0, 15.0, 25.0, 15.0)))
        // La que no informa su margen cuenta como la peor, pero si es la única, es esa.
        assertEquals(1, Cola.mejorDeRafaga(listOf(null, 60.0, null)))
        assertEquals(0, Cola.mejorDeRafaga(listOf(null)))
        assertEquals(1, Cola.mejorDeRafaga(listOf(Double.NaN, 300.0)))
        assertNull(Cola.mejorDeRafaga(emptyList()))
    }

    @Test
    fun laRafagaDuraOchoSegundosOSeCortaConDiezMetros() {
        assertEquals(8_000L, Cola.RAFAGA_MAXIMA_MS)
        assertFalse(Cola.rafagaTermina(pasadoMs = 0, precisionM = 45.0))
        assertFalse(Cola.rafagaTermina(pasadoMs = 7_999, precisionM = 10.1))
        // Ya declara 10 m o menos: no hace falta seguir escuchando (ni empezar la ráfaga).
        assertTrue(Cola.rafagaTermina(pasadoMs = 0, precisionM = 10.0))
        assertTrue(Cola.rafagaTermina(pasadoMs = 3_000, precisionM = 6.5))
        // Nunca más de 8 segundos, declare lo que declare (o aunque no informe su margen).
        assertTrue(Cola.rafagaTermina(pasadoMs = 8_000, precisionM = 45.0))
        assertTrue(Cola.rafagaTermina(pasadoMs = 60_000, precisionM = null))
        assertFalse(Cola.rafagaTermina(pasadoMs = 2_000, precisionM = null))
    }

    @Test
    fun unaRafagaComoLaDelCelular() {
        // Una ubicación por segundo desde la primera del ciclo: se escucha hasta que termina y se
        // elige una sola, real, sin promediar nada (regla 2).
        val llegan = listOf(0L to 48.0, 1_000L to 35.0, 2_000L to 22.0, 3_000L to 9.0, 4_000L to 7.0)
        val escuchadas = mutableListOf<Double?>()
        for ((pasado, precision) in llegan) {
            escuchadas += precision
            if (Cola.rafagaTermina(pasado, precision)) break
        }
        assertEquals("Se corta apenas una declara 10 m o menos", 4, escuchadas.size)
        assertEquals(9.0, escuchadas[Cola.mejorDeRafaga(escuchadas)!!]!!, 0.0)
    }
}
