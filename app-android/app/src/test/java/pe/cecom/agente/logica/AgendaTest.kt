package pe.cecom.agente.logica

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Cuándo suenan las alarmas de las rondas y de la asistencia (F2.3). */
class AgendaTest {

    private val m = Agenda.MINUTO_MS
    private val h = 60 * m

    // Turno de 07:00 a 19:00, contado desde las 07:00 (en minutos): rondas a las 10:00, 13:00 y 16:00.
    private fun en(horas: Int, minutos: Int = 0) = (horas - 7) * h + minutos * m

    private val rondas = Agenda.Rondas(
        rondas = listOf(en(13), en(10), en(16)),
        toleranciaMs = 10 * m,
        hechas = emptySet(),
        hastaMs = en(19),
    )

    @Test
    fun antesDeLaRondaDespiertaAlAbrirse() {
        assertNull(Agenda.rondaPendiente(rondas, en(9, 30)))
        assertEquals(en(10), Agenda.proximaRonda(rondas, en(9, 30)))
    }

    @Test
    fun conLaRondaAbiertaSuenaCadaMinutoHastaQueCierra() {
        assertEquals(en(10), Agenda.rondaPendiente(rondas, en(10)))
        assertEquals(en(10, 1), Agenda.proximaRonda(rondas, en(10)))
        assertEquals(en(10, 5), Agenda.proximaRonda(rondas, en(10, 4)))
        // El último minuto: despierta al cerrarse, para quitar el aviso.
        assertEquals(en(10, 10), Agenda.proximaRonda(rondas, en(10, 9) + 30_000))
        // Cerrada: ya no suena; espera la siguiente.
        assertNull(Agenda.rondaPendiente(rondas, en(10, 10)))
        assertEquals(en(13), Agenda.proximaRonda(rondas, en(10, 10)))
    }

    @Test
    fun conElReporteHechoDejaDeSonar() {
        val hecha = rondas.copy(hechas = setOf(en(10)))
        assertNull(Agenda.rondaPendiente(hecha, en(10, 2)))
        assertEquals(en(13), Agenda.proximaRonda(hecha, en(10, 2)))
    }

    @Test
    fun terminadoElTurnoNoSuenaNada() {
        val corto = rondas.copy(hastaMs = en(12))
        assertNull(Agenda.proximaRonda(corto, en(10, 30)))
        assertNull(Agenda.rondaPendiente(corto.copy(hastaMs = en(10, 5)), en(10, 6)))
        assertNull(Agenda.proximaRonda(rondas, en(16, 20)))
    }

    // Asistencia del turno de las 07:00: se abre a las 05:00 y la alerta salta a las 06:10.
    private fun a(horas: Int, minutos: Int = 0) = horas * h + minutos * m

    private val asistencia = Agenda.Asistencia(inicio = a(7), abre = a(5), alerta = a(6, 10), respondida = false)

    @Test
    fun laAsistenciaSuenaAlAbrirseYCada15MinutosHastaLaAlerta() {
        assertFalse(Agenda.asistenciaSuena(asistencia, a(4, 59)))
        assertEquals(a(5), Agenda.proximaAsistencia(asistencia, a(3)))
        assertTrue(Agenda.asistenciaSuena(asistencia, a(5)))
        assertEquals(a(5, 15), Agenda.proximaAsistencia(asistencia, a(5)))
        assertEquals(a(5, 30), Agenda.proximaAsistencia(asistencia, a(5, 15)))
        assertEquals(a(6), Agenda.proximaAsistencia(asistencia, a(5, 50)))
        // Después de la última vez (06:00) ya no suena: despierta al empezar el turno, para quitar
        // el aviso. Hasta entonces todavía puede responder (D148).
        assertEquals(a(7), Agenda.proximaAsistencia(asistencia, a(6)))
        assertFalse(Agenda.asistenciaSuena(asistencia, a(6, 10)))
        assertTrue(Agenda.asistenciaPendiente(asistencia, a(6, 30)))
        assertFalse(Agenda.asistenciaPendiente(asistencia, a(7)))
        assertNull(Agenda.proximaAsistencia(asistencia, a(7)))
    }

    @Test
    fun laAsistenciaRespondidaNoSuena() {
        val lista = asistencia.copy(respondida = true)
        assertFalse(Agenda.asistenciaSuena(lista, a(5, 10)))
        assertFalse(Agenda.asistenciaPendiente(lista, a(5, 10)))
        assertNull(Agenda.proximaAsistencia(lista, a(3)))
    }
}
