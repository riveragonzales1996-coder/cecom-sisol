package pe.cecom.agente

import java.util.concurrent.CountDownLatch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import pe.cecom.agente.AppEnLaPc.Companion.CAIDO
import pe.cecom.agente.AppEnLaPc.Companion.VERSION
import pe.cecom.agente.AppEnLaPc.Companion.inicio
import pe.cecom.agente.AppEnLaPc.Companion.soltado
import pe.cecom.agente.celular.CodigoDeLaApp.archivo
import pe.cecom.agente.celular.CodigoDeLaApp.bloque
import pe.cecom.agente.celular.CodigoDeLaApp.enUnaLinea
import pe.cecom.agente.celular.CodigoDeLaApp.funcion
import pe.cecom.agente.celular.ServidorFalso.Respuesta
import pe.cecom.agente.datos.BorradorGuardado
import pe.cecom.agente.datos.Pendientes
import pe.cecom.agente.logica.Navegacion

/**
 * Hallazgo 294: el agente abría la app sin señal, veía «Sin conexión» y guardaba el celular. La señal
 * volvía, pero la app seguía ahí, sin botón de llegada ni envío, hasta que tocara «Reintentar».
 */
class SinConexionReintentaTest {

    @get:Rule
    val carpeta = TemporaryFolder()

    private var app = AppEnLaPc()

    @After
    fun cerrar() = app.cerrar()

    /** El primer pedido («version») se queda esperando, como con mala señal, hasta que la prueba lo suelte. */
    private fun conMalaSenal(soltar: CountDownLatch, version: Respuesta = VERSION, inicio: Respuesta = hoy) {
        app.servidor.pedidos.clear()
        app.servidor.atender = {
            if (it.ruta.endsWith("/version")) {
                soltar.soltado()
                version
            } else {
                inicio
            }
        }
    }

    private val hoy = inicio("2026-12-23", "11:20", llegada = "PENDIENTE")

    private fun abrirSinConexion() {
        app.servidor.atender = { CAIDO }
        // Como en el celular: abrir y mostrarse es un solo paso, antes de cualquier respuesta.
        app.enPantalla { arrancar(); alVolver() }
        app.esperar("«Sin conexión»") { app.pantalla is Pantalla.SinConexion }
        assertEquals("Al abrir, una sola lectura", 1, app.pedidos("version"))
    }

    @Test(timeout = 60_000)
    fun alVolverALaAppReintentaSolaYEnSilencio() {
        abrirSinConexion()
        app.enPantalla { alOcultarse() }
        val soltar = CountDownLatch(1)
        conMalaSenal(soltar)
        app.enPantalla { alVolver() }
        app.esperar("el reintento") { app.pedidos("version") == 1 }
        // Mientras no hay respuesta, sigue a la vista con su botón EMERGENCIA (nada de «Cargando»).
        assertTrue("${app.pantalla}", app.pantalla is Pantalla.SinConexion)
        assertTrue(app.enPantalla { emergenciaSinConexion() })
        soltar.countDown()
        app.esperar("llegar al inicio") { app.pantalla == Pantalla.Inicio }
        assertTrue("«Reportar mi llegada» a la vista", app.enPantalla { llegadaTemprana() })
    }

    @Test(timeout = 60_000)
    fun nuncaHayDosLecturasALaVezNiConElBotonReintentar() {
        abrirSinConexion()
        val soltar = CountDownLatch(1)
        conMalaSenal(soltar)
        app.enPantalla { reintentarSola() }
        app.esperar("el primer intento") { app.pedidos("version") == 1 }
        // El reloj de los 30 segundos, volver a la app y el botón, todo mientras espera respuesta.
        app.enPantalla { reintentarSola() }
        app.enPantalla { alVolver() }
        app.enPantalla { arrancar() }
        app.unMomento()
        assertEquals(1, app.pedidos("version"))
        soltar.countDown()
        app.esperar("llegar al inicio") { app.pantalla == Pantalla.Inicio }
        assertEquals("Vale el intento que ya estaba en curso", listOf(1, 1), listOf(app.pedidos("version"), app.pedidos("inicio")))
    }

    @Test(timeout = 60_000)
    fun siTocoReintentarYEseIntentoFallaNoSeQuedaEnCargando() {
        abrirSinConexion()
        val soltar = CountDownLatch(1)
        conMalaSenal(soltar, inicio = CAIDO)
        app.enPantalla { reintentarSola() }
        app.esperar("el intento") { app.pedidos("version") == 1 }
        app.enPantalla { arrancar() }
        assertEquals(Pantalla.Cargando, app.pantalla)
        soltar.countDown()
        app.esperar("volver a «Sin conexión»") { app.pantalla is Pantalla.SinConexion }
        // Y el siguiente intento sale: el anterior ya terminó.
        app.servidor.atender = { if (it.ruta.endsWith("/version")) VERSION else hoy }
        app.enPantalla { reintentarSola() }
        app.esperar("llegar al inicio") { app.pantalla == Pantalla.Inicio }
    }

    @Test(timeout = 60_000)
    fun conLaAppOcultaNoReintenta() {
        abrirSinConexion()
        app.enPantalla { alOcultarse() }
        // El intento de «volver a la app» puede seguir en camino: se espera a que termine.
        val conectando = EstadoApp::class.java.getDeclaredField("conectando").apply { isAccessible = true }
        app.esperar("que no quede ningún intento") { app.enPantalla { !conectando.getBoolean(this) } }
        app.servidor.pedidos.clear()
        app.enPantalla { reintentarSola() }
        app.unMomento()
        assertEquals(emptyList<String>(), app.servidor.rutas())
    }

    @Test(timeout = 60_000)
    fun elReintentoNoSacaAlAgenteDeSuEmergencia() {
        abrirSinConexion()
        val soltar = CountDownLatch(1)
        conMalaSenal(soltar, version = CAIDO)
        app.enPantalla { reintentarSola() }
        app.esperar("el intento") { app.pedidos("version") == 1 }
        app.enPantalla { abrirEmergencia() }
        soltar.countDown()
        app.unMomento()
        assertEquals(Pantalla.Emergencia, app.pantalla)
    }

    @Test(timeout = 60_000)
    fun laOcurrenciaAMedioEscribirTambienSeRetomaDesdeSinConexion() {
        // Hallazgo 244: Android cerró la app con la cámara delante y al abrirla no había señal.
        app.cerrar()
        app = AppEnLaPc(carpeta.root)
        val anotada = BorradorGuardado("0b9c1e2a-1111-4c3a-9a6e-1234567890ab", "Puerta forzada", null, System.currentTimeMillis())
        app.almacen.borradorOcurrencia = Pendientes.borradorAJson(anotada)
        abrirSinConexion()
        app.servidor.atender = { if (it.ruta.endsWith("/version")) VERSION else hoy }
        app.enPantalla { reintentarSola() }
        app.esperar("retomar la ocurrencia") { app.pantalla == Pantalla.Ocurrencia }
        assertEquals("Puerta forzada", app.enPantalla { borradorTexto })
    }

    @Test
    fun laPantallaReintentaCada30Segundos() {
        // La pantalla no se puede dibujar en la PC: se mira que su reloj llame al reintento.
        assertEquals(30_000L, Navegacion.REINTENTO_SIN_CONEXION_MS)
        val pantalla = funcion(archivo("ui/Pantallas.kt"), "private fun PantallaSinConexion(estado: EstadoApp, mensaje: String) {")
        assertEquals(
            "LaunchedEffect(Unit) { while (true) { delay(Navegacion.REINTENTO_SIN_CONEXION_MS) estado.reintentarSola() } }",
            enUnaLinea(bloque(pantalla, "LaunchedEffect(Unit) {")),
        )
    }
}
