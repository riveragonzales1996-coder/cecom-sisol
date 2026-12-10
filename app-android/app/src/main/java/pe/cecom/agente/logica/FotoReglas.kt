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
