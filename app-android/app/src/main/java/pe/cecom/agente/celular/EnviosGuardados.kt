package pe.cecom.agente.celular

import android.content.Context

/**
 * Lo que esperaba señal en el celular desde la F2.4: la emergencia (hasta 30 minutos) y las
 * ocurrencias con sus fotos. Se envía al abrir la app, con el envío de ubicaciones del turno y con
 * el refresco de cada hora. Se llama fuera del hilo de la pantalla.
 */
object EnviosGuardados {

    /** false si el servidor ya no reconoce este celular (401). */
    fun enviar(c: Context, base: String, secreto: String): Boolean {
        when (val e = EnvioDeEmergencia.enviarPendiente(c, base, secreto)) {
            EnvioDeEmergencia.Intento.SinRegistro -> return false
            is EnvioDeEmergencia.Intento.Enviada -> Avisos.emergenciaEnviada(c, e.resultado.mensaje)
            // Hallazgo 186: si no salió, el agente lo sabe aunque no tenga la app abierta.
            EnvioDeEmergencia.Intento.Vencida -> Avisos.emergenciaNoSalio(
                c,
                "Pasaron 30 minutos sin poder enviarla y ya no se envía. Si necesitas ayuda, llama a la central.",
            )
            is EnvioDeEmergencia.Intento.Rechazada -> Avisos.emergenciaNoSalio(c, e.mensaje)
            else -> Unit
        }
        val o = EnvioDeOcurrencias.enviarPendientes(c, base, secreto)
        if (!o.registrado) return false
        o.recibidas.lastOrNull()?.let { Avisos.ocurrenciaEnviada(c, it.mensaje) }
        o.rechazadas.lastOrNull()?.let { Avisos.ocurrenciaRechazada(c, it) }
        return true
    }

    /** Si hay algo esperando (para no hablar con el servidor sin necesidad). */
    fun hay(c: Context): Boolean =
        EnvioDeEmergencia.pendiente(c) != null || EnvioDeOcurrencias.pendientes(c).isNotEmpty()
}
