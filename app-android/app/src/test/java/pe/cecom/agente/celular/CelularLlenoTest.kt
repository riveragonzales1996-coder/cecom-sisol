package pe.cecom.agente.celular

import android.database.sqlite.SQLiteFullException
import kotlin.coroutines.cancellation.CancellationException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import pe.cecom.agente.datos.ColaDeEnvio
import pe.cecom.agente.datos.RespuestaEnvio
import pe.cecom.agente.datos.siLaBaseDeja
import pe.cecom.agente.logica.Cola
import pe.cecom.agente.logica.Pendiente
import pe.cecom.agente.logica.Textos

/**
 * Hallazgo 287: con el almacenamiento del celular lleno, el error al guardar la ubicación cortaba la
 * vuelta antes de enviar: no salía nada, ni lo que ya estaba en la cola, y el aviso seguía diciendo
 * que la ubicación se enviaba.
 */
class CelularLlenoTest {

    private val celular = CelularDePrueba()
    private val servidor = ServidorFalso()

    @After
    fun terminar() = servidor.cerrar()

    /** Una cola que se deja leer pero no borrar, como la base del celular con el disco lleno. */
    private class ColaLlena(private val guardadas: List<Pendiente>) : ColaDeEnvio {
        override fun todas(): List<Pendiente> = guardadas
        override fun quitar(uuids: Collection<String>): Unit = throw SQLiteFullException("disco lleno")
    }

    private fun ubicaciones(cuantas: Int, haceMs: Long = 60_000) = ColaLlena(
        List(cuantas) { i ->
            Pendiente(
                uuid = "u-$i",
                latitud = -12.0464,
                longitud = -77.0428,
                precision = 9.5,
                bateria = 80,
                horaCelularMs = System.currentTimeMillis() - haceMs,
                relojInternoMs = -haceMs,
                arranque = 0,
                secuencia = i + 1,
                simulada = false,
                proveedor = "gps",
            )
        },
    )

    private val respuestas = mutableListOf<RespuestaEnvio>()

    private fun enviar(cola: ColaDeEnvio) =
        EnvioDeUbicaciones.enviar(celular, cola, servidor.base, "secreto") { respuestas.add(it) }

    @Test(timeout = 60_000)
    fun loQueYaEstabaEnLaColaSaleYLaRespuestaDelServidorSeAtiende() {
        servidor.atender = { ServidorFalso.Respuesta(200, """{"recibido":{"aceptadas":2,"seguir":false}}""") }
        val salida = enviar(ubicaciones(2))
        assertEquals(2, servidor.pedidos.single().json.getJSONArray("lecturas").length())
        // Antes el error al borrar lo enviado salía de aquí, y lo que dijo el servidor se perdía.
        assertFalse((salida as EnvioDeUbicaciones.Salida.Bien).respuesta.recibido.seguir)
        assertEquals("Quien llama también se entera", 1, respuestas.size)
    }

    @Test(timeout = 60_000)
    fun siNoSePuedeBorrarLoEnviadoElMismoLoteNoSeRepiteEnLaMismaVuelta() {
        servidor.atender = { ServidorFalso.Respuesta(200, """{"recibido":{"aceptadas":50,"seguir":true}}""") }
        assertTrue(enviar(ubicaciones(Cola.MAXIMO_POR_ENVIO + 10)) is EnvioDeUbicaciones.Salida.Bien)
        assertEquals("El lote siguiente sería otra vez el mismo", 1, servidor.pedidos.size)
    }

    @Test(timeout = 60_000)
    fun siElServidorNoAceptaElLoteYNoSePuedeBorrarLaVueltaTambienSigue() {
        servidor.atender = { ServidorFalso.Respuesta(400, """{"codigo":"DATOS_INVALIDOS"}""") }
        assertEquals(EnvioDeUbicaciones.Salida.SinSenal, enviar(ubicaciones(2)))
        assertEquals(1, servidor.pedidos.size)
    }

    @Test(timeout = 60_000)
    fun fueraDelTurnoUnaVencidaQueNoSeDejaBorrarNoCortaElEnvio() {
        // Antes el error de la limpieza salía de aquí: ni el resto de la cola ni los reportes salían.
        servidor.atender = { ServidorFalso.Respuesta(200, "{\"recibido\":{\"aceptadas\":0,\"seguir\":false}}") }
        val vencida = ubicaciones(1, haceMs = 25L * 60 * 60 * 1000)
        assertTrue(EnvioDeUbicaciones.enviarFueraDelTurno(celular, vencida, servidor.base, "secreto", turnoActivo = { false }))
        assertEquals(1, servidor.pedidos.size)
    }

    @Test
    fun siLaBaseNoDejaBorrarTodoSeBorraSuArchivo() {
        // Regla 8: el agente no aceptó el aviso o quitó su cuenta. El envío se detiene igual.
        val vaciar = CodigoDeLaApp.enUnaLinea(CodigoDeLaApp.funcion(CodigoDeLaApp.archivo("datos/ColaUbicaciones.kt"), "fun vaciar("))
        assertTrue(vaciar, vaciar.contains("if (siLaBaseDeja { writableDatabase.delete(\"pendiente\", null, null) }) return"))
        assertTrue(vaciar, vaciar.indexOf("close()") in 0 until vaciar.indexOf("SQLiteDatabase.deleteDatabase(archivo)"))
        val borrar = CodigoDeLaApp.funcion(CodigoDeLaApp.archivo("celular/ServicioTurno.kt"), "fun detenerYBorrar(")
        assertTrue(borrar.indexOf("cola.vaciar()") in 0 until borrar.indexOf("c.stopService("))
    }

    @Test
    fun siLaBaseNoSeDejaLeerNoSeCierraLaPantallaNiSeCortaLaVuelta() {
        val cola = CodigoDeLaApp.archivo("datos/ColaUbicaciones.kt")
        for (lectura in listOf("override fun todas(", "fun cuantas(")) {
            val funcion = CodigoDeLaApp.funcion(cola, lectura)
            val protegido = CodigoDeLaApp.bloque(funcion, "siLaBaseDeja {")
            assertEquals("$lectura lee la base protegida", 1, Regex("readableDatabase").findAll(protegido).count())
            assertEquals(1, Regex("readableDatabase").findAll(funcion).count())
        }
        assertEquals("Nadie más lee la base", 2, Regex("readableDatabase").findAll(cola).count())
    }

    @Test
    fun soloSeAtrapanLosErroresDeLaBase() {
        assertTrue(siLaBaseDeja { })
        assertFalse(siLaBaseDeja { throw SQLiteFullException("disco lleno") })
        // Lo demás sale igual que antes: por ejemplo, que el servicio se esté cerrando.
        assertThrows(CancellationException::class.java) { siLaBaseDeja { throw CancellationException() } }
        assertThrows(IllegalStateException::class.java) { siLaBaseDeja { throw IllegalStateException() } }
    }

    @Test
    fun elAvisoLeDiceAlAgenteQueLibereEspacio() {
        val texto = Textos.envio(Textos.Envio.SIN_ESPACIO, 3, 120)
        assertEquals("No se pudo guardar tu ubicación: libera espacio en el celular", texto)
        // Ningún otro modo dice lo mismo, y este nunca dice que la ubicación se envía.
        assertEquals(1, Textos.Envio.entries.count { Textos.envio(it, 3, 120) == texto })
        assertFalse(texto.contains("se envía"))
    }

    // El servicio no se puede ejecutar en la PC: se mira que la vuelta siga después de no poder guardar.
    @Test
    fun siNoSePuedeGuardarLaVueltaSigueHastaElEnvioYElAviso() {
        val servicio = CodigoDeLaApp.archivo("celular/ServicioTurno.kt")
        val vuelta = CodigoDeLaApp.funcion(servicio, "private suspend fun vuelta(")
        val guardado = CodigoDeLaApp.bloque(vuelta, "seGuardo = siLaBaseDeja {")
        assertEquals("Todo lo que se guarda va protegido", CodigoDeLaApp.llamadas(vuelta, "guardar"), CodigoDeLaApp.llamadas(guardado, "guardar"))
        assertTrue(CodigoDeLaApp.llamadas(guardado, "guardar") > 0)
        val limpieza = CodigoDeLaApp.bloque(vuelta.substringAfter(guardado), "siLaBaseDeja {")
        assertTrue("La limpieza de las vencidas también", limpieza.contains("cola.quitar(Cola.vencidas("))
        assertEquals("No hay otro borrado sin proteger", 1, Regex("""cola\.quitar\(""").findAll(vuelta).count())
        // Protegido no es «se acabó la vuelta»: ni el guardado ni la limpieza salen de ella.
        assertFalse((guardado + limpieza).contains("return"))
        val orden = listOf(guardado, limpieza, "enviar(base, secreto)", "Avisos.actualizarTurno(", "Vigia.programar(").map { vuelta.indexOf(it) }
        assertTrue("Primero se guarda y después se envía, se avisa y se programa el vigía", orden.all { it >= 0 })
        assertEquals(orden.sorted(), orden)
        // Lo primero que se decide del aviso: si no se pudo guardar, no dice «sin señal» ni «se envía».
        val modo = CodigoDeLaApp.enUnaLinea(CodigoDeLaApp.bloque(vuelta, "val modo = when {"))
        assertTrue(modo, modo.startsWith("val modo = when { !seGuardo && sigueSeguir -> Textos.Envio.SIN_ESPACIO "))
    }

    @Test
    fun conLaBaseQueNoSeDejaLeerElEnvioArrancaIgual() {
        val servicio = CodigoDeLaApp.archivo("celular/ServicioTurno.kt")
        // Android exige el aviso fijo apenas arranca: un error al contar la cola cerraba la app.
        val arranque = CodigoDeLaApp.funcion(servicio, "override fun onStartCommand(")
        assertFalse("Al arrancar no se lee la cola sin protección", arranque.contains("cola."))
        assertEquals("En el aviso fijo y en la pantalla", 2, CodigoDeLaApp.llamadas(arranque, "guardadasAlArrancar"))
        val contar = CodigoDeLaApp.enUnaLinea(CodigoDeLaApp.funcion(servicio, "private fun guardadasAlArrancar("))
        assertTrue(contar, contar.contains("var guardadas = 0 siLaBaseDeja { guardadas = cola.cuantas() } return guardadas"))
    }
}
