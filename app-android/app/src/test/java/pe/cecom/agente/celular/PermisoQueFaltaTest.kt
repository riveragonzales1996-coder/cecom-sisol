package pe.cecom.agente.celular

import java.util.concurrent.CountDownLatch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import pe.cecom.agente.AppEnLaPc
import pe.cecom.agente.AppEnLaPc.Companion.APROXIMADA
import pe.cecom.agente.AppEnLaPc.Companion.CAIDO
import pe.cecom.agente.AppEnLaPc.Companion.PRECISA
import pe.cecom.agente.AppEnLaPc.Companion.VERSION
import pe.cecom.agente.AppEnLaPc.Companion.inicio
import pe.cecom.agente.AppEnLaPc.Companion.soltado
import pe.cecom.agente.Pantalla

/**
 * Hallazgo 295: el agente activó la app y aceptó el aviso, pero dejó la ubicación en «Aproximada» o
 * eligió «Solo esta vez». El envío del turno no empezaba y el servidor nunca se enteraba: la consola
 * mostraba «Activa · aceptó» y nadie sabía a quién llamar. Ahora la app manda el estado del celular.
 */
class PermisoQueFaltaTest {

    private val app = AppEnLaPc()

    @After
    fun cerrar() = app.cerrar()

    /** 08:00 de Lima, en pleno turno. */
    private val enTurno = inicio("2026-12-23", "13:00", llegada = "PENDIENTE")

    @Volatile
    private var elInicio = enTurno

    @Volatile
    private var alEnviar: () -> ServidorFalso.Respuesta? = {
        ServidorFalso.Respuesta(200, """{"recibido":{"aceptadas":0,"seguir":true}}""")
    }

    private fun abrir(permisos: Set<String>) {
        app.permisos = permisos
        app.servidor.atender = {
            when (it.ruta.substringAfterLast('/')) {
                "version" -> VERSION
                "inicio" -> elInicio
                "lecturas" -> alEnviar()
                else -> null
            }
        }
        // Como en el celular: abrir y mostrarse es un solo paso, antes de cualquier respuesta.
        app.enPantalla { arrancar(); alVolver() }
        app.esperar("leer el inicio") { app.enPantalla { inicio } != null }
    }

    /** El inicio se vuelve a leer (lo hace la pantalla cada 90 segundos). */
    private fun leerElInicio() {
        val van = app.pedidos("inicio")
        app.enPantalla { refrescar() }
        app.esperar("leer el inicio otra vez") { app.pedidos("inicio") == van + 1 }
        app.unMomento()
    }

    /** Los permisos que se le informaron al servidor, comprobando que no fue ninguna ubicación. */
    private fun informados(): List<String> = synchronized(app.servidor.pedidos) { app.servidor.pedidos.toList() }
        .filter { it.ruta == "/api/app/v1/lecturas" }
        .map {
            assertEquals("Ninguna ubicación (regla 8)", 0, it.json.getJSONArray("lecturas").length())
            it.json.getJSONObject("celular").getString("permiso")
        }

    @Test(timeout = 60_000)
    fun elServidorSeEnteraUnaVezYOtraSiElPermisoCambia() {
        abrir(APROXIMADA)
        app.esperar("avisar al servidor") { informados() == listOf("APROXIMADA") }
        // Sigue igual: el inicio se lee cada 90 segundos y no se repite en cada lectura.
        leerElInicio()
        leerElInicio()
        assertEquals(listOf("APROXIMADA"), informados())
        // Se venció «Solo esta vez»: cambió, y se avisa enseguida.
        app.permisos = emptySet()
        leerElInicio()
        app.esperar("avisar el cambio") { informados() == listOf("APROXIMADA", "NINGUNO") }
    }

    @Test(timeout = 60_000)
    fun mientrasSeEnviaLaPantallaNoSeTraba() {
        val soltar = CountDownLatch(1)
        alEnviar = {
            soltar.soltado()
            null
        }
        abrir(APROXIMADA)
        app.esperar("que el envío esté en curso") { app.pedidos("lecturas") > 0 }
        // Si el envío ocupara el hilo de la pantalla, esto se quedaría esperando.
        assertEquals(Pantalla.Inicio, app.pantalla)
        soltar.countDown()
    }

    @Test(timeout = 60_000)
    fun fueraDelTurnoOSinElAvisoAceptadoNoSeMandaNada() {
        // Regla 8. A las 06:00 de Lima el turno no empieza todavía (falta una hora).
        elInicio = inicio("2026-12-23", "11:00", llegada = "PENDIENTE")
        abrir(APROXIMADA)
        app.unMomento()
        assertEquals(emptyList<String>(), informados())
        // En pleno turno, pero con el aviso de ubicación sin responder.
        elInicio = inicio("2026-12-23", "13:00", llegada = "PENDIENTE", aviso = "PENDIENTE")
        leerElInicio()
        assertEquals(Pantalla.Aviso, app.pantalla)
        assertEquals(emptyList<String>(), informados())
    }

    @Test(timeout = 60_000)
    fun conElPermisoPrecisoNoHaceFaltaAvisar() {
        abrir(PRECISA)
        app.unMomento()
        assertEquals("El estado lo manda el envío del turno", emptyList<String>(), informados())
    }

    @Test(timeout = 60_000)
    fun sinRespuestaDelServidorNoSeGastaElAviso() {
        // Sin señal ese intento se perdería, y el siguiente recién podría salir a los 10 minutos.
        abrir(PRECISA)
        app.permisos = APROXIMADA
        elInicio = CAIDO
        leerElInicio()
        assertEquals(emptyList<String>(), informados())
        elInicio = enTurno
        leerElInicio()
        app.esperar("avisar apenas responde") { informados() == listOf("APROXIMADA") }
    }

    @Test(timeout = 60_000)
    fun siElAvisoNoLlegaSeIntentaEnLaLecturaSiguiente() {
        // Con mala señal el inicio respondía y este envío no: antes se daba por hecho 10 minutos.
        val bien = alEnviar
        alEnviar = { CAIDO }
        abrir(APROXIMADA)
        app.esperar("el primer intento") { app.pedidos("lecturas") == 1 }
        app.unMomento()
        alEnviar = bien
        leerElInicio()
        app.esperar("el segundo intento") { app.pedidos("lecturas") == 2 }
        leerElInicio()
        assertEquals("Ya llegó: no se repite", 2, app.pedidos("lecturas"))
    }
}
