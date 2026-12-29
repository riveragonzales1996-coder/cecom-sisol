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
    fun laRepeticionDeLaRondaNoSeAplazaConCadaEnvioDeUbicacion() {
        // Hallazgo 247: la cuenta se repite con cada envío de ubicación. Si se contara desde «ahora»,
        // a los 10, 40 y 59 segundos daría T+70, T+100 y T+119: la alarma se correría cada vez.
        val t = en(10)
        assertEquals(t + m, Agenda.proximaRonda(rondas, t + 10_000))
        assertEquals(t + m, Agenda.proximaRonda(rondas, t + 40_000))
        assertEquals(t + m, Agenda.proximaRonda(rondas, t + 59_000))
        // Pasado el primer minuto, toca el segundo.
        assertEquals(t + 2 * m, Agenda.proximaRonda(rondas, t + 70_000))
        // En el último minuto despierta al cerrarse (T + 10 minutos), no después.
        assertEquals(t + 10 * m, Agenda.proximaRonda(rondas, t + 9 * m + 30_000))
    }

    @Test
    fun conEnviosCada30SegundosLaAlarmaSigueSonandoCadaMinuto() {
        // Lo que pasa en el celular: cada envío vuelve a programar la alarma y reemplaza la anterior.
        // Se cuenta cuántas veces llega a sonar en los 10 minutos de la ronda.
        val t = en(10)
        var programada = Agenda.proximaRonda(rondas, t)!!
        var sonadas = 0
        var ahora = t
        while (ahora < t + 10 * m) {
            ahora += 1_000
            if (ahora == programada && Agenda.rondaPendiente(rondas, ahora) != null) sonadas++
            // Suena la alarma o llega la respuesta de un envío (cada 30 s, a destiempo de la ronda).
            if (ahora == programada || (ahora - t) % 30_000 == 7_000L) programada = Agenda.proximaRonda(rondas, ahora)!!
        }
        assertEquals("Una vez por minuto, del minuto 1 al 9", 9, sonadas)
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
    fun laAsistenciaSuenaAlAbrirseYOtraVezALos15Minutos() {
        assertFalse(Agenda.asistenciaToca(asistencia, a(4, 59)))
        assertEquals(a(5), Agenda.proximaAsistencia(asistencia, a(3)))
        assertTrue(Agenda.asistenciaToca(asistencia, a(5)))
        val una = asistencia.copy(sonadas = 1, ultima = a(5))
        assertEquals(a(5, 15), Agenda.proximaAsistencia(una, a(5)))
        assertTrue(Agenda.asistenciaToca(una, a(5, 15)))
        // D280: como mucho, dos veces por turno. Mientras suena la segunda no se calla sola.
        val dos = asistencia.copy(sonadas = 2, ultima = a(5, 15))
        assertFalse(Agenda.asistenciaToca(dos, a(5, 30)))
        assertTrue(Agenda.asistenciaSuena(dos, a(5, 15)))
        // Ya no vuelve a sonar: despierta al empezar el turno, para quitar el aviso. Hasta entonces
        // todavía puede responder (D148).
        assertEquals(a(7), Agenda.proximaAsistencia(dos, a(5, 15)))
        assertTrue(Agenda.asistenciaPendiente(dos, a(5, 30)))
        // Si el administrador atrasa la hora después de que sonó dos veces, no vuelve a sonar, pero
        // despierta a la hora nueva para volver a mostrar el aviso.
        val atrasada = dos.copy(abre = a(6))
        assertEquals(a(6), Agenda.proximaAsistencia(atrasada, a(5, 20)))
        assertFalse(Agenda.asistenciaToca(atrasada, a(6)))
        assertTrue(Agenda.asistenciaPendiente(atrasada, a(6)))
    }

    @Test
    fun siLaPrimeraLlegaTardeLaSegundaEsperaSus15Minutos() {
        // Sin el permiso de alarmas exactas, la de las 05:00 llegó a las 05:13.
        val tarde = asistencia.copy(sonadas = 1, ultima = a(5, 13))
        assertEquals(a(5, 28), Agenda.proximaAsistencia(tarde, a(5, 13)))
        assertFalse(Agenda.asistenciaToca(tarde, a(5, 15)))
        assertTrue(Agenda.asistenciaToca(tarde, a(5, 28)))
        // Llegó tan tarde que la segunda pasaría de la alerta: no suena.
        assertEquals(a(7), Agenda.proximaAsistencia(asistencia.copy(sonadas = 1, ultima = a(6)), a(6)))
    }

    @Test
    fun laAsistenciaDeUnCelularQueEstuvoApagadoTambienSuena() {
        // Se encendió a las 05:40 y no había sonado: suena en la siguiente, hasta la alerta.
        assertEquals(a(5, 45), Agenda.proximaAsistencia(asistencia, a(5, 40)))
        assertTrue(Agenda.asistenciaToca(asistencia, a(5, 45)))
        assertEquals(a(6), Agenda.proximaAsistencia(asistencia.copy(sonadas = 1, ultima = a(5, 45)), a(5, 45)))
        // Sonó una vez, se apagó y volvió: suena la que le falta en la siguiente hora que toca.
        assertEquals(a(5, 45), Agenda.proximaAsistencia(asistencia.copy(sonadas = 1, ultima = a(5)), a(5, 40)))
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
