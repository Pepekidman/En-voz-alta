package app.auroraeq

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Store.init(this)
        EqService.start(this)
        handleEffectPanel(intent)
        setContent { AuroraTheme { Root() } }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        handleEffectPanel(intent)
    }

    /** Cuando un reproductor abre su botón "Ecualizador", nos pasa su sesión de audio: conectarla ya. */
    private fun handleEffectPanel(i: android.content.Intent?) {
        if (i?.action != android.media.audiofx.AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL) return
        val session = i.getIntExtra(android.media.audiofx.AudioEffect.EXTRA_AUDIO_SESSION, -1)
        if (session <= 0) return
        val open = android.content.Intent(android.media.audiofx.AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION)
            .putExtra(android.media.audiofx.AudioEffect.EXTRA_AUDIO_SESSION, session)
            .putExtra(android.media.audiofx.AudioEffect.EXTRA_PACKAGE_NAME, i.getStringExtra(android.media.audiofx.AudioEffect.EXTRA_PACKAGE_NAME) ?: callingPackage ?: "desconocido")
        runCatching { EqService.start(this, open) }
    }
}

private enum class Tab(val label: String) { EQ("Ecualizador"), APPS("Apps"), OUT("Salida"), SET("Ajustes") }

@Composable
internal fun Root() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) perm.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    val state by Store.state.collectAsState()
    val output by Runtime.output.collectAsState()
    val sessions by Runtime.sessions.collectAsState()
    var tab by remember { mutableStateOf(Tab.EQ) }

    Scaffold(
        containerColor = Color.Transparent,
        contentColor = C.Text,
        topBar = {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Aurora EQ", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = C.Text)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(8.dp).clip(CircleShape)
                                .background(if (!state.enabled) C.Muted else if (sessions.isNotEmpty()) C.Green else C.Amber)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            when {
                                !state.enabled -> "Pausado"
                                sessions.isNotEmpty() -> "${sessions.size} app(s) procesadas · ${output.name}"
                                else -> "Esperando audio · ${output.name}"
                            },
                            color = C.Muted, fontSize = 12.sp
                        )
                    }
                }
                Switch(checked = state.enabled, onCheckedChange = { v -> Store.update { it.copy(enabled = v) } })
            }
        },
        bottomBar = {
            NavigationBar(containerColor = C.Surface.copy(alpha = 0.96f)) {
                Tab.values().forEach { t ->
                    NavigationBarItem(
                        selected = tab == t, onClick = { tab = t },
                        icon = {
                            Icon(
                                when (t) {
                                    Tab.EQ -> Icons.Filled.GraphicEq
                                    Tab.APPS -> Icons.Filled.Apps
                                    Tab.OUT -> Icons.Filled.Bluetooth
                                    Tab.SET -> Icons.Filled.Settings
                                }, null
                            )
                        },
                        label = { Text(t.label, fontSize = 11.sp) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = C.Cyan, selectedTextColor = C.Cyan,
                            indicatorColor = Color(0xFF123A4A), unselectedIconColor = C.Muted, unselectedTextColor = C.Muted
                        )
                    )
                }
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                Tab.EQ -> EqScreen()
                Tab.APPS -> AppsScreen()
                Tab.OUT -> OutputScreen()
                Tab.SET -> SettingsScreen()
            }
        }
    }
}
