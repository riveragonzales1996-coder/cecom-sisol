package pe.cecom.agente.logica

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** D203: mientras suena, el volumen de alarma va al máximo; al callarse vuelve a como estaba. */
class VolumenAlarmaTest {

    @Test
    fun subeAlMaximo() {
        assertEquals(7, VolumenAlarma.subir(actual = 3, maximo = 7))
        assertEquals(7, VolumenAlarma.subir(actual = 0, maximo = 7))
        assertNull(VolumenAlarma.subir(actual = 7, maximo = 7))
    }

    @Test
    fun vuelveAComoEstaba() {
        assertEquals(3, VolumenAlarma.devolver(antes = 3, actual = 7, maximo = 7))
        // Si el agente lo cambió mientras sonaba, se respeta lo que eligió.
        assertNull(VolumenAlarma.devolver(antes = 3, actual = 5, maximo = 7))
        // Si no se subió, no se toca.
        assertNull(VolumenAlarma.devolver(antes = null, actual = 7, maximo = 7))
    }
}
