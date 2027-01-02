package pe.cecom.agente.logica

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import pe.cecom.agente.datos.Turno

/** Horas siempre en la zona de Lima, sea cual sea la zona configurada en el celular. */
object Horas {

    val LIMA: ZoneId = ZoneId.of("America/Lima")

    private val HORA = DateTimeFormatter.ofPattern("HH:mm")
    private val FECHA = DateTimeFormatter.ofPattern("dd/MM")
    private val DIAS = listOf("lunes", "martes", "miércoles", "jueves", "viernes", "sábado", "domingo")
    private val MESES = listOf(
        "enero", "febrero", "marzo", "abril", "mayo", "junio",
        "julio", "agosto", "septiembre", "octubre", "noviembre", "diciembre",
    )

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
     * Título de un día de «Mi semana» (F2.5): «Hoy · lunes 15/09», «Mañana · martes 16/09»,
     * «Ayer · domingo 14/09» (de madrugada, el turno de noche que empezó ayer) o «Miércoles 17/09».
     */
    fun tituloDia(fecha: LocalDate, hoy: LocalDate): String = when (fecha) {
        hoy -> "Hoy · " + dia(fecha)
        hoy.plusDays(1) -> "Mañana · " + dia(fecha)
        hoy.minusDays(1) -> "Ayer · " + dia(fecha)
        else -> dia(fecha).replaceFirstChar { it.uppercase() }
    }

    /** 14/07 al 20/07 */
    fun rango(desde: LocalDate, hasta: LocalDate): String =
        if (desde == hasta) FECHA.format(desde) else FECHA.format(desde) + " al " + FECHA.format(hasta)

    /** julio de 2031 */
    fun mes(mes: YearMonth): String = MESES[mes.monthValue - 1] + " de " + mes.year

    /**
     * Minutos que la hora del celular está adelantada (positivo) o atrasada (negativo) respecto de
     * la del servidor. El sistema decide siempre con la hora del servidor (D168).
     */
    fun desfaseMinutos(servidor: Instant, celular: Instant): Long =
        Duration.between(servidor, celular).toMinutes()

    /**
     * El servidor abre el turno 10 minutos antes del inicio (ventana de relevo). La app empieza 15
     * segundos después, para no adelantarse a él por la pequeña diferencia entre los dos relojes: si
     * se adelanta, el servidor le responde que todavía no hay turno y el envío se detiene.
     */
    val ANTES_DEL_TURNO: Duration = Duration.ofMinutes(10).minusSeconds(15)

    /**
     * D265: el servidor deja marcar la llegada desde una hora antes del turno. Aquí va un minuto más,
     * por la pequeña diferencia entre los dos relojes.
     */
    private val LLEGADA_ANTES: Duration = Duration.ofMinutes(61)

    /** El recordatorio del próximo turno suena cuando la app ya puede empezar el envío. */
    val RECORDATORIO_ANTES: Duration = Duration.ofMinutes(9)

    /**
     * Si con esta hora del servidor toca enviar la ubicación del turno (regla 8): desde poco antes
     * del inicio ([ANTES_DEL_TURNO]) hasta el fin. Un turno que ya terminó nunca cuenta (por ejemplo,
     * con datos viejos guardados sin señal).
     */
    fun enTurno(ahora: Instant, inicio: Instant, fin: Instant): Boolean =
        ahora.isBefore(fin) && Duration.between(ahora, inicio) <= ANTES_DEL_TURNO

    /**
     * Si el agente está de servicio y toca enviar su ubicación (regla 8): en su turno ([enTurno]) o,
     * si marcó su llegada antes de la hora (D265), desde que el servidor la registró. A quien todavía
     * no llega no se le sigue tan temprano.
     */
    fun deServicio(ahora: Instant, inicio: Instant, fin: Instant, llegada: String?): Boolean =
        enTurno(ahora, inicio, fin) ||
            (llegada == "REGISTRADA" && ahora.isBefore(fin) && Duration.between(ahora, inicio) <= LLEGADA_ANTES)

    /**
     * Si ya puede marcar su llegada aunque todavía no toque enviar la ubicación del turno (D265). Lo
     * abre el servidor, que desde una hora antes responde PENDIENTE: la app solo obedece.
     */
    fun llegadaTemprana(ahora: Instant, inicio: Instant, llegada: String?): Boolean =
        llegada == "PENDIENTE" && Duration.between(ahora, inicio) > ANTES_DEL_TURNO

    /**
     * D289: mientras el agente no toque «Empezar mi turno», se le vuelve a avisar cada 10 minutos,
     * hasta media hora después de la hora de su turno: cuatro avisos en total. Después lo resuelve el
     * centro de control, que lo ve pendiente.
     */
    private val INSISTIR_CADA: Duration = Duration.ofMinutes(10)
    private val INSISTIR_HASTA: Duration = Duration.ofMinutes(30)

    /**
     * En cuánto se le vuelve a avisar que empiece su turno (D289); null si ya no toca.
     *
     * @param ahoraMs la hora del servidor contada con el reloj interno
     * @param inicioMs cuándo empieza el turno que se le recordó; 0 si no hay que insistir
     */
    fun insistirEn(ahoraMs: Long, inicioMs: Long): Long? =
        INSISTIR_CADA.toMillis().takeIf { inicioMs > 0 && ahoraMs + it <= inicioMs + INSISTIR_HASTA.toMillis() }

    /** De qué turno se habla: su fecha y si es de día o de noche. */
    fun clave(turno: Turno): String = "${turno.fecha}|${turno.turno}"

    /** Cuánto falta para el recordatorio del próximo turno; null si ese momento ya pasó. */
    fun faltaParaRecordar(ahora: Instant, inicio: Instant): Duration? =
        Duration.between(ahora, inicio.minus(RECORDATORIO_ANTES)).takeUnless { it.isNegative }

    /** Qué hacer con el recordatorio «Tu turno empieza pronto». */
    sealed interface Recordatorio {
        /** Programarlo (o moverlo) para dentro de [dentroDeMs]. */
        data class Programar(val dentroDeMs: Long) : Recordatorio

        /** Quitarlo: ya no hay un turno próximo, o el agente no aceptó el aviso de ubicación. */
        object Quitar : Recordatorio

        /** No tocarlo: el turno sigue próximo (o recién empezó), pero el momento de recordar ya pasó. */
        object Dejar : Recordatorio
    }

    /** El tipo con el que el servidor manda un doble turno autorizado (hallazgo 301). */
    const val DOBLE_TURNO = "DOBLE_TURNO"

    /**
     * D273: si le autorizaron un doble turno y todavía no tocó «Reportar mi llegada». Lo dice el
     * servidor: manda ese turno con la llegada PENDIENTE y, ya marcado, con null (un servidor anterior,
     * siempre null). Mientras falte, la app no envía nada por su cuenta: quizá el agente ya se fue a su
     * casa (regla 8).
     */
    fun doblePorMarcar(turno: Turno?): Boolean = turno?.tipo == DOBLE_TURNO && turno.llegada == "PENDIENTE"

    /**
     * Si al agente no le toca enviar su ubicación en este momento y el envío no está funcionando. Con la
     * misma regla de la pantalla ([deServicio]): los 10 minutos antes de su turno ya cuentan, y quien
     * marcó su llegada antes de la hora (D265) también está enviando. En un doble turno sin marcar no
     * hay nada en curso (D273, [doblePorMarcar]).
     *
     * @param ahora la hora del servidor
     */
    fun nadaEnCurso(turno: Turno?, ahora: Instant, envioActivo: Boolean): Boolean =
        !envioActivo &&
            (turno == null || doblePorMarcar(turno) || !deServicio(ahora, turno.inicio, turno.fin, turno.llegada))

    /**
     * Hasta cuándo dura el doble turno que hay que avisarle al agente desde el refresco sin pantalla;
     * null si no toca. Solo un doble turno en curso y ya marcado (D273), con el aviso aceptado y sin el
     * envío funcionando: el turno normal no cambia.
     */
    fun dobleTurnoPorAvisar(turno: Turno?, avisoAceptado: Boolean, envioActivo: Boolean): Instant? =
        turno?.takeIf {
            it.tipo == DOBLE_TURNO && !doblePorMarcar(it) && it.estado == "EN_CURSO" && avisoAceptado && !envioActivo
        }?.fin

    /**
     * Hallazgo 252: el recordatorio sigue al turno que el servidor acaba de decir. Antes solo se
     * programaba con la app abierta: si le cambiaban o le quitaban el turno, sonaba igual («Tu turno
     * empieza pronto», y ya no era cierto), y si el celular se reiniciaba, se perdía. Ahora lo
     * deciden igual la pantalla, el refresco de cada hora y el de después de reiniciar.
     *
     * Sin el aviso aceptado no se recuerda: el recordatorio pide abrir la app para enviar la
     * ubicación, y sin el aviso la app no la usa (regla 8).
     *
     * @param estadoTurno PROXIMO o EN_CURSO; null si no tiene turno
     * @param inicio cuándo empieza ese turno
     * @param ahora la hora del servidor
     */
    fun recordatorio(avisoAceptado: Boolean, estadoTurno: String?, inicio: Instant?, ahora: Instant): Recordatorio {
        if (!avisoAceptado || inicio == null) return Recordatorio.Quitar
        // D289: recién empezó y quizá el agente todavía no tocó «Empezar mi turno»: se le sigue avisando.
        if (estadoTurno == "EN_CURSO" && ahora.isBefore(inicio.plus(INSISTIR_HASTA))) return Recordatorio.Dejar
        if (estadoTurno != "PROXIMO") return Recordatorio.Quitar
        val falta = faltaParaRecordar(ahora, inicio) ?: return Recordatorio.Dejar
        return Recordatorio.Programar(falta.toMillis())
    }

    /**
     * Hallazgo 220: si al quitar la app de las recientes hay que adelantar el vigía del turno (el
     * aviso «Tu turno sigue: toca para continuar»). Solo si el envío estaba permitido y el turno que
     * la app conoce no terminó. Solo sirve para avisar, nunca para decidir nada del turno.
     *
     * @param ahoraMs la hora del servidor contada con el reloj interno, como en el propio vigía; la
     *     del celular solo si no se conoce (hallazgo 288)
     */
    fun adelantarVigia(envioPermitido: Boolean, finTurnoMs: Long, ahoraMs: Long): Boolean =
        envioPermitido && finTurnoMs > ahoraMs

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
