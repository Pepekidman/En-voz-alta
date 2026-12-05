@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
package app.pdflibre.ui

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.graphics.Path as AndroidPath
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.min

private const val INK = 0xFF0D2A6B.toInt()

@Composable
fun SignatureDialog(onSave: (Bitmap) -> Unit, onDismiss: () -> Unit) {
    val strokes = remember { mutableStateListOf<List<Offset>>() }
    var current by remember { mutableStateOf<List<Offset>>(emptyList()) }
    val strokeW = with(LocalDensity.current) { 3.dp.toPx() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Dibuja tu firma") },
        text = {
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .height(180.dp)
                    .background(Color.White)
                    .border(1.dp, Color.Gray)
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            down.consume()
                            val pts = mutableListOf(down.position)
                            current = pts.toList()
                            while (true) {
                                val ev = awaitPointerEvent()
                                val c = ev.changes.firstOrNull() ?: break
                                if (!c.pressed) break
                                for (h in c.historical) pts += h.position
                                pts += c.position
                                current = pts.toList()
                                c.consume()
                            }
                            strokes += pts.toList()
                            current = emptyList()
                        }
                    }
            ) {
                for (s in strokes + listOf(current)) {
                    if (s.size == 1) drawCircle(Color(INK), strokeW / 2, s[0])
                    else if (s.size > 1) {
                        val p = androidx.compose.ui.graphics.Path().apply {
                            moveTo(s[0].x, s[0].y); for (i in 1 until s.size) lineTo(s[i].x, s[i].y)
                        }
                        drawPath(p, Color(INK), style = Stroke(strokeW, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = strokes.isNotEmpty(), onClick = { onSave(renderSignature(strokes.toList(), strokeW)) }) { Text("Guardar") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { strokes.clear(); current = emptyList() }) { Text("Borrar") }
                TextButton(onClick = onDismiss) { Text("Cancelar") }
            }
        },
    )
}

/** Genera un PNG transparente recortado al contorno de la firma. */
private fun renderSignature(strokes: List<List<Offset>>, strokeW: Float): Bitmap {
    var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
    strokes.flatten().forEach {
        minX = min(minX, it.x); maxX = max(maxX, it.x); minY = min(minY, it.y); maxY = max(maxY, it.y)
    }
    val pad = strokeW * 2
    val w = (maxX - minX + 2 * pad).toInt().coerceAtLeast(8)
    val h = (maxY - minY + 2 * pad).toInt().coerceAtLeast(8)
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = AndroidCanvas(bmp)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = INK; style = Paint.Style.STROKE; strokeWidth = strokeW
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = INK; style = Paint.Style.FILL }
    for (s in strokes) {
        if (s.size == 1) { c.drawCircle(s[0].x - minX + pad, s[0].y - minY + pad, strokeW / 2, dot); continue }
        val p = AndroidPath()
        p.moveTo(s[0].x - minX + pad, s[0].y - minY + pad)
        for (i in 1 until s.size) p.lineTo(s[i].x - minX + pad, s[i].y - minY + pad)
        c.drawPath(p, paint)
    }
    return bmp
}
