package pe.cecom.agente.celular

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import pe.cecom.agente.datos.Almacen
import pe.cecom.agente.datos.CifradoDelSecreto
import pe.cecom.agente.datos.Descifrado

/**
 * Hallazgo 288: el vigía miraba si el turno sigue con la hora del celular. Con esa hora muy
 * adelantada, el aviso «Tu turno sigue» no salía cuando Android cerraba la app; con la hora
 * atrasada, salía después del turno.
 */
class VigiaTest {

    /** Un cifrado sin el almacén de llaves del celular. */
    private object CifradoDeMentira : CifradoDelSecreto {
        override fun cifrar(texto: String): String = "cifrado:$texto"
        override fun descifrar(guardado: String): Descifrado = Descifrado.Texto(guardado.removePrefix("cifrado:"))
        override fun borrarLlave() = Unit
    }

    private val celular = CelularDePrueba()
    private val almacen = Almacen(celular, CifradoDeMentira)
    private val horaDelCelular = System.currentTimeMillis()
    private val hora = 60L * 60 * 1000

    @Before
    fun registrar() = assertTrue(almacen.guardarSesion("secreto-288", "Ana", "Quispe"))

    @After
    fun limpiar() {
        almacen.borrarSesion()
    }

    /** La hora que dio el servidor (en las pruebas el reloj interno marca 0 y el arranque es el 0). */
    private fun servidorDice(horaMs: Long, arranque: Int = 0) = almacen.guardarRelojServidor(horaMs, 0L, arranque)

    @Test
    fun conLaHoraDelCelularAdelantadaElTurnoSigueVigente() {
        // Son las 10:00 y el turno es hasta las 19:00, pero el celular marca las 20:30.
        val sonLasDiez = horaDelCelular - 10 * hora - hora / 2
        servidorDice(sonLasDiez)
        almacen.finTurnoMs = sonLasDiez + 9 * hora
        assertTrue("Tiene que salir «Tu turno sigue»", Vigia.turnoVigente(celular))
    }

    @Test
    fun conLaHoraDelCelularAtrasadaNoSeAvisaDespuesDelTurno() {
        // Son las 20:05 y el turno terminó a las 19:00, pero el celular marca las 17:05.
        val sonLasOchoYCinco = horaDelCelular + 3 * hora
        servidorDice(sonLasOchoYCinco)
        almacen.finTurnoMs = sonLasOchoYCinco - hora - 5 * 60_000
        assertFalse("El turno ya terminó", Vigia.turnoVigente(celular))
    }

    @Test
    fun siElCelularSeReinicioQuedaLaHoraDelCelularComoAntes() {
        servidorDice(horaDelCelular - 10 * hora, arranque = 9) // de otro encendido: ya no se puede contar
        almacen.finTurnoMs = horaDelCelular + hora
        assertTrue(Vigia.turnoVigente(celular))
        almacen.finTurnoMs = horaDelCelular - hora
        assertFalse(Vigia.turnoVigente(celular))
    }

    @Test
    fun sinRegistroOSinTurnoConocidoNoHayNadaQueAvisar() {
        servidorDice(horaDelCelular)
        assertFalse(Vigia.turnoVigente(celular))
        almacen.finTurnoMs = horaDelCelular + hora
        assertTrue(Vigia.turnoVigente(celular))
        almacen.borrarSesion()
        assertFalse(Vigia.turnoVigente(celular))
    }

    // El servicio no se puede ejecutar en la PC: se mira qué hora usa.
    @Test
    fun alQuitarLaAppDeLasRecientesTambienSeUsaLaHoraDelServidor() {
        val servicio = CodigoDeLaApp.archivo("celular/ServicioTurno.kt")
        val alQuitarla = CodigoDeLaApp.enUnaLinea(CodigoDeLaApp.funcion(servicio, "override fun onTaskRemoved("))
        assertTrue(
            alQuitarla.contains(
                "val ahoraServidor = almacen.horaServidorMs(SystemClock.elapsedRealtime(), Celular.arranque(this)) ?: System.currentTimeMillis()",
            ),
        )
        assertTrue(alQuitarla.contains("Horas.adelantarVigia(permitido && !terminado, almacen.finTurnoMs, ahoraServidor)"))
    }
}
