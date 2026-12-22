package pe.cecom.agente.logica

/**
 * La ocurrencia a medio escribir (hallazgo 244). Lo que el agente escribía y sus fotos vivían solo
 * en memoria: si Android cerraba la app con la cámara delante (pasa en celulares con poca memoria),
 * al volver la app arrancaba en el inicio sin nada, y así no se lograba enviar ninguna ocurrencia
 * con foto. Ahora queda anotada en el celular al abrir la cámara, y al abrir la app se retoma donde
 * quedó. Aquí están las decisiones, sin Android: se prueban en la PC.
 *
 * No usa la ubicación (D173) y no sale del celular: se borra al enviar o al cancelar.
 */
object Borradores {

    /**
     * Un borrador anotado hace más de un turno (12 horas) ya no se retoma: el agente abriría la app
     * otro día y se encontraría con algo que ya no quería escribir.
     */
    const val VENCE_MS = 12 * 60 * 60_000L

    /** Qué se hace al abrir la app con el borrador que quedó anotado. */
    enum class AlAbrir {
        /** Se vuelve a la pantalla de la ocurrencia con su texto y sus fotos. */
        RETOMAR,

        /** Ya no sirve (venció o está vacío): se olvida y se borran sus fotos. */
        DESCARTAR,

        /** Esa ocurrencia ya quedó guardada para enviarse: solo se olvida la anotación (sus fotos hacen falta). */
        YA_GUARDADA,
    }

    /**
     * @param anotadoMs cuándo se anotó (hora del celular)
     * @param yaGuardada si esa misma ocurrencia ya está entre las que esperan enviarse
     * @param fotos cuántas fotos ya achicadas tiene
     * @param fotoDeLaCamara si la cámara dejó una foto que la app no llegó a recibir
     */
    fun alAbrir(
        anotadoMs: Long,
        ahoraMs: Long,
        yaGuardada: Boolean,
        texto: String,
        fotos: Int,
        fotoDeLaCamara: Boolean,
    ): AlAbrir = when {
        yaGuardada -> AlAbrir.YA_GUARDADA
        ahoraMs - anotadoMs > VENCE_MS -> AlAbrir.DESCARTAR
        // Abrió la pantalla y no llegó a escribir ni a tomar nada: no hay nada que retomar.
        texto.isBlank() && fotos == 0 && !fotoDeLaCamara -> AlAbrir.DESCARTAR
        else -> AlAbrir.RETOMAR
    }

    /**
     * Si toca mirar si hay un borrador que retomar: solo cuando la app se acaba de abrir (venía de
     * «Cargando» y va al inicio) y no hay otra ocurrencia a medio escribir. Así el borrador nunca
     * interrumpe al agente a mitad de otra cosa ni reemplaza lo que está escribiendo ahora.
     *
     * @param veniaDeCargando también si venía de «Sin conexión», que desde el hallazgo 294 llega al
     *     inicio sola, sin pasar por «Cargando» (ver [Navegacion.abriendo])
     */
    fun tocaRetomar(veniaDeCargando: Boolean, vaAlInicio: Boolean, escribiendoOtra: Boolean): Boolean =
        veniaDeCargando && vaAlInicio && !escribiendoOtra

    private val NOMBRE_DE_CAPTURA = Regex("[0-9a-fA-F-]{1,64}\\.jpg")

    /**
     * Si ese es el nombre de un archivo que la app le dio a la cámara («número.jpg», sin carpetas).
     * Lo anotado se lee del celular: nunca se usa para salir de la carpeta de capturas.
     */
    fun esNombreDeCaptura(nombre: String): Boolean = NOMBRE_DE_CAPTURA.matches(nombre)
}
