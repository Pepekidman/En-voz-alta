package app.pdflibre.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import app.pdflibre.Annot
import app.pdflibre.ImageAnnot
import app.pdflibre.InkAnnot
import app.pdflibre.PdfEngine
import app.pdflibre.TextAnnot
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

fun newTextPaint(): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.SANS_SERIF }

/** Rectángulo (en píxeles de la página mostrada) que ocupa una anotación. */
fun annotBounds(a: Annot, pw: Float, ph: Float, paint: Paint): Rect = when (a) {
    is TextAnnot -> {
        val fs = a.size * pw
        paint.textSize = fs
        val lines = a.text.split("\n")
        val w = lines.maxOf { paint.measureText(it) }.coerceAtLeast(fs)
        val x = a.pos.x * pw
        val y = a.pos.y * ph
        Rect(x, y, x + w, y + lines.size * fs * PdfEngine.LINE_HEIGHT)
    }
    is ImageAnnot -> {
        val w = a.w * pw
        val h = w * a.bitmap.height / a.bitmap.width
        Rect(a.pos.x * pw, a.pos.y * ph, a.pos.x * pw + w, a.pos.y * ph + h)
    }
    is InkAnnot -> {
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        for (p in a.points) {
            minX = min(minX, p.x * pw); maxX = max(maxX, p.x * pw)
            minY = min(minY, p.y * ph); maxY = max(maxY, p.y * ph)
        }
        val r = a.width * pw / 2
        Rect(minX - r, minY - r, maxX + r, maxY + r)
    }
}

private fun distToSegment(p: Offset, a: Offset, b: Offset): Float {
    val dx = b.x - a.x
    val dy = b.y - a.y
    val len2 = dx * dx + dy * dy
    if (len2 == 0f) return hypot(p.x - a.x, p.y - a.y)
    val t = (((p.x - a.x) * dx + (p.y - a.y) * dy) / len2).coerceIn(0f, 1f)
    return hypot(p.x - (a.x + t * dx), p.y - (a.y + t * dy))
}

/** ¿La anotación está bajo el punto [p] (en píxeles)? */
fun annotHit(a: Annot, p: Offset, pw: Float, ph: Float, paint: Paint, slop: Float): Boolean = when (a) {
    is InkAnnot -> {
        val r = a.width * pw / 2 + slop
        val pts = a.points.map { Offset(it.x * pw, it.y * ph) }
        if (pts.size == 1) hypot(p.x - pts[0].x, p.y - pts[0].y) <= r
        else (0 until pts.size - 1).any { distToSegment(p, pts[it], pts[it + 1]) <= r }
    }
    else -> annotBounds(a, pw, ph, paint).inflate(slop / 2).contains(p)
}

fun DrawScope.drawInkStroke(points: List<Offset>, color: Color, widthPx: Float, highlight: Boolean) {
    if (points.isEmpty()) return
    val c = if (highlight) color.copy(alpha = 0.35f) else color
    if (points.size == 1) {
        drawCircle(c, radius = widthPx / 2, center = points[0])
        return
    }
    val path = Path().apply {
        moveTo(points[0].x, points[0].y)
        for (i in 1 until points.size) lineTo(points[i].x, points[i].y)
    }
    drawPath(
        path, c,
        style = Stroke(width = widthPx, cap = if (highlight) StrokeCap.Butt else StrokeCap.Round, join = StrokeJoin.Round),
    )
}

fun DrawScope.drawAnnot(a: Annot, pw: Float, ph: Float, paint: Paint) {
    when (a) {
        is InkAnnot -> drawInkStroke(a.points.map { Offset(it.x * pw, it.y * ph) }, Color(a.color), a.width * pw, a.highlight)
        is TextAnnot -> {
            val fs = a.size * pw
            paint.textSize = fs
            paint.color = a.color
            val x = a.pos.x * pw
            val y = a.pos.y * ph
            drawIntoCanvas { c ->
                a.text.split("\n").forEachIndexed { i, line ->
                    c.nativeCanvas.drawText(line, x, y + fs * PdfEngine.BASELINE + i * fs * PdfEngine.LINE_HEIGHT, paint)
                }
            }
        }
        is ImageAnnot -> {
            val r = annotBounds(a, pw, ph, paint)
            drawImage(
                a.bitmap.asImageBitmap(),
                srcOffset = IntOffset.Zero,
                srcSize = IntSize(a.bitmap.width, a.bitmap.height),
                dstOffset = IntOffset(r.left.toInt(), r.top.toInt()),
                dstSize = IntSize(r.width.toInt().coerceAtLeast(1), r.height.toInt().coerceAtLeast(1)),
            )
        }
    }
}
