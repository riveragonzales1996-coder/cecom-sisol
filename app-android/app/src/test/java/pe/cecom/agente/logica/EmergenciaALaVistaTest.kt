package pe.cecom.agente.logica

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Hallazgos 230 y 242: el botón EMERGENCIA está también en «Sin conexión» y en el aviso de uso de
 * la ubicación, y lo que dice la pantalla de la emergencia no afirma lo que la app no sabe. Las
 * pantallas se leen tal cual (no se pueden dibujar sin un celular): corre aquí y en GitHub.
 */
class EmergenciaALaVistaTest {

    private val pantallas: String by lazy {
        val relativo = "java/pe/cecom/agente/ui/Pantallas.kt"
        val rutas = listOf("src/main/$relativo", "app/src/main/$relativo", "app-android/app/src/main/$relativo")
        val archivo = rutas.map { File(it) }.firstOrNull { it.isFile }
            ?: throw AssertionError("No se encontró $relativo desde ${File(".").absolutePath}")
        archivo.readText()
    }

    /** El código de una pantalla: desde su nombre hasta la siguiente función de pantalla. */
    private fun pantalla(nombre: String): String {
        val desde = pantallas.indexOf("private fun $nombre(")
        assertTrue("No existe la pantalla $nombre", desde >= 0)
        val hasta = pantallas.indexOf("\n@Composable", desde)
        return if (hasta < 0) pantallas.substring(desde) else pantallas.substring(desde, hasta)
    }

    private val boton = "BotonEmergencia(\"EMERGENCIA\", estado::abrirEmergencia)"

    @Test
    fun sinConexionTieneElBotonDeEmergencia() {
        // Hallazgo 230: quien abría la app con señal débil quedaba en «Sin conexión» con un solo
        // botón, «Reintentar», aunque la emergencia se guarda y se envía sola sin los datos del inicio.
        val codigo = pantalla("PantallaSinConexion")
        assertTrue("«Sin conexión» debe tener el botón EMERGENCIA", codigo.contains(boton))
        assertTrue("Solo si el celular está registrado", codigo.contains("estado.emergenciaSinConexion()"))
        assertTrue("Arriba, antes de «Reintentar»", codigo.indexOf(boton) < codigo.indexOf("\"Reintentar\""))
    }

    @Test
    fun elAvisoDeUbicacionTieneElBotonDeEmergenciaArriba() {
        // Hallazgo 242: con el aviso pendiente la app obliga a quedarse en esa pantalla. Para llegar
        // a la emergencia había que leer el texto, marcar «He leído» y responder (con conexión).
        val codigo = pantalla("PantallaAviso")
        assertTrue("El aviso debe tener el botón EMERGENCIA", codigo.contains(boton))
        // Antes del texto legal y de cualquier condición: se ve sin bajar y sin haber respondido.
        assertTrue(codigo.indexOf(boton) < codigo.indexOf("aviso.texto"))
        assertTrue(codigo.indexOf(boton) < codigo.indexOf("if (aviso == null)"))
        assertFalse(codigo.substring(0, codigo.indexOf(boton)).contains("PENDIENTE"))
    }

    @Test
    fun elInicioLoSigueTeniendo() {
        assertTrue(pantalla("PantallaInicio").contains(boton))
    }

    @Test
    fun laEmergenciaNoDiceQueNoAceptoSiLaAppNoLoSabe() {
        val neutro = "Tú eliges si va tu ubicación de este momento. Es solo esta vez, no un rastreo."
        // Hallazgo 230: abierta desde «Sin conexión» la app no leyó su respuesta al aviso. Antes
        // decía «No aceptaste el aviso de ubicación», y podía no ser cierto.
        assertEquals(neutro, EmergenciaReglas.textoElige(null))
        // Hallazgo 242: con un aviso nuevo pendiente todavía no respondió ni que sí ni que no.
        assertEquals(neutro, EmergenciaReglas.textoElige("PENDIENTE"))
        // Lo que sí se sabe se dice como antes.
        assertTrue(EmergenciaReglas.textoElige("NO_ACEPTO").startsWith("No aceptaste el aviso de ubicación: tú eliges"))
        assertTrue(EmergenciaReglas.textoElige("ACEPTO").startsWith("Estás fuera de tu turno: tú eliges"))
        // En todos los casos queda claro que elige él y que es solo esa vez (regla 8).
        for (respuesta in listOf(null, "PENDIENTE", "NO_ACEPTO", "ACEPTO")) {
            val texto = EmergenciaReglas.textoElige(respuesta)
            assertTrue(texto.contains("eliges si va tu ubicación de este momento"))
            assertTrue(texto.endsWith("Es solo esta vez, no un rastreo."))
        }
        // La pantalla usa ese texto (no uno propio).
        assertTrue(pantalla("PantallaEmergencia").contains("EmergenciaReglas.textoElige("))
    }

    @Test
    fun laUbicacionDeUnaPulsacionAnteriorNoSaleDespuesDeUnaMasNueva() {
        // Hallazgo 281: el centro de control ve la última que le llegó. Con mala señal, los reintentos
        // de la primera pulsación podían llegar después de la segunda y tapar dónde está el agente.
        val relativo = "java/pe/cecom/agente/EstadoApp.kt"
        val codigo = listOf("src/main/$relativo", "app/src/main/$relativo", "app-android/app/src/main/$relativo")
            .map { File(it) }.first { it.isFile }.readText()
        assertTrue("Cada pulsación tiene un número mayor", codigo.contains("val pulsacion = ++pulsaciones"))
        assertTrue(codigo.contains("if (rapida != null) pulsacionConUbicacion = pulsacion"))
        // Si ya hay una más nueva con ubicación, la anterior ni empieza ni le quita el sitio; y antes
        // de cada intento se vuelve a mirar.
        assertTrue(
            Regex(
                """if \(pulsacionConUbicacion > pulsacion\) return@launch\s+pulsacionConUbicacion = pulsacion\s+""" +
                    """repeat\(6\) \{\s+if \(pulsacionConUbicacion != pulsacion\) return@launch\s+when \(""",
            ).containsMatchIn(codigo),
        )
        assertEquals("Se anota solo en esos dos sitios", 2, Regex("""\bpulsacionConUbicacion = pulsacion\b""").findAll(codigo).count())
    }
}
