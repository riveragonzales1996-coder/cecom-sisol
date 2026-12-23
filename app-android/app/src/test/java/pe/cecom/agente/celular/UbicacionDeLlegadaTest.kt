package pe.cecom.agente.celular

import android.location.Location
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pe.cecom.agente.logica.Textos

/**
 * Hallazgo 289: en la llegada antes de la hora, la app daba por «nueva» una ubicación que el celular
 * ya tenía de antes de tocar «Reportar mi llegada». El servidor respondía «fuera» y al agente no se
 * le decía que su celular no había conseguido una de ese momento.
 */
class UbicacionDeLlegadaTest {

    private val celular = CelularDePrueba()

    /** Cuándo tocó el agente (reloj interno del celular). */
    private val alTocar = 100_000L

    private fun toma(gps: Location? = null, red: Location? = null) =
        UbicacionDeLlegada.deLasTomas(celular, UbicacionDeLlegada.Tomas(alTocar, gps, red))

    @Test
    fun unaQueElCelularYaTeniaSeEnviaIgualPeroNoCuentaComoNueva() {
        // Bajo techo no llega ninguna nueva: el celular entrega la de 20 segundos antes.
        val toma = toma(gps = UbicacionFalsa(relojMs = 80_000, latitud = -12.0464, longitud = -77.0428))!!
        assertFalse("Es de antes de tocar", toma.esNueva)
        // Se envía igual y tal como la entregó el celular (reglas 1, 2 y 4).
        assertEquals(-12.0464, toma.ubicacion.latitud, 0.0)
        assertEquals(-77.0428, toma.ubicacion.longitud, 0.0)
        assertEquals(12.0, toma.ubicacion.precision, 0.0)
        assertEquals(80_000L, toma.ubicacion.relojInternoMs)
        assertEquals(HORA + 80_000, toma.ubicacion.horaCelularMs)
        // Y si el servidor responde «fuera», ahora sí se le dice por qué.
        assertTrue(Textos.mensajeLlegada("FUERA", "Estás a 250 m.", toma.esNueva).endsWith(Textos.SIN_UBICACION_NUEVA))
    }

    @Test
    fun laDeDespuesDeTocarCuentaComoNuevaSeaDelGpsODeLaRed() {
        val delGps = toma(gps = UbicacionFalsa(relojMs = 104_000))!!
        assertTrue(delGps.esNueva)
        assertEquals("Estás a 250 m.", Textos.mensajeLlegada("FUERA", "Estás a 250 m.", delGps.esNueva))
        // La del GPS es vieja, pero la de la red es de después de tocar: se envía esa, y es nueva.
        val deLaRed = toma(gps = UbicacionFalsa(relojMs = 80_000), red = UbicacionFalsa(relojMs = 103_000))!!
        assertTrue(deLaRed.esNueva)
        assertEquals(103_000L, deLaRed.ubicacion.relojInternoMs)
        // Las dos son de antes de tocar: no hubo ninguna nueva.
        assertFalse(toma(gps = UbicacionFalsa(relojMs = 80_000), red = UbicacionFalsa(relojMs = 85_000))!!.esNueva)
    }

    @Test
    fun siElCelularNoEntregoNadaNoHayQueEnviar() {
        assertNull(toma())
    }

    private companion object {
        const val HORA = 1_765_000_000_000L
    }

    /** Una ubicación como la que entrega el celular, sin el celular. */
    private class UbicacionFalsa(
        private val relojMs: Long,
        private val latitud: Double = -12.05,
        private val longitud: Double = -77.03,
    ) : Location("gps") {
        override fun getElapsedRealtimeNanos(): Long = relojMs * 1_000_000
        override fun getLatitude(): Double = latitud
        override fun getLongitude(): Double = longitud
        override fun hasAccuracy(): Boolean = true
        override fun getAccuracy(): Float = 12f
        override fun getTime(): Long = HORA + relojMs
    }
}
