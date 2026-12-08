package pe.cecom.agente.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Colores del prototipo aprobado (docs/mockup/App.dc.html, D40), con contraste alto.
private val Claro = lightColorScheme(
    primary = Color(0xFF1D4ED8),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE8F0FE),
    onPrimaryContainer = Color(0xFF12305F),
    secondary = Color(0xFF475569),
    onSecondary = Color.White,
    background = Color(0xFFF3F5F8),
    onBackground = Color(0xFF16202E),
    surface = Color.White,
    onSurface = Color(0xFF16202E),
    surfaceVariant = Color(0xFFE6EAF0),
    onSurfaceVariant = Color(0xFF334155),
    outline = Color(0xFF94A3B8),
    error = Color(0xFF9F1239),
    onError = Color.White,
    errorContainer = Color(0xFFFDE2E8),
    onErrorContainer = Color(0xFF7F1D3A),
)

private val Oscuro = darkColorScheme(
    primary = Color(0xFF9DB7EE),
    onPrimary = Color(0xFF0F1B2D),
    primaryContainer = Color(0xFF12305F),
    onPrimaryContainer = Color(0xFFD6EAF8),
    secondary = Color(0xFFC3CBD8),
    onSecondary = Color(0xFF0F1B2D),
    background = Color(0xFF0F1B2D),
    onBackground = Color(0xFFE5E7EB),
    surface = Color(0xFF16202E),
    onSurface = Color(0xFFE5E7EB),
    surfaceVariant = Color(0xFF334155),
    onSurfaceVariant = Color(0xFFC7D2E3),
    outline = Color(0xFF94A3B8),
    error = Color(0xFFF0A8B8),
    onError = Color(0xFF4A0D1F),
    errorContainer = Color(0xFF7F1D3A),
    onErrorContainer = Color(0xFFFDE2E8),
)

/** Sigue el tema claro u oscuro del celular. */
@Composable
fun TemaCecom(contenido: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Oscuro else Claro, content = contenido)
}
