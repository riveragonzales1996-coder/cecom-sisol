package pe.cecom.agente.logica

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Hallazgos 231 y 254: leer el secreto del celular puede fallar un instante sin que se haya perdido
 * nada. Antes, una sola falla borraba el registro y todo lo guardado, o cerraba el envío del turno.
 */
class LecturaDelSecretoTest {

    /** Un lector que falla las primeras [fallas] veces y después responde. */
    private class Lector(private val fallas: Int) {
        var lecturas = 0
        var pausas = 0

        fun leer(): String? = Registro.leerConReintentos(
            intentos = Registro.INTENTOS_DE_LECTURA,
            pausa = { pausas++ },
            noSePudo = { it == null },
            leer = {
                lecturas++
                if (lecturas <= fallas) null else "secreto"
            },
        )
    }

    @Test
    fun siLeeALaPrimeraNoReintentaNiEspera() {
        val lector = Lector(fallas = 0)
        assertEquals("secreto", lector.leer())
        assertEquals(1, lector.lecturas)
        assertEquals(0, lector.pausas)
    }

    @Test
    fun siFallaDosVecesYALaTerceraRespondeSeObtieneElSecreto() {
        val lector = Lector(fallas = 2)
        assertEquals("secreto", lector.leer())
        assertEquals(3, lector.lecturas)
        assertEquals("Entre un intento y otro hay una pausa", 2, lector.pausas)
    }

    @Test
    fun siSigueFallandoSeRindeALosTresIntentos() {
        val lector = Lector(fallas = 99)
        assertNull(lector.leer())
        assertEquals(3, lector.lecturas)
        assertEquals(2, lector.pausas)
    }

    @Test
    fun unaFallaDefinitivaNoSeReintenta() {
        var lecturas = 0
        val leido = Registro.leerConReintentos(
            intentos = 3,
            pausa = { },
            noSePudo = { it == "ahora no" },
            leer = {
                lecturas++
                "perdido"
            },
        )
        assertEquals("perdido", leido)
        assertEquals(1, lecturas)
    }

    @Test
    fun desdeUnBotonOUnRefrescoNuncaSeBorraElRegistro() {
        for (aperturas in 0..10) {
            for (perdido in listOf(true, false)) {
                assertEquals(Registro.SinLeer.AVISAR, Registro.alNoLeer(perdido, alAbrir = false, aperturasSinLeer = aperturas))
            }
        }
    }

    @Test
    fun alAbrirUnaFallaPasajeraNoBorraNadaHastaLaTerceraAperturaSeguida() {
        assertEquals(Registro.SinLeer.AVISAR, Registro.alNoLeer(perdido = false, alAbrir = true, aperturasSinLeer = 1))
        assertEquals(Registro.SinLeer.AVISAR, Registro.alNoLeer(perdido = false, alAbrir = true, aperturasSinLeer = 2))
        // Una llave rota de verdad no deja al agente sin salida: a la tercera se pide activar de nuevo.
        assertEquals(Registro.SinLeer.PEDIR_ACTIVAR, Registro.alNoLeer(perdido = false, alAbrir = true, aperturasSinLeer = 3))
    }

    @Test
    fun alAbrirUnaFallaDefinitivaPideActivarDeNuevoComoAntes() {
        assertEquals(Registro.SinLeer.PEDIR_ACTIVAR, Registro.alNoLeer(perdido = true, alAbrir = true, aperturasSinLeer = 1))
    }

    @Test
    fun elEnvioDelTurnoEsperaYReintentaEnVezDeCerrarse() {
        // Antes la vuelta devolvía null (terminar) a la primera falla y el centro de control dejaba
        // de recibir al agente.
        assertEquals(60_000L, Registro.esperaSinLeer(sinLeerMs = 0, esperaMs = 60_000L))
        assertEquals(60_000L, Registro.esperaSinLeer(sinLeerMs = 5 * 60_000L, esperaMs = 60_000L))
        assertEquals(60_000L, Registro.esperaSinLeer(sinLeerMs = Registro.TOPE_SIN_LEER_MS, esperaMs = 60_000L))
        // Con tope: no se queda dando vueltas sin fin con el celular despierto.
        assertNull(Registro.esperaSinLeer(sinLeerMs = Registro.TOPE_SIN_LEER_MS + 1, esperaMs = 60_000L))
    }
}
