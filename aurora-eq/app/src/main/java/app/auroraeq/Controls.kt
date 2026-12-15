package app.auroraeq

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

private val CapLight = Color(0xFFE2E6EF)
private val CapDark = Color(0xFF4B5162)
private val Groove = Color(0xFF04040B)

private fun dbText(v: Float) = when {
    v == 0f -> "0"
    v % 1f == 0f -> "%+d".format(v.toInt())
    else -> "%+.1f".format(v)
}

/**
 * Fader vertical tipo consola de mezcla.
 * Arrastre relativo (no salta al tocar), detente háptico en 0 dB, doble toque = 0 dB.
 */
@Composable
fun ConsoleFader(
    value: Float, range: Float, label: String,
    onStart: () -> Unit, onChange: (Float) -> Unit,
    modifier: Modifier = Modifier, height: Dp = 210.dp
) {
    val haptic = LocalHapticFeedback.current
    val cur by rememberUpdatedState(value)
    val change by rememberUpdatedState(onChange)
    val start by rememberUpdatedState(onStart)
    val color = when {
        value > 0f -> C.Cyan
        value < 0f -> C.Magenta
        else -> C.Muted
    }
    Column(modifier.semantics { contentDescription = "Banda $label Hz, ${dbText(value)} dB" }, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(dbText(value), color = color, fontSize = 10.sp, fontFamily = FontFamily.Monospace, maxLines = 1)
        Spacer(Modifier.height(4.dp))
        Canvas(
            Modifier.fillMaxWidth().height(height)
                .pointerInput(range) {
                    detectTapGestures(onDoubleTap = {
                        if (cur != 0f) { start(); change(0f); haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
                    })
                }
                .pointerInput(range) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val drag = awaitVerticalTouchSlopOrCancellation(down.id) { c, _ -> c.consume() } ?: return@awaitEachGesture
                        start()
                        val track = size.height - 34.dp.toPx()
                        var raw = cur
                        var shown = cur
                        verticalDrag(drag.id) { c ->
                            val dy = c.position.y - c.previousPosition.y
                            raw = (raw - dy / track * 2f * range).clampTo(-range, range)
                            val snapped = raw.snap(0.5f)
                            if (snapped != shown) {
                                if ((shown < 0f && snapped >= 0f) || (shown > 0f && snapped <= 0f) || snapped == range || snapped == -range)
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                shown = snapped
                                change(snapped)
                            }
                            c.consume()
                        }
                    }
                }
        ) {
            val capH = 34.dp.toPx()
            val capW = min(size.width * 0.78f, 30.dp.toPx())
            val top = capH / 2; val bottom = size.height - capH / 2
            val cx = size.width / 2
            fun y(g: Float) = top + (1f - (g.clampTo(-range, range) / range + 1f) / 2f) * (bottom - top)

            // escala
            val step = if (range <= 12f) 3f else 6f
            var d = -range
            while (d <= range + 0.01f) {
                val yy = y(d)
                val len = if (d == 0f) capW * 0.55f else capW * 0.3f
                val col = if (d == 0f) Color(0x99FFFFFF) else Color(0x33FFFFFF)
                drawLine(col, Offset(cx - 6f - len, yy), Offset(cx - 6f, yy), 2f)
                drawLine(col, Offset(cx + 6f, yy), Offset(cx + 6f + len, yy), 2f)
                d += step
            }
            // ranura
            val gw = 6.dp.toPx()
            drawRoundRect(Groove, Offset(cx - gw / 2, top), Size(gw, bottom - top), CornerRadius(gw / 2))
            drawRoundRect(Color(0x22FFFFFF), Offset(cx - gw / 2, top), Size(gw, bottom - top), CornerRadius(gw / 2), style = Stroke(1f))
            // nivel iluminado desde 0 dB
            val y0 = y(0f); val yv = y(value)
            if (value != 0f) drawLine(color, Offset(cx, y0), Offset(cx, yv), gw * 0.55f, StrokeCap.Round)
            // tapa del fader
            val capTop = yv - capH / 2
            drawRoundRect(Color(0x88000000), Offset(cx - capW / 2 + 2f, capTop + 4f), Size(capW, capH), CornerRadius(5.dp.toPx()))
            drawRoundRect(
                Brush.verticalGradient(listOf(CapLight, Color(0xFF9AA1B2), CapDark, Color(0xFF8C93A5)), startY = capTop, endY = capTop + capH),
                Offset(cx - capW / 2, capTop), Size(capW, capH), CornerRadius(5.dp.toPx())
            )
            for (k in listOf(-0.32f, -0.18f, 0.18f, 0.32f)) {
                val yy = yv + k * capH
                drawLine(Color(0x66000000), Offset(cx - capW * 0.36f, yy), Offset(cx + capW * 0.36f, yy), 1.5f)
            }
            drawLine(if (value == 0f) Color.White else color, Offset(cx - capW / 2 + 3f, yv), Offset(cx + capW / 2 - 3f, yv), 3f)
        }
        Spacer(Modifier.height(4.dp))
        Text(label, color = C.Muted, fontSize = 9.sp, maxLines = 1, textAlign = TextAlign.Center)
    }
}

/**
 * Perilla giratoria tipo consola. Arrastrar arriba/abajo para girar; doble toque = valor por defecto.
 * `bipolar` dibuja el arco desde el centro (para preamp y balance).
 */
@Composable
fun ConsoleKnob(
    label: String, valueText: String, value: Float, min: Float, max: Float, default: Float,
    onStart: () -> Unit, onChange: (Float) -> Unit,
    modifier: Modifier = Modifier, bipolar: Boolean = false, step: Float = 1f, size: Dp = 54.dp
) {
    val haptic = LocalHapticFeedback.current
    val cur by rememberUpdatedState(value)
    val change by rememberUpdatedState(onChange)
    val start by rememberUpdatedState(onStart)
    Column(modifier.semantics { contentDescription = "$label $valueText" }, horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(
            Modifier.size(size)
                .pointerInput(min, max) {
                    detectTapGestures(onDoubleTap = {
                        if (cur != default) { start(); change(default); haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
                    })
                }
                .pointerInput(min, max) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val drag = awaitVerticalTouchSlopOrCancellation(down.id) { c, _ -> c.consume() } ?: return@awaitEachGesture
                        start()
                        val travel = 160.dp.toPx()
                        var raw = cur
                        var shown = cur
                        verticalDrag(drag.id) { c ->
                            raw = (raw - (c.position.y - c.previousPosition.y) / travel * (max - min)).clampTo(min, max)
                            val s = raw.snap(step)
                            if (s != shown) {
                                if (s == default || s == min || s == max) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                shown = s; change(s)
                            }
                            c.consume()
                        }
                    }
                }
        ) {
            val r = this.size.minDimension / 2
            val c = center
            val sweep = 270f
            val startAngle = 135f
            val frac = ((value - min) / (max - min)).clampTo(0f, 1f)
            val arcR = r - 3.dp.toPx()
            val tl = Offset(c.x - arcR, c.y - arcR); val sz = Size(arcR * 2, arcR * 2)
            drawArc(Color(0x33FFFFFF), startAngle, sweep, false, tl, sz, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round))
            val from = if (bipolar) ((default - min) / (max - min)) else 0f
            val a0 = startAngle + sweep * kotlin.math.min(from, frac)
            val a1 = sweep * kotlin.math.abs(frac - from)
            if (a1 > 0.5f) drawArc(C.accent, a0, a1, false, tl, sz, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round))
            // cuerpo
            val bodyR = r - 9.dp.toPx()
            drawCircle(Color(0x99000000), bodyR, c + Offset(2f, 4f))
            drawCircle(Brush.radialGradient(listOf(Color(0xFF6B7286), Color(0xFF2A2E3A)), center = c - Offset(bodyR * 0.3f, bodyR * 0.4f), radius = bodyR * 1.6f), bodyR, c)
            drawCircle(Color(0x33FFFFFF), bodyR, c, style = Stroke(1f))
            // indicador
            val ang = Math.toRadians((startAngle + sweep * frac).toDouble())
            val p1 = c + Offset((cos(ang) * bodyR * 0.35f).toFloat(), (sin(ang) * bodyR * 0.35f).toFloat())
            val p2 = c + Offset((cos(ang) * bodyR * 0.88f).toFloat(), (sin(ang) * bodyR * 0.88f).toFloat())
            drawLine(if (value == default) Color.White else C.Cyan, p1, p2, 3.dp.toPx(), StrokeCap.Round)
        }
        Text(valueText, color = if (value == default) C.Muted else C.Cyan, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Text(label, color = C.Muted, fontSize = 10.sp, maxLines = 1, textAlign = TextAlign.Center)
    }
}
