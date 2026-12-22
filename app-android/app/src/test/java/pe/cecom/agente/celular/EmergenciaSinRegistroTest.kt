package pe.cecom.agente.celular

import java.util.Collections
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import pe.cecom.agente.datos.Api
import pe.cecom.agente.datos.EmergenciaPendiente
import pe.cecom.agente.logica.Textos

/**
 * Hallazgo 255: si el servidor ya no reconoce este celular (bloqueado, o el agente activó otro), la
 * emergencia que esperaba señal se borra con el registro. Antes el agente solo veía «este celular ya
 * no está registrado»: nada le decía que su pedido de ayuda NO había salido y que tenía que llamar.
 */
class EmergenciaSinRegistroTest {

    private val celular = CelularDePrueba()
    private val avisos: MutableList<Pair<String, String>> = Collections.synchronizedList(mutableListOf())

    @Before
    fun preparar() {
        Avisos.paraPruebas = { titulo, mensaje -> avisos.add(titulo to mensaje) }
    }

    @After
    fun terminar() {
        Avisos.paraPruebas = null
        EnvioDeEmergencia.enPantalla = null
    }

    private fun emergencia(uuid: String) = EmergenciaPendiente(
        uuid = uuid,
        texto = "Me amenazan",
        creadaMs = System.currentTimeMillis(),
        conUbicacion = false,
        ubicacion = null,
    )

    /** Envía contra un servidor que responde eso (sin red: ver [ConexionFalsa]). */
    private fun enviarCon(estado: Int, cuerpo: String): EnvioDeEmergencia.Intento {
        val api = Api(BASE, "secreto", abrir = { ConexionFalsa(estado, cuerpo) })
        return EnvioDeEmergencia.enviarPendiente(celular, BASE, "secreto", api = api)
    }

    private val noSalio = "Tu emergencia NO salió: llama a la central" to
        "Este celular ya no está registrado y tu emergencia NO salió. Llama a la central o pide ayuda."

    @Test
    fun siElServidorYaNoReconoceElCelularElAgenteSeEnteraDeQueSuEmergenciaNoSalio() {
        EnvioDeEmergencia.guardar(celular, emergencia("sin-registro"))
        val intento = enviarCon(401, """{"codigo":"CELULAR_BLOQUEADO","mensaje":"Este celular fue bloqueado."}""")
        assertEquals(EnvioDeEmergencia.Intento.SinRegistro, intento)
        assertEquals("Recibe el aviso de que NO salió y de que llame", listOf(noSalio), avisos.toList())
        assertNull(EnvioDeEmergencia.pendiente(celular))
        assertFalse(EnvioDeEmergencia.entregada(celular, "sin-registro"))
        assertEquals(noSalio.second, Textos.EMERGENCIA_SIN_REGISTRO)
    }

    @Test
    fun un401QueElSistemaNoExplicaNoBorraLaEmergencia() {
        // Hallazgo 141: un 401 sin el código del sistema es un error pasajero, no «sin registro».
        EnvioDeEmergencia.guardar(celular, emergencia("sigue"))
        assertEquals(EnvioDeEmergencia.Intento.SinConexion, enviarCon(401, ""))
        assertEquals("sigue", EnvioDeEmergencia.pendiente(celular)?.uuid)
        assertTrue(avisos.isEmpty())
    }

    @Test
    fun antesDeBorrarElRegistroSeAvisaSiQuedaUnaEmergenciaSinSalir() {
        // Lo que hacen la pantalla, el envío del turno y el refresco justo antes de borrar todo.
        EnvioDeEmergencia.guardar(celular, emergencia("esperaba-senal"))
        assertTrue(EnvioDeEmergencia.avisarSiQuedaSinSalir(celular))
        assertEquals(listOf(noSalio), avisos.toList())
    }

    @Test
    fun sinEmergenciaGuardadaNoSeAvisaNada() {
        assertFalse(EnvioDeEmergencia.avisarSiQuedaSinSalir(celular))
        assertTrue(avisos.isEmpty())
    }

    private companion object {
        const val BASE = "http://prueba.invalid"
    }
}
