package pe.cecom.agente.logica

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Lo que las tarjetas del inicio y las pantallas de resultado le dicen al agente (auditoría de la
 * app, paquete A4). La regla: la app dice la verdad y QUÉ tiene que hacer; no ofrece un botón que no
 * hace nada ni promete lo que no sabe.
 */
class TarjetasDelInicioTest {

    // ------------------------------------------------------------------ hallazgo 238: «Tu turno»

    private fun paso(
        aviso: String? = RespuestaAviso.ACEPTO,
        llegada: String? = null,
        estado: String = "PROXIMO",
        relevo: String? = "PENDIENTE",
        retenSinSede: Boolean = false,
    ) = Textos.pasoLlegada(aviso, llegada, estado, relevo, retenSinSede)

    @Test
    fun faltandoMasDeUnaHoraLaTarjetaDiceCuandoApareceraElBoton() {
        // El caso de la ficha: llega a las 05:40 a un turno de las 07:00 y no ve ningún botón.
        assertEquals(
            "El botón «Reportar mi llegada» aparecerá aquí cuando se acerque tu turno (normalmente desde una hora antes).",
            paso(),
        )
        // Sin calcular horas en la app: a quien viene de otro turno el servidor le abre más tarde.
        assertFalse(Regex("\\d\\d:\\d\\d").containsMatchIn(paso()!!))
        // También si el servidor todavía no creó el relevo de ese turno.
        assertTrue(paso(relevo = null)!!.startsWith("El botón «Reportar mi llegada» aparecerá aquí"))
    }

    @Test
    fun sinElAvisoAceptadoLaTarjetaDicePorQueNoHayBoton() {
        val motivo = "Para marcar tu llegada desde el celular tienes que aceptar el aviso de uso de la ubicación (más abajo)."
        assertEquals(motivo, paso(aviso = RespuestaAviso.PENDIENTE))
        assertEquals(motivo, paso(aviso = RespuestaAviso.NO_ACEPTO))
        // Aunque el servidor ya haya abierto la llegada: sin el aviso el botón no sale.
        assertEquals(motivo, paso(aviso = RespuestaAviso.PENDIENTE, llegada = "PENDIENTE", estado = "EN_CURSO"))
        assertEquals(motivo, paso(aviso = RespuestaAviso.NO_ACEPTO, relevo = null, retenSinSede = true))
    }

    @Test
    fun sinUnAvisoVigenteNoSePideAceptarNiSePrometeElBoton() {
        // El servidor no tiene un aviso vigente: no hay nada que aceptar (lo dice la tarjeta del aviso).
        assertNull(paso(aviso = null))
        assertNull(paso(aviso = null, llegada = "PENDIENTE", estado = "EN_CURSO"))
        assertEquals(
            listOf("Tu llegada todavía no está registrada."),
            Textos.notasDeLlegada(null, null, "PROXIMO", "PENDIENTE", retenSinSede = false),
        )
    }

    @Test
    fun conLaLlegadaAbiertaLaTarjetaDiceQueToqueElBoton() {
        val toca = "Ya puedes marcar tu llegada: toca «Reportar mi llegada»."
        assertEquals(toca, paso(llegada = "PENDIENTE"))
        assertEquals(toca, paso(llegada = "PENDIENTE", estado = "EN_CURSO"))
        // Un retén al que ya enviaron a una sede.
        assertEquals(toca, paso(llegada = "PENDIENTE", estado = "EN_CURSO", relevo = null))
    }

    @Test
    fun laLlegadaRegistradaVaPorEncimaDeTodo() {
        assertEquals("Tu llegada está registrada.", paso(llegada = "REGISTRADA"))
        // También sin el aviso aceptado (por ejemplo, la validó el operador).
        assertEquals("Tu llegada está registrada.", paso(aviso = RespuestaAviso.NO_ACEPTO, llegada = "REGISTRADA", estado = "EN_CURSO"))
    }

    @Test
    fun elRetenEnEsperaLeeQueEstaEnEspera() {
        assertEquals(
            "Estás de retén en espera. Cuando el centro de control te envíe a una sede, aquí aparecerá el " +
                "botón «Reportar mi llegada».",
            paso(estado = "EN_CURSO", relevo = null, retenSinSede = true),
        )
        // Antes de su turno no se le promete el botón «cuando se acerque tu turno»: depende de que lo envíen.
        val proximo = paso(estado = "PROXIMO", relevo = null, retenSinSede = true)!!
        assertTrue(proximo.startsWith("En este turno serás retén."))
        assertFalse("cuando se acerque tu turno" in proximo)
    }

    @Test
    fun siElPuestoYaLoCubreOtroNoSePrometeElBoton() {
        assertNull(paso(relevo = "CUBIERTO_RETEN"))
        assertNull(paso(estado = "EN_CURSO", relevo = "CUBIERTO_DOBLE_TURNO"))
        // Con el turno en curso y sin llegada abierta no hay nada que añadir.
        assertNull(paso(estado = "EN_CURSO", relevo = null))
    }

    @Test
    fun laTarjetaNoDiceNoRegistradaAQuienYaLaTieneRegistrada() {
        // El titular al que cambiaron de sede: su puesto sigue pendiente, pero él ya llegó al otro.
        assertEquals(
            listOf("Tu llegada está registrada."),
            Textos.notasDeLlegada(RespuestaAviso.ACEPTO, "REGISTRADA", "EN_CURSO", "PENDIENTE", retenSinSede = false),
        )
        // Lo normal: una sola frase, sin repetirla, y sin perder la excepción del operador.
        assertEquals(
            listOf("Tu llegada está registrada."),
            Textos.notasDeLlegada(RespuestaAviso.ACEPTO, "REGISTRADA", "EN_CURSO", "VALIDADO", retenSinSede = false),
        )
        assertEquals(
            listOf("Tu llegada está registrada (con una excepción del operador)."),
            Textos.notasDeLlegada(RespuestaAviso.ACEPTO, "REGISTRADA", "EN_CURSO", "VALIDADO_CON_EXCEPCION", retenSinSede = false),
        )
        // Un retén que ya llegó a la sede a la que lo enviaron (no tiene relevo propio).
        assertEquals(
            listOf("Tu llegada está registrada."),
            Textos.notasDeLlegada(RespuestaAviso.ACEPTO, "REGISTRADA", "EN_CURSO", null, retenSinSede = false),
        )
    }

    @Test
    fun laTarjetaDiceElEstadoDelPuestoYDebajoQueHacer() {
        assertEquals(
            listOf(
                "Tu llegada todavía no está registrada.",
                "El botón «Reportar mi llegada» aparecerá aquí cuando se acerque tu turno (normalmente desde una hora antes).",
            ),
            Textos.notasDeLlegada(RespuestaAviso.ACEPTO, null, "PROXIMO", "PENDIENTE", retenSinSede = false),
        )
        assertEquals(
            listOf("Tu llegada todavía no está registrada.", "Ya puedes marcar tu llegada: toca «Reportar mi llegada»."),
            Textos.notasDeLlegada(RespuestaAviso.ACEPTO, "PENDIENTE", "EN_CURSO", "PENDIENTE", retenSinSede = false),
        )
        // El puesto cubierto por otro: solo eso, sin prometer el botón.
        assertEquals(
            listOf("El puesto lo cubre un retén."),
            Textos.notasDeLlegada(RespuestaAviso.ACEPTO, null, "EN_CURSO", "CUBIERTO_RETEN", retenSinSede = false),
        )
    }

    // ------------------------------------------------------------------ hallazgo 239: «Reporte enviado»

    @Test
    fun elReporteGuardadoSinSenalNoSeMuestraComoEnviado() {
        // Sin señal: el celular marca la ronda (para callar la alarma) y el reporte sigue guardado.
        assertEquals(
            Textos.Ronda.GUARDADO,
            Textos.ronda(hechaSegunServidor = false, marcadaEnElCelular = true, guardadoSinEnviar = true),
        )
        // Cuando el servidor dice que lo tiene, es «enviado», aunque el guardado no se haya quitado aún.
        assertEquals(Textos.Ronda.ENVIADO, Textos.ronda(hechaSegunServidor = true, marcadaEnElCelular = true, guardadoSinEnviar = true))
        assertEquals(Textos.Ronda.ENVIADO, Textos.ronda(hechaSegunServidor = true, marcadaEnElCelular = false, guardadoSinEnviar = false))
        // El servidor lo aceptó recién: marcado en el celular y ya sin nada guardado.
        assertEquals(Textos.Ronda.ENVIADO, Textos.ronda(hechaSegunServidor = false, marcadaEnElCelular = true, guardadoSinEnviar = false))
    }

    @Test
    fun mientrasSeEnviaElReporteLaTarjetaSigueComoAntes() {
        // El reporte se guarda antes de pedirle nada al servidor (D244): con el envío en curso
        // todavía «falta», con su botón y su texto de avance.
        assertEquals(Textos.Ronda.FALTA, Textos.ronda(hechaSegunServidor = false, marcadaEnElCelular = false, guardadoSinEnviar = true))
        assertEquals(Textos.Ronda.FALTA, Textos.ronda(hechaSegunServidor = false, marcadaEnElCelular = false, guardadoSinEnviar = false))
    }

    @Test
    fun laEtiquetaDelReporteGuardadoNoDiceEnviadoNiSinSenal() {
        assertFalse("enviado" in Textos.REPORTE_GUARDADO.lowercase())
        assertTrue("todavía no llega al centro de control" in Textos.REPORTE_GUARDADO)
        // También se guarda cuando el servidor no pudo recibirlo (hallazgo 235): señal sí había.
        assertFalse("sin señal" in Textos.REPORTE_GUARDADO)
        assertEquals(
            "Se enviará solo cuando vuelva la conexión con el servidor. Si llega después de las 02:10, " +
                "lo revisa el centro de control.",
            Textos.notaReporteGuardado("02:10"),
        )
    }

    // ------------------------------------------------------------------ hallazgo 240: la ronda ya cerró

    @Test
    fun tocarEnviarConLaRondaCerradaAvisaEnVezDeNoHacerNada() {
        // Antes: sin ronda abierta el botón no hacía nada.
        assertEquals(Botones.AlEnviarReporte.AVISAR_QUE_CERRO, Botones.alEnviarReporte(ocupado = false, hayRondaAbierta = false))
        assertEquals(Botones.AlEnviarReporte.ENVIAR, Botones.alEnviarReporte(ocupado = false, hayRondaAbierta = true))
        // Con un envío en curso el segundo toque no hace nada (ni avisa que cerró a mitad del envío).
        assertEquals(Botones.AlEnviarReporte.NADA, Botones.alEnviarReporte(ocupado = true, hayRondaAbierta = true))
        assertEquals(Botones.AlEnviarReporte.NADA, Botones.alEnviarReporte(ocupado = true, hayRondaAbierta = false))
        // El mensaje dice qué pasó y qué hacer.
        assertTrue(Textos.RONDA_CERRADA.startsWith("La ronda ya cerró"))
        assertTrue("avisa al centro de control" in Textos.RONDA_CERRADA)
    }

    // ------------------------------------------------------------------ hallazgo 241: «Intentar de nuevo» en la llegada

    @Test
    fun intentarDeNuevoSoloDondeSirveEnLaLlegada() {
        val sirve = setOf("FUERA", "GPS_DEBIL", "SIN_LECTURA", "LECTURA_TARDIA", "SIN_CONEXION", Textos.ERROR_SERVIDOR)
        val todos = listOf(
            "DENTRO", "YA_VALIDADO", "FUERA", "GPS_DEBIL", "SIN_LECTURA", "LECTURA_TARDIA", "UBICACION_SIMULADA",
            "FUERA_DE_VENTANA", "LO_DECIDE_EL_OPERADOR", "SIN_PUESTO", "SIN_CONEXION", Textos.ERROR_SERVIDOR,
            "ERROR", "RESPUESTA_INVALIDA", "UN_CODIGO_QUE_LA_APP_NO_CONOCE",
        )
        for (codigo in todos) {
            assertEquals(codigo, codigo in sirve, Textos.reintentarLlegada(codigo))
        }
        // Los dos que antes ofrecían el botón sin que sirviera: siguen en «Atención», pero sin él.
        assertEquals(Textos.Tono.ATENCION, Textos.tonoLlegada("LO_DECIDE_EL_OPERADOR"))
        assertEquals(Textos.Tono.ATENCION, Textos.tonoLlegada("FUERA_DE_VENTANA"))
        assertFalse(Textos.reintentarLlegada("LO_DECIDE_EL_OPERADOR"))
        assertFalse(Textos.reintentarLlegada("FUERA_DE_VENTANA"))
    }

    @Test
    fun siElServidorFallaAlMarcarLaLlegadaSePuedeReintentar() {
        // Antes: código «ERROR», pantalla «Información» y ningún botón para reintentar.
        for (estado in listOf(429, 500, 502, 503)) {
            val codigo = Textos.codigoLlegadaRechazada(estado, "")
            assertEquals(Textos.ERROR_SERVIDOR, codigo)
            assertTrue(Textos.reintentarLlegada(codigo))
        }
        // Aunque el servidor mande un código propio con ese error.
        assertEquals(Textos.ERROR_SERVIDOR, Textos.codigoLlegadaRechazada(503, "EN_MANTENIMIENTO"))
        assertEquals("El servidor no pudo responder", Textos.tituloLlegada(Textos.ERROR_SERVIDOR))
        assertEquals(Textos.Tono.ATENCION, Textos.tonoLlegada(Textos.ERROR_SERVIDOR))
        // Lo demás sí es una decisión del servidor: va con su código y sin botón.
        assertEquals("FUERA_DE_VENTANA", Textos.codigoLlegadaRechazada(409, "FUERA_DE_VENTANA"))
        assertEquals("ERROR", Textos.codigoLlegadaRechazada(400, ""))
        assertFalse(Textos.reintentarLlegada(Textos.codigoLlegadaRechazada(400, "")))
    }

    @Test
    fun elMensajeDelServidorVaTalCualYSiNoHayDiceQueHacer() {
        assertEquals("Espera un minuto.", Textos.mensajeLlegadaRechazada(429, "Espera un minuto."))
        assertEquals(
            "El servidor no pudo responder en este momento (código 503). Espera un momento y toca «Intentar de nuevo».",
            Textos.mensajeLlegadaRechazada(503, ""),
        )
        assertEquals("El servidor respondió con un error (código 400).", Textos.mensajeLlegadaRechazada(400, " "))
    }

    @Test
    fun laAyudaDeLaLlegadaYaNoDiceQueAtencionSiempreTraeElBoton() {
        val pasos = Ayuda.de(Ayuda.LLEGADA)!!.pasos
        assertFalse(pasos.any { "Si dice «Atención»" in it })
        assertTrue(pasos.any { "Si aparece «Intentar de nuevo»" in it })
    }

    // ------------------------------------------------------------------ hallazgo 243: mi emergencia

    @Test
    fun laTarjetaDeMiEmergenciaNoPrometeLoQueNadieHizo() {
        // «Recibida» es que el servidor la guardó: nadie la está atendiendo todavía.
        assertEquals("Recibida por el centro de control", Textos.EMERGENCIA_RECIBIDA)
        assertFalse("atendiendo" in Textos.EMERGENCIA_RECIBIDA)
        assertFalse("Te van a llamar" in Textos.EMERGENCIA_SIN_ATENDER)
        // Dice lo que se sabe y qué hacer.
        assertEquals(
            "Todavía no figura como atendida. Si no te llaman pronto, llama tú a la central.",
            Textos.EMERGENCIA_SIN_ATENDER,
        )
    }

    // ------------------------------------------------------------------ hallazgo 246: «sonará una alarma»

    @Test
    fun elInicioNoPrometeLaAlarmaSiElCelularPuedeNoDejarlaSonar() {
        assertEquals("A esa hora sonará una alarma.", Textos.notaAlarma(puedeFallar = false))
        val advertencia = Textos.notaAlarma(puedeFallar = true)
        assertFalse("sonará una alarma" in advertencia)
        assertTrue(advertencia.startsWith("En este celular la alarma puede no sonar"))
        assertTrue("«Revisión del celular»" in advertencia)
    }
}
