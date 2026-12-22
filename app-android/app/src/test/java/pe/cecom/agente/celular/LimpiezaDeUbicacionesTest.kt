package pe.cecom.agente.celular

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pe.cecom.agente.logica.Pendiente

/**
 * Hallazgo 286 (regla 8): lo que quedó sin enviar al terminar el turno se borra al pasar un día,
 * haya o no internet. Antes solo se borraba en la vuelta del turno o después de una respuesta del
 * servidor: en un celular sin internet se quedaba guardado días.
 */
class LimpiezaDeUbicacionesTest {

    private val celular = CelularDePrueba()
    private val hora = 60L * 60 * 1000

    /** Una ubicación tomada hace [haceMs] (el reloj interno de las pruebas marca 0, arranque 0). */
    private fun ubicacion(uuid: String, haceMs: Long, arranque: Int? = 0) = Pendiente(
        uuid = uuid,
        latitud = -12.0464,
        longitud = -77.0428,
        precision = 9.5,
        bateria = 80,
        horaCelularMs = System.currentTimeMillis() - haceMs,
        relojInternoMs = -haceMs,
        arranque = arranque,
        secuencia = 1,
        simulada = false,
        proveedor = "gps",
    )

    @Test
    fun sinInternetSeBorraSoloLoDeMasDeUnDia() {
        val reciente = ubicacion("u-23h", haceMs = 23 * hora)
        val recienteDeOtroEncendido = ubicacion("u-23h-otro", haceMs = 23 * hora, arranque = 9)
        val cola = ColaDeMentira(
            ubicacion("u-25h", haceMs = 25 * hora),
            reciente,
            ubicacion("u-7dias", haceMs = 7 * 24 * hora, arranque = 9), // antes de reiniciar el celular
            recienteDeOtroEncendido,
        )
        // No recibe ningún servidor: no hay con quién hablar.
        EnvioDeUbicaciones.quitarVencidas(celular, cola)
        // Lo que todavía se puede enviar sigue ahí, sin ningún cambio (regla 2).
        assertEquals(listOf(reciente, recienteDeOtroEncendido), cola.todas())
        // Repetirla no borra nada más.
        EnvioDeUbicaciones.quitarVencidas(celular, cola)
        assertEquals(2, cola.todas().size)
    }

    private fun fuente(relativo: String): String {
        val rutas = listOf("src/main/", "app/src/main/", "app-android/app/src/main/").map { it + "java/pe/cecom/agente/" + relativo }
        return (rutas.map { File(it) }.firstOrNull { it.isFile } ?: throw AssertionError("No se encontró $relativo")).readText()
    }

    private fun tramo(codigo: String, desde: String, hasta: String): String {
        val inicio = codigo.indexOf(desde)
        assertTrue("No se encontró «$desde»", inicio >= 0)
        val fin = codigo.indexOf(hasta, inicio + desde.length)
        assertTrue("No se encontró «$hasta» después de «$desde»", fin > inicio)
        return codigo.substring(inicio, fin)
    }

    // Las pruebas corren sin el planificador de Android: se mira que el código llame a la limpieza en
    // los dos sitios que no necesitan internet.
    @Test
    fun seLlamaAlAbrirLaAppYEnUnTrabajoDeCadaDiaSinPedirInternet() {
        val limpieza = "EnvioDeUbicaciones.quitarVencidas("
        val estado = fuente("EstadoApp.kt")
        val arrancar = tramo(estado, "fun arrancar() {", "private var fotosLimpiadas")
        val llamada = arrancar.indexOf("limpiarUbicacionesVencidas()")
        assertTrue("Al abrir la app, antes de cualquier salida", llamada in 0 until arrancar.indexOf("return"))
        assertTrue("…y antes de hablar con el servidor", llamada < arrancar.indexOf("pedir {"))
        val alAbrir = tramo(estado, "private fun limpiarUbicacionesVencidas() {", "fun cambiarServidor()")
        assertTrue("Fuera del hilo de la pantalla", alAbrir.indexOf("alcance.launch(Dispatchers.IO)") in 0 until alAbrir.indexOf(limpieza))

        val trabajo = fuente("celular/TrabajoRefresco.kt")
        val programa = tramo(trabajo, "fun programarLimpieza(", "fun alArrancar(")
        assertTrue(programa.contains("JobInfo.Builder(LIMPIEZA,"))
        assertFalse("El de la limpieza no espera internet", programa.contains("setRequiredNetworkType"))
        assertTrue("Cada día", programa.contains(".setPeriodic(CADA_DIA_MS"))
        assertTrue("Sigue después de reiniciar el celular", programa.contains(".setPersisted(true)"))
        assertTrue("Se programa con los demás", tramo(estado, "private fun prepararAlarmas(", "private var avisoAlarmas").contains("TrabajoRefresco.programarLimpieza(contexto)"))
        assertTrue("Y se quita con los demás", tramo(trabajo, "fun cancelar(", "private inline fun seguro(").contains("cancel(LIMPIEZA)"))

        // Ese trabajo hace solo eso: termina antes de llegar a lo que habla con el servidor.
        val alSonar = tramo(trabajo, "override fun onStartJob(", "override fun onStopJob(")
        val rama = tramo(alSonar, "if (parametros.jobId == LIMPIEZA) {", "return true")
        assertTrue(rama.contains(limpieza))
        assertFalse(rama.contains("Refresco.ahora") || rama.contains("EnviosGuardados") || rama.contains("enviar"))
        assertFalse("Ni toma ninguna ubicación", rama.contains("UbicacionDe") || rama.contains("LocationManager"))
        assertTrue(alSonar.indexOf("if (parametros.jobId == LIMPIEZA) {") < alSonar.indexOf("Refresco.ahora(c)"))
        // Recién encendido y sin red, la hora del celular puede estar mal: ahí no se limpia.
        assertFalse(fuente("celular/Vigia.kt").contains("quitarVencidas"))
    }
}
