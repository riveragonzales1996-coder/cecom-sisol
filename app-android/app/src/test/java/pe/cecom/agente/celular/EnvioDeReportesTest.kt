package pe.cecom.agente.celular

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
import pe.cecom.agente.datos.AgendaGuardada
import pe.cecom.agente.datos.Almacen
import pe.cecom.agente.datos.ColaDeEnvio
import pe.cecom.agente.logica.Horas
import pe.cecom.agente.logica.Pendiente

/**
 * Los reportes guardados (D198) contra un servidor de mentira en esta misma máquina (auditoría de la
 * app, paquete A2): no congelan la pantalla mientras se envían, no se pierden en silencio, no
 * esperan a ubicaciones más nuevas que ellos y el aviso dice la verdad.
 */
class EnvioDeReportesTest {

    private val celular = CelularDePrueba()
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
    }

    private val ronda = 1_765_000_000_000L

    /** Guarda un reporte hecho hace [haceMs] (por el reloj interno, que en las pruebas marca 0). */
    private fun guardar(uuid: String, haceMs: Long = 0) =
        EnvioDeReportes.guardar(celular, uuid, Instant.ofEpochMilli(System.currentTimeMillis() - haceMs), -haceMs, ronda)

    private fun guardados(): List<String> =
        AgendaGuardada.pendientesDeJson(Almacen(celular).reportesPendientes).map { it.uuid }

    private fun enviar(cola: List<Pendiente> = emptyList()): Boolean =
        EnvioDeReportes.enviarPendientes(celular, servidor.base, "secreto") { cola }

    /** Una ubicación de la cola tomada hace [haceMs]. */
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

    private fun respuesta(codigo: String, aceptado: Boolean, mensaje: String) =
        ServidorFalso.Respuesta(200, """{"codigo":"$codigo","aceptado":$aceptado,"mensaje":"$mensaje"}""")

    private val aceptado = respuesta("ACEPTADO", true, "Reporte registrado.")

    // ------------------------------------------------------------------ hallazgos 257 y 232

    // Antes, guardar esperaba el candado que el envío retenía mientras hablaba con el servidor.
    @Test(timeout = 60_000)
    fun guardarNoEsperaAlEnvioEnCursoYLoNuevoNoSePierde() {
        guardar("r-257-uno")
        val llego = CountDownLatch(1)
        // El servidor recibe el primero y se queda colgado sin responder.
        servidor.atender = {
            llego.countDown()
            soltar.await(40, TimeUnit.SECONDS)
            aceptado
        }
        val envio = thread { enviar() }
        assertTrue("El envío de fondo ya está hablando con el servidor", llego.await(20, TimeUnit.SECONDS))

        val antes = System.nanoTime()
        guardar("r-257-dos")
        val tardoMs = (System.nanoTime() - antes) / 1_000_000
        assertTrue("Guardar no espera al envío en curso (tardó $tardoMs ms)", tardoMs < 5_000)
        assertEquals(listOf("r-257-uno", "r-257-dos"), guardados())

        // Otro envío a la vez no manda lo mismo: deja que termine el que está en curso.
        assertTrue(enviar())
        assertEquals("El reporte no salió dos veces", 1, servidor.pedidos.size)

        soltar.countDown()
        envio.join(30_000)
        // Antes, al terminar se escribía la lista vieja encima y el reporte nuevo desaparecía.
        assertEquals("El nuevo sigue guardado para el siguiente envío", listOf("r-257-dos"), guardados())
        assertEquals(listOf("Tu reporte guardado quedó registrado" to "Reporte registrado."), avisos.toList())
    }

    @Test(timeout = 60_000)
    fun sinSenalNoSeInsisteConLosDemas() {
        guardar("r-257-a")
        guardar("r-257-b")
        guardar("r-257-c")
        servidor.atender = { null } // la conexión se corta sin respuesta
        assertTrue("Sigue registrado: solo falló la señal", enviar())
        assertEquals("Con el primero sin señal no se prueba con los otros dos", 1, servidor.pedidos.size)
        assertEquals(listOf("r-257-a", "r-257-b", "r-257-c"), guardados())
        assertTrue(avisos.isEmpty())
    }

    // ------------------------------------------------------------------ hallazgo 239

    // Con esto el inicio no dice «Reporte enviado» de un reporte que todavía está en el celular.
    @Test(timeout = 60_000)
    fun seSabeSiElReporteDeUnaRondaSigueGuardado() {
        assertFalse(EnvioDeReportes.hayPendienteDeRonda(celular, ronda))
        guardar("r-239")
        assertTrue("Sin señal, el reporte de esa ronda sigue en el celular", EnvioDeReportes.hayPendienteDeRonda(celular, ronda))
        assertFalse("El de otra ronda no cuenta", EnvioDeReportes.hayPendienteDeRonda(celular, ronda + 3 * 60 * 60 * 1000))
        // Sin señal sigue guardado; cuando el servidor lo recibe, deja de estarlo.
        servidor.atender = { null }
        assertTrue(enviar())
        assertTrue(EnvioDeReportes.hayPendienteDeRonda(celular, ronda))
        servidor.atender = { aceptado }
        assertTrue(enviar())
        assertFalse("Ya llegó al servidor", EnvioDeReportes.hayPendienteDeRonda(celular, ronda))
    }

    // ------------------------------------------------------------------ hallazgo 258

    @Test(timeout = 60_000)
    fun unaUbicacionMasNuevaQueElReporteNoLoFrena() {
        // El turno terminó con una ubicación en la cola, tomada después del reporte.
        guardar("r-258-sale", haceMs = 60_000)
        servidor.atender = { aceptado }
        assertTrue(enviar(cola = listOf(ubicacion("u-nueva", haceMs = 10_000))))
        assertEquals(listOf("/api/app/v1/reportes"), servidor.rutas())
        assertTrue("El reporte ya no está guardado: llegó", guardados().isEmpty())
    }

    @Test(timeout = 60_000)
    fun unaUbicacionAnteriorAlReporteSiLoHaceEsperar() {
        guardar("r-258-espera", haceMs = 60_000)
        servidor.atender = { aceptado }
        // El servidor decide con la ubicación de ese momento (regla 1): primero tiene que llegar ella.
        assertTrue(enviar(cola = listOf(ubicacion("u-anterior", haceMs = 120_000))))
        assertTrue("No se habló con el servidor", servidor.pedidos.isEmpty())
        assertEquals(listOf("r-258-espera"), guardados())
    }

    @Test(timeout = 60_000)
    fun fueraDelTurnoSeLimpiaLaUbicacionVencidaYElReporteSale() {
        // Quedó una ubicación de hace más de un día (de otro encendido del celular) y un reporte.
        val cola = ColaDeMentira(ubicacion("u-vencida", haceMs = 25L * 60 * 60 * 1000, arranque = null))
        guardar("r-258-fuera", haceMs = 60_000)
        servidor.atender = { aceptado }

        assertTrue(EnvioDeUbicaciones.enviarFueraDelTurno(celular, cola, servidor.base, "secreto", turnoActivo = { false }))
        assertTrue("La vencida se quita sin enviarla", cola.todas().isEmpty())
        assertTrue(servidor.pedidos.isEmpty())

        assertTrue(enviar(cola = cola.todas()))
        assertEquals(listOf("/api/app/v1/reportes"), servidor.rutas())
        assertTrue(guardados().isEmpty())
    }

    @Test(timeout = 60_000)
    fun fueraDelTurnoLaUbicacionQueQuedoSeEnviaTalComoEstaYDespuesElReporte() {
        val quedo = ubicacion("u-quedo", haceMs = 120_000)
        val cola = ColaDeMentira(quedo)
        guardar("r-258-despues", haceMs = 60_000)
        servidor.atender = { pedido ->
            if (pedido.ruta.endsWith("/lecturas")) {
                ServidorFalso.Respuesta(200, """{"recibido":{"aceptadas":1,"seguir":false}}""")
            } else {
                aceptado
            }
        }

        assertTrue(EnvioDeUbicaciones.enviarFueraDelTurno(celular, cola, servidor.base, "secreto", turnoActivo = { false }))
        assertTrue("Ya llegó: sale de la cola", cola.todas().isEmpty())
        // Reglas 2 y 4: va exactamente la que se tomó en el turno, con su hora; nada se toca.
        val enviada = servidor.pedidos.single().json.getJSONArray("lecturas").getJSONObject(0)
        assertEquals("u-quedo", enviada.getString("uuid"))
        assertEquals(quedo.latitud, enviada.getDouble("latitud"), 0.0)
        assertEquals(quedo.longitud, enviada.getDouble("longitud"), 0.0)
        assertEquals(quedo.precision, enviada.getDouble("precision"), 0.0)
        assertEquals(Instant.ofEpochMilli(quedo.horaCelularMs).toString(), enviada.getString("horaCelular"))

        assertTrue(enviar(cola = cola.todas()))
        assertEquals(listOf("/api/app/v1/lecturas", "/api/app/v1/reportes"), servidor.rutas())
        assertTrue(guardados().isEmpty())
    }

    @Test(timeout = 60_000)
    fun siElEnvioDelTurnoEstaFuncionandoElRefrescoNoTocaLaCola() {
        val cola = ColaDeMentira(ubicacion("u-del-turno", haceMs = 30_000))
        servidor.atender = { aceptado }
        assertTrue(EnvioDeUbicaciones.enviarFueraDelTurno(celular, cola, servidor.base, "secreto", turnoActivo = { true }))
        assertEquals("La envía el turno, no el refresco", 1, cola.todas().size)
        assertTrue(servidor.pedidos.isEmpty())
    }

    @Test
    fun losReportesGuardadosCuentanComoAlgoPorEnviar() {
        assertFalse(EnviosGuardados.hay(celular))
        guardar("r-258-cuenta")
        assertTrue("Así el envío «apenas haya internet» se repite hasta que salgan", EnviosGuardados.hay(celular))
    }

    // ------------------------------------------------------------------ hallazgo 235

    @Test(timeout = 60_000)
    fun conElServidorCaidoElReporteSigueGuardadoYLlegaEnElSiguienteEnvioConSuHora() {
        guardar("r-235", haceMs = 60_000)
        servidor.atender = { ServidorFalso.Respuesta(503, "") }
        assertTrue(enviar())
        assertEquals("El servidor no decidió nada: no se borra", listOf("r-235"), guardados())
        assertTrue("Ni se avisa como si hubiera llegado o fallado", avisos.isEmpty())

        servidor.atender = { aceptado }
        assertTrue(enviar())
        assertTrue(guardados().isEmpty())
        val (primero, segundo) = servidor.pedidos.map { it.json }
        assertEquals("r-235", segundo.getString("uuid"))
        assertEquals("Va con la hora en que el agente lo hizo (regla 4)", primero.getString("horaCelular"), segundo.getString("horaCelular"))
        assertEquals(listOf("Tu reporte guardado quedó registrado" to "Reporte registrado."), avisos.toList())
    }

    // ------------------------------------------------------------------ hallazgo 259

    @Test(timeout = 60_000)
    fun siElServidorNoLoAceptaElAvisoNoDiceQueSeEnvio() {
        guardar("r-259")
        servidor.atender = { respuesta("LO_DECIDE_EL_OPERADOR", false, "Tu reporte llegó tarde: lo revisa el centro de control.") }
        assertTrue(enviar())
        assertEquals(
            listOf("Tu reporte guardado llegó, pero NO quedó aceptado" to "Tu reporte llegó tarde: lo revisa el centro de control."),
            avisos.toList(),
        )
        assertTrue(guardados().isEmpty())
    }

    // Segunda revisión de la auditoría: antes salía un aviso por reporte, todos con el mismo número,
    // y el del último borraba a los demás. Los avisos de mentira de esta prueba no se borran entre
    // sí: por eso aquí se exige que salga UNO solo.
    @Test(timeout = 60_000)
    fun conVariosReportesSaleUnSoloAvisoQueDiceSiAlgunoNoQuedoAceptado() {
        guardar("r-u3-las-02", haceMs = 2 * 60 * 60 * 1000L)
        guardar("r-u3-las-04", haceMs = 5 * 60 * 1000L)
        val tarde = "Tu reporte de las 02:00 lo hiciste a las 02:03 sin señal y llegó con la ronda ya cerrada: lo revisa el centro de control."
        val aTiempo = "Reporte de las 04:00 registrado."
        servidor.atender = { pedido ->
            if (pedido.json.getString("uuid") == "r-u3-las-02") {
                respuesta("LO_DECIDE_EL_OPERADOR", false, tarde)
            } else {
                respuesta("ACEPTADO", true, aTiempo)
            }
        }
        assertTrue(enviar())
        assertEquals("Salieron los dos, del más antiguo al más nuevo", 2, servidor.pedidos.size)
        assertTrue(guardados().isEmpty())
        // Antes quedaba a la vista solo «Tu reporte guardado quedó registrado», el del último.
        assertEquals(
            listOf("Tus reportes guardados llegaron, pero no todos quedaron aceptados" to "$tarde\n$aTiempo"),
            avisos.toList(),
        )
    }

    @Test(timeout = 60_000)
    fun siTodosQuedanAceptadosElAvisoUnicoLoDice() {
        guardar("r-u3-a")
        guardar("r-u3-b")
        servidor.atender = { pedido -> respuesta("ACEPTADO", true, "Llegó ${pedido.json.getString("uuid")}.") }
        assertTrue(enviar())
        assertEquals(
            listOf("Tus reportes guardados quedaron registrados" to "Llegó r-u3-a.\nLlegó r-u3-b."),
            avisos.toList(),
        )
    }

    @Test(timeout = 60_000)
    fun siElEnvioSeCortaAMitadElAvisoDeLoQueLlegoSaleIgual() {
        guardar("r-u3-llega")
        guardar("r-u3-sin-senal")
        val tarde = "Tu reporte llegó tarde: lo revisa el centro de control."
        // El primero llega; con el segundo se pierde la señal.
        servidor.atender = { pedido ->
            if (pedido.json.getString("uuid") == "r-u3-llega") respuesta("LO_DECIDE_EL_OPERADOR", false, tarde) else null
        }
        assertTrue("Sigue registrado: solo falló la señal", enviar())
        assertEquals("El segundo queda guardado para la próxima vez", listOf("r-u3-sin-senal"), guardados())
        // Con uno solo, el título y el mensaje de siempre.
        assertEquals(listOf("Tu reporte guardado llegó, pero NO quedó aceptado" to tarde), avisos.toList())
    }

    @Test(timeout = 60_000)
    fun unaRespuestaQueLaAppNoEntiendeNoLoDaPorEnviadoNiPorRechazado() {
        guardar("r-259-raro")
        servidor.atender = { ServidorFalso.Respuesta(200, "{}") }
        assertTrue(enviar())
        assertEquals(listOf("r-259-raro"), guardados())
        // La página de entrada de un Wi-Fi: responde «bien», pero no es el servidor.
        servidor.atender = { ServidorFalso.Respuesta(200, "<html><body>Inicie sesión</body></html>") }
        assertTrue(enviar())
        assertEquals("Sigue guardado para cuando responda el servidor de verdad", listOf("r-259-raro"), guardados())
        assertTrue(avisos.isEmpty())
    }

    // ------------------------------------------------------------------ hallazgo 260

    @Test(timeout = 60_000)
    fun elReporteDeMasDeUnDiaSeDescartaAvisando() {
        val haceMs = 25L * 60 * 60 * 1000
        guardar("r-260-vencido", haceMs = haceMs)
        val hora = Horas.hora(Instant.ofEpochMilli(AgendaGuardada.pendientesDeJson(Almacen(celular).reportesPendientes).single().horaCelularMs))
        servidor.atender = { aceptado }
        assertTrue(enviar())
        assertTrue("Ya no se envía", servidor.pedidos.isEmpty())
        assertTrue(guardados().isEmpty())
        // Antes desaparecía sin decir nada.
        assertEquals(
            listOf("Tu reporte guardado NO se envió" to "Tu reporte guardado de las $hora no se pudo enviar. Avisa al operador."),
            avisos.toList(),
        )
    }

    @Test(timeout = 60_000)
    fun elReporteQueElServidorNoAceptaSeDescartaAvisando() {
        guardar("r-260-rechazado")
        servidor.atender = { ServidorFalso.Respuesta(422, """{"codigo":"DATOS_INVALIDOS","mensaje":"No vale."}""") }
        assertTrue(enviar())
        assertTrue(guardados().isEmpty())
        assertEquals(1, avisos.size)
        assertEquals("Tu reporte guardado NO se envió", avisos.single().first)
        assertTrue(avisos.single().second.endsWith("no se pudo enviar. Avisa al operador."))
    }
}

/** La cola de ubicaciones, en memoria (la de verdad es una base de datos del celular). */
internal class ColaDeMentira(vararg iniciales: Pendiente) : ColaDeEnvio {

    private val guardadas = iniciales.toMutableList()

    @Synchronized
    override fun todas(): List<Pendiente> = guardadas.toList()

    @Synchronized
    override fun quitar(uuids: Collection<String>) {
        guardadas.removeAll { it.uuid in uuids }
    }
}
