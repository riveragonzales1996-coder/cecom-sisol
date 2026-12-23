package pe.cecom.agente

import java.time.Instant
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pe.cecom.agente.AppEnLaPc.Companion.VERSION
import pe.cecom.agente.celular.CodigoDeLaApp
import pe.cecom.agente.celular.ServidorFalso.Respuesta
import pe.cecom.agente.datos.Modelos
import pe.cecom.agente.logica.EmergenciaReglas
import pe.cecom.agente.logica.Horas
import pe.cecom.agente.logica.RespuestaAviso
import pe.cecom.agente.logica.Textos

/**
 * Hallazgo 301: el agente trabajó de noche y se quedó en un doble turno autorizado de 4 horas. Si el
 * celular cerró la app, al abrirla tiene que ver ese turno y seguir enviando su ubicación, sin que se
 * le pida la llegada otra vez.
 */
class DobleTurnoEnLaAppTest {

    private val app = AppEnLaPc()

    @After
    fun cerrar() = app.cerrar()

    /** Lo que responde el servidor a las 08:00 de Lima a quien dobla de 07:00 a 11:00. */
    private fun dobleTurno(ahora: String) = Respuesta(
        200,
        """
        {"ahora":"2026-12-23T$ahora:00Z","agente":{"nombres":"Ana","apellidos":"Quispe"},
         "aviso":{"version":"1","texto":"Aviso","borrador":false,"respuesta":"ACEPTO"},
         "turno":{"tipo":"DOBLE_TURNO","fecha":"2026-12-23","turno":"DIURNO","inicio":"2026-12-23T12:00:00Z",
                  "fin":"2026-12-23T16:00:00Z","estado":"EN_CURSO","sede":"SEDE UNO","direccion":"Av. Uno 123",
                  "zona":"SUR","relevo":null,"llegada":null,"equiposPendientes":false},
         "reportes":null,"parametros":{"versionMinima":1}}
        """.trimIndent(),
    )

    private fun abrirCon(leido: Respuesta) {
        app.servidor.atender = {
            when (it.ruta.substringAfterLast('/')) {
                "version" -> VERSION
                "inicio" -> leido
                else -> null
            }
        }
        // Como en el celular: abrir y mostrarse es un solo paso, antes de cualquier respuesta.
        app.enPantalla { arrancar(); alVolver() }
        app.esperar("abrir en el inicio") { app.pantalla == Pantalla.Inicio }
    }

    @Test(timeout = 60_000)
    fun conElDobleTurnoYaMarcadoSigueElEnvioYNoPideLaLlegadaOtraVez() {
        abrirCon(dobleTurno("13:00"))
        assertTrue("Toca enviar la ubicación", app.enPantalla { turnoActivo() })
        assertFalse("«Reportar mi llegada»", app.enPantalla { llegadaPendiente(false) || llegadaTemprana() })
        assertFalse("«Relevo de equipos»", app.enPantalla { equiposPendientes() })
        // El envío y el aviso «Tu turno sigue» usan el fin de las horas autorizadas.
        assertEquals(Instant.parse("2026-12-23T16:00:00Z").toEpochMilli(), app.almacen.finTurnoMs)
        // Está en su turno: la emergencia va con su ubicación sin preguntarle.
        assertEquals(EmergenciaReglas.Ubicacion.AUTOMATICA, app.enPantalla { ubicacionDeEmergencia() })
    }

    @Test(timeout = 60_000)
    fun pasadasLasHorasAutorizadasNoSigueElEnvio() {
        // Con datos de antes: a las 11:00 de Lima ese turno ya terminó (regla 8).
        abrirCon(dobleTurno("16:00"))
        assertFalse(app.enPantalla { turnoActivo() })
        assertEquals(0L, app.almacen.finTurnoMs)
    }

    @Test
    fun laTarjetaDelTurnoNoDiceNadaFalso() {
        assertEquals("Doble turno", Textos.tipo("DOBLE_TURNO"))
        // Ni la llegada que falta, ni que el puesto lo cubre «un compañero», ni que tiene que aceptar
        // el aviso «para marcar su llegada».
        for (aviso in listOf(RespuestaAviso.ACEPTO, RespuestaAviso.NO_ACEPTO, RespuestaAviso.PENDIENTE, null)) {
            for (relevo in listOf(null, "CUBIERTO_DOBLE_TURNO")) {
                assertEquals(
                    emptyList<String>(),
                    Textos.notasDeLlegada(aviso, null, "EN_CURSO", relevo, retenSinSede = false, dobleTurno = true),
                )
            }
        }
    }

    @Test
    fun siSeAutorizaTardeElRefrescoDejaListoElAviso() {
        // Lo normal: el relevo no llegó, el envío ya se detuvo y el celular está en el bolsillo.
        val doble = Modelos.inicio(JSONObject(dobleTurno("13:00").cuerpo))!!.turno!!
        assertEquals(doble.fin, Horas.dobleTurnoPorAvisar(doble, avisoAceptado = true, envioActivo = false))
        assertNull("Ya está enviando", Horas.dobleTurnoPorAvisar(doble, avisoAceptado = true, envioActivo = true))
        assertNull("Sin el aviso aceptado (regla 8)", Horas.dobleTurnoPorAvisar(doble, avisoAceptado = false, envioActivo = false))
        assertNull("El turno normal no cambia", Horas.dobleTurnoPorAvisar(doble.copy(tipo = "TITULAR"), avisoAceptado = true, envioActivo = false))
        assertNull(Horas.dobleTurnoPorAvisar(doble.copy(estado = "PROXIMO"), avisoAceptado = true, envioActivo = false))
        assertNull(Horas.dobleTurnoPorAvisar(null, avisoAceptado = true, envioActivo = false))
        val refresco = CodigoDeLaApp.archivo("celular/TrabajoRefresco.kt")
        val avisar = CodigoDeLaApp.enUnaLinea(CodigoDeLaApp.funcion(refresco, "private fun avisarDobleTurno("))
        assertTrue(avisar, avisar.contains("Almacen(c).finTurnoMs = fin.toEpochMilli() Vigia.programar(c)"))
        assertFalse("No toma ninguna ubicación", avisar.contains("ServicioTurno.iniciar") || avisar.contains("UbicacionDe"))
        assertTrue(CodigoDeLaApp.funcion(refresco, "fun ahora(").contains("avisarDobleTurno(c, datos)"))
        // El recordatorio de su turno siguiente sigue puesto, con la hora de la confirmación.
        val recordar = CodigoDeLaApp.enUnaLinea(CodigoDeLaApp.funcion(refresco, "fun recordarTurno("))
        assertTrue(recordar.contains("datos.asistencia?.inicio?.takeIf { turno?.tipo == Horas.DOBLE_TURNO }"))
        // Sin turno en curso (terminó o se anuló), «Tu turno sigue» no se queda en la barra ni se repite.
        val ahora = Instant.parse("2026-12-23T13:00:00Z")
        fun titularEn(minutos: Long, llegada: String?) = doble.copy(
            tipo = "TITULAR", estado = "PROXIMO", llegada = llegada,
            inicio = ahora.plusSeconds(minutos * 60), fin = ahora.plusSeconds(minutos * 60 + 43_200),
        )
        assertTrue(Horas.nadaEnCurso(null, ahora, envioActivo = false))
        assertTrue("Su próximo turno es en 3 horas", Horas.nadaEnCurso(titularEn(180, "PENDIENTE"), ahora, envioActivo = false))
        assertTrue("Terminaron sus horas", Horas.nadaEnCurso(doble, doble.fin, envioActivo = false))
        assertFalse("Falta poco para su turno: el aviso se queda", Horas.nadaEnCurso(titularEn(4, "PENDIENTE"), ahora, envioActivo = false))
        assertFalse("Marcó su llegada antes de la hora", Horas.nadaEnCurso(titularEn(40, "REGISTRADA"), ahora, envioActivo = false))
        assertFalse("Dos turnos seguidos: sigue trabajando", Horas.nadaEnCurso(doble.copy(tipo = "TITULAR"), ahora, envioActivo = false))
        assertFalse(Horas.nadaEnCurso(null, ahora, envioActivo = true))
        assertTrue(avisar.contains("Almacen(c).finTurnoMs = 0L Vigia.cancelar(c) Avisos.quitarSigue(c) return"))
    }
}
