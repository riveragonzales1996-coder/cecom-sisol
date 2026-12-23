package pe.cecom.agente.celular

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
 * Hallazgo 290: pruebas guardianas de las reglas críticas en la app. Leen el código y fallan si
 * alguien rompe una:
 *  - regla 8: pasado el fin del turno no se escucha, no se pide y no se guarda ninguna ubicación;
 *  - regla 1: la app no mide distancias ni compara con un radio (la geocerca la calcula el servidor);
 *  - regla 2: lo que se envía sale directo de la ubicación que dio Android, sin mover ni promediar.
 *
 * Si una falla porque se cambió el envío a propósito, primero hay que comprobar que la regla se
 * sigue cumpliendo en el código nuevo, y solo después ajustar la prueba.
 */
class ReglasDeUbicacionTest {

    private val servicio = archivo("celular/ServicioTurno.kt")

    // ------------------------------------------------------------------ regla 8: el fin del turno

    @Test
    fun elFinDelTurnoSeMiraConLaHoraDelServidor() {
        val fin = enUnaLinea(funcion(servicio, "private fun pasoElFin(): Boolean {"))
        assertTrue(fin.contains("val ahoraServidor = almacen.horaServidorMs("))
        assertTrue(fin.contains("return Cola.pasoElFin(almacen.finTurnoMs, ahoraServidor)"))
    }

    @Test
    fun alArrancarNoSeEscuchaSiElTurnoYaTermino() {
        val arranque = enUnaLinea(funcion(servicio, "override fun onStartCommand("))
        assertEquals(1, llamadas(arranque, "escuchar"))
        assertTrue("Antes de escuchar se mira el fin del turno", arranque.contains("if (!pasoElFin()) escuchar()"))
    }

    @Test
    fun elBucleNoPideUnaUbicacionNuevaPasadoElFin() {
        val bucle = enUnaLinea(funcion(servicio, "private suspend fun bucle("))
        val condicion = Regex("""if \(([^{}]*)\) \{ [^{}]*\{ ubicacionActual\(""").find(bucle)?.groupValues?.get(1)
        assertTrue("La ubicación nueva se pide solo si se cumple una condición", condicion != null)
        assertTrue("…y una es que el turno no haya terminado: $condicion", "!pasoElFin()" in condicion!!.split(" && "))
        assertFalse("…sin otra que la salte", condicion.contains("||"))
        assertEquals(1, llamadas(bucle, "ubicacionActual"))
    }

    @Test
    fun alTocarUnBotonNoSeTomaNingunaPasadoElFin() {
        // «Reportar mi llegada» y «Enviar mi reporte».
        val ahora = enUnaLinea(funcion(servicio, "private suspend fun ahora("))
        assertTrue("Lo primero que se mira es el fin", ahora.contains("val fresca = when { pasoElFin() -> null "))
        val antes = ahora.substringBefore("pasoElFin() -> null")
        assertFalse("Antes de mirarlo no se usa ninguna", antes.contains("ubicacionActual(") || antes.contains("ultimaGps"))
        assertEquals(1, llamadas(ahora, "ubicacionActual"))
    }

    @Test
    fun laVueltaNoGuardaNingunaPasadoElFin() {
        val vuelta = funcion(servicio, "private suspend fun vuelta(")
        assertTrue(vuelta.contains("val pasadoAlEmpezar = pasoElFin()"))
        val dentroDelTurno = bloque(vuelta, "if (!pasadoAlEmpezar) {")
        assertTrue(llamadas(dentroDelTurno, "guardar") > 0)
        // Todo lo que guarda en el servicio está ahí dentro: ni en la vuelta ni en otra función hay más.
        assertEquals("Se guarda sin mirar el fin del turno", llamadas(dentroDelTurno, "guardar"), llamadas(servicio, "guardar"))
        // Y a la cola solo se entra por guardar().
        val alAgregar = Regex("""\bagregar\(\s*Pendiente\(|\bcola\.agregar\(|ColaUbicaciones\.de\([^)]*\)\.agregar\(""")
        assertTrue(alAgregar.containsMatchIn(funcion(servicio, "private fun guardar(")))
        assertEquals(1, CodigoDeLaApp.todos().values.sumOf { alAgregar.findAll(it).count() })
    }

    @Test
    fun pasadoElFinLaVueltaDejaDeEscuchar() {
        val vuelta = enUnaLinea(funcion(servicio, "private suspend fun vuelta("))
        assertTrue(vuelta.contains("val pasado = Cola.pasoElFin(fin, ahoraServidor)"))
        assertTrue(vuelta.contains("if (sigueSeguir && !pasado) escuchar() else dejarDeEscuchar()"))
        assertEquals(1, llamadas(vuelta, "escuchar"))
    }

    @Test
    fun pasadoElFinNoSeAbreNingunaRafaga() {
        val recibir = enUnaLinea(funcion(servicio, "private fun recibir("))
        val alRecibir = Regex("""if \(([^{}]*!empezarRafaga\(ubicacion\))\) \{""").find(recibir)?.groupValues?.get(1)?.split(" || ").orEmpty()
        assertTrue("Primero el fin y después la ráfaga: $alRecibir", alRecibir.indexOf("pasoElFin()") in 0 until alRecibir.indexOf("!empezarRafaga(ubicacion)"))

        val deLaVuelta = enUnaLinea(funcion(servicio, "private fun recibirDeLaVuelta("))
        val primera = deLaVuelta.substringAfter("val primeraDelCiclo = ", "").substringBefore(" if (")
        assertTrue("La primera del ciclo mira el fin: $primera", "!pasoElFin()" in primera.split(" && "))
        assertFalse(primera.contains("||"))
        assertTrue(deLaVuelta.contains("if (!primeraDelCiclo || !empezarRafaga(ubicacion))"))
    }

    @Test
    fun noHayOtroSitioQueEscucheOPidaUnaUbicacionEnElEnvioDelTurno() {
        // Los sitios de las pruebas de arriba son todos los que hay: uno nuevo también debe mirar el fin.
        assertEquals("escuchar(): al arrancar y en la vuelta", 2, llamadas(servicio, "escuchar"))
        assertEquals("ubicacionActual(): en el bucle y al tocar un botón", 2, llamadas(servicio, "ubicacionActual"))
        assertEquals("empezarRafaga(): al recibir una del GPS", 2, llamadas(servicio, "empezarRafaga"))
        val pide = Regex("""requestLocationUpdates|requestSingleUpdate|getCurrentLocation|[gG]etLastKnownLocation|pedirLasDos""")
        val conocidos = listOf("private fun empezarBusqueda(", "private fun escuchar(", "private fun empezarRafaga(", "private suspend fun ubicacionActual(")
            .sumOf { pide.findAll(funcion(servicio, it)).count() }
        assertEquals("A Android solo se le pide desde esas cuatro funciones", conocidos, pide.findAll(servicio).count())
        assertTrue(conocidos >= 3)
        // En el resto de la app solo la piden la llegada y la emergencia, que las toca el agente.
        val archivos = CodigoDeLaApp.todos()
        assertEquals(
            setOf("celular/ServicioTurno.kt", "celular/UbicacionDeLlegada.kt", "celular/UbicacionDeEmergencia.kt"),
            archivos.filterValues { pide.containsMatchIn(it) }.keys,
        )
        for (toma in listOf("""UbicacionDeLlegada\.tomar\(""", """UbicacionDeEmergencia\.(reciente|nueva|tomar|pedir)\w*\(""")) {
            val quienes = archivos.filterValues { Regex(toma).containsMatchIn(it) }.keys
            assertTrue("Solo la pantalla la pide: $quienes", quienes.all { it == "EstadoApp.kt" })
        }
    }

    @Test
    fun laBusquedaLargaDelGpsMiraElFinDelTurnoYSeSuelta() {
        val empezar = enUnaLinea(funcion(servicio, "private fun empezarBusqueda("))
        assertTrue(empezar.contains("if (buscandoGps || !escuchando || !seguir || terminado || pasoElFin() || !Celular.tienePrecisa(this)) return"))
        val esperar = enUnaLinea(funcion(servicio, "private suspend fun esperarBusqueda("))
        assertTrue("Se vuelve a mirar mientras busca", esperar.contains("while (buscandoGps && !terminado && !pasoElFin()"))
        assertTrue("Siempre se suelta", esperar.contains("finally { withContext(NonCancellable + Dispatchers.Main) { soltarBusqueda() } }"))
        assertTrue("También al dejar de escuchar", funcion(servicio, "private fun dejarDeEscuchar(").contains("soltarBusqueda()"))
        // El bucle la usa: si no responde en la espera, se busca, y la cuenta vuelve a cero al encontrarlo.
        val bucle = enUnaLinea(funcion(servicio, "private suspend fun bucle("))
        assertTrue(bucle.contains("if (Cola.tocaBuscarGps(vueltasSinGps)) withContext(Dispatchers.Main) { empezarBusqueda() }"))
        assertTrue(bucle.contains("delay(espera - esperarBusqueda(espera))"))
        assertTrue(enUnaLinea(funcion(servicio, "private fun recibirDelGps(")).contains("recibir(ubicacion) vueltasSinGps = 0 soltarBusqueda()"))
        // Cada oyente se pide en un solo sitio: repetir el pedido con el mismo dejaba el anterior
        // encendido todo el turno en Android 8, 9 y 10.
        for (oyente in listOf("oyenteGps", "oyenteRed", "oyenteBusqueda", "oyenteRafaga")) {
            val pedidos = Regex("""requestLocationUpdates\([^;{}]*?\b$oyente\b""").findAll(servicio).count()
            assertEquals(oyente, 1, pedidos)
        }
    }

    // ------------------------------------------------------------------ del Wi-Fi al GPS (hallazgo 291)

    @Test
    fun laDelGpsNoEsperaElCicloSiguienteEnNingunaDeLasTresPuertas() {
        // Con una sola puerta sin la regla, la del GPS que llega tarde se vuelve a descartar.
        val recibir = enUnaLinea(funcion(servicio, "private fun recibir("))
        assertTrue(recibir.contains("if (!Cola.tocaEscuchar(ultimaGuardada, reloj, Cola.Fuente.GPS, intervaloSeg)) {"))
        val deLaVuelta = enUnaLinea(funcion(servicio, "private fun recibirDeLaVuelta("))
        assertTrue(deLaVuelta.contains("Cola.tocaEscuchar(ultimaGuardada, relojDe(ubicacion), Cola.Fuente.GPS, intervaloSeg)"))
        val guardar = enUnaLinea(funcion(servicio, "private fun guardar("))
        assertTrue(guardar.contains("if (!forzar && !Cola.tocaGuardar(ultima, reloj, fuente, precision, intervaloSeg)) return"))
        assertTrue(guardar.contains("ultimaGuardada = Cola.trasGuardar(ultima, reloj, fuente, precision, intervaloSeg, forzada = forzar)"))
        assertFalse("Nadie decide mirando solo la hora", servicio.contains("Cola.conviene("))
        assertEquals("La última guardada se anota en un solo sitio", 1, Regex("""\bultimaGuardada = """).findAll(servicio).count())
    }

    // ------------------------------------------------------------------ reglas 1 y 2 en toda la app

    /** Medir una distancia: lo de Android, o la fórmula hecha a mano (senos, cosenos, radio de la Tierra). */
    private val mideDistancia = Regex(
        """\bdistance(To|Between)\b|haversine|addProximityAlert|geofenc|\b(sin|cos|tan|asin|acos|atan2?|hypot|toRadians)\s*\(|\b6[_.]?37[18]""",
        RegexOption.IGNORE_CASE,
    )

    /** Comparar con un radio o con una distancia. */
    private val comparaConRadio = Regex(
        """\w*(radio|radius|distancia|distance)\w*(\(\))?[?!]*\s*[<>]=?\s|\s[<>]=?\s*[\w.]*(radio|radius|distancia|distance)""",
        RegexOption.IGNORE_CASE,
    )

    /** Hacer cuentas con una latitud o una longitud: promediar, mover, restar dos, juntar las de varias. */
    private val cuentaConCoordenadas = Regex(
        """(latitude?|longitude?)\w*(\(\))?[)?!]*\s*([-+*/](?!>)|\})|[-+*/]\s*[\w.?!(]*(latitude?|longitude?)""",
        RegexOption.IGNORE_CASE,
    )

    /** Fabricar una ubicación, o cambiar los números de una lectura ya armada. */
    private val fabricaUbicacion = Regex(
        """\bLocation\(|\bcopy\([^)]*\b(latitud|longitud|precision)\b|\bset(Latitude|Longitude|Accuracy)\b|\b(latitude|longitude|accuracy)\s*=(?!=)""",
    )

    private fun donde(patron: Regex): List<String> = CodigoDeLaApp.todos().flatMap { (nombre, codigo) ->
        codigo.lines().filter { patron.containsMatchIn(it) }.map { "$nombre: ${it.trim()}" }
    }

    @Test
    fun laAppNoMideDistanciasNiDecideLaGeocerca() {
        assertEquals("La app no mide distancias (regla 1)", emptyList<String>(), donde(mideDistancia))
        assertEquals("La app no compara con un radio (regla 1)", emptyList<String>(), donde(comparaConRadio))
    }

    @Test
    fun laAppNoHaceCuentasConLasCoordenadasNiFabricaUbicaciones() {
        assertEquals("La app no hace cuentas con latitudes ni longitudes (regla 2)", emptyList<String>(), donde(cuentaConCoordenadas))
        assertEquals("La app no fabrica ni cambia ubicaciones (regla 2)", emptyList<String>(), donde(fabricaUbicacion))
    }

    @Test
    fun lasGuardianasReconocenLoProhibido() {
        fun detecta(patron: Regex, vararg ejemplos: String) =
            ejemplos.forEach { assertTrue("Debería detectar: $it", patron.containsMatchIn(it)) }
        detecta(
            mideDistancia,
            "if (ubicacion.distanceTo(sede) < 100) return",
            "Location.distanceBetween(a, b, c, d, resultado)",
            "val a = sin(dLat / 2) * sin(dLat / 2)",
            "val arco = 2 * Math.asin(Math.sqrt(a))",
            "val tierra = 6_371_000.0",
        )
        detecta(
            comparaConRadio,
            "if (metros <= sede.radioM) return",
            "if (radio > metros) return",
            "dentro = distancia < 80",
            "llegada.distanciaM!! >= 100",
        )
        detecta(
            cuentaConCoordenadas,
            "latitud = (a.latitude + b.latitude) / 2,",
            "latitud = ubicacion.latitude * 0.5,",
            "val salto = abs(anterior.longitude - nueva.longitude)",
            "val media = lecturas.map { it.latitude }.average()",
            "latitud = suma / 3 + l.getLatitude(),",
        )
        detecta(
            fabricaUbicacion,
            "val media = Location(\"gps\")",
            "p.copy(latitud = otra)",
            "media.apply { latitude = x }",
            "l.setLongitude(x)",
        )
        // Y lo que hoy hace la app no es nada de eso.
        for (bueno in listOf(
            "latitud = ubicacion.latitude,",
            "if (!Cola.valida(l.latitude, l.longitude, precision)) return null",
            "Equipo(\"RADIO\", \"Radio\"),",
        )) {
            for (patron in listOf(mideDistancia, comparaConRadio, cuentaConCoordenadas, fabricaUbicacion)) {
                assertFalse("No debería detectar: $bueno", patron.containsMatchIn(bueno))
            }
        }
    }

    // ------------------------------------------------------------------ regla 2: directo de Android

    /** Exige que la lectura que arma [funcion] lleve los números de [ubicacion] tal como los dio Android. */
    private fun exigirDirecto(donde: String, codigo: String, ubicacion: String) {
        val funcion = enUnaLinea(codigo)
        fun valores(nombre: String) = Regex("""[(,] ?$nombre = ([^,]+),""").findAll(funcion).map { it.groupValues[1] }.toList()
        assertEquals("La latitud de $donde", listOf("$ubicacion.latitude"), valores("latitud"))
        assertEquals("La longitud de $donde", listOf("$ubicacion.longitude"), valores("longitud"))
        assertEquals("La precisión de $donde", listOf("precision"), valores("precision"))
        assertTrue(
            "…y esa precisión es la que declara la ubicación",
            funcion.contains("val precision = if ($ubicacion.hasAccuracy()) $ubicacion.accuracy.toDouble() else SIN_PRECISION "),
        )
        // La ubicación es la que recibe la función: no se cambia por otra a la mitad.
        assertTrue(Regex("""\b$ubicacion: Location\b""").containsMatchIn(funcion.substringBefore("{")))
        assertFalse(Regex("""\b$ubicacion = |va[lr] $ubicacion\b|va[lr] precision: |precision\.""").containsMatchIn(funcion))
    }

    @Test
    fun loQueSeEnviaSaleDirectoDeLaUbicacionDeAndroid() {
        val llegada = archivo("celular/UbicacionDeLlegada.kt")
        exigirDirecto("ServicioTurno.guardar", funcion(servicio, "private fun guardar("), "ubicacion")
        exigirDirecto("UbicacionDeLlegada.convertir", funcion(llegada, "private fun convertir("), "l")
        // Sin precisión informada va un número enorme: poca confianza en el servidor (regla 3).
        for (codigo in listOf(servicio, llegada)) assertTrue(codigo.contains("const val SIN_PRECISION = 9999.0"))
        // No hay otro sitio que arme una lectura; la cola solo devuelve lo que se guardó.
        val sitios = CodigoDeLaApp.todos().filterValues { Regex("""(?<!class )\bPendiente\(""").containsMatchIn(it) }.keys
        assertEquals(setOf("celular/ServicioTurno.kt", "celular/UbicacionDeLlegada.kt", "datos/ColaUbicaciones.kt"), sitios)
    }
}
