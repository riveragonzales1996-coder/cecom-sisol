package pe.cecom.agente.logica

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HorasTest {

    @Test
    fun horaDeLimaSinImportarLaZonaDelCelular() {
        // 12:00 UTC son las 07:00 en Lima (UTC-5, sin horario de verano).
        assertEquals("07:00", Horas.hora(Instant.parse("2026-12-08T12:00:00Z")))
        assertEquals("09/12 19:00", Horas.fechaYHora(Instant.parse("2026-12-10T00:00:00Z")))
        assertEquals("08/12 15:43", Horas.fechaYHora(Instant.parse("2026-12-08T20:43:29.518698Z")))
    }

    @Test
    fun diaEnPalabras() {
        assertEquals("martes 08/12", Horas.dia(LocalDate.parse("2026-12-08")))
        assertEquals("domingo 13/12", Horas.dia(LocalDate.parse("2026-12-13")))
        assertEquals("miércoles 01/01", Horas.dia(LocalDate.parse("2025-01-01")))
    }

    @Test
    fun horaCambiadaEnElCelular() {
        val servidor = Instant.parse("2026-12-08T20:00:00Z")
        assertEquals(10, Horas.desfaseMinutos(servidor, servidor.plusSeconds(600)))
        assertEquals(-3, Horas.desfaseMinutos(servidor, servidor.minusSeconds(200)))
        assertNull(Horas.textoDesfase(1))
        assertNull(Horas.textoDesfase(-1))
        assertEquals("La hora de tu celular está adelantada 10 minutos.", Horas.textoDesfase(10))
        assertEquals("La hora de tu celular está atrasada 3 minutos.", Horas.textoDesfase(-3))
    }

    @Test
    fun relojDelServidorConElRelojInterno() {
        val reloj = RelojServidor(Instant.parse("2026-12-08T20:00:00Z"), 1_000_000)
        assertEquals(Instant.parse("2026-12-08T20:01:30Z"), reloj.ahora(1_090_000))
    }

    @Test
    fun elEnvioEmpiezaPocoDespuesDeQueElServidorAbreElTurno() {
        // Turno de 07:00 a 19:00 en Lima (12:00 a 00:00 UTC).
        val inicio = Instant.parse("2026-12-10T12:00:00Z")
        val fin = Instant.parse("2026-12-11T00:00:00Z")
        // El servidor abre el turno a las 06:50:00; la app espera 15 segundos más.
        assertFalse(Horas.enTurno(Instant.parse("2026-12-10T11:50:00Z"), inicio, fin))
        assertFalse(Horas.enTurno(Instant.parse("2026-12-10T11:50:14Z"), inicio, fin))
        assertTrue(Horas.enTurno(Instant.parse("2026-12-10T11:50:15Z"), inicio, fin))
        assertTrue(Horas.enTurno(Instant.parse("2026-12-10T15:00:00Z"), inicio, fin))
        // Al fin del turno, y con datos viejos de un turno ya terminado, no se envía nada.
        assertFalse(Horas.enTurno(fin, inicio, fin))
        assertFalse(Horas.enTurno(Instant.parse("2026-12-11T03:00:00Z"), inicio, fin))
    }

    /** D265: hay sedes que se relevan a las 06:00 o a las 06:30 para el turno de las 07:00. */
    @Test
    fun quienMarcoSuLlegadaAntesDeLaHoraYaEstaDeServicio() {
        val inicio = Instant.parse("2026-12-10T12:00:00Z")
        val fin = Instant.parse("2026-12-11T00:00:00Z")
        val seis = Instant.parse("2026-12-10T11:00:00Z")
        // A las 06:00 no se sigue a quien todavía no llega (regla 8); a quien ya llegó, sí.
        assertFalse(Horas.deServicio(seis, inicio, fin, null))
        assertFalse(Horas.deServicio(seis, inicio, fin, "PENDIENTE"))
        assertTrue(Horas.deServicio(seis, inicio, fin, "REGISTRADA"))
        // Desde las 06:50, como siempre, aunque falte llegar. Al terminar el turno, nada.
        assertTrue(Horas.deServicio(Instant.parse("2026-12-10T11:50:15Z"), inicio, fin, "PENDIENTE"))
        assertTrue(Horas.deServicio(Instant.parse("2026-12-10T15:00:00Z"), inicio, fin, null))
        assertFalse(Horas.deServicio(fin, inicio, fin, "REGISTRADA"))
        // Más de una hora antes nunca, diga lo que diga el servidor.
        assertFalse(Horas.deServicio(Instant.parse("2026-12-10T10:30:00Z"), inicio, fin, "REGISTRADA"))
    }

    @Test
    fun elBotonSaleAntesDeLaHoraSoloSiElServidorLoAbre() {
        val inicio = Instant.parse("2026-12-10T12:00:00Z")
        val seis = Instant.parse("2026-12-10T11:00:00Z")
        assertTrue(Horas.llegadaTemprana(seis, inicio, "PENDIENTE"))
        // El servidor todavía no lo abre (falta más de una hora, o no conoce esta regla), o ya llegó.
        assertFalse(Horas.llegadaTemprana(seis, inicio, null))
        assertFalse(Horas.llegadaTemprana(seis, inicio, "REGISTRADA"))
        // Desde las 06:50 sale el botón de siempre, con el envío del turno funcionando.
        assertTrue(Horas.llegadaTemprana(Instant.parse("2026-12-10T11:50:14Z"), inicio, "PENDIENTE"))
        assertFalse(Horas.llegadaTemprana(Instant.parse("2026-12-10T11:50:15Z"), inicio, "PENDIENTE"))
        assertFalse(Horas.llegadaTemprana(Instant.parse("2026-12-10T15:00:00Z"), inicio, "PENDIENTE"))
    }

    @Test
    fun recordatorioNueveMinutosAntes() {
        val inicio = Instant.parse("2026-12-10T12:00:00Z")
        assertEquals(Duration.ofMinutes(21), Horas.faltaParaRecordar(Instant.parse("2026-12-10T11:30:00Z"), inicio))
        assertEquals(Duration.ZERO, Horas.faltaParaRecordar(Instant.parse("2026-12-10T11:51:00Z"), inicio))
        assertNull(Horas.faltaParaRecordar(Instant.parse("2026-12-10T11:52:00Z"), inicio))
        // A las 06:51 la app ya puede empezar: el recordatorio llega cuando abrirla sirve.
        assertTrue(Horas.enTurno(inicio.minus(Horas.RECORDATORIO_ANTES), inicio, Instant.parse("2026-12-11T00:00:00Z")))
    }

    // ------------------------------------------------------------------ hallazgo 252

    @Test
    fun elRecordatorioSigueAlTurnoQueDiceElServidor() {
        val inicio = Instant.parse("2026-12-10T12:00:00Z")
        val ahora = Instant.parse("2026-12-10T11:30:00Z")
        // Con un turno próximo se programa para 9 minutos antes: también en el refresco de cada
        // hora y después de reiniciar el celular, no solo con la app abierta.
        assertEquals(
            Horas.Recordatorio.Programar(Duration.ofMinutes(21).toMillis()),
            Horas.recordatorio(avisoAceptado = true, estadoTurno = "PROXIMO", inicio = inicio, ahora = ahora),
        )
        // Si le cambian el turno, se mueve al turno nuevo.
        assertEquals(
            Horas.Recordatorio.Programar(Duration.ofHours(12).plusMinutes(21).toMillis()),
            Horas.recordatorio(true, "PROXIMO", inicio.plus(Duration.ofHours(12)), ahora),
        )
    }

    @Test
    fun elRecordatorioSeQuitaSiYaNoHayTurnoProximoOSinElAviso() {
        val inicio = Instant.parse("2026-12-10T12:00:00Z")
        val ahora = Instant.parse("2026-12-10T11:30:00Z")
        // Antes: le quitaban el turno con la app cerrada y a las 06:51 sonaba «Tu turno empieza pronto».
        assertEquals(Horas.Recordatorio.Quitar, Horas.recordatorio(true, estadoTurno = null, inicio = null, ahora = ahora))
        assertEquals(Horas.Recordatorio.Quitar, Horas.recordatorio(true, "EN_CURSO", inicio.minus(Duration.ofHours(1)), ahora))
        // Sin el aviso aceptado la app no usa la ubicación: no se le recuerda que la abra para enviarla.
        assertEquals(Horas.Recordatorio.Quitar, Horas.recordatorio(false, "PROXIMO", inicio, ahora))
    }

    @Test
    fun elRecordatorioNoSeTocaSiSuMomentoYaPasoYElTurnoSigueProximo() {
        val inicio = Instant.parse("2026-12-10T12:00:00Z")
        // Faltan 5 minutos: el recordatorio de las 06:51 ya sonó (o está sonando); no se cancela.
        assertEquals(
            Horas.Recordatorio.Dejar,
            Horas.recordatorio(true, "PROXIMO", inicio, Instant.parse("2026-12-10T11:55:00Z")),
        )
    }

    @Test
    fun alQuitarLaAppDeLasRecientesElVigiaSeAdelantaSoloSiElTurnoSigue() {
        val ahora = 1_000_000L
        // Hallazgo 220: el envío estaba permitido y el turno que la app conoce no terminó.
        assertTrue(Horas.adelantarVigia(envioPermitido = true, finTurnoMs = ahora + 60_000, ahoraCelularMs = ahora))
        // Sin turno conocido, con el turno terminado o con el envío detenido no se avisa nada.
        assertFalse(Horas.adelantarVigia(envioPermitido = true, finTurnoMs = 0, ahoraCelularMs = ahora))
        assertFalse(Horas.adelantarVigia(envioPermitido = true, finTurnoMs = ahora - 1, ahoraCelularMs = ahora))
        assertFalse(Horas.adelantarVigia(envioPermitido = false, finTurnoMs = ahora + 60_000, ahoraCelularMs = ahora))
    }
}
