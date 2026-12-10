package app.pdflibre.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pdflibre.AppViewModel
import app.pdflibre.office.*
import kotlinx.coroutines.launch
import java.io.File

private class ParaEdit(val part: XmlPart, val item: ParaItem)
private class CellEdit(val sheet: Int, val row: Int, val col: Int)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OfficeScreen(vm: AppViewModel) {
    val o = vm.office ?: return
    val doc = o.doc
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var showExit by remember { mutableStateOf(false) }
    var pendingPdf by remember { mutableStateOf<File?>(null) }

    val createDoc = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(doc.kind.mime)) { uri ->
        if (uri != null) vm.officeSaveAs(uri) else vm.cancelOfficeSaveAs()
    }
    LaunchedEffect(vm.officeSaveAsRequest) {
        val name = vm.officeSaveAsRequest ?: return@LaunchedEffect
        vm.officeSaveAsRequest = null
        createDoc.launch(if (name.lowercase().endsWith("." + doc.kind.ext)) name else name.substringBeforeLast('.', name) + "." + doc.kind.ext)
    }
    val createPdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        val f = pendingPdf
        pendingPdf = null
        if (f != null) { if (uri != null) vm.exportFile(f, uri) else f.delete() }
    }

    val tryClose = { if (o.dirty) showExit = true else vm.closeOffice() }
    BackHandler { if (vm.busy == null) tryClose() }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = tryClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Cerrar") } },
                title = {
                    Column {
                        Text(o.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                        Text(doc.kind.label + if (o.dirty) " · sin guardar" else "", style = MaterialTheme.typography.labelSmall)
                    }
                },
                actions = {
                    TextButton(onClick = { vm.saveOffice() }, enabled = o.dirty) { Text("Guardar") }
                    IconButton(onClick = { vm.shareOffice() }) { Icon(Icons.Default.Share, "Compartir") }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Más") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("Guardar como…") }, onClick = { menu = false; vm.requestOfficeSaveAs() })
                            if (doc.kind != OfficeKind.XLSX) {
                                DropdownMenuItem(text = { Text("Exportar texto a PDF") }, onClick = {
                                    menu = false
                                    scope.launch {
                                        val f = vm.officePdfFile()
                                        if (f != null) { pendingPdf = f; createPdf.launch(o.name.substringBeforeLast('.') + ".pdf") }
                                    }
                                })
                            }
                        }
                    }
                },
            )
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (doc) {
                is DocxDoc -> DocxView(doc)
                is PptxDoc -> PptxView(doc)
                is XlsxDoc -> XlsxView(doc)
            }
        }
    }

    if (showExit) {
        AlertDialog(
            onDismissRequest = { showExit = false },
            title = { Text("Cambios sin guardar") },
            text = { Text("¿Quieres guardar los cambios antes de cerrar?") },
            confirmButton = { TextButton(onClick = { showExit = false; vm.saveOffice(andClose = true) }) { Text("Guardar") } },
            dismissButton = {
                Row {
                    TextButton(onClick = { showExit = false }) { Text("Cancelar") }
                    TextButton(onClick = { showExit = false; vm.closeOffice() }) { Text("Descartar") }
                }
            },
        )
    }
}

// ============================================================ párrafos (Word / PowerPoint)

@Composable
private fun ParaDialog(edit: ParaEdit, onDismiss: () -> Unit) {
    val part = edit.part
    var text by remember(edit) { mutableStateOf(edit.item.text) }
    var bold by remember(edit) { mutableStateOf(edit.item.bold) }
    var italic by remember(edit) { mutableStateOf(edit.item.italic) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Editar texto") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    text, { text = it }, Modifier.fillMaxWidth().heightIn(min = 120.dp),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(bold, { bold = !bold }, label = { Text("Negrita", fontWeight = FontWeight.Bold) })
                    FilterChip(italic, { italic = !italic }, label = { Text("Cursiva", fontStyle = FontStyle.Italic) })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = {
                        part.edit(edit.item.id, text, bold, italic)
                        part.addAfter(edit.item.id, "")
                        onDismiss()
                    }) { Text("Añadir debajo") }
                    TextButton(onClick = { part.delete(edit.item.id); onDismiss() }) { Text("Eliminar") }
                }
            }
        },
        confirmButton = { TextButton(onClick = { part.edit(edit.item.id, text, bold, italic); onDismiss() }) { Text("Aceptar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

private fun runsToAnnotated(item: ParaItem, baseSize: Float, baseBold: Boolean): AnnotatedString = buildAnnotatedString {
    for (r in item.runs) {
        if (r.text.isEmpty()) continue
        val style = SpanStyle(
            fontWeight = if (r.bold || baseBold) FontWeight.Bold else null,
            fontStyle = if (r.italic) FontStyle.Italic else null,
            textDecoration = if (r.underline) TextDecoration.Underline else null,
            color = r.color?.let { Color(0xFF000000.toInt() or it) } ?: Color.Unspecified,
            fontSize = r.sizePt?.let { (it * 1.1f).sp } ?: baseSize.sp,
        )
        withStyle(style) { append(r.text) }
    }
}

@Composable
private fun ParaRow(item: ParaItem, onClick: () -> Unit, image: (String) -> Bitmap?) {
    val size = when (item.heading) { 1 -> 24f; 2 -> 20f; 3 -> 18f; 0 -> 15f; else -> 16f }
    val text = runsToAnnotated(item, size, item.heading > 0)
    val align = when (item.align) { "center", "ctr" -> TextAlign.Center; "right", "r" -> TextAlign.End; "both", "just" -> TextAlign.Justify; else -> TextAlign.Start }
    Column(
        Modifier.fillMaxWidth().clickable(onClick = onClick)
            .then(if (item.inCell) Modifier.padding(start = 12.dp).border(BorderStroke(0.dp, Color.Transparent)).background(Color(0x14000000)) else Modifier)
            .padding(horizontal = 6.dp, vertical = 5.dp),
    ) {
        if (item.text.isEmpty() && item.images.isEmpty()) {
            Text("¶", color = Color(0x55000000), fontSize = 14.sp)
        } else {
            Text(
                (if (item.bullet) AnnotatedString("•  ") + text else text),
                color = Color.Black, fontSize = size.sp, lineHeight = (size * 1.35f).sp, textAlign = align,
                modifier = Modifier.fillMaxWidth().padding(start = if (item.bullet) 12.dp else 0.dp),
            )
        }
        item.images.forEach { rid ->
            image(rid)?.let { b ->
                val img = remember(b) { b.asImageBitmap() }
                Image(img, null, Modifier.padding(top = 4.dp).heightIn(max = 260.dp))
            }
        }
    }
}

@Composable
private fun DocxView(doc: DocxDoc) {
    var edit by remember { mutableStateOf<ParaEdit?>(null) }
    val part = doc.part
    val cache = remember { HashMap<String, Bitmap?>() }
    Box(Modifier.fillMaxSize().background(Color(0xFFBDBDBD)).padding(8.dp)) {
        LazyColumn(Modifier.fillMaxSize().background(Color.White), contentPadding = PaddingValues(12.dp)) {
            items(part.items, key = { it.id }) { item ->
                ParaRow(item, { edit = ParaEdit(part, item) }) { rid ->
                    cache.getOrPut(rid) {
                        doc.image(rid)?.let { b ->
                            val o = BitmapFactory.Options().apply { inSampleSize = 2 }
                            BitmapFactory.decodeByteArray(b, 0, b.size, o)
                        }
                    }
                }
            }
            item {
                TextButton(onClick = {
                    part.items.lastOrNull()?.let { l -> part.addAfter(l.id, "")?.let { id -> part.items.firstOrNull { it.id == id }?.let { edit = ParaEdit(part, it) } } }
                }) { Text("+ Añadir párrafo al final") }
            }
        }
    }
    edit?.let { ParaDialog(it) { edit = null } }
}

@Composable
private fun PptxView(doc: PptxDoc) {
    var edit by remember { mutableStateOf<ParaEdit?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        items(doc.slides.size) { i ->
            val part = doc.slides[i]
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                Column(Modifier.padding(12.dp)) {
                    Text("Diapositiva ${i + 1}", color = Color(0xFFC62828), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
                    part.items.forEachIndexed { idx, item ->
                        ParaRow(item.copy(heading = if (idx == 0) 2 else 0), { edit = ParaEdit(part, item) }) { null }
                    }
                }
            }
        }
    }
    edit?.let { ParaDialog(it) { edit = null } }
}

// ============================================================ Excel

@Composable
private fun XlsxView(doc: XlsxDoc) {
    if (doc.sheets.isEmpty()) {
        Text("Este libro no tiene hojas de cálculo editables.", Modifier.padding(16.dp))
        return
    }
    var tab by remember { mutableIntStateOf(0) }
    val sheetIdx = tab.coerceIn(0, doc.sheets.size - 1)
    val sheet = doc.sheets[sheetIdx]
    var edit by remember { mutableStateOf<CellEdit?>(null) }
    var extraRows by remember(sheetIdx) { mutableIntStateOf(0) }
    var extraCols by remember(sheetIdx) { mutableIntStateOf(0) }
    val hScroll = rememberScrollState()
    val rev = sheet.rev // suscribe la vista a los cambios
    val rows = maxOf(sheet.maxRow + 10, 40) + extraRows
    val cols = minOf(maxOf(sheet.maxCol + 3, 8) + extraCols, 120)
    val cellW = 112.dp
    val line = Color(0xFFB0B0B0)

    Column(Modifier.fillMaxSize().background(Color.White)) {
        if (doc.sheets.size > 1) {
            ScrollableTabRow(selectedTabIndex = sheetIdx, edgePadding = 8.dp) {
                doc.sheets.forEachIndexed { i, s -> Tab(selected = i == sheetIdx, onClick = { tab = i }, text = { Text(s.name, maxLines = 1) }) }
            }
        }
        Row(Modifier.padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { extraRows += 20 }) { Text("+ Filas") }
            TextButton(onClick = { extraCols += 5 }) { Text("+ Columnas") }
            Text("Toca una celda para editarla (=SUMA… para fórmulas)", Modifier.align(Alignment.CenterVertically), style = MaterialTheme.typography.labelSmall, color = Color.Gray)
        }
        // encabezado de columnas
        Row(Modifier.fillMaxWidth().background(Color(0xFFEEEEEE))) {
            Box(Modifier.width(44.dp).height(28.dp).border(0.5.dp, line))
            Row(Modifier.horizontalScroll(hScroll)) {
                for (c in 1..cols) Box(Modifier.width(cellW).height(28.dp).border(0.5.dp, line), contentAlignment = Alignment.Center) {
                    Text(XlsxDoc.colName(c), color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(rows, key = { "$sheetIdx:$it" }) { r ->
                val row = r + 1
                @Suppress("UNUSED_VARIABLE") val observe = rev // fuerza el refresco de las filas al editar
                Row {
                    Box(Modifier.width(44.dp).height(40.dp).background(Color(0xFFEEEEEE)).border(0.5.dp, line), contentAlignment = Alignment.Center) {
                        Text("$row", color = Color.Black, fontSize = 12.sp)
                    }
                    Row(Modifier.horizontalScroll(hScroll)) {
                        for (c in 1..cols) {
                            val cell = sheet.get(row, c)
                            val isFormula = cell?.raw?.startsWith("=") == true
                            Box(
                                Modifier.width(cellW).height(40.dp).border(0.5.dp, line)
                                    .clickable { edit = CellEdit(sheetIdx, row, c) }.padding(horizontal = 6.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                Text(
                                    cell?.display ?: "", color = if (isFormula && cell?.display?.startsWith("=") == true) Color(0xFF6A1B9A) else Color.Black,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    edit?.let { e ->
        val cell = doc.sheets[e.sheet].get(e.row, e.col)
        var v by remember(e) { mutableStateOf(cell?.raw ?: "") }
        AlertDialog(
            onDismissRequest = { edit = null },
            title = { Text("Celda ${XlsxDoc.colName(e.col)}${e.row}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (cell?.locked == true) {
                        Text("Esta celda pertenece a una fórmula compartida o de matriz y no se puede editar aquí: $v")
                    } else {
                        OutlinedTextField(v, { v = it }, Modifier.fillMaxWidth(), minLines = 1, maxLines = 5)
                        Text("Empieza con = para una fórmula (SUMA, SI, PROMEDIO… y «;» o «,»). Se recalcula al abrir en Excel.", style = MaterialTheme.typography.labelSmall)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { if (cell?.locked != true) doc.setCell(e.sheet, e.row, e.col, v); edit = null }) { Text("Aceptar") } },
            dismissButton = {
                Row {
                    TextButton(onClick = { edit = null }) { Text("Cancelar") }
                    TextButton(onClick = { doc.setCell(e.sheet, e.row, e.col, ""); edit = null }) { Text("Borrar") }
                }
            },
        )
    }
}
