package app.auroraeq

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow

private const val UNDO_MAX = 60

@Composable
fun EqScreen() {
    val s by Store.state.collectAsState()
    val p = s.editing
    val range = s.rangeDb.toFloat()
    var dialog by remember { mutableStateOf<String?>(null) } // "new" | "rename" | "delete"
    val undo = remember { mutableStateListOf<EqProfile>() }
    val comparing by Runtime.compare.collectAsState()
    val sessions by Runtime.sessions.collectAsState()
    val out by Runtime.output.collectAsState()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // App que está sonando (Spotify primero): lo que se edite aquí es lo que ella usa.
    val playing = sessions.map { it.pkg }.distinct().sortedBy { if (it == "com.spotify.music") 0 else 1 }.firstOrNull()
    val heard = s.profileFor(playing, out.key)
    // Mantener la edición sincronizada con lo que realmente se oye.
    LaunchedEffect(playing, heard?.id, out.key) {
        heard?.let { h -> if (Store.state.value.editingId != h.id) Store.update { it.copy(editingId = h.id) } }
    }

    fun save(n: EqProfile) = Store.update { st -> st.copy(profiles = st.profiles.map { if (it.id == n.id) n else it }) }
    /** Guarda un punto de deshacer antes de cada gesto o acción. */
    fun snapshot() {
        val cur = Store.state.value.editing
        if (undo.lastOrNull() != cur) { undo.add(cur); if (undo.size > UNDO_MAX) undo.removeAt(0) }
    }
    fun change(n: EqProfile) { snapshot(); save(n) }

    DisposableEffect(Unit) { onDispose { Runtime.compare.value = false } }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // --- perfiles ---
        val listState = rememberLazyListState()
        LaunchedEffect(Unit) { s.profiles.indexOfFirst { it.id == s.editingId }.takeIf { it > 0 }?.let { listState.scrollToItem(it) } }
        LazyRow(state = listState, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(s.profiles, key = { it.id }) { pr ->
                FilterChip(
                    selected = pr.id == p.id,
                    onClick = { Store.update { it.select(pr.id, playing, out.key) } },
                    label = { Text(pr.name) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Color(0xFF123A4A), selectedLabelColor = C.Cyan,
                        containerColor = C.Surface, labelColor = C.Text
                    )
                )
            }
            item {
                AssistChip(onClick = { dialog = "new" }, label = { Text("Nuevo") },
                    leadingIcon = { Icon(Icons.Filled.Add, null, Modifier.size(18.dp)) })
            }
        }

        // --- qué se está oyendo ---
        NowPlaying(s, playing, heard, out, appName = playing?.let { appLabel(ctx, it) })

        // --- barra de herramientas ---
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(p.name, color = C.Cyan, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(start = 4.dp))
            IconButton(onClick = {
                val last = undo.removeLastOrNull() ?: return@IconButton
                if (Store.state.value.profile(last.id) != null) {
                    Store.update { it.copy(editingId = last.id) }; save(last)
                }
            }, enabled = undo.isNotEmpty()) { Icon(Icons.AutoMirrored.Filled.Undo, "Deshacer") }
            CompareButton(comparing)
            RestoreMenu(p, onApply = { change(it) })
            MoreMenu(onRename = { dialog = "rename" }, onDuplicate = { dialog = "new" },
                onMakeDefault = { Store.update { it.copy(defaultId = p.id) } }, isDefault = s.defaultId == p.id,
                onDelete = { dialog = "delete" }, canDelete = s.profiles.size > 1)
        }

        // --- curva ---
        Card2 {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Respuesta · toca o arrastra", color = C.Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                SingleChoiceSegmentedButtonRow {
                    listOf(10, 31).forEachIndexed { i, n ->
                        SegmentedButton(
                            selected = p.bands == n, onClick = { change(p.withBands(n)) },
                            shape = SegmentedButtonDefaults.itemShape(i, 2), modifier = Modifier.height(32.dp)
                        ) { Text("$n", fontSize = 12.sp) }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            EqGraph(
                freqs = Bands.freqs(p.bands), gains = p.gains, range = range,
                bassDb = p.bass / 100f * 10f,
                onStart = { snapshot() }, onGain = { i, g -> save(p.withGain(i, g)) },
                modifier = Modifier.fillMaxWidth().height(170.dp)
            )
        }

        // --- consola de faders ---
        Card2 {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Consola · ${p.bands} bandas", color = C.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text("doble toque = 0 dB", color = C.Muted, fontSize = 11.sp)
            }
            Spacer(Modifier.height(10.dp))
            val freqs = Bands.freqs(p.bands)
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val fit = p.bands == 10
                val w = if (fit) maxWidth / 10 else 36.dp
                Row(
                    Modifier.fillMaxWidth().then(if (fit) Modifier else Modifier.horizontalScroll(rememberScrollState()))
                        .clip(RoundedCornerShape(12.dp)).background(Color(0x33000000)).padding(vertical = 8.dp)
                ) {
                    freqs.forEachIndexed { i, f ->
                        ConsoleFader(
                            value = p.gains[i].clampTo(-range, range), range = range, label = Bands.fmt(f),
                            onStart = { snapshot() },
                            onChange = { g -> Store.state.value.editing.let { cur -> if (cur.id == p.id) save(cur.withGain(i, g)) } },
                            modifier = Modifier.width(w)
                        )
                    }
                }
            }
            if (p.bands == 31) Text("Desliza horizontalmente para ver las 31 bandas", color = C.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
        }

        // --- perillas ---
        Card2 {
            Text("Efectos", color = C.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                fun upd(f: (EqProfile) -> EqProfile) = Store.state.value.editing.let { cur -> if (cur.id == p.id) save(f(cur)) }
                ConsoleKnob("Preamp", dbText1(p.preamp), p.preamp, -12f, 12f, 0f, { snapshot() }, { v -> upd { it.copy(preamp = v) } }, bipolar = true, step = 0.5f)
                ConsoleKnob("Graves", "${p.bass}%", p.bass.toFloat(), 0f, 100f, 0f, { snapshot() }, { v -> upd { it.copy(bass = v.toInt()) } })
                ConsoleKnob("Espacial", "${p.spatial}%", p.spatial.toFloat(), 0f, 100f, 0f, { snapshot() }, { v -> upd { it.copy(spatial = v.toInt()) } })
                ConsoleKnob("Loudness", "+%.1f".format(p.loudness), p.loudness, 0f, 12f, 0f, { snapshot() }, { v -> upd { it.copy(loudness = v) } }, step = 0.5f)
                ConsoleKnob("Balance", balText(p.balance), p.balance.toFloat(), -100f, 100f, 0f, { snapshot() }, { v -> upd { it.copy(balance = v.toInt()) } }, bipolar = true, step = 5f)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Arrastra las perillas arriba/abajo · doble toque las vuelve a su valor inicial. " +
                    "Un limitador final evita la distorsión; si algo satura, baja el preamp o activa la compensación automática en Ajustes.",
                color = C.Muted, fontSize = 11.sp, lineHeight = 15.sp
            )
        }
        Spacer(Modifier.height(8.dp))
    }

    when (val mode = dialog) {
        "new", "rename" -> {
            var name by remember(mode) { mutableStateOf(if (mode == "rename") p.name else "${p.name} (mío)") }
            AlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text(if (mode == "new") "Nuevo perfil (copia de «${p.name}»)" else "Renombrar perfil") },
                text = { OutlinedTextField(name, { name = it.take(40) }, singleLine = true, label = { Text("Nombre") }) },
                confirmButton = {
                    TextButton(enabled = name.isNotBlank(), onClick = {
                        if (mode == "new") {
                            val n = p.copy(id = "u" + System.currentTimeMillis(), name = name.trim(), base = p.copy(base = null))
                            Store.update { it.copy(profiles = it.profiles + n).select(n.id, playing, out.key) }
                        } else save(p.copy(name = name.trim()))
                        dialog = null
                    }) { Text("Aceptar") }
                },
                dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancelar") } }
            )
        }
        "delete" -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("¿Eliminar «${p.name}»?") },
            text = { Text("Las apps y dispositivos que lo usaban pasarán al perfil predeterminado.") },
            confirmButton = {
                TextButton(onClick = {
                    Store.update { st ->
                        val rest = st.profiles.filter { it.id != p.id }
                        if (rest.isEmpty()) st else st.copy(
                            profiles = rest, editingId = rest.first().id,
                            defaultId = if (st.defaultId == p.id) rest.first().id else st.defaultId,
                            appMap = st.appMap.filterValues { it != p.id }, deviceMap = st.deviceMap.filterValues { it != p.id }
                        )
                    }
                    undo.removeAll { it.id == p.id }
                    dialog = null
                }) { Text("Eliminar", color = Color(0xFFF87171)) }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancelar") } }
        )
    }
}

private fun dbText1(v: Float) = if (v == 0f) "0 dB" else "%+.1f dB".format(v)
private fun balText(b: Int) = when { b == 0 -> "Centro"; b < 0 -> "I ${-b}"; else -> "D $b" }

/** Mantener pulsado para escuchar el audio original (comparación A/B). */
@Composable
private fun CompareButton(active: Boolean) {
    Box(
        Modifier.padding(horizontal = 4.dp).clip(RoundedCornerShape(10.dp))
            .background(if (active) C.Amber else C.Surface2)
            .border(1.dp, if (active) C.Amber else C.Grid, RoundedCornerShape(10.dp))
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    Runtime.compare.value = true
                    try { tryAwaitRelease() } finally { Runtime.compare.value = false }
                })
            }
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text(if (active) "Original" else "A/B", color = if (active) Color.Black else C.Text, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun RestoreMenu(p: EqProfile, onApply: (EqProfile) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val original = Presets.factory(p.id) ?: p.base
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Filled.SettingsBackupRestore, "Restaurar") }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem(
                text = { Text(if (Presets.factory(p.id) != null) "Restaurar valores de fábrica" else "Restaurar valores originales") },
                leadingIcon = { Icon(Icons.Filled.Restore, null) },
                enabled = original != null && !p.sameSound(original),
                onClick = { original?.let { onApply(p.loadSound(it)) }; open = false }
            )
            DropdownMenuItem(
                text = { Text("Poner todo en plano (0 dB)") }, leadingIcon = { Icon(Icons.Filled.RestartAlt, null) },
                onClick = { onApply(p.flat()); open = false }
            )
            HorizontalDivider()
            Text("Cargar preset en este perfil", color = C.Muted, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            Presets.defaults().forEach { pr ->
                DropdownMenuItem(text = { Text(pr.name) }, onClick = { onApply(p.loadSound(pr).withBands(p.bands)); open = false })
            }
        }
    }
}

@Composable
private fun MoreMenu(
    onRename: () -> Unit, onDuplicate: () -> Unit, onMakeDefault: () -> Unit, isDefault: Boolean,
    onDelete: () -> Unit, canDelete: Boolean
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Filled.MoreVert, "Más opciones") }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem(
                text = { Text(if (isDefault) "Es el predeterminado" else "Usar para todas las apps sin perfil propio") },
                leadingIcon = { Icon(Icons.Filled.Star, null) }, enabled = !isDefault,
                onClick = { onMakeDefault(); open = false }
            )
            DropdownMenuItem(text = { Text("Renombrar") }, leadingIcon = { Icon(Icons.Filled.Edit, null) }, onClick = { onRename(); open = false })
            DropdownMenuItem(text = { Text("Duplicar") }, leadingIcon = { Icon(Icons.Filled.ContentCopy, null) }, onClick = { onDuplicate(); open = false })
            DropdownMenuItem(
                text = { Text("Eliminar") }, leadingIcon = { Icon(Icons.Filled.Delete, null, tint = Color(0xFFF87171)) },
                enabled = canDelete, onClick = { onDelete(); open = false }
            )
        }
    }
}

@Composable
fun EqGraph(
    freqs: FloatArray, gains: List<Float>, range: Float, bassDb: Float,
    onStart: () -> Unit, onGain: (Int, Float) -> Unit, modifier: Modifier = Modifier
) {
    val measurer = rememberTextMeasurer()
    val gainsState by rememberUpdatedState(gains)
    val cb by rememberUpdatedState(onGain)
    val st by rememberUpdatedState(onStart)
    val labelStyle = TextStyle(color = C.Muted, fontSize = 9.sp)
    val padL = 34f; val padB = 30f; val padT = 14f; val padR = 18f
    val logSpan = log10(20000f / 20f)

    Canvas(
        modifier.clip(RoundedCornerShape(12.dp)).background(Color(0x22000000)).pointerInput(freqs, range) {
            fun handle(x: Float, y: Float) {
                val w = size.width - padL - padR
                val h = size.height - padT - padB
                val fx = ((x - padL) / w).coerceIn(0f, 1f)
                var best = 0; var bd = Float.MAX_VALUE
                freqs.forEachIndexed { i, f ->
                    val d = abs(log10(f / 20f) / logSpan - fx)
                    if (d < bd) { bd = d; best = i }
                }
                val g = ((1f - ((y - padT) / h).coerceIn(0f, 1f) * 2f) * range).snap(0.5f)
                if (best < gainsState.size && g != gainsState[best]) cb(best, g)
            }
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume(); st(); handle(down.position.x, down.position.y)
                do {
                    val ev = awaitPointerEvent()
                    ev.changes.firstOrNull()?.let { if (it.pressed) { handle(it.position.x, it.position.y); it.consume() } }
                } while (ev.changes.any { it.pressed })
            }
        }
    ) {
        val w = size.width - padL - padR
        val h = size.height - padT - padB
        fun x(f: Float) = padL + log10(f / 20f) / logSpan * w
        fun y(g: Float) = padT + (1f - (g.clampTo(-range, range) / range + 1f) / 2f) * h

        val step = if (range <= 12f) 6f else if (range <= 18f) 6f else 12f
        var db = -range
        while (db <= range + 0.01f) {
            val yy = y(db)
            drawLine(if (db == 0f) Color(0x66FFFFFF) else C.Grid, Offset(padL, yy), Offset(padL + w, yy), if (db == 0f) 2f else 1f)
            drawText(measurer, if (db == 0f) "0" else "%+d".format(db.toInt()), Offset(2f, (yy - 12f).coerceIn(0f, size.height - padB - 24f)), labelStyle)
            db += step
        }
        listOf(20f, 50f, 100f, 200f, 500f, 1000f, 2000f, 5000f, 10000f, 20000f).forEach { f ->
            val xx = x(f)
            drawLine(C.Grid, Offset(xx, padT), Offset(xx, padT + h), 1f)
            val tl = measurer.measure(Bands.fmt(f), labelStyle)
            drawText(tl, topLeft = Offset((xx - tl.size.width / 2f).coerceIn(padL - 6f, size.width - tl.size.width - 8f), size.height - padB + 6f))
        }
        // curva (incluye el estante de graves para mostrar lo que realmente se oye)
        val line = Path(); val fill = Path()
        val n = 220
        for (k in 0..n) {
            val f = 20f * (1000f).pow(k / n.toFloat())
            val gg = smooth(freqs, gains, f) + bassDb * Bands.bassWeight(f)
            val px = x(f); val py = y(gg)
            if (k == 0) { line.moveTo(px, py); fill.moveTo(px, y(0f)); fill.lineTo(px, py) } else { line.lineTo(px, py); fill.lineTo(px, py) }
        }
        fill.lineTo(padL + w, y(0f)); fill.close()
        drawPath(fill, Brush.verticalGradient(listOf(C.Cyan.copy(alpha = 0.32f), Color.Transparent), startY = padT, endY = padT + h))
        drawPath(line, C.accent, style = Stroke(width = 5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        val r = if (freqs.size <= 10) 9f else 5f
        freqs.forEachIndexed { i, f ->
            if (i >= gains.size) return@forEachIndexed
            val c = Offset(x(f), y(gains[i]))
            drawCircle(Color(0xFF0B0B1A), r + 3f, c)
            drawCircle(if (gains[i] == 0f) C.Violet else if (gains[i] > 0f) C.Cyan else C.Magenta, r, c)
        }
    }
}

/** Interpolación coseno entre bandas vecinas (curva más suave que líneas rectas). */
private fun smooth(freqs: FloatArray, gains: List<Float>, f: Float): Float {
    if (gains.size != freqs.size) return 0f
    if (f <= freqs.first()) return gains.first()
    if (f >= freqs.last()) return gains.last()
    var i = 0
    while (i < freqs.size - 2 && f > freqs[i + 1]) i++
    val t = (kotlin.math.ln(f / freqs[i]) / kotlin.math.ln(freqs[i + 1] / freqs[i]))
    val tt = (1f - kotlin.math.cos(t * Math.PI.toFloat())) / 2f
    return gains[i] + (gains[i + 1] - gains[i]) * tt
}

/** Tarjeta superior: qué app suena y qué perfil se le está aplicando ahora mismo. */
@Composable
private fun NowPlaying(s: AppState, playing: String?, heard: EqProfile?, out: OutputInfo, appName: String?) {
    val target = s.target(playing, out.key)
    Card2 {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (playing != null) AppIcon(playing, 36) else Icon(Icons.Filled.MusicNote, null, tint = C.Muted, modifier = Modifier.size(36.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (playing != null) "Sonando: $appName" else "Ninguna app conectada",
                    color = C.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1
                )
                Text(
                    when {
                        !s.enabled -> "Ecualizador en pausa (interruptor de arriba)"
                        heard == null -> "Esta app está en «Sin ecualizar»"
                        target is Target.App -> "Perfil propio de la app: ${heard.name} · los cambios se oyen al instante"
                        target is Target.Device -> "Perfil de ${out.name}: ${heard.name} · los cambios se oyen al instante"
                        playing != null -> "Perfil: ${heard.name} · los cambios se oyen al instante"
                        else -> "Reproduce música en Spotify; se editará el perfil predeterminado (${heard.name})"
                    },
                    color = if (!s.enabled || heard == null) C.Amber else C.Muted, fontSize = 12.sp
                )
            }
            if (playing != null && heard == null) TextButton(onClick = {
                Store.update { st -> st.copy(appMap = st.appMap - playing).let { n -> if (n.profileFor(playing, out.key) == null) n.copy(deviceMap = n.deviceMap - out.key) else n } }
            }) { Text("Activar") }
        }
    }
}
