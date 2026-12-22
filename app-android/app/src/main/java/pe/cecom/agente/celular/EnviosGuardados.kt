package pe.cecom.agente.celular

import android.content.Context

/**
 * Lo que esperaba señal en el celular desde la F2.4: la emergencia (hasta 30 minutos) y las
 * ocurrencias con sus fotos. Se envía al abrir la app, con el envío de ubicaciones del turno y con
 * el refresco de cada hora. Se llama fuera del hilo de la pantalla.
 *
 * Hallazgo 256: va en dos partes. La emergencia es pequeña y sale enseguida; las ocurrencias con
 * fotos pueden tardar minutos con mala señal, y el envío del turno las sube aparte para que no
 * detengan la ubicación.
 */
object EnviosGuardados {

    /** Las dos partes, una tras otra. false si el servidor ya no reconoce este celular (401). */
    fun enviar(c: Context, base: String, secreto: String): Boolean =
        enviarEmergencia(c, base, secreto) && enviarOcurrencias(c, base, secreto)

    /** La emergencia guardada, si hay una. false si el servidor ya no reconoce este celular (401). */
    fun enviarEmergencia(c: Context, base: String, secreto: String): Boolean {
        when (val e = EnvioDeEmergencia.enviarPendiente(c, base, secreto)) {
            EnvioDeEmergencia.Intento.SinRegistro -> return false
            // Hallazgo 204: si la pantalla de la emergencia ya se lo muestra, no suena nada.
            is EnvioDeEmergencia.Intento.Enviada -> if (e.avisar) Avisos.emergenciaEnviada(c, e.resultado.mensaje)
            // Hallazgo 186: si no salió, el agente lo sabe aunque no tenga la app abierta.
            EnvioDeEmergencia.Intento.Vencida -> Avisos.emergenciaVencida(c)
            is EnvioDeEmergencia.Intento.Rechazada -> Avisos.emergenciaNoSalio(c, e.mensaje)
            else -> Unit
        }
        return true
    }

    /** Las ocurrencias guardadas, con sus fotos. false si el servidor ya no reconoce este celular (401). */
    fun enviarOcurrencias(c: Context, base: String, secreto: String): Boolean {
        val o = EnvioDeOcurrencias.enviarPendientes(c, base, secreto)
        if (!o.registrado) return false
        o.recibidas.lastOrNull()?.let { Avisos.ocurrenciaEnviada(c, it.mensaje) }
        o.rechazadas.lastOrNull()?.let { Avisos.ocurrenciaRechazada(c, it) }
        return true
    }

    /** Si hay algo esperando (para no hablar con el servidor sin necesidad). */
    fun hay(c: Context): Boolean = EnvioDeEmergencia.pendiente(c) != null || hayOcurrencias(c)

    fun hayOcurrencias(c: Context): Boolean = EnvioDeOcurrencias.pendientes(c).isNotEmpty()
}
