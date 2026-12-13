package pe.cecom.agente.logica

/**
 * Cuándo la app da por perdido el registro de este celular (auditoría del 13/12, hallazgo 141).
 *
 * La app borra su registro cuando el servidor responde 401: «ya no reconozco este celular». Pero
 * un 401 solo vale si lo explica el propio sistema CECOM, con uno de sus códigos. Un 401 sin
 * explicación (un error interno del servidor mal informado, una versión antigua del servidor, un
 * equipo intermedio de la red) NO significa que el celular dejó de estar registrado: se trata
 * como un error pasajero del servidor, y el agente no tiene que pedir un código nuevo.
 */
object Registro {

    /** El servidor no conoce el secreto de este celular. */
    const val SIN_REGISTRO = "SIN_REGISTRO"

    /** El celular estuvo registrado y ya no lo está (bloqueado, vencido o con otro celular activo). */
    const val CELULAR_BLOQUEADO = "CELULAR_BLOQUEADO"

    /** El 401 de «activar»: el DNI o el código no son correctos. No hay registro que perder. */
    const val ACTIVACION_RECHAZADA = "ACTIVACION_RECHAZADA"

    /** Como se trata un 401 sin explicación: un error del servidor, que se reintenta después. */
    const val ESTADO_SIN_EXPLICAR = 503

    const val CODIGO_SIN_EXPLICAR = "RESPUESTA_SIN_EXPLICAR"

    /** Si un 401 con ese código lo dijo el sistema CECOM (y por eso se le cree). */
    fun explicado(codigo: String): Boolean =
        codigo == SIN_REGISTRO || codigo == CELULAR_BLOQUEADO || codigo == ACTIVACION_RECHAZADA

    /** El estado con que la app debe tratar la respuesta: el mismo, salvo un 401 sin explicar. */
    fun estado(estado: Int, codigo: String): Int =
        if (estado == 401 && !explicado(codigo)) ESTADO_SIN_EXPLICAR else estado
}
