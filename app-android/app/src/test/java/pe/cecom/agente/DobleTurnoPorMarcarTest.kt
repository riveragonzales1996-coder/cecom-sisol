package pe.cecom.agente

import java.time.Instant
import java.util.Collections
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import pe.cecom.agente.AppEnLaPc.Companion.CAIDO
import pe.cecom.agente.AppEnLaPc.Companion.VERSION
import pe.cecom.agente.celular.Avisos
import pe.cecom.agente.celular.CodigoDeLaApp
import pe.cecom.agente.celular.Refresco
import pe.cecom.agente.celular.ServidorFalso.Respuesta
import pe.cecom.agente.datos.Modelos
import pe.cecom.agente.logica.Ayuda
import pe.cecom.agente.logica.EmergenciaReglas
import pe.cecom.agente.logica.Horas
import pe.cecom.agente.logica.RespuestaAviso
import pe.cecom.agente.logica.Textos

/**
 * D273: autorizar el doble turno ya no cubre el puesto; lo cubre el agente cuando toca «Reportar mi
 * llegada» dentro de la sede. Mientras no lo toque quizá ya se fue a su casa: la app no lo sigue
 * (regla 8), solo le avisa.
 */
class DobleTurnoPorMarcarTest {

    private val app = AppEnLaPc()
    private val avisos: MutableList<Pair<String, String>> = Collections.synchronizedList(mutableListOf())
    private val avisoDelDoble =
        "Te autorizaron un doble turno" to "Si te quedas, abre la app dentro de la sede y toca «Reportar mi llegada»."

    /** Hasta las 11:00 de Lima: las 4 horas autorizadas. */
    private val fin = Instant.parse("2026-12-23T16:00:00Z")

    @Volatile
    private var elInicio = dobleTurno()

    @Volatile
    private var laLlegada = """{"codigo":"DENTRO","mensaje":"Llegada validada: estás a 12.3 m del punto."}"""

    /** Cuántas veces se quiso empezar el envío antes de que el servidor respondiera la llegada. */
    @Volatile
    private var arranquesAlPreguntar = -1

    @Before
    fun preparar() {
        Avisos.paraPruebas = { titulo, mensaje -> avisos.add(titulo to mensaje) }
    }

    @After
    fun cerrar() {
        Avisos.paraPruebas = null
        app.cerrar()
    }

    /**
     * Lo que responde el servidor a quien le autorizaron doblar de 07:00 a 11:00 de Lima.
     *
     * @param llegada PENDIENTE si falta marcarlo; null si ya lo marcó (o con un servidor anterior)
     * @param ahora la hora del servidor, en UTC
     * @param sede dónde dobla
     */
    private fun dobleTurno(
        llegada: String? = "PENDIENTE",
        ahora: String = "12:20",
        aviso: String = "ACEPTO",
        sede: String = "SEDE UNO",
    ) = Respuesta(
        200,
        """
        {"ahora":"2026-12-23T$ahora:00Z","agente":{"nombres":"Ana","apellidos":"Quispe"},
         "aviso":{"version":"1","texto":"Aviso","borrador":false,"respuesta":"$aviso"},
         "turno":{"tipo":"DOBLE_TURNO","fecha":"2026-12-23","turno":"DIURNO","inicio":"2026-12-23T12:00:00Z",
                  "fin":"2026-12-23T16:00:00Z","estado":"EN_CURSO","sede":"$sede","direccion":"Av. Uno 123",
                  "zona":"SUR","relevo":null,"llegada":${llegada?.let { "\"$it\"" }},"equiposPendientes":false},
         "reportes":null,"parametros":{"versionMinima":1}}
        """.trimIndent(),
    )

    private fun turno(respuesta: Respuesta) = Modelos.inicio(JSONObject(respuesta.cuerpo))!!.turno!!

    private fun abrir() {
        app.servidor.atender = {
            when (it.ruta.substringAfterLast('/')) {
                "version" -> VERSION
                "inicio" -> elInicio
                "llegada" -> {
                    arranquesAlPreguntar = app.arranques.get()
                    // Como el servidor de verdad: validada la llegada, ya no falta marcar.
                    if ("DENTRO" in laLlegada) elInicio = dobleTurno(llegada = null)
                    Respuesta(200, laLlegada)
                }
                else -> null
            }
        }
        // Como en el celular: abrir y mostrarse es un solo paso, antes de cualquier respuesta.
        app.enPantalla { arrancar(); alVolver() }
        app.esperar("abrir en el inicio") { app.pantalla == Pantalla.Inicio }
    }

    /** El inicio se vuelve a leer (lo hace la pantalla cada 90 segundos). */
    private fun leerElInicio() {
        val van = app.pedidos("inicio")
        app.enPantalla { refrescar() }
        app.esperar("leer el inicio otra vez") { app.pedidos("inicio") == van + 1 }
        app.unMomento()
    }

    // ------------------------------------------------------------------ la pantalla

    @Test(timeout = 60_000)
    fun sinMarcarSaleElBotonYNoEmpiezaElEnvio() {
        app.almacen.finTurnoMs = fin.toEpochMilli()
        abrir()
        assertTrue("La tarjeta con «Reportar mi llegada»", app.enPantalla { llegadaTemprana() })
        assertFalse("No toca enviar la ubicación (regla 8)", app.enPantalla { turnoActivo() })
        assertFalse("Un solo botón", app.enPantalla { llegadaPendiente(false) })
        assertFalse(app.enPantalla { equiposPendientes() })
        assertEquals("Sin un turno en curso, «Tu turno sigue» no sale", 0L, app.almacen.finTurnoMs)
        // Quizá ya se fue: en una emergencia elige él si va su ubicación.
        assertEquals(EmergenciaReglas.Ubicacion.ELIGE, app.enPantalla { ubicacionDeEmergencia() })
        // Tampoco empieza solo si después se cae el servidor (hallazgo 233).
        elInicio = CAIDO
        leerElInicio()
        assertEquals(0, app.arranques.get())
        assertEquals(0, app.pedidos("lecturas"))
    }

    @Test(timeout = 60_000)
    fun alTocarSeMarcaYRecienAhiEmpiezaElEnvio() {
        abrir()
        app.enPantalla { reportarLlegada() }
        app.esperar("empezar el envío") { app.arranques.get() == 1 }
        assertEquals("Antes de la respuesta no se empieza nada", 0, arranquesAlPreguntar)
        assertEquals(1, app.pedidos("llegada"))
        assertEquals("DENTRO", (app.pantalla as Pantalla.Llegada).resultado.codigo)
        assertTrue(app.enPantalla { turnoActivo() })
        assertFalse("Ya no se le pide", app.enPantalla { llegadaTemprana() || llegadaPendiente(false) })
        assertEquals("Hasta el fin de sus horas", fin.toEpochMilli(), app.almacen.finTurnoMs)
    }

    @Test(timeout = 60_000)
    fun siElServidorDiceQueEstaFueraNoEmpiezaElEnvioYPuedeVolverATocar() {
        laLlegada = """{"codigo":"FUERA","mensaje":"Estás a 900 m."}"""
        abrir()
        for (toque in 1..2) {
            app.enPantalla { reportarLlegada() }
            app.esperar("la respuesta $toque") { app.pedidos("llegada") == toque && !app.enPantalla { ocupado } }
            assertEquals("FUERA", (app.pantalla as Pantalla.Llegada).resultado.codigo)
        }
        assertTrue(app.enPantalla { llegadaTemprana() })
        assertEquals(0, app.arranques.get())
        assertEquals(0L, app.almacen.finTurnoMs)
    }

    @Test
    fun elToqueUsaElMismoCaminoDeAntesDeHoraConUnaSolaUbicacion() {
        // El GPS no existe en la PC: se mira que el toque pide y envía una sola, sin el envío del turno.
        val estado = CodigoDeLaApp.archivo("EstadoApp.kt")
        val tocar = CodigoDeLaApp.enUnaLinea(CodigoDeLaApp.funcion(estado, "fun reportarLlegada("))
        assertTrue(tocar.contains("val antesDeHora = llegadaTemprana()"))
        assertTrue(tocar.contains("if (antesDeHora) { pedirLlegadaAntesDeHora(base, secreto) } else {"))
        val pedir = CodigoDeLaApp.enUnaLinea(CodigoDeLaApp.funcion(estado, "private suspend fun pedirLlegadaAntesDeHora("))
        assertEquals(1, Regex("""UbicacionDeLlegada\.tomar\(""").findAll(pedir).count())
        assertEquals(1, Regex("""post\(RUTA_LECTURAS,""").findAll(pedir).count())
        assertTrue(pedir.contains("listOf(toma.ubicacion)"))
        assertFalse(pedir.contains("ServicioTurno"))
    }

    @Test(timeout = 60_000)
    fun pasadasSusHorasOSinElAvisoAceptadoNoHayBoton() {
        elInicio = dobleTurno(ahora = "16:00")
        abrir()
        assertFalse(app.enPantalla { llegadaTemprana() || turnoActivo() })
        elInicio = dobleTurno(aviso = "PENDIENTE")
        leerElInicio()
        assertFalse(app.enPantalla { llegadaTemprana() || turnoActivo() })
        assertEquals(0, app.arranques.get())
    }

    @Test(timeout = 60_000)
    fun siNoLoMarcoDesdeEsteCelularLoEmpiezaConElBoton() {
        // Un servidor anterior, o una llegada que registró el operador: el doble turno ya cubre el
        // puesto. El envío no empieza solo al abrir la app: falta «Empezar mi turno» (D289).
        elInicio = dobleTurno(llegada = null)
        abrir()
        assertTrue(app.enPantalla { faltaEmpezarTurno() })
        assertEquals(0, app.arranques.get())
        app.enPantalla { empezarEnvio() }
        assertEquals(1, app.arranques.get())
        assertFalse(app.enPantalla { llegadaTemprana() || llegadaPendiente(false) })
        assertEquals(fin.toEpochMilli(), app.almacen.finTurnoMs)
    }

    // ------------------------------------------------------------------ los textos

    @Test
    fun laTarjetaDelTurnoDiceQueFaltaMarcar() {
        fun notas(aviso: String?, llegada: String?) =
            Textos.notasDeLlegada(aviso, llegada, "EN_CURSO", null, retenSinSede = false, dobleTurno = true)
        assertEquals(
            listOf("Falta que marques: el puesto no queda cubierto hasta que toques «Reportar mi llegada»."),
            notas(RespuestaAviso.ACEPTO, "PENDIENTE"),
        )
        // Sin el aviso aceptado no hay botón: se le dice por qué, con la frase de siempre.
        val aceptar = "Para marcar tu llegada desde el celular tienes que aceptar el aviso de uso de la ubicación (más abajo)."
        assertEquals(listOf(aceptar), notas(RespuestaAviso.NO_ACEPTO, "PENDIENTE"))
        assertEquals(listOf(aceptar), notas(RespuestaAviso.PENDIENTE, "PENDIENTE"))
        assertEquals("No hay un aviso que aceptar", emptyList<String>(), notas(null, "PENDIENTE"))
        assertEquals("Ya marcado", emptyList<String>(), notas(RespuestaAviso.ACEPTO, null))
        assertTrue(Ayuda.de(Ayuda.LLEGADA)!!.pasos.any { "doble turno" in it && "«Reportar mi llegada»" in it })
    }

    // ------------------------------------------------------------------ el envío que venía de la noche

    @Test
    fun conPorMarcarSeTerminaElEnvioYSaleElAviso() {
        fun recibido(extra: String) = Modelos.respuestaEnvio(
            JSONObject("""{"recibido":{"aceptadas":0,"seguir":true,"intervaloSeg":120,"finTurno":"2026-12-23T16:00:00Z"$extra}}"""),
        )!!.recibido
        // El servidor dice «seguir» por las apps anteriores; esta no lo sigue mientras no marque.
        val falta = recibido(""","porMarcar":true""")
        assertTrue(falta.faltaMarcar)
        assertFalse(falta.seguir)
        assertNull(falta.finTurno)
        // En cualquier otro turno, y con un servidor anterior, no cambia nada.
        for (otro in listOf(recibido(""","porMarcar":false"""), recibido(""))) {
            assertFalse(otro.faltaMarcar)
            assertTrue(otro.seguir)
            assertEquals(fin, otro.finTurno)
        }
        // El servicio no se puede ejecutar en la PC: se mira que avisa y que termina con ese «sin turno».
        val vuelta = CodigoDeLaApp.enUnaLinea(
            CodigoDeLaApp.funcion(CodigoDeLaApp.archivo("celular/ServicioTurno.kt"), "private suspend fun vuelta("),
        )
        val avisa = vuelta.indexOf("if (r.faltaMarcar) Avisos.marcarDobleTurno(this)")
        assertTrue(avisa > 0)
        assertTrue(avisa < vuelta.indexOf("if (!r.seguir && r.finTurno == null && cola.cuantas() == 0) {"))
    }

    // ------------------------------------------------------------------ el refresco de cada hora

    /**
     * El refresco con la app cerrada. Lo último que hace es abrir la base de las ubicaciones guardadas,
     * que en la PC no existe.
     */
    private fun refrescoDeCadaHora(leido: Respuesta) {
        app.servidor.atender = { if (it.ruta.endsWith("/inicio")) leido else null }
        avisos.clear()
        try {
            Refresco.ahora(app.celular)
        } catch (e: NullPointerException) {
            assertTrue("$e", e.stackTrace.any { "ColaUbicaciones" in it.className })
        }
    }

    @Test(timeout = 60_000)
    fun elRefrescoAvisaQueFaltaMarcarYNoDejaListoTuTurnoSigue() {
        app.almacen.finTurnoMs = fin.toEpochMilli()
        refrescoDeCadaHora(dobleTurno())
        assertEquals(listOf(avisoDelDoble), avisos.toList())
        assertEquals("El vigía no tiene nada que avisar", 0L, app.almacen.finTurnoMs)
        // Ya marcado: «Tu turno sigue», como antes.
        refrescoDeCadaHora(dobleTurno(llegada = null))
        assertEquals(emptyList<Pair<String, String>>(), avisos.toList())
        assertEquals(fin.toEpochMilli(), app.almacen.finTurnoMs)
        // Sin el aviso de ubicación aceptado no tendría el botón: no se le avisa.
        refrescoDeCadaHora(dobleTurno(aviso = "NO_ACEPTO"))
        assertEquals(emptyList<Pair<String, String>>(), avisos.toList())
    }

    @Test(timeout = 60_000)
    fun elAvisoSuenaUnaSolaVezPorCadaDobleTurno() {
        fun avisa(leido: Respuesta): Int {
            refrescoDeCadaHora(leido)
            return avisos.size
        }
        // Se fue a dormir y borró el aviso: los refrescos siguientes no lo repiten.
        assertEquals(1, avisa(dobleTurno()))
        assertEquals(0, avisa(dobleTurno(ahora = "13:20")))
        assertEquals(0, avisa(dobleTurno(ahora = "14:20")))
        // Le retiraron ese y le autorizaron otro, sin un refresco en medio.
        assertEquals(1, avisa(dobleTurno(ahora = "15:20", sede = "SEDE DOS")))
        assertEquals(0, avisa(dobleTurno(ahora = "15:50", sede = "SEDE DOS")))
        // Lo marcó o se lo retiraron, y más tarde le autorizan uno igual.
        assertEquals(0, avisa(dobleTurno(llegada = null)))
        assertEquals(1, avisa(dobleTurno()))
        // Si ya avisó el envío del turno que terminaba, el refresco no lo repite.
        avisa(dobleTurno(llegada = null))
        Avisos.marcarDobleTurno(app.celular)
        Avisos.marcarDobleTurno(app.celular)
        assertEquals(listOf(avisoDelDoble), avisos.toList())
        assertEquals(0, avisa(dobleTurno()))
        Avisos.marcarDobleTurno(app.celular)
        assertEquals(emptyList<Pair<String, String>>(), avisos.toList())
    }

    @Test
    fun elAvisoSeQuitaCuandoYaNoFaltaMarcar() {
        val quitar = "Avisos.quitarDobleTurno("
        val refresco = CodigoDeLaApp.archivo("celular/TrabajoRefresco.kt")
        val avisar = CodigoDeLaApp.enUnaLinea(CodigoDeLaApp.funcion(refresco, "private fun avisarDobleTurno("))
        assertTrue(avisar.contains("if (aceptado && Horas.doblePorMarcar(datos.turno)) {"))
        assertTrue("Antes de salir porque no hay nada en curso", avisar.indexOf(quitar) in 0 until avisar.indexOf("return"))
        assertFalse("No toma ninguna ubicación", avisar.contains("ServicioTurno.iniciar") || avisar.contains("UbicacionDe"))
        val revisar = CodigoDeLaApp.enUnaLinea(
            CodigoDeLaApp.funcion(CodigoDeLaApp.archivo("EstadoApp.kt"), "private fun revisarTurno("),
        )
        assertTrue(revisar.contains("if (!Horas.doblePorMarcar(datos.turno)) Avisos.quitarDobleTurno(contexto)"))
        // No aceptó el aviso, quitó su cuenta o el celular dejó de estar registrado.
        val borrar = CodigoDeLaApp.funcion(CodigoDeLaApp.archivo("celular/ServicioTurno.kt"), "fun detenerYBorrar(")
        assertTrue(borrar.contains("Avisos.quitarDobleTurno(c)"))
    }

    @Test
    fun lasReglasSoloCambianParaElDobleTurnoSinMarcar() {
        val ahora = Instant.parse("2026-12-23T12:20:00Z")
        val sinMarcar = turno(dobleTurno())
        val marcado = turno(dobleTurno(llegada = null))
        val titular = sinMarcar.copy(tipo = "TITULAR")
        assertTrue(Horas.doblePorMarcar(sinMarcar))
        for (otro in listOf(null, marcado, titular, titular.copy(tipo = "RETEN"))) assertFalse(Horas.doblePorMarcar(otro))
        assertTrue(Horas.nadaEnCurso(sinMarcar, ahora, envioActivo = false))
        // El envío de la noche todavía funciona: lo termina él mismo, con lo que le diga el servidor.
        assertFalse(Horas.nadaEnCurso(sinMarcar, ahora, envioActivo = true))
        assertFalse(Horas.nadaEnCurso(marcado, ahora, envioActivo = false))
        assertFalse("El titular que falta llegar, igual que siempre", Horas.nadaEnCurso(titular, ahora, envioActivo = false))
        assertNull(Horas.dobleTurnoPorAvisar(sinMarcar, avisoAceptado = true, envioActivo = false))
        assertEquals(fin, Horas.dobleTurnoPorAvisar(marcado, avisoAceptado = true, envioActivo = false))
    }
}
