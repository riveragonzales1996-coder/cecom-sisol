package pe.cecom.agente.logica

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ServidorTest {
    private val fijo = "https://cecomcontrol.com"

    @Test
    fun laAppQueSeReparteUsaSiempreElServidorFijo() {
        assertEquals(fijo, Servidor.vigente(fijo, null, editable = false))
    }

    @Test
    fun laAppQueSeReparteNoHaceCasoDeUnaDireccionGuardada() {
        // Una versión anterior dejaba guardar otra dirección: ya no cuenta.
        assertEquals(fijo, Servidor.vigente(fijo, "http://192.168.1.50:8081", editable = false))
    }

    @Test
    fun sinServidorFijoNoHayServidorAunqueHayaUnoGuardado() {
        assertNull(Servidor.vigente("", "http://192.168.1.50:8081", editable = false))
    }

    @Test
    fun laVersionDeDepuracionRespetaLaDireccionGuardada() {
        assertEquals("http://192.168.1.50:8081", Servidor.vigente(fijo, "http://192.168.1.50:8081", editable = true))
        assertEquals(fijo, Servidor.vigente(fijo, null, editable = true))
        assertEquals(fijo, Servidor.vigente(fijo, " ", editable = true))
        assertNull(Servidor.vigente("", null, editable = true))
    }
}
