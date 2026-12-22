package pe.cecom.agente.logica

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** F2.4: cómo se achica una foto y qué pasa con la ubicación de una emergencia (D204). */
class OcurrenciaYEmergenciaTest {

    @Test
    fun laFotoSeAchicaSinDeformarse() {
        // Una foto de 12 megapíxeles se abre a la mitad y queda en 1600 de lado mayor.
        assertEquals(2, FotoReglas.muestreo(4000, 3000))
        assertEquals(Pair(1600, 1200), FotoReglas.medidas(2000, 1500))
        // De pie también.
        assertEquals(Pair(1200, 1600), FotoReglas.medidas(1500, 2000))
        // Una de 8000 se abre a la cuarta parte.
        assertEquals(4, FotoReglas.muestreo(8000, 6000))
        // Una chica no se toca.
        assertEquals(1, FotoReglas.muestreo(800, 600))
        assertEquals(Pair(800, 600), FotoReglas.medidas(800, 600))
        // Medidas imposibles no rompen nada.
        assertEquals(1, FotoReglas.muestreo(0, 600))
        // Siempre por debajo de los 700 KB del servidor.
        assertTrue(FotoReglas.BYTES_MAXIMOS < 700_000)
    }

    @Test
    fun laUbicacionDeLaEmergencia() {
        // En su turno, con el aviso aceptado: va sola.
        assertEquals(EmergenciaReglas.Ubicacion.AUTOMATICA, EmergenciaReglas.ubicacion(true, true, true))
        // Fuera de turno, o sin el aviso aceptado: elige el agente (D204).
        assertEquals(EmergenciaReglas.Ubicacion.ELIGE, EmergenciaReglas.ubicacion(false, true, true))
        assertEquals(EmergenciaReglas.Ubicacion.ELIGE, EmergenciaReglas.ubicacion(true, false, true))
        // Sin permiso de ubicación sale igual, sin ella.
        assertEquals(EmergenciaReglas.Ubicacion.SIN_PERMISO, EmergenciaReglas.ubicacion(true, true, false))
        // Una ubicación nueva se envía solo si es mejor.
        assertTrue(EmergenciaReglas.mejor(null, 30.0))
        assertTrue(EmergenciaReglas.mejor(25.0, 8.0))
        assertFalse(EmergenciaReglas.mejor(8.0, 25.0))
    }

    @Test
    fun laUbicacionDeUnaPulsacionAnteriorNoTapaALaNueva() {
        val ahora = 50 * 60_000L
        // En la misma pulsación (la que el celular ya tenía y, a los segundos, la del GPS): solo si es mejor.
        assertTrue(EmergenciaReglas.reemplaza(25.0, ahora - 2 * 60_000L, 8.0, ahora))
        assertFalse(EmergenciaReglas.reemplaza(8.0, ahora - 2 * 60_000L, 25.0, ahora))
        assertFalse(EmergenciaReglas.reemplaza(8.0, ahora - 150_000L, 25.0, ahora))
        // Hallazgo 201: la de una pulsación de hace 20 minutos se reemplaza aunque fuera más precisa:
        // el agente pudo moverse.
        assertTrue(EmergenciaReglas.reemplaza(5.0, ahora - 20 * 60_000L, 30.0, ahora))
        // Sin ninguna antes, siempre va.
        assertTrue(EmergenciaReglas.reemplaza(null, null, 60.0, ahora))
        // Una hora rara del celular (la «nueva» parece más vieja) no reemplaza a una mejor.
        assertFalse(EmergenciaReglas.reemplaza(5.0, ahora, 30.0, ahora - 20 * 60_000L))
    }

    @Test
    fun atendidaEsSoloSiAtendieronEstaEmergencia() {
        val pulso = java.time.Instant.parse("2026-12-21T23:10:00Z")
        val antes = pulso.minusSeconds(40)
        // Hallazgo 206: atendieron la anterior hace 40 segundos y esta todavía no salió (sin señal).
        assertFalse(EmergenciaReglas.atendida(recibida = false, atendidaEn = antes, atendidaAntes = antes, desde = pulso))
        // Ya llegó, pero lo único que el celular sabe es la atención de la anterior: no es de esta.
        assertFalse(EmergenciaReglas.atendida(recibida = true, atendidaEn = antes, atendidaAntes = antes, desde = pulso))
        // El centro de control atendió esta.
        assertTrue(EmergenciaReglas.atendida(recibida = true, atendidaEn = pulso.plusSeconds(90), atendidaAntes = antes, desde = pulso))
        assertTrue(EmergenciaReglas.atendida(recibida = true, atendidaEn = pulso.plusSeconds(90), atendidaAntes = null, desde = pulso))
        // La hora que el celular calcula puede ir unos segundos adelantada: igual cuenta.
        assertTrue(EmergenciaReglas.atendida(recibida = true, atendidaEn = pulso.minusSeconds(30), atendidaAntes = null, desde = pulso))
        // Una atención de hace una hora es de otra emergencia, aunque el celular no la conociera.
        assertFalse(EmergenciaReglas.atendida(recibida = true, atendidaEn = pulso.minusSeconds(3600), atendidaAntes = null, desde = pulso))
        // Sin atender.
        assertFalse(EmergenciaReglas.atendida(recibida = true, atendidaEn = null, atendidaAntes = antes, desde = pulso))
    }

    @Test
    fun laEmergenciaEnviadaSinConexionSeCuentaConLaHoraDelServidorQueElCelularGuardo() {
        // Segunda revisión de la auditoría (sobre el hallazgo 230): desde «Sin conexión» la app no
        // tiene en memoria la hora del servidor. Antes se tomaba la del celular: con el celular 10
        // minutos adelantado, lo que el centro de control atendía a los 3 minutos quedaba «antes»
        // de la pulsación y la pantalla nunca pasaba a «Atendida».
        val servidor = java.time.Instant.parse("2026-12-21T23:10:00Z")
        val celularAdelantado = servidor.plusSeconds(600)
        val atendidaEn = servidor.plusSeconds(180)

        // Así fallaba: con la hora del celular, la atención real no contaba.
        assertFalse(EmergenciaReglas.atendida(recibida = true, atendidaEn = atendidaEn, atendidaAntes = null, desde = celularAdelantado))

        // Ahora, sin hora en memoria, vale la que el celular guardó de la última respuesta del servidor.
        val desde = EmergenciaReglas.desde(enMemoria = null, guardadaMs = servidor.toEpochMilli(), celular = celularAdelantado)
        assertEquals(servidor, desde)
        assertTrue(EmergenciaReglas.atendida(recibida = true, atendidaEn = atendidaEn, atendidaAntes = null, desde = desde))

        // Con la hora en memoria (la app ya leyó el inicio), esa primero, como siempre.
        val enMemoria = servidor.plusSeconds(2)
        assertEquals(enMemoria, EmergenciaReglas.desde(enMemoria = enMemoria, guardadaMs = servidor.toEpochMilli(), celular = celularAdelantado))
        // Sin ninguna de las dos (celular recién reiniciado), no queda más que la del celular.
        assertEquals(celularAdelantado, EmergenciaReglas.desde(enMemoria = null, guardadaMs = null, celular = celularAdelantado))
    }

    @Test
    fun alEnviarLaEmergenciaSeUsaEsaRegla() {
        // La regla de arriba no sirve si la app no la usa.
        val rutas = listOf("src/main/", "app/src/main/", "app-android/app/src/main/").map { it + "java/pe/cecom/agente/EstadoApp.kt" }
        val estado = (rutas.map { java.io.File(it) }.firstOrNull { it.isFile } ?: throw AssertionError("No se encontró EstadoApp.kt")).readText()
        val enviar = estado.substring(estado.indexOf("fun enviarEmergencia("), estado.indexOf("FaseEmergencia.ENVIANDO,"))
        assertTrue(enviar.contains("val desde = EmergenciaReglas.desde("))
        assertTrue(enviar.contains("enMemoria = horaServidor(),"))
        assertTrue(enviar.contains("guardadaMs = almacen.horaServidorMs(SystemClock.elapsedRealtime(), Celular.arranque(contexto)),"))
    }

    @Test
    fun laSegundaPulsacionLlevaTambienLoDeLaPrimera() {
        // Hallazgos 193 y 201: primero lo que acaba de escribir, después a qué hora pulsó antes y qué escribió.
        assertEquals(
            "Entraron dos · Pulsó también a las 18:05 · Me amenazan",
            EmergenciaReglas.textoJunto("Entraron dos", "Me amenazan", "18:05", 300),
        )
        // Sin texto en ninguna: queda la hora de la primera pulsación.
        assertEquals("Pulsó también a las 18:05", EmergenciaReglas.textoJunto(null, null, "18:05", 300))
        assertEquals("Pulsó también a las 18:05 · Me amenazan", EmergenciaReglas.textoJunto(null, "Me amenazan", "18:05", 300))
        assertEquals("Ayuda · Pulsó también a las 18:05", EmergenciaReglas.textoJunto("Ayuda", " ", "18:05", 300))
        // El mismo texto dos veces no se repite.
        assertEquals("Ayuda · Pulsó también a las 18:05", EmergenciaReglas.textoJunto("Ayuda", "Ayuda", "18:05", 300))
        // Tres pulsaciones: se conservan las horas de las dos anteriores.
        val segunda = EmergenciaReglas.textoJunto("Dos", "Uno", "18:05", 300)
        assertEquals(
            "Tres · Pulsó también a las 18:09 · Dos · Pulsó también a las 18:05 · Uno",
            EmergenciaReglas.textoJunto("Tres", segunda, "18:09", 300),
        )
        // El servidor guarda 300 letras: se corta lo más antiguo, nunca lo que acaba de escribir.
        val largo = EmergenciaReglas.textoJunto("N".repeat(280), "A".repeat(280), "18:05", 300)
        assertEquals(300, largo.length)
        assertTrue(largo.startsWith("N".repeat(280) + " · Pulsó"))
    }

    @Test
    fun unaEmergenciaQueNoSalioVenceALosTreintaMinutos() {
        assertTrue(EmergenciaReglas.vigente(0L, 29 * 60_000L))
        assertFalse(EmergenciaReglas.vigente(0L, 31 * 60_000L))
        // Un reloj que va para atrás no la deja vigente para siempre.
        assertFalse(EmergenciaReglas.vigente(10_000L, 0L))
    }

    @Test
    fun unaEmergenciaNoSePierdeSiElServidorPideEsperar() {
        // Revisión de la F2: con «espera un minuto» (tope de pedidos del celular) o el servidor
        // ocupado se sigue intentando.
        assertTrue(EmergenciaReglas.seReintenta(429, "DEMASIADAS_PETICIONES"))
        assertTrue(EmergenciaReglas.seReintenta(500, ""))
        assertTrue(EmergenciaReglas.seReintenta(503, ""))
        // Hallazgo 188: el tope por conexión (D225), que comparten los celulares de una misma red,
        // también es «espera»: la emergencia no se borra.
        assertTrue(EmergenciaReglas.seReintenta(429, "DEMASIADOS_INTENTOS"))
        assertTrue(EmergenciaReglas.seReintenta(429, ""))
        // La sexta en 10 minutos es un rechazo (D206): el agente ve «llama a la central».
        assertFalse(EmergenciaReglas.seReintenta(429, "DEMASIADAS_EMERGENCIAS"))
        // Un rechazo de verdad (datos inválidos, ya no existe) no se reintenta.
        assertFalse(EmergenciaReglas.seReintenta(400, "DATOS_INVALIDOS"))
        assertFalse(EmergenciaReglas.seReintenta(404, ""))
        assertFalse(EmergenciaReglas.seReintenta(409, ""))
    }

    @Test
    fun laEdadDeLaEmergenciaNoDependeDeLaHoraDelCelular() {
        // Hallazgo 186: sin reiniciar el celular vale su reloj interno, aunque la hora del celular
        // haya cambiado (aquí retrocedió una hora al volver la señal).
        val edad = EmergenciaReglas.edadMs(
            creadaMs = 10_000_000L,
            ahoraMs = 10_000_000L - 3_600_000L,
            relojCreadaMs = 500_000L,
            relojAhoraMs = 500_000L + 5 * 60_000L,
            mismoArranque = true,
        )
        assertEquals(5 * 60_000L, edad)
        assertTrue(EmergenciaReglas.vigenteConEdad(edad))
        // Si el celular se reinició, vale la hora del celular.
        assertEquals(
            31 * 60_000L,
            EmergenciaReglas.edadMs(0L, 31 * 60_000L, 500_000L, 1_000L, mismoArranque = false),
        )
        assertFalse(EmergenciaReglas.vigenteConEdad(31 * 60_000L))
        // Una guardada por la versión anterior (sin reloj interno) se mide con la hora del celular.
        assertEquals(60_000L, EmergenciaReglas.edadMs(0L, 60_000L, null, 9_999L, mismoArranque = true))
    }

    @Test
    fun elAvisoDeQueNoSalioSuenaCuandoYaVencio() {
        // Hallazgo 194: la alarma se pone al guardar la emergencia, y otra vez al abrir la app o al
        // encender el celular. Suene cuando suene, la emergencia ya venció y se puede avisar.
        for (minutos in listOf(0L, 1L, 10L, 29L, 30L)) {
            val edad = minutos * 60_000L
            assertFalse(EmergenciaReglas.vigenteConEdad(edad + EmergenciaReglas.esperaDelAvisoMs(edad)))
        }
        assertEquals(30 * 60_000L + EmergenciaReglas.MARGEN_AVISO_MS, EmergenciaReglas.esperaDelAvisoMs(0L))
        // Un envío que empezó justo antes de los 30 minutos puede tardar 30 segundos en responder.
        assertTrue(EmergenciaReglas.MARGEN_AVISO_MS > 30_000L)
        // Una hora rara del celular no deja el aviso para dentro de horas.
        assertEquals(EmergenciaReglas.MARGEN_AVISO_MS, EmergenciaReglas.esperaDelAvisoMs(99 * 60_000L))
        assertEquals(EmergenciaReglas.esperaDelAvisoMs(0L), EmergenciaReglas.esperaDelAvisoMs(-5 * 60_000L))
    }

    @Test
    fun enLaEmergenciaElGpsNoSeLlevaTodaLaEspera() {
        // Hallazgo 215: bajo techo el GPS no responde. Si se le esperaban los 30 segundos enteros, el
        // corte se llevaba también la ubicación de la red y la emergencia salía sin ubicación.
        val total = EmergenciaReglas.ESPERA_UBICACION_MS
        assertEquals(20_000L, EmergenciaReglas.esperaDelGpsMs(total, tambienLaRed = true))
        assertEquals(28_000L, EmergenciaReglas.esperaDeLaRedMs(total))
        assertTrue(EmergenciaReglas.esperaDelGpsMs(total, tambienLaRed = true) < EmergenciaReglas.esperaDeLaRedMs(total))
        assertTrue(EmergenciaReglas.esperaDeLaRedMs(total) < total)
        // Sin red a quien preguntar, el GPS tiene casi todo el tiempo (pero siempre menos que el total).
        assertEquals(28_000L, EmergenciaReglas.esperaDelGpsMs(total, tambienLaRed = false))
        assertEquals(0L, EmergenciaReglas.esperaDeLaRedMs(0))
    }

    @Test
    fun unaOcurrenciaQueNoSalioEsperaCincoMinutosAntesDeReintentar() {
        // Hallazgo 256: antes la foto se volvía a subir entera en cada vuelta del envío (cada 2 minutos).
        assertEquals(5 * 60_000L, Subidas.PAUSA_TRAS_FALLO_MS)
        assertEquals(90_000L, Subidas.TOPE_ARCHIVO_MS)
        assertTrue("Sin fallo anotado se intenta", Subidas.tocaReintentar(null, 1_000))
        assertFalse(Subidas.tocaReintentar(falloRelojMs = 1_000, ahoraRelojMs = 1_000))
        assertFalse("La vuelta siguiente (2 minutos) no la reintenta", Subidas.tocaReintentar(1_000, 121_000))
        assertFalse(Subidas.tocaReintentar(1_000, 300_999))
        assertTrue(Subidas.tocaReintentar(1_000, 301_000))
        // El celular se reinició (el reloj interno volvió a empezar): se intenta.
        assertTrue(Subidas.tocaReintentar(900_000, 5_000))
    }
}
