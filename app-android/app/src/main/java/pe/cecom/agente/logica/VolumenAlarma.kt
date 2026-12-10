package pe.cecom.agente.logica

/**
 * El volumen de alarma del celular mientras suena una alarma de la app (D203): se sube al máximo y,
 * al callarse, vuelve a como estaba, salvo que el agente lo haya cambiado mientras sonaba.
 */
object VolumenAlarma {

    /** A qué volumen subirlo; null si ya está al máximo. */
    fun subir(actual: Int, maximo: Int): Int? = if (actual < maximo) maximo else null

    /**
     * A qué volumen devolverlo al callarse; null si no hay que tocarlo (no se subió, o el agente lo
     * cambió mientras sonaba).
     */
    fun devolver(antes: Int?, actual: Int, maximo: Int): Int? =
        if (antes != null && antes < maximo && actual == maximo) antes else null
}
