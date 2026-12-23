package pe.cecom.agente

import android.Manifest
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import java.io.File
import java.time.LocalDate
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import org.junit.Assert.assertTrue
import pe.cecom.agente.celular.CelularDePrueba
import pe.cecom.agente.celular.ServidorFalso
import pe.cecom.agente.datos.Almacen
import pe.cecom.agente.datos.CifradoDelSecreto
import pe.cecom.agente.datos.Descifrado

/**
 * La app de verdad ([EstadoApp]) contra un servidor de mentira, sin un celular: se ve a qué pantalla
 * va y qué le pide al servidor. Nada de Android funciona aquí (ni el GPS ni el envío del turno), y su
 * reloj interno siempre marca 0.
 *
 * @param carpeta la carpeta privada de la app, para la prueba que retoma una ocurrencia
 */
internal class AppEnLaPc(carpeta: File? = null, registrado: Boolean = true) {

    /** El hilo de la pantalla: como en el celular, todo lo que cambia la pantalla pasa por aquí. */
    private val hilo = Executors.newSingleThreadExecutor()
    private val alcance = CoroutineScope(SupervisorJob() + hilo.asCoroutineDispatcher())

    @Volatile
    var permisos: Set<String> = PRECISA

    /** Los avisos de Android: aquí no muestran nada, pero la app los quita al abrirse. */
    private val avisos = NotificationManager::class.java.getDeclaredConstructor().apply { isAccessible = true }.newInstance()

    /** Cuántas veces la app quiso empezar el envío del turno (aquí ningún servicio arranca de verdad). */
    val arranques = AtomicInteger()

    private val memoria = CelularDePrueba(carpeta)
    val celular: Context = object : ContextWrapper(null) {
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = memoria.getSharedPreferences(name, mode)
        override fun getFilesDir(): File? = memoria.filesDir
        override fun getSystemService(name: String): Any? = if (name == NOTIFICATION_SERVICE) avisos else null
        override fun checkPermission(permission: String, pid: Int, uid: Int): Int =
            if (permission in permisos) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
        override fun startService(service: Intent?): ComponentName? = arrancar()
        override fun startForegroundService(service: Intent?): ComponentName? = arrancar()
        private fun arrancar(): ComponentName? {
            arranques.incrementAndGet()
            return null
        }
    }

    /** El almacén de llaves de Android no existe aquí; el secreto queda en la memoria de la app. */
    val almacen = Almacen(
        celular,
        object : CifradoDelSecreto {
            override fun cifrar(texto: String): String = texto
            override fun descifrar(guardado: String): Descifrado = Descifrado.Texto(guardado)
            override fun borrarLlave() = Unit
        },
    )

    val servidor = ServidorFalso()

    init {
        almacen.servidor = servidor.base
        if (registrado) {
            almacen.guardarSesion("secreto-de-prueba", "Ana", "Quispe")
            almacen.leerSecreto()
            almacen.revisionVista = true
        }
    }

    val estado = EstadoApp(celular, alcance)

    /** Hace algo en el hilo de la pantalla, como un toque del agente. Falla si ese hilo está trabado. */
    fun <T> enPantalla(hacer: EstadoApp.() -> T): T = hilo.submit(Callable { estado.hacer() }).get(10, TimeUnit.SECONDS)

    val pantalla: Pantalla get() = enPantalla { pantalla }

    /** Cuántas veces se pidió esa ruta (la última parte: «version», «inicio», «lecturas»…). */
    fun pedidos(ruta: String): Int = servidor.rutas().count { it.endsWith("/$ruta") }

    fun esperar(que: String, listo: () -> Boolean) {
        val limite = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
        while (!listo()) {
            assertTrue("No pasó: $que. Pantalla: $pantalla. Pedidos: ${servidor.rutas()}", System.nanoTime() < limite)
            Thread.sleep(10)
        }
    }

    /** Un momento para que salga lo que NO debería salir. */
    fun unMomento() = Thread.sleep(300)

    fun cerrar() {
        alcance.cancel()
        almacen.borrarSesion()
        servidor.cerrar()
        hilo.shutdownNow()
    }

    companion object {
        val APROXIMADA = setOf(Manifest.permission.ACCESS_COARSE_LOCATION)
        val PRECISA = APROXIMADA + Manifest.permission.ACCESS_FINE_LOCATION

        val VERSION = ServidorFalso.Respuesta(200, """{"minima":1}""")

        /** El servidor está, pero no puede responder ahora: la app queda en «Sin conexión». */
        val CAIDO = ServidorFalso.Respuesta(503, """{"codigo":"X","mensaje":"Vuelve a intentar."}""")

        /** Espera a que la prueba lo suelte: así responde un servidor con mala señal. */
        fun CountDownLatch.soltado() = assertTrue("La prueba no lo soltó", await(30, TimeUnit.SECONDS))

        /**
         * Lo que responde GET /inicio con el turno de día de esa fecha: de 12:00 a 00:00 en UTC, que en
         * Lima es de 07:00 a 19:00.
         *
         * @param ahora la hora del servidor, en UTC
         */
        fun inicio(
            fecha: String,
            ahora: String,
            llegada: String? = null,
            aviso: String = "ACEPTO",
            reportes: String = "null",
        ) = ServidorFalso.Respuesta(
            200,
            """
            {"ahora":"${fecha}T$ahora:00Z","agente":{"nombres":"Ana","apellidos":"Quispe"},
             "aviso":{"version":"1","texto":"Aviso","borrador":false,"respuesta":"$aviso"},
             "turno":{"tipo":"TITULAR","fecha":"$fecha","turno":"DIURNO","inicio":"${fecha}T12:00:00Z",
                      "fin":"${LocalDate.parse(fecha).plusDays(1)}T00:00:00Z","estado":"EN_CURSO","sede":"SEDE UNO",
                      "llegada":${llegada?.let { "\"$it\"" }}},
             "reportes":$reportes,"parametros":{"versionMinima":1}}
            """.trimIndent(),
        )
    }
}
