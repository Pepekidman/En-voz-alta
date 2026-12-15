package app.auroraeq

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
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
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow

@Composable
fun EqScreen() {
    val s by Store.state.collectAsState()
    val p = s.editing
    val range = s.rangeDb.toFloat()
    var dialog by remember { mutableStateOf<String?>(null) } // "new" | "rename"

    fun save(n: EqProfile) = Store.update { st -> st.copy(profiles = st.profiles.map { if (it.id == n.id) n else it }) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // --- perfiles ---
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(s.profiles, key = { it.id }) { pr ->
                FilterChip(
                    selected = pr.id == p.id,
                    onClick = { Store.update { it.copy(editingId = pr.id) } },
                    label = { Text((if (pr.id == s.defaultId) "★ " else "") + pr.name) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Color(0xFF123A4A), selectedLabelColor = C.Cyan,
                        containerColor = C.Surface, labelColor = C.Text
                    )
                )
            }
            item { AssistChip(onClick = { dialog = "new" }, label = { Text("Nuevo") }, leadingIcon = { Icon(Icons.Filled.Add, null, Modifier.size(18.dp)) }) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { Store.update { it.copy(defaultId = p.id) } }, enabled = s.defaultId != p.id) {
                Icon(Icons.Filled.Star, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp))
                Text(if (s.defaultId == p.id) "Predeterminado" else "Usar por defecto")
            }
            TextButton(onClick = { dialog = "rename" }) { Icon(Icons.Filled.Edit, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Renombrar") }
            TextButton(onClick = { save(p.copy(gains = p.gains.map { 0f }, preamp = 0f, bass = 0, spatial = 0, loudness = 0f)) }) {
                Icon(Icons.Filled.RestartAlt, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Plano")
            }
            if (s.profiles.size > 1) TextButton(onClick = {
                Store.update { st ->
                    val rest = st.profiles.filter { it.id != p.id }
                    st.copy(
                        profiles = rest, editingId = rest.first().id,
                        defaultId = if (st.defaultId == p.id) rest.first().id else st.defaultId,
                        appMap = st.appMap.filterValues { it != p.id }, deviceMap = st.deviceMap.filterValues { it != p.id }
                    )
                }
            }) { Icon(Icons.Filled.Delete, null, Modifier.size(18.dp), tint = Color(0xFFF87171)) }
        }

        // --- gráfico ---
        Card2 {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Curva · arrastra para modelar", color = C.Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                SingleChoiceSegmentedButtonRow {
                    listOf(10, 31).forEachIndexed { i, n ->
                        SegmentedButton(
                            selected = p.bands == n, onClick = { save(p.withBands(n)) },
                            shape = SegmentedButtonDefaults.itemShape(i, 2),
                            modifier = Modifier.height(32.dp)
                        ) { Text("$n bandas", fontSize = 11.sp) }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            EqGraph(
                freqs = Bands.freqs(p.bands), gains = p.gains, range = range,
                onGain = { i, g -> save(p.withGain(i, g)) },
                modifier = Modifier.fillMaxWidth().height(260.dp)
            )
        }

        // --- ajustes de efecto ---
        Card2 {
            FxSlider("Preamplificador", "%+.1f dB".format(p.preamp), p.preamp, -12f..12f) { save(p.copy(preamp = it.snap())) }
            FxSlider("Refuerzo de graves", "${p.bass} %", p.bass.toFloat(), 0f..100f) { save(p.copy(bass = it.toInt())) }
            FxSlider("Espacial / ensanche estéreo", "${p.spatial} %", p.spatial.toFloat(), 0f..100f) { save(p.copy(spatial = it.toInt())) }
            FxSlider("Volumen extra (loudness)", "+%.1f dB".format(p.loudness), p.loudness, 0f..12f) { save(p.copy(loudness = it.snap())) }
            Text(
                "Un limitador interno evita la distorsión al subir ganancias. Si algo suena saturado, baja el preamplificador.",
                color = C.Muted, fontSize = 11.sp
            )
        }
        Spacer(Modifier.height(8.dp))
    }

    dialog?.let { mode ->
        var name by remember { mutableStateOf(if (mode == "rename") p.name else "") }
        AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(if (mode == "new") "Nuevo perfil (copia del actual)" else "Renombrar perfil") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Nombre") }) },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    if (mode == "new") {
                        val n = p.copy(id = "u" + System.currentTimeMillis(), name = name.trim())
                        Store.update { it.copy(profiles = it.profiles + n, editingId = n.id) }
                    } else save(p.copy(name = name.trim()))
                    dialog = null
                }) { Text("Aceptar") }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancelar") } }
        )
    }
}

@Composable
private fun FxSlider(label: String, value: String, v: Float, r: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Column {
        Row {
            Text(label, color = C.Text, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Text(value, color = C.Cyan, fontSize = 13.sp)
        }
        Slider(value = v, onValueChange = onChange, valueRange = r)
    }
}

private fun fmtFreq(f: Float) = if (f >= 1000f) "${(f / 1000f).let { if (it % 1f == 0f) it.toInt().toString() else it.toString() }}k" else f.toInt().toString()

@Composable
fun EqGraph(freqs: FloatArray, gains: List<Float>, range: Float, onGain: (Int, Float) -> Unit, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val gainsState by rememberUpdatedState(gains)
    val cb by rememberUpdatedState(onGain)
    val labelStyle = TextStyle(color = C.Muted, fontSize = 9.sp)
    val padL = 30f; val padB = 34f; val padT = 8f; val padR = 8f
    val logSpan = log10(20000f / 20f)

    Canvas(
        modifier.clip(RoundedCornerShape(12.dp)).pointerInput(freqs, range) {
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
                if (g != gainsState[best]) cb(best, g)
            }
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume(); handle(down.position.x, down.position.y)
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
        fun y(g: Float) = padT + (1f - (g / range + 1f) / 2f) * h

        // rejilla dB
        val step = if (range <= 12f) 6f else if (range <= 18f) 6f else 8f
        var db = -range
        while (db <= range + 0.01f) {
            val yy = y(db)
            drawLine(if (db == 0f) Color(0x66FFFFFF) else C.Grid, Offset(padL, yy), Offset(padL + w, yy), if (db == 0f) 2f else 1f)
            drawText(measurer, "%+d".format(db.toInt()), Offset(2f, yy - 12f), labelStyle)
            db += step
        }
        // rejilla frecuencia
        listOf(20f, 50f, 100f, 200f, 500f, 1000f, 2000f, 5000f, 10000f, 20000f).forEach { f ->
            val xx = x(f)
            drawLine(C.Grid, Offset(xx, padT), Offset(xx, padT + h), 1f)
            drawText(measurer, fmtFreq(f), Offset((xx - 8f).coerceIn(0f, size.width - 24f), size.height - padB + 8f), labelStyle)
        }
        // curva suavizada
        val line = Path(); val fill = Path()
        val n = 240
        for (k in 0..n) {
            val f = 20f * (1000f).pow(k / n.toFloat())
            val gg = smooth(freqs, gains, f)
            val px = x(f); val py = y(gg)
            if (k == 0) { line.moveTo(px, py); fill.moveTo(px, y(0f)); fill.lineTo(px, py) } else { line.lineTo(px, py); fill.lineTo(px, py) }
        }
        fill.lineTo(padL + w, y(0f)); fill.close()
        drawPath(fill, Brush.verticalGradient(listOf(C.Cyan.copy(alpha = 0.35f), Color.Transparent), startY = padT, endY = padT + h))
        drawPath(line, C.accent, style = Stroke(width = 5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        // puntos
        val r = if (freqs.size <= 10) 11f else 6f
        freqs.forEachIndexed { i, f ->
            val c = Offset(x(f), y(gains[i]))
            drawCircle(Color(0xFF0B0B1A), r + 3f, c)
            drawCircle(if (gains[i] == 0f) C.Violet else if (gains[i] > 0f) C.Cyan else C.Magenta, r, c)
        }
    }
}

/** Interpolación coseno entre bandas vecinas (curva más suave que líneas rectas). */
private fun smooth(freqs: FloatArray, gains: List<Float>, f: Float): Float {
    if (f <= freqs.first()) return gains.first()
    if (f >= freqs.last()) return gains.last()
    var i = 0
    while (i < freqs.size - 2 && f > freqs[i + 1]) i++
    val t = (kotlin.math.ln(f / freqs[i]) / kotlin.math.ln(freqs[i + 1] / freqs[i]))
    val tt = (1f - kotlin.math.cos(t * Math.PI.toFloat())) / 2f
    return gains[i] + (gains[i + 1] - gains[i]) * tt
}
