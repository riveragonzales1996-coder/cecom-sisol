package pe.cecom.agente.logica

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Hallazgo 141: solo un 401 explicado por el sistema hace perder el registro del celular. */
class RegistroTest {

    @Test
    fun un401ExplicadoPorElSistemaSeCree() {
        assertEquals(401, Registro.estado(401, "SIN_REGISTRO"))
        assertEquals(401, Registro.estado(401, "CELULAR_BLOQUEADO"))
        assertEquals(401, Registro.estado(401, "ACTIVACION_RECHAZADA"))
        assertTrue(Registro.explicado("SIN_REGISTRO"))
    }

    @Test
    fun un401SinExplicacionEsUnErrorDelServidor() {
        // Sin cuerpo, con un código que no es de «sin registro», o con el de otro sistema.
        assertEquals(503, Registro.estado(401, ""))
        assertEquals(503, Registro.estado(401, "REGLA"))
        assertEquals(503, Registro.estado(401, "Unauthorized"))
        assertFalse(Registro.explicado(""))
    }

    @Test
    fun losDemasEstadosNoCambian() {
        for (estado in listOf(200, 400, 403, 404, 409, 413, 429, 500, 502, 503)) {
            assertEquals(estado, Registro.estado(estado, ""))
            assertEquals(estado, Registro.estado(estado, "SIN_REGISTRO"))
        }
    }
}
