package pe.cecom.agente.logica

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** F2.4: cómo se achica una foto y qué pasa con la ubicación de una emergencia (D204). */
class OcurrenciaYEmergenciaTest {

    @Test
    fun laFotoSeAchicaSinDeformarse() {
        // Una foto de 12 megapíxeles se abre a la mitad y queda en 1600 de lado mayor.
        assertEquals(2, FotoReglas.muestreo(4000, 3000))
        assertEquals(Pair(1600, 1200), FotoReglas.medidas(2000, 1500))
        // De pie también.
        assertEquals(Pair(1200, 1600), FotoReglas.medidas(1500, 2000))
        // Una de 8000 se abre a la cuarta parte.
        assertEquals(4, FotoReglas.muestreo(8000, 6000))
        // Una chica no se toca.
        assertEquals(1, FotoReglas.muestreo(800, 600))
        assertEquals(Pair(800, 600), FotoReglas.medidas(800, 600))
        // Medidas imposibles no rompen nada.
        assertEquals(1, FotoReglas.muestreo(0, 600))
        // Siempre por debajo de los 700 KB del servidor.
        assertTrue(FotoReglas.BYTES_MAXIMOS < 700_000)
    }

    @Test
    fun laUbicacionDeLaEmergencia() {
        // En su turno, con el aviso aceptado: va sola.
        assertEquals(EmergenciaReglas.Ubicacion.AUTOMATICA, EmergenciaReglas.ubicacion(true, true, true))
        // Fuera de turno, o sin el aviso aceptado: elige el agente (D204).
        assertEquals(EmergenciaReglas.Ubicacion.ELIGE, EmergenciaReglas.ubicacion(false, true, true))
        assertEquals(EmergenciaReglas.Ubicacion.ELIGE, EmergenciaReglas.ubicacion(true, false, true))
        // Sin permiso de ubicación sale igual, sin ella.
        assertEquals(EmergenciaReglas.Ubicacion.SIN_PERMISO, EmergenciaReglas.ubicacion(true, true, false))
        // Una ubicación nueva se envía solo si es mejor.
        assertTrue(EmergenciaReglas.mejor(null, 30.0))
        assertTrue(EmergenciaReglas.mejor(25.0, 8.0))
        assertFalse(EmergenciaReglas.mejor(8.0, 25.0))
    }

    @Test
    fun unaEmergenciaQueNoSalioVenceALosTreintaMinutos() {
        assertTrue(EmergenciaReglas.vigente(0L, 29 * 60_000L))
        assertFalse(EmergenciaReglas.vigente(0L, 31 * 60_000L))
        // Un reloj que va para atrás no la deja vigente para siempre.
        assertFalse(EmergenciaReglas.vigente(10_000L, 0L))
    }

    @Test
    fun unaEmergenciaNoSePierdeSiElServidorPideEsperar() {
        // Revisión de la F2: con «espera un minuto» (tope de pedidos del celular) o el servidor
        // ocupado se sigue intentando.
        assertTrue(EmergenciaReglas.seReintenta(429, "DEMASIADAS_PETICIONES"))
        assertTrue(EmergenciaReglas.seReintenta(500, ""))
        assertTrue(EmergenciaReglas.seReintenta(503, ""))
        // La sexta en 10 minutos es un rechazo (D206): el agente ve «llama a la central».
        assertFalse(EmergenciaReglas.seReintenta(429, "DEMASIADAS_EMERGENCIAS"))
        // Un rechazo de verdad (datos inválidos, ya no existe) no se reintenta.
        assertFalse(EmergenciaReglas.seReintenta(400, "DATOS_INVALIDOS"))
        assertFalse(EmergenciaReglas.seReintenta(404, ""))
        assertFalse(EmergenciaReglas.seReintenta(409, ""))
    }
}
