package app.buscador

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.platform.LocalLifecycleOwner

class MainActivity : ComponentActivity() {
    private val vm: AppVm by viewModels()
    private val legacyPerm = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val dark = isSystemInDarkTheme()
            val ctx = LocalContext.current
            val scheme = when {
                Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
                dark -> darkColorScheme(primary = Color(0xFFB4B9FF), secondary = Color(0xFF9FD2FF))
                else -> lightColorScheme(primary = Color(0xFF4F46E5), secondary = Color(0xFF0288D1), surfaceVariant = Color(0xFFE8E8F5))
            }
            MaterialTheme(colorScheme = scheme) {
                var granted by remember { mutableStateOf(hasAccess(ctx)) }
                val owner = LocalLifecycleOwner.current
                DisposableEffect(owner) {
                    val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) granted = hasAccess(ctx) }
                    owner.lifecycle.addObserver(o)
                    onDispose { owner.lifecycle.removeObserver(o) }
                }
                if (granted) {
                    LaunchedEffect(Unit) { vm.start() }
                    AppScreen(vm)
                } else {
                    PermissionScreen {
                        if (Build.VERSION.SDK_INT >= 30) openAccessSettings(this)
                        else legacyPerm.launch(arrayOf(
                            android.Manifest.permission.READ_EXTERNAL_STORAGE,
                            android.Manifest.permission.WRITE_EXTERNAL_STORAGE))
                    }
                }
            }
        }
    }
}
