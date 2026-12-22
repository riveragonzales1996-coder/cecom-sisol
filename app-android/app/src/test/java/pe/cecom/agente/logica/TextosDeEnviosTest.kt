package pe.cecom.agente.logica

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Lo que la app le dice al agente sobre lo que guardó para enviar (auditoría de la app, paquete A2).
 * La regla: nunca «enviado» o «recibido» sin la confirmación del servidor, y nunca perder algo sin
 * decirlo.
 */
class TextosDeEnviosTest {

    // ------------------------------------------------------------------ hallazgo 259

    @Test
    fun elAvisoDelReporteGuardadoDiceSiQuedoAceptadoONo() {
        assertEquals("Tu reporte guardado quedó registrado", Textos.tituloReporteGuardado(aceptado = true))
        val noAceptado = Textos.tituloReporteGuardado(aceptado = false)
        assertEquals("Tu reporte guardado llegó, pero NO quedó aceptado", noAceptado)
        assertFalse("Antes decía «se envió» aunque el servidor no lo aceptara", noAceptado.contains("se envió"))
    }

    @Test
    fun conVariosReportesGuardadosElAvisoDiceSiAlgunoNoQuedoAceptado() {
        // Segunda revisión de la auditoría: los que llegan en un mismo envío van en un solo aviso.
        // Con uno solo, el título de siempre.
        assertEquals(Textos.tituloReporteGuardado(aceptado = true), Textos.tituloReportesGuardados(listOf(true)))
        assertEquals(Textos.tituloReporteGuardado(aceptado = false), Textos.tituloReportesGuardados(listOf(false)))
        // Con varios: basta uno sin aceptar para que el título lo diga.
        assertEquals("Tus reportes guardados quedaron registrados", Textos.tituloReportesGuardados(listOf(true, true)))
        val noTodos = "Tus reportes guardados llegaron, pero no todos quedaron aceptados"
        assertEquals("El caso normal: el antiguo llegó tarde y el último, a tiempo", noTodos, Textos.tituloReportesGuardados(listOf(false, true)))
        assertEquals(noTodos, Textos.tituloReportesGuardados(listOf(true, false, true)))
        assertEquals("Tus reportes guardados llegaron, pero NO quedaron aceptados", Textos.tituloReportesGuardados(listOf(false, false)))
        for (titulo in listOf(listOf(false, true), listOf(false, false)).map(Textos::tituloReportesGuardados)) {
            assertFalse(titulo.contains("quedaron registrados"))
            assertFalse("Si lo decide el operador, todavía puede aceptarse", titulo.contains("NO se acept"))
        }
        // Debajo, lo que respondió el servidor de cada uno, tal cual y en orden.
        assertEquals("Reporte de las 02:00 registrado.", Textos.mensajeReportesGuardados(listOf("Reporte de las 02:00 registrado.")))
        assertEquals(
            "El de las 02:00 llegó tarde.\nReporte de las 04:00 registrado.",
            Textos.mensajeReportesGuardados(listOf("El de las 02:00 llegó tarde.", "Reporte de las 04:00 registrado.")),
        )
    }

    // ------------------------------------------------------------------ hallazgo 235

    @Test
    fun elReporteQueElServidorNoPudoRecibirNoSeTitulaSinSenal() {
        assertEquals("Reporte guardado", Textos.tituloReporte(Textos.GUARDADO))
        assertEquals(Textos.Tono.ATENCION, Textos.tonoReporte(Textos.GUARDADO))
        assertFalse("Quedó guardado: no se ofrece enviarlo otra vez a mano", Textos.reintentarReporte(Textos.GUARDADO))
        assertEquals("Reporte guardado sin señal", Textos.tituloReporte("SIN_CONEXION"))
    }

    // ------------------------------------------------------------------ hallazgo 261

    @Test
    fun soloLosCodigosDelServidorConfirmanLaEmergencia() {
        assertTrue(EmergenciaReglas.confirmada("RECIBIDA"))
        assertTrue(EmergenciaReglas.confirmada("YA_LA_TIENEN"))
        for (codigo in listOf(null, "", "OK", "recibida", "UBICACION_RECIBIDA", "DEMASIADAS_EMERGENCIAS")) {
            assertFalse("«$codigo» no confirma nada", EmergenciaReglas.confirmada(codigo))
        }
    }

    // ------------------------------------------------------------------ hallazgo 255

    @Test
    fun alPerderElRegistroConUnaEmergenciaEsperandoSeDiceQueNoSalio() {
        val normal = Textos.registroPerdido(motivo = null, emergenciaSinSalir = false)
        assertEquals("Este celular ya no está registrado. Pide un código nuevo al administrador.", normal)

        val conEmergencia = Textos.registroPerdido(motivo = null, emergenciaSinSalir = true)
        assertTrue(conEmergencia.startsWith(normal))
        assertTrue(conEmergencia.contains("Tu emergencia NO salió"))
        assertTrue(conEmergencia.contains("llama a la central"))

        // Con el motivo que explicó el servidor, igual.
        val bloqueado = Textos.registroPerdido(motivo = "Este celular fue bloqueado.", emergenciaSinSalir = true)
        assertTrue(bloqueado.startsWith("Este celular fue bloqueado."))
        assertTrue(bloqueado.contains("Tu emergencia NO salió"))
    }

    @Test
    fun siElTextoYaDiceQueNoSalioNoSeRepite() {
        val texto = Textos.registroPerdido(motivo = Textos.EMERGENCIA_SIN_REGISTRO, emergenciaSinSalir = true)
        assertEquals(Textos.EMERGENCIA_SIN_REGISTRO, texto)
        assertEquals(
            "Este celular ya no está registrado y tu emergencia NO salió. Llama a la central o pide ayuda.",
            Textos.EMERGENCIA_SIN_REGISTRO,
        )
    }

    // ------------------------------------------------------------------ hallazgos 231, 254 y 260

    @Test
    fun siNoSePuedeLeerElRegistroNoSeDiceQueSePerdio() {
        assertEquals("No se pudo leer el registro de este celular. Cierra la app y ábrela otra vez.", Textos.REGISTRO_SIN_LEER_AL_ABRIR)
        assertTrue(Textos.REGISTRO_SIN_LEER.startsWith("No se pudo leer el registro de este celular. Vuelve a intentar"))
        assertTrue(Textos.EMERGENCIA_SIN_LEER.startsWith("Tu emergencia NO salió"))
        assertTrue(Textos.EMERGENCIA_SIN_LEER.contains("Llama a la central"))
    }

    @Test
    fun loQueYaNoSeEnviaraSeDiceConSuHora() {
        assertEquals("Tu reporte guardado de las 02:03 no se pudo enviar. Avisa al operador.", Textos.reporteDescartado("02:03"))
        assertEquals(
            "Tu ocurrencia del 08/12 15:43 no se pudo enviar y ya no se enviará. Avisa al centro de control.",
            Textos.ocurrenciaDescartada("08/12 15:43"),
        )
    }
}
