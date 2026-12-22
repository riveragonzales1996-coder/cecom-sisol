package pe.cecom.agente.logica

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EquiposYLlegadaTest {

    @Test
    fun faltanLosNoMarcados() {
        assertEquals(
            listOf("LINTERNA", "CUADERNO", "GARRET"),
            Equipos.faltantes(setOf("CELULAR", "RADIO"), arma = false, armaRecibidos = setOf("FUNDA")),
        )
        assertEquals(
            listOf("CORREA", "FUNDA"),
            Equipos.faltantes(Equipos.EQUIPOS.map { it.codigo }.toSet(), arma = true, armaRecibidos = setOf("MUNICION")),
        )
        assertEquals("Linterna, Cuaderno de ocurrencias", Equipos.nombres(listOf("LINTERNA", "CUADERNO")))
    }

    @Test
    fun marcadosSoloDeLaListaYEnOrden() {
        assertEquals(listOf("CELULAR", "GARRET"), Equipos.marcados(Equipos.EQUIPOS, setOf("GARRET", "TELEVISOR", "CELULAR")))
    }

    @Test
    fun botonesDelTurno() {
        // «Reportar mi llegada»: solo si el servidor dice que falta llegar y no está en espera.
        assertTrue(Botones.reportarLlegada("PENDIENTE", enEspera = false))
        assertFalse(Botones.reportarLlegada("REGISTRADA", enEspera = false))
        assertFalse(Botones.reportarLlegada(null, enEspera = false))
        assertFalse(Botones.reportarLlegada("PENDIENTE", enEspera = true))
        // «Relevo de equipos»: solo si ya llegó, falta registrarlo y no se envió desde aquí.
        assertTrue(Botones.relevoEquipos(equiposPendientes = true, enviadosDesdeAqui = false))
        assertFalse(Botones.relevoEquipos(equiposPendientes = true, enviadosDesdeAqui = true))
        assertFalse(Botones.relevoEquipos(equiposPendientes = false, enviadosDesdeAqui = false))
    }

    @Test
    fun respuestasDelReporte() {
        assertEquals(Textos.Tono.BIEN, Textos.tonoReporte("ACEPTADO"))
        assertEquals(Textos.Tono.ATENCION, Textos.tonoReporte("FUERA_GEOCERCA"))
        assertEquals(Textos.Tono.ATENCION, Textos.tonoReporte("LO_DECIDE_EL_OPERADOR"))
        assertEquals(Textos.Tono.NEUTRO, Textos.tonoReporte("SIN_SERVICIO"))
        assertEquals("Reporte registrado", Textos.tituloReporte("ACEPTADO"))
        // Solo vale la pena volver a intentar lo que se arregla en la misma ronda.
        assertTrue(Textos.reintentarReporte("FUERA_GEOCERCA"))
        assertFalse(Textos.reintentarReporte("LO_DECIDE_EL_OPERADOR"))
        assertFalse(Textos.reintentarReporte("ACEPTADO"))
    }

    @Test
    fun respuestasDeLaLlegada() {
        assertEquals(Textos.Tono.BIEN, Textos.tonoLlegada("DENTRO"))
        assertEquals(Textos.Tono.ATENCION, Textos.tonoLlegada("FUERA"))
        assertEquals(Textos.Tono.MAL, Textos.tonoLlegada("UBICACION_SIMULADA"))
        assertEquals(Textos.Tono.NEUTRO, Textos.tonoLlegada("SIN_PUESTO"))
        assertEquals("Llegada validada", Textos.tituloLlegada("DENTRO"))
    }

    @Test
    fun textoDelEnvio() {
        assertEquals("Turno en curso: tu ubicación se envía cada 2 min", Textos.envio(Textos.Envio.ENVIANDO, 0, 120))
        assertTrue(Textos.envio(Textos.Envio.SIN_SENAL, 3, 90).endsWith("3 ubicaciones guardadas para enviar"))
        assertTrue(Textos.envio(Textos.Envio.ENVIANDO, 1, 45).contains("cada 45 s · 1 ubicación guardada"))
    }

    @Test
    fun siElCelularNoConsiguioUbicacionNuevaYSalioFueraSeLeAvisa() {
        val delServidor = "Estás a 250 m del punto de tu sede."
        // Hallazgo 228: el servidor midió con una ubicación anterior; se AÑADE la nota, no se reemplaza.
        assertEquals(
            "Estás a 250 m del punto de tu sede. Tu celular no consiguió una ubicación nueva del GPS en este momento.",
            Textos.mensajeLlegada("FUERA", delServidor, huboUbicacionNueva = false),
        )
        // Con ubicación nueva, o con cualquier otra respuesta, el texto del servidor va tal cual.
        assertEquals(delServidor, Textos.mensajeLlegada("FUERA", delServidor, huboUbicacionNueva = true))
        val dentro = "Llegada validada: estás a 12 m del punto. Buen turno."
        assertEquals(dentro, Textos.mensajeLlegada("DENTRO", dentro, huboUbicacionNueva = false))
        assertEquals("Tu GPS no está preciso.", Textos.mensajeLlegada("GPS_DEBIL", "Tu GPS no está preciso.", huboUbicacionNueva = false))
        assertEquals(Textos.SIN_UBICACION_NUEVA, Textos.mensajeLlegada("FUERA", "", huboUbicacionNueva = false))
    }

    @Test
    fun sinRespuestaDelServidorElEnvioEmpiezaSoloConElTurnoQueYaSeConoce() {
        // Hallazgo 233: sin señal al volver a la app, en la ventana del turno y con el envío detenido.
        assertTrue(Botones.empezarSinRespuesta(estadoHttp = null, turnoActivo = true, envioActivo = false))
        // También si el servidor respondió con un error suyo.
        assertTrue(Botones.empezarSinRespuesta(estadoHttp = 500, turnoActivo = true, envioActivo = false))
        assertTrue(Botones.empezarSinRespuesta(estadoHttp = 503, turnoActivo = true, envioActivo = false))
        // Fuera del turno nunca se empieza (regla 8), ni si ya está funcionando.
        assertFalse(Botones.empezarSinRespuesta(estadoHttp = null, turnoActivo = false, envioActivo = false))
        assertFalse(Botones.empezarSinRespuesta(estadoHttp = null, turnoActivo = true, envioActivo = true))
        // Con cualquier otra respuesta decide el servidor (por ejemplo, 401: celular sin registro).
        assertFalse(Botones.empezarSinRespuesta(estadoHttp = 401, turnoActivo = true, envioActivo = false))
        assertFalse(Botones.empezarSinRespuesta(estadoHttp = 409, turnoActivo = true, envioActivo = false))
    }
}
