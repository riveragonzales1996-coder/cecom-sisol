package pe.cecom.agente.celular

import android.content.Context
import android.os.SystemClock
import java.io.IOException
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import pe.cecom.agente.datos.Almacen
import pe.cecom.agente.datos.Api
import pe.cecom.agente.datos.Modelos
import pe.cecom.agente.datos.OcurrenciaPendiente
import pe.cecom.agente.datos.Pendientes
import pe.cecom.agente.datos.ResultadoOcurrencia
import pe.cecom.agente.logica.Subidas

/**
 * Envío de las ocurrencias (F2.4): primero cada foto que falte, una por envío (hallazgo 47);
 * después la ocurrencia, que las junta en el servidor. Sin señal, todo queda guardado en el celular
 * y se envía solo al volver la señal (al abrir la app, con el envío de ubicaciones del turno o con
 * el refresco de cada hora). No usa la ubicación (D173).
 */
object EnvioDeOcurrencias {

    private const val RUTA = "/api/app/v1/ocurrencias"

    /** Más de una semana guardada ya no se envía: el agente debe avisar de otra forma. */
    private const val VENCE_MS = 7L * 24 * 60 * 60 * 1000

    private val candado = Any()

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

    fun guardar(c: Context, p: OcurrenciaPendiente) {
        synchronized(candado) {
            val almacen = Almacen(c)
            val lista = Pendientes.ocurrenciasDeJson(almacen.ocurrenciasPendientes)
            if (lista.any { it.uuid == p.uuid }) return
            almacen.ocurrenciasPendientes = Pendientes.ocurrenciasAJson(lista + p)
        }
    }

    fun pendientes(c: Context): List<OcurrenciaPendiente> =
        Pendientes.ocurrenciasDeJson(Almacen(c).ocurrenciasPendientes)

    /** Envía lo guardado. Se llama fuera del hilo de la pantalla. */
    fun enviarPendientes(c: Context, base: String, secreto: String): Envio {
        synchronized(candado) {
            val almacen = Almacen(c)
            val lista = Pendientes.ocurrenciasDeJson(almacen.ocurrenciasPendientes)
            if (lista.isEmpty()) return Envio(true, emptyList(), emptyList())
            val api = Api(base, secreto)
            val quedan = mutableListOf<OcurrenciaPendiente>()
            val recibidas = mutableListOf<ResultadoOcurrencia>()
            val rechazadas = mutableListOf<String>()
            var registrado = true
            var conSenal = true
            for (original in lista) {
                if (!registrado || !conSenal) {
                    quedan.add(original)
                    continue
                }
                if (System.currentTimeMillis() - original.horaCelularMs > VENCE_MS) {
                    FotosDeOcurrencia.borrar(c, original.uuid)
                    fallos.remove(original.uuid)
                    continue
                }
                // Hallazgo 256: la que falló hace poco espera unos minutos; las demás se intentan.
                if (!Subidas.tocaReintentar(fallos[original.uuid], SystemClock.elapsedRealtime())) {
                    quedan.add(original)
                    continue
                }
                when (val r = enviarUna(c, api, original)) {
                    is Una.Llego -> {
                        FotosDeOcurrencia.borrar(c, original.uuid)
                        fallos.remove(original.uuid)
                        recibidas.add(r.resultado)
                    }
                    is Una.Queda -> {
                        quedan.add(r.pendiente)
                        conSenal = r.conSenal
                        if (r.fallo) fallos[original.uuid] = SystemClock.elapsedRealtime() else fallos.remove(original.uuid)
                    }
                    is Una.Rechazada -> {
                        FotosDeOcurrencia.borrar(c, original.uuid)
                        fallos.remove(original.uuid)
                        rechazadas.add(r.mensaje)
                    }
                    Una.SinRegistro -> {
                        registrado = false
                        quedan.add(original)
                    }
                }
            }
            almacen.ocurrenciasPendientes = if (registrado) Pendientes.ocurrenciasAJson(quedan) else null
            if (!registrado) {
                lista.forEach { FotosDeOcurrencia.borrar(c, it.uuid) }
                fallos.clear()
            }
            return Envio(registrado, recibidas, rechazadas)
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
        r.estado == 429 || r.estado >= 500 -> Una.Queda(p, conSenal = true)
        // Lo demás no se arregla reenviándolo (foto dañada, texto muy corto…).
        else -> Una.Rechazada(r.mensaje.ifBlank { "El servidor no aceptó tu ocurrencia (código ${r.estado})." })
    }
}
