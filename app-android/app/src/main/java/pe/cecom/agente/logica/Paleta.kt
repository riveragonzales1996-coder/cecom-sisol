package pe.cecom.agente.logica

/**
 * Los colores de la app (D212): pantallas siempre claras, aunque el celular esté en modo oscuro,
 * y cada tipo de botón de un color distinto, para que se distingan de un vistazo (pedido del
 * usuario el 10/12: en modo oscuro «todo era azul»). Están como números 0xAARRGGBB para poder
 * probar el contraste sin Android (WCAG 2: 4,5 a 1 para el texto y 3 a 1 para el borde de un botón).
 */
object Paleta {

    // Pantalla y tarjetas.
    const val FONDO = 0xFFFFFFFF
    const val TEXTO = 0xFF0F172A
    const val TEXTO_SUAVE = 0xFF475569
    const val TARJETA = 0xFFF4F6FA
    const val BORDE_TARJETA = 0xFFCBD5E1

    /** Botón principal (la acción que toca ahora): azul lleno, letras blancas. */
    const val PRINCIPAL = 0xFF1D4ED8
    const val SOBRE_PRINCIPAL = 0xFFFFFFFF

    /** Botón secundario (ir a otra pantalla, actualizar): gris claro con borde y letras negras. */
    const val SECUNDARIO = 0xFFE2E8F0
    const val SOBRE_SECUNDARIO = 0xFF0F172A
    const val BORDE_SECUNDARIO = 0xFF64748B

    /** Enlace (ayuda, volver sin cambiar): azul subrayado, sin fondo. */
    const val ENLACE = 0xFF1D4ED8

    /** La emergencia: rojo lleno, letras blancas. */
    const val EMERGENCIA = 0xFFB91C1C
    const val SOBRE_EMERGENCIA = 0xFFFFFFFF

    /** Contraste entre dos colores (WCAG 2): de 1 (iguales) a 21 (negro sobre blanco). */
    fun contraste(a: Long, b: Long): Double {
        val la = luminancia(a)
        val lb = luminancia(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    private fun luminancia(color: Long): Double {
        fun canal(v: Long): Double {
            val s = v / 255.0
            return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * canal((color shr 16) and 0xFF) +
            0.7152 * canal((color shr 8) and 0xFF) +
            0.0722 * canal(color and 0xFF)
    }
}
