package app.pdflibre

import app.pdflibre.office.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class OfficeTest {
    private val fix = File(System.getenv("OFFICE_FIX") ?: "build/office-fix")
    private val out = File(System.getenv("OFFICE_OUT") ?: "build/office-out").apply { mkdirs() }

    @Test fun docxRoundTrip() {
        val pkg = OfficePackage.read(File(fix, "in.docx"))
        assertEquals(OfficeKind.DOCX, pkg.kind())
        val doc = DocxDoc(pkg)
        val items = doc.part.items.toList()
        println("DOCX items: " + items.map { "[" + it.text + "|h=" + it.heading + "|b=" + it.bullet + "|cell=" + it.inCell + "|img=" + it.images + "]" })
        assertTrue(items.any { it.text == "Informe de prueba" && it.heading == 1 })
        assertTrue(items.any { it.text == "Texto normal con negrita y cursiva mezcladas." })
        assertTrue(items.count { it.inCell } == 4)
        assertTrue(items.any { it.images.isNotEmpty() && doc.image(it.images[0]) != null })
        assertTrue(items.any { it.bullet })
        // sin cambios: el XML no se toca
        assertEquals(pkg.text("word/document.xml"), doc.part.render())

        // ediciones
        val mixed = items.first { it.text.startsWith("Texto normal") }
        doc.part.edit(mixed.id, "Texto editado & <seguro>\nsegunda línea\tcon tab", bold = true, italic = false)
        val cell = items.first { it.text == "Celda 01" }
        doc.part.edit(cell.id, "Celda cambiada", cell.bold, cell.italic)
        val img = items.first { it.images.isNotEmpty() }
        doc.part.edit(img.id, "Imagen conservada", false, false)
        val last = items.first { it.text.startsWith("Último") }
        val newId = doc.part.addAfter(last.id, "Párrafo nuevo")!!
        doc.part.edit(newId, "Párrafo nuevo en negrita", true, false)
        doc.part.delete(items.first { it.text == "Elemento de lista B" }.id)
        doc.part.delete(items.first { it.text == "Celda 11" }.id) // en tabla: se vacía
        File(out, "out.docx").writeBytes(doc.save())
        File(out, "docx.txt").writeText(doc.plainText())
    }

    @Test fun docxNew() {
        val d = DocxDoc.empty()
        val first = d.part.items.first()
        d.part.edit(first.id, "Hola mundo", false, false)
        File(out, "new.docx").writeBytes(d.save())
    }

    @Test fun xlsxRoundTrip() {
        val pkg = OfficePackage.read(File(fix, "in.xlsx"))
        assertEquals(OfficeKind.XLSX, pkg.kind())
        val x = XlsxDoc(pkg)
        assertEquals(listOf("Datos", "Segunda"), x.sheets.map { it.name })
        val s = x.sheets[0]
        assertEquals("Tornillo", s.get(2, 1)?.display)
        assertEquals("10", s.get(2, 2)?.display)
        assertEquals("0.25", s.get(2, 3)?.display)
        assertEquals("=B2*C2", s.get(2, 4)?.raw)
        assertEquals("2026-03-15", s.get(6, 2)?.display)
        assertEquals("25.6%", s.get(7, 2)?.display)
        assertEquals("VERDADERO", s.get(8, 2)?.display)
        assertEquals("Lejos", x.sheets[1].get(5, 3)?.display)
        // ediciones: texto, número con coma, fórmula, celda nueva lejana, borrado
        x.setCell(0, 2, 1, "Tornillo M8 & <x>")
        x.setCell(0, 2, 2, "12,5")
        x.setCell(0, 3, 4, "=B3*C3+1")
        x.setCell(0, 10, 6, "Nueva fila")
        x.setCell(0, 9, 1, "007")
        x.setCell(0, 4, 1, "")
        x.setCell(1, 1, 2, "=A1&\"!\"")
        File(out, "out.xlsx").writeBytes(x.save())
        File(out, "new.xlsx").writeBytes(XlsxDoc.empty().also { it.setCell(0, 1, 1, "Hola"); it.setCell(0, 2, 1, "5"); it.setCell(0, 3, 1, "=A2*2") }.save())
    }

    @Test fun pptxRoundTrip() {
        val pkg = OfficePackage.read(File(fix, "in.pptx"))
        assertEquals(OfficeKind.PPTX, pkg.kind())
        val p = PptxDoc(pkg)
        assertEquals(2, p.slides.size)
        val s0 = p.slides[0].items.toList()
        println("PPTX slide0: " + s0.map { it.text })
        assertTrue(s0.any { it.text == "Título de la presentación" })
        assertTrue(s0.any { it.text == "Primer punto" })
        val t = s0.first { it.text == "Segundo punto" }
        p.slides[0].edit(t.id, "Segundo punto EDITADO", true, false)
        val id = p.slides[0].addAfter(t.id, "Punto nuevo")!!
        p.slides[0].delete(s0.first { it.text == "Primer punto" }.id)
        p.slides[1].edit(p.slides[1].items.first().id, "Otro título", false, false)
        File(out, "out.pptx").writeBytes(p.save())
        File(out, "pptx.txt").writeText(p.plainText())
    }

    @Test fun edgeCases() {
        // Word: hipervínculo + salto de página se conservan al editar
        val d = DocxDoc(OfficePackage.read(File(fix, "edge.docx")))
        val link = d.part.items.first { it.fullText.contains("enlace") }
        assertEquals("Ver  y más.", link.text)
        d.part.edit(link.id, "Ver aquí y más.", false, false)
        File(out, "edge_out.docx").writeBytes(d.save())
        // PowerPoint: salto y campo al nivel del párrafo
        val p = PptxDoc(OfficePackage.read(File(fix, "edge.pptx")))
        val t = p.slides[0].items.first { it.text.startsWith("Segundo punto") }
        println("PPTX edge text: " + t.text.replace("\n", "<br>"))
        p.slides[0].edit(t.id, "Segundo punto\ntras salto", false, false)
        File(out, "edge_out.pptx").writeBytes(p.save())
        // Excel: fórmula compartida bloqueada, filas y celdas sin referencia
        val x = XlsxDoc(OfficePackage.read(File(fix, "edge.xlsx")))
        val s = x.sheets[0]
        assertTrue(s.get(20, 5)!!.locked)
        assertFalse(s.get(21, 5)!!.locked)
        assertEquals("sinref", s.get(22, 1)?.display)
        assertEquals("5", s.get(22, 2)?.display)
        x.setCell(0, 20, 5, "borrado?")            // bloqueada: no cambia
        assertEquals("=B2*2", s.get(20, 5)!!.raw)
        x.setCell(0, 22, 3, "=SUMA(B2;B3)+SI(B2>1;1;0)") // la fila sin 'r' conserva sus celdas
        x.setCell(0, 2, 1, "Tornillo")            // sin cambio real: no se marca
        File(out, "edge_out.xlsx").writeBytes(x.save())
    }
}
