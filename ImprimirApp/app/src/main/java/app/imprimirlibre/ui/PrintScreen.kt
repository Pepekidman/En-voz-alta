@file:OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)

package app.imprimirlibre.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.imprimirlibre.PrintViewModel
import app.imprimirlibre.ipp.Printer
import app.imprimirlibre.model.AlignMode
import app.imprimirlibre.model.DuplexMode
import app.imprimirlibre.model.OrientationMode
import app.imprimirlibre.model.Paper
import app.imprimirlibre.model.Quality
import app.imprimirlibre.model.ScaleMode
import kotlin.math.roundToInt

private val Blue = Color(0xFF1B5E8C)

@Composable
fun PrintScreen(vm: PrintViewModel, onPick: () -> Unit) {
    MaterialTheme(colorScheme = lightColorScheme(primary = Blue, secondary = Blue)) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("Imprimir Libre  v1.4", color = Color.White) },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Blue)
                )
            },
            bottomBar = { BottomBar(vm) }
        ) { pad ->
            Column(
                Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                DocumentCard(vm, onPick)
                PrinterCard(vm)
                PreviewCard(vm)
                SettingsCard(vm)
            }
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White), elevation = CardDefaults.cardElevation(2.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Blue)
            content()
        }
    }
}

@Composable
private fun DocumentCard(vm: PrintViewModel, onPick: () -> Unit) {
    SectionCard("1 · Documento") {
        Text(vm.docName ?: "Ningún archivo elegido", fontWeight = FontWeight.Medium)
        if (vm.docInfo.isNotEmpty()) Text(vm.docInfo, style = MaterialTheme.typography.bodySmall)
        Button(onClick = onPick) { Text(if (vm.source == null) "Elegir PDF, foto, Word o texto" else "Cambiar archivo") }
        Text(
            "Admite PDF, imágenes (varias a la vez), Word (.docx) y texto. También puedes usar «Compartir» desde otra app.",
            style = MaterialTheme.typography.bodySmall
        )
    }
}

@Composable
private fun PrinterCard(vm: PrintViewModel) {
    var dialog by remember { mutableStateOf(false) }
    SectionCard("2 · Impresora") {
        if (vm.printers.isEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (vm.searching) CircularProgressIndicator(Modifier.height(20.dp).width(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(if (vm.searching) "Buscando impresoras en tu red Wi‑Fi…" else "No se encontró ninguna impresora")
            }
        }
        vm.printers.forEach { p -> PrinterRow(p, vm.selected?.id == p.id) { vm.select(p) } }
        vm.capsMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        vm.caps?.let { c ->
            Text(
                listOfNotNull(
                    c.makeAndModel,
                    if (c.supportsDuplex) "doble cara" else null,
                    if (c.colorSupported == false) "solo blanco y negro" else null
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall
            )
            Text("Formatos que acepta: " + c.formats.joinToString().ifEmpty { "(no informa)" }, style = MaterialTheme.typography.bodySmall)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { vm.search() }) { Text(if (vm.searching) "Buscando…" else "Buscar de nuevo") }
            OutlinedButton(onClick = { dialog = true }) { Text("Añadir por IP") }
        }
    }
    if (dialog) {
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { dialog = false },
            title = { Text("Añadir impresora") },
            text = {
                Column {
                    Text("Escribe la IP (p. ej. 192.168.1.50) o la dirección completa ipp://…", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(text, { text = it }, singleLine = true, label = { Text("Dirección") })
                }
            },
            confirmButton = { TextButton(onClick = { vm.addManual(text); dialog = false }) { Text("Añadir") } },
            dismissButton = { TextButton(onClick = { dialog = false }) { Text("Cancelar") } }
        )
    }
}

@Composable
private fun PrinterRow(p: Printer, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick)
        Column {
            Text(p.name, fontWeight = FontWeight.Medium)
            Text(listOfNotNull(p.model, p.host).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun PreviewCard(vm: PrintViewModel) {
    SectionCard("3 · Vista previa") {
        val bmp = vm.preview
        if (vm.source == null || bmp == null) {
            Text("Elige un documento para ver cómo saldrá la hoja.", style = MaterialTheme.typography.bodySmall)
        } else {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "Vista previa de la hoja",
                contentScale = ContentScale.FillWidth,
                colorFilter = if (vm.settings.color) null else ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }),
                modifier = Modifier.fillMaxWidth().border(1.dp, Color.Gray)
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                OutlinedButton(onClick = { vm.showSheet(vm.previewSheet - 1) }, enabled = vm.previewSheet > 0) { Text("◀") }
                Text("Hoja ${vm.previewSheet + 1} de ${vm.sheetCount}")
                OutlinedButton(onClick = { vm.showSheet(vm.previewSheet + 1) }, enabled = vm.previewSheet < vm.sheetCount - 1) { Text("▶") }
            }
        }
    }
}

@Composable
private fun <T> Chips(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { o ->
            FilterChip(selected = o == selected, onClick = { onSelect(o) }, label = { Text(label(o)) })
        }
    }
}

@Composable
private fun Label(t: String) = Text(t, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)

@Composable
private fun SettingsCard(vm: PrintViewModel) {
    val s = vm.settings
    val caps = vm.caps
    SectionCard("4 · Ajustes de impresión") {
        Label("Páginas")
        OutlinedTextField(
            value = s.rangeText,
            onValueChange = { v -> vm.update { it.copy(rangeText = v) } },
            placeholder = { Text("Todas  ·  ej.: 1-3, 5, 8-") },
            singleLine = true,
            isError = vm.rangeError != null,
            supportingText = { vm.rangeError?.let { Text(it) } },
            modifier = Modifier.fillMaxWidth()
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(s.reverse, { v -> vm.update { it.copy(reverse = v) } })
            Spacer(Modifier.width(8.dp)); Text("Orden inverso")
        }

        Label("Copias")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = { vm.update { it.copy(copies = (it.copies - 1).coerceAtLeast(1)) } }) { Text("−") }
            Text("${s.copies}", style = MaterialTheme.typography.titleMedium)
            OutlinedButton(onClick = { vm.update { it.copy(copies = (it.copies + 1).coerceAtMost(99)) } }) { Text("+") }
        }

        Label("Papel")
        Chips(Paper.values().toList(), s.paper, { it.label }) { p -> vm.update { it.copy(paper = p) } }
        if (caps != null && caps.media.isNotEmpty() && !caps.media.contains(s.paper.pwg)) {
            Text("La impresora no declara este tamaño; podría usar otro papel.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }

        Label("Orientación")
        Chips(OrientationMode.values().toList(), s.orientation, { it.label }) { v -> vm.update { it.copy(orientation = v) } }

        Label("Color")
        Chips(listOf(true, false), s.color, { if (it) "Color" else "Blanco y negro" }) { v -> vm.update { it.copy(color = v) } }

        if (caps == null || caps.supportsDuplex) {
            Label("Doble cara")
            Chips(DuplexMode.values().toList(), s.duplex, { it.label }) { v -> vm.update { it.copy(duplex = v) } }
        }

        Label("Calidad")
        Chips(Quality.values().toList(), s.quality, { it.label }) { v -> vm.update { it.copy(quality = v) } }

        Label("Tamaño del contenido")
        Chips(ScaleMode.values().toList(), s.scaleMode, { it.label }) { v -> vm.update { it.copy(scaleMode = v) } }
        if (s.scaleMode == ScaleMode.CUSTOM) {
            Text("Zoom: ${s.zoomPercent} %")
            Slider(
                value = s.zoomPercent.toFloat(), onValueChange = { v -> vm.update { it.copy(zoomPercent = v.roundToInt()) } },
                valueRange = 10f..400f
            )
        }

        Label("Posición en la hoja")
        Chips(AlignMode.values().toList(), s.align, { it.label }) { v -> vm.update { it.copy(align = v) } }

        Label("Márgenes: ${s.marginMm.roundToInt()} mm")
        Slider(value = s.marginMm, onValueChange = { v -> vm.update { it.copy(marginMm = v.roundToInt().toFloat()) } }, valueRange = 0f..30f)

        Label("Páginas por hoja")
        Chips(listOf(1, 2, 4, 6, 9, 16), s.perSheet, { "$it" }) { v -> vm.update { it.copy(perSheet = v) } }
        if (s.perSheet > 1) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(s.border, { v -> vm.update { it.copy(border = v) } })
                Spacer(Modifier.width(8.dp)); Text("Borde alrededor de cada página")
            }
        }
        Spacer(Modifier.height(72.dp))
    }
}

@Composable
private fun BottomBar(vm: PrintViewModel) {
    Surface(shadowElevation = 8.dp, color = Color.White) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            vm.progress?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth()) }
            vm.status?.let {
                Text(it, color = if (vm.statusIsError) MaterialTheme.colorScheme.error else Color(0xFF2E7D32), style = MaterialTheme.typography.bodyMedium)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = { vm.print() },
                    enabled = vm.source != null && vm.selected != null && !vm.printing && vm.rangeError == null,
                    modifier = Modifier.weight(1f)
                ) { Text(if (vm.printing) "Imprimiendo…" else "Imprimir") }
                OutlinedButton(onClick = { vm.systemPrint() }, enabled = vm.source != null && !vm.printing, modifier = Modifier.weight(1f)) {
                    Text("Sistema…")
                }
            }
        }
    }
}
