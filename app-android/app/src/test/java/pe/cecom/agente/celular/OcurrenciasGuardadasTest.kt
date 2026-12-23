package pe.cecom.agente.celular

import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import pe.cecom.agente.datos.OcurrenciaPendiente
import pe.cecom.agente.datos.Pendientes
import pe.cecom.agente.logica.Horas

/**
 * Las ocurrencias guardadas en el celular (auditoría de la app, paquete A2): guardar una nueva no
 * espera a la subida en curso (hallazgos 257 y 232), y ninguna desaparece sin avisar ni deja sus
 * fotos olvidadas en el celular (hallazgo 260). Con un servidor de mentira y una carpeta temporal.
 */
class OcurrenciasGuardadasTest {

    private val carpeta: File = Files.createTempDirectory("cecom-ocurrencias").toFile()
    private val celular = CelularDePrueba(carpeta)
    private val servidor = ServidorFalso()
    private val avisos: MutableList<Pair<String, String>> = Collections.synchronizedList(mutableListOf())
    private val soltar = CountDownLatch(1)

    @Before
    fun preparar() {
        Avisos.paraPruebas = { titulo, mensaje -> avisos.add(titulo to mensaje) }
    }

    @After
    fun terminar() {
        soltar.countDown()
        servidor.cerrar()
        Avisos.paraPruebas = null
        carpeta.deleteRecursively()
    }

    private val unDiaMs = 24L * 60 * 60 * 1000

    private fun ocurrencia(uuid: String, haceMs: Long = 0, fotos: Int = 0) =
        OcurrenciaPendiente(uuid, "Se rompió la luz del pasillo", fotos, System.currentTimeMillis() - haceMs)

    /** Deja en el celular las fotos de esa ocurrencia, como si se hubieran tomado. */
    private fun conFotos(uuid: String, cuantas: Int = 1): File {
        for (orden in 1..cuantas) {
            val foto = FotosDeOcurrencia.foto(celular, uuid, orden)
            foto.parentFile?.mkdirs()
            foto.writeBytes(byteArrayOf(1, 2, 3))
        }
        return FotosDeOcurrencia.carpeta(celular, uuid)
    }

    private fun guardadas(): List<String> = EnvioDeOcurrencias.pendientes(celular).map { it.uuid }

    private val recibida = ServidorFalso.Respuesta(200, """{"codigo":"RECIBIDA","mensaje":"El centro de control recibió tu ocurrencia."}""")

    // ------------------------------------------------------------------ hallazgos 257 y 232

    // Antes, guardar esperaba el candado que el envío retenía mientras subía (con fotos, minutos).
    @Test(timeout = 60_000)
    fun guardarNoEsperaALaSubidaEnCursoYLaNuevaNoSePierde() {
        EnvioDeOcurrencias.guardar(celular, ocurrencia("o-257-uno"))
        val llego = CountDownLatch(1)
        // El servidor recibe la primera y se queda colgado sin responder.
        servidor.atender = {
            llego.countDown()
            soltar.await(40, TimeUnit.SECONDS)
            recibida
        }
        var resultado: EnvioDeOcurrencias.Envio? = null
        val envio = thread { resultado = EnvioDeOcurrencias.enviarPendientes(celular, servidor.base, "secreto") }
        assertTrue("El envío de fondo ya está hablando con el servidor", llego.await(20, TimeUnit.SECONDS))

        val antes = System.nanoTime()
        EnvioDeOcurrencias.guardar(celular, ocurrencia("o-257-dos"))
        val tardoMs = (System.nanoTime() - antes) / 1_000_000
        assertTrue("Guardar no espera a la subida en curso (tardó $tardoMs ms)", tardoMs < 5_000)
        assertEquals(listOf("o-257-uno", "o-257-dos"), guardadas())

        // Otro envío a la vez no sube lo mismo: deja que termine el que está en curso.
        val otro = EnvioDeOcurrencias.enviarPendientes(celular, servidor.base, "secreto")
        assertTrue(otro.registrado)
        assertTrue(otro.recibidas.isEmpty() && otro.rechazadas.isEmpty())
        assertEquals("La primera no salió dos veces", 1, servidor.pedidos.size)

        soltar.countDown()
        envio.join(30_000)
        // Antes, al terminar se escribía la lista vieja encima y la ocurrencia nueva desaparecía.
        // Ahora el mismo envío la encuentra y la manda también.
        assertEquals(listOf("o-257-uno", "o-257-dos"), servidor.pedidos.map { it.json.getString("uuid") })
        assertEquals(2, resultado?.recibidas?.size)
        assertTrue("Las dos llegaron: no queda ninguna guardada", guardadas().isEmpty())
    }

    // ------------------------------------------------------------------ hallazgo 260

    @Test
    fun alGuardarLaOnceLaMasAntiguaSaleAvisandoYSinDejarSusFotos() {
        val primera = ocurrencia("o-260-1", haceMs = 3 * unDiaMs, fotos = 2)
        val susFotos = conFotos("o-260-1", cuantas = 2)
        EnvioDeOcurrencias.guardar(celular, primera)
        for (n in 2..Pendientes.MAXIMO_OCURRENCIAS) EnvioDeOcurrencias.guardar(celular, ocurrencia("o-260-$n"))
        assertEquals(Pendientes.MAXIMO_OCURRENCIAS, guardadas().size)
        assertTrue(avisos.isEmpty())
        assertTrue(susFotos.isDirectory)

        EnvioDeOcurrencias.guardar(celular, ocurrencia("o-260-11"))

        assertEquals("Siguen cabiendo diez", Pendientes.MAXIMO_OCURRENCIAS, guardadas().size)
        assertFalse("La más antigua ya no está", "o-260-1" in guardadas())
        assertEquals("o-260-11", guardadas().last())
        assertFalse("Sus fotos no quedan olvidadas en el celular", susFotos.exists())
        // Antes desaparecía sin decir nada.
        val fecha = Horas.fechaYHora(Instant.ofEpochMilli(primera.horaCelularMs))
        assertEquals(
            listOf(
                "Tu ocurrencia no se pudo enviar" to
                    "Tu ocurrencia del $fecha no se pudo enviar y ya no se enviará. Avisa al centro de control.",
            ),
            avisos.toList(),
        )
    }

    @Test(timeout = 60_000)
    fun laOcurrenciaDeMasDeUnaSemanaSeDescartaAvisandoYLaOtraSiSale() {
        val vieja = ocurrencia("o-260-vieja", haceMs = 8 * unDiaMs, fotos = 1)
        val susFotos = conFotos("o-260-vieja")
        EnvioDeOcurrencias.guardar(celular, vieja)
        EnvioDeOcurrencias.guardar(celular, ocurrencia("o-260-nueva"))
        servidor.atender = { recibida }

        assertTrue(EnviosGuardados.enviarOcurrencias(celular, servidor.base, "secreto"))

        assertEquals("La vencida no se envía; la otra sí", listOf("o-260-nueva"), servidor.pedidos.map { it.json.getString("uuid") })
        assertTrue(guardadas().isEmpty())
        assertFalse("Sus fotos se borran", susFotos.exists())
        val fecha = Horas.fechaYHora(Instant.ofEpochMilli(vieja.horaCelularMs))
        assertTrue(
            "El agente se entera de la que ya no se enviará: $avisos",
            ("Tu ocurrencia no se pudo enviar" to "Tu ocurrencia del $fecha no se pudo enviar y ya no se enviará. Avisa al centro de control.") in avisos,
        )
        assertTrue(("Tu ocurrencia guardada se envió" to "El centro de control recibió tu ocurrencia.") in avisos)
    }

    @Test(timeout = 60_000)
    fun todasLasRechazadasQuedanEnElAvisoNoSoloLaUltima() {
        EnvioDeOcurrencias.guardar(celular, ocurrencia("o-260-r1", haceMs = 9 * unDiaMs))
        EnvioDeOcurrencias.guardar(celular, ocurrencia("o-260-r2"))
        servidor.atender = { ServidorFalso.Respuesta(422, """{"codigo":"DATOS_INVALIDOS","mensaje":"El texto no vale."}""") }
        assertTrue(EnviosGuardados.enviarOcurrencias(celular, servidor.base, "secreto"))
        assertTrue(guardadas().isEmpty())
        val aviso = avisos.single()
        assertEquals("Tu ocurrencia no se pudo enviar", aviso.first)
        assertTrue("La vencida: ${aviso.second}", aviso.second.contains("ya no se enviará"))
        assertTrue("Y la que el servidor no aceptó: ${aviso.second}", aviso.second.contains("El texto no vale."))
    }

    @Test
    fun alAbrirLaAppSoloSeBorranLasCarpetasDeFotosQueYaNoSonDeNada() {
        val haceUnaHora = System.currentTimeMillis() - 60 * 60 * 1000
        val esperaSenal = conFotos("o-260-espera")
        val aMedioEscribir = conFotos("o-260-borrador")
        val huerfana = conFotos("o-260-huerfana")
        val recienCreada = conFotos("o-260-recien")
        val capturas = File(File(carpeta, "ocurrencias"), "captura").apply { mkdirs() }
        File(capturas, "foto.jpg").writeBytes(byteArrayOf(1))
        // Todas quedaron de antes de abrir la app, menos una que el agente acaba de empezar.
        listOf(esperaSenal, aMedioEscribir, huerfana, capturas).forEach { assertTrue(it.setLastModified(haceUnaHora)) }

        val borradas = FotosDeOcurrencia.limpiarSinDueno(
            celular,
            conservar = setOf("o-260-espera", "o-260-borrador"),
            abiertaMs = System.currentTimeMillis(),
        )

        assertEquals(1, borradas)
        assertFalse("La que no es de nadie se borra (antes quedaba para siempre)", huerfana.exists())
        assertTrue("La que espera señal se conserva", File(esperaSenal, "1.jpg").isFile)
        assertTrue("La que se está escribiendo se conserva", File(aMedioEscribir, "1.jpg").isFile)
        assertTrue("La de la cámara no se toca", File(capturas, "foto.jpg").isFile)
        assertTrue("Una carpeta usada hace un momento no se toca", File(recienCreada, "1.jpg").isFile)
    }

    @Test
    fun sinCarpetaDeFotosLaLimpiezaNoHaceNada() {
        assertEquals(0, FotosDeOcurrencia.limpiarSinDueno(celular, emptySet(), System.currentTimeMillis()))
    }
}
