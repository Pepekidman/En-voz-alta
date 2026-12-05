package app.imprimirlibre.print

import android.content.Context
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import app.imprimirlibre.doc.DocSource
import app.imprimirlibre.doc.SheetRenderer
import app.imprimirlibre.model.OrientationMode
import app.imprimirlibre.model.PrintSettings
import java.io.FileOutputStream

/** Respaldo: usa el diálogo de impresión de Android (USB, Bluetooth, Wi‑Fi Direct, plugins del fabricante…). */
object SystemPrint {
    fun start(ctx: Context, name: String, source: DocSource, base: PrintSettings) {
        val pm = ctx.getSystemService(Context.PRINT_SERVICE) as PrintManager
        pm.print(name, Adapter(name, source, base), null)
    }

    private class Adapter(val name: String, val source: DocSource, val base: PrintSettings) : PrintDocumentAdapter() {
        private var renderer: SheetRenderer? = null

        override fun onLayout(
            old: PrintAttributes?, new: PrintAttributes, cancel: CancellationSignal?,
            cb: LayoutResultCallback, extras: Bundle?
        ) {
            if (cancel?.isCanceled == true) { cb.onLayoutCancelled(); return }
            val ms = new.mediaSize
            val s = if (ms != null) {
                val w = ms.widthMils / 1000f * 72f
                val h = ms.heightMils / 1000f * 72f
                base.copy(
                    customPaperPt = Pair(minOf(w, h), maxOf(w, h)),
                    orientation = if (w > h) OrientationMode.LANDSCAPE else OrientationMode.PORTRAIT,
                    // copias y dúplex los gestiona el propio diálogo del sistema
                    copies = 1
                )
            } else base
            try {
                val r = SheetRenderer(source, s)
                renderer = r
                cb.onLayoutFinished(
                    PrintDocumentInfo.Builder(name).setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                        .setPageCount(r.sheetCount).build(),
                    old == null || old.mediaSize != new.mediaSize
                )
            } catch (e: Exception) {
                cb.onLayoutFailed(e.message)
            }
        }

        override fun onWrite(
            pages: Array<out PageRange>, dest: ParcelFileDescriptor, cancel: CancellationSignal?, cb: WriteResultCallback
        ) {
            val r = renderer ?: run { cb.onWriteFailed("Sin maquetación"); return }
            val doc = PdfDocument()
            try {
                val all = pages.any { it == PageRange.ALL_PAGES }
                for (i in 0 until r.sheetCount) {
                    if (cancel?.isCanceled == true) { cb.onWriteCancelled(); return }
                    if (!all && pages.none { i >= it.start && i <= it.end }) continue
                    val wPt = if (r.plan.landscape) r.paperHPt else r.paperWPt
                    val hPt = if (r.plan.landscape) r.paperWPt else r.paperHPt
                    val page = doc.startPage(PdfDocument.PageInfo.Builder(Math.round(wPt), Math.round(hPt), i + 1).create())
                    r.drawSheet(page.canvas, i, 300f / 72f)
                    doc.finishPage(page)
                }
                FileOutputStream(dest.fileDescriptor).use { doc.writeTo(it) }
                cb.onWriteFinished(if (all) arrayOf(PageRange.ALL_PAGES) else arrayOf(*pages))
            } catch (e: Exception) {
                cb.onWriteFailed(e.message)
            } finally {
                doc.close()
            }
        }
    }
}
