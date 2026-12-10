package app.pdflibre

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import app.pdflibre.ui.*

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handleIntent(intent)
        setContent {
            PdfTheme {
                Surface(Modifier.fillMaxSize()) { Root(vm) }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(i: Intent?) {
        i ?: return
        val uri: Uri? = when (i.action) {
            Intent.ACTION_VIEW, Intent.ACTION_EDIT -> i.data
            Intent.ACTION_SEND ->
                if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else @Suppress("DEPRECATION") i.getParcelableExtra(Intent.EXTRA_STREAM)
            else -> null
        }
        if (uri != null) {
            // evita reabrir el mismo intent tras recrear la actividad
            i.action = Intent.ACTION_MAIN
            vm.openUri(uri)
        }
    }
}

@Composable
private fun Root(vm: AppViewModel) {
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(vm.message) {
        vm.message?.let {
            snack.showSnackbar(it)
            vm.message = null
        }
    }

    Box(Modifier.fillMaxSize()) {
        when (vm.screen) {
            Screen.Home -> HomeScreen(vm)
            Screen.Viewer -> ViewerScreen(vm)
            Screen.Organize -> OrganizeScreen(vm)
            Screen.Merge -> MergeScreen(vm)
            Screen.Images -> ImagesScreen(vm)
            Screen.TextDoc -> TextDocScreen(vm)
            Screen.Office -> OfficeScreen(vm)
        }

        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 72.dp))

        vm.busy?.let { text ->
            Box(Modifier.fillMaxSize().background0(), contentAlignment = Alignment.Center) {
                Card {
                    Row(Modifier.padding(24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        CircularProgressIndicator(Modifier.size(28.dp))
                        Text(text)
                    }
                }
            }
        }
    }

    vm.pendingOpen?.let {
        AlertDialog(
            onDismissRequest = { vm.pendingOpen = null },
            title = { Text("Cambios sin guardar") },
            text = { Text("El documento actual tiene cambios sin guardar. Si abres otro, se perderán.") },
            confirmButton = { TextButton(onClick = { vm.confirmPendingOpen() }) { Text("Descartar y abrir") } },
            dismissButton = { TextButton(onClick = { vm.pendingOpen = null }) { Text("Cancelar") } },
        )
    }

    vm.passwordRequest?.let { req ->
        var pw by remember(req) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { vm.cancelPassword() },
            title = { Text("PDF protegido") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (req.wrong) "Contraseña incorrecta. Inténtalo de nuevo." else "Escribe la contraseña para abrir «${req.name}».")
                    OutlinedTextField(
                        pw, { pw = it }, singleLine = true,
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    )
                }
            },
            confirmButton = { TextButton(onClick = { vm.submitPassword(pw) }, enabled = pw.isNotEmpty()) { Text("Abrir") } },
            dismissButton = { TextButton(onClick = { vm.cancelPassword() }) { Text("Cancelar") } },
        )
    }
}

private fun Modifier.background0(): Modifier =
    this.then(Modifier.background(Color(0x66000000)))
        .then(Modifier.pointerInputBlock())

// Bloquea toques mientras hay una operación en curso
private fun Modifier.pointerInputBlock(): Modifier =
    this.then(Modifier.pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } })
