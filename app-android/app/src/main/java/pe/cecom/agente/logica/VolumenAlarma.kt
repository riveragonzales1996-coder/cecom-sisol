package pe.cecom.agente.logica

/**
 * El volumen de alarma del celular mientras suena una alarma de la app (D203): la de las rondas va al
 * máximo y la de la asistencia, a la mitad (D280). Al callarse vuelve a como estaba, salvo que el
 * agente lo haya cambiado mientras sonaba.
 */
object VolumenAlarma {

    /** Con qué volumen suena. A la mitad nunca queda en cero. */
    fun para(maximo: Int, suave: Boolean): Int = if (suave) ((maximo + 1) / 2).coerceAtLeast(1) else maximo

    /**
     * Qué volumen poner para que suene; null si no hay que ponerlo: ya está sonando una alarma igual
     * o más fuerte. Una ronda siempre suena fuerte, aunque la de la asistencia esté sonando.
     *
     * @param puesto el que puso la app si ya hay una alarma sonando
     */
    fun poner(puesto: Int?, maximo: Int, suave: Boolean): Int? =
        para(maximo, suave).takeIf { puesto == null || it > puesto }

    /**
     * El volumen al que se volverá al callarse: el de antes de sonar o, si el agente lo movió mientras
     * sonaba, el que él eligió.
     */
    fun recordar(antes: Int?, actual: Int, puesto: Int?): Int =
        if (antes == null || actual != puesto) actual else antes

    /** Lo que se guarda por si el celular cierra la app mientras suena; null si no hay nada que devolver. */
    fun guardar(antes: Int, puesto: Int): String? = if (antes != puesto) "$antes|$puesto" else null

    /** A qué volumen devolverlo según lo guardado; null si no hay nada guardado o el agente lo cambió. */
    fun recuperar(guardado: String?, actual: Int): Int? {
        val partes = guardado?.split('|')?.map { it.toIntOrNull() ?: return null } ?: return null
        return if (partes.size == 2) devolver(partes[0], actual, partes[1]) else null
    }

    /**
     * A qué volumen devolverlo al callarse; null si no hay que tocarlo (no se cambió, o el agente lo
     * cambió mientras sonaba).
     */
    fun devolver(antes: Int?, actual: Int, puesto: Int?): Int? =
        if (antes != null && antes != puesto && actual == puesto) antes else null
}
