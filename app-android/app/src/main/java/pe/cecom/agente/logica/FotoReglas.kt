package pe.cecom.agente.logica

/**
 * Cómo se achica una foto de la cámara antes de enviarla (F2.4). El servidor acepta hasta 700 KB
 * por foto y la guarda con su lado mayor en 1600 píxeles como máximo (D156): la app la deja así
 * antes de enviarla, para que pese poco y viaje rápido aunque la señal sea mala.
 */
object FotoReglas {

    const val LADO_MAXIMO = 1600

    /** Por debajo de los 700 KB del servidor, con margen. */
    const val BYTES_MAXIMOS = 650_000

    /** Calidades JPEG que se prueban, de mejor a peor, hasta que la foto quepa. */
    val CALIDADES = listOf(85, 75, 65, 55, 45)

    /**
     * Cuánto se reduce al abrir la foto (Android solo reduce a la mitad, a la cuarta parte…): la
     * reducción más grande que todavía deja el lado mayor en [lado] píxeles o más.
     */
    fun muestreo(ancho: Int, alto: Int, lado: Int = LADO_MAXIMO): Int {
        if (ancho <= 0 || alto <= 0) return 1
        val mayor = maxOf(ancho, alto)
        var m = 1
        while (mayor / (m * 2) >= lado) m *= 2
        return m
    }

    /** Medidas finales: el lado mayor en [lado] como máximo, sin deformar la foto. */
    fun medidas(ancho: Int, alto: Int, lado: Int = LADO_MAXIMO): Pair<Int, Int> {
        if (ancho <= 0 || alto <= 0) return Pair(1, 1)
        val mayor = maxOf(ancho, alto)
        if (mayor <= lado) return Pair(ancho, alto)
        val escala = lado.toDouble() / mayor
        return Pair(maxOf(1, Math.round(ancho * escala).toInt()), maxOf(1, Math.round(alto * escala).toInt()))
    }
}

/**
 * Hallazgo 256: la subida de las fotos de una ocurrencia con mala señal. Sin estos dos límites, una
 * foto podía tardar sin fin y, si fallaba, se volvía a subir entera en cada vuelta del envío del
 * turno: gastaba datos y batería, y mientras tanto no salía la ubicación.
 */
object Subidas {

    /** Lo más que puede tardar la subida de una foto, de principio a fin. Después se corta. */
    const val TOPE_ARCHIVO_MS = 90_000L

    /** Tras una subida fallida, esa ocurrencia espera esto antes del siguiente intento. */
    const val PAUSA_TRAS_FALLO_MS = 5 * 60_000L

    /**
     * Si ya toca volver a intentar el envío de una ocurrencia. Sin fallo anotado, sí. Todo con el
     * reloj interno del celular (no cambia aunque cambien la hora); si ese reloj volvió a empezar
     * (el celular se reinició), también toca.
     *
     * @param falloRelojMs cuándo falló su último intento; null si no falló
     */
    fun tocaReintentar(falloRelojMs: Long?, ahoraRelojMs: Long): Boolean =
        falloRelojMs == null || ahoraRelojMs < falloRelojMs || ahoraRelojMs - falloRelojMs >= PAUSA_TRAS_FALLO_MS
}
