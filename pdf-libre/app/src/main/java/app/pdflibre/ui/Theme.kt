package app.pdflibre.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Indigo = Color(0xFF4338CA)
val Violet = Color(0xFF7C3AED)
val Teal = Color(0xFF14B8A6)
val Amber = Color(0xFFF59E0B)

private val Light = lightColorScheme(
    primary = Indigo, onPrimary = Color.White,
    primaryContainer = Color(0xFFE0E7FF), onPrimaryContainer = Color(0xFF1E1B4B),
    secondary = Teal, tertiary = Amber,
    background = Color(0xFFF8F9FD), surface = Color(0xFFF8F9FD),
    surfaceVariant = Color(0xFFEEF0FA), surfaceContainer = Color(0xFFEEF0FA),
)
private val Dark = darkColorScheme(
    primary = Color(0xFFA5B4FC), onPrimary = Color(0xFF1E1B4B),
    primaryContainer = Color(0xFF312E81), onPrimaryContainer = Color(0xFFE0E7FF),
    secondary = Color(0xFF5EEAD4), tertiary = Color(0xFFFCD34D),
    background = Color(0xFF111827), surface = Color(0xFF111827),
    surfaceVariant = Color(0xFF1F2937), surfaceContainer = Color(0xFF1F2937),
)

@Composable
fun PdfTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
