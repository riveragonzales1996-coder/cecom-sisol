package pe.cecom.agente

import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pe.cecom.agente.AppEnLaPc.Companion.VERSION
import pe.cecom.agente.AppEnLaPc.Companion.inicio
import pe.cecom.agente.celular.ServicioTurno
import pe.cecom.agente.celular.ServidorFalso.Respuesta
import pe.cecom.agente.datos.ResultadoLlegada
import pe.cecom.agente.logica.Textos

/**
 * Hallazgo 293: Android no cerró la app y quedó en «Llegada validada» (o «Reporte registrado») del
 * turno de ayer. El agente la abría hoy, creía que ya había marcado y guardaba el celular.
 */
class ResultadoDeOtroTurnoTest {

    private val app = AppEnLaPc()

    @After
    fun cerrar() = app.cerrar()

    private val validada = Respuesta(200, """{"codigo":"DENTRO","mensaje":"Llegada validada. Buen turno."}""")
    private val registrado = Respuesta(200, """{"codigo":"RECIBIDO","aceptado":true,"mensaje":"Reporte registrado."}""")

    @Volatile
    private var elInicio = inicio("2026-12-22", "11:10", llegada = "PENDIENTE")

    private fun abrir() {
        app.servidor.atender = {
            when (it.ruta.substringAfterLast('/')) {
                "version" -> VERSION
                "inicio" -> elInicio
                "llegada" -> validada
                "reportes" -> registrado
                else -> null
            }
        }
        app.enPantalla { arrancar() }
        app.enPantalla { alVolver() }
        app.esperar("abrir en el inicio") { app.pantalla == Pantalla.Inicio }
    }

    /** El agente guarda el celular y lo vuelve a abrir: la app lee el inicio y termina de atenderlo. */
    private fun volverALaApp(leido: Respuesta) {
        elInicio = leido
        val anterior = app.enPantalla { inicio?.ahora }
        app.enPantalla { alOcultarse() }
        app.enPantalla { alVolver() }
        app.esperar("leer el inicio al volver") { app.enPantalla { inicio?.ahora } != anterior }
    }

    @Test(timeout = 60_000)
    fun laLlegadaValidadaDeAyerNoTapaElBotonDeHoy() {
        abrir()
        elInicio = inicio("2026-12-22", "11:11", llegada = "REGISTRADA")
        app.enPantalla { reportarLlegada() }
        app.esperar("que termine de reportar") { app.enPantalla { tarea == null } }
        // El resultado que acaba de salir se queda, aunque la app lea el inicio enseguida…
        assertTrue("${app.pantalla}", app.pantalla is Pantalla.Llegada)
        // …y también al volver a la app dentro del MISMO turno.
        volverALaApp(inicio("2026-12-22", "15:00", llegada = "REGISTRADA"))
        assertTrue("${app.pantalla}", app.pantalla is Pantalla.Llegada)
        // Al día siguiente, a las 06:20 de Lima, ve el inicio con el botón de hoy.
        volverALaApp(inicio("2026-12-23", "11:20", llegada = "PENDIENTE"))
        assertEquals(Pantalla.Inicio, app.pantalla)
        assertTrue("«Reportar mi llegada» a la vista", app.enPantalla { llegadaTemprana() })
    }

    @Test(timeout = 60_000)
    fun elReporteDeAyerTampocoLoTapa() {
        val ronda = """{"abierta":{"hora":"2026-12-22T15:00:00Z","cierra":"2026-12-22T15:10:00Z","hecha":false},"proximas":[]}"""
        elInicio = inicio("2026-12-22", "15:01", llegada = "REGISTRADA", reportes = ronda)
        abrir()
        app.enPantalla { enviarReporte() }
        app.esperar("que termine el reporte") { app.enPantalla { tarea == null } }
        assertTrue("${app.pantalla}", app.pantalla is Pantalla.Reporte)
        volverALaApp(inicio("2026-12-22", "15:05", llegada = "REGISTRADA"))
        assertTrue("${app.pantalla}", app.pantalla is Pantalla.Reporte)
        volverALaApp(inicio("2026-12-23", "11:20", llegada = "PENDIENTE"))
        assertEquals(Pantalla.Inicio, app.pantalla)
    }

    @Test(timeout = 60_000)
    fun sinSenalTampocoQuedaElResultadoDeUnTurnoQueYaTermino() {
        // La hora del servidor se sigue contando sin señal: el agente llega a una sede sin datos y no
        // debe ver el «Llegada validada» de ayer. Queda «Sin conexión», que reintenta sola.
        abrir()
        app.enPantalla { reportarLlegada() }
        app.esperar("que termine de reportar") { app.enPantalla { tarea == null } }
        val deAyer = app.pantalla as Pantalla.Llegada
        app.enPantalla { alOcultarse() }
        app.servidor.atender = { AppEnLaPc.CAIDO }
        val pantalla = EstadoApp::class.java.getDeclaredMethod("setPantalla", Pantalla::class.java).apply { isAccessible = true }
        app.enPantalla { pantalla.invoke(this, deAyer.copy(turno = deAyer.turno.copy(venceMs = 1L))) }
        app.enPantalla { alVolver() }
        app.esperar("pasar a Sin conexión") { app.pantalla is Pantalla.SinConexion }
    }

    @Test(timeout = 60_000)
    fun siEstaEscribiendoElTurnoNuevoNoLoInterrumpe() {
        // Hallazgos 234 y 244: el cambio de turno no le quita al agente lo que está escribiendo.
        abrir()
        app.enPantalla { abrirOcurrencia() }
        app.enPantalla { escribirOcurrencia("Rompieron la luna de la puerta") }
        volverALaApp(inicio("2026-12-23", "11:20", llegada = "PENDIENTE"))
        assertEquals(Pantalla.Ocurrencia, app.pantalla)
        assertEquals("Rompieron la luna de la puerta", app.enPantalla { borradorTexto })
    }

    @Test
    fun laTarjetaLlegadaValidadaDelInicioTampocoPasaAlTurnoSiguiente() {
        // Si la llegada se validó sola, el inicio muestra otra tarjeta «Llegada validada» hasta que el
        // agente toca «Entendido». Al terminar el envío de ese turno se quita sola.
        val deAyer = ServicioTurno.EstadoEnvio(
            activo = true,
            modo = Textos.Envio.ENVIANDO,
            guardadas = 0,
            intervaloSeg = 120,
            ultimoEnvioMs = null,
            llegada = ResultadoLlegada("DENTRO", "Llegada validada. Buen turno.", null),
        )
        val interno = ServicioTurno::class.java.getDeclaredField("estadoInterno").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val estado = interno.get(null) as MutableStateFlow<ServicioTurno.EstadoEnvio>
        val antes = estado.value
        try {
            estado.value = deAyer
            ServicioTurno().onDestroy()
            assertNull(ServicioTurno.estado.value.llegada)
        } finally {
            estado.value = antes
        }
    }
}
