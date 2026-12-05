package app.pdflibre

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix as AMatrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.util.Matrix
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.min

/** Todas las operaciones sobre archivos PDF. Cada una escribe en un archivo nuevo (nunca modifica el origen). */
object PdfEngine {

    const val LINE_HEIGHT = 1.2f   // alto de línea relativo al tamaño de letra
    const val BASELINE = 0.95f     // línea base relativa al tamaño de letra desde el borde superior

    // ---------------------------------------------------------------- anotaciones

    /** Estampa las anotaciones en el contenido de las páginas y guarda el resultado en [dst]. */
    suspend fun applyAnnots(src: File, dst: File, annots: List<Annot>) = withContext(Dispatchers.IO) {
        PDDocument.load(src, MemoryUsageSetting.setupMixed(32L * 1024 * 1024)).use { doc ->
            if (doc.isEncrypted) doc.isAllSecurityToBeRemoved = true
            val font = PDType1Font.HELVETICA
            annots.groupBy { it.page }.toSortedMap().forEach { (pi, list) ->
                if (pi < 0 || pi >= doc.numberOfPages) return@forEach
                val page = doc.getPage(pi)
                val box = page.cropBox ?: page.mediaBox
                val rot = ((page.rotation % 360) + 360) % 360
                val w = box.width
                val h = box.height
                val x0 = box.lowerLeftX
                val y0 = box.lowerLeftY
                val dispW = if (rot == 90 || rot == 270) h else w
                val dispH = if (rot == 90 || rot == 270) w else h
                // Matriz que lleva coordenadas "de pantalla" (origen arriba-izquierda, y hacia abajo) al espacio del PDF
                val m = when (rot) {
                    90 -> Matrix(0f, 1f, 1f, 0f, x0, y0)
                    180 -> Matrix(-1f, 0f, 0f, 1f, x0 + w, y0)
                    270 -> Matrix(0f, -1f, -1f, 0f, x0 + w, y0 + h)
                    else -> Matrix(1f, 0f, 0f, -1f, x0, y0 + h)
                }
                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                    cs.saveGraphicsState()
                    cs.transform(m)
                    for (a in list) {
                        when (a) {
                            is InkAnnot -> drawInk(cs, a, dispW, dispH)
                            is TextAnnot -> drawText(cs, font, a, dispW, dispH)
                            is ImageAnnot -> drawImage(doc, cs, a, dispW, dispH)
                        }
                    }
                    cs.restoreGraphicsState()
                }
            }
            doc.save(dst)
        }
    }

    private fun drawInk(cs: PDPageContentStream, a: InkAnnot, dw: Float, dh: Float) {
        if (a.points.isEmpty()) return
        cs.saveGraphicsState()
        val alpha = if (a.highlight) 0.35f else (android.graphics.Color.alpha(a.color) / 255f)
        val gs = PDExtendedGraphicsState()
        gs.strokingAlphaConstant = alpha
        gs.nonStrokingAlphaConstant = alpha
        cs.setGraphicsStateParameters(gs)
        cs.setStrokingColor(android.graphics.Color.red(a.color), android.graphics.Color.green(a.color), android.graphics.Color.blue(a.color))
        cs.setLineWidth(max(0.1f, a.width * dw))
        cs.setLineCapStyle(if (a.highlight) 0 else 1)
        cs.setLineJoinStyle(1)
        val first = a.points.first()
        cs.moveTo(first.x * dw, first.y * dh)
        if (a.points.size == 1) {
            cs.lineTo(first.x * dw, first.y * dh)
        } else {
            for (i in 1 until a.points.size) cs.lineTo(a.points[i].x * dw, a.points[i].y * dh)
        }
        cs.stroke()
        cs.restoreGraphicsState()
    }

    /** Sustituye los caracteres que la fuente estándar (WinAnsi) no puede codificar. */
    fun sanitize(font: PDFont, text: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            if (cp == '\t'.code) { sb.append("    "); continue }
            if (cp == '\r'.code) continue
            if (cp == '\n'.code) { sb.append('\n'); continue }
            val str = String(Character.toChars(cp))
            try {
                font.encode(str)
                sb.append(str)
            } catch (e: Exception) {
                sb.append('?')
            }
        }
        return sb.toString()
    }

    private fun drawText(cs: PDPageContentStream, font: PDFont, a: TextAnnot, dw: Float, dh: Float) {
        val fs = max(1f, a.size * dw)
        val lines = sanitize(font, a.text).split("\n")
        cs.saveGraphicsState()
        cs.setNonStrokingColor(android.graphics.Color.red(a.color), android.graphics.Color.green(a.color), android.graphics.Color.blue(a.color))
        lines.forEachIndexed { i, line ->
            if (line.isEmpty()) return@forEachIndexed
            val x = a.pos.x * dw
            val y = a.pos.y * dh + fs * BASELINE + i * fs * LINE_HEIGHT
            cs.beginText()
            cs.setFont(font, fs)
            // matriz de texto con y invertida: el espacio de pantalla ya está volteado
            cs.setTextMatrix(Matrix(1f, 0f, 0f, -1f, x, y))
            cs.showText(line)
            cs.endText()
        }
        cs.restoreGraphicsState()
    }

    private fun drawImage(doc: PDDocument, cs: PDPageContentStream, a: ImageAnnot, dw: Float, dh: Float) {
        val img = if (a.opaque) JPEGFactory.createFromImage(doc, a.bitmap, 0.9f) else LosslessFactory.createFromImage(doc, a.bitmap)
        val wPt = a.w * dw
        val hPt = wPt * a.bitmap.height / a.bitmap.width
        val x = a.pos.x * dw
        val y = a.pos.y * dh
        cs.saveGraphicsState()
        // el cuadrado unidad de la imagen tiene y hacia arriba; en espacio de pantalla hay que voltearlo
        cs.transform(Matrix(wPt, 0f, 0f, -hPt, x, y + hPt))
        cs.drawImage(img, 0f, 0f, 1f, 1f)
        cs.restoreGraphicsState()
    }

    // ---------------------------------------------------------------- páginas

    /** Reconstruye el documento con las páginas indicadas, en ese orden y con la rotación adicional dada. */
    suspend fun rebuild(src: File, dst: File, specs: List<PageSpec>) = withContext(Dispatchers.IO) {
        require(specs.isNotEmpty()) { "El documento debe tener al menos una página" }
        PDDocument.load(src, MemoryUsageSetting.setupMixed(32L * 1024 * 1024)).use { doc ->
            if (doc.isEncrypted) doc.isAllSecurityToBeRemoved = true
            val originals = (0 until doc.numberOfPages).map { doc.getPage(it) }
            // Fija los atributos heredables antes de separar las páginas del árbol
            originals.forEach { p ->
                p.resources = p.resources
                p.mediaBox = p.mediaBox
                p.cropBox = p.cropBox
                p.rotation = p.rotation
            }
            val baseRot = originals.map { it.rotation }
            val blankSize = originals.firstOrNull()?.let { p ->
                val b = p.cropBox ?: p.mediaBox
                if (p.rotation % 180 != 0) PDRectangle(b.height, b.width) else PDRectangle(b.width, b.height)
            } ?: PDRectangle.A4
            while (doc.numberOfPages > 0) doc.removePage(0)
            val used = HashSet<Int>()
            for (s in specs) {
                val page = if (s.orig < 0 || s.orig >= originals.size) {
                    PDPage(PDRectangle(blankSize.width, blankSize.height))
                } else if (used.add(s.orig)) {
                    originals[s.orig]
                } else {
                    // página repetida: copia superficial del diccionario (comparte contenido y recursos)
                    PDPage(COSDictionary(originals[s.orig].cosObject))
                }
                val base = if (s.orig in baseRot.indices) baseRot[s.orig] else 0
                page.rotation = (((base + s.rotation) % 360) + 360) % 360
                doc.addPage(page)
            }
            // Si se descartaron páginas, quita las referencias (marcadores, destinos, formularios...) que apuntarían a ellas
            if (specs.mapNotNull { it.orig.takeIf { o -> o >= 0 } }.toSet().size < originals.size) {
                val cat = doc.documentCatalog
                cat.documentOutline = null
                cat.names = null
                cat.acroForm = null
                listOf(COSName.DESTS, COSName.STRUCT_TREE_ROOT, COSName.OPEN_ACTION, COSName.THREADS, COSName.PAGE_LABELS)
                    .forEach { cat.cosObject.removeItem(it) }
            }
            doc.save(dst)
        }
    }

    suspend fun merge(files: List<File>, dst: File) = withContext(Dispatchers.IO) {
        require(files.size >= 2) { "Elige al menos dos PDFs" }
        val m = PDFMergerUtility()
        files.forEach { m.addSource(it) }
        m.destinationFileName = dst.absolutePath
        try {
            m.mergeDocuments(MemoryUsageSetting.setupMixed(48L * 1024 * 1024))
        } catch (e: Throwable) {
            dst.delete()
            throw e
        }
    }

    suspend fun blank(dst: File) = withContext(Dispatchers.IO) {
        PDDocument().use { doc ->
            doc.addPage(PDPage(PDRectangle.A4))
            doc.save(dst)
        }
    }

    /** Quita la protección con contraseña. Lanza InvalidPasswordException si es incorrecta. */
    suspend fun decrypt(src: File, password: String, dst: File) = withContext(Dispatchers.IO) {
        PDDocument.load(src, password).use { doc ->
            doc.isAllSecurityToBeRemoved = true
            doc.save(dst)
        }
    }

    /** Devuelve, para cada página que contiene [query], un fragmento de texto. */
    suspend fun search(src: File, query: String, limit: Int = 200): List<Pair<Int, String>> = withContext(Dispatchers.IO) {
        val results = mutableListOf<Pair<Int, String>>()
        val q = query.trim().replace(Regex("\\s+"), " ")
        if (q.isEmpty()) return@withContext results
        PDDocument.load(src, MemoryUsageSetting.setupMixed(32L * 1024 * 1024)).use { doc ->
            val stripper = PDFTextStripper()
            for (p in 1..doc.numberOfPages) {
                stripper.startPage = p
                stripper.endPage = p
                kotlin.coroutines.coroutineContext.ensureActive()
                val text = runCatching { stripper.getText(doc) }.getOrDefault("").replace(Regex("\\s+"), " ")
                val idx = text.indexOf(q, ignoreCase = true)
                if (idx >= 0) {
                    val from = max(0, idx - 30)
                    val to = min(text.length, idx + q.length + 50)
                    results += (p - 1) to text.substring(from, to).replace(Regex("\\s+"), " ").trim()
                    if (results.size >= limit) break
                }
            }
        }
        results
    }

    // ---------------------------------------------------------------- crear desde imágenes / texto

    fun decodeBitmap(context: Context, uri: Uri, maxSide: Int): Bitmap? {
        val cr = context.contentResolver
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        var sample = 1
        while (max(opts.outWidth, opts.outHeight) / sample > maxSide) sample *= 2
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        var bmp = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) } ?: return null
        val orientation = runCatching {
            cr.openInputStream(uri)?.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
        }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
        val mx = AMatrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> mx.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> mx.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> mx.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> mx.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> mx.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { mx.postRotate(90f); mx.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { mx.postRotate(270f); mx.postScale(-1f, 1f) }
        }
        if (!mx.isIdentity) {
            val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, mx, true)
            if (rotated !== bmp) bmp.recycle()
            bmp = rotated
        }
        return bmp
    }

    /** Una imagen por página. fitImage=true: la página toma la proporción de la imagen; si no, A4 con la imagen centrada. */
    suspend fun imagesToPdf(context: Context, uris: List<Uri>, dst: File, fitImage: Boolean) = withContext(Dispatchers.IO) {
        require(uris.isNotEmpty()) { "Agrega al menos una imagen" }
        PDDocument(MemoryUsageSetting.setupMixed(32L * 1024 * 1024)).use { doc ->
            for (uri in uris) {
                val bmp = decodeBitmap(context, uri, 2400) ?: error("No se pudo leer una de las imágenes")
                val pw: Float
                val ph: Float
                if (fitImage) {
                    // 1 px = 0,36 pt aprox. (≈ 200 ppp); se limita el lado mayor a 842 pt
                    val s = 842f / max(bmp.width, bmp.height)
                    pw = bmp.width * s
                    ph = bmp.height * s
                } else if (bmp.width > bmp.height) {
                    pw = PDRectangle.A4.height; ph = PDRectangle.A4.width
                } else {
                    pw = PDRectangle.A4.width; ph = PDRectangle.A4.height
                }
                val page = PDPage(PDRectangle(pw, ph))
                doc.addPage(page)
                val margin = if (fitImage) 0f else 18f
                val scale = min((pw - 2 * margin) / bmp.width, (ph - 2 * margin) / bmp.height)
                val iw = bmp.width * scale
                val ih = bmp.height * scale
                try {
                    val img = JPEGFactory.createFromImage(doc, bmp, 0.88f)
                    PDPageContentStream(doc, page).use { cs ->
                        cs.drawImage(img, (pw - iw) / 2f, (ph - ih) / 2f, iw, ih)
                    }
                } finally {
                    bmp.recycle()
                }
            }
            doc.save(dst)
        }
    }

    /** Crea un PDF A4 con el texto dado, con salto de línea automático y paginación. */
    suspend fun textToPdf(title: String, body: String, fontSize: Float, dst: File) = withContext(Dispatchers.IO) {
        PDDocument().use { doc ->
            val regular = PDType1Font.HELVETICA
            val bold = PDType1Font.HELVETICA_BOLD
            val margin = 56f
            val pageW = PDRectangle.A4.width
            val pageH = PDRectangle.A4.height
            val maxW = pageW - 2 * margin

            // Lista de (texto, negrita, tamaño)
            val lines = mutableListOf<Triple<String, Boolean, Float>>()
            fun wrap(raw: String, f: PDFont, size: Float, isBold: Boolean) {
                for (par in sanitize(f, raw).split("\n")) {
                    if (par.isBlank()) { lines += Triple("", isBold, size); continue }
                    var cur = ""
                    for (word in par.split(" ")) {
                        val cand = if (cur.isEmpty()) word else "$cur $word"
                        if (f.getStringWidth(cand) / 1000f * size <= maxW) {
                            cur = cand
                        } else {
                            if (cur.isNotEmpty()) lines += Triple(cur, isBold, size)
                            cur = word
                            // palabra más larga que la línea: partirla
                            while (f.getStringWidth(cur) / 1000f * size > maxW && cur.length > 1) {
                                var n = cur.length - 1
                                while (n > 1 && f.getStringWidth(cur.substring(0, n)) / 1000f * size > maxW) n--
                                lines += Triple(cur.substring(0, n), isBold, size)
                                cur = cur.substring(n)
                            }
                        }
                    }
                    lines += Triple(cur, isBold, size)
                }
            }
            if (title.isNotBlank()) {
                wrap(title, bold, fontSize * 1.6f, true)
                lines += Triple("", false, fontSize)
            }
            wrap(body, regular, fontSize, false)

            var page = PDPage(PDRectangle.A4)
            doc.addPage(page)
            var cs = PDPageContentStream(doc, page)
            var y = pageH - margin
            try {
                for ((text, isBold, size) in lines) {
                    val lh = size * 1.35f
                    if (y - lh < margin) {
                        cs.close()
                        page = PDPage(PDRectangle.A4)
                        doc.addPage(page)
                        cs = PDPageContentStream(doc, page)
                        y = pageH - margin
                    }
                    y -= lh
                    if (text.isNotEmpty()) {
                        cs.beginText()
                        cs.setFont(if (isBold) bold else regular, size)
                        cs.newLineAtOffset(margin, y + (lh - size) * 0.35f)
                        cs.showText(text)
                        cs.endText()
                    }
                }
            } finally {
                cs.close()
            }
            doc.save(dst)
        }
    }
}
