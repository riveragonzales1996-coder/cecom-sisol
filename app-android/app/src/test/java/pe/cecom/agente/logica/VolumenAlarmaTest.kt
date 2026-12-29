package pe.cecom.agente.logica

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * D203 y D280: mientras suena, el volumen de alarma va al máximo en las rondas y a la mitad en la
 * asistencia; al callarse vuelve a como estaba.
 */
class VolumenAlarmaTest {

    @Test
    fun laRondaVaAlMaximoYLaAsistenciaALaMitad() {
        assertEquals(7, VolumenAlarma.poner(puesto = null, maximo = 7, suave = false))
        assertEquals(4, VolumenAlarma.poner(puesto = null, maximo = 7, suave = true))
        assertEquals(8, VolumenAlarma.poner(puesto = null, maximo = 15, suave = true))
        // Nunca en cero: no se oiría.
        assertEquals(1, VolumenAlarma.poner(puesto = null, maximo = 1, suave = true))
    }

    @Test
    fun siSuenanJuntasMandaLaRonda() {
        // Sonaba la de la asistencia y llega la ronda: sube.
        assertEquals(7, VolumenAlarma.poner(puesto = 4, maximo = 7, suave = false))
        // Sonaba la ronda y llega la de la asistencia: sigue fuerte.
        assertNull(VolumenAlarma.poner(puesto = 7, maximo = 7, suave = true))
        // La misma otra vez: no se vuelve a tocar el volumen (el agente pudo bajarlo).
        assertNull(VolumenAlarma.poner(puesto = 4, maximo = 7, suave = true))
    }

    @Test
    fun siElAgenteLoMueveMientrasSuenaVuelveALoQueEligio() {
        // Tenía 6; la asistencia lo puso en 4, él lo bajó a 1 y llegó la ronda: vuelve a 1.
        assertEquals(6, VolumenAlarma.recordar(antes = null, actual = 6, puesto = null))
        assertEquals(1, VolumenAlarma.recordar(antes = 6, actual = 1, puesto = 4))
        // Si no lo movió, vuelve al de antes de la primera.
        assertEquals(6, VolumenAlarma.recordar(antes = 6, actual = 4, puesto = 4))
    }

    @Test
    fun siElCelularCierraLaAppMientrasSuenaElVolumenSeRecupera() {
        val guardado = VolumenAlarma.guardar(antes = 7, puesto = 4)
        assertEquals(7, VolumenAlarma.recuperar(guardado, actual = 4))
        // El agente ya lo movió: se respeta.
        assertNull(VolumenAlarma.recuperar(guardado, actual = 2))
        assertNull(VolumenAlarma.guardar(antes = 4, puesto = 4))
        assertNull(VolumenAlarma.recuperar(null, actual = 4))
        assertNull(VolumenAlarma.recuperar("cualquier cosa", actual = 4))
        assertNull(VolumenAlarma.recuperar("7", actual = 4))
    }

    @Test
    fun vuelveAComoEstaba() {
        assertEquals(3, VolumenAlarma.devolver(antes = 3, actual = 7, puesto = 7))
        // La de la asistencia también baja el volumen de quien lo tenía alto: se le devuelve.
        assertEquals(7, VolumenAlarma.devolver(antes = 7, actual = 4, puesto = 4))
        // Si el agente lo cambió mientras sonaba, se respeta lo que eligió.
        assertNull(VolumenAlarma.devolver(antes = 3, actual = 5, puesto = 7))
        // Si no se cambió, no se toca.
        assertNull(VolumenAlarma.devolver(antes = null, actual = 7, puesto = null))
        assertNull(VolumenAlarma.devolver(antes = 4, actual = 4, puesto = 4))
    }
}
