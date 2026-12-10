package pe.cecom.agente.logica

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** D202: el aviso sale solo la primera vez y no se ofrece repetir la respuesta registrada. */
class RespuestaAvisoTest {

    @Test
    fun saleSoloSiFaltaResponder() {
        assertTrue(RespuestaAviso.mostrarSolo("PENDIENTE"))
        assertFalse(RespuestaAviso.mostrarSolo("ACEPTO"))
        assertFalse(RespuestaAviso.mostrarSolo("NO_ACEPTO"))
        // Sin aviso vigente en el servidor no hay nada que responder.
        assertFalse(RespuestaAviso.mostrarSolo(null))
    }

    @Test
    fun conElAvisoAceptadoBastaElEnlace() {
        assertFalse(RespuestaAviso.tarjetaEnElInicio("ACEPTO"))
        assertTrue(RespuestaAviso.tarjetaEnElInicio("NO_ACEPTO"))
        assertTrue(RespuestaAviso.tarjetaEnElInicio("PENDIENTE"))
        assertTrue(RespuestaAviso.tarjetaEnElInicio(null))
    }

    @Test
    fun noSeRepiteLaRespuestaRegistrada() {
        // Ya aceptó: solo puede retirar su consentimiento (Ley 29733).
        assertFalse(RespuestaAviso.ofrecerAcepto("ACEPTO"))
        assertTrue(RespuestaAviso.ofrecerNoAcepto("ACEPTO"))
        // No aceptó: solo puede aceptar.
        assertTrue(RespuestaAviso.ofrecerAcepto("NO_ACEPTO"))
        assertFalse(RespuestaAviso.ofrecerNoAcepto("NO_ACEPTO"))
        // Primera vez: las dos.
        assertTrue(RespuestaAviso.ofrecerAcepto("PENDIENTE"))
        assertTrue(RespuestaAviso.ofrecerNoAcepto("PENDIENTE"))
    }
}
