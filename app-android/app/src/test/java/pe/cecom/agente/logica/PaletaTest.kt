package pe.cecom.agente.logica

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * D212: pantallas siempre claras y cada tipo de botón de un color distinto. En la prueba del
 * usuario (10/12, Xiaomi en modo oscuro) «todo era azul» y no se distinguían los botones.
 * Contraste según WCAG 2: 4,5 a 1 para el texto y 3 a 1 para lo que marca un botón.
 */
class PaletaTest {

    private fun legible(texto: Long, fondo: Long, que: String) =
        assertTrue("$que: contraste ${Paleta.contraste(texto, fondo)}", Paleta.contraste(texto, fondo) >= 4.5)

    @Test
    fun elContrasteSeCalculaComoWcag() {
        assertEquals(21.0, Paleta.contraste(0xFF000000, 0xFFFFFFFF), 0.01)
        assertEquals(1.0, Paleta.contraste(0xFF1D4ED8, 0xFF1D4ED8), 0.0001)
    }

    @Test
    fun losTextosSeLeen() {
        legible(Paleta.TEXTO, Paleta.FONDO, "texto sobre la pantalla")
        legible(Paleta.TEXTO, Paleta.TARJETA, "texto sobre una tarjeta")
        legible(Paleta.TEXTO_SUAVE, Paleta.FONDO, "nota sobre la pantalla")
        legible(Paleta.TEXTO_SUAVE, Paleta.TARJETA, "nota sobre una tarjeta")
        legible(Paleta.SOBRE_PRINCIPAL, Paleta.PRINCIPAL, "botón principal")
        legible(Paleta.SOBRE_SECUNDARIO, Paleta.SECUNDARIO, "botón secundario")
        legible(Paleta.ENLACE, Paleta.FONDO, "enlace sobre la pantalla")
        legible(Paleta.ENLACE, Paleta.TARJETA, "enlace sobre una tarjeta")
        legible(Paleta.SOBRE_EMERGENCIA, Paleta.EMERGENCIA, "botón de emergencia")
        legible(Paleta.EMERGENCIA, Paleta.FONDO, "emergencia sin ubicación (borde y letras rojas)")
    }

    @Test
    fun cadaBotonSeDistingue() {
        // Cada botón se separa de la pantalla (lleno o con borde)...
        assertTrue(Paleta.contraste(Paleta.PRINCIPAL, Paleta.FONDO) >= 3.0)
        assertTrue(Paleta.contraste(Paleta.BORDE_SECUNDARIO, Paleta.FONDO) >= 3.0)
        assertTrue(Paleta.contraste(Paleta.BORDE_SECUNDARIO, Paleta.TARJETA) >= 3.0)
        assertTrue(Paleta.contraste(Paleta.EMERGENCIA, Paleta.FONDO) >= 3.0)
        // ...y el principal, el secundario y la emergencia no se parecen entre sí.
        assertTrue(Paleta.contraste(Paleta.PRINCIPAL, Paleta.SECUNDARIO) >= 3.0)
        assertTrue(Paleta.contraste(Paleta.EMERGENCIA, Paleta.SECUNDARIO) >= 3.0)
        assertTrue(Paleta.PRINCIPAL != Paleta.EMERGENCIA)
    }

    private fun archivo(relativo: String): File? {
        val rutas = listOf("src/main/$relativo", "app/src/main/$relativo", "app-android/app/src/main/$relativo")
        return rutas.map { File(it) }.firstOrNull { it.exists() }
    }

    @Test
    fun siempreClaraAunqueElCelularEsteEnModoOscuro() {
        val tema = archivo("java/pe/cecom/agente/ui/Tema.kt")
            ?: throw AssertionError("No se encontró ui/Tema.kt desde ${File(".").absolutePath}")
        assertFalse("El tema no debe seguir el modo oscuro del celular", tema.readText().contains("isSystemInDarkTheme"))
        assertFalse("Sin colores de noche para la ventana", archivo("res/values-night") != null)
        val actividad = archivo("java/pe/cecom/agente/MainActivity.kt")!!.readText()
        assertTrue("Barras del sistema con íconos oscuros", actividad.contains("SystemBarStyle.light"))
    }

    @Test
    fun laUbicacionDeLaEmergenciaSeEnvioSoloCuandoLlego() {
        // Sin señal todavía no se envió (falla vista en la prueba del usuario el 10/12).
        assertEquals("Tu ubicación irá con la emergencia (precisión ±25 m).", EmergenciaReglas.textoUbicacion(25.4, enviada = false))
        assertEquals("Tu ubicación se envió (precisión ±8 m).", EmergenciaReglas.textoUbicacion(8.0, enviada = true))
    }
}
