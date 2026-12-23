package pe.cecom.agente.logica

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pe.cecom.agente.logica.Navegacion.Destino
import pe.cecom.agente.logica.Navegacion.Vista

/**
 * A qué pantalla va la app (auditoría de la app, hallazgos 230, 234, 236, 242, 293 y 294): la
 * emergencia a la vista y sin interrupciones, y los datos al día al volver a la app.
 */
class NavegacionTest {

    private fun tras(
        actual: Vista,
        versionVieja: Boolean = false,
        avisoPendiente: Boolean = false,
        faltaRevision: Boolean = false,
        resultadoViejo: Boolean = false,
    ) = Navegacion.trasLeerInicio(actual, versionVieja, avisoPendiente, faltaRevision, resultadoViejo)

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
    fun elResultadoDeOtroTurnoNoTapaElBotonDeHoy() {
        // Hallazgo 293: el «Llegada validada» de ayer seguía a la vista y el agente creía que ya marcó.
        val claveHoy = "2026-12-23|DIURNO"
        val ayer = Navegacion.DelTurno("2026-12-22|DIURNO", venceMs = null)
        val hoy = Navegacion.DelTurno(claveHoy, venceMs = 2_000)
        val sinTurno = Navegacion.DelTurno(null, null)
        for (v in Vista.entries) {
            val esResultado = v == Vista.LLEGADA || v == Vista.REPORTE
            // Del mismo turno (o sin turno antes y ahora), se queda.
            assertFalse("$v", Navegacion.resultadoDeOtroTurno(v, hoy, claveHoy, 1_999, ocupado = false))
            assertFalse("$v", Navegacion.resultadoDeOtroTurno(v, sinTurno, null, 1_999, ocupado = false))
            // Con una acción del agente en curso, también: ese resultado acaba de salir.
            assertFalse("$v", Navegacion.resultadoDeOtroTurno(v, ayer, claveHoy, 1_999, ocupado = true))
            // De otro turno, o si ya no tiene ninguno: solo se quitan esas dos pantallas. Donde el
            // agente escribe o lee otra cosa no cambia nada (hallazgos 234 y 244).
            assertEquals("$v", esResultado, Navegacion.resultadoDeOtroTurno(v, ayer, claveHoy, 1_999, ocupado = false))
            assertEquals("$v", esResultado, Navegacion.resultadoDeOtroTurno(v, ayer, null, 1_999, ocupado = false))
            // Con la hora de fin cumplida es viejo aunque la clave sea la misma: en un doble turno la app
            // ya ve como suyo el próximo turno. Se sabe también sin señal.
            assertEquals("$v", esResultado, Navegacion.resultadoDeOtroTurno(v, hoy, claveHoy, 2_000, ocupado = false))
            assertEquals("$v", esResultado, Navegacion.resultadoVencido(v, hoy, 2_000, ocupado = false))
            assertFalse("$v", Navegacion.resultadoVencido(v, hoy, 1_999, ocupado = false))
            assertFalse("$v", Navegacion.resultadoVencido(v, hoy, 2_000, ocupado = true))
            assertFalse("$v", Navegacion.resultadoVencido(v, sinTurno, 2_000, ocupado = false))
        }
        // Vale hasta el fin más cercano que todavía no pasó (0 = no se conoce).
        assertEquals(5_000L, Navegacion.vence(listOf(5_000L, 9_000L), 1_000))
        assertEquals(9_000L, Navegacion.vence(listOf(5_000L, 9_000L), 5_000))
        assertEquals(9_000L, Navegacion.vence(listOf(0L, 9_000L), 1_000))
        assertEquals(null, Navegacion.vence(listOf(0L, 500L), 1_000))
        assertEquals(Destino.INICIO, tras(Vista.LLEGADA, resultadoViejo = true))
        assertEquals(Destino.INICIO, tras(Vista.REPORTE, resultadoViejo = true))
        // Lo que va antes del inicio sigue yendo antes.
        assertEquals(Destino.ACTUALIZAR, tras(Vista.LLEGADA, versionVieja = true, resultadoViejo = true))
        assertEquals(Destino.AVISO, tras(Vista.LLEGADA, avisoPendiente = true, resultadoViejo = true))
    }

    @Test
    fun soloSinConexionReintentaSolaYConLaAppALaVista() {
        // Hallazgo 294: antes esperaba a que el agente tocara «Reintentar».
        for (v in Vista.entries) {
            assertEquals("$v", v == Vista.SIN_CONEXION, Navegacion.reintentaSola(v, aLaVista = true, ocupado = false, conectando = false))
        }
        assertFalse("Oculta, no", Navegacion.reintentaSola(Vista.SIN_CONEXION, aLaVista = false, ocupado = false, conectando = false))
        assertFalse("Con una acción en curso, no", Navegacion.reintentaSola(Vista.SIN_CONEXION, aLaVista = true, ocupado = true, conectando = false))
        assertFalse("Dos a la vez, no", Navegacion.reintentaSola(Vista.SIN_CONEXION, aLaVista = true, ocupado = false, conectando = true))
        // Lo que trae ese intento solo cambia la pantalla si la app sigue abriéndose.
        for (v in Vista.entries) {
            assertEquals("$v", v == Vista.CARGANDO || v == Vista.SIN_CONEXION, Navegacion.abriendo(v))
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
    fun tocarUnAvisoDesdeUnResultadoLlevaAlInicio() {
        // Segunda revisión de la auditoría: con «singleTop» (hallazgos 229 y 249) tocar la alarma de
        // la ronda ya no reiniciaba la app, y quien la había dejado en «Reporte registrado · Listo»
        // volvía a ver eso, con la alarma callada y sin el botón «Enviar mi reporte».
        for (v in listOf(Vista.REPORTE, Vista.LLEGADA, Vista.SEMANA, Vista.HORAS)) {
            assertEquals("$v", Navegacion.AlTocarAviso.IR_AL_INICIO, Navegacion.alTocarAviso(v, ocupado = false))
        }
        // En «Sin conexión» el toque vuelve a intentar, como antes.
        assertEquals(Navegacion.AlTocarAviso.REINTENTAR, Navegacion.alTocarAviso(Vista.SIN_CONEXION, ocupado = false))
        // Lo que el agente escribe, su emergencia, el aviso de ubicación y la revisión se quedan
        // como están (es lo que pedían los hallazgos 229 y 249), y donde no hay nada que hacer, igual.
        val seQuedan = listOf(
            Vista.OCURRENCIA, Vista.NO_ASISTIRE, Vista.EQUIPOS, Vista.EMERGENCIA, Vista.EMERGENCIA_ENVIADA,
            Vista.AVISO, Vista.REVISION, Vista.INICIO, Vista.CARGANDO, Vista.SERVIDOR, Vista.ACTIVAR, Vista.ACTUALIZAR,
        )
        for (v in seQuedan) {
            assertEquals("$v", Navegacion.AlTocarAviso.NADA, Navegacion.alTocarAviso(v, ocupado = false))
        }
        // Ninguna pantalla quedó sin decidir: si se agrega una, hay que ponerla en esta prueba.
        assertEquals(Vista.entries.size, 4 + 1 + seQuedan.size)
        // Con una acción del agente en curso no se le cambia la pantalla a medias.
        for (v in Vista.entries) {
            assertEquals("$v", Navegacion.AlTocarAviso.NADA, Navegacion.alTocarAviso(v, ocupado = true))
        }
    }

    @Test
    fun elToqueDelAvisoLlegaDeVerdadALaRegla() {
        // La regla de arriba no sirve si la app no la usa: Android entrega el toque en onNewIntent
        // (la pantalla ya no se reinicia), y de ahí va a la regla.
        val carpetas = listOf("src/main/", "app/src/main/", "app-android/app/src/main/").map { it + "java/pe/cecom/agente/" }
        fun fuente(nombre: String) =
            (carpetas.map { File(it + nombre) }.firstOrNull { it.isFile } ?: throw AssertionError("No se encontró $nombre")).readText()
        val pantalla = fuente("MainActivity.kt")
        val alTocar = pantalla.substring(pantalla.indexOf("override fun onNewIntent("), pantalla.indexOf("override fun onResume()"))
        assertTrue(alTocar.contains("super.onNewIntent(intent)"))
        assertTrue(alTocar.contains("estado.alTocarAviso()"))
        val estado = fuente("EstadoApp.kt")
        val regla = estado.substring(estado.indexOf("    fun alTocarAviso()"), estado.indexOf("fun cerrarMensaje()"))
        assertTrue(regla.contains("Navegacion.alTocarAviso(vista(pantalla), ocupado)"))
        assertTrue(regla.contains("Navegacion.AlTocarAviso.IR_AL_INICIO -> irAlInicio()"))
        assertTrue(regla.contains("Navegacion.AlTocarAviso.REINTENTAR -> arrancar()"))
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
