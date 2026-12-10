package pe.cecom.agente.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import pe.cecom.agente.logica.Paleta

// Pantallas siempre claras, aunque el celular esté en modo oscuro (D212): en modo oscuro los
// botones se confundían. Los colores y su contraste están en logica/Paleta.kt.
private val Claro = lightColorScheme(
    primary = Color(Paleta.PRINCIPAL),
    onPrimary = Color(Paleta.SOBRE_PRINCIPAL),
    primaryContainer = Color(0xFFE8F0FE),
    onPrimaryContainer = Color(0xFF12305F),
    secondary = Color(Paleta.TEXTO_SUAVE),
    onSecondary = Color.White,
    background = Color(Paleta.FONDO),
    onBackground = Color(Paleta.TEXTO),
    surface = Color(Paleta.TARJETA),
    onSurface = Color(Paleta.TEXTO),
    surfaceVariant = Color(Paleta.BORDE_TARJETA),
    onSurfaceVariant = Color(Paleta.TEXTO_SUAVE),
    outline = Color(Paleta.BORDE_SECUNDARIO),
    error = Color(0xFF9F1239),
    onError = Color.White,
    errorContainer = Color(0xFFFDE2E8),
    onErrorContainer = Color(0xFF7F1D3A),
)

@Composable
fun TemaCecom(contenido: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Claro, content = contenido)
}
