package pe.cecom.agente.logica

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pe.cecom.agente.datos.BorradorGuardado
import pe.cecom.agente.datos.Pendientes
import pe.cecom.agente.logica.Borradores.AlAbrir

/**
 * Hallazgo 244: la ocurrencia a medio escribir no se pierde si Android cierra la app con la cámara
 * delante. Aquí, lo que se decide sin un celular; lo demás (la cámara, el cierre de la app) solo se
 * puede comprobar en un celular con «No mantener actividades».
 */
class BorradoresTest {

    private val ahora = 1_800_000_000_000L
    private val minuto = 60_000L
    private val hora = 60 * minuto

    private fun codigo(relativo: String): String {
        val rutas = listOf("src/main/$relativo", "app/src/main/$relativo", "app-android/app/src/main/$relativo")
        val archivo = rutas.map { File(it) }.firstOrNull { it.isFile }
            ?: throw AssertionError("No se encontró $relativo desde ${File(".").absolutePath}")
        return archivo.readText()
    }

    @Test
    fun seRetomaLoQueQuedoAMediasAlAbrirLaCamara() {
        // El caso de la ficha: escribió, abrió la cámara, Android cerró la app y la cámara dejó la foto.
        assertEquals(
            AlAbrir.RETOMAR,
            Borradores.alAbrir(ahora - 2 * minuto, ahora, yaGuardada = false, texto = "Rompieron la luna", fotos = 0, fotoDeLaCamara = true),
        )
        // Con solo el texto, con solo fotos ya achicadas o con solo la foto de la cámara, también.
        assertEquals(AlAbrir.RETOMAR, Borradores.alAbrir(ahora - minuto, ahora, false, "Puerta abierta", 0, false))
        assertEquals(AlAbrir.RETOMAR, Borradores.alAbrir(ahora - minuto, ahora, false, "", 2, false))
        assertEquals(AlAbrir.RETOMAR, Borradores.alAbrir(ahora - minuto, ahora, false, "  ", 0, true))
        // Dentro del mismo turno sigue valiendo.
        assertEquals(AlAbrir.RETOMAR, Borradores.alAbrir(ahora - 11 * hora, ahora, false, "Puerta abierta", 1, false))
    }

    @Test
    fun noResucitaUnBorradorViejoNiVacio() {
        // Pasado un turno (12 horas) ya no se retoma: se descarta con sus fotos.
        assertEquals(AlAbrir.DESCARTAR, Borradores.alAbrir(ahora - 13 * hora, ahora, false, "Puerta abierta", 2, true))
        assertEquals(AlAbrir.DESCARTAR, Borradores.alAbrir(ahora - Borradores.VENCE_MS - 1, ahora, false, "Puerta abierta", 0, false))
        assertEquals(AlAbrir.RETOMAR, Borradores.alAbrir(ahora - Borradores.VENCE_MS, ahora, false, "Puerta abierta", 0, false))
        // Abrió la pantalla y no escribió ni tomó nada: la app abre en el inicio, como siempre.
        assertEquals(AlAbrir.DESCARTAR, Borradores.alAbrir(ahora - minuto, ahora, false, "", 0, false))
        assertEquals(AlAbrir.DESCARTAR, Borradores.alAbrir(ahora - minuto, ahora, false, "   \n", 0, false))
        // Si corrigieron la hora del celular hacia atrás, no por eso se pierde lo escrito.
        assertEquals(AlAbrir.RETOMAR, Borradores.alAbrir(ahora + 5 * minuto, ahora, false, "Puerta abierta", 0, false))
    }

    @Test
    fun siYaQuedoGuardadaParaEnviarseNoSeTocanSusFotos() {
        // La app se cerró justo después de guardar la ocurrencia: no es un borrador, y sus fotos
        // hacen falta para enviarla. Aunque esté vencida o vacía, nunca «descartar».
        assertEquals(AlAbrir.YA_GUARDADA, Borradores.alAbrir(ahora - minuto, ahora, yaGuardada = true, texto = "Puerta abierta", fotos = 2, fotoDeLaCamara = false))
        assertEquals(AlAbrir.YA_GUARDADA, Borradores.alAbrir(ahora - 30 * hora, ahora, true, "", 0, false))
    }

    @Test
    fun soloSeRetomaAlAbrirLaAppYSinPisarOtraOcurrencia() {
        assertTrue(Borradores.tocaRetomar(veniaDeCargando = true, vaAlInicio = true, escribiendoOtra = false))
        // Una lectura con la app ya abierta (cada 90 segundos, o al volver a la vista) no lo mueve de pantalla.
        assertFalse(Borradores.tocaRetomar(veniaDeCargando = false, vaAlInicio = true, escribiendoOtra = false))
        // Si toca el aviso, la revisión del celular u otra versión, eso va primero.
        assertFalse(Borradores.tocaRetomar(veniaDeCargando = true, vaAlInicio = false, escribiendoOtra = false))
        // Lo que está escribiendo ahora no se reemplaza.
        assertFalse(Borradores.tocaRetomar(veniaDeCargando = true, vaAlInicio = true, escribiendoOtra = true))
    }

    @Test
    fun elNombreDeLaFotoDeLaCamaraNoSaleDeSuCarpeta() {
        assertTrue(Borradores.esNombreDeCaptura("0b9c1e2a-1111-4c3a-9a6e-1234567890ab.jpg"))
        assertFalse(Borradores.esNombreDeCaptura("../0b9c1e2a.jpg"))
        assertFalse(Borradores.esNombreDeCaptura("otra/0b9c1e2a.jpg"))
        assertFalse(Borradores.esNombreDeCaptura("0b9c1e2a.png"))
        assertFalse(Borradores.esNombreDeCaptura(".jpg"))
        assertFalse(Borradores.esNombreDeCaptura(""))
    }

    @Test
    fun loAnotadoSeLeeIgualQueSeGuardo() {
        val b = BorradorGuardado("0b9c1e2a-1111-4c3a-9a6e-1234567890ab", "Rompieron la luna «de la puerta»\ny huyeron", "aa11.jpg", ahora)
        assertEquals(b, Pendientes.borradorDeJson(Pendientes.borradorAJson(b)))
        // Sin cámara abierta no hay nombre de foto.
        val sinFoto = b.copy(captura = null)
        assertEquals(sinFoto, Pendientes.borradorDeJson(Pendientes.borradorAJson(sinFoto)))
        // Nada anotado, o algo que no se entiende: como si no hubiera borrador (la app abre en el inicio).
        assertNull(Pendientes.borradorDeJson(null))
        assertNull(Pendientes.borradorDeJson(""))
        assertNull(Pendientes.borradorDeJson("esto no es JSON"))
        assertNull(Pendientes.borradorDeJson("{\"texto\":\"sin número\"}"))
        // El número se usa como nombre de carpeta: uno que no lo parece no se acepta.
        assertNull(Pendientes.borradorDeJson("{\"uuid\":\"../otra\",\"texto\":\"Puerta abierta\"}"))
    }

    @Test
    fun elBorradorSeAnotaAlAbrirLaCamaraYSeBorraAlEnviarOCancelar() {
        // No se puede abrir la cámara ni cerrar la app en la PC: se comprueba que el código lo hace.
        val estado = codigo("java/pe/cecom/agente/EstadoApp.kt")
        fun funcion(desde: String, hasta: String) = estado.substring(estado.indexOf(desde), estado.indexOf(hasta, estado.indexOf(desde)))

        // Antes de entregarle el archivo a la cámara queda anotado lo escrito.
        val preparar = funcion("fun prepararFoto()", "fun fotoTomada(")
        assertTrue(preparar.indexOf("anotarBorrador()") in 0 until preparar.indexOf("return par.second"))
        // Si ya estaba anotada, se pone al día cada vez que la app deja de estar a la vista (onStop);
        // una ocurrencia que nunca abrió la cámara no se anota (la ficha no lo pide).
        val alOcultarse = funcion("fun alOcultarse()", "private suspend fun retomarBorrador(")
        assertTrue(alOcultarse.contains("if (almacen.borradorOcurrencia != null) anotarBorrador()"))
        val actividad = codigo("java/pe/cecom/agente/MainActivity.kt")
        val alParar = actividad.substring(actividad.indexOf("override fun onStop()"), actividad.indexOf("override fun onDestroy()"))
        assertTrue(alParar.contains("estado.alOcultarse()"))

        // Lo anotado se borra al enviar, al cancelar y al empezar otra: no vuelve a aparecer.
        val olvidar = "almacen.borradorOcurrencia = null"
        assertTrue(funcion("fun enviarOcurrencia()", "private fun ordenarFotos(").contains(olvidar))
        assertTrue(funcion("fun cancelarOcurrencia()", "fun ocurrenciasGuardadas()").contains(olvidar))
        assertTrue(funcion("fun abrirOcurrencia()", "fun escribirOcurrencia(").contains(olvidar))
        // Y al quitar el registro del celular no queda nada escrito (regla de «no queda nada»).
        val almacen = codigo("java/pe/cecom/agente/datos/Almacen.kt")
        val borrar = almacen.substring(almacen.indexOf("fun borrarSesion()"), almacen.indexOf("cifrado.borrarLlave()"))
        assertTrue(borrar.contains(".remove(BORRADOR_OCURRENCIA)"))

        // La limpieza de fotos al abrir la app no se lleva las del borrador que se va a retomar.
        val limpiar = funcion("private fun limpiarFotosSinDueno()", "fun cambiarServidor()")
        assertTrue(limpiar.contains("Pendientes.borradorDeJson(almacen.borradorOcurrencia)?.uuid"))
        assertTrue(limpiar.contains("listOfNotNull(enCurso, anotado)"))

        // El texto ya no vive en la pantalla (ahí se perdía con ella).
        val pantallas = codigo("java/pe/cecom/agente/ui/Pantallas.kt")
        val ocurrencia = pantallas.substring(pantallas.indexOf("private fun PantallaOcurrencia("), pantallas.indexOf("private fun FilaFoto("))
        assertFalse(ocurrencia.contains("rememberSaveable"))
        assertTrue(ocurrencia.contains("estado.borradorTexto"))
        assertTrue(ocurrencia.contains("onValueChange = estado::escribirOcurrencia"))
    }
}
