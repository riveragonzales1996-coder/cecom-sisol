package pe.cecom.agente.celular

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.UUID
import pe.cecom.agente.logica.Borradores
import pe.cecom.agente.logica.Envios
import pe.cecom.agente.logica.FotoReglas

/**
 * Las fotos de las ocurrencias en el celular (F2.4). Se toman con la cámara del sistema (la app no
 * pide el permiso de cámara, diseño F2 §9), se achican a 1600 píxeles y menos de 650 KB y se
 * guardan en la carpeta privada de la app hasta que el servidor las recibe. Al volver a escribirlas
 * se pierden los datos ocultos de la cámara (ubicación, modelo); el servidor lo vuelve a hacer.
 */
object FotosDeOcurrencia {

    private const val CARPETA = "ocurrencias"
    private const val CAPTURA = "captura"

    /** Hallazgo 260: la limpieza no toca las carpetas usadas desde un minuto antes de abrir la app. */
    private const val MARGEN_LIMPIEZA_MS = 60_000L

    /** El nombre que comparte la app con la cámara (ver res/xml/rutas_fotos.xml). */
    private fun autoridad(c: Context) = c.packageName + ".fotos"

    /** La carpeta de una ocurrencia (sus fotos se llaman 1.jpg, 2.jpg…). */
    fun carpeta(c: Context, uuid: String): File = File(File(c.filesDir, CARPETA), uuid)

    fun foto(c: Context, uuid: String, orden: Int): File = File(carpeta(c, uuid), "$orden.jpg")

    /**
     * Un archivo nuevo para que la cámara deje la foto, y su dirección para entregársela. null si no
     * se pudo crear.
     */
    fun paraLaCamara(c: Context): Pair<File, Uri>? = try {
        val dir = File(File(c.filesDir, CARPETA), CAPTURA)
        dir.mkdirs()
        val archivo = File(dir, UUID.randomUUID().toString() + ".jpg")
        Pair(archivo, FileProvider.getUriForFile(c, autoridad(c), archivo))
    } catch (e: IllegalArgumentException) {
        null
    } catch (e: IOException) {
        null
    }

    /**
     * Hallazgo 244: el archivo que la app le dio a la cámara, por su nombre anotado. null si ese
     * nombre no es de una captura (nunca se sale de la carpeta de capturas).
     */
    fun captura(c: Context, nombre: String): File? =
        if (Borradores.esNombreDeCaptura(nombre)) File(File(File(c.filesDir, CARPETA), CAPTURA), nombre) else null

    /**
     * Hallazgo 244: las fotos ya achicadas de una ocurrencia a medio escribir, en el orden en que
     * se tomaron. Se llama fuera del hilo de la pantalla.
     */
    fun delBorrador(c: Context, uuid: String): List<File> =
        carpeta(c, uuid).listFiles()
            ?.filter { it.isFile && it.name.endsWith(".jpg") && it.length() > 0L }
            ?.sortedWith(compareBy<File> { it.lastModified() }.thenBy { it.name })
            .orEmpty()

    /**
     * Achica la foto que dejó la cámara y la guarda en [destino]; borra la original. false si no se
     * pudo (por ejemplo, la cámara no dejó nada). Se llama fuera del hilo de la pantalla.
     */
    fun preparar(original: File, destino: File): Boolean {
        try {
            if (!original.isFile || original.length() == 0L) return false
            val medidas = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(original.path, medidas)
            if (medidas.outWidth <= 0 || medidas.outHeight <= 0) return false
            val abrir = BitmapFactory.Options().apply {
                inSampleSize = FotoReglas.muestreo(medidas.outWidth, medidas.outHeight)
            }
            val abierta = BitmapFactory.decodeFile(original.path, abrir) ?: return false
            val derecha = enderezar(abierta, giro(original))
            val (ancho, alto) = FotoReglas.medidas(derecha.width, derecha.height)
            val lista = if (ancho == derecha.width && alto == derecha.height) {
                derecha
            } else {
                Bitmap.createScaledBitmap(derecha, ancho, alto, true)
            }
            val bytes = comprimir(lista) ?: return false
            destino.parentFile?.mkdirs()
            destino.writeBytes(bytes)
            return true
        } catch (e: IOException) {
            return false
        } catch (e: OutOfMemoryError) {
            return false
        } finally {
            original.delete()
        }
    }

    /** Cuántos grados hay que girarla, según lo que anotó la cámara. */
    private fun giro(archivo: File): Int = try {
        when (ExifInterface(archivo.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
    } catch (e: IOException) {
        0
    }

    private fun enderezar(b: Bitmap, grados: Int): Bitmap {
        if (grados == 0) return b
        val m = Matrix().apply { postRotate(grados.toFloat()) }
        return Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
    }

    /** JPEG con la mejor calidad que quepa en el tope; null si ni con la peor cabe. */
    private fun comprimir(b: Bitmap): ByteArray? {
        for (calidad in FotoReglas.CALIDADES) {
            val salida = ByteArrayOutputStream()
            b.compress(Bitmap.CompressFormat.JPEG, calidad, salida)
            if (salida.size() <= FotoReglas.BYTES_MAXIMOS) return salida.toByteArray()
        }
        return null
    }

    /** Borra las fotos de una ocurrencia (ya llegó, o el agente la descartó). */
    fun borrar(c: Context, uuid: String) {
        carpeta(c, uuid).deleteRecursively()
    }

    /** Al quitar la cuenta del celular no queda ninguna foto (regla 8). */
    fun borrarTodo(c: Context) {
        File(c.filesDir, CARPETA).deleteRecursively()
    }

    /**
     * Hallazgo 260: borra las carpetas de fotos que ya no son de nada. Antes no había ninguna
     * limpieza: la carpeta de una ocurrencia a medio escribir quedaba para siempre si Android cerraba
     * la app con la cámara abierta (lo que se estaba escribiendo vive solo en memoria). Se llama al
     * abrir la app, fuera del hilo de la pantalla.
     *
     * Solo se borran carpetas que nadie tocó desde un rato antes de abrir la app: así nunca se borra
     * la de una ocurrencia que el agente empezó a escribir mientras corría esta limpieza.
     *
     * @param conservar los números de las ocurrencias cuyas fotos todavía hacen falta: las que
     *     esperan señal y, si hay, la que se está escribiendo
     * @param abiertaMs cuándo se abrió la app (hora del celular)
     * @return cuántas carpetas se borraron
     */
    fun limpiarSinDueno(c: Context, conservar: Set<String>, abiertaMs: Long): Int {
        val viejas = File(c.filesDir, CARPETA).listFiles()
            ?.filter { it.isDirectory && it.lastModified() < abiertaMs - MARGEN_LIMPIEZA_MS } ?: return 0
        val sobran = Envios.carpetasSinDueno(viejas.map { it.name }, conservar, CAPTURA).toSet()
        return viejas.count { it.name in sobran && it.deleteRecursively() }
    }

    /** Lo que quedó de capturas que no se usaron (la app se cerró con la cámara abierta). */
    fun limpiarCapturas(c: Context) {
        File(File(c.filesDir, CARPETA), CAPTURA).listFiles()?.forEach { it.delete() }
    }
}
