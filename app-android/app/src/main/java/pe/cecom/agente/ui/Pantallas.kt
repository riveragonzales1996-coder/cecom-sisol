package pe.cecom.agente.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.io.File
import java.time.Instant
import kotlinx.coroutines.delay
import pe.cecom.agente.EstadoApp
import pe.cecom.agente.FaseEmergencia
import pe.cecom.agente.Pantalla
import pe.cecom.agente.celular.Accion
import pe.cecom.agente.celular.EstadoPunto
import pe.cecom.agente.celular.Punto
import pe.cecom.agente.celular.Revision
import pe.cecom.agente.celular.ServicioAlarma
import pe.cecom.agente.celular.ServicioTurno
import pe.cecom.agente.datos.Aviso
import pe.cecom.agente.datos.DiaHoras
import pe.cecom.agente.datos.Modelos
import pe.cecom.agente.datos.ResultadoLlegada
import pe.cecom.agente.datos.ResultadoReporte
import pe.cecom.agente.datos.Turno
import pe.cecom.agente.logica.Ayuda
import pe.cecom.agente.logica.EmergenciaReglas
import pe.cecom.agente.logica.Equipos
import pe.cecom.agente.logica.Horas
import pe.cecom.agente.logica.Navegacion
import pe.cecom.agente.logica.RespuestaAviso
import pe.cecom.agente.logica.Tarea
import pe.cecom.agente.logica.Tareas
import pe.cecom.agente.logica.Textos
import pe.cecom.agente.logica.Validacion

/** Toda la app: encabezado, mensaje de la última acción y la pantalla que toca. */
@Composable
fun AppAgente(estado: EstadoApp) {
    Scaffold(containerColor = MaterialTheme.colorScheme.background) { relleno ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(relleno)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Encabezado(estado.modoPruebas, claveAyuda(estado.pantalla))
            estado.mensaje?.let { MensajeTarjeta(it, estado::cerrarMensaje) }
            when (val p = estado.pantalla) {
                Pantalla.Cargando -> Cargando()
                Pantalla.Servidor -> PantallaServidor(estado)
                is Pantalla.SinConexion -> PantallaSinConexion(estado, p.mensaje)
                is Pantalla.Actualizar -> PantallaActualizar(estado, p.minima)
                Pantalla.Activar -> PantallaActivar(estado)
                Pantalla.Aviso -> PantallaAviso(estado)
                Pantalla.Revision -> PantallaRevision(estado)
                Pantalla.Inicio -> PantallaInicio(estado)
                is Pantalla.Llegada -> PantallaLlegada(estado, p.resultado)
                is Pantalla.RelevoEquipos -> PantallaEquipos(estado, p.uuid)
                is Pantalla.Reporte -> PantallaReporte(estado, p.resultado)
                is Pantalla.NoAsistire -> PantallaNoAsistire(estado, p.uuid)
                Pantalla.Ocurrencia -> PantallaOcurrencia(estado)
                Pantalla.Emergencia -> PantallaEmergencia(estado)
                Pantalla.EmergenciaEnviada -> PantallaEmergenciaEnviada(estado)
                Pantalla.Semana -> PantallaSemana(estado)
                Pantalla.Horas -> PantallaHoras(estado)
            }
            Spacer(Modifier.heightIn(min = 24.dp))
        }
    }
}

/** La ayuda de cada pantalla (D64); «Cargando» no tiene. */
private fun claveAyuda(p: Pantalla): String? = when (p) {
    Pantalla.Cargando -> null
    Pantalla.Servidor -> Ayuda.SERVIDOR
    is Pantalla.SinConexion -> Ayuda.SIN_CONEXION
    is Pantalla.Actualizar -> Ayuda.ACTUALIZAR
    Pantalla.Activar -> Ayuda.ACTIVAR
    Pantalla.Aviso -> Ayuda.AVISO
    Pantalla.Revision -> Ayuda.REVISION
    Pantalla.Inicio -> Ayuda.INICIO
    is Pantalla.Llegada -> Ayuda.LLEGADA
    is Pantalla.RelevoEquipos -> Ayuda.EQUIPOS
    is Pantalla.Reporte -> Ayuda.REPORTE
    is Pantalla.NoAsistire -> Ayuda.NO_ASISTIRE
    Pantalla.Ocurrencia -> Ayuda.OCURRENCIA
    Pantalla.Emergencia -> Ayuda.EMERGENCIA
    Pantalla.EmergenciaEnviada -> Ayuda.EMERGENCIA_ENVIADA
    Pantalla.Semana -> Ayuda.SEMANA
    Pantalla.Horas -> Ayuda.HORAS
}

@Composable
private fun Encabezado(modoPruebas: Boolean, ayuda: String?) {
    // Al cambiar de pantalla, la ayuda se cierra.
    var abierta by remember(ayuda) { mutableStateOf(false) }
    val texto = Ayuda.de(ayuda)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            "CECOM Control · Agente",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
        )
        if (modoPruebas) {
            Etiqueta("VERSIÓN DE PRUEBAS", Colores.revisarFondo, Colores.revisarTexto)
        }
        if (texto != null) {
            BotonTexto(if (abierta) "Ocultar la ayuda" else "¿Cómo se usa esta pantalla?") { abierta = !abierta }
            if (abierta) {
                Tarjeta {
                    Subtitulo("Para qué sirve")
                    Parrafo(texto.paraQue)
                    Subtitulo("Pasos")
                    texto.pasos.forEachIndexed { i, paso -> Parrafo("${i + 1}. $paso") }
                }
            }
        }
    }
}

@Composable
private fun Cargando() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(modifier = Modifier.size(28.dp))
        Spacer(Modifier.width(14.dp))
        Parrafo("Conectando con el servidor…")
    }
}

// ---------------------------------------------------------------------- servidor (solo pruebas)

@Composable
private fun PantallaServidor(estado: EstadoApp) {
    var direccion by rememberSaveable { mutableStateOf(estado.servidor ?: "http://") }
    Titulo("Servidor de pruebas")
    Parrafo(
        "En la PC, haz doble clic en modo-wifi.bat. Al terminar te muestra una dirección como " +
            "http://192.168.1.50:8081. Escríbela aquí, igual.",
    )
    OutlinedTextField(
        value = direccion,
        onValueChange = { direccion = it.trim().take(100) },
        label = { Text("Dirección del servidor") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Uri,
            imeAction = ImeAction.Done,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
    BotonPrincipal(
        Tareas.texto(estado.tarea, Tarea.SERVIDOR, "Probar y guardar", "Probando…"),
        { estado.guardarServidor(direccion) },
        habilitado = !estado.ocupado,
    )
    if (estado.servidor != null) {
        BotonTexto("Volver sin cambiar", estado::arrancar)
    }
    Nota("Esta pantalla solo existe en la versión de depuración. La app que se reparte se conecta sola al servidor seguro (https).")
}

@Composable
private fun PantallaSinConexion(estado: EstadoApp, mensaje: String) {
    // Hallazgo 294: mientras está a la vista vuelve a intentar sola. El reloj sigue también con la
    // app oculta, y ahí no se intenta nada: lo decide EstadoApp.reintentarSola.
    LaunchedEffect(Unit) {
        while (true) {
            delay(Navegacion.REINTENTO_SIN_CONEXION_MS)
            estado.reintentarSola()
        }
    }
    Titulo("Sin conexión")
    // Hallazgo 230: la emergencia no necesita los datos del inicio (queda guardada y se sigue
    // intentando sola), así que el botón está también aquí si el celular ya está registrado.
    if (estado.emergenciaSinConexion()) {
        BotonEmergencia("EMERGENCIA", estado::abrirEmergencia)
    }
    Parrafo(mensaje)
    BotonPrincipal("Reintentar", estado::arrancar)
    if (estado.servidorEditable) {
        BotonTexto("Cambiar la dirección del servidor", estado::cambiarServidor)
    }
}

@Composable
private fun PantallaActualizar(estado: EstadoApp, minima: Int) {
    Titulo("Hace falta otra versión de la app")
    Parrafo(
        "El servidor ya no acepta esta versión de la app (versión ${pe.cecom.agente.BuildConfig.VERSION_CODE}; " +
            "pide la $minima o superior). Pide la versión nueva al administrador.",
    )
    BotonPrincipal("Reintentar", estado::arrancar)
}

// ---------------------------------------------------------------------- activar

@Composable
private fun PantallaActivar(estado: EstadoApp) {
    var dni by rememberSaveable { mutableStateOf("") }
    var codigo by rememberSaveable { mutableStateOf("") }
    val listo = Validacion.dni(dni) != null && Validacion.codigo(codigo) != null

    Titulo("Activar este celular")
    Parrafo("Escribe tu DNI (o tu carnet de extranjería) y el código que te dio el administrador. El código sirve una sola vez y vence.")
    OutlinedTextField(
        value = dni,
        onValueChange = { dni = Validacion.filtrarDni(it) },
        label = { Text("DNI o carnet de extranjería") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = codigo,
        onValueChange = { codigo = Validacion.filtrarCodigo(it) },
        label = { Text("Código (8 letras y números)") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Characters,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Ascii,
            imeAction = ImeAction.Done,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
    BotonPrincipal(
        Tareas.texto(estado.tarea, Tarea.ACTIVAR, "Activar este celular", "Activando…"),
        { estado.activar(dni, codigo) },
        habilitado = listo && !estado.ocupado,
    )
    Nota("No compartas tu código. Si te equivocas 5 veces, se anula y tendrás que pedir otro.")
    Nota("Este celular quedará registrado a tu nombre. No tienes contraseña: no la necesitas.")
    if (estado.servidorEditable) {
        Nota("Servidor de pruebas: ${estado.servidor ?: "sin dirección"}")
        BotonTexto("Cambiar la dirección del servidor", estado::cambiarServidor)
    }
}

// ---------------------------------------------------------------------- aviso de ubicación

@Composable
private fun PantallaAviso(estado: EstadoApp) {
    val aviso = estado.inicio?.aviso
    Titulo("Uso de tu ubicación")
    // Hallazgo 242: siempre a la vista, también con el aviso pendiente de responder. Antes, para
    // llegar a la emergencia había que leer todo el texto, marcar «He leído» y responder (y eso
    // necesita conexión). El servidor recibe la emergencia sin el aviso aceptado (D154, D173).
    BotonEmergencia("EMERGENCIA", estado::abrirEmergencia)
    if (aviso == null) {
        Parrafo("No hay un aviso vigente en el servidor.")
        BotonPrincipal("Volver al inicio", estado::irAlInicio)
        return
    }
    var leido by rememberSaveable { mutableStateOf(false) }
    var confirmarRetiro by remember { mutableStateOf(false) }

    if (aviso.borrador) {
        Etiqueta(
            "Borrador pendiente de revisión legal · versión ${aviso.version}",
            Colores.revisarFondo,
            Colores.revisarTexto,
        )
    }
    Tarjeta { Parrafo(aviso.texto) }
    RespuestaActual(aviso)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .toggleable(value = leido, onValueChange = { leido = it }, role = Role.Checkbox),
    ) {
        Checkbox(checked = leido, onCheckedChange = null)
        Spacer(Modifier.width(10.dp))
        Parrafo("He leído y entiendo este aviso")
    }
    // No se ofrece repetir la respuesta que ya está registrada (D202).
    if (RespuestaAviso.ofrecerAcepto(aviso.respuesta)) {
        BotonPrincipal("Acepto", { estado.responderAviso(true) }, habilitado = leido && !estado.ocupado)
    }
    if (RespuestaAviso.ofrecerNoAcepto(aviso.respuesta)) {
        // Retirar una aceptación ya dada apaga el uso de la ubicación: se confirma antes, para que
        // no ocurra por un toque equivocado (D234). El derecho a retirarla no cambia (D202).
        val retira = aviso.respuesta == RespuestaAviso.ACEPTO
        BotonSecundario(
            if (retira) "Ya no acepto" else "No acepto",
            { if (retira) confirmarRetiro = true else estado.responderAviso(false) },
            habilitado = leido && !estado.ocupado,
        )
    }
    if (confirmarRetiro) {
        AlertDialog(
            onDismissRequest = { confirmarRetiro = false },
            title = { Text("¿Retirar tu aceptación?") },
            text = {
                Text(
                    "La app dejará de usar tu ubicación: no podrás reportar tu llegada ni enviar " +
                        "tus reportes desde el celular. Puedes volver a aceptar cuando quieras.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmarRetiro = false
                    estado.responderAviso(false)
                }) { Text("Sí, ya no acepto") }
            },
            dismissButton = {
                TextButton(onClick = { confirmarRetiro = false }) { Text("Cancelar") }
            },
        )
    }
    Nota(
        "Si no aceptas, la app no usará tu ubicación: no podrás reportar tu llegada ni enviar tus " +
            "reportes desde el celular. La emergencia y la confirmación de asistencia sí funcionan. " +
            "Puedes cambiar tu respuesta cuando quieras desde el inicio.",
    )
    if (aviso.respuesta != "PENDIENTE") {
        BotonTexto("Volver al inicio sin cambiar", estado::irAlInicio)
    }
}

@Composable
private fun RespuestaActual(aviso: Aviso) {
    val cuando = aviso.respondido?.let { " (" + Horas.fechaYHora(it) + ")" } ?: ""
    when (aviso.respuesta) {
        "ACEPTO" -> Etiqueta("Tu respuesta actual: aceptas$cuando", Colores.bienFondo, Colores.bienTexto)
        "NO_ACEPTO" -> Etiqueta("Tu respuesta actual: no aceptas$cuando", Colores.faltaFondo, Colores.faltaTexto)
        else -> Etiqueta("Todavía no respondes", Colores.neutroFondo, Colores.neutroTexto)
    }
}

// ---------------------------------------------------------------------- revisión del celular

@Composable
private fun PantallaRevision(estado: EstadoApp) {
    val contexto = LocalContext.current
    val actividad = remember(contexto) { contexto.buscarActividad() }
    val lanzador = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        estado.alVolver()
    }
    val usaUbicacion = estado.inicio?.aviso?.respuesta == "ACEPTO"
    val vueltas = estado.vueltas
    val puntos = remember(vueltas, usaUbicacion, actividad) {
        if (actividad == null) emptyList() else Revision.puntos(actividad, estado.almacen, usaUbicacion, estado.nombreApp)
    }

    Titulo("Revisión del celular")
    Parrafo("Para que la app funcione durante tu turno, este celular necesita estos ajustes. Toca cada botón y vuelve a la app.")
    for (punto in puntos) {
        TarjetaPunto(punto) { accion ->
            when (accion) {
                is Accion.PedirPermisos -> {
                    estado.almacen.anotarPedido(accion.clave)
                    lanzador.launch(accion.permisos)
                }
                is Accion.AbrirAjustes ->
                    if (!Revision.abrir(contexto, accion.intentos)) {
                        estado.mostrarError("No se pudo abrir ese ajuste en este celular. Búscalo a mano en Ajustes.")
                    }
                Accion.ProbarAlarma ->
                    if (!ServicioAlarma.probar(contexto)) {
                        estado.mostrarError("Este celular no dejó sonar la alarma. Revisa los ajustes de la app.")
                    }
            }
        }
    }
    val faltan = puntos.count { it.estado == EstadoPunto.FALTA }
    Nota(
        if (faltan == 0) {
            "Todo lo que la app puede comprobar está listo."
        } else {
            "Faltan $faltan ajustes. Puedes continuar y completarlos después desde el inicio."
        },
    )
    BotonPrincipal("Continuar", estado::terminarRevision)
}

@Composable
private fun TarjetaPunto(punto: Punto, alPulsar: (Accion) -> Unit) {
    Tarjeta {
        Subtitulo(punto.titulo)
        when (punto.estado) {
            EstadoPunto.BIEN -> Etiqueta("Listo", Colores.bienFondo, Colores.bienTexto)
            EstadoPunto.FALTA -> Etiqueta("Falta", Colores.faltaFondo, Colores.faltaTexto)
            EstadoPunto.REVISAR -> Etiqueta("Revisar a mano", Colores.revisarFondo, Colores.revisarTexto)
            EstadoPunto.NO_APLICA -> Etiqueta("No aplica", Colores.neutroFondo, Colores.neutroTexto)
        }
        Parrafo(punto.explicacion)
        val accion = punto.accion
        val boton = punto.boton
        // Un punto listo no necesita botón, salvo la prueba de la alarma.
        if (accion != null && boton != null && (punto.estado != EstadoPunto.BIEN || accion is Accion.ProbarAlarma)) {
            BotonSecundario(boton, { alPulsar(accion) })
        }
    }
}

private fun Context.buscarActividad(): Activity? {
    var actual: Context? = this
    while (actual is ContextWrapper) {
        if (actual is Activity) return actual
        actual = actual.baseContext
    }
    return null
}

// ---------------------------------------------------------------------- inicio

@Composable
private fun PantallaInicio(estado: EstadoApp) {
    val datos = estado.inicio
    if (datos == null) {
        Cargando()
        return
    }
    var horaServidor by remember { mutableStateOf(estado.horaServidor()) }
    LaunchedEffect(datos) {
        while (true) {
            horaServidor = estado.horaServidor()
            delay(10_000)
        }
    }
    // El inicio se vuelve a leer solo (por ejemplo, el estado de la llegada). Este reloj sigue también
    // con la app oculta: así llegan el aviso pendiente y el recordatorio del próximo turno. Lo que no
    // hace oculta es empezar el envío de la ubicación (hallazgo 280, EstadoApp.revisarTurno).
    LaunchedEffect(Unit) {
        while (true) {
            delay(90_000)
            estado.refrescar()
        }
    }
    // Mientras su emergencia espera que la atiendan, se pregunta cada tanto (D205).
    LaunchedEffect(datos.emergencia?.estado) {
        while (datos.emergencia?.estado == "RECIBIDA") {
            delay(EmergenciaReglas.CONSULTA_MS)
            estado.consultarEmergencia()
        }
    }

    Titulo("Hola, ${datos.nombres}")
    // Siempre a la vista: también fuera de turno y sin el aviso aceptado (D154, D173).
    BotonEmergencia("EMERGENCIA", estado::abrirEmergencia)
    TarjetaMiEmergencia(estado)
    TarjetaEmpezarTurno(estado)
    Tarjeta {
        Nota("Hora del servidor")
        Text(
            horaServidor?.let { Horas.hora(it) } ?: "--:--",
            style = MaterialTheme.typography.displaySmall,
            fontWeight = FontWeight.Bold,
        )
        val desfase = horaServidor?.let { Horas.textoDesfase(Horas.desfaseMinutos(it, Instant.now())) }
        if (desfase != null) {
            Text(
                "$desfase Activa «Fecha y hora automáticas» (Revisión del celular). El sistema usa siempre la hora del servidor.",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
    // Hallazgo 246: si a este celular le falta algo para que la alarma suene, las tarjetas lo
    // advierten en vez de prometerla. Se mira al entrar al inicio y cada vez que la app vuelve a
    // la vista (el agente cambia los ajustes afuera), como en la revisión del celular.
    val vueltas = estado.vueltas
    val alarmaPuedeFallar = remember(vueltas) { estado.alarmaPuedeFallar() }
    // Lo que hay que responder ahora va primero (F2.3).
    TarjetaReporte(estado, horaServidor, alarmaPuedeFallar)
    TarjetaAsistencia(estado, horaServidor, alarmaPuedeFallar)
    TarjetaTurno(datos.turno, respuestaAviso = datos.aviso?.respuesta)
    if (estado.turnoActivo()) {
        TarjetaEnvio(estado)
    } else if (estado.llegadaTemprana()) {
        TarjetaLlegadaTemprana(estado)
    }
    BotonSecundario("Mi semana", estado::abrirSemana, habilitado = !estado.ocupado)
    BotonSecundario("Mis horas", estado::abrirHoras, habilitado = !estado.ocupado)
    BotonSecundario("Reportar una ocurrencia", estado::abrirOcurrencia)
    TarjetaOcurrencias(estado)
    // Con el aviso aceptado basta un enlace al final: puede leerlo o retirar su consentimiento
    // cuando quiera (D202, Ley 29733). Si no aceptó, la tarjeta explica por qué no se usa su ubicación.
    val tarjetaAviso = RespuestaAviso.tarjetaEnElInicio(datos.aviso?.respuesta)
    if (tarjetaAviso) {
        TarjetaAviso(datos.aviso, estado::verAviso)
    }
    BotonSecundario(
        Tareas.texto(estado.tarea, Tarea.ACTUALIZAR, "Actualizar", "Actualizando…"),
        estado::recargar,
        habilitado = !estado.ocupado,
    )
    BotonSecundario("Revisión del celular", estado::abrirRevision)
    if (!tarjetaAviso) {
        BotonTexto("Aviso de uso de la ubicación", estado::verAviso)
    }
    if (estado.servidorEditable) {
        Nota("Servidor de pruebas: ${estado.servidor ?: "sin dirección"}")
        BotonTexto("Cambiar la dirección del servidor", estado::cambiarServidor)
    }
}

/**
 * Su turno y, al final, lo que hay de su llegada. Hallazgo 238: además del estado del puesto, una
 * frase dice qué hacer ahora y por qué no hay botón cuando no lo hay ([Textos.notasDeLlegada]).
 */
@Composable
private fun TarjetaTurno(turno: Turno?, respuestaAviso: String?) {
    Tarjeta {
        if (turno == null) {
            Subtitulo("Tu turno")
            Parrafo("No tienes turnos programados por ahora. Si crees que es un error, consulta con la base.")
        } else {
            Subtitulo(if (turno.estado == "EN_CURSO") "Tu turno de ahora" else "Tu próximo turno")
            Parrafo(Horas.dia(turno.fecha) + " · " + Textos.turno(turno.turno))
            Text(
                Horas.hora(turno.inicio) + " a " + Horas.hora(turno.fin),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            turno.sede?.let { Text("Sede: $it", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold) }
            turno.direccion?.let { Nota(it) }
            turno.zona?.let { Nota("Zona " + Textos.zona(it)) }
            Nota(Textos.tipo(turno.tipo))
            Textos.notasDeLlegada(
                respuestaAviso = respuestaAviso,
                llegada = turno.llegada,
                estadoTurno = turno.estado,
                relevo = turno.relevo,
                // Un retén solo tiene sede cuando el centro de control lo envía a una.
                retenSinSede = turno.tipo == "RETEN" && turno.sede == null,
                dobleTurno = turno.tipo == "DOBLE_TURNO",
            ).forEach { Nota(it) }
        }
    }
}

@Composable
private fun TarjetaAviso(aviso: Aviso?, alVer: () -> Unit) {
    Tarjeta {
        Subtitulo("Aviso de uso de la ubicación")
        if (aviso == null) {
            Nota("No hay un aviso vigente.")
        } else {
            RespuestaActual(aviso)
            Nota(
                when (aviso.respuesta) {
                    "ACEPTO" -> "La app usará tu ubicación solo durante tu turno (versión ${aviso.version} del aviso)."
                    "NO_ACEPTO" -> "La app no usará tu ubicación (versión ${aviso.version} del aviso)."
                    else -> "Lee el aviso y responde."
                },
            )
            BotonSecundario("Ver o cambiar mi respuesta", alVer)
        }
    }
}

// ---------------------------------------------------------------------- emergencia y ocurrencias (F2.4)

/** Su emergencia más reciente (D205): recibida o atendida, con lo que escribió el centro de control. */
@Composable
private fun TarjetaMiEmergencia(estado: EstadoApp) {
    val e = estado.inicio?.emergencia ?: return
    Tarjeta {
        Subtitulo("Tu emergencia de las ${Horas.hora(e.recibida)}")
        val atendida = e.atendida
        if (e.estado == "ATENDIDA") {
            Etiqueta("Atendida" + (atendida?.let { " a las ${Horas.hora(it)}" } ?: ""), Colores.bienFondo, Colores.bienTexto)
            e.nota?.let { Parrafo("El centro de control: $it") }
        } else {
            // Hallazgo 243: «recibida» solo quiere decir que el servidor la guardó; nadie la atendió
            // todavía. No se promete una llamada: se le dice qué hacer y se le da el botón de llamar.
            Etiqueta(Textos.EMERGENCIA_RECIBIDA, Colores.revisarFondo, Colores.revisarTexto)
            Nota(Textos.EMERGENCIA_SIN_ATENDER)
            estado.inicio?.telefonoCentral?.let { BotonLlamar(it) }
            // La pantalla de la emergencia solo existe si se envió desde que se abrió la app: si la
            // app se cerró, el enlace no llevaba a ninguna parte.
            if (estado.emergencia != null) {
                BotonTexto("Ver mi emergencia", estado::verEmergencia)
            }
        }
    }
}

/** Sus ocurrencias recientes y la respuesta del centro de control (D205), y las que esperan señal. */
@Composable
private fun TarjetaOcurrencias(estado: EstadoApp) {
    val lista = estado.inicio?.ocurrencias.orEmpty()
    val guardadas = estado.ocurrenciasGuardadas()
    if (lista.isEmpty() && guardadas == 0) return
    Tarjeta {
        Subtitulo("Tus ocurrencias")
        if (guardadas > 0) {
            Etiqueta(
                if (guardadas == 1) "1 guardada sin señal: se enviará sola" else "$guardadas guardadas sin señal: se enviarán solas",
                Colores.revisarFondo,
                Colores.revisarTexto,
            )
        }
        for (o in lista) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val resumen = if (o.texto.length > 80) o.texto.take(80) + "…" else o.texto
                Text(
                    Horas.fechaYHora(o.recibida) + " · " + resumen +
                        if (o.fotos > 0) " · ${o.fotos} foto" + (if (o.fotos == 1) "" else "s") else "",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (o.estado == "ATENDIDA") {
                    Etiqueta("Respondida", Colores.bienFondo, Colores.bienTexto)
                    o.respuesta?.let { Parrafo("Respuesta: $it") }
                } else {
                    Etiqueta("Recibida", Colores.neutroFondo, Colores.neutroTexto)
                }
            }
        }
    }
}

/** Abre el teléfono con el número de la central (D208): el agente solo toca «llamar». */
@Composable
private fun BotonLlamar(numero: String) {
    val contexto = LocalContext.current
    BotonSecundario(
        "Llamar a la central ($numero)",
        {
            val tel = numero.filter { it.isDigit() || it == '+' }
            try {
                contexto.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$tel")))
            } catch (e: ActivityNotFoundException) {
                // Sin app de teléfono: el número queda a la vista en el botón.
            }
        },
    )
}

/** El segundo toque de la emergencia (prototipo aprobado, D40), con la ubicación según D204. */
@Composable
private fun PantallaEmergencia(estado: EstadoApp) {
    var texto by rememberSaveable { mutableStateOf("") }
    val modo = remember { estado.ubicacionDeEmergencia() }
    Titulo("Emergencia")
    Parrafo("Úsala solo ante un peligro real. El centro de control recibe la alerta con tu sede y te llama.")
    OutlinedTextField(
        value = texto,
        onValueChange = { texto = it.take(Modelos.MAXIMO_TEXTO_EMERGENCIA) },
        label = { Text("Qué pasa (si puedes; no es obligatorio)") },
        modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
    )
    when (modo) {
        EmergenciaReglas.Ubicacion.AUTOMATICA -> {
            BotonEmergencia("Enviar emergencia", { estado.enviarEmergencia(true, texto) })
            Nota("Estás en tu turno: va con tu ubicación de este momento.")
        }
        EmergenciaReglas.Ubicacion.ELIGE -> {
            // Hallazgo 230: sin los datos del inicio (o con el aviso pendiente) no se afirma que no aceptó.
            Nota(EmergenciaReglas.textoElige(estado.inicio?.aviso?.respuesta))
            BotonEmergencia("Enviar con mi ubicación", { estado.enviarEmergencia(true, texto) })
            BotonEmergenciaSecundario("Enviar sin ubicación", { estado.enviarEmergencia(false, texto) })
        }
        EmergenciaReglas.Ubicacion.SIN_PERMISO -> {
            BotonEmergencia("Enviar emergencia", { estado.enviarEmergencia(false, texto) })
            Nota("La app no tiene permiso de ubicación: va sin ella.")
        }
    }
    estado.inicio?.telefonoCentral?.let { BotonLlamar(it) }
    BotonTexto("Cancelar", estado::irAlInicio)
}

/** Cómo va la emergencia: enviando, sin señal, recibida o atendida (D205). */
@Composable
private fun PantallaEmergenciaEnviada(estado: EstadoApp) {
    val e = estado.emergencia
    val vista = estado.inicio?.emergencia
    val atendidaEn = vista?.atendida
    // Atendida después de enviarla: la de antes, ya atendida, no cuenta (hallazgo 206).
    val atendida = e != null && vista?.estado == "ATENDIDA" && atendidaEn != null &&
        EmergenciaReglas.atendida(e.fase == FaseEmergencia.RECIBIDA, atendidaEn, e.atendidaAntes, e.desde)
    LaunchedEffect(e?.fase, atendida) {
        while (e?.fase == FaseEmergencia.RECIBIDA && !atendida) {
            delay(EmergenciaReglas.CONSULTA_MS)
            estado.consultarEmergencia()
        }
    }
    Titulo("Emergencia")
    if (e == null) {
        Parrafo("No hay una emergencia en curso.")
        BotonPrincipal("Volver al inicio", estado::irAlInicio)
        return
    }
    when {
        atendida -> Etiqueta("Atendida", Colores.bienFondo, Colores.bienTexto)
        e.fase == FaseEmergencia.ENVIANDO -> Etiqueta("Enviando…", Colores.neutroFondo, Colores.neutroTexto)
        e.fase == FaseEmergencia.SIN_SENAL -> Etiqueta("Sin señal: se sigue intentando", Colores.revisarFondo, Colores.revisarTexto)
        e.fase == FaseEmergencia.RECIBIDA -> Etiqueta("Recibida", Colores.bienFondo, Colores.bienTexto)
        else -> Etiqueta("No se pudo enviar", Colores.faltaFondo, Colores.faltaTexto)
    }
    Parrafo(e.mensaje)
    if (atendida) {
        // «atendida» ya asegura que hay hora y vista.
        Parrafo("El centro de control la atendió a las ${Horas.hora(atendidaEn)}" + (vista.nota?.let { ": $it" } ?: "."))
    }
    if (e.fase == FaseEmergencia.ENVIANDO || e.fase == FaseEmergencia.SIN_SENAL) {
        CircularProgressIndicator()
    }
    e.ubicacion?.let { Nota(it) }
    estado.inicio?.telefonoCentral?.let { BotonLlamar(it) }
    BotonSecundario("Volver al inicio", estado::irAlInicio)
}

/** Escribir una ocurrencia con fotos de la cámara (no se pide el permiso de cámara, diseño F2 §9). */
@Composable
private fun PantallaOcurrencia(estado: EstadoApp) {
    // Hallazgo 244: el texto vive en el estado de la app (no en esta pantalla), para poder anotarlo
    // en el celular y retomarlo si Android cierra la app con la cámara delante.
    val texto = estado.borradorTexto
    val camara = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { tomada ->
        estado.fotoTomada(tomada)
    }
    val maximo = estado.inicio?.fotosMax ?: 3
    Titulo("Reportar una ocurrencia")
    Parrafo(if (maximo > 0) "Cuenta qué pasó en tu puesto. Si ayuda, agrega fotos (hasta $maximo)." else "Cuenta qué pasó en tu puesto.")
    OutlinedTextField(
        value = texto,
        onValueChange = estado::escribirOcurrencia,
        label = { Text("Qué pasó") },
        minLines = 4,
        modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
    )
    estado.borradorFotos.forEachIndexed { i, archivo -> FilaFoto(i + 1, archivo) { estado.quitarFoto(archivo) } }
    if (estado.borradorFotos.size < maximo) {
        BotonSecundario(
            Tareas.texto(estado.tarea, Tarea.FOTO, "Tomar una foto", "Guardando la foto…"),
            {
                estado.prepararFoto()?.let { destino ->
                    try {
                        camara.launch(destino)
                    } catch (e: ActivityNotFoundException) {
                        estado.fotoTomada(false)
                        estado.mostrarError("Este celular no tiene una app de cámara.")
                    }
                }
            },
            habilitado = !estado.ocupado,
        )
    }
    BotonPrincipal(
        Tareas.texto(estado.tarea, Tarea.OCURRENCIA, "Enviar al centro de control", "Enviando…"),
        estado::enviarOcurrencia,
        habilitado = !estado.ocupado && texto.trim().length >= Modelos.MINIMO_TEXTO_OCURRENCIA,
    )
    Nota("Sin señal, se guarda en el celular y se envía sola después.")
    BotonTexto("Cancelar", estado::cancelarOcurrencia)
}

@Composable
private fun FilaFoto(orden: Int, archivo: File, alQuitar: () -> Unit) {
    val miniatura = remember(archivo) {
        BitmapFactory.decodeFile(archivo.path, BitmapFactory.Options().apply { inSampleSize = 8 })?.asImageBitmap()
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        if (miniatura != null) Image(bitmap = miniatura, contentDescription = "Foto $orden", modifier = Modifier.size(72.dp))
        Text("Foto $orden", modifier = Modifier.weight(1f))
        TextButton(onClick = alQuitar) { Text("Quitar") }
    }
}

// ---------------------------------------------------------------------- mi semana y mis horas (F2.5)

/** Su programación de hoy y los 7 días siguientes (D38, D209). */
@Composable
private fun PantallaSemana(estado: EstadoApp) {
    val s = estado.semana
    Titulo("Mi semana")
    if (s == null) {
        if (estado.tarea == Tarea.CONSULTA) Cargando() else Parrafo("No se pudo leer tu programación. Revisa tu conexión y toca «Actualizar».")
    } else {
        Nota("Hoy y los próximos 7 días, según la programación de la base.")
        for (d in s.dias) {
            Tarjeta {
                Subtitulo(Horas.tituloDia(d.fecha, s.hoy))
                when (Textos.dia(d.que)) {
                    Textos.Dia.TRABAJA -> Etiqueta(d.texto, Colores.bienFondo, Colores.bienTexto)
                    Textos.Dia.LIBRE -> Etiqueta(d.texto, Colores.neutroFondo, Colores.neutroTexto)
                    Textos.Dia.SIN_PROGRAMAR -> Etiqueta(d.texto, Colores.revisarFondo, Colores.revisarTexto)
                }
                if (d.inicio != null && d.fin != null) {
                    Text(
                        "${d.inicio} a ${d.fin}",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                    )
                }
                d.sede?.let { Text("Sede: $it", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold) }
                d.direccion?.let { Nota(it) }
                d.zona?.let { Nota("Zona $it: te avisarán a qué sede vas.") }
                d.feriado?.let { Nota("Feriado: $it") }
                if (Textos.dia(d.que) == Textos.Dia.SIN_PROGRAMAR) Nota("Consulta con la base.")
            }
        }
    }
    BotonSecundario(
        Tareas.texto(estado.tarea, Tarea.CONSULTA, "Actualizar", "Actualizando…"),
        estado::abrirSemana,
        habilitado = !estado.ocupado,
    )
    BotonSecundario("Volver al inicio", estado::irAlInicio)
}

/** Su mes, del día 1 a hoy, semana por semana (D46, D209, D210). */
@Composable
private fun PantallaHoras(estado: EstadoApp) {
    val h = estado.horas
    Titulo("Mis horas")
    if (h == null) {
        if (estado.tarea == Tarea.CONSULTA) Cargando() else Parrafo("No se pudieron leer tus horas. Revisa tu conexión y toca «Actualizar».")
    } else {
        val t = h.totales
        Nota(
            "Del 1 de ${Horas.mes(h.mes)} a hoy. Cada día trabajado cuenta ${h.horasPorDia} horas; " +
                "las extras son las de los dobles turnos autorizados en los que quedó registrada tu llegada.",
        )
        Tarjeta {
            Subtitulo("En lo que va del mes")
            Text(
                "${t.horasNormales + t.horasExtras} horas",
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.Bold,
            )
            Parrafo(
                "${t.trabajados} " + (if (t.trabajados == 1) "día trabajado" else "días trabajados") +
                    ": ${t.horasNormales} h normales y ${t.horasExtras} h extras.",
            )
            Textos.resumenMes(
                t.faltas, t.descansos, t.permisos, t.descansosMedicos, t.vacaciones, t.feriadosLibres, t.feriadosTrabajados,
            )?.let { Nota(it) }
        }
        for (s in h.semanas) {
            Tarjeta {
                Subtitulo("Semana del " + Horas.rango(s.desde, s.hasta))
                Nota(
                    "${s.trabajados} " + (if (s.trabajados == 1) "día" else "días") + " · ${s.horasNormales} h normales" +
                        if (s.horasExtras > 0) " · ${s.horasExtras} h extras" else "",
                )
                for (d in s.dias) FilaDiaHoras(d)
            }
        }
        Nota("El centro de control puede corregir un día del tareo: aquí ves siempre lo último.")
    }
    BotonSecundario(
        Tareas.texto(estado.tarea, Tarea.CONSULTA, "Actualizar", "Actualizando…"),
        estado::abrirHoras,
        habilitado = !estado.ocupado,
    )
    BotonSecundario("Volver al inicio", estado::irAlInicio)
}

@Composable
private fun FilaDiaHoras(d: DiaHoras) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            Horas.dia(d.fecha).replaceFirstChar { it.uppercase() } + " · " + d.texto,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.SemiBold,
        )
        val detalle = Textos.detalleHoras(
            d.ingreso, d.salida, d.salidaEstimada, d.sede, d.horasNormales, d.horasExtras, d.sedeExtra, d.feriado, d.corregido,
        )
        if (detalle.isNotEmpty()) Nota(detalle)
    }
}

// ---------------------------------------------------------------------- turno: ubicación y llegada (F2.2)

/**
 * Desde una hora antes del turno ya puede marcar su llegada (D265): hay sedes que se relevan a las
 * 06:00 o a las 06:30. Lo abre el servidor. Su ubicación se usa solo cuando toca el botón.
 *
 * También el doble turno que le autorizaron (D273): marcarlo es decir que se queda.
 */
@Composable
private fun TarjetaLlegadaTemprana(estado: EstadoApp) {
    val doble = Horas.doblePorMarcar(estado.inicio?.turno)
    Tarjeta {
        Subtitulo(if (doble) "¿Te quedas en doble turno?" else "¿Ya llegaste a tu puesto?")
        Parrafo(
            if (doble) {
                "Te autorizaron este doble turno. Si te quedas, toca el botón dentro de la sede: recién ahí cubres " +
                    "el puesto y cuentan tus horas extras. Si no te quedas, no toques nada y avisa al operador."
            } else {
                "Ya puedes marcar tu llegada: no tienes que esperar a la hora de tu turno."
            },
        )
        BotonPrincipal(
            Tareas.texto(estado.tarea, Tarea.LLEGADA, "Reportar mi llegada", "Revisando tu ubicación…"),
            estado::reportarLlegada,
            habilitado = !estado.ocupado,
        )
        Nota(
            "Tu ubicación se usa solo al tocar el botón y, ya registrada tu llegada, hasta que " +
                if (doble) "terminen tus horas." else "termine tu turno.",
        )
    }
}

/**
 * D289: el envío de la ubicación lo empieza el agente. Mientras no lo toque, la app le insiste y el
 * centro de control lo ve pendiente. «Reportar mi llegada» también empieza su turno.
 */
@Composable
private fun TarjetaEmpezarTurno(estado: EstadoApp) {
    val envio by ServicioTurno.estado.collectAsState()
    if (envio.activo || !estado.faltaEmpezarTurno()) return
    Tarjeta {
        Subtitulo("Ya puedes empezar tu turno")
        Parrafo(
            "Al tocar el botón, la app envía tu ubicación al centro de control hasta que termine tu turno, " +
                "también con la pantalla apagada.",
        )
        BotonGrande("Empezar mi turno", estado::empezarEnvio, habilitado = !estado.ocupado)
        if (estado.llegadaPendiente(enEspera = false)) {
            Nota("Si ya estás en tu puesto, puedes tocar directamente «Reportar mi llegada».")
        }
    }
}

@Composable
private fun TarjetaEnvio(estado: EstadoApp) {
    val envio by ServicioTurno.estado.collectAsState()
    val enEspera = envio.activo && envio.modo == Textos.Envio.ESPERA
    // Si un envío validó la llegada, la tarjeta del turno se actualiza enseguida.
    LaunchedEffect(envio.llegada) {
        if (envio.llegada != null) estado.refrescar()
    }
    // Si el servidor lo saca de la espera (por ejemplo, envían al retén a un puesto), o lo pone en
    // espera, se vuelve a preguntar qué botones van.
    val esperaVista = remember { mutableStateOf(enEspera) }
    LaunchedEffect(enEspera) {
        if (esperaVista.value != enEspera) {
            esperaVista.value = enEspera
            estado.refrescar()
        }
    }
    // Si el envío termina antes de la hora (llegó su relevo y ya se fue, D265), se vuelve a leer su
    // turno: así no queda a la vista que el envío está «Detenido».
    val activoVisto = remember { mutableStateOf(envio.activo) }
    LaunchedEffect(envio.activo) {
        if (activoVisto.value && !envio.activo) estado.refrescar()
        activoVisto.value = envio.activo
    }
    // D229: con el envío funcionando, esta tarjeta no se muestra (no es información del turno). Solo
    // aparece cuando el agente tiene que hacer algo: dar el permiso, volver a empezar el envío,
    // encender el GPS o revisar su conexión. Si falta empezar el turno, eso lo dice la tarjeta de
    // arriba (D289).
    val hayQueActuar = !estado.faltaEmpezarTurno() && (
        !estado.ubicacionPermitida() || !envio.activo ||
            (envio.modo != Textos.Envio.ENVIANDO && envio.modo != Textos.Envio.ESPERA)
        )
    if (hayQueActuar) {
        Tarjeta {
            Subtitulo("Tu ubicación en el turno")
            when {
                !estado.ubicacionPermitida() -> {
                    Etiqueta("Falta el permiso de ubicación precisa", Colores.faltaFondo, Colores.faltaTexto)
                    Parrafo("Sin ese permiso la app no puede enviar tu ubicación ni validar tu llegada.")
                    BotonSecundario("Revisión del celular", estado::abrirRevision)
                }
                !envio.activo -> {
                    Etiqueta("Detenido", Colores.faltaFondo, Colores.faltaTexto)
                    Parrafo("El envío de tu ubicación no está funcionando (por ejemplo, después de reiniciar el celular).")
                    BotonSecundario("Empezar a enviar mi ubicación", estado::empezarEnvio, habilitado = !estado.ocupado)
                }
                else -> {
                    Etiqueta("Atención", Colores.revisarFondo, Colores.revisarTexto)
                    Parrafo(Textos.envio(envio.modo, envio.guardadas, envio.intervaloSeg))
                    envio.ultimoEnvioMs?.let { Nota("Último envío: " + Horas.hora(Instant.ofEpochMilli(it))) }
                }
            }
        }
    }
    envio.llegada?.let { llegada ->
        Tarjeta {
            Etiqueta("Llegada validada", Colores.bienFondo, Colores.bienTexto)
            Parrafo(llegada.mensaje)
            BotonTexto("Entendido") { ServicioTurno.olvidarLlegada() }
        }
    }
    // Solo si el servidor dice que tiene un puesto al que llegar y todavía no llegó. En espera (por
    // ejemplo, un retén al que todavía no envían) o ya registrada la llegada, no aparece.
    if (estado.llegadaPendiente(enEspera)) {
        BotonPrincipal(
            Tareas.texto(estado.tarea, Tarea.LLEGADA, "Reportar mi llegada", "Revisando tu ubicación…"),
            estado::reportarLlegada,
            habilitado = !estado.ocupado,
        )
    }
    if (estado.equiposPendientes()) {
        BotonPrincipal("Relevo de equipos", estado::abrirEquipos, habilitado = !estado.ocupado)
        Nota("Tu llegada ya está registrada: marca los equipos que recibiste.")
    }
}

@Composable
private fun PantallaLlegada(estado: EstadoApp, resultado: ResultadoLlegada) {
    val tono = Textos.tonoLlegada(resultado.codigo)
    Titulo(Textos.tituloLlegada(resultado.codigo))
    when (tono) {
        Textos.Tono.BIEN -> Etiqueta("Listo", Colores.bienFondo, Colores.bienTexto)
        Textos.Tono.ATENCION -> Etiqueta("Atención", Colores.revisarFondo, Colores.revisarTexto)
        Textos.Tono.MAL -> Etiqueta("No se puede validar", Colores.faltaFondo, Colores.faltaTexto)
        Textos.Tono.NEUTRO -> Etiqueta("Información", Colores.neutroFondo, Colores.neutroTexto)
    }
    Tarjeta { Parrafo(resultado.mensaje) }
    Nota("Lo decide el servidor con su hora y la ubicación de tu celular. La app nunca mueve tu ubicación.")
    if (tono == Textos.Tono.BIEN && estado.equiposPendientes()) {
        BotonPrincipal("Relevo de equipos", estado::abrirEquipos, habilitado = !estado.ocupado)
    }
    // Hallazgo 241: solo donde volver a tocar puede cambiar el resultado. Con «Avisa al operador» o
    // «Fuera del horario de llegada» el botón no servía de nada; y si el servidor fallaba, no salía.
    if (Textos.reintentarLlegada(resultado.codigo)) {
        BotonPrincipal(
            Tareas.texto(estado.tarea, Tarea.LLEGADA, "Intentar de nuevo", "Revisando tu ubicación…"),
            estado::reportarLlegada,
            habilitado = !estado.ocupado,
        )
    }
    BotonSecundario("Volver al inicio", estado::irAlInicio, habilitado = !estado.ocupado)
}

/** El reporte de la ronda abierta (F2.3). Sin ronda, solo dice a qué hora será la próxima. */
@Composable
private fun TarjetaReporte(estado: EstadoApp, ahora: Instant?, alarmaPuedeFallar: Boolean) {
    val ronda = estado.rondaAbierta(ahora)
    if (ronda == null) {
        estado.proximaRonda(ahora)?.let {
            Tarjeta {
                Subtitulo("Reportes")
                Nota("Tu próximo reporte es a las ${Horas.hora(it)}. " + Textos.notaAlarma(alarmaPuedeFallar))
            }
        }
        return
    }
    Tarjeta {
        Subtitulo("Ronda de las ${Horas.hora(ronda.hora)}")
        when (estado.estadoDeLaRonda(ronda)) {
            Textos.Ronda.ENVIADO -> {
                Etiqueta("Reporte enviado", Colores.bienFondo, Colores.bienTexto)
                estado.proximaRonda(ahora)?.let { Nota("Tu próximo reporte es a las ${Horas.hora(it)}.") }
            }
            // Hallazgo 239: el reporte sigue en el celular. No se dice «enviado» hasta que el servidor lo tenga.
            Textos.Ronda.GUARDADO -> {
                Etiqueta(Textos.REPORTE_GUARDADO, Colores.revisarFondo, Colores.revisarTexto)
                Nota(Textos.notaReporteGuardado(Horas.hora(ronda.cierra)))
                estado.proximaRonda(ahora)?.let { Nota("Tu próximo reporte es a las ${Horas.hora(it)}.") }
            }
            Textos.Ronda.FALTA -> {
                Etiqueta("Falta tu reporte", Colores.revisarFondo, Colores.revisarTexto)
                Parrafo(
                    "Envíalo antes de las ${Horas.hora(ronda.cierra)}, desde tu puesto: el servidor revisa " +
                        "tu ubicación de ese momento.",
                )
                BotonPrincipal(
                    Tareas.texto(estado.tarea, Tarea.REPORTE, "Enviar mi reporte", "Enviando tu reporte…"),
                    estado::enviarReporte,
                    habilitado = !estado.ocupado,
                )
                // D244: mientras se envía, se dice qué está pasando y cuánto falta.
                estado.pasoReporte?.let { Nota(it) }
            }
        }
    }
}

/** La confirmación de asistencia de su próximo turno (D62). No usa la ubicación. */
@Composable
private fun TarjetaAsistencia(estado: EstadoApp, ahora: Instant?, alarmaPuedeFallar: Boolean) {
    val abierta = estado.asistenciaAbierta(ahora)
    if (abierta == null) {
        estado.asistenciaPorAbrir(ahora)?.let {
            Tarjeta {
                Subtitulo("Confirmación de asistencia")
                Nota(
                    "El ${Horas.dia(it.fecha)} a las ${Horas.hora(it.abre)} te pediremos confirmar si " +
                        "asistirás a tu turno de las ${Horas.hora(it.inicio)}. " + Textos.notaAlarma(alarmaPuedeFallar),
                )
            }
        }
        return
    }
    val turno = "tu turno de las ${Horas.hora(abierta.inicio)}" + (abierta.puesto?.let { " ($it)" } ?: "")
    Tarjeta {
        Subtitulo("¿Asistirás a $turno?")
        when (abierta.respuesta) {
            "CONFIRMO" -> {
                Etiqueta("Confirmaste que asistirás", Colores.bienFondo, Colores.bienTexto)
                abierta.respondida?.let { Nota("Respondiste a las ${Horas.hora(it)}.") }
                BotonTexto("Cambiar mi respuesta", estado::abrirNoAsistire)
            }
            "NO_IRA" -> {
                Etiqueta("Avisaste que no asistirás", Colores.revisarFondo, Colores.revisarTexto)
                abierta.motivo?.let { Parrafo("Motivo: $it") }
                Nota("El centro de control ya lo ve. Esto no reemplaza el permiso formal.")
                BotonSecundario("Sí asistiré", estado::confirmarAsistencia, habilitado = !estado.ocupado)
            }
            else -> {
                Etiqueta("Falta tu respuesta", Colores.revisarFondo, Colores.revisarTexto)
                Parrafo("Responde antes de las ${Horas.hora(abierta.inicio)}.")
                BotonPrincipal(
                    Tareas.texto(estado.tarea, Tarea.ASISTENCIA, "Sí, asistiré", "Enviando…"),
                    estado::confirmarAsistencia,
                    habilitado = !estado.ocupado,
                )
                BotonSecundario("No asistiré", estado::abrirNoAsistire, habilitado = !estado.ocupado)
            }
        }
    }
}

@Composable
private fun PantallaReporte(estado: EstadoApp, resultado: ResultadoReporte) {
    val tono = Textos.tonoReporte(resultado.codigo)
    Titulo(Textos.tituloReporte(resultado.codigo))
    when (tono) {
        Textos.Tono.BIEN -> Etiqueta("Listo", Colores.bienFondo, Colores.bienTexto)
        Textos.Tono.ATENCION -> Etiqueta("Atención", Colores.revisarFondo, Colores.revisarTexto)
        Textos.Tono.MAL -> Etiqueta("No se aceptó", Colores.faltaFondo, Colores.faltaTexto)
        Textos.Tono.NEUTRO -> Etiqueta("Información", Colores.neutroFondo, Colores.neutroTexto)
    }
    Tarjeta { Parrafo(resultado.mensaje) }
    Nota("Lo decide el servidor con su hora y la ubicación de tu celular. La app nunca mueve tu ubicación.")
    if (Textos.reintentarReporte(resultado.codigo) && estado.rondaAbierta() != null) {
        BotonPrincipal(
            Tareas.texto(estado.tarea, Tarea.REPORTE, "Intentar de nuevo", "Enviando tu reporte…"),
            estado::enviarReporte,
            habilitado = !estado.ocupado,
        )
        estado.pasoReporte?.let { Nota(it) }
    }
    BotonSecundario("Volver al inicio", estado::irAlInicio, habilitado = !estado.ocupado)
}

/** «No asistiré»: el motivo es obligatorio (al menos 5 letras) y el centro de control lo ve. */
@Composable
private fun PantallaNoAsistire(estado: EstadoApp, uuid: String) {
    var motivo by rememberSaveable(uuid) { mutableStateOf("") }
    Titulo("No asistiré")
    Parrafo(
        "Escribe por qué no asistirás a tu turno. El centro de control lo verá de inmediato para " +
            "cubrir tu puesto. Este aviso no reemplaza el permiso formal.",
    )
    OutlinedTextField(
        value = motivo,
        onValueChange = { motivo = it.take(Modelos.MAXIMO_MOTIVO) },
        label = { Text("Motivo") },
        minLines = 3,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        modifier = Modifier.fillMaxWidth(),
    )
    BotonPrincipal(
        Tareas.texto(estado.tarea, Tarea.ASISTENCIA, "Enviar mi aviso", "Enviando…"),
        { estado.enviarNoAsistire(uuid, motivo) },
        habilitado = !estado.ocupado && motivo.isNotBlank(),
    )
    BotonTexto("Volver sin enviar", estado::irAlInicio)
}

@Composable
private fun PantallaEquipos(estado: EstadoApp, uuid: String) {
    var recibidos by remember(uuid) { mutableStateOf(setOf<String>()) }
    var arma by remember(uuid) { mutableStateOf<Boolean?>(null) }
    var armaRecibidos by remember(uuid) { mutableStateOf(setOf<String>()) }
    var comentario by rememberSaveable(uuid) { mutableStateOf("") }

    Titulo("Relevo de equipos")
    Parrafo(
        "Marca lo que recibiste al llegar. Lo que no marques se avisará a la base como faltante; " +
            "tu relevo sigue normal.",
    )
    Tarjeta {
        Subtitulo("Equipos")
        for (e in Equipos.EQUIPOS) {
            FilaMarca(e.nombre, e.codigo in recibidos) { marcado ->
                recibidos = if (marcado) recibidos + e.codigo else recibidos - e.codigo
            }
        }
    }
    Tarjeta {
        Subtitulo("¿Recibes arma?")
        if (arma == true) {
            BotonPrincipal("Sí, recibo arma", { arma = true })
            BotonSecundario("No recibo arma", { arma = false })
        } else if (arma == false) {
            BotonSecundario("Sí, recibo arma", { arma = true })
            BotonPrincipal("No recibo arma", { arma = false })
        } else {
            BotonSecundario("Sí, recibo arma", { arma = true })
            BotonSecundario("No recibo arma", { arma = false })
        }
        if (arma == true) {
            for (e in Equipos.DEL_ARMA) {
                FilaMarca(e.nombre, e.codigo in armaRecibidos) { marcado ->
                    armaRecibidos = if (marcado) armaRecibidos + e.codigo else armaRecibidos - e.codigo
                }
            }
        }
        Nota("Es un dato informativo: no reemplaza el control de SUCAMEC.")
    }
    OutlinedTextField(
        value = comentario,
        onValueChange = { comentario = it.take(Equipos.MAXIMO_COMENTARIO) },
        label = { Text("Comentario (opcional)") },
        minLines = 2,
        modifier = Modifier.fillMaxWidth(),
    )
    val faltan = Equipos.faltantes(recibidos, arma == true, armaRecibidos)
    Nota(if (faltan.isEmpty()) "Recibiste todo." else "Se avisará como faltante: " + Equipos.nombres(faltan) + ".")
    BotonPrincipal(
        Tareas.texto(estado.tarea, Tarea.EQUIPOS, "Enviar relevo de equipos", "Enviando…"),
        { estado.enviarEquipos(uuid, recibidos, arma == true, armaRecibidos, comentario) },
        habilitado = arma != null && !estado.ocupado,
    )
    if (arma == null) Nota("Responde si recibes arma para poder enviar.")
    BotonTexto("Volver sin enviar", estado::irAlInicio)
}

@Composable
private fun FilaMarca(texto: String, marcado: Boolean, alCambiar: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .toggleable(value = marcado, onValueChange = alCambiar, role = Role.Checkbox),
    ) {
        Checkbox(checked = marcado, onCheckedChange = null)
        Spacer(Modifier.width(10.dp))
        Parrafo(texto)
    }
}
