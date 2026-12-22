package app.imprimirlibre.print

import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.PdfDocument
import app.imprimirlibre.doc.SheetRenderer
import app.imprimirlibre.ipp.IppClient
import app.imprimirlibre.ipp.IppOp
import app.imprimirlibre.ipp.IppRequest
import app.imprimirlibre.ipp.IppTag
import app.imprimirlibre.ipp.Printer
import app.imprimirlibre.ipp.PrinterCaps
import app.imprimirlibre.ipp.PwgRasterWriter
import app.imprimirlibre.ipp.UrfRasterWriter
import app.imprimirlibre.model.DuplexMode
import app.imprimirlibre.model.PrintSettings
import java.io.BufferedOutputStream
import java.io.File

/** Genera el documento (PWG Raster, PDF o JPEG según lo que soporte la impresora) y lo envía por IPP. */
object PrintJob {
    class Result(val ok: Boolean, val message: String)

    fun run(
        ctx: Context,
        printer: Printer,
        caps: PrinterCaps?,
        renderer: SheetRenderer,
        s: PrintSettings,
        jobName: String,
        progress: (String, Float) -> Unit
    ): Result {
        val sheets = renderer.sheetCount
        if (sheets == 0) return Result(false, "No hay páginas para imprimir")
        val spool = File(ctx.cacheDir, "job.spool")
        // Orden de intento; si la impresora acepta el trabajo pero lo aborta, se prueba el siguiente formato.
        val chain = ArrayList<String>()
        if (caps == null) { chain.add("image/pwg-raster"); chain.add("image/urf"); chain.add("application/pdf"); chain.add("image/jpeg") }
        else {
            if (caps.supportsPdf) chain.add("application/pdf")
            if (caps.supportsPwg) chain.add("image/pwg-raster")
            if (caps.supportsUrf) chain.add("image/urf")
            if (caps.supportsJpeg) chain.add("image/jpeg")
            if (chain.isEmpty()) { chain.add("image/pwg-raster"); chain.add("image/urf"); chain.add("application/pdf") }
        }
        val errors = ArrayList<String>()
        try {
            for (fmt in chain) {
                val label = when (fmt) { "application/pdf" -> "PDF"; "image/pwg-raster" -> "PWG"; "image/urf" -> "URF"; else -> "JPEG" }
                try {
                    var last = Result(true, "")
                    if (fmt == "image/jpeg") {
                        for (i in 0 until sheets) {
                            last = sendOne(ctx, printer, caps, renderer, s, jobName, fmt, spool, progress, i, sheets)
                            if (!last.ok) break
                        }
                    } else last = sendOne(ctx, printer, caps, renderer, s, jobName, fmt, spool, progress)
                    if (last.ok) return last
                    errors.add("$label: ${last.message}")
                } catch (e: Exception) {
                    errors.add("$label: ${e.message ?: e.javaClass.simpleName}")
                }
            }
            return Result(false, "La impresora no aceptó el trabajo. " + errors.joinToString(" | ") +
                (caps?.let { " · Formatos de la impresora: ${it.formats.joinToString().ifEmpty { "(no informa)" }}" } ?: ""))
        } finally {
            spool.delete()
        }
    }

    private fun sendOne(
        ctx: Context, printer: Printer, caps: PrinterCaps?, r: SheetRenderer, s: PrintSettings,
        jobName: String, format: String, spool: File, progress: (String, Float) -> Unit,
        onlySheet: Int = -1, jpegTotal: Int = 0
    ): Result {
        val total = r.sheetCount
        when (format) {
            "image/pwg-raster" -> writePwg(r, s, caps, spool, progress, false)
            "image/urf" -> writePwg(r, s, caps, spool, progress, true)
            "application/pdf" -> writePdf(r, spool, progress)
            else -> writeJpeg(r, onlySheet, spool)
        }
        progress("Enviando a ${printer.name}…", 0f)
        val header = jobHeader(printer, caps, s, format, if (onlySheet >= 0) "$jobName (${onlySheet + 1}/$jpegTotal)" else jobName)
        val resp = IppClient.sendJob(printer, header, spool) { progress("Enviando a ${printer.name}…", it) }
        if (!resp.ok) return Result(false, "rechazado ${resp.describeStatus()}")
        val jobId = resp.attrs(IppTag.JOB)["job-id"]?.firstOrNull() as? Int
        if (jobId != null) {
            // Esperar hasta ver que la impresora lo procesa o lo aborta (hasta ~90 s).
            val end = System.currentTimeMillis() + 90_000
            while (System.currentTimeMillis() < end) {
                val st = IppClient.jobState(printer, jobId) ?: break
                when (st.first) {
                    8, 7 -> return Result(false, "la impresora ${if (st.first == 8) "abortó" else "canceló"} el trabajo (${st.second.ifEmpty { "sin motivo" }})")
                    9 -> break
                    6 -> return Result(false, "trabajo detenido (${st.second})")
                }
                progress("La impresora está procesando…", 1f)
                Thread.sleep(1500)
            }
        }
        return Result(true, "Enviado a ${printer.name}" + (jobId?.let { " (trabajo $it)" } ?: "") + " · $total hoja(s)")
    }

    fun jobHeader(printer: Printer, caps: PrinterCaps?, s: PrintSettings, format: String, jobName: String): ByteArray {
        val req = IppRequest(IppOp.PRINT_JOB, 1).standardHeader(printer.ippUri)
        req.name("requesting-user-name", "imprimir-libre")
        req.name("job-name", jobName.take(120))
        req.mime("document-format", format)
        req.group(IppTag.JOB)
        if (s.copies > 1 && (caps == null || caps.copiesMax == null || caps.copiesMax >= s.copies)) req.integer("copies", s.copies)
        if (caps != null) {
            if (s.duplex != DuplexMode.OFF && caps.sides.contains(s.duplex.ipp)) req.keyword("sides", s.duplex.ipp)
            val mode = if (s.color) "color" else "monochrome"
            if (caps.colorModes.contains(mode)) req.keyword("print-color-mode", mode)
            if (caps.qualities.contains(s.quality.ipp)) req.enum("print-quality", s.quality.ipp)
            if (s.customPaperPt == null && caps.media.contains(s.paper.pwg)) req.keyword("media", s.paper.pwg)
            if (caps.scalings.contains("none")) req.keyword("print-scaling", "none")
        }
        return req.toBytes()
    }

    private fun pickDpi(caps: PrinterCaps?): Int {
        val list = caps?.pwgResolutions.orEmpty()
        if (list.isEmpty() || list.contains(300)) return 300
        return list.minByOrNull { Math.abs(it - 300) } ?: 300
    }

    private fun writePwg(r: SheetRenderer, s: PrintSettings, caps: PrinterCaps?, f: File, progress: (String, Float) -> Unit, isUrf: Boolean) {
        val urfDpis = caps?.urfDpis.orEmpty()
        val dpi = if (isUrf) (if (urfDpis.isEmpty() || urfDpis.contains(300)) 300 else urfDpis.minByOrNull { Math.abs(it - 300) } ?: 300) else pickDpi(caps)
        val gray = !s.color && (if (isUrf) (caps == null || caps.urf.isEmpty() || caps.urf.contains("W8")) else (caps == null || caps.pwgTypes.isEmpty() || caps.pwgTypes.contains("sgray_8")))
        val w = r.pxWidth(dpi, true)
        val h = r.pxHeight(dpi, true)
        val bandH = (16_000_000 / w).coerceIn(128, h)
        BufferedOutputStream(f.outputStream(), 1 shl 16).use { os ->
            val pwgW = PwgRasterWriter(os)
            val urfW = if (isUrf) UrfRasterWriter(os, r.sheetCount) else null
            val pwg = urfW?.lines ?: pwgW
            val mediaName = if (s.customPaperPt == null) s.paper.pwg else ""
            for (sheet in 0 until r.sheetCount) {
                progress("Preparando hoja ${sheet + 1} de ${r.sheetCount}…", sheet.toFloat() / r.sheetCount)
                if (urfW != null) urfW.startPage(w, h, dpi, gray, when (s.duplex) { DuplexMode.OFF -> 1; DuplexMode.LONG -> 2; DuplexMode.SHORT -> 3 }, s.quality.ipp)
                else pwgW.startPage(
                    PwgRasterWriter.PageInfo(
                        w, h, dpi, Math.round(r.paperWPt), Math.round(r.paperHPt), gray,
                        s.duplex != DuplexMode.OFF, s.duplex == DuplexMode.SHORT, s.copies.coerceAtLeast(1), r.sheetCount, mediaName
                    )
                )
                pwg.beginRaster(gray)
                var top = 0
                while (top < h) {
                    val bmp = r.render(sheet, dpi, true, top, bandH)
                    try {
                        val px = IntArray(w)
                        val line = ByteArray(if (gray) w else w * 3)
                        for (y in 0 until bmp.height) {
                            bmp.getPixels(px, 0, w, 0, y, w, 1)
                            var o = 0
                            if (gray || !s.color) {
                                for (i in 0 until w) {
                                    val c = px[i]
                                    val l = (((c shr 16) and 255) * 299 + ((c shr 8) and 255) * 587 + (c and 255) * 114) / 1000
                                    if (gray) line[o++] = l.toByte() else { line[o++] = l.toByte(); line[o++] = l.toByte(); line[o++] = l.toByte() }
                                }
                            } else {
                                for (i in 0 until w) {
                                    val c = px[i]
                                    line[o++] = (c shr 16).toByte(); line[o++] = (c shr 8).toByte(); line[o++] = c.toByte()
                                }
                            }
                            pwg.writeLine(line)
                        }
                        top += bmp.height
                    } finally {
                        bmp.recycle()
                    }
                }
                pwg.endRaster()
            }
        }
    }

    private fun writePdf(r: SheetRenderer, f: File, progress: (String, Float) -> Unit) {
        val doc = PdfDocument()
        try {
            for (sheet in 0 until r.sheetCount) {
                progress("Preparando hoja ${sheet + 1} de ${r.sheetCount}…", sheet.toFloat() / r.sheetCount)
                val wPt = if (r.plan.landscape) r.paperHPt else r.paperWPt
                val hPt = if (r.plan.landscape) r.paperWPt else r.paperHPt
                val page = doc.startPage(PdfDocument.PageInfo.Builder(Math.round(wPt), Math.round(hPt), sheet + 1).create())
                r.drawSheet(page.canvas, sheet, 300f / 72f)
                doc.finishPage(page)
            }
            f.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
    }

    private fun writeJpeg(r: SheetRenderer, sheet: Int, f: File) {
        val bmp = r.render(sheet, 300, true)
        try {
            f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        } finally {
            bmp.recycle()
        }
    }
}
