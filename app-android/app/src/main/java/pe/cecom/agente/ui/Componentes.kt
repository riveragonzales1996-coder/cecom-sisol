package pe.cecom.agente.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pe.cecom.agente.Mensaje
import pe.cecom.agente.logica.Paleta

// Botones de al menos 52 dp de alto (docs/DISENO_F2.md §9): se usan con guantes o con prisa.
// Cada tipo tiene su color (D212): principal azul lleno, secundario gris con borde, enlace azul
// subrayado y emergencia roja.

@Composable
fun BotonPrincipal(texto: String, alPulsar: () -> Unit, habilitado: Boolean = true) {
    Button(
        onClick = alPulsar,
        enabled = habilitado,
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = Color(Paleta.PRINCIPAL),
            contentColor = Color(Paleta.SOBRE_PRINCIPAL),
        ),
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
    ) {
        Text(texto, fontSize = 16.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    }
}

/** «Empezar mi turno» (D289): lo primero que tiene que ver al abrir la app a la hora de su turno. */
@Composable
fun BotonGrande(texto: String, alPulsar: () -> Unit, habilitado: Boolean = true) {
    Button(
        onClick = alPulsar,
        enabled = habilitado,
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = Color(Paleta.PRINCIPAL),
            contentColor = Color(Paleta.SOBRE_PRINCIPAL),
        ),
        modifier = Modifier.fillMaxWidth().heightIn(min = 76.dp),
    ) {
        Text(texto, fontSize = 22.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    }
}

@Composable
fun BotonSecundario(texto: String, alPulsar: () -> Unit, habilitado: Boolean = true) {
    OutlinedButton(
        onClick = alPulsar,
        enabled = habilitado,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.5.dp, Color(Paleta.BORDE_SECUNDARIO)),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = Color(Paleta.SECUNDARIO),
            contentColor = Color(Paleta.SOBRE_SECUNDARIO),
        ),
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
    ) {
        Text(texto, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
    }
}

/** Rojo y más alto: la emergencia (F2.4) se encuentra sin buscarla. */
@Composable
fun BotonEmergencia(texto: String, alPulsar: () -> Unit, habilitado: Boolean = true) {
    Button(
        onClick = alPulsar,
        enabled = habilitado,
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = Color(Paleta.EMERGENCIA),
            contentColor = Color(Paleta.SOBRE_EMERGENCIA),
        ),
        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
    ) {
        Text(texto, fontSize = 18.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    }
}

/** La otra opción de la emergencia (por ejemplo, «Enviar sin ubicación»). */
@Composable
fun BotonEmergenciaSecundario(texto: String, alPulsar: () -> Unit, habilitado: Boolean = true) {
    OutlinedButton(
        onClick = alPulsar,
        enabled = habilitado,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(2.dp, Color(Paleta.EMERGENCIA)),
        colors = ButtonDefaults.outlinedButtonColors(containerColor = Color(Paleta.FONDO), contentColor = Color(Paleta.EMERGENCIA)),
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
    ) {
        Text(texto, fontSize = 16.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    }
}

/** Un enlace: azul y subrayado, sin fondo, para que no se confunda con un botón. */
@Composable
fun BotonTexto(texto: String, alPulsar: () -> Unit) {
    TextButton(
        onClick = alPulsar,
        colors = ButtonDefaults.textButtonColors(contentColor = Color(Paleta.ENLACE)),
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
    ) {
        Text(texto, fontSize = 16.sp, textAlign = TextAlign.Center, textDecoration = TextDecoration.Underline)
    }
}

@Composable
fun Tarjeta(contenido: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        border = BorderStroke(1.dp, Color(Paleta.BORDE_TARJETA)),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = contenido,
        )
    }
}

@Composable
fun Titulo(texto: String) {
    Text(texto, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
}

@Composable
fun Subtitulo(texto: String) {
    Text(texto, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
}

@Composable
fun Parrafo(texto: String) {
    Text(texto, style = MaterialTheme.typography.bodyLarge)
}

@Composable
fun Nota(texto: String) {
    Text(texto, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Colores de las etiquetas de estado, legibles en tema claro y oscuro. */
object Colores {
    val bienFondo = Color(0xFFDCFCE7)
    val bienTexto = Color(0xFF14532D)
    val faltaFondo = Color(0xFFFDE2E8)
    val faltaTexto = Color(0xFF7F1D3A)
    val revisarFondo = Color(0xFFFDF0D5)
    val revisarTexto = Color(0xFF6B3F00)
    val neutroFondo = Color(0xFFE6EAF0)
    val neutroTexto = Color(0xFF334155)
    val emergencia = Color(0xFFB91C1C)
}

@Composable
fun Etiqueta(texto: String, fondo: Color, color: Color) {
    Surface(shape = RoundedCornerShape(50), color = fondo, contentColor = color) {
        Text(
            texto,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

/** Mensaje de la última acción: verde si salió bien, rojo si no. */
@Composable
fun MensajeTarjeta(mensaje: Mensaje, alCerrar: () -> Unit) {
    val fondo = if (mensaje.esError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer
    val texto = if (mensaje.esError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = fondo, contentColor = texto),
    ) {
        Column(Modifier.padding(start = 16.dp, top = 12.dp, end = 8.dp, bottom = 4.dp)) {
            Text(mensaje.texto, style = MaterialTheme.typography.bodyLarge)
            TextButton(onClick = alCerrar, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Cerrar", color = texto)
            }
        }
    }
}
