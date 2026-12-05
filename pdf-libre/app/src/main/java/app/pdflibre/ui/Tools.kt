package app.pdflibre.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import app.pdflibre.AppViewModel
import app.pdflibre.PdfEngine
import app.pdflibre.Screen
import app.pdflibre.copyUriToFile
import app.pdflibre.displayName
import app.pdflibre.newWorkFile
import kotlinx.coroutines.launch
import java.io.File

private var itemCounter = 0L
private data class Item(val uri: Uri, val name: String, val file: File? = null, val id: Long = itemCounter++)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SimpleScaffold(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    BackHandler(onBack = onBack)
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(title) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") } },
        )
    }) { pad -> Column(Modifier.padding(pad).fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content) }
}

@Composable
private fun ItemList(
    items: List<Item>,
    modifier: Modifier,
    onMove: (Int, Int) -> Unit,
    onRemove: (Int) -> Unit,
) {
    LazyColumn(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        itemsIndexed(items, key = { _, it -> it.id }) { i, it ->
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${i + 1}.", Modifier.width(32.dp), fontWeight = FontWeight.Bold)
                    Text(it.name, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    TextButton(onClick = { onMove(i, i - 1) }, enabled = i > 0, contentPadding = PaddingValues(6.dp)) { Text("↑") }
                    TextButton(onClick = { onMove(i, i + 1) }, enabled = i < items.size - 1, contentPadding = PaddingValues(6.dp)) { Text("↓") }
                    TextButton(onClick = { onRemove(i) }, contentPadding = PaddingValues(6.dp)) { Text("✕") }
                }
            }
        }
    }
}

private fun <T> MutableList<T>.swap(from: Int, to: Int) {
    if (from !in indices || to !in indices) return
    val x = removeAt(from)
    add(to, x)
}

// ------------------------------------------------------------------ Unir PDFs

@Composable
fun MergeScreen(vm: AppViewModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val items = remember { mutableStateListOf<Item>() }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            vm.busy = "Leyendo…"
            try {
                for (u in uris) {
                    val f = ctx.newWorkFile()
                    ctx.copyUriToFile(u, f)
                    items += Item(u, ctx.displayName(u), f)
                }
            } catch (e: Exception) {
                vm.toast("No se pudo leer uno de los archivos")
            } finally { vm.busy = null }
        }
    }
    val back = { items.forEach { it.file?.delete() }; vm.screen = Screen.Home }
    SimpleScaffold("Unir PDFs", back) {
        Text("Agrega los PDFs en el orden en que deben quedar.", style = MaterialTheme.typography.bodyMedium)
        Button(onClick = { pick.launch(arrayOf("application/pdf")) }) { Text("Agregar PDFs") }
        ItemList(items, Modifier.weight(1f), { a, b -> items.swap(a, b) }, { items.removeAt(it).file?.delete() })
        Button(
            enabled = items.size >= 2,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                scope.launch {
                    vm.busy = "Uniendo…"
                    try {
                        val out = ctx.newWorkFile()
                        PdfEngine.merge(items.mapNotNull { it.file }, out)
                        items.forEach { it.file?.delete() }
                        val n = items.size
                        items.clear()
                        vm.busy = null
                        vm.openGenerated(out, "PDF unido.pdf")
                        vm.toast("$n PDFs unidos")
                    } catch (e: Throwable) {
                        vm.toast("No se pudo unir: ${e.message ?: "archivo protegido o dañado"}")
                    } finally { vm.busy = null }
                }
            },
        ) { Text("Unir ${items.size} PDFs") }
    }
}

// ------------------------------------------------------------------ Imágenes / cámara → PDF

@Composable
fun ImagesScreen(vm: AppViewModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val items = remember { mutableStateListOf<Item>() }
    var fit by remember { mutableStateOf(true) }
    var camFile by remember { mutableStateOf<File?>(null) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        uris.forEach { items += Item(it, ctx.displayName(it)) }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = camFile
        if (ok && f != null) {
            items += Item(FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f), "Foto ${items.size + 1}", f)
        } else f?.delete()
        camFile = null
    }
    val back = { items.forEach { it.file?.delete() }; vm.screen = Screen.Home }
    SimpleScaffold("Crear desde imágenes", back) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { pick.launch("image/*") }) { Text("Galería") }
            OutlinedButton(onClick = {
                val f = ctx.newWorkFile(".jpg")
                camFile = f
                val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
                runCatching { camera.launch(uri) }.onFailure { vm.toast("No hay app de cámara disponible") }
            }) { Text("Cámara") }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = fit, onCheckedChange = { fit = it })
            Spacer(Modifier.width(8.dp))
            Text(if (fit) "Página del tamaño de la imagen" else "Página A4 con la imagen centrada")
        }
        ItemList(items, Modifier.weight(1f), { a, b -> items.swap(a, b) }, { items.removeAt(it).file?.delete() })
        Button(
            enabled = items.isNotEmpty(),
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                scope.launch {
                    vm.busy = "Creando PDF…"
                    try {
                        val out = ctx.newWorkFile()
                        PdfEngine.imagesToPdf(ctx, items.map { it.uri }, out, fit)
                        items.forEach { it.file?.delete() }
                        items.clear()
                        vm.busy = null
                        vm.openGenerated(out, "Imágenes.pdf")
                    } catch (e: Throwable) {
                        vm.toast("No se pudo crear: ${e.message ?: "error"}")
                    } finally { vm.busy = null }
                }
            },
        ) { Text("Crear PDF (${items.size} páginas)") }
    }
}

// ------------------------------------------------------------------ Documento de texto

@Composable
fun TextDocScreen(vm: AppViewModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var title by rememberSaveable { mutableStateOf("") }
    var body by rememberSaveable { mutableStateOf("") }
    var size by rememberSaveable { mutableStateOf(12f) }
    SimpleScaffold("Documento de texto", { vm.screen = Screen.Home }) {
        OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), label = { Text("Título (opcional)") }, singleLine = true)
        OutlinedTextField(
            body, { body = it },
            Modifier.fillMaxWidth().weight(1f),
            label = { Text("Texto") },
            keyboardOptions = KeyboardOptions(capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Sentences),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Letra ${size.toInt()} pt")
            Slider(size, { size = it }, valueRange = 9f..24f, modifier = Modifier.weight(1f).padding(start = 12.dp))
        }
        Button(
            enabled = body.isNotBlank() || title.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                scope.launch {
                    vm.busy = "Creando PDF…"
                    try {
                        val out = ctx.newWorkFile()
                        PdfEngine.textToPdf(title, body, size.toInt().toFloat(), out)
                        vm.busy = null
                        vm.openGenerated(out, (title.ifBlank { "Documento" }.take(40).replace(Regex("[\\\\/:*?\"<>|]"), "_")) + ".pdf")
                    } catch (e: Throwable) {
                        vm.toast("No se pudo crear: ${e.message ?: "error"}")
                    } finally { vm.busy = null }
                }
            },
        ) { Text("Crear PDF") }
    }
}
