package app.imprimirlibre.doc

import app.imprimirlibre.model.AlignMode
import app.imprimirlibre.model.OrientationMode
import app.imprimirlibre.model.PrintSettings
import app.imprimirlibre.model.ScaleMode

/** Colocación de una página dentro de una hoja, en puntos lógicos (la hoja ya está orientada). */
class Placement(
    val page: Int,
    val cellL: Float, val cellT: Float, val cellR: Float, val cellB: Float,
    val scale: Float, val x: Float, val y: Float, val w: Float, val h: Float
)

class SheetPlan(
    val widthPt: Float,
    val heightPt: Float,
    val landscape: Boolean,
    val cols: Int,
    val rows: Int,
    val sheets: List<List<Placement>>
)

object SheetPlanner {
    /**
     * @param pages tamaños (pt) de las páginas ya seleccionadas y ordenadas, en el orden de impresión
     * @param indices índice de página de origen de cada una
     */
    fun plan(pages: List<Pair<Float, Float>>, indices: List<Int>, s: PrintSettings): SheetPlan {
        require(pages.size == indices.size)
        val n = s.perSheet.coerceAtLeast(1)
        val pw = minOf(s.paperWPt, s.paperHPt)
        val ph = maxOf(s.paperWPt, s.paperHPt)
        val margin = s.marginMm * 72f / 25.4f
        val gap = if (n > 1) 6f else 0f
        val first = pages.firstOrNull() ?: Pair(pw, ph)

        val orientations = when (s.orientation) {
            OrientationMode.PORTRAIT -> listOf(false)
            OrientationMode.LANDSCAPE -> listOf(true)
            OrientationMode.AUTO -> listOf(false, true)
        }
        var best: Triple<Boolean, Int, Int>? = null
        var bestScore = -1f
        for (land in orientations) {
            val sw = if (land) ph else pw
            val sh = if (land) pw else ph
            for ((c, r) in gridCandidates(n)) {
                val cw = (sw - 2 * margin - gap * (c - 1)) / c
                val ch = (sh - 2 * margin - gap * (r - 1)) / r
                if (cw <= 1f || ch <= 1f) continue
                val sc = minOf(cw / first.first, ch / first.second)
                if (sc > bestScore + 1e-4f) { bestScore = sc; best = Triple(land, c, r) }
            }
        }
        val (land, cols, rows) = best ?: Triple(false, 1, n)
        val sw = if (land) ph else pw
        val sh = if (land) pw else ph
        val cw = ((sw - 2 * margin - gap * (cols - 1)) / cols).coerceAtLeast(1f)
        val ch = ((sh - 2 * margin - gap * (rows - 1)) / rows).coerceAtLeast(1f)

        val sheets = ArrayList<List<Placement>>()
        var i = 0
        while (i < pages.size) {
            val list = ArrayList<Placement>()
            for (slot in 0 until n) {
                if (i >= pages.size) break
                val (w0, h0) = pages[i]
                val col = slot % cols
                val row = slot / cols
                val l = margin + col * (cw + gap)
                val t = margin + row * (ch + gap)
                val sc = when (s.scaleMode) {
                    ScaleMode.FIT -> minOf(cw / w0, ch / h0)
                    ScaleMode.FILL -> maxOf(cw / w0, ch / h0)
                    ScaleMode.ACTUAL -> 1f
                    ScaleMode.CUSTOM -> s.zoomPercent.coerceIn(5, 1000) / 100f
                }
                val w = w0 * sc
                val h = h0 * sc
                val x = if (s.align == AlignMode.CENTER) l + (cw - w) / 2f else l
                val y = if (s.align == AlignMode.CENTER) t + (ch - h) / 2f else t
                list.add(Placement(indices[i], l, t, l + cw, t + ch, sc, x, y, w, h))
                i++
            }
            sheets.add(list)
        }
        return SheetPlan(sw, sh, land, cols, rows, sheets)
    }

    private fun gridCandidates(n: Int): List<Pair<Int, Int>> {
        val out = ArrayList<Pair<Int, Int>>()
        for (c in 1..n) if (n % c == 0) out.add(Pair(c, n / c))
        // para 6 y similares también se admite rejilla más cuadrada con huecos (p.ej. 5 -> 3x2)
        if (out.size <= 2 && n > 3) {
            val c = Math.ceil(Math.sqrt(n.toDouble())).toInt()
            out.add(Pair(c, Math.ceil(n.toDouble() / c).toInt()))
            out.add(Pair(Math.ceil(n.toDouble() / c).toInt(), c))
        }
        return out
    }
}
