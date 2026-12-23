package pe.cecom.agente.logica

/**
 * Reglas de lo que la app guarda para enviar después (reportes, ocurrencias y la cola de
 * ubicaciones), sin Android: se prueban en la PC. La regla de fondo: nada de lo que el agente hizo se
 * pierde en silencio, y nada se da por «enviado» sin la respuesta del servidor.
 */
object Envios {

    /**
     * Si con ese estado de la respuesta el envío se guarda y se repite solo más tarde: el servidor
     * no decidió nada sobre lo enviado, solo está ocupado (429) o caído o reiniciando (500 o más,
     * también el 502 y el 503 de cuando se actualiza). Un 400, un 403 o un 422 sí son una decisión:
     * reenviarlo no lo arreglaría.
     *
     * Hallazgo 235: la pantalla de «Enviar mi reporte» borraba el reporte guardado con cualquier
     * error, también con estos; el envío de fondo ya los trataba bien. Ahora los dos usan esta regla.
     */
    fun seReintenta(estado: Int): Boolean = estado == 429 || estado >= 500

    /**
     * Hallazgo 258: si un reporte guardado tiene que esperar a que salgan ubicaciones de la cola. El
     * servidor decide con la ubicación de ese momento (regla 1), así que solo lo frenan las que se
     * tomaron ANTES del reporte o a la misma hora. Las más nuevas no: antes cualquier ubicación en la
     * cola detenía todos los reportes, y si el turno terminaba con una sin enviar, se quedaban hasta
     * vencer.
     *
     * Se compara con el reloj interno del celular si las dos son del mismo encendido (no cambia
     * aunque cambien la hora); si no, con la hora del celular.
     */
    fun reporteEspera(reporteRelojMs: Long, reporteArranque: Int?, reporteHoraMs: Long, cola: List<Pendiente>): Boolean =
        cola.any { u ->
            if (u.arranque != null && u.arranque == reporteArranque) {
                u.relojInternoMs <= reporteRelojMs
            } else {
                u.horaCelularMs <= reporteHoraMs
            }
        }

    /** Hallazgo 295: como máximo una vez en este tiempo se repite que falta el mismo permiso. */
    const val PERMISO_CADA_MS = 10L * 60 * 1000

    /**
     * Hallazgo 295: si toca decirle al servidor que falta el permiso de ubicación precisa. Sin él el
     * envío del turno no empieza, y el centro de control veía «Activa · aceptó» sin saber por qué ese
     * agente no aparecía. La primera vez y cuando el permiso cambia, enseguida; si sigue igual, cada
     * [PERMISO_CADA_MS] (el inicio se lee cada 90 segundos: sin este tope saldría en cada lectura).
     *
     * @param permiso el de ahora: APROXIMADA o NINGUNO
     * @param ultimo el que se avisó la última vez; null si todavía ninguno
     * @param haceMs cuánto hace de esa vez, con el reloj interno del celular
     */
    fun tocaAvisarPermiso(permiso: String, ultimo: String?, haceMs: Long): Boolean =
        permiso != ultimo || haceMs >= PERMISO_CADA_MS

    /**
     * Hallazgo 260: las carpetas de fotos que ya no son de nada y se pueden borrar al abrir la app
     * (por ejemplo, la de una ocurrencia a medio escribir cuando Android cerró la app con la cámara
     * abierta). Se conservan las de las ocurrencias que esperan señal, la de lo que se esté
     * escribiendo y la de las capturas de la cámara.
     *
     * @param carpetas los nombres de las carpetas que hay dentro de «ocurrencias»
     * @param conservar los números de las ocurrencias cuyas fotos todavía hacen falta
     * @param capturas el nombre de la carpeta donde la cámara deja las fotos
     */
    fun carpetasSinDueno(carpetas: List<String>, conservar: Set<String>, capturas: String): List<String> =
        carpetas.filter { it != capturas && it !in conservar }
}
