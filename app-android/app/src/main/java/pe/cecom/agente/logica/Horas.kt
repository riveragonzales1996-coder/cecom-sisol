package pe.cecom.agente.logica

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Horas siempre en la zona de Lima, sea cual sea la zona configurada en el celular. */
object Horas {

    val LIMA: ZoneId = ZoneId.of("America/Lima")

    private val HORA = DateTimeFormatter.ofPattern("HH:mm")
    private val FECHA = DateTimeFormatter.ofPattern("dd/MM")
    private val DIAS = listOf("lunes", "martes", "miércoles", "jueves", "viernes", "sábado", "domingo")

    /** 15:43 */
    fun hora(instante: Instant): String = HORA.format(instante.atZone(LIMA))

    /** 08/12 15:43 */
    fun fechaYHora(instante: Instant): String {
        val enLima = instante.atZone(LIMA)
        return FECHA.format(enLima) + " " + HORA.format(enLima)
    }

    /** martes 08/12 */
    fun dia(fecha: LocalDate): String = DIAS[fecha.dayOfWeek.value - 1] + " " + FECHA.format(fecha)

    /**
     * Minutos que la hora del celular está adelantada (positivo) o atrasada (negativo) respecto de
     * la del servidor. El sistema decide siempre con la hora del servidor (D168).
     */
    fun desfaseMinutos(servidor: Instant, celular: Instant): Long =
        Duration.between(servidor, celular).toMinutes()

    /** Aviso para el agente si su celular tiene la hora cambiada en 2 minutos o más. */
    fun textoDesfase(minutos: Long): String? = when {
        minutos >= 2 -> "La hora de tu celular está adelantada $minutos minutos."
        minutos <= -2 -> "La hora de tu celular está atrasada ${-minutos} minutos."
        else -> null
    }
}

/**
 * La hora del servidor, contada desde la última respuesta con el reloj interno del celular (el que
 * no cambia aunque el agente cambie la hora en los ajustes).
 *
 * @param horaServidor la hora que dio el servidor
 * @param relojInternoMs el reloj interno (SystemClock.elapsedRealtime) en ese momento
 */
class RelojServidor(private val horaServidor: Instant, private val relojInternoMs: Long) {
    fun ahora(relojInternoAhoraMs: Long): Instant = horaServidor.plusMillis(relojInternoAhoraMs - relojInternoMs)
}
