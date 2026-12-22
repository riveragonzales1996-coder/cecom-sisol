package pe.cecom.agente.logica

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pe.cecom.agente.logica.Navegacion.Destino
import pe.cecom.agente.logica.Navegacion.Vista

/**
 * A qué pantalla va la app (auditoría de la app, hallazgos 230, 234, 236 y 242): la emergencia a la
 * vista y sin interrupciones, y los datos al día al volver a la app.
 */
class NavegacionTest {

    private fun tras(actual: Vista, versionVieja: Boolean = false, avisoPendiente: Boolean = false, faltaRevision: Boolean = false) =
        Navegacion.trasLeerInicio(actual, versionVieja, avisoPendiente, faltaRevision)

    @Test
    fun conElAvisoPendienteUnaLecturaNoSacaAlAgenteDeSuEmergencia() {
        // Hallazgo 242: la pantalla de la emergencia pregunta al servidor cada tanto. Con el aviso
        // de ubicación pendiente, esa lectura lo mandaba al texto legal en plena emergencia.
        assertEquals(Destino.LA_MISMA, tras(Vista.EMERGENCIA, avisoPendiente = true))
        assertEquals(Destino.LA_MISMA, tras(Vista.EMERGENCIA_ENVIADA, avisoPendiente = true))
        // Tampoco lo saca la revisión del celular (celular recién activado).
        assertEquals(Destino.LA_MISMA, tras(Vista.EMERGENCIA_ENVIADA, faltaRevision = true))
        assertEquals(Destino.LA_MISMA, tras(Vista.EMERGENCIA, avisoPendiente = true, faltaRevision = true))
        // Fuera de la emergencia, el aviso pendiente se sigue mostrando solo, como siempre.
        assertEquals(Destino.AVISO, tras(Vista.CARGANDO, avisoPendiente = true))
        assertEquals(Destino.AVISO, tras(Vista.INICIO, avisoPendiente = true))
        assertEquals(Destino.AVISO, tras(Vista.OCURRENCIA, avisoPendiente = true))
        assertEquals(Destino.AVISO, tras(Vista.REPORTE, avisoPendiente = true, faltaRevision = true))
    }

    @Test
    fun loDemasQuedaComoEstaba() {
        // Una versión que el servidor ya no acepta va primero, siempre.
        assertEquals(Destino.ACTUALIZAR, tras(Vista.INICIO, versionVieja = true))
        assertEquals(Destino.ACTUALIZAR, tras(Vista.EMERGENCIA_ENVIADA, versionVieja = true, avisoPendiente = true))
        // Recién activado, o sin haber pasado por la revisión del celular.
        assertEquals(Destino.REVISION, tras(Vista.ACTIVAR, faltaRevision = true))
        assertEquals(Destino.REVISION, tras(Vista.CARGANDO, faltaRevision = true))
        // Lo que el agente está haciendo o leyendo no se interrumpe.
        for (v in listOf(
            Vista.AVISO, Vista.REVISION, Vista.OCURRENCIA, Vista.LLEGADA, Vista.EQUIPOS, Vista.REPORTE,
            Vista.NO_ASISTIRE, Vista.SEMANA, Vista.HORAS, Vista.EMERGENCIA, Vista.EMERGENCIA_ENVIADA,
        )) {
            assertEquals("$v", Destino.LA_MISMA, tras(v))
        }
        // Desde las demás, al inicio.
        for (v in listOf(Vista.CARGANDO, Vista.SIN_CONEXION, Vista.ACTIVAR, Vista.ACTUALIZAR, Vista.INICIO, Vista.SERVIDOR)) {
            assertEquals("$v", Destino.INICIO, tras(v))
        }
    }

    @Test
    fun sinConexionNoSacaAlAgenteDeSuEmergencia() {
        // Hallazgo 230: la emergencia enviada desde «Sin conexión» no tiene los datos del inicio. Al
        // terminar de enviarla se leen, y si esa lectura fallaba la pantalla «Recibida» desaparecía.
        assertFalse(Navegacion.pasaASinConexion(Vista.EMERGENCIA_ENVIADA, silencioso = true))
        assertFalse(Navegacion.pasaASinConexion(Vista.EMERGENCIA, silencioso = true))
        assertFalse(Navegacion.pasaASinConexion(Vista.EMERGENCIA_ENVIADA, silencioso = false))
        // Al abrir la app sin señal, sí: es la pantalla que toca.
        assertTrue(Navegacion.pasaASinConexion(Vista.CARGANDO, silencioso = false))
        assertTrue(Navegacion.pasaASinConexion(Vista.CARGANDO, silencioso = true))
        assertTrue(Navegacion.pasaASinConexion(Vista.ACTIVAR, silencioso = false))
        // Hallazgo 234: una lectura que la app hizo sola no le quita al agente lo que escribe o lee.
        assertFalse(Navegacion.pasaASinConexion(Vista.OCURRENCIA, silencioso = true))
        assertFalse(Navegacion.pasaASinConexion(Vista.NO_ASISTIRE, silencioso = true))
        assertFalse(Navegacion.pasaASinConexion(Vista.REPORTE, silencioso = true))
        // Si él tocó el botón, se le dice.
        assertTrue(Navegacion.pasaASinConexion(Vista.INICIO, silencioso = false))
    }

    @Test
    fun enSinConexionHayBotonDeEmergenciaSiElCelularEstaRegistrado() {
        // Hallazgo 230: antes esa pantalla solo tenía «Reintentar».
        assertTrue(Navegacion.emergenciaSinConexion(tieneRegistro = true, hayServidor = true))
        // Sin registro (nunca se activó) o sin servidor no hay a quién enviarla: no se ofrece un
        // botón que no haría nada.
        assertFalse(Navegacion.emergenciaSinConexion(tieneRegistro = false, hayServidor = true))
        assertFalse(Navegacion.emergenciaSinConexion(tieneRegistro = true, hayServidor = false))
    }

    @Test
    fun cancelarLaEmergenciaConElAvisoPendienteVuelveAlAviso() {
        // Hallazgo 242: «Cancelar» y «Volver al inicio» no sirven para saltarse el aviso.
        assertEquals(Vista.AVISO, Navegacion.alVolverAlInicio(hayDatos = true, avisoPendiente = true))
        assertEquals(Vista.INICIO, Navegacion.alVolverAlInicio(hayDatos = true, avisoPendiente = false))
        // Hallazgo 230: desde la emergencia abierta en «Sin conexión» no hay datos: se leen de nuevo.
        assertEquals(Vista.CARGANDO, Navegacion.alVolverAlInicio(hayDatos = false, avisoPendiente = false))
    }

    @Test
    fun alVolverALaAppSeLeeElInicioTambienEnLasPantallasDeResultado() {
        // Hallazgo 234: el agente deja la app en «Reporte» y la abre al turno siguiente. Antes no se
        // leía nada (solo en el inicio) y el envío de su ubicación no empezaba.
        for (v in listOf(
            Vista.REPORTE, Vista.LLEGADA, Vista.SEMANA, Vista.HORAS, Vista.EQUIPOS, Vista.NO_ASISTIRE,
            Vista.OCURRENCIA, Vista.EMERGENCIA, Vista.EMERGENCIA_ENVIADA, Vista.AVISO, Vista.REVISION, Vista.INICIO,
        )) {
            assertTrue("$v", Navegacion.leerAlVolver(v, hayDatos = true, ocupado = false))
        }
        // Donde todavía no hay datos o la app ya los está leyendo, no.
        for (v in listOf(Vista.SERVIDOR, Vista.CARGANDO, Vista.SIN_CONEXION, Vista.ACTIVAR, Vista.ACTUALIZAR)) {
            assertFalse("$v", Navegacion.leerAlVolver(v, hayDatos = true, ocupado = false))
        }
        // Con una acción del agente en curso (esa ya lee al terminar) o sin datos, tampoco.
        assertFalse(Navegacion.leerAlVolver(Vista.REPORTE, hayDatos = true, ocupado = true))
        assertFalse(Navegacion.leerAlVolver(Vista.REPORTE, hayDatos = false, ocupado = false))
    }

    @Test
    fun volverAlInicioYVolverALaAppLeenElInicioDeVerdad() {
        // Hallazgo 234: las reglas de arriba no sirven si la app no las usa. «Volver al inicio»
        // mostraba lo último que tenía sin leer nada, y al volver a la app solo se leía en el inicio.
        val rutas = listOf("src/main/", "app/src/main/", "app-android/app/src/main/").map { it + "java/pe/cecom/agente/EstadoApp.kt" }
        val estado = (rutas.map { File(it) }.firstOrNull { it.isFile } ?: throw AssertionError("No se encontró EstadoApp.kt")).readText()
        val irAlInicio = estado.substring(estado.indexOf("fun irAlInicio()"), estado.indexOf("fun salir()"))
        assertTrue(irAlInicio.contains("if (inicio == null) arrancar() else refrescar()"))
        val alVolver = estado.substring(estado.indexOf("    fun alVolver()"), estado.indexOf("fun cerrarMensaje()"))
        assertTrue(alVolver.contains("Navegacion.leerAlVolver(vista(pantalla), hayDatos = inicio != null, ocupado = ocupado)"))
        assertTrue(alVolver.contains("cargarInicio(trasActivar = false, silencioso = true)"))
    }

    @Test
    fun elMensajeDeLaSubidaDeFondoNoTapaOtroNiApareceSobreLaEmergencia() {
        // Hallazgo 236: la subida de la ocurrencia ya no deja la app «ocupada»; su mensaje llega
        // cuando termina, y mientras tanto el agente pudo hacer otra cosa.
        assertTrue(Navegacion.mensajeDeFondo(hayOtroALaVista = false, actual = Vista.INICIO))
        assertTrue(Navegacion.mensajeDeFondo(hayOtroALaVista = false, actual = Vista.REPORTE))
        assertFalse(Navegacion.mensajeDeFondo(hayOtroALaVista = true, actual = Vista.INICIO))
        assertFalse(Navegacion.mensajeDeFondo(hayOtroALaVista = false, actual = Vista.EMERGENCIA))
        assertFalse(Navegacion.mensajeDeFondo(hayOtroALaVista = false, actual = Vista.EMERGENCIA_ENVIADA))
    }
}
