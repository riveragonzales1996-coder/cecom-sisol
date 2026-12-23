package pe.cecom.agente.celular

import java.io.File
import org.junit.Assert.assertTrue

/**
 * El código fuente de la app, para las pruebas que lo leen: el envío del turno es un servicio de
 * Android y no se puede ejecutar en la PC. Siempre sin comentarios: así una prueba no pasa (ni falla)
 * por lo que dice un comentario.
 */
internal object CodigoDeLaApp {

    private val carpeta: File =
        listOf("src/main/", "app/src/main/", "app-android/app/src/main/").map { File(it + "java/pe/cecom/agente") }
            .firstOrNull { it.isDirectory } ?: throw AssertionError("No se encontró el código de la app")

    /** Un archivo, por ejemplo «celular/ServicioTurno.kt». */
    fun archivo(relativo: String): String = sinComentarios(File(carpeta, relativo).readText())

    /** Todos los archivos de la app: su nombre y su código. */
    fun todos(): Map<String, String> = carpeta.walkTopDown().filter { it.extension == "kt" || it.extension == "java" }
        .associate { it.relativeTo(carpeta).invariantSeparatorsPath to sinComentarios(it.readText()) }

    /** Los «//» de una dirección (https://) no son un comentario. */
    private fun sinComentarios(codigo: String): String =
        codigo.replace(Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL), "").replace(Regex("""(?<!:)//.*"""), "")

    /** Una función del archivo, con su cuerpo entre llaves. [firma] es como empieza: «fun guardar(». */
    fun funcion(codigo: String, firma: String): String {
        val inicio = codigo.indexOf(firma)
        assertTrue("No se encontró «$firma»", inicio >= 0)
        return codigo.substring(inicio, cierre(codigo, codigo.indexOf('{', inicio)) + 1)
    }

    /** El bloque que empieza con [abre] (que termina en «{») hasta la llave que lo cierra. */
    fun bloque(codigo: String, abre: String): String {
        val inicio = codigo.indexOf(abre)
        assertTrue("No se encontró «$abre»", inicio >= 0)
        return codigo.substring(inicio, cierre(codigo, inicio + abre.length - 1) + 1)
    }

    /** Dónde se cierra la llave que se abre en [llave]. */
    private fun cierre(codigo: String, llave: Int): Int {
        var abiertas = 0
        for (i in llave until codigo.length) {
            if (codigo[i] == '{') abiertas++
            if (codigo[i] == '}' && --abiertas == 0) return i
        }
        throw AssertionError("No se encontró dónde se cierra la llave")
    }

    /** Todo en una línea, para que un salto de línea no cambie el resultado de una prueba. */
    fun enUnaLinea(codigo: String): String = codigo.replace(Regex("""\s+"""), " ")

    /** Cuántas veces se llama a esa función (sin contar donde se declara). */
    fun llamadas(codigo: String, nombre: String): Int = Regex("""(?<!\w)(?<!fun )$nombre\(""").findAll(codigo).count()
}
