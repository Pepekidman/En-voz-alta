package app.pdflibre.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import app.pdflibre.AppViewModel
import app.pdflibre.PageSpec
import app.pdflibre.Screen
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OrganizeScreen(vm: AppViewModel) {
    val s = vm.session ?: return
    val scope = rememberCoroutineScope()
    val specs = remember(s.work) { mutableStateListOf<PageSpec>().apply { addAll(List(s.pageCount) { PageSpec(it) }) } }
    val selected = remember(s.work) { mutableStateListOf<Int>() } // posiciones en [specs]
    var pendingExtract by remember { mutableStateOf<File?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    val original = specs.size == s.pageCount && specs.withIndex().all { (i, p) -> p.orig == i && p.rotation == 0 }
    val back = { vm.screen = Screen.Viewer }
    BackHandler(onBack = back)

    val createDoc = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        val f = pendingExtract
        pendingExtract = null
        if (f != null) {
            if (uri != null) vm.exportFile(f, uri) else f.delete()
        }
    }

    fun moveSelected(dir: Int) {
        if (selected.isEmpty()) return
        val sel = selected.sorted()
        if (dir < 0) {
            if (sel.first() == 0) return
            for (i in sel) { val t = specs[i]; specs[i] = specs[i - 1]; specs[i - 1] = t }
        } else {
            if (sel.last() == specs.lastIndex) return
            for (i in sel.reversed()) { val t = specs[i]; specs[i] = specs[i + 1]; specs[i + 1] = t }
        }
        selected.clear(); selected.addAll(sel.map { it + dir })
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (selected.isEmpty()) "Organizar páginas" else "${selected.size} seleccionadas") },
                navigationIcon = { IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") } },
                actions = {
                    TextButton(onClick = { vm.applyPages(specs.toList()) }, enabled = !original && specs.isNotEmpty()) { Text("Aplicar") }
                },
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 6.dp).navigationBarsPadding(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val has = selected.isNotEmpty()
                    OutlinedButton(onClick = {
                        if (selected.size == specs.size) selected.clear() else { selected.clear(); selected.addAll(specs.indices) }
                    }) { Text(if (selected.size == specs.size) "Ninguna" else "Todas") }
                    OutlinedButton(enabled = has, onClick = { selected.forEach { specs[it] = specs[it].copy(rotation = (specs[it].rotation + 270) % 360) } }) { Text("⟲ Girar") }
                    OutlinedButton(enabled = has, onClick = { selected.forEach { specs[it] = specs[it].copy(rotation = (specs[it].rotation + 90) % 360) } }) { Text("⟳ Girar") }
                    OutlinedButton(enabled = has, onClick = { moveSelected(-1) }) { Text("← Mover") }
                    OutlinedButton(enabled = has, onClick = { moveSelected(1) }) { Text("Mover →") }
                    OutlinedButton(enabled = has, onClick = {
                        // duplicar página(s): se insertan después de la última seleccionada
                        val sel = selected.sorted()
                        val at = sel.last() + 1
                        specs.addAll(at, sel.map { specs[it] })
                        selected.clear()
                    }) { Text("Duplicar") }
                    OutlinedButton(onClick = {
                        val at = if (selected.isEmpty()) specs.size else selected.max() + 1
                        specs.add(at, PageSpec(-1))
                        selected.clear()
                    }) { Text("+ En blanco") }
                    OutlinedButton(enabled = has && selected.size < specs.size, onClick = { confirmDelete = true }) { Text("Eliminar") }
                    OutlinedButton(enabled = has, onClick = {
                        val chosen = selected.sorted().map { specs[it] }
                        scope.launch {
                            val f = vm.extract(chosen)
                            if (f != null) {
                                pendingExtract = f
                                createDoc.launch("Extracto.pdf")
                            }
                        }
                    }) { Text("Extraer como PDF") }
                }
            }
        },
    ) { pad ->
        LazyVerticalGrid(
            columns = GridCells.Adaptive(104.dp),
            modifier = Modifier.padding(pad).fillMaxSize(),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            itemsIndexed(specs.toList(), key = { i, p -> "$i-${p.orig}-${p.rotation}" }) { pos, spec ->
                val isSel = pos in selected
                var bmp by remember(spec.orig) { mutableStateOf<Bitmap?>(null) }
                LaunchedEffect(spec.orig, s.renderer) {
                    if (spec.orig >= 0) bmp = runCatching { s.renderer.render(spec.orig, 256) }.getOrNull() ?: bmp
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .background(Color(0xFFE0E0E0))
                            .border(if (isSel) BorderStroke(3.dp, MaterialTheme.colorScheme.primary) else BorderStroke(1.dp, Color.Gray))
                            .clickable { if (isSel) selected.remove(pos) else selected.add(pos) },
                        contentAlignment = Alignment.Center,
                    ) {
                        val b = bmp
                        if (b != null) {
                            Image(
                                b.asImageBitmap(), null,
                                Modifier.fillMaxSize().padding(4.dp).rotate(spec.rotation.toFloat()),
                                contentScale = ContentScale.Fit,
                            )
                        } else if (spec.orig < 0) {
                            Box(Modifier.fillMaxSize(0.7f).background(Color.White))
                        }
                        if (isSel) Text("✓", Modifier.align(Alignment.TopEnd).padding(6.dp), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleLarge)
                    }
                    Text(if (spec.orig < 0) "${pos + 1} · nueva" else "${pos + 1}", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Eliminar ${selected.size} página(s)") },
            text = { Text("Se aplicará al pulsar «Aplicar». Podrás salir sin aplicar para descartarlo.") },
            confirmButton = {
                TextButton(onClick = {
                    selected.sortedDescending().forEach { specs.removeAt(it) }
                    selected.clear()
                    confirmDelete = false
                }) { Text("Eliminar") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancelar") } },
        )
    }
}
