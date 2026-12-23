package pe.cecom.agente.datos

import java.security.InvalidKeyException
import java.security.UnrecoverableKeyException
import javax.crypto.AEADBadTagException
import javax.crypto.IllegalBlockSizeException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pe.cecom.agente.celular.CelularDePrueba

/**
 * Hallazgos 231 y 254: el secreto del celular se guarda cifrado con una llave del propio equipo, y
 * leerlo puede fallar un instante sin que se haya perdido nada. Antes, UNA falla bastaba para borrar
 * el registro y todo lo guardado (reportes, ocurrencias, emergencia), o para cerrar el envío del
 * turno. Aquí el cifrado es de mentira: falla cuando la prueba lo pide.
 */
class SecretoDelCelularTest {

    /** Un cifrado sin el almacén de llaves: lo «cifrado» es el texto con una marca delante. */
    private class CifradoDeMentira : CifradoDelSecreto {
        /** Lo que responde cada lectura, en orden; cuando se acaba, lee bien. */
        val fallas = ArrayDeque<Descifrado>()
        var lecturas = 0
        var llaveBorrada = false

        override fun cifrar(texto: String): String = "cifrado:$texto"

        override fun descifrar(guardado: String): Descifrado {
            lecturas++
            return fallas.removeFirstOrNull() ?: Descifrado.Texto(guardado.removePrefix("cifrado:"))
        }

        override fun borrarLlave() {
            llaveBorrada = true
        }
    }

    private val celular = CelularDePrueba()
    private val cifrado = CifradoDeMentira()
    private val almacen = Almacen(celular, cifrado)

    @After
    fun limpiar() {
        // La copia en memoria del secreto es de toda la app: no debe pasar de una prueba a otra.
        almacen.borrarSesion()
    }

    private fun activar(secreto: String) = assertTrue(almacen.guardarSesion(secreto, "Ana", "Quispe"))

    @Test
    fun siElAlmacenDeLlavesFallaDosVecesYALaTerceraRespondeSeObtieneElSecreto() {
        activar("secreto-254-a")
        cifrado.fallas.addAll(listOf(Descifrado.NoSePudoAhora, Descifrado.NoSePudoAhora))
        assertEquals(Almacen.Lectura.Listo("secreto-254-a"), almacen.leerSecreto())
        assertEquals("Se reintentó hasta que respondió", 3, cifrado.lecturas)
        assertTrue("No se borró el registro", almacen.tieneSesion())
        assertFalse(cifrado.llaveBorrada)
    }

    @Test
    fun siNoSePuedeLeerAhoraNoSeBorraNadaYSePuedeIntentarDespues() {
        activar("secreto-254-b")
        almacen.reportesPendientes = "[lo guardado sin señal]"
        repeat(3) { cifrado.fallas.add(Descifrado.NoSePudoAhora) }
        assertEquals(Almacen.Lectura.NoSePudoAhora, almacen.leerSecreto())
        assertEquals("Tres intentos y se rinde por esta vez", 3, cifrado.lecturas)
        assertTrue("El registro sigue guardado", almacen.tieneSesion())
        assertEquals("Y lo que esperaba señal también", "[lo guardado sin señal]", almacen.reportesPendientes)
        assertFalse(cifrado.llaveBorrada)
        // Más tarde el almacén de llaves responde: no hubo que pedir un código nuevo.
        assertEquals(Almacen.Lectura.Listo("secreto-254-b"), almacen.leerSecreto())
    }

    @Test
    fun unaFallaDefinitivaSeInformaComoPerdidoSinReintentar() {
        activar("secreto-254-c")
        cifrado.fallas.add(Descifrado.Perdido)
        assertEquals(Almacen.Lectura.Perdido, almacen.leerSecreto())
        assertEquals("No tiene sentido reintentar", 1, cifrado.lecturas)
        // Leer nunca borra: eso lo decide la pantalla, y solo al abrir la app.
        assertTrue(almacen.tieneSesion())
    }

    @Test
    fun elSecretoYaLeidoNoVuelveAPedirseAlAlmacenDeLlaves() {
        activar("secreto-231-a")
        assertEquals(Almacen.Lectura.Listo("secreto-231-a"), almacen.leerSecreto())
        assertEquals(1, cifrado.lecturas)
        // Los botones de la pantalla: aunque el almacén de llaves falle ahora, no les afecta.
        repeat(5) { cifrado.fallas.add(Descifrado.NoSePudoAhora) }
        repeat(4) { assertEquals(Almacen.Lectura.Listo("secreto-231-a"), almacen.leerSecreto()) }
        // También vale para el envío del turno y el refresco, que usan su propio Almacen.
        assertEquals(Almacen.Lectura.Listo("secreto-231-a"), Almacen(celular, cifrado).leerSecreto())
        assertEquals("Una sola lectura del almacén de llaves por arranque de la app", 1, cifrado.lecturas)
    }

    @Test
    fun sinRegistroGuardadoNoHaySecretoNiSeUsaLaCopia() {
        assertEquals(Almacen.Lectura.SinSesion, almacen.leerSecreto())
        activar("secreto-231-b")
        assertEquals(Almacen.Lectura.Listo("secreto-231-b"), almacen.leerSecreto())
        // El servidor dejó de reconocer el celular (401) y se borró el registro.
        almacen.borrarSesion()
        assertTrue("Con el registro se borra la llave", cifrado.llaveBorrada)
        assertEquals("La copia en memoria no sobrevive al registro", Almacen.Lectura.SinSesion, almacen.leerSecreto())
        assertEquals(Almacen.Lectura.SinSesion, Almacen(celular, cifrado).leerSecreto())
    }

    @Test
    fun alActivarOtraVezValeElSecretoNuevo() {
        activar("secreto-viejo")
        assertEquals(Almacen.Lectura.Listo("secreto-viejo"), almacen.leerSecreto())
        activar("secreto-nuevo")
        assertEquals(Almacen.Lectura.Listo("secreto-nuevo"), almacen.leerSecreto())
    }

    @Test
    fun lasAperturasSinLeerSeCuentanYSeOlvidanAlBorrarOActivar() {
        activar("secreto-254-d")
        assertEquals(0, almacen.aperturasSinLeer)
        almacen.aperturasSinLeer = 2
        assertEquals(2, almacen.aperturasSinLeer)
        activar("secreto-254-e")
        assertEquals("Un registro nuevo empieza de cero", 0, almacen.aperturasSinLeer)
        almacen.aperturasSinLeer = 1
        almacen.borrarSesion()
        assertEquals(0, almacen.aperturasSinLeer)
    }

    // ------------------------------------------------------------------ qué falla es definitiva

    @Test
    fun soloEsDefinitivoQueLoGuardadoNoCorrespondaALaLlave() {
        assertEquals(Descifrado.Perdido, Cifrado.clasificar(AEADBadTagException("no corresponde")))
        // El almacén de llaves ocupado o que no pudo cargar la llave ahora: se reintenta.
        assertEquals(Descifrado.NoSePudoAhora, Cifrado.clasificar(IllegalBlockSizeException("almacén ocupado")))
        assertEquals(Descifrado.NoSePudoAhora, Cifrado.clasificar(UnrecoverableKeyException("no se pudo cargar")))
        assertEquals(Descifrado.NoSePudoAhora, Cifrado.clasificar(InvalidKeyException("no disponible")))
    }

    @Test
    fun queNoHayaLlaveSoloEsSeguroDesdeAndroid12() {
        assertEquals(Descifrado.Perdido, Cifrado.sinLlave(android = 31))
        assertEquals(Descifrado.Perdido, Cifrado.sinLlave(android = 35))
        // En los anteriores, la misma respuesta sale cuando el almacén de llaves no contesta.
        assertEquals(Descifrado.NoSePudoAhora, Cifrado.sinLlave(android = 30))
        assertEquals(Descifrado.NoSePudoAhora, Cifrado.sinLlave(android = 26))
    }
}
