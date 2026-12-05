package app.pdflibre

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.test.core.app.ApplicationProvider
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class PdfEngineTest {
    private lateinit var app: Application
    private val out = File(System.getenv("PDF_OUT") ?: "build/pdf-out").apply { mkdirs() }

    @Before fun setup() {
        app = ApplicationProvider.getApplicationContext()
        PDFBoxResourceLoader.init(app)
    }

    /** PDF base: 4 páginas con una etiqueta arriba a la izquierda (en coordenadas sin rotar) y distinta rotación. */
    private fun base(name: String, rotations: List<Int>): File {
        val f = File(out, name)
        PDDocument().use { doc ->
            rotations.forEachIndexed { i, rot ->
                val page = PDPage(if (i == 3) PDRectangle(400f, 300f) else PDRectangle.A4)
                page.rotation = rot
                doc.addPage(page)
                PDPageContentStream(doc, page).use { cs ->
                    cs.beginText(); cs.setFont(PDType1Font.HELVETICA_BOLD, 18f)
                    cs.newLineAtOffset(30f, page.mediaBox.height - 40f)
                    cs.showText("Pagina ${i + 1} rot=$rot (esquina sup-izq sin rotar)")
                    cs.endText()
                    cs.addRect(10f, 10f, page.mediaBox.width - 20f, page.mediaBox.height - 20f); cs.stroke()
                }
            }
            doc.save(f)
        }
        return f
    }

    private fun sampleBitmap(opaque: Boolean): Bitmap {
        val b = Bitmap.createBitmap(200, 80, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        if (opaque) c.drawColor(Color.rgb(255, 200, 0))
        val p = Paint().apply { color = Color.BLUE; strokeWidth = 6f; style = Paint.Style.STROKE; isAntiAlias = true }
        c.drawLine(10f, 70f, 100f, 10f, p); c.drawLine(100f, 10f, 190f, 70f, p)
        return b
    }

    @Test fun annotationsOnRotatedPages() = runBlocking {
        val src = base("src_rot.pdf", listOf(0, 90, 180, 270))
        val dst = File(out, "annotated.pdf")
        val annots = (0 until 4).flatMap { pg ->
            listOf(
                InkAnnot(pg * 10L + 1, pg, listOf(Offset(0.1f, 0.1f), Offset(0.9f, 0.1f), Offset(0.9f, 0.15f)), Color.RED, 0.01f, false),
                InkAnnot(pg * 10L + 2, pg, listOf(Offset(0.1f, 0.3f), Offset(0.8f, 0.3f)), Color.YELLOW, 0.04f, true),
                TextAnnot(pg * 10L + 3, pg, Offset(0.1f, 0.2f), "Hola ñandú, ¿qué tal? €\nsegunda línea", Color.rgb(0, 100, 0), 0.04f),
                ImageAnnot(pg * 10L + 4, pg, Offset(0.5f, 0.5f), 0.4f, sampleBitmap(pg % 2 == 0), pg % 2 == 0),
            )
        }
        PdfEngine.applyAnnots(src, dst, annots)
        PDDocument.load(dst).use { assertEquals(4, it.numberOfPages) }
    }

    @Test fun rebuildReorderRotateBlank() = runBlocking {
        val src = base("src_plain.pdf", listOf(0, 90, 0, 0))
        val dst = File(out, "rebuilt.pdf")
        PdfEngine.rebuild(src, dst, listOf(PageSpec(2, 90), PageSpec(-1), PageSpec(0), PageSpec(0, 180), PageSpec(1, 270)))
        PDDocument.load(dst).use { d ->
            assertEquals(5, d.numberOfPages)
            assertEquals(90, d.getPage(0).rotation)
            assertEquals(0, d.getPage(1).rotation)
            assertEquals(0, d.getPage(2).rotation)
            assertEquals(180, d.getPage(3).rotation)
            assertEquals(0, d.getPage(4).rotation) // 90 + 270
        }
        // duplicados con rotación: cada copia = rotación original + la pedida
        val dup = File(out, "dup.pdf")
        PdfEngine.rebuild(src, dup, listOf(PageSpec(1, 90), PageSpec(1, 90), PageSpec(0, 90)))
        PDDocument.load(dup).use { d ->
            assertEquals(listOf(180, 180, 90), (0 until 3).map { d.getPage(it).rotation })
        }
        // extraer
        val ex = File(out, "extract.pdf")
        PdfEngine.rebuild(src, ex, listOf(PageSpec(3), PageSpec(1)))
        PDDocument.load(ex).use { assertEquals(2, it.numberOfPages) }
    }

    @Test fun mergeAndSearch() = runBlocking {
        val a = base("m_a.pdf", listOf(0, 0)); val b = base("m_b.pdf", listOf(0))
        val dst = File(out, "merged.pdf")
        PdfEngine.merge(listOf(a, b), dst)
        PDDocument.load(dst).use { assertEquals(3, it.numberOfPages) }
        val r = PdfEngine.search(dst, "pagina 1")
        assertEquals(listOf(0, 2), r.map { it.first })
    }

    @Test fun imagesAndText() = runBlocking {
        val png = File(out, "img1.png")
        png.outputStream().use { sampleBitmap(true).compress(Bitmap.CompressFormat.PNG, 100, it) }
        val dst = File(out, "images.pdf")
        PdfEngine.imagesToPdf(app, listOf(Uri.fromFile(png), Uri.fromFile(png)), dst, fitImage = false)
        PDDocument.load(dst).use { assertEquals(2, it.numberOfPages) }
        val dst2 = File(out, "images_fit.pdf")
        PdfEngine.imagesToPdf(app, listOf(Uri.fromFile(png)), dst2, fitImage = true)
        PDDocument.load(dst2).use { assertEquals(1, it.numberOfPages) }

        val body = (1..400).joinToString("\n") { "Línea $it: texto de prueba con acentos áéíóú ñ y una frase larga para forzar el salto de línea automático en el documento generado." }
        val t = File(out, "text.pdf")
        PdfEngine.textToPdf("Título de prueba", body, 12f, t)
        PDDocument.load(t).use { assertTrue(it.numberOfPages > 3) }
        assertTrue(PdfEngine.search(t, "Línea 399").isNotEmpty())
    }

    @Test fun decryptWrongPassword() = runBlocking {
        val f = File(out, "enc.pdf")
        PDDocument().use { doc ->
            doc.addPage(PDPage())
            val ap = com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission()
            val pol = com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy("owner", "secreto", ap)
            pol.encryptionKeyLength = 128
            doc.protect(pol)
            doc.save(f)
        }
        try {
            PdfEngine.decrypt(f, "mala", File(out, "dec.pdf")); fail("debió fallar")
        } catch (e: com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException) { }
        PdfEngine.decrypt(f, "secreto", File(out, "dec.pdf"))
        PDDocument.load(File(out, "dec.pdf")).use { assertFalse(it.isEncrypted) }
    }
}
