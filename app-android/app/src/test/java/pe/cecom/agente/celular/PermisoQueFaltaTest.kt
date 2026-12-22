package pe.cecom.agente.celular

import android.Manifest
import android.content.ContextWrapper
import android.content.pm.PackageManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pe.cecom.agente.celular.CodigoDeLaApp.archivo
import pe.cecom.agente.celular.CodigoDeLaApp.bloque
import pe.cecom.agente.celular.CodigoDeLaApp.enUnaLinea
import pe.cecom.agente.celular.CodigoDeLaApp.funcion
import pe.cecom.agente.celular.CodigoDeLaApp.llamadas

/**
 * Hallazgo 295: el agente activó la app y aceptó el aviso, pero dejó la ubicación en «Aproximada» o
 * eligió «Solo esta vez». El envío del turno no empezaba y el servidor nunca se enteraba: la consola
 * mostraba «Activa · aceptó» y nadie sabía a quién llamar. Ahora la app manda el estado del celular.
 */
class PermisoQueFaltaTest {

    private val servidor = ServidorFalso().apply {
        atender = { ServidorFalso.Respuesta(200, """{"recibido":{"aceptadas":0,"seguir":true}}""") }
    }

    @After
    fun terminar() = servidor.cerrar()

    /** Un celular con esos permisos concedidos y ninguno más. */
    private class CelularConPermisos(private vararg val dados: String) : ContextWrapper(null) {
        override fun checkPermission(permission: String, pid: Int, uid: Int): Int =
            if (permission in dados) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
    }

    private fun loQueLlega(vararg permisos: String): ServidorFalso.Pedido {
        servidor.pedidos.clear()
        val salida = EnvioDeUbicaciones.enviar(CelularConPermisos(*permisos), ColaDeMentira(), servidor.base, "secreto")
        assertTrue("$salida", salida is EnvioDeUbicaciones.Salida.Bien)
        return servidor.pedidos.single()
    }

    @Test(timeout = 60_000)
    fun conLaColaVaciaLlegaSoloElEstadoYDiceQuePermisoFalta() {
        for ((permisos, esperado) in listOf(
            emptyArray<String>() to "NINGUNO",
            arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION) to "APROXIMADA",
            arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION) to "PRECISA",
        )) {
            val pedido = loQueLlega(*permisos)
            assertEquals("/api/app/v1/lecturas", pedido.ruta)
            assertEquals("Ninguna ubicación", 0, pedido.json.getJSONArray("lecturas").length())
            assertEquals(esperado, pedido.json.getJSONObject("celular").getString("permiso"))
        }
    }

    // La pantalla no se puede ejecutar en la PC: se mira que el código lo mande cuando toca.
    @Test
    fun sinElPermisoLaAppSeLoDiceAlServidorSoloEnElTurnoYConElAvisoAceptado() {
        val estado = archivo("EstadoApp.kt")
        val revisar = funcion(estado, "private fun revisarTurno(")
        val sinPermiso = bloque(revisar, "if (!Celular.tienePrecisa(contexto)) {")
        assertTrue(sinPermiso.indexOf("avisarQueFaltaElPermiso()") in 0 until sinPermiso.indexOf("return"))
        assertEquals("Solo desde ahí", 1, llamadas(estado, "avisarQueFaltaElPermiso"))
        // Antes de llegar ahí ya se salió si no aceptó el aviso o si no está en su turno (regla 8).
        val antes = revisar.substringBefore(sinPermiso)
        val fueraDelTurno = bloque(antes, "if (!turnoActivo()) {")
        assertTrue(fueraDelTurno.contains("return"))
        val respuestas = enUnaLinea(bloque(antes, "when (datos.aviso?.respuesta) {"))
        assertTrue(respuestas, respuestas.startsWith("when (datos.aviso?.respuesta) { \"ACEPTO\" -> Unit \"NO_ACEPTO\" -> {"))
        assertEquals("Las otras dos respuestas salen", 2, Regex("""\breturn\b""").findAll(respuestas).count())
    }

    @Test
    fun soloMandaElEstadoSinTomarUbicacionYFueraDelHiloDeLaPantalla() {
        val avisar = enUnaLinea(funcion(archivo("EstadoApp.kt"), "private fun avisarQueFaltaElPermiso() {"))
        // Primero el tope de los 10 minutos, y se anota antes de enviar: dos seguidos no salen.
        val tope = avisar.indexOf("if (!Envios.tocaAvisarPermiso(permiso, permisoAvisado, ahora - permisoAvisadoMs)) return")
        val anota = avisar.indexOf("permisoAvisado = permiso permisoAvisadoMs = ahora")
        val hilo = avisar.indexOf("withContext(Dispatchers.IO) {")
        val envia = avisar.indexOf("EnvioDeUbicaciones.enviar(contexto, ColaUbicaciones.de(contexto), base, it.secreto)")
        assertTrue("$tope $anota $hilo $envia", tope in 0 until anota && anota < hilo && hilo < envia)
        // Regla 8: no toma ninguna ubicación, no agrega nada a la cola ni arranca el envío del turno.
        for (prohibido in listOf("UbicacionDe", "LocationManager", "agregar(", "ServicioTurno")) {
            assertFalse(prohibido, avisar.replace("EnvioDeUbicaciones", "").replace("ColaUbicaciones", "").contains(prohibido))
        }
    }

    @Test
    fun sinRespuestaDelServidorNoSeGastaElAviso() {
        // Sin señal ese intento se perdería, y el siguiente recién podría salir a los 10 minutos: quien
        // abría la app sin señal y otra vez al rato, ya con señal, seguía sin aparecer.
        val sinRespuesta = funcion(archivo("EstadoApp.kt"), "private fun empezarConLoQueSeSabe(")
        assertTrue(sinRespuesta.contains("if (empieza && Celular.tienePrecisa(contexto)) revisarTurno(avisar = false)"))
    }
}
