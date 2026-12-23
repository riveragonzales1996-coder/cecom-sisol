package pe.cecom.agente.celular

import android.content.Context
import android.os.SystemClock
import java.io.IOException
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import pe.cecom.agente.datos.Almacen
import pe.cecom.agente.datos.Api
import pe.cecom.agente.datos.Modelos
import pe.cecom.agente.datos.OcurrenciaPendiente
import pe.cecom.agente.datos.Pendientes
import pe.cecom.agente.datos.ResultadoOcurrencia
import pe.cecom.agente.logica.Envios
import pe.cecom.agente.logica.Horas
import pe.cecom.agente.logica.Subidas
import pe.cecom.agente.logica.Textos

/**
 * Envío de las ocurrencias (F2.4): primero cada foto que falte, una por envío (hallazgo 47);
 * después la ocurrencia, que las junta en el servidor. Sin señal, todo queda guardado en el celular
 * y se envía solo al volver la señal (al abrir la app, con el envío de ubicaciones del turno o con
 * el refresco de cada hora). No usa la ubicación (D173).
 */
object EnvioDeOcurrencias {

    private const val RUTA = "/api/app/v1/ocurrencias"

    /** Más de una semana guardada ya no se envía: el agente debe avisar de otra forma (y se le dice, hallazgo 260). */
    private const val VENCE_MS = 7L * 24 * 60 * 60 * 1000

    /** Protege la lista guardada. Se toma solo para leerla o escribirla: nunca mientras se habla con el servidor. */
    private val candado = Any()

    /**
     * Hallazgo 257: si ya hay un envío en curso. Como el candado ya no se retiene durante el envío,
     * esto impide que dos envíos (el del turno, el refresco, la app) suban la misma ocurrencia a la vez.
     */
    private val enviando = AtomicBoolean(false)

    /**
     * Hallazgo 256: cuándo falló el último intento de cada ocurrencia (reloj interno). Antes, una
     * foto que no subía se volvía a subir entera en cada vuelta del envío del turno, sin pausa. Solo
     * en memoria: si Android cierra la app, al volver se intenta de nuevo.
     */
    private val fallos = ConcurrentHashMap<String, Long>()

    /** Lo que pasó al intentar enviar. */
    data class Envio(
        /** false si el servidor ya no reconoce este celular (401). */
        val registrado: Boolean,
        val recibidas: List<ResultadoOcurrencia>,
        /** Las que el servidor no aceptó y no se arreglan reintentando (con su motivo). */
        val rechazadas: List<String>,
    )

    /**
     * Guarda una ocurrencia para enviarla. Hallazgo 260: caben [Pendientes.MAXIMO_OCURRENCIAS]; si
     * con esta ya no cabe la más antigua, sale de la lista, se borran sus fotos (antes quedaban en el
     * celular para siempre) y el agente recibe el aviso de que ya no se enviará (antes desaparecía
     * sin decir nada).
     */
    fun guardar(c: Context, p: OcurrenciaPendiente) {
        val salen = synchronized(candado) {
            val almacen = Almacen(c)
            val lista = Pendientes.ocurrenciasDeJson(almacen.ocurrenciasPendientes)
            if (lista.any { it.uuid == p.uuid }) return
            val todas = lista + p
            almacen.ocurrenciasPendientes = Pendientes.ocurrenciasAJson(todas)
            Pendientes.ocurrenciasQueSalen(todas)
        }
        for (vieja in salen) {
            FotosDeOcurrencia.borrar(c, vieja.uuid)
            fallos.remove(vieja.uuid)
        }
        EnviosGuardados.avisarRechazadas(c, salen.map { descartada(it) })
    }

    /** Lo que se le dice al agente de una ocurrencia que ya no se va a enviar (hallazgo 260). */
    private fun descartada(p: OcurrenciaPendiente): String =
        Textos.ocurrenciaDescartada(Horas.fechaYHora(Instant.ofEpochMilli(p.horaCelularMs)))

    fun pendientes(c: Context): List<OcurrenciaPendiente> =
        Pendientes.ocurrenciasDeJson(Almacen(c).ocurrenciasPendientes)

    /**
     * Con el candado: quita esa ocurrencia, por su número, de la lista guardada EN ESE MOMENTO (no de
     * una copia vieja: lo que se guardó mientras se enviaba no se pierde). Devuelve si todavía estaba.
     */
    private fun quitar(c: Context, uuid: String): Boolean = synchronized(candado) {
        val almacen = Almacen(c)
        val lista = Pendientes.ocurrenciasDeJson(almacen.ocurrenciasPendientes)
        val estaba = lista.any { it.uuid == uuid }
        if (estaba) almacen.ocurrenciasPendientes = Pendientes.ocurrenciasAJson(lista.filter { it.uuid != uuid })
        estaba
    }

    /** Con el candado: anota cómo quedó esa ocurrencia (las fotos que ya subieron), si sigue guardada. */
    private fun actualizar(c: Context, p: OcurrenciaPendiente) {
        synchronized(candado) {
            val almacen = Almacen(c)
            val lista = Pendientes.ocurrenciasDeJson(almacen.ocurrenciasPendientes)
            if (lista.none { it.uuid == p.uuid }) return
            almacen.ocurrenciasPendientes = Pendientes.ocurrenciasAJson(lista.map { if (it.uuid == p.uuid) p else it })
        }
    }

    /**
     * Envía lo guardado. Se llama fuera del hilo de la pantalla.
     *
     * Hallazgo 257: antes todo el envío (también subir las fotos) se hacía con el candado tomado, y
     * la pantalla, que usa el mismo candado para guardar una ocurrencia nueva, se quedaba congelada
     * hasta que terminara. Ahora se lee la lista con el candado, se suelta, se habla con el servidor
     * sin él y cada resultado se aplica por número sobre la lista guardada en ese momento.
     */
    fun enviarPendientes(c: Context, base: String, secreto: String): Envio {
        // Otro envío ya las está subiendo: este no hace nada (y no sube lo mismo dos veces). Lo que
        // se haya guardado mientras tanto lo toma ese mismo envío antes de terminar.
        if (!enviando.compareAndSet(false, true)) return Envio(true, emptyList(), emptyList())
        try {
            val api = Api(base, secreto)
            val recibidas = mutableListOf<ResultadoOcurrencia>()
            val rechazadas = mutableListOf<String>()
            val vistas = mutableSetOf<String>()
            while (true) {
                // Las que todavía no se intentaron en este envío (también las guardadas hace un instante).
                val lista = synchronized(candado) { Pendientes.ocurrenciasDeJson(Almacen(c).ocurrenciasPendientes) }
                    .filter { vistas.add(it.uuid) }
                if (lista.isEmpty()) break
                for (original in lista) {
                    if (System.currentTimeMillis() - original.horaCelularMs > VENCE_MS) {
                        // Hallazgo 260: ya no se envía, y el agente se entera (antes, sin aviso).
                        quitar(c, original.uuid)
                        FotosDeOcurrencia.borrar(c, original.uuid)
                        fallos.remove(original.uuid)
                        rechazadas.add(descartada(original))
                        continue
                    }
                    // Hallazgo 256: la que falló hace poco espera unos minutos; las demás se intentan.
                    if (!Subidas.tocaReintentar(fallos[original.uuid], SystemClock.elapsedRealtime())) continue
                    when (val r = enviarUna(c, api, original)) {
                        is Una.Llego -> {
                            quitar(c, original.uuid)
                            FotosDeOcurrencia.borrar(c, original.uuid)
                            fallos.remove(original.uuid)
                            recibidas.add(r.resultado)
                        }
                        is Una.Queda -> {
                            actualizar(c, r.pendiente)
                            if (r.fallo) fallos[original.uuid] = SystemClock.elapsedRealtime() else fallos.remove(original.uuid)
                            // Sin señal no se insiste con las demás: quedan para la próxima vez.
                            if (!r.conSenal) return Envio(true, recibidas, rechazadas)
                        }
                        is Una.Rechazada -> {
                            // Si mientras tanto salió de la lista (ya se le avisó), no se avisa otra vez.
                            val estaba = quitar(c, original.uuid)
                            FotosDeOcurrencia.borrar(c, original.uuid)
                            fallos.remove(original.uuid)
                            if (estaba) rechazadas.add(r.mensaje)
                        }
                        Una.SinRegistro -> {
                            // Como antes: si el servidor ya no reconoce este celular, no queda nada guardado.
                            val todas = synchronized(candado) {
                                val almacen = Almacen(c)
                                Pendientes.ocurrenciasDeJson(almacen.ocurrenciasPendientes)
                                    .also { almacen.ocurrenciasPendientes = null }
                            }
                            (todas + lista).forEach { FotosDeOcurrencia.borrar(c, it.uuid) }
                            fallos.clear()
                            return Envio(false, recibidas, rechazadas)
                        }
                    }
                }
            }
            return Envio(true, recibidas, rechazadas)
        } finally {
            enviando.set(false)
        }
    }

    private sealed interface Una {
        data class Llego(val resultado: ResultadoOcurrencia) : Una
        /** [fallo]: el intento no salió (sin señal, corte o servidor ocupado) y espera antes de repetirse. */
        data class Queda(val pendiente: OcurrenciaPendiente, val conSenal: Boolean, val fallo: Boolean = true) : Una
        data class Rechazada(val mensaje: String) : Una
        data object SinRegistro : Una
    }

    private fun enviarUna(c: Context, api: Api, original: OcurrenciaPendiente): Una {
        var p = original
        for (orden in 1..p.fotos) {
            if (orden in p.subidas) continue
            val bytes = try {
                FotosDeOcurrencia.foto(c, p.uuid, orden).readBytes()
            } catch (e: IOException) {
                return Una.Rechazada("Una foto de tu ocurrencia se perdió en el celular. Escríbela de nuevo.")
            }
            when (val r = api.postArchivo("$RUTA/${p.uuid}/fotos/$orden", bytes, "image/jpeg")) {
                is Api.Respuesta.Bien -> {
                    // Si ya llegó entera antes (un reintento), no hay nada más que enviar.
                    if (Modelos.codigoFoto(r.cuerpo) == "YA_REGISTRADA") break
                    p = p.copy(subidas = p.subidas + orden)
                }
                is Api.Respuesta.Rechazo -> return rechazo(r, p)
                is Api.Respuesta.SinConexion -> return Una.Queda(p, conSenal = false)
            }
        }
        val cuerpo = Modelos.cuerpoOcurrencia(p.uuid, p.texto, p.fotos, Instant.ofEpochMilli(p.horaCelularMs))
        return when (val r = api.post(RUTA, cuerpo)) {
            is Api.Respuesta.Bien -> {
                val resultado = Modelos.resultadoOcurrencia(r.cuerpo)
                when {
                    resultado == null -> Una.Queda(p, conSenal = true)
                    // El servidor no tiene alguna foto (por ejemplo, pasaron 24 horas): se vuelven a enviar.
                    // No es un fallo: se envían en el siguiente intento, sin pausa.
                    resultado.codigo == "FALTAN_FOTOS" ->
                        Una.Queda(p.copy(subidas = p.subidas - resultado.faltan.toSet()), conSenal = true, fallo = false)
                    else -> Una.Llego(resultado)
                }
            }
            is Api.Respuesta.Rechazo -> rechazo(r, p)
            is Api.Respuesta.SinConexion -> Una.Queda(p, conSenal = false)
        }
    }

    private fun rechazo(r: Api.Respuesta.Rechazo, p: OcurrenciaPendiente): Una = when {
        r.estado == 401 -> Una.SinRegistro
        // Ocupado o con muchas fotos esperando: se intenta después.
        Envios.seReintenta(r.estado) -> Una.Queda(p, conSenal = true)
        // Lo demás no se arregla reenviándolo (foto dañada, texto muy corto…).
        else -> Una.Rechazada(r.mensaje.ifBlank { "El servidor no aceptó tu ocurrencia (código ${r.estado})." })
    }
}
