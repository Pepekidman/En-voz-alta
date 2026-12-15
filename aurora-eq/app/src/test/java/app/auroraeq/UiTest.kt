package app.auroraeq

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w400dp-h880dp-xxhdpi")
class UiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun reset() { Store.update { AppState(editingId = "rock", defaultId = "rock") } }

    private fun shot(name: String) {
        val dir = File(System.getProperty("shots.dir") ?: "build/shots").apply { mkdirs() }
        rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun eqScreenRendersAndFaderDrags() {
        rule.setContent { AuroraTheme { Root() } }
        shot("1_ecualizador")
        val before = Store.state.value.editing.gains[5]
        rule.onNodeWithContentDescription("Banda 1k Hz", substring = true).performTouchInput { swipe(center, Offset(centerX, top + 10f), 400) }
        rule.waitForIdle()
        assertTrue("el fader debe subir la banda de 1 kHz", Store.state.value.editing.gains[5] > before)
        // doble toque vuelve a 0 dB
        rule.onNodeWithContentDescription("Banda 1k Hz", substring = true).performTouchInput { doubleClick() }
        rule.waitForIdle()
        assertEquals(0f, Store.state.value.editing.gains[5])
        // deshacer recupera el valor
        rule.onNodeWithContentDescription("Deshacer").performClick()
        rule.waitForIdle()
        assertTrue(Store.state.value.editing.gains[5] > before)
        // restaurar valores de fábrica
        rule.onNodeWithContentDescription("Restaurar").performClick()
        rule.onNodeWithText("Restaurar valores de fábrica").performClick()
        rule.waitForIdle()
        assertTrue(Store.state.value.editing.sameSound(Presets.factory("rock")))
        rule.onRoot().performTouchInput { swipeUp() }
        shot("2_ecualizador_abajo")
    }

    @Test fun thirtyOneBands() {
        Store.update { s -> s.copy(profiles = s.profiles.map { if (it.id == "rock") it.withBands(31) else it }) }
        rule.setContent { AuroraTheme { Root() } }
        shot("3_31_bandas")
    }

    @Test @Config(qualifiers = "w400dp-h1500dp-xxhdpi") fun fullEqTall() {
        Store.update { s -> s.copy(profiles = s.profiles.map { if (it.id == "rock") it.copy(preamp = -3f, bass = 40, balance = 20) else it }) }
        rule.setContent { AuroraTheme { Root() } }
        shot("7_completo")
    }

    @Test fun otherTabs() {
        Store.update { it.copy(seenApps = listOf("com.example.player"), knownDevices = mapOf("bt:JBL Flip 6" to "JBL Flip 6"), deviceMap = mapOf("bt:JBL Flip 6" to "btspk")) }
        rule.setContent { AuroraTheme { Root() } }
        rule.onNodeWithText("Apps").performClick(); shot("4_apps")
        rule.onNodeWithText("Salida").performClick(); shot("5_salida")
        rule.onNodeWithText("Ajustes").performClick(); shot("6_ajustes")
    }
}
