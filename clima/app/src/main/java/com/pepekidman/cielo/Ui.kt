package com.pepekidman.cielo

import android.provider.Settings
import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

private val Soft = Color.White.copy(alpha = .85f)
private val Card = Color.Black.copy(alpha = .16f)
private val Rain = Color(0xFFA9DCFF)

@Composable
fun CieloApp(
    ui: UiState,
    onRefresh: () -> Unit = {},
    onUseLocation: () -> Unit = {},
    onPick: (Place) -> Unit = {},
    onSearch: suspend (String) -> List<Pair<Place, String>> = { emptyList() },
    onAddWidget: () -> Unit = {},
    onAllowBackground: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onOpenSource: () -> Unit = {},
) {
    var searching by remember { mutableStateOf(false) }
    val now = ui.weather?.at(ui.now)
    val sky = now?.let { Sky.of(it.code) } ?: Sky.CLEAR
    val day = now?.isDay ?: true

    MaterialTheme(colorScheme = darkColorScheme(primary = Color.White, onPrimary = Color(0xFF16305C), surface = Color(0xFF1B2A4A))) {
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            Box(Modifier.fillMaxSize()) {
                SkyBackground(sky, day)
                val w = ui.weather
                when {
                    ui.welcome -> Message("Cielo", "El clima de donde estás. Sin publicidad y sin cuentas.") {
                        Primary("Usar mi ubicación", onUseLocation)
                        TextButton({ searching = true }) { T("Elegir una ciudad", 16.sp) }
                    }
                    w != null -> Forecast(w, ui, { searching = true }, onRefresh, onAddWidget, onAllowBackground, onOpenSource)
                    ui.loading -> CircularProgressIndicator(Modifier.align(Alignment.Center), color = Color.White)
                    else -> Message("Sin datos", ui.error ?: "Todavía no hay pronóstico.") {
                        Primary("Reintentar", onRefresh)
                        TextButton({ searching = true }) { T("Elegir una ciudad", 16.sp) }
                        TextButton(onOpenSettings) { T("Permisos de la app", 16.sp) }
                    }
                }
            }
            if (searching) SearchSheet(ui.following, { searching = false }, onSearch, { searching = false; onUseLocation() }) {
                searching = false
                onPick(it)
            }
        }
    }
}

@Composable
private fun Message(title: String, body: String, actions: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxSize().safeDrawingPadding().padding(32.dp), Arrangement.spacedBy(12.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
) {
    Icon64(R.drawable.ic_w_partly_day, 120.dp)
    T(title, 34.sp, weight = FontWeight.Light)
    T(body, 16.sp, Soft, align = TextAlign.Center, lines = 6)
    Spacer(Modifier.height(8.dp))
    actions()
}

@Composable
private fun Primary(text: String, onClick: () -> Unit) = Button(onClick, contentPadding = PaddingValues(28.dp, 14.dp)) {
    Text(text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
}

@Composable
private fun Forecast(
    w: Weather, ui: UiState, onPlace: () -> Unit, onRefresh: () -> Unit,
    onAddWidget: () -> Unit, onAllowBackground: () -> Unit, onSource: () -> Unit,
) {
    val now = w.at(ui.now)
    val today = w.today(ui.now)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).safeDrawingPadding().padding(horizontal = 16.dp),
        Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).clip(CircleShape).clickable(onClickLabel = "Cambiar lugar", onClick = onPlace).heightIn(min = 48.dp).padding(horizontal = 6.dp),
                Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
            ) {
                Glyph(if (ui.following) R.drawable.ic_pin else R.drawable.ic_search, 22.dp)
                T(w.place.name, 20.sp, weight = FontWeight.Medium)
            }
            IconButton(onRefresh, enabled = !ui.loading) {
                if (ui.loading) CircularProgressIndicator(Modifier.size(22.dp), Color.White, 2.dp)
                else Glyph(R.drawable.ic_refresh, 24.dp, "Actualizar")
            }
        }
        if (ui.error != null) Panel { T(ui.error, 14.sp, lines = 4) }

        Row(Modifier.fillMaxWidth().padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                T(now.temp.deg(), 96.sp, weight = FontWeight.Thin)
                T(Sky.text(now.code), 22.sp, lines = 2)
            }
            Icon64(Sky.icon(now.code, now.isDay), 128.dp)
        }
        Column(Modifier.padding(horizontal = 6.dp), Arrangement.spacedBy(4.dp)) {
            val parts = listOfNotNull(
                today?.let { "Máx ${it.max.deg()} · Mín ${it.min.deg()}" },
                if (w.isFresh(ui.now)) "Sensación ${w.current.feels.deg()}" else null,
            )
            T(parts.joinToString(" · "), 16.sp, Soft, lines = 2)
            T(w.rainSummary(ui.now), 16.sp, Soft, lines = 2)
        }
        Spacer(Modifier.height(4.dp))

        Panel("Próximas 24 horas") { Hourly(w, ui.now) }
        Panel("Próximos días") { Daily(w, ui.now) }
        Details(w, ui.now)

        if (ui.canAddWidget) Panel {
            T("Ten el clima en la pantalla de inicio, sin abrir la app.", 15.sp, lines = 3)
            Spacer(Modifier.height(10.dp))
            Primary("Agregar widget", onAddWidget)
        }
        if (ui.offerBackground) Panel {
            T("Para que el widget cambie de ciudad contigo sin abrir la app, elige «Permitir todo el tiempo».", 15.sp, lines = 5)
            Spacer(Modifier.height(10.dp))
            Primary("Permitir", onAllowBackground)
        }
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(onClick = onSource).padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            T("Actualizado ${ago(ui.now - w.fetchedAt)}", 13.sp, Soft)
            T("Datos de Open-Meteo.com (CC BY 4.0)", 13.sp, Soft)
        }
    }
}

fun ago(sec: Long) = when {
    sec < 120 -> "ahora"
    sec < 3600 -> "hace ${sec / 60} min"
    sec < 2 * 86400 -> "hace ${sec / 3600} h"
    else -> "hace ${sec / 86400} días"
}

@Composable
private fun Hourly(w: Weather, now: Long) {
    val hours = w.nextHours(now, 25).mapIndexed { i, h -> if (i == 0) w.at(now) else h }
    if (hours.size < 2) return
    val cell = 58.dp
    Column(Modifier.horizontalScroll(rememberScrollState())) {
        Row {
            hours.forEachIndexed { i, h ->
                Column(Modifier.width(cell), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
                    T(if (i == 0) "Ahora" else "${w.local(h.time).hour} h", 13.sp, Soft)
                    Icon64(Sky.icon(h.code, h.isDay), 34.dp)
                    T(h.temp.deg(), 16.sp, weight = FontWeight.Medium)
                }
            }
        }
        val lo = hours.minOf { it.temp }
        val span = (hours.maxOf { it.temp } - lo).coerceAtLeast(4.0)
        Canvas(Modifier.width(cell * hours.size).height(44.dp)) {
            val step = cell.toPx()
            val pad = 6.dp.toPx()
            fun pt(i: Int) = Offset(step * (i + .5f), pad + (size.height - 2 * pad) * (1 - ((hours[i].temp - lo) / span).toFloat()))
            val curve = Path().apply {
                moveTo(pt(0).x, pt(0).y)
                for (i in 1 until hours.size) {
                    val a = pt(i - 1)
                    val b = pt(i)
                    cubicTo(a.x + step / 2, a.y, b.x - step / 2, b.y, b.x, b.y)
                }
            }
            val area = Path().apply {
                addPath(curve)
                lineTo(pt(hours.lastIndex).x, size.height)
                lineTo(pt(0).x, size.height)
                close()
            }
            drawPath(area, Brush.verticalGradient(listOf(Color(0x55FFD36B), Color.Transparent)))
            drawPath(curve, Color(0xFFFFD36B), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
            drawCircle(Color.White, 4.dp.toPx(), pt(0))
        }
        Row {
            hours.forEach { h ->
                Box(Modifier.width(cell), Alignment.Center) { T(h.rainProb?.takeIf { it >= 10 }?.let { "$it %" } ?: "", 13.sp, Rain) }
            }
        }
    }
}

@Composable
private fun Daily(w: Weather, now: Long) {
    val days = w.daysFrom(now)
    if (days.isEmpty()) return
    val lo = days.minOf { it.min }
    val span = (days.maxOf { it.max } - lo).coerceAtLeast(1.0)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        days.forEach { d ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.width(92.dp)) {
                    T(w.dayName(d.date, now), 16.sp)
                    T("${d.date.dayOfMonth} ${d.date.month.getDisplayName(java.time.format.TextStyle.SHORT, ES)}", 12.sp, Soft)
                }
                Icon64(Sky.icon(d.code, true), 32.dp, Sky.text(d.code))
                Box(Modifier.width(50.dp), Alignment.Center) { T(d.rainProb?.takeIf { it >= 10 }?.let { "$it %" } ?: "", 13.sp, Rain) }
                Box(Modifier.width(36.dp), Alignment.CenterEnd) { T(d.min.deg(), 16.sp, Soft) }
                Canvas(Modifier.weight(1f).padding(horizontal = 8.dp).height(6.dp)) {
                    val r = CornerRadius(size.height / 2)
                    drawRoundRect(Color.White.copy(alpha = .16f), cornerRadius = r)
                    val x0 = ((d.min - lo) / span).toFloat() * size.width
                    val x1 = ((d.max - lo) / span).toFloat() * size.width
                    drawRoundRect(
                        Brush.horizontalGradient(listOf(Color(0xFF8FD3FF), Color(0xFFFFD36B), Color(0xFFFF9F5A)), 0f, size.width),
                        Offset(x0, 0f), Size((x1 - x0).coerceAtLeast(size.height), size.height), r,
                    )
                }
                Box(Modifier.width(36.dp), Alignment.CenterEnd) { T(d.max.deg(), 16.sp, weight = FontWeight.Medium) }
            }
        }
    }
}

@Composable
private fun Details(w: Weather, now: Long) {
    val c = w.current
    val d = w.today(now)
    val hm = { t: Long -> w.local(t).let { String.format(ES, "%d:%02d", it.hour, it.minute) } }
    val tiles = buildList<@Composable (Modifier) -> Unit> {
        // Las mediciones del momento sólo se muestran si siguen vigentes.
        if (w.isFresh(now)) {
            add {
                Tile(it, R.drawable.ic_wind, "Viento", "${c.wind.roundToInt()} km/h", "Del ${compass(c.windDir)} · ráfagas ${c.gusts.roundToInt()}") {
                    Canvas(Modifier.size(34.dp).rotate(c.windDir + 180f)) {
                        val m = size.width / 2
                        drawCircle(Color.White.copy(alpha = .25f), style = Stroke(1.5.dp.toPx()))
                        drawPath(Path().apply {
                            moveTo(m, size.height * .16f); lineTo(size.width * .68f, size.height * .76f)
                            lineTo(m, size.height * .62f); lineTo(size.width * .32f, size.height * .76f); close()
                        }, Color.White)
                    }
                }
            }
            add { Tile(it, R.drawable.ic_humidity, "Humedad", "${c.humidity} %", if (c.humidity < 35) "Aire seco" else if (c.humidity > 75) "Aire húmedo" else "Confortable") }
        }
        if (d != null) {
            d.uv?.let { uv -> add { Tile(it, R.drawable.ic_uv, "Índice UV máximo", "${uv.roundToInt()}", uvText(uv.roundToInt())) } }
            add { Tile(it, R.drawable.ic_umbrella, "Lluvia hoy", String.format(ES, if (d.rainMm < 10) "%.1f mm" else "%.0f mm", d.rainMm), d.rainProb?.let { p -> "Probabilidad $p %" } ?: "") }
            if (d.sunrise > 0 && d.sunset > d.sunrise) add {
                val light = d.sunset - d.sunrise
                Tile(it, R.drawable.ic_sunrise, "Sol", "${hm(d.sunrise)} – ${hm(d.sunset)}", "${light / 3600} h ${light % 3600 / 60} min de luz")
            }
        }
        if (w.isFresh(now)) add { Tile(it, R.drawable.ic_pressure, "Presión", "${c.pressure.roundToInt()} hPa", "A nivel del mar") }
    }
    tiles.chunked(2).forEach { pair ->
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(12.dp)) {
            pair.forEach { it(Modifier.weight(1f).fillMaxHeight()) }
            if (pair.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

fun compass(deg: Int) = listOf("norte", "noreste", "este", "sureste", "sur", "suroeste", "oeste", "noroeste")[((deg % 360) / 45.0).roundToInt() % 8]

fun uvText(uv: Int) = when {
    uv <= 2 -> "Bajo"
    uv <= 5 -> "Moderado: usa protector"
    uv <= 7 -> "Alto: usa protector"
    uv <= 10 -> "Muy alto: evita el mediodía"
    else -> "Extremo: evita el sol"
}

@Composable
private fun Tile(m: Modifier, @DrawableRes icon: Int, title: String, value: String, note: String, extra: @Composable () -> Unit = {}) =
    Row(m.clip(RoundedCornerShape(22.dp)).background(Card).padding(14.dp)) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Glyph(icon, 18.dp)
                T(title, 13.sp, Soft)
            }
            T(value, 21.sp, lines = 2)
            T(note, 13.sp, Soft, lines = 3)
        }
        extra()
    }

@Composable
private fun Panel(title: String? = null, content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Card).padding(16.dp)) {
        if (title != null) {
            T(title, 13.sp, Soft)
            Spacer(Modifier.height(12.dp))
        }
        content()
    }

@Composable
private fun T(
    text: String, size: TextUnit, color: Color = Color.White, weight: FontWeight = FontWeight.Normal,
    align: TextAlign? = null, lines: Int = 1,
) = Text(text, color = color, fontSize = size, lineHeight = size * 1.25f, fontWeight = weight, textAlign = align, maxLines = lines, overflow = TextOverflow.Ellipsis)

@Composable
private fun Glyph(@DrawableRes id: Int, size: Dp, label: String? = null) = Icon(painterResource(id), label, Modifier.size(size), Color.White)

@Composable
private fun Icon64(@DrawableRes id: Int, size: Dp, label: String? = null) = Image(painterResource(id), label, Modifier.size(size))

// ---------- buscador de ciudades ----------
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchSheet(
    following: Boolean, onDismiss: () -> Unit, onSearch: suspend (String) -> List<Pair<Place, String>>,
    onUseLocation: () -> Unit, onPick: (Place) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Pair<Place, String>>>(emptyList()) }
    var note by remember { mutableStateOf<String?>(null) }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(query) {
        note = null
        if (query.trim().length < 2) { results = emptyList(); return@LaunchedEffect }
        delay(350)
        try {
            results = onSearch(query)
            if (results.isEmpty()) note = "No encontré «${query.trim()}»."
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            results = emptyList()
            note = (e as? UserError)?.message ?: "No se pudo buscar. Intenta de nuevo."
        }
    }
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(true), containerColor = Color(0xFF1B2A4A), contentColor = Color.White) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(.85f).padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(18.dp),
                placeholder = { Text("Buscar ciudad") }, leadingIcon = { Glyph(R.drawable.ic_search, 22.dp) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
            )
            LazyColumn {
                item {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onUseLocation).heightIn(min = 56.dp).padding(8.dp),
                        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                    ) {
                        Glyph(R.drawable.ic_pin, 22.dp)
                        T("Mi ubicación", 17.sp)
                        if (following) T("En uso", 13.sp, Soft)
                    }
                }
                note?.let { item { Box(Modifier.padding(8.dp)) { T(it, 15.sp, Soft, lines = 3) } } }
                items(results) { (p, where) ->
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { onPick(p) }.heightIn(min = 56.dp).padding(8.dp),
                        Arrangement.Center,
                    ) {
                        T(p.name, 17.sp)
                        if (where.isNotEmpty()) T(where, 14.sp, Soft)
                    }
                }
            }
        }
    }
}

// ---------- cielo animado ----------
private class Dot(r: Random) {
    val x = r.nextFloat(); val y = r.nextFloat(); val k = .5f + r.nextFloat() * .5f; val phase = r.nextFloat()
}

@Composable
private fun SkyBackground(sky: Sky, day: Boolean) {
    val (a, b) = sky.colors(day)
    val top by animateColorAsState(Color(a), tween(900), label = "cielo")
    val bottom by animateColorAsState(Color(b), tween(900), label = "cielo")
    val ctx = LocalContext.current
    // Respeta «quitar animaciones» del sistema.
    val animate = remember { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f }
    val moving = animate && (sky == Sky.RAIN || sky == Sky.THUNDER || sky == Sky.SNOW || (sky == Sky.CLEAR && !day))
    val dots = remember { Random(7).let { r -> List(90) { Dot(r) } } }
    var t by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(moving) {
        if (!moving) return@LaunchedEffect
        val start = withFrameNanos { it }
        while (true) withFrameNanos { t = (it - start) / 1e9f }
    }
    Canvas(Modifier.fillMaxSize()) {
        drawRect(Brush.verticalGradient(listOf(top, bottom)))
        when {
            sky == Sky.RAIN || sky == Sky.THUNDER -> dots.forEach { d ->
                val p = (d.y + t * d.k * 1.1f) % 1f
                val len = 18.dp.toPx() * d.k
                val o = Offset(d.x * size.width * 1.1f - p * len * 2, p * (size.height + len) - len)
                drawLine(Color.White.copy(alpha = .22f * d.k), o, Offset(o.x - len * .25f, o.y + len), 1.4.dp.toPx(), StrokeCap.Round)
            }
            sky == Sky.SNOW -> dots.forEach { d ->
                val p = (d.y + t * d.k * .07f) % 1f
                val sway = sin((t * .6f + d.phase * 6.28f).toDouble()).toFloat() * 10.dp.toPx()
                drawCircle(Color.White.copy(alpha = .5f * d.k), 2.6.dp.toPx() * d.k, Offset(d.x * size.width + sway, p * size.height))
            }
            sky == Sky.CLEAR && !day -> dots.forEach { d ->
                val tw = .55f + .45f * cos(t * d.k * 1.6 + d.phase * 2 * PI).toFloat()
                drawCircle(Color.White.copy(alpha = .75f * tw * (1 - d.y)), 1.3.dp.toPx() * d.k, Offset(d.x * size.width, d.y * size.height * .6f))
            }
            sky == Sky.CLEAR -> {
                val c = Offset(size.width * .82f, size.height * .16f)
                val r = size.width * .75f
                drawCircle(Brush.radialGradient(listOf(Color(0x59FFE9A8), Color.Transparent), c, r), r, c)
            }
        }
    }
}
