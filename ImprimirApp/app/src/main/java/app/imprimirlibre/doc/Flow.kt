package app.imprimirlibre.doc

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextPaint as TP
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.text.style.LeadingMarginSpan
import android.text.style.MetricAffectingSpan
import android.text.style.StrikethroughSpan
import android.text.style.SubscriptSpan
import android.text.style.SuperscriptSpan
import android.text.style.UnderlineSpan

/** Modelo simple de documento "fluido" (Word / texto) y su paginador. */
class RunStyle(
    val bold: Boolean = false, val italic: Boolean = false, val underline: Boolean = false,
    val strike: Boolean = false, val sizePt: Float = 11f, val color: Int = Color.BLACK,
    val family: Int = 0, val vertAlign: Int = 0 // family: 0 sans, 1 serif, 2 mono; vertAlign: 1 sup, -1 sub
)

sealed class Inline {
    class Text(val text: String, val style: RunStyle) : Inline()
    class Image(val bytes: ByteArray, val widthPt: Float, val heightPt: Float) : Inline()
    object PageBreak : Inline()
}

class Para(
    val inlines: List<Inline>,
    val align: Int = 0, // 0 izq, 1 centro, 2 der, 3 justificado
    val before: Float = 0f, val after: Float = 0f,
    val indentLeft: Float = 0f, val indentRight: Float = 0f, val firstLine: Float = 0f, val hanging: Float = 0f,
    val lineMult: Float = 1f,
    val prefix: String? = null,
    val prefixStyle: RunStyle = RunStyle(),
    val pageBreakBefore: Boolean = false
)

class Cell(val paras: List<Para>, val span: Int = 1)
class Table(val grid: List<Float>, val rows: List<List<Cell>>, val borders: Boolean) 

sealed class Block {
    class P(val para: Para) : Block()
    class T(val table: Table) : Block()
}

class FlowDoc(
    val pageW: Float, val pageH: Float,
    val marginL: Float, val marginT: Float, val marginR: Float, val marginB: Float,
    val blocks: List<Block>
)

private class FontSpan(private val tf: Typeface) : MetricAffectingSpan() {
    override fun updateDrawState(tp: TP) { tp.typeface = tf }
    override fun updateMeasureState(tp: TP) { tp.typeface = tf }
}

/** Factor interno de maquetación: se mide a Q× y se dibuja con escala 1/Q para mayor precisión. */
private const val Q = 4f

private sealed class Op {
    class Text(val layout: StaticLayout, val x: Float, val y: Float, val fromLine: Int, val toLine: Int) : Op()
    class Img(val bmp: Bitmap, val rect: RectF) : Op()
    class Line(val x1: Float, val y1: Float, val x2: Float, val y2: Float) : Op()
}

class FlowSource(private val doc: FlowDoc) : DocSource {
    private val pages = ArrayList<ArrayList<Op>>()
    private val bitmaps = ArrayList<Bitmap>()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val linePaint = Paint().apply { color = Color.BLACK; style = Paint.Style.STROKE; strokeWidth = 0.5f; isAntiAlias = true }

    private val contentW = doc.pageW - doc.marginL - doc.marginR
    private val top = doc.marginT
    private val bottom = doc.pageH - doc.marginB
    private var y = top

    init {
        pages.add(ArrayList())
        for (b in doc.blocks) when (b) {
            is Block.P -> addPara(b.para, doc.marginL, contentW, true)
            is Block.T -> addTable(b.table)
        }
    }

    override val pageCount get() = pages.size
    override fun pageSize(index: Int) = Pair(doc.pageW, doc.pageH)

    private fun newPage() { pages.add(ArrayList()); y = top }
    private val ops get() = pages.last()

    private fun font(s: RunStyle): Typeface {
        val base = when (s.family) { 1 -> Typeface.SERIF; 2 -> Typeface.MONOSPACE; else -> Typeface.SANS_SERIF }
        val st = when { s.bold && s.italic -> Typeface.BOLD_ITALIC; s.bold -> Typeface.BOLD; s.italic -> Typeface.ITALIC; else -> Typeface.NORMAL }
        return Typeface.create(base, st)
    }

    private fun build(text: CharSequence, width: Float, p: Para, defaultSize: Float): StaticLayout {
        val paintT = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { textSize = defaultSize * Q; color = Color.BLACK }
        val w = (width * Q).toInt().coerceAtLeast(8)
        val b = StaticLayout.Builder.obtain(text, 0, text.length, paintT, w)
            .setAlignment(when (p.align) { 1 -> Layout.Alignment.ALIGN_CENTER; 2 -> Layout.Alignment.ALIGN_OPPOSITE; else -> Layout.Alignment.ALIGN_NORMAL })
            .setLineSpacing(0f, p.lineMult)
            .setIncludePad(false)
        if (p.align == 3) b.setJustificationMode(Layout.JUSTIFICATION_MODE_INTER_WORD)
        return b.build()
    }

    private fun toSpannable(p: Para, texts: List<Inline.Text>): Pair<SpannableStringBuilder, Float> {
        val sb = SpannableStringBuilder()
        var first: Float? = null
        if (p.prefix != null) {
            val s = p.prefix + " "
            val st = p.prefixStyle
            sb.append(s)
            applyStyle(sb, 0, s.length, st)
            first = st.sizePt
        }
        for (t in texts) {
            val start = sb.length
            sb.append(t.text)
            if (sb.length > start) applyStyle(sb, start, sb.length, t.style)
            if (first == null) first = t.style.sizePt
        }
        val hang = if (p.hanging > 0f) p.hanging else p.firstLine
        if (sb.isEmpty()) {
            // nada que sangrar
        } else if (hang > 0f && p.prefix != null) {
            // sangría francesa para el texto que sigue al marcador de lista
            sb.setSpan(LeadingMarginSpan.Standard(0, (hang * Q).toInt()), 0, sb.length, Spanned.SPAN_INCLUSIVE_INCLUSIVE)
        } else if (p.firstLine > 0f) {
            sb.setSpan(LeadingMarginSpan.Standard((p.firstLine * Q).toInt(), 0), 0, sb.length, Spanned.SPAN_INCLUSIVE_INCLUSIVE)
        }
        return Pair(sb, first ?: 11f)
    }

    private fun applyStyle(sb: SpannableStringBuilder, s: Int, e: Int, st: RunStyle) {
        val f = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        sb.setSpan(FontSpan(font(st)), s, e, f)
        val size = if (st.vertAlign != 0) st.sizePt * 0.7f else st.sizePt
        sb.setSpan(AbsoluteSizeSpan((size * Q).toInt().coerceAtLeast(1), false), s, e, f)
        sb.setSpan(ForegroundColorSpan(st.color or (0xFF shl 24)), s, e, f)
        if (st.underline) sb.setSpan(UnderlineSpan(), s, e, f)
        if (st.strike) sb.setSpan(StrikethroughSpan(), s, e, f)
        if (st.vertAlign > 0) sb.setSpan(SuperscriptSpan(), s, e, f)
        if (st.vertAlign < 0) sb.setSpan(SubscriptSpan(), s, e, f)
    }

    private fun addPara(p: Para, x0: Float, width: Float, topLevel: Boolean) {
        if (p.pageBreakBefore && ops.isNotEmpty()) newPage()
        var pending = ArrayList<Inline.Text>()
        var firstPart = true
        fun flush(last: Boolean) {
            if (pending.isEmpty() && !(firstPart && last)) return
            val (sb, size) = toSpannable(if (firstPart) p else Para(emptyList(), p.align, 0f, 0f, p.indentLeft, p.indentRight, 0f, 0f, p.lineMult), pending)
            val text: CharSequence = if (sb.isEmpty()) " " else sb
            val w = width - p.indentLeft - p.indentRight
            val layout = build(text, w.coerceAtLeast(10f), p, size)
            val before = if (firstPart && y > top) p.before else 0f
            y += before
            placeLayout(layout, x0 + p.indentLeft)
            if (last) y += p.after
            firstPart = false
            pending = ArrayList()
        }
        for (i in p.inlines) when (i) {
            is Inline.Text -> pending.add(i)
            is Inline.PageBreak -> { flush(false); newPage() }
            is Inline.Image -> { flush(false); placeImage(i, x0 + p.indentLeft, width - p.indentLeft, p.align) }
        }
        flush(true)
    }

    private fun placeLayout(layout: StaticLayout, x: Float) {
        var line = 0
        val n = layout.lineCount
        while (line < n) {
            var end = line
            val startTop = layout.getLineTop(line) / Q
            while (end < n && y + (layout.getLineBottom(end) / Q - startTop) <= bottom + 0.5f) end++
            if (end == line) {
                if (y > top + 1f) { newPage(); continue }
                end = line + 1 // línea más alta que la página: se dibuja igualmente
            }
            ops.add(Op.Text(layout, x, y - startTop, line, end))
            y += layout.getLineBottom(end - 1) / Q - startTop
            line = end
            if (line < n) newPage()
        }
    }

    private fun placeImage(img: Inline.Image, x0: Float, width: Float, align: Int) {
        val bmp = decode(img.bytes) ?: return
        var w = if (img.widthPt > 0) img.widthPt else bmp.width * 0.75f
        var h = if (img.heightPt > 0) img.heightPt else bmp.height * 0.75f
        val maxH = bottom - top
        val k = minOf(1f, width / w, maxH / h)
        w *= k; h *= k
        if (y + h > bottom && y > top + 1f) newPage()
        val x = when (align) { 1 -> x0 + (width - w) / 2; 2 -> x0 + width - w; else -> x0 }
        ops.add(Op.Img(bmp, RectF(x, y, x + w, y + h)))
        y += h + 4f
    }

    private fun decode(bytes: ByteArray): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        var s = 1
        while (o.outWidth / (s * 2) >= 1800) s *= 2
        val b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = s })
        if (b != null) bitmaps.add(b)
        return b
    }

    private fun addTable(t: Table) {
        val ncols = t.grid.size.coerceAtLeast(1)
        val sum = t.grid.sum().takeIf { it > 0f } ?: contentW
        val scale = if (sum > contentW) contentW / sum else 1f
        val cols = if (t.grid.isEmpty()) List(ncols) { contentW / ncols } else t.grid.map { it * scale }
        val pad = 4f
        for (row in t.rows) {
            var ci = 0
            class Laid(val x: Float, val w: Float, val layouts: List<Pair<StaticLayout, Float>>, val height: Float)
            val laid = ArrayList<Laid>()
            var x = doc.marginL
            for (cell in row) {
                val span = cell.span.coerceAtLeast(1)
                val w = (ci until minOf(ci + span, cols.size)).sumOf { cols[it].toDouble() }.toFloat().takeIf { it > 0f } ?: cols.last()
                val layouts = ArrayList<Pair<StaticLayout, Float>>()
                var h = pad * 2
                for (p in cell.paras) {
                    val (sb, size) = toSpannable(p, p.inlines.filterIsInstance<Inline.Text>())
                    val l = build(if (sb.isEmpty()) " " else sb, w - pad * 2 - p.indentLeft, p, size)
                    layouts.add(Pair(l, p.indentLeft))
                    h += l.height / Q + p.after
                }
                laid.add(Laid(x, w, layouts, h))
                x += w
                ci += span
            }
            val rowH = laid.maxOfOrNull { it.height } ?: (pad * 2 + 12f)
            if (y + rowH > bottom && y > top + 1f) newPage()
            val y0 = y
            for (c in laid) {
                var cy = y0 + pad
                for ((l, ind) in c.layouts) {
                    ops.add(Op.Text(l, c.x + pad + ind, cy, 0, l.lineCount))
                    cy += l.height / Q
                }
                if (t.borders) {
                    ops.add(Op.Line(c.x, y0, c.x + c.w, y0))
                    ops.add(Op.Line(c.x, y0 + rowH, c.x + c.w, y0 + rowH))
                    ops.add(Op.Line(c.x, y0, c.x, y0 + rowH))
                    ops.add(Op.Line(c.x + c.w, y0, c.x + c.w, y0 + rowH))
                }
            }
            y += rowH
        }
        y += 6f
    }

    override fun drawPage(index: Int, canvas: Canvas, pxPerPt: Float) {
        for (op in pages[index]) when (op) {
            is Op.Text -> {
                canvas.save()
                val l = op.layout
                val t = l.getLineTop(op.fromLine) / Q
                val b = l.getLineBottom(op.toLine - 1) / Q
                canvas.translate(op.x, op.y)
                canvas.clipRect(0f, t, contentW + doc.marginL + 2f, b)
                canvas.scale(1f / Q, 1f / Q)
                l.draw(canvas)
                canvas.restore()
            }
            is Op.Img -> canvas.drawBitmap(op.bmp, null, op.rect, paint)
            is Op.Line -> canvas.drawLine(op.x1, op.y1, op.x2, op.y2, linePaint)
        }
    }

    override fun close() { bitmaps.forEach { it.recycle() }; bitmaps.clear() }

    companion object {
        /** Texto plano -> documento A4 con márgenes de 2 cm. */
        fun fromText(text: String): FlowSource {
            val st = RunStyle(sizePt = 11f, family = 2)
            val paras = text.replace("\r\n", "\n").replace('\r', '\n').split('\n').map {
                Block.P(Para(listOf(Inline.Text(it.replace("\t", "    "), st))))
            }
            return FlowSource(FlowDoc(595f, 842f, 57f, 57f, 57f, 57f, paras))
        }
    }
}
