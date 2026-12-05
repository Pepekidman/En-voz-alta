package app.imprimirlibre.doc

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import app.imprimirlibre.model.PageRange
import app.imprimirlibre.model.PrintSettings

/** Aplica ajustes (rango, zoom, hojas, orientación…) a un [DocSource] y dibuja cada hoja. */
class SheetRenderer(val source: DocSource, val settings: PrintSettings) {
    val plan: SheetPlan
    val selected: List<Int>

    init {
        var idx = PageRange.parse(settings.rangeText, source.pageCount)
        if (settings.reverse) idx = idx.reversed()
        selected = idx
        plan = SheetPlanner.plan(idx.map { source.pageSize(it) }, idx, settings)
    }

    val sheetCount get() = plan.sheets.size

    /** Tamaño físico de papel (siempre vertical), en puntos. */
    val paperWPt get() = minOf(settings.paperWPt, settings.paperHPt)
    val paperHPt get() = maxOf(settings.paperWPt, settings.paperHPt)

    private val borderPaint = Paint().apply { color = Color.BLACK; style = Paint.Style.STROKE; strokeWidth = 0.6f; isAntiAlias = true }

    /** Dibuja la hoja en el lienzo, cuya matriz actual debe mapear puntos lógicos de hoja a píxeles. */
    fun drawSheet(canvas: Canvas, sheet: Int, pxPerPt: Float) {
        for (pl in plan.sheets[sheet]) {
            canvas.save()
            canvas.clipRect(pl.cellL, pl.cellT, pl.cellR, pl.cellB)
            canvas.translate(pl.x, pl.y)
            canvas.scale(pl.scale, pl.scale)
            try {
                source.drawPage(pl.page, canvas, pxPerPt * pl.scale)
            } catch (e: Exception) {
                // una página defectuosa no debe impedir imprimir el resto
            }
            canvas.restore()
            if (settings.border) canvas.drawRect(pl.x, pl.y, pl.x + pl.w, pl.y + pl.h, borderPaint)
        }
    }

    fun pxWidth(dpi: Int, physical: Boolean): Int =
        Math.round((if (physical || !plan.landscape) paperWPt else paperHPt) * dpi / 72f)

    fun pxHeight(dpi: Int, physical: Boolean): Int =
        Math.round((if (physical || !plan.landscape) paperHPt else paperWPt) * dpi / 72f)

    /**
     * @param physical true: bitmap siempre vertical (hoja horizontal girada 90°), como espera la impresora.
     *                 false: orientación lógica (vista previa, impresión del sistema).
     * @param bandTop,bandH franja vertical a generar (en píxeles); por defecto toda la hoja.
     */
    fun render(sheet: Int, dpi: Int, physical: Boolean, bandTop: Int = 0, bandH: Int = -1): Bitmap {
        val w = pxWidth(dpi, physical)
        val fullH = pxHeight(dpi, physical)
        val h = if (bandH < 0) fullH else minOf(bandH, fullH - bandTop)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.WHITE)
        val c = Canvas(bmp)
        val k = dpi / 72f
        val m = Matrix()
        if (physical && plan.landscape) {
            m.setValues(floatArrayOf(0f, -k, w.toFloat(), k, 0f, 0f, 0f, 0f, 1f))
        } else {
            m.setScale(k, k)
        }
        m.postTranslate(0f, -bandTop.toFloat())
        c.setMatrix(m)
        drawSheet(c, sheet, k)
        return bmp
    }
}
