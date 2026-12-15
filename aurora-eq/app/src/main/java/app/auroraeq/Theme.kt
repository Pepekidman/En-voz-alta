package app.auroraeq

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

object C {
    val Bg = Color(0xFF0B0B1A)
    val Surface = Color(0xFF16162E)
    val Surface2 = Color(0xFF1F1F40)
    val Cyan = Color(0xFF22D3EE)
    val Violet = Color(0xFF818CF8)
    val Magenta = Color(0xFFE879F9)
    val Green = Color(0xFF34D399)
    val Amber = Color(0xFFFBBF24)
    val Text = Color(0xFFF1F5F9)
    val Muted = Color(0xFF94A3B8)
    val Grid = Color(0x22FFFFFF)
    val accent = Brush.horizontalGradient(listOf(Cyan, Violet, Magenta))
}

private val scheme = darkColorScheme(
    primary = C.Cyan, onPrimary = Color(0xFF00212A),
    secondary = C.Magenta, tertiary = C.Violet,
    background = C.Bg, surface = C.Surface, onSurface = C.Text, onBackground = C.Text,
    surfaceVariant = C.Surface2, onSurfaceVariant = C.Muted,
    primaryContainer = Color(0xFF123A4A), onPrimaryContainer = C.Text,
    secondaryContainer = Color(0xFF2A2A55), onSecondaryContainer = C.Text,
    outline = Color(0xFF3B3B66)
)

@Composable
fun AuroraTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme) {
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(listOf(Color(0xFF15123F), C.Bg, Color(0xFF080814)))
            )
        ) { content() }
    }
}
