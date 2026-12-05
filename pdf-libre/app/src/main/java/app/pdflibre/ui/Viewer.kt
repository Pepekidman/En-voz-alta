@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, kotlinx.coroutines.FlowPreview::class)
package app.pdflibre.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.border
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.pdflibre.*
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.math.roundToInt

private class Detail(val bmp: Bitmap, val left: Int, val top: Int, val pw: Float)

private class TextReq(val page: Int, val pos: Offset, val editing: TextAnnot?)

private val PALETTE = listOf(
    0xFF000000.toInt(), 0xFF1565C0.toInt(), 0xFFD32F2F.toInt(),
    0xFF2E7D32.toInt(), 0xFFF9A825.toInt(), 0xFFFFEB3B.toInt(),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewerScreen(vm: AppViewModel) {
    val s = vm.session ?: return
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val listState = rememberLazyListState()

    var zoom by remember { mutableFloatStateOf(1f) }
    var viewport by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    var panX by remember { mutableFloatStateOf(0f) }
    var menu by remember { mutableStateOf(false) }
    var showExit by remember { mutableStateOf(false) }
    var textReq by remember { mutableStateOf<TextReq?>(null) }
    var showSigPad by remember { mutableStateOf(false) }
    var showGoTo by remember { mutableStateOf(false) }
    var showSearch by remember { mutableStateOf(false) }

    val createDoc = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) vm.saveAs(uri) else vm.cancelSaveAs()
    }
    LaunchedEffect(vm.saveAsRequest) {
        val name = vm.saveAsRequest ?: return@LaunchedEffect
        vm.saveAsRequest = null
        createDoc.launch(name)
    }
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val bmp = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { PdfEngine.decodeBitmap(ctx, uri, 1600) }.getOrNull()
            }
            if (bmp == null) vm.toast("No se pudo leer la imagen")
            else vm.addImage(listState.firstVisibleItemIndex, Offset(0.25f, 0.25f), 0.5f, bmp, opaque = true)
        }
    }

    val tryClose = { if (vm.hasPendingChanges) showExit = true else vm.closeDocument() }
    BackHandler { if (vm.busy == null) tryClose() }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = tryClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Cerrar") } },
                title = {
                    Column {
                        Text(s.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Página ${listState.firstVisibleItemIndex + 1} de ${s.pageCount}" + if (vm.hasPendingChanges) " · sin guardar" else "",
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                },
                actions = {
                    TextButton(onClick = { vm.save() }, enabled = vm.hasPendingChanges || s.sourceUri == null) { Text("Guardar") }
                    IconButton(onClick = { vm.share() }) { Icon(Icons.Default.Share, "Compartir") }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Más") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            @Composable fun item(t: String, f: () -> Unit) = DropdownMenuItem(text = { Text(t) }, onClick = { menu = false; f() })
                            item("Guardar como…") { vm.requestSaveAs() }
                            item("Compartir con otras apps") { vm.share() }
                            item("Imprimir / Guardar como PDF") {
                                vm.prepareExport { file, name -> printPdf(ctx, file, name) }
                            }
                            item("Buscar texto") { showSearch = true }
                            item("Ir a página…") { showGoTo = true }
                            item("Organizar páginas") { vm.requestOrganize() }
                            item("Insertar imagen") { pickImage.launch("image/*") }
                            item("Cambiar mi firma") { showSigPad = true }
                            item(if (zoom > 1.05f) "Ajustar al ancho" else "Acercar") {
                                if (zoom > 1.05f) { zoom = 1f; panX = 0f } else zoom = 2f
                            }
                        }
                    }
                }
            )
        },
        bottomBar = { EditBar(vm, onSigNeeded = { showSigPad = true }, onEditText = { a -> textReq = TextReq(a.page, a.pos, a) }) },
    ) { pad ->
        BoxWithConstraints(
            Modifier
                .padding(pad)
                .fillMaxSize()
                .background(Color(0xFF3A3A3A))
                .clipToBounds()
                .onGloballyPositioned { c ->
                    val p = c.positionInWindow()
                    viewport = androidx.compose.ui.geometry.Rect(p.x, p.y, p.x + c.size.width, p.y + c.size.height)
                }
        ) {
            val wPx = constraints.maxWidth.toFloat()
            val spacingPx = with(density) { 8.dp.toPx() }
            val pageWpx = wPx * zoom
            val widthHolder = remember { floatArrayOf(0f) }
            widthHolder[0] = pageWpx

            fun transform(zc: Float, pan: Offset, cen: Offset) {
                val old = zoom
                val nz = (old * zc).coerceIn(1f, 12f)
                val ratio = nz / old
                panX = (cen.x - (cen.x - panX) * ratio + pan.x).coerceIn(-(wPx * (nz - 1f)), 0f)
                // Mantiene bajo los dedos el mismo punto del documento. Las páginas escalan con el zoom pero
                // los espacios entre ellas no, así que se localiza la página bajo el centroide y se
                // recalcula su posición exacta con el ancho nuevo.
                val curW = widthHolder[0]
                val newW = wPx * nz
                var abs = listState.firstVisibleItemScrollOffset.toFloat()
                for (i in 0 until listState.firstVisibleItemIndex.coerceAtMost(s.sizes.size)) {
                    val (w, h) = s.sizes[i]
                    abs += curW * h / w + spacingPx
                }
                val point = abs + cen.y
                var acc = spacingPx // el contenido empieza tras el relleno superior
                var k = 0
                var frac = 0f
                for (i in s.sizes.indices) {
                    val h = curW * s.sizes[i].second / s.sizes[i].first
                    k = i
                    if (point <= acc + h) { frac = ((point - acc) / h).coerceIn(0f, 1f); break }
                    frac = 1f
                    acc += h + spacingPx
                }
                var accNew = spacingPx
                for (i in 0 until k) accNew += newW * s.sizes[i].second / s.sizes[i].first + spacingPx
                val absNew = accNew + frac * newW * s.sizes[k].second / s.sizes[k].first - cen.y
                zoom = nz
                // LazyColumn conserva (página, desfase interno): al crecer las páginas anteriores, el contenido
                // ya se reubica solo. Hay que descontar ese corrimiento automático para no pasarse de largo.
                var autoShift = 0f
                for (i in 0 until listState.firstVisibleItemIndex.coerceAtMost(s.sizes.size)) {
                    autoShift += (newW - curW) * s.sizes[i].second / s.sizes[i].first
                }
                val dy = absNew - abs - autoShift - pan.y
                if (dy != 0f) scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { listState.scrollBy(dy) }
            }

            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(wPx, vm.tool == Tool.VIEW) {
                        if (vm.tool == Tool.VIEW) detectTapGestures(onDoubleTap = { p ->
                            if (zoom > 1.05f) { zoom = 1f; panX = 0f } else transform(2.5f, Offset.Zero, p)
                        })
                    }
                    .pointerInput(wPx, s.work) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            do {
                                val ev = awaitPointerEvent(PointerEventPass.Initial)
                                val pressed = ev.changes.count { it.pressed }
                                if (pressed >= 2) {
                                    transform(ev.calculateZoom(), ev.calculatePan(), ev.calculateCentroid())
                                    ev.changes.forEach { if (it.positionChanged()) it.consume() }
                                } else if (pressed == 1 && vm.tool == Tool.VIEW && zoom > 1f) {
                                    val c = ev.changes.first { it.pressed }
                                    panX = (panX + c.positionChange().x).coerceIn(-(wPx * (zoom - 1f)), 0f)
                                }
                            } while (ev.changes.any { it.pressed })
                        }
                    }
                    .layout { measurable, c ->
                        val p = measurable.measure(Constraints.fixed(pageWpx.roundToInt().coerceAtLeast(1), c.maxHeight))
                        layout(c.maxWidth, c.maxHeight) { p.place(panX.roundToInt(), 0) }
                    }
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(vertical = 8.dp),
                ) {
                    items(s.pageCount, key = { "${s.work.name}:$it" }) { i ->
                        PageView(
                            vm = vm, index = i, size = s.sizes[i], renderer = s.renderer, pw = pageWpx, viewport = { viewport },
                            onNewText = { pos -> textReq = TextReq(i, pos, null) },
                            onEditText = { a -> textReq = TextReq(a.page, a.pos, a) },
                            onSign = { pos, aspect ->
                                if (vm.signature == null) showSigPad = true else vm.placeSignature(i, pos, aspect)
                            },
                        )
                    }
                }
            }
        }
    }

    // -------------------------------------------------------------- diálogos

    textReq?.let { req ->
        var txt by remember(req) { mutableStateOf(req.editing?.text ?: "") }
        AlertDialog(
            onDismissRequest = { textReq = null },
            title = { Text(if (req.editing != null) "Editar texto" else "Añadir texto") },
            text = {
                OutlinedTextField(
                    txt, { txt = it }, Modifier.fillMaxWidth(),
                    placeholder = { Text("Escribe aquí") },
                    keyboardOptions = KeyboardOptions(capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Sentences),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (req.editing != null) vm.updateText(req.editing.id, txt) else vm.addText(req.page, req.pos, txt)
                    textReq = null
                }) { Text("Aceptar") }
            },
            dismissButton = { TextButton(onClick = { textReq = null }) { Text("Cancelar") } },
        )
    }

    if (showSigPad) {
        SignatureDialog(
            onSave = { vm.saveSignature(it); showSigPad = false },
            onDismiss = { showSigPad = false },
        )
    }

    if (showGoTo) {
        var n by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showGoTo = false },
            title = { Text("Ir a la página (1–${s.pageCount})") },
            text = {
                OutlinedTextField(n, { n = it.filter(Char::isDigit).take(5) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            },
            confirmButton = {
                TextButton(onClick = {
                    n.toIntOrNull()?.let { p -> scope.launch { listState.scrollToItem((p - 1).coerceIn(0, s.pageCount - 1)) } }
                    showGoTo = false
                }) { Text("Ir") }
            },
            dismissButton = { TextButton(onClick = { showGoTo = false }) { Text("Cancelar") } },
        )
    }

    if (showSearch) {
        var q by remember { mutableStateOf("") }
        var results by remember { mutableStateOf<List<Pair<Int, String>>?>(null) }
        var searching by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { showSearch = false },
            title = { Text("Buscar texto") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(q, { q = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Button(enabled = q.isNotBlank() && !searching, onClick = {
                        searching = true
                        scope.launch {
                            results = runCatching { vm.search(q) }.getOrElse { vm.toast("No se pudo buscar"); emptyList() }
                            searching = false
                        }
                    }) { Text(if (searching) "Buscando…" else "Buscar") }
                    results?.let { r ->
                        if (r.isEmpty()) Text("Sin resultados (los PDF escaneados no tienen texto).")
                        else Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
                            r.forEach { (page, snip) ->
                                Text(
                                    "Pág. ${page + 1}: …$snip…",
                                    Modifier.fillMaxWidth().clickable {
                                        scope.launch { listState.scrollToItem(page) }
                                        showSearch = false
                                    }.padding(vertical = 8.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                HorizontalDivider()
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showSearch = false }) { Text("Cerrar") } },
        )
    }

    if (showExit) {
        AlertDialog(
            onDismissRequest = { showExit = false },
            title = { Text("Cambios sin guardar") },
            text = { Text("¿Quieres guardar los cambios antes de cerrar?") },
            confirmButton = { TextButton(onClick = { showExit = false; vm.saveAndClose() }) { Text("Guardar") } },
            dismissButton = {
                Row {
                    TextButton(onClick = { showExit = false }) { Text("Cancelar") }
                    TextButton(onClick = { showExit = false; vm.closeDocument() }) { Text("Descartar") }
                }
            },
        )
    }
}

// ======================================================================== una página

@Composable
private fun PageView(
    vm: AppViewModel,
    index: Int,
    size: Pair<Float, Float>,
    renderer: PageRenderer,
    pw: Float,
    viewport: () -> androidx.compose.ui.geometry.Rect,
    onNewText: (Offset) -> Unit,
    onEditText: (TextAnnot) -> Unit,
    onSign: (Offset, Float) -> Unit,
) {
    val density = LocalDensity.current
    val ph = pw * size.second / size.first
    val wDp = with(density) { pw.toDp() }
    val hDp = with(density) { ph.toDp() }
    val bucket = (ceil(pw / 256f) * 256f).toInt().coerceIn(256, 2560)

    var bmp by remember(renderer, index) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(renderer, bucket, index) {
        val b = runCatching { renderer.render(index, bucket) }.getOrNull()
        if (b != null) bmp = b
    }

    // Detalle nítido: cuando el zoom supera la resolución del bitmap base, se re-renderiza solo la zona visible
    var pageOrigin by remember { mutableStateOf(Offset.Zero) }
    var detail by remember(renderer, index) { mutableStateOf<Detail?>(null) }
    LaunchedEffect(renderer, index, pw, bucket) {
        if (pw <= bucket) { detail = null; return@LaunchedEffect }
        snapshotFlow {
            val v = viewport()
            val o = pageOrigin
            val l = kotlin.math.max(v.left - o.x, 0f)
            val t = kotlin.math.max(v.top - o.y, 0f)
            val r = kotlin.math.min(v.right - o.x, pw)
            val b = kotlin.math.min(v.bottom - o.y, ph)
            if (r - l < 2f || b - t < 2f) null
            else {
                val g = 64
                val gl = (kotlin.math.floor((l - g) / g).toInt() * g).coerceAtLeast(0)
                val gt = (kotlin.math.floor((t - g) / g).toInt() * g).coerceAtLeast(0)
                val gr = (kotlin.math.ceil((r + g) / g).toInt() * g).coerceAtMost(kotlin.math.ceil(pw).toInt())
                val gb = (kotlin.math.ceil((b + g) / g).toInt() * g).coerceAtMost(kotlin.math.ceil(ph).toInt())
                listOf(gl, gt, gr, gb)
            }
        }.distinctUntilChanged().debounce(120).collectLatest { box ->
            if (box == null) return@collectLatest
            val cur = detail
            if (cur != null && cur.pw == pw && box[0] >= cur.left && box[1] >= cur.top &&
                box[2] <= cur.left + cur.bmp.width && box[3] <= cur.top + cur.bmp.height) return@collectLatest
            val bmp = runCatching { renderer.renderRegion(index, pw, box[0], box[1], box[2] - box[0], box[3] - box[1]) }.getOrNull()
            if (bmp != null) detail = Detail(bmp, box[0], box[1], pw)
        }
    }

    val paint = remember { newTextPaint() }
    val list = vm.annots.filter { it.page == index }
    val listNow by rememberUpdatedState(list)
    val tool = vm.tool
    val aspect = size.first / size.second
    var stroke by remember { mutableStateOf<List<Offset>>(emptyList()) }
    val strokeColor = Color(vm.color)
    val slop = with(density) { 14.dp.toPx() }

    fun norm(p: Offset) = Offset(p.x / pw, p.y / ph)
    fun hit(p: Offset): Annot? = listNow.lastOrNull { annotHit(it, p, pw, ph, paint, slop) }

    val gestures: Modifier = when (tool) {
        Tool.VIEW -> Modifier

        Tool.PEN, Tool.HIGHLIGHT -> Modifier.pointerInput(tool, pw, ph) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = true)
                down.consume()
                val pts = mutableListOf(down.position)
                stroke = pts.toList()
                var cancelled = false
                while (true) {
                    val ev = awaitPointerEvent()
                    if (ev.changes.count { it.pressed } > 1 || ev.changes.any { it.isConsumed }) { cancelled = true; break }
                    val c = ev.changes.firstOrNull() ?: break
                    if (!c.pressed) break
                    for (h in c.historical) pts += h.position
                    pts += c.position
                    stroke = pts.toList()
                    c.consume()
                }
                stroke = emptyList()
                if (!cancelled && pts.isNotEmpty()) {
                    // simplifica: descarta puntos a menos de 1,5 px del anterior
                    val simp = mutableListOf(pts.first())
                    for (p in pts.drop(1)) if ((p - simp.last()).getDistance() >= 1.5f) simp += p
                    if (pts.size > 1 && simp.size == 1) simp += pts.last()
                    vm.addInk(index, simp.map { norm(it) }, tool == Tool.HIGHLIGHT)
                }
            }
        }

        Tool.TEXT -> Modifier.pointerInput(tool, pw, ph) {
            detectTapGestures { p ->
                val t = hit(p)
                if (t is TextAnnot) onEditText(t) else onNewText(norm(p))
            }
        }

        Tool.SIGN -> Modifier.pointerInput(tool, pw, ph) { detectTapGestures { p -> onSign(norm(p), aspect) } }

        Tool.MOVE -> Modifier
            .pointerInput(tool, pw, ph) {
                detectTapGestures { p -> vm.selectedId = hit(p)?.id }
            }
            .pointerInput(tool, pw, ph) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = true)
                    val target = hit(down.position) ?: return@awaitEachGesture
                    vm.selectedId = target.id
                    down.consume()
                    while (true) {
                        val ev = awaitPointerEvent()
                        if (ev.changes.count { it.pressed } > 1 || ev.changes.any { it.isConsumed }) break
                        val c = ev.changes.firstOrNull() ?: break
                        if (!c.pressed) break
                        val d = c.positionChange()
                        if (d != Offset.Zero) {
                            vm.moveAnnot(target.id, Offset(d.x / pw, d.y / ph))
                            c.consume()
                        }
                    }
                }
            }

        Tool.ERASE -> Modifier.pointerInput(tool, pw, ph) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = true)
                down.consume()
                hit(down.position)?.let { vm.removeAnnot(it.id) }
                while (true) {
                    val ev = awaitPointerEvent()
                    if (ev.changes.count { it.pressed } > 1 || ev.changes.any { it.isConsumed }) break
                    val c = ev.changes.firstOrNull() ?: break
                    if (!c.pressed) break
                    hit(c.position)?.let { vm.removeAnnot(it.id) }
                    c.consume()
                }
            }
        }
    }

    Box(Modifier.size(wDp, hDp).background(Color.White).onGloballyPositioned { pageOrigin = it.positionInWindow() }) {
        bmp?.let { b ->
            val img = remember(b) { b.asImageBitmap() }
            Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
        }
        Canvas(Modifier.fillMaxSize()) {
            detail?.takeIf { it.pw == pw }?.let { d ->
                drawImage(
                    d.bmp.asImageBitmap(),
                    dstOffset = androidx.compose.ui.unit.IntOffset(d.left, d.top),
                    dstSize = androidx.compose.ui.unit.IntSize(d.bmp.width, d.bmp.height),
                )
            }
            for (a in list) drawAnnot(a, pw, ph, paint)
            if (stroke.isNotEmpty()) {
                val wpx = (if (tool == Tool.HIGHLIGHT) vm.highlightWidth else vm.penWidth) / 1000f * pw
                drawInkStroke(stroke, strokeColor, wpx, tool == Tool.HIGHLIGHT)
            }
            val sel = vm.selectedId
            if (tool == Tool.MOVE && sel != null) {
                list.firstOrNull { it.id == sel }?.let { a ->
                    val r = annotBounds(a, pw, ph, paint).inflate(6f)
                    drawRect(
                        Color(0xFF1E88E5), topLeft = r.topLeft, size = Size(r.width, r.height),
                        style = Stroke(width = 3f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f))),
                    )
                }
            }
        }
        Box(Modifier.fillMaxSize().then(gestures))
    }
}

// ======================================================================== barra de edición

@Composable
private fun EditBar(vm: AppViewModel, onSigNeeded: () -> Unit, onEditText: (TextAnnot) -> Unit) {
    Surface(tonalElevation = 3.dp) {
        Column(Modifier.navigationBarsPadding().padding(vertical = 4.dp)) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Tool.entries.forEach { t ->
                    FilterChip(
                        selected = vm.tool == t,
                        onClick = {
                            vm.tool = t
                            vm.selectedId = null
                            if (t == Tool.SIGN && vm.signature == null) onSigNeeded()
                        },
                        label = { Text(t.label) },
                    )
                }
                OutlinedButton(onClick = { vm.undo() }, enabled = vm.annots.isNotEmpty(), contentPadding = PaddingValues(horizontal = 12.dp)) { Text("Deshacer") }
            }

            when (vm.tool) {
                Tool.PEN, Tool.HIGHLIGHT, Tool.TEXT -> {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PALETTE.forEach { c ->
                            Box(
                                Modifier
                                    .size(if (vm.color == c) 32.dp else 26.dp)
                                    .clip(CircleShape)
                                    .background(Color(c))
                                    .border(if (vm.color == c) 3.dp else 1.dp, if (vm.color == c) MaterialTheme.colorScheme.primary else Color.Gray, CircleShape)
                                    .clickable { vm.color = c }
                            )
                        }
                        val (v, range) = when (vm.tool) {
                            Tool.PEN -> vm.penWidth to 1f..16f
                            Tool.HIGHLIGHT -> vm.highlightWidth to 10f..50f
                            else -> vm.textSize to 10f..60f
                        }
                        Slider(
                            value = v,
                            onValueChange = {
                                when (vm.tool) {
                                    Tool.PEN -> vm.penWidth = it
                                    Tool.HIGHLIGHT -> vm.highlightWidth = it
                                    else -> vm.textSize = it
                                }
                            },
                            valueRange = range,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Tool.MOVE -> {
                    val sel = vm.annots.firstOrNull { it.id == vm.selectedId }
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (sel == null) {
                            Text("Toca o arrastra un texto, firma, imagen o trazo.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(8.dp))
                        } else {
                            if (sel !is InkAnnot) {
                                OutlinedButton(onClick = { vm.resizeSelected(0.85f) }) { Text("Más pequeño") }
                                OutlinedButton(onClick = { vm.resizeSelected(1.18f) }) { Text("Más grande") }
                            }
                            if (sel is TextAnnot) OutlinedButton(onClick = { onEditText(sel) }) { Text("Editar") }
                            OutlinedButton(onClick = { vm.removeAnnot(sel.id) }) { Text("Eliminar") }
                        }
                    }
                }
                Tool.SIGN -> Text(
                    "Toca la página donde quieres poner tu firma.",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
                Tool.ERASE -> Text(
                    "Toca o pasa el dedo sobre un trazo, texto o imagen para borrarlo.",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
                Tool.VIEW -> {}
            }
        }
    }
}
