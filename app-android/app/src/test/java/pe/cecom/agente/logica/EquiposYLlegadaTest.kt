package pe.cecom.agente.logica

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EquiposYLlegadaTest {

    @Test
    fun faltanLosNoMarcados() {
        assertEquals(
            listOf("LINTERNA", "CUADERNO", "GARRET"),
            Equipos.faltantes(setOf("CELULAR", "RADIO"), arma = false, armaRecibidos = setOf("FUNDA")),
        )
        assertEquals(
            listOf("CORREA", "FUNDA"),
            Equipos.faltantes(Equipos.EQUIPOS.map { it.codigo }.toSet(), arma = true, armaRecibidos = setOf("MUNICION")),
        )
        assertEquals("Linterna, Cuaderno de ocurrencias", Equipos.nombres(listOf("LINTERNA", "CUADERNO")))
    }

    @Test
    fun marcadosSoloDeLaListaYEnOrden() {
        assertEquals(listOf("CELULAR", "GARRET"), Equipos.marcados(Equipos.EQUIPOS, setOf("GARRET", "TELEVISOR", "CELULAR")))
    }

    @Test
    fun respuestasDeLaLlegada() {
        assertEquals(Textos.Tono.BIEN, Textos.tonoLlegada("DENTRO"))
        assertEquals(Textos.Tono.ATENCION, Textos.tonoLlegada("FUERA"))
        assertEquals(Textos.Tono.MAL, Textos.tonoLlegada("UBICACION_SIMULADA"))
        assertEquals(Textos.Tono.NEUTRO, Textos.tonoLlegada("SIN_PUESTO"))
        assertEquals("Llegada validada", Textos.tituloLlegada("DENTRO"))
    }

    @Test
    fun textoDelEnvio() {
        assertEquals("Turno en curso: tu ubicación se envía cada 2 min", Textos.envio(Textos.Envio.ENVIANDO, 0, 120))
        assertTrue(Textos.envio(Textos.Envio.SIN_SENAL, 3, 90).endsWith("3 ubicaciones guardadas para enviar"))
        assertTrue(Textos.envio(Textos.Envio.ENVIANDO, 1, 45).contains("cada 45 s · 1 ubicación guardada"))
    }
}
