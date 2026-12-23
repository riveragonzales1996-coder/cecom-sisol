package pe.cecom.agente.logica

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Hallazgos 236 y 245: cada botón dice «Enviando…» solo cuando lo que está en curso es lo suyo, y
 * la app no queda «ocupada» mientras sube una ocurrencia que ya guardó.
 */
class TareasTest {

    private fun codigo(relativo: String): String {
        val rutas = listOf("src/main/$relativo", "app/src/main/$relativo", "app-android/app/src/main/$relativo")
        val archivo = rutas.map { File(it) }.firstOrNull { it.isFile }
            ?: throw AssertionError("No se encontró $relativo desde ${File(".").absolutePath}")
        return archivo.readText()
    }

    @Test
    fun elBotonDeLaRondaNoDiceEnviandoSiLoQueCorreEsOtraCosa() {
        val ronda = { enCurso: Tarea? -> Tareas.texto(enCurso, Tarea.REPORTE, "Enviar mi reporte", "Enviando tu reporte…") }
        // El agente tocó «Actualizar», o se está guardando una ocurrencia o una foto: el botón de la
        // ronda queda apagado (eso va aparte), pero sigue diciendo lo que hace.
        assertEquals("Enviar mi reporte", ronda(Tarea.ACTUALIZAR))
        assertEquals("Enviar mi reporte", ronda(Tarea.OCURRENCIA))
        assertEquals("Enviar mi reporte", ronda(Tarea.FOTO))
        assertEquals("Enviar mi reporte", ronda(Tarea.LLEGADA))
        assertEquals("Enviar mi reporte", ronda(null))
        // Solo cuando de verdad se está enviando el reporte.
        assertEquals("Enviando tu reporte…", ronda(Tarea.REPORTE))
    }

    @Test
    fun elBotonDeLaLlegadaNoDiceRevisandoSiLoQueCorreEsOtraCosa() {
        val llegada = { enCurso: Tarea? -> Tareas.texto(enCurso, Tarea.LLEGADA, "Reportar mi llegada", "Revisando tu ubicación…") }
        assertEquals("Reportar mi llegada", llegada(Tarea.ACTUALIZAR))
        assertEquals("Reportar mi llegada", llegada(Tarea.REPORTE))
        assertEquals("Reportar mi llegada", llegada(Tarea.OCURRENCIA))
        assertEquals("Revisando tu ubicación…", llegada(Tarea.LLEGADA))
        // Al volver de la cámara, mientras se guarda la foto, «Enviar al centro de control» no dice «Enviando…».
        assertEquals(
            "Enviar al centro de control",
            Tareas.texto(Tarea.FOTO, Tarea.OCURRENCIA, "Enviar al centro de control", "Enviando…"),
        )
    }

    @Test
    fun ningunBotonEligeSuTextoConLaBanderaGeneral() {
        // La falla: los botones hacían «if (estado.ocupado) "Enviando tu reporte…" else …», y esa
        // bandera la enciende cualquier acción. En la pantalla, «ocupado» solo apaga botones.
        val pantallas = codigo("java/pe/cecom/agente/ui/Pantallas.kt")
        assertFalse("Un botón elige su texto con «ocupado»", pantallas.contains("if (estado.ocupado)"))
        for (linea in pantallas.lines().filter { it.contains("estado.ocupado") }) {
            assertTrue("«ocupado» solo apaga botones: $linea", linea.contains("habilitado = "))
        }
        for (avance in listOf("\"Enviando tu reporte…\"", "\"Revisando tu ubicación…\"", "\"Enviando…\"", "\"Actualizando…\"", "\"Guardando la foto…\"")) {
            // (La etiqueta «Enviando…» de la emergencia es su propio estado, no el texto de un botón.)
            for (linea in pantallas.lines().filter { it.contains(avance) && !it.contains("Etiqueta(") }) {
                assertTrue("El texto de avance sale solo con su tarea: $linea", linea.contains("Tareas.texto(estado.tarea, Tarea."))
            }
        }
    }

    @Test
    fun ocupadoYLaTareaNoPuedenQuedarDistintos() {
        // «ocupado» se calcula de la tarea: no hay forma de apagar uno y dejar el otro pegado.
        val estado = codigo("java/pe/cecom/agente/EstadoApp.kt")
        assertTrue(estado.contains("val ocupado: Boolean get() = tarea != null"))
        assertFalse(Regex("""\bocupado\s*=\s*(true|false)""").containsMatchIn(estado))
        // Toda acción que enciende una tarea la apaga al terminar, pase lo que pase.
        val encendidas = Regex("""tarea = Tarea\.\w+""").findAll(estado).count()
        val apagadas = Regex("""tarea = null""").findAll(estado).count()
        assertTrue("Hay $encendidas acciones y $apagadas «tarea = null»", encendidas > 0 && apagadas >= encendidas)
    }

    @Test
    fun laSubidaDeLaOcurrenciaYaNoDejaLaAppOcupada() {
        // Hallazgo 236: con la ocurrencia ya guardada y la pantalla en el inicio, la app seguía
        // «ocupada» mientras subían las fotos y «Enviar mi reporte» no hacía nada. Ahora la tarea
        // se apaga antes de hablar con el servidor.
        val estado = codigo("java/pe/cecom/agente/EstadoApp.kt")
        val funcion = estado.substring(estado.indexOf("fun enviarOcurrencia("), estado.indexOf("private fun ordenarFotos("))
        val guarda = funcion.indexOf("EnvioDeOcurrencias.guardar(")
        val apaga = funcion.indexOf("tarea = null")
        val sube = funcion.indexOf("EnvioDeOcurrencias.enviarPendientes(")
        assertTrue("Primero se guarda en el celular", guarda in 0 until apaga)
        assertTrue("La app deja de estar ocupada antes de subir nada", apaga in 0 until sube)
        assertFalse("Después de subir ya no se toca la tarea", funcion.substring(sube).contains("tarea = "))
    }
}
