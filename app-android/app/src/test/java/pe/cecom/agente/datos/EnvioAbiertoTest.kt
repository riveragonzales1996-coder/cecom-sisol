package pe.cecom.agente.datos

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pe.cecom.agente.celular.CelularDePrueba

/**
 * D269: lo que el celular recuerda para saber si el envío puede volver solo. Tiene que sobrevivir a
 * que Android cierre la app (por eso se guarda), y borrarse con el registro del celular.
 */
class EnvioAbiertoTest {

    /** Sin el almacén de llaves de Android: aquí no hace falta cifrar de verdad. */
    private class CifradoDeMentira : CifradoDelSecreto {
        override fun cifrar(texto: String): String = "cifrado:$texto"
        override fun descifrar(guardado: String): Descifrado = Descifrado.Texto(guardado.removePrefix("cifrado:"))
        override fun borrarLlave() = Unit
    }

    private val celular = CelularDePrueba()
    private val almacen = Almacen(celular, CifradoDeMentira())

    @Test
    fun recienInstaladaElEnvioEstaCerrado() {
        assertFalse("Sin que la app lo abra, el envío no vuelve solo", almacen.envioAbierto)
        assertFalse(almacen.reanudacionSinConfirmar)
    }

    @Test
    fun loQueSeAbreQuedaGuardadoYLoQueSeCierraTambien() {
        almacen.abrirEnvio()
        // Otra lectura del mismo celular (como tras cerrarse la app) lo ve igual.
        assertTrue(Almacen(celular, CifradoDeMentira()).envioAbierto)
        almacen.cerrarEnvio()
        assertFalse(Almacen(celular, CifradoDeMentira()).envioAbierto)
        // Cerrar lo que ya está cerrado no es un error.
        almacen.cerrarEnvio()
        assertFalse(almacen.envioAbierto)
    }

    @Test
    fun elIntentoSinConfirmarSeAnotaYSeApaga() {
        almacen.reanudacionSinConfirmar = true
        assertTrue(Almacen(celular, CifradoDeMentira()).reanudacionSinConfirmar)
        almacen.reanudacionSinConfirmar = false
        assertFalse(Almacen(celular, CifradoDeMentira()).reanudacionSinConfirmar)
    }

    @Test
    fun alBorrarElRegistroDelCelularNoQuedaNadaAbierto() {
        assertTrue(almacen.guardarSesion("secreto-d269", "Ana", "Quispe"))
        almacen.abrirEnvio()
        almacen.reanudacionSinConfirmar = true
        almacen.finTurnoMs = System.currentTimeMillis() + 60_000L
        almacen.borrarSesion()
        assertFalse(almacen.tieneSesion())
        assertFalse("Un celular sin registro no vuelve a enviar solo", almacen.envioAbierto)
        assertFalse(almacen.reanudacionSinConfirmar)
        assertTrue(almacen.finTurnoMs == 0L)
    }
}
