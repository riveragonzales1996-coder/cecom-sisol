package pe.cecom.agente.logica

import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * D269: con el permiso opcional «Permitir todo el tiempo», el envío de la ubicación vuelve solo si
 * el celular cierra la app en pleno turno. Aquí se prueba cada condición: basta que falte UNA para
 * que no vuelva solo y salga el aviso «Tu turno sigue», como antes (regla 8: nunca fuera del turno
 * guardado ni sin el aviso aceptado).
 */
class ReanudacionTest {

    private val android9 = 28
    private val android10 = 29
    private val android11 = 30
    private val android14 = 34

    private val ahora = 1_800_000_000_000L
    private val enUnaHora = ahora + 60L * 60 * 1000

    /** Todo en regla; cada prueba cambia una sola cosa. */
    private fun debe(
        envioActivo: Boolean = false,
        tieneSesion: Boolean = true,
        finTurnoMs: Long = enUnaHora,
        ahoraCelularMs: Long = ahora,
        ahoraServidorMs: Long? = ahora,
        envioAbierto: Boolean = true,
        intentoSinConfirmar: Boolean = false,
        ubicacionPrecisa: Boolean = true,
        segundoPlano: Boolean = true,
    ) = Reanudacion.debeReanudarSolo(
        envioActivo = envioActivo,
        tieneSesion = tieneSesion,
        finTurnoMs = finTurnoMs,
        ahoraCelularMs = ahoraCelularMs,
        ahoraServidorMs = ahoraServidorMs,
        envioAbierto = envioAbierto,
        intentoSinConfirmar = intentoSinConfirmar,
        ubicacionPrecisa = ubicacionPrecisa,
        segundoPlano = segundoPlano,
    )

    // ------------------------------------------------------------------ cuándo vuelve solo

    @Test
    fun conTodoEnReglaElEnvioVuelveSolo() {
        assertTrue(debe())
    }

    @Test
    fun siElEnvioYaFuncionaNoHayNadaQueReanudar() {
        assertFalse(debe(envioActivo = true))
    }

    @Test
    fun sinRegistroNoVuelve() {
        assertFalse(debe(tieneSesion = false))
    }

    // ------------------------------------------------------------------ regla 8: solo dentro del turno

    @Test
    fun sinTurnoGuardadoNoVuelve() {
        assertFalse("0 quiere decir que no hay turno", debe(finTurnoMs = 0L))
        assertFalse(debe(finTurnoMs = -1L))
    }

    @Test
    fun conElTurnoTerminadoNoVuelve() {
        assertFalse("Terminó hace un segundo", debe(finTurnoMs = ahora - 1_000L))
        assertFalse("Termina en este instante", debe(finTurnoMs = ahora))
        assertTrue("Le queda un segundo", debe(finTurnoMs = ahora + 1_000L))
    }

    @Test
    fun atrasarLaHoraDelCelularNoAlargaElTurno() {
        // El celular dice que falta una hora, pero por la hora del servidor el turno ya terminó.
        assertFalse(debe(ahoraCelularMs = ahora, ahoraServidorMs = enUnaHora))
        assertFalse(debe(ahoraCelularMs = ahora, ahoraServidorMs = enUnaHora + 1_000L))
        // Y al revés: basta que uno de los dos relojes diga que terminó.
        assertFalse(debe(ahoraCelularMs = enUnaHora + 1_000L, ahoraServidorMs = ahora))
    }

    @Test
    fun trasReiniciarElCelularNoSeConoceLaHoraDelServidorYNoVuelveSolo() {
        // Tras reiniciar no se conoce la hora del servidor. Con la sola hora del celular y el turno
        // que quedó guardado no se decide: sale el aviso «Tu turno sigue», como antes de D269.
        assertFalse(debe(ahoraServidorMs = null))
        assertFalse(debe(ahoraServidorMs = null, finTurnoMs = ahora - 1_000L))
        // Cuando el refresco de arranque ya leyó el inicio, la hora del servidor se conoce: vuelve.
        assertTrue(debe(ahoraServidorMs = ahora))
    }

    @Test
    fun alEncenderloEnCasaConLaHoraAtrasadaNoVuelveSolo() {
        // Turno de 07:00 a 19:00. El celular se apagó a las 18:30 y se enciende en casa a las 21:00,
        // con la hora atrasada: marca las 18:35. Por su hora, al turno le faltan 25 minutos.
        val fin = ahora + 25L * 60 * 1000
        assertFalse("Sin preguntar al servidor no vuelve solo", debe(finTurnoMs = fin, ahoraServidorMs = null))
        // Ya con la hora del servidor (las 21:00), tampoco: el turno terminó hace dos horas.
        val lasNueveDeLaNoche = fin + 2L * 60 * 60 * 1000
        assertFalse(debe(finTurnoMs = fin, ahoraServidorMs = lasNueveDeLaNoche))
    }

    // ------------------------------------------------------------------ regla 8: solo con el aviso aceptado

    @Test
    fun sinElAvisoAceptadoNoVuelve() {
        // El envío solo queda abierto cuando el servidor dijo que el agente aceptó el aviso, y lo
        // cierra todo lo que lo detiene a propósito (no acepta, aviso nuevo sin responder...).
        assertFalse(debe(envioAbierto = false))
    }

    // ------------------------------------------------------------------ permisos

    @Test
    fun sinElPermisoTodoElTiempoNoVuelve() {
        // El permiso es opcional: sin él la app sigue como antes, con su aviso.
        assertFalse(debe(segundoPlano = false))
    }

    @Test
    fun sinLaUbicacionPrecisaNoVuelve() {
        assertFalse(debe(ubicacionPrecisa = false))
    }

    @Test
    fun siElIntentoAnteriorNoLlegoAFuncionarNoSeInsiste() {
        assertFalse(debe(intentoSinConfirmar = true))
    }

    @Test
    fun cadaCondicionPorSeparadoBastaParaQueNoVuelva() {
        val faltaUna = listOf(
            debe(envioActivo = true),
            debe(tieneSesion = false),
            debe(finTurnoMs = 0L),
            debe(finTurnoMs = ahora),
            debe(ahoraServidorMs = enUnaHora),
            debe(ahoraServidorMs = null),
            debe(envioAbierto = false),
            debe(intentoSinConfirmar = true),
            debe(ubicacionPrecisa = false),
            debe(segundoPlano = false),
        )
        assertTrue("Ninguna debe dejar que vuelva solo: $faltaUna", faltaUna.none { it })
    }

    // ------------------------------------------------------------------ el servidor ya no trae turno

    // Turno de día en Lima: de 07:00 a 19:00.
    private val inicioTurno = Instant.parse("2026-12-22T12:00:00Z")
    private val finTurno = Instant.parse("2026-12-23T00:00:00Z")
    private val aMedioTurno = Instant.parse("2026-12-22T16:00:00Z")

    /** El envío no está funcionando y el inicio trae ese turno; cada prueba cambia una sola cosa. */
    private fun olvida(
        envioActivo: Boolean = false,
        ahoraServidor: Instant = aMedioTurno,
        inicio: Instant? = inicioTurno,
        fin: Instant? = finTurno,
        llegada: String? = "REGISTRADA",
    ) = Reanudacion.olvidarFin(envioActivo, ahoraServidor, inicio, fin, llegada)

    @Test
    fun siLaBaseCanceloElTurnoSeOlvidaElFinGuardado() {
        // El inicio ya no trae turno: el vigía no debe hacer volver el envío ni seguir avisando.
        assertTrue(olvida(inicio = null, fin = null, llegada = null))
        // Tampoco si lo que trae es el turno de mañana (el de hoy lo cancelaron o ya lo entregó).
        val manana = Duration.ofDays(1)
        assertTrue(olvida(inicio = inicioTurno.plus(manana), fin = finTurno.plus(manana), llegada = null))
    }

    @Test
    fun conElTurnoEnCursoElFinGuardadoSeQueda() {
        assertFalse(olvida())
        assertFalse("También si todavía no marcó su llegada", olvida(llegada = "PENDIENTE"))
        assertFalse(olvida(llegada = null))
        assertFalse("Hasta el último segundo del turno", olvida(ahoraServidor = finTurno.minusSeconds(1)))
    }

    @Test
    fun conElTurnoTerminadoSeOlvidaElFinGuardado() {
        assertTrue(olvida(ahoraServidor = finTurno))
        assertTrue(olvida(ahoraServidor = finTurno.plusSeconds(3_600)))
    }

    @Test
    fun antesDelTurnoValeLaMismaReglaQueParaEmpezarElEnvio() {
        // Es Horas.deServicio: desde poco antes del inicio, o desde que el servidor registró su llegada.
        assertFalse(olvida(ahoraServidor = inicioTurno.minus(Duration.ofMinutes(9)), llegada = "PENDIENTE"))
        assertTrue(olvida(ahoraServidor = inicioTurno.minus(Duration.ofMinutes(30)), llegada = "PENDIENTE"))
        assertFalse(olvida(ahoraServidor = inicioTurno.minus(Duration.ofMinutes(30)), llegada = "REGISTRADA"))
        assertTrue(olvida(ahoraServidor = inicioTurno.minus(Duration.ofHours(3)), llegada = "REGISTRADA"))
    }

    @Test
    fun conElEnvioFuncionandoElFinGuardadoNoSeToca() {
        // Ahí manda lo que el servidor le responde al propio envío (por ejemplo, en el doble turno).
        assertFalse(olvida(envioActivo = true, inicio = null, fin = null, llegada = null))
        assertFalse(olvida(envioActivo = true, ahoraServidor = finTurno.plusSeconds(60)))
        assertFalse(olvida(envioActivo = true))
    }

    // ------------------------------------------------------------------ el permiso según el Android

    @Test
    fun enAndroid8Y9NoHayPermisoAparte() {
        assertTrue(Reanudacion.tieneSegundoPlano(android = 26, concedido = false))
        assertTrue(Reanudacion.tieneSegundoPlano(android9, concedido = false))
    }

    @Test
    fun desdeAndroid10HaceFaltaQueElAgenteLoDe() {
        for (android in listOf(android10, android11, android14)) {
            assertFalse(Reanudacion.tieneSegundoPlano(android, concedido = false))
            assertTrue(Reanudacion.tieneSegundoPlano(android, concedido = true))
        }
    }

    // ------------------------------------------------------------------ el punto de la revisión del celular

    private fun punto(
        usaUbicacion: Boolean = true,
        android: Int = android14,
        precisa: Boolean = true,
        concedido: Boolean = false,
        puedePreguntar: Boolean = true,
    ) = Reanudacion.punto(usaUbicacion, android, precisa, concedido, puedePreguntar)

    @Test
    fun sinElAvisoAceptadoElPuntoNoAplica() {
        assertEquals(Reanudacion.Punto.NO_APLICA, punto(usaUbicacion = false))
        assertEquals(Reanudacion.Punto.NO_APLICA, punto(usaUbicacion = false, concedido = true))
        assertEquals(Reanudacion.Punto.NO_APLICA, punto(usaUbicacion = false, android = android9))
    }

    @Test
    fun enAndroid8Y9ElPuntoSaleBienSinPedirNada() {
        assertEquals(Reanudacion.Punto.SIN_PERMISO_APARTE, punto(android = 26))
        assertEquals(Reanudacion.Punto.SIN_PERMISO_APARTE, punto(android = android9, precisa = false))
    }

    @Test
    fun soloSePideCuandoYaTieneLaUbicacionNormal() {
        assertEquals(Reanudacion.Punto.PRIMERO_LA_PRECISA, punto(precisa = false))
        assertEquals(Reanudacion.Punto.PRIMERO_LA_PRECISA, punto(android = android10, precisa = false, puedePreguntar = false))
    }

    @Test
    fun siYaLoDioSaleConcedido() {
        assertEquals(Reanudacion.Punto.CONCEDIDO, punto(concedido = true))
        assertEquals(Reanudacion.Punto.CONCEDIDO, punto(concedido = true, puedePreguntar = false))
    }

    @Test
    fun sePideDesdeLaAppMientrasAndroidLoDeje() {
        assertEquals(Reanudacion.Punto.PEDIR, punto(android = android10))
        assertEquals(Reanudacion.Punto.PEDIR, punto(android = android11))
        assertEquals(Reanudacion.Punto.PEDIR, punto(android = android14))
        assertEquals(Reanudacion.Punto.IR_A_AJUSTES, punto(puedePreguntar = false))
    }

    // ------------------------------------------------------------------ lo que se le dice al agente

    @Test
    fun elNombreDeLaOpcionEsElDelCelularOElDeSiempre() {
        assertEquals("Permitir siempre", Reanudacion.opcion("  Permitir siempre "))
        assertEquals("Permitir todo el tiempo", Reanudacion.opcion(null))
        assertEquals("Permitir todo el tiempo", Reanudacion.opcion("   "))
    }

    @Test
    fun antesDePedirElPermisoSeExplicaParaQueEs() {
        for (enAjustes in listOf(false, true)) {
            val texto = Reanudacion.antesDePedir("Permitir siempre", enAjustes)
            assertTrue("Solo durante el turno", texto.contains("solo durante tu turno asignado"))
            assertTrue(
                "Para qué sirve",
                texto.contains("si el celular cierra la app en pleno turno, el envío de tu ubicación vuelve solo"),
            )
            assertTrue("Nada fuera del turno", texto.contains("Fuera de tu turno no se registra nada."))
            assertTrue("Es opcional", texto.contains("Es opcional: si no lo das, la app funciona igual."))
            assertTrue("Dice qué opción elegir, con el nombre del celular", texto.contains("elige «Permitir siempre»"))
        }
        assertTrue(Reanudacion.antesDePedir("Permitir siempre", enAjustes = true).contains("Permisos → Ubicación"))
        assertFalse(Reanudacion.antesDePedir("Permitir siempre", enAjustes = false).contains("Permisos → Ubicación"))
    }

    @Test
    fun elPuntoDiceSiempreQueEsOpcionalYQueFueraDelTurnoNoSeRegistraNada() {
        assertTrue(Reanudacion.TITULO.contains("(opcional)"))
        val opcion = Reanudacion.OPCION_POR_DEFECTO
        for (texto in listOf(Reanudacion.explicacion(opcion), Reanudacion.enAjustes(opcion), Reanudacion.concedido(opcion))) {
            assertTrue(texto, texto.contains("Es opcional"))
            assertTrue(texto, texto.contains("Fuera de tu turno no se registra nada."))
            assertTrue(texto, texto.contains("«Permitir todo el tiempo»"))
            assertTrue(texto, texto.endsWith("."))
        }
        assertTrue(Reanudacion.explicacion(opcion).contains("solo durante tu turno"))
        assertTrue(Reanudacion.enAjustes(opcion).contains("Permisos → Ubicación"))
        // Quien lo dio puede quitarlo cuando quiera.
        assertTrue(Reanudacion.concedido(opcion).contains("puedes quitarlo cuando quieras"))
        assertTrue(Reanudacion.SIN_PERMISO_APARTE.contains("Fuera de tu turno no se registra nada."))
        assertTrue(Reanudacion.PRIMERO_LA_PRECISA.contains("opcional"))
    }

    @Test
    fun dondeDiceQueVuelveSoloDiceTambienQueElCelularPuedeNoDejarlo() {
        // Android puede no dejar que el envío vuelva (sin «Alarmas y recordatorios», con la batería
        // restringida...). Entonces sale «Tu turno sigue», y el agente tiene que saber que hay que tocarlo.
        val siNoLoDeja = "Si el celular no lo deja, te saldrá el aviso «Tu turno sigue»: tócalo para continuar."
        val opcion = Reanudacion.OPCION_POR_DEFECTO
        val textos = mapOf(
            "el punto, antes de darlo" to Reanudacion.explicacion(opcion),
            "el punto, por los ajustes" to Reanudacion.enAjustes(opcion),
            "antes de pedirlo" to Reanudacion.antesDePedir(opcion, enAjustes = false),
            "antes de pedirlo, por los ajustes" to Reanudacion.antesDePedir(opcion, enAjustes = true),
            "ya concedido" to Reanudacion.concedido(opcion),
            "Android 8 y 9" to Reanudacion.SIN_PERMISO_APARTE,
        )
        for ((donde, texto) in textos) {
            val promesa = maxOf(texto.indexOf("vuelve solo"), texto.indexOf("volverá solo"))
            assertTrue("$donde promete que vuelve solo", promesa >= 0)
            assertTrue("$donde debe decir qué pasa si el celular no lo deja: $texto", texto.contains(siNoLoDeja))
            assertTrue("$donde: la advertencia va después de la promesa", texto.indexOf(siNoLoDeja) > promesa)
        }
        // Los textos que no prometen nada no la llevan.
        assertFalse(Reanudacion.PRIMERO_LA_PRECISA.contains("Tu turno sigue"))
        assertFalse(Reanudacion.NO_APLICA.contains("Tu turno sigue"))
    }
}
