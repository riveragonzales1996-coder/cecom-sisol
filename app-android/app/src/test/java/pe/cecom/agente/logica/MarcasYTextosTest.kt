package pe.cecom.agente.logica

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarcasYTextosTest {

    @Test
    fun familiaDeLaMarca() {
        assertEquals(Marcas.Familia.XIAOMI, Marcas.familia("Xiaomi", "Redmi"))
        assertEquals(Marcas.Familia.XIAOMI, Marcas.familia("Xiaomi", "POCO"))
        assertEquals(Marcas.Familia.SAMSUNG, Marcas.familia("samsung", "samsung"))
        assertEquals(Marcas.Familia.OPPO, Marcas.familia("realme", "realme"))
        assertEquals(Marcas.Familia.VIVO, Marcas.familia("vivo", "vivo"))
        assertEquals(Marcas.Familia.MOTOROLA, Marcas.familia("motorola", "moto"))
        assertEquals(Marcas.Familia.OTRA, Marcas.familia("Google", "google"))
    }

    @Test
    fun pasosParaXiaomi() {
        val pasos = Marcas.pasos(Marcas.Familia.XIAOMI, "CECOM Agente")
        assertTrue(pasos.any { "Sin restricciones" in it })
        assertTrue(pasos.any { "Inicio automático" in it })
        assertTrue(pasos.all { it.endsWith(".") })
        assertTrue(Marcas.pasos(Marcas.Familia.OTRA, "CECOM Agente").isEmpty())
    }

    @Test
    fun codigosDelServidorEnPalabras() {
        assertEquals("Turno de noche", Textos.turno("NOCTURNO"))
        assertEquals("Retén", Textos.tipo("RETEN"))
        assertEquals("Sur", Textos.zona("SUR"))
        assertNull(Textos.relevo(null))
        assertEquals("Tu llegada todavía no está registrada.", Textos.relevo("PENDIENTE"))
        assertEquals("Estado del relevo: otro_estado", Textos.relevo("OTRO_ESTADO"))
    }
}
