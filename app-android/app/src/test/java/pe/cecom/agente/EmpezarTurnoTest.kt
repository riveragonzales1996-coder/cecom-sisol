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
import pe.cecom.agente.AppEnLaPc.Companion.APROXIMADA
import pe.cecom.agente.AppEnLaPc.Companion.CAIDO
import pe.cecom.agente.AppEnLaPc.Companion.PRECISA
import pe.cecom.agente.AppEnLaPc.Companion.VERSION
import pe.cecom.agente.AppEnLaPc.Companion.inicio
import pe.cecom.agente.celular.Avisos
import pe.cecom.agente.celular.CodigoDeLaApp
import pe.cecom.agente.celular.Refresco
import pe.cecom.agente.celular.ServidorFalso.Respuesta
import pe.cecom.agente.celular.Vigia
import pe.cecom.agente.datos.Modelos
import pe.cecom.agente.logica.Ayuda
import pe.cecom.agente.logica.Botones
import pe.cecom.agente.logica.Horas

/**
 * D289: el envío de la ubicación ya no empieza solo al abrir la app: lo empieza el agente con «Empezar
 * mi turno» (o con «Reportar mi llegada»). Lo que no puede pasar es que alguien se pierda del mapa: si
 * no lo toca se le insiste, y una vez empezado el turno todo sigue como antes, sin volver a pedirle nada.
 */
class EmpezarTurnoTest {

    private val app = AppEnLaPc()
    private val avisos: MutableList<Pair<String, String>> = Collections.synchronizedList(mutableListOf())
    private val pronto = "Tu turno empieza pronto" to "Abre la app y toca «Empezar mi turno»."
    private val falta = "Falta que empieces tu turno" to "Abre la app y toca «Empezar mi turno»."
    private val dia = "2026-12-23"

    /** El turno de la prueba: de 07:00 a 19:00 de Lima. */
    private val empieza = Instant.parse("${dia}T12:00:00Z")

    @Volatile
    private var elInicio = inicio(dia, "12:20", llegada = "PENDIENTE")

    @Volatile
    private var laLlegada = Respuesta(200, """{"codigo":"FUERA","mensaje":"Estás a 900 m."}""")

    @Before
    fun preparar() {
        Avisos.paraPruebas = { titulo, mensaje -> avisos.add(titulo to mensaje) }
    }

    @After
    fun cerrar() {
        Avisos.paraPruebas = null
        app.cerrar()
    }

    private fun abrir() {
        app.servidor.atender = {
            when (it.ruta.substringAfterLast('/')) {
                "version" -> VERSION
                "inicio" -> elInicio
                "llegada" -> laLlegada
                else -> null
            }
        }
        // Como en el celular: abrir y mostrarse es un solo paso, antes de cualquier respuesta.
        app.enPantalla { arrancar(); alVolver() }
        app.esperar("abrir en el inicio") { app.pantalla == Pantalla.Inicio }
        app.unMomento()
    }

    /** El inicio se vuelve a leer (lo hace la pantalla cada 90 segundos). */
    private fun leerElInicio() {
        val van = app.pedidos("inicio")
        app.enPantalla { refrescar() }
        app.esperar("leer el inicio otra vez") { app.pedidos("inicio") == van + 1 }
        app.unMomento()
    }

    private val saleElBoton: Boolean get() = app.enPantalla { faltaEmpezarTurno() }

    // ------------------------------------------------------------------ el botón

    @Test(timeout = 60_000)
    fun alAbrirLaAppSaleElBotonYNoEmpiezaNadaHastaTocarlo() {
        abrir()
        assertTrue("«Empezar mi turno»", saleElBoton)
        assertTrue("«Reportar mi llegada» sigue donde estaba", app.enPantalla { llegadaPendiente(false) })
        leerElInicio()
        elInicio = CAIDO
        leerElInicio()
        assertEquals("Ni al leer el inicio ni sin respuesta del servidor", 0, app.arranques.get())

        app.enPantalla { empezarEnvio() }
        assertEquals(1, app.arranques.get())
        assertFalse("Ya no se le pide", saleElBoton)
        assertEquals("$dia|DIURNO", app.almacen.turnoEmpezado)
    }

    @Test(timeout = 60_000)
    fun yaEmpezadoElTurnoAlAbrirLaAppSigueSola() {
        // Se reinició el celular o Android cerró la app: no se le pide que lo empiece otra vez.
        app.almacen.turnoEmpezado = "$dia|DIURNO"
        abrir()
        app.esperar("seguir el envío") { app.arranques.get() == 1 }
        assertFalse(saleElBoton)
        assertFalse(app.almacen.faltaEmpezar)
    }

    @Test(timeout = 60_000)
    fun haberEmpezadoOtroTurnoNoEmpiezaEste() {
        for (otro in listOf("2026-12-22|DIURNO", "$dia|NOCTURNO")) {
            app.almacen.turnoEmpezado = otro
            abrir()
            assertTrue("Después de $otro", saleElBoton)
        }
        assertEquals(0, app.arranques.get())
    }

    @Test(timeout = 60_000)
    fun antesDeLaHoraNoSaleElBoton() {
        elInicio = inicio(dia, "11:49", llegada = "PENDIENTE")
        abrir()
        assertFalse("Faltan 11 minutos", saleElBoton)
        assertTrue("Solo la tarjeta de la llegada temprana", app.enPantalla { llegadaTemprana() })
        elInicio = inicio(dia, "11:51", llegada = "PENDIENTE")
        leerElInicio()
        assertTrue("Faltan 9 minutos", saleElBoton)
        assertEquals(0, app.arranques.get())
    }

    @Test(timeout = 60_000)
    fun sinElPermisoPrimeroVaElPermiso() {
        app.permisos = APROXIMADA
        abrir()
        assertFalse("Va la tarjeta «Falta el permiso de ubicación precisa»", saleElBoton)
        app.enPantalla { empezarEnvio() }
        assertEquals(0, app.arranques.get())
        // Ya lo tocó: al dar el permiso empieza, sin pedirle otro toque.
        app.permisos = PRECISA
        leerElInicio()
        assertEquals(1, app.arranques.get())
    }

    @Test(timeout = 60_000)
    fun sinSenalTambienPuedeEmpezar() {
        abrir()
        elInicio = CAIDO
        leerElInicio()
        assertTrue(saleElBoton)
        app.enPantalla { empezarEnvio() }
        assertEquals("Lo que tome se guarda y se envía al volver la señal", 1, app.arranques.get())
    }

    @Test(timeout = 60_000)
    fun siRetiraSuConsentimientoYLoDaOtraVezLoEmpiezaEl() {
        app.almacen.turnoEmpezado = "$dia|DIURNO"
        elInicio = inicio(dia, "12:20", llegada = "PENDIENTE", aviso = "NO_ACEPTO")
        abrir()
        assertNull(app.almacen.turnoEmpezado)
        elInicio = inicio(dia, "12:21", llegada = "PENDIENTE")
        leerElInicio()
        assertTrue(saleElBoton)
        assertEquals(0, app.arranques.get())
    }

    // ------------------------------------------------------------------ la llegada también lo empieza

    @Test(timeout = 60_000)
    fun reportarLaLlegadaEmpiezaElTurnoAunqueEsteFuera() {
        abrir()
        app.enPantalla { reportarLlegada() }
        app.esperar("la respuesta") { app.pedidos("llegada") == 1 && !app.enPantalla { ocupado } }
        assertEquals(1, app.arranques.get())
        assertFalse(saleElBoton)
    }

    @Test(timeout = 60_000)
    fun marcarAntesDeLaHoraEmpiezaElTurnoAlQuedarRegistrada() {
        elInicio = inicio(dia, "11:20", llegada = "PENDIENTE")
        laLlegada = Respuesta(200, """{"codigo":"DENTRO","mensaje":"Llegada validada."}""")
        abrir()
        elInicio = inicio(dia, "11:21", llegada = "REGISTRADA")
        app.enPantalla { reportarLlegada() }
        app.esperar("empezar el envío") { app.arranques.get() == 1 }
        assertFalse(saleElBoton)
    }

    @Test(timeout = 60_000)
    fun siLaRespuestaDeLaLlegadaSePierdeIgualEmpieza() {
        // Mala señal en la sede: el servidor la registró, pero el celular no se enteró.
        elInicio = inicio(dia, "11:20", llegada = "PENDIENTE")
        laLlegada = CAIDO
        abrir()
        app.enPantalla { reportarLlegada() }
        app.esperar("la respuesta") { app.pedidos("llegada") == 1 && !app.enPantalla { ocupado } }
        assertEquals("Todavía no toca", 0, app.arranques.get())
        elInicio = inicio(dia, "11:25", llegada = "REGISTRADA")
        app.enPantalla { irAlInicio() }
        app.esperar("empezar el envío") { app.arranques.get() == 1 }
        assertFalse(saleElBoton)
    }

    // ------------------------------------------------------------------ la insistencia

    /** La hora del servidor (en las pruebas el reloj interno marca 0 y el arranque es el 0). */
    private fun son(hora: String) = app.almacen.guardarRelojServidor(Instant.parse("${dia}T$hora:00Z").toEpochMilli(), 0L, 0)

    private fun avisosAl(hacer: () -> Unit): List<Pair<String, String>> {
        avisos.clear()
        hacer()
        return avisos.toList()
    }

    @Test
    fun seInsisteCadaDiezMinutosHastaMediaHoraDespues() {
        val minuto = 60_000L
        val inicioMs = empieza.toEpochMilli()
        val suena = mutableListOf(-9L)
        while (true) {
            val en = Horas.insistirEn(inicioMs + suena.last() * minuto, inicioMs) ?: break
            suena += suena.last() + en / minuto
        }
        assertEquals("Cuatro avisos en total", listOf(-9L, 1L, 11L, 21L), suena)
        assertNull("Si no hay que insistir", Horas.insistirEn(inicioMs, 0L))
        assertNull("Un recordatorio que llegó tardísimo", Horas.insistirEn(inicioMs + 300 * minuto, inicioMs))
    }

    @Test
    fun elRecordatorioDiceQueTocarYDejaDeSalirAlEmpezar() {
        app.almacen.inicioRecordadoMs = empieza.toEpochMilli()
        son("11:51")
        assertEquals(listOf(pronto), avisosAl { Vigia.recordar(app.celular) })
        son("12:01")
        assertEquals("Con la app sin abrir", listOf(falta), avisosAl { Vigia.recordar(app.celular) })
        // Abrió la app y no lo tocó.
        app.almacen.finTurnoMs = Instant.parse("${dia}T23:59:00Z").toEpochMilli()
        app.almacen.faltaEmpezar = true
        assertEquals(listOf(falta), avisosAl { Vigia.recordar(app.celular) })
        assertEquals("El vigía también", listOf(falta), avisosAl { Vigia.revisar(app.celular) })
        // Lo empezó y Android cerró la app: de eso avisa «Tu turno sigue», no este.
        app.almacen.faltaEmpezar = false
        assertEquals(emptyList<Pair<String, String>>(), avisosAl { Vigia.recordar(app.celular) })
    }

    @Test
    fun terminadoElTurnoSinEmpezarloElVigiaSeCalla() {
        son("12:30")
        app.almacen.finTurnoMs = Instant.parse("${dia}T12:29:00Z").toEpochMilli()
        app.almacen.faltaEmpezar = true
        assertEquals(emptyList<Pair<String, String>>(), avisosAl { Vigia.revisar(app.celular) })
        assertFalse(app.almacen.faltaEmpezar)
    }

    @Test(timeout = 60_000)
    fun quienAbrioLaAppSinTocarloQuedaAnotadoParaElVigia() {
        abrir()
        assertTrue(app.almacen.faltaEmpezar)
        assertEquals(Instant.parse("2026-12-24T00:00:00Z").toEpochMilli(), app.almacen.finTurnoMs)
        app.enPantalla { empezarEnvio() }
        assertFalse(app.almacen.faltaEmpezar)
        // El vigía se programa también con la app a la vista: puede cerrarla sin haberlo tocado.
        val revisar = CodigoDeLaApp.enUnaLinea(CodigoDeLaApp.funcion(CodigoDeLaApp.archivo("EstadoApp.kt"), "private fun revisarTurno("))
        val sinEmpezar = revisar.substring(revisar.indexOf("if (falta) {"), revisar.indexOf("if (!Botones.puedeEmpezarEnvio("))
        assertTrue(sinEmpezar.contains("vigiaTrasOcultarse = true Vigia.programar(contexto)"))
    }

    @Test
    fun elRecordatorioNoSeCancelaRecienEmpezadoElTurno() {
        // El refresco de cada hora puede caer justo en esa media hora.
        fun a(minutos: Long) = Horas.recordatorio(true, "EN_CURSO", empieza, empieza.plusSeconds(minutos * 60))
        assertEquals(Horas.Recordatorio.Dejar, a(0))
        assertEquals(Horas.Recordatorio.Dejar, a(29))
        assertEquals(Horas.Recordatorio.Quitar, a(30))
        assertEquals("Sin el aviso aceptado", Horas.Recordatorio.Quitar, Horas.recordatorio(false, "EN_CURSO", empieza, empieza))
    }

    @Test
    fun aQuienAvisoQueNoIraNoSeLeInsiste() {
        fun recordar(asistencia: String) {
            val leido = Modelos.inicio(
                JSONObject(
                    """
                    {"ahora":"${dia}T10:00:00Z","agente":{"nombres":"Ana","apellidos":"Quispe"},
                     "aviso":{"version":"1","texto":"Aviso","borrador":false,"respuesta":"ACEPTO"},
                     "turno":{"tipo":"TITULAR","fecha":"$dia","turno":"DIURNO","inicio":"${dia}T12:00:00Z",
                              "fin":"2026-12-24T00:00:00Z","estado":"PROXIMO","sede":"SEDE UNO","llegada":null},
                     "asistencia":$asistencia,"reportes":null,"parametros":{"versionMinima":1}}
                    """.trimIndent(),
                ),
            )!!
            Refresco.recordarTurno(app.celular, leido, leido.ahora)
        }
        fun respondio(respuesta: String) =
            """{"fecha":"$dia","turno":"DIURNO","inicio":"${dia}T12:00:00Z","puesto":"SEDE UNO","abre":"${dia}T09:00:00Z",
                "alerta":"${dia}T11:00:00Z","abierta":true,"respuesta":$respuesta,"respondida":null,"motivo":null}"""
        recordar(respondio("null"))
        assertEquals(empieza.toEpochMilli(), app.almacen.inicioRecordadoMs)
        recordar(respondio("\"NO_IRA\""))
        assertEquals("Solo el recordatorio de siempre", 0L, app.almacen.inicioRecordadoMs)
        recordar(respondio("\"CONFIRMO\""))
        assertEquals(empieza.toEpochMilli(), app.almacen.inicioRecordadoMs)
        recordar("null")
        assertEquals(empieza.toEpochMilli(), app.almacen.inicioRecordadoMs)
    }

    // ------------------------------------------------------------------ reglas y textos

    @Test
    fun soloCuentaElMismoTurno() {
        assertTrue(Botones.turnoEmpezado("$dia|DIURNO", "$dia|DIURNO"))
        assertFalse(Botones.turnoEmpezado("$dia|DIURNO", "$dia|NOCTURNO"))
        assertFalse(Botones.turnoEmpezado(null, "$dia|DIURNO"))
        assertFalse("Sin turno no hay nada que empezar", Botones.turnoEmpezado(null, null))
    }

    @Test
    fun alQuitarLaCuentaNoQuedaNadaDelTurnoEmpezado() {
        // Otro agente puede activar ese mismo celular el mismo día.
        app.almacen.turnoEmpezado = "$dia|DIURNO"
        app.almacen.faltaEmpezar = true
        app.almacen.inicioRecordadoMs = 5L
        app.almacen.borrarSesion()
        assertNull(app.almacen.turnoEmpezado)
        assertFalse(app.almacen.faltaEmpezar)
        assertEquals(0L, app.almacen.inicioRecordadoMs)
    }

    @Test
    fun elBotonVaPrimeroYNoSeRepiteLaTarjetaDeDetenido() {
        val pantallas = CodigoDeLaApp.enUnaLinea(CodigoDeLaApp.archivo("ui/Pantallas.kt"))
        assertTrue(pantallas.contains("TarjetaMiEmergencia(estado) TarjetaEmpezarTurno(estado) Tarjeta { Nota(\"Hora del servidor\")"))
        assertTrue(pantallas.contains("BotonGrande(\"Empezar mi turno\", estado::empezarEnvio, habilitado = !estado.ocupado)"))
        assertTrue(pantallas.contains("val hayQueActuar = !estado.faltaEmpezarTurno() && ("))
        assertTrue(Ayuda.de(Ayuda.INICIO)!!.pasos.any { "«Empezar mi turno»" in it })
    }
}
