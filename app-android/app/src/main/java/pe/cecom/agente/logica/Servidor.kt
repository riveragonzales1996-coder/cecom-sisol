package pe.cecom.agente.logica

/**
 * A qué servidor se conecta la app (D233).
 *
 * La app que se reparte usa siempre la dirección con la que se compiló: no muestra la dirección ni
 * deja cambiarla, y no hace caso de una que hubiera quedado guardada por una versión anterior.
 * Solo la versión de depuración (que no se entrega) respeta la dirección guardada.
 */
object Servidor {
    fun vigente(fijo: String, guardado: String?, editable: Boolean): String? {
        val elegido = if (editable) guardado?.takeIf { it.isNotBlank() } else null
        return elegido ?: fijo.ifEmpty { null }
    }
}
