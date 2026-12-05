package app.imprimirlibre

import app.imprimirlibre.doc.SheetPlanner
import app.imprimirlibre.ipp.IppParser
import app.imprimirlibre.ipp.IppRequest
import app.imprimirlibre.ipp.IppTag
import app.imprimirlibre.ipp.PrinterCaps
import app.imprimirlibre.ipp.PwgRasterWriter
import app.imprimirlibre.model.OrientationMode
import app.imprimirlibre.model.PageRange
import app.imprimirlibre.model.PrintSettings
import app.imprimirlibre.model.ScaleMode
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

class CoreTest {
    @Test fun pageRanges() {
        assertEquals(listOf(0, 1, 2), PageRange.parse("", 3))
        assertEquals(listOf(0, 1, 2, 4, 7, 8, 9), PageRange.parse("1-3, 5, 8-", 10))
        assertEquals(listOf(0, 1), PageRange.parse("-2", 10))
        assertEquals(listOf(0, 1, 2), PageRange.parse("1-99", 3))
        try { PageRange.parse("4", 3); error("debía fallar") } catch (_: IllegalArgumentException) {}
        try { PageRange.parse("a", 3); error("debía fallar") } catch (_: IllegalArgumentException) {}
        try { PageRange.parse("3-1", 3); error("debía fallar") } catch (_: IllegalArgumentException) {}
    }

    @Test fun ippRequestHeader() {
        val b = IppRequest(0x000B, 7).standardHeader("ipp://1.2.3.4:631/ipp/print").keyword("requested-attributes", "all").toBytes()
        assertEquals(1, b[0].toInt()); assertEquals(1, b[1].toInt())
        assertEquals(0x000B, ((b[2].toInt() and 255) shl 8) or (b[3].toInt() and 255))
        assertEquals(7, b[7].toInt())
        assertEquals(IppTag.OPERATION, b[8].toInt())
        assertEquals(IppTag.END, b.last().toInt())
        val text = String(b, Charsets.ISO_8859_1)
        assertTrue(text.contains("attributes-charset")); assertTrue(text.contains("ipp://1.2.3.4:631/ipp/print"))
    }

    private fun resp(vararg parts: ByteArray): ByteArray {
        val o = ByteArrayOutputStream()
        o.write(byteArrayOf(2, 0, 0, 0, 0, 0, 0, 1))
        parts.forEach { o.write(it) }
        return o.toByteArray()
    }

    private fun attr(tag: Int, name: String, value: ByteArray): ByteArray {
        val o = ByteArrayOutputStream()
        o.write(tag); o.write(0); o.write(name.length); o.write(name.toByteArray()); o.write(0); o.write(value.size); o.write(value)
        return o.toByteArray()
    }

    @Test fun ippResponseParsing() {
        val int4 = { v: Int -> ByteBuffer.allocate(4).putInt(v).array() }
        val res = ByteBuffer.allocate(9).putInt(300).putInt(300).put(3).array()
        val range = ByteBuffer.allocate(8).putInt(1).putInt(99).array()
        val data = resp(
            byteArrayOf(IppTag.OPERATION.toByte()),
            attr(IppTag.CHARSET, "attributes-charset", "utf-8".toByteArray()),
            byteArrayOf(IppTag.PRINTER.toByte()),
            attr(IppTag.TEXT, "printer-make-and-model", "Acme P1".toByteArray()),
            attr(IppTag.MIME, "document-format-supported", "application/pdf".toByteArray()),
            // valor adicional (nombre vacío)
            byteArrayOf(IppTag.MIME.toByte(), 0, 0, 0, 10) + "image/jpeg".toByteArray(),
            attr(IppTag.KEYWORD, "sides-supported", "one-sided".toByteArray()),
            byteArrayOf(IppTag.KEYWORD.toByte(), 0, 0, 0, 19) + "two-sided-long-edge".toByteArray(),
            attr(IppTag.BOOLEAN, "color-supported", byteArrayOf(1)),
            attr(IppTag.RANGE, "copies-supported", range),
            attr(IppTag.RESOLUTION, "pwg-raster-document-resolution-supported", res),
            // colección anidada que debe ignorarse sin romper lo siguiente
            byteArrayOf(IppTag.BEG_COLLECTION.toByte(), 0, 9) + "media-col".toByteArray() + byteArrayOf(0, 0),
            byteArrayOf(0x4a, 0, 0, 0, 4) + "x-di".toByteArray(),
            byteArrayOf(IppTag.INTEGER.toByte(), 0, 0, 0, 4) + int4(5),
            byteArrayOf(IppTag.END_COLLECTION.toByte(), 0, 0, 0, 0),
            attr(IppTag.INTEGER, "printer-up-time", int4(42)),
            byteArrayOf(IppTag.END.toByte())
        )
        val r = IppParser.parse(data)
        assertTrue(r.ok)
        val caps = PrinterCaps.from(r)
        assertEquals("Acme P1", caps.makeAndModel)
        assertEquals(listOf("application/pdf", "image/jpeg"), caps.formats)
        assertTrue(caps.supportsDuplex)
        assertEquals(true, caps.colorSupported)
        assertEquals(99, caps.copiesMax)
        assertEquals(listOf(300), caps.pwgResolutions)
        assertEquals(42, r.attrs(IppTag.PRINTER)["printer-up-time"]!![0])
    }

    @Test fun packBitsRoundTrip() {
        val rnd = java.util.Random(1)
        for (bpp in intArrayOf(1, 3)) for (w in intArrayOf(1, 2, 7, 128, 129, 300, 1000)) {
            val line = ByteArray(w * bpp)
            for (i in 0 until w) {
                val v = if (rnd.nextInt(3) == 0) rnd.nextInt(256) else 255
                for (k in 0 until bpp) line[i * bpp + k] = (if (k == 0) v else 255 - k).toByte()
            }
            val o = ByteArrayOutputStream()
            PwgRasterWriter.packBits(line, bpp, o)
            val pos = intArrayOf(0)
            assertArrayEquals("bpp=$bpp w=$w", line, PwgRasterWriter.unpackLine(o.toByteArray(), pos, bpp, w))
            assertEquals(o.size(), pos[0])
        }
    }

    @Test fun pwgHeaderAndRepeatedLines() {
        val o = ByteArrayOutputStream()
        val w = PwgRasterWriter(o)
        w.startPage(PwgRasterWriter.PageInfo(4, 3, 300, 595, 842, true, false, false, 2, 1, "iso_a4_210x297mm"))
        w.beginRaster(true)
        val white = ByteArray(4) { -1 }
        repeat(3) { w.writeLine(white) }
        w.endRaster()
        val b = o.toByteArray()
        assertEquals("RaS2", String(b, 0, 4))
        assertEquals(4 + 1796 + 1 + 2, b.size) // 3 líneas iguales: repeat=2 + (rep 4px = [3, 0xFF])
        val bb = ByteBuffer.wrap(b, 4, 1796)
        assertEquals("PwgRaster", String(b, 4, 9))
        assertEquals(300, bb.getInt(4 + 276 - 4 + 4 - 4 + 0).let { ByteBuffer.wrap(b).getInt(4 + 276) })
        assertEquals(4, ByteBuffer.wrap(b).getInt(4 + 372))
        assertEquals(3, ByteBuffer.wrap(b).getInt(4 + 376))
        assertEquals(18, ByteBuffer.wrap(b).getInt(4 + 400))
        assertEquals(2, b[4 + 1796].toInt())
        assertEquals(3, b[4 + 1796 + 1].toInt())
    }

    @Test fun planner() {
        val a4 = Pair(595f, 842f)
        // una página vertical, ajustar: ocupa casi toda la hoja, vertical
        var p = SheetPlanner.plan(listOf(a4), listOf(0), PrintSettings())
        assertFalse(p.landscape); assertEquals(1, p.sheets.size)
        assertTrue(p.sheets[0][0].scale in 0.95f..1.0f)
        // página apaisada con orientación automática gira la hoja
        p = SheetPlanner.plan(listOf(Pair(842f, 595f)), listOf(0), PrintSettings())
        assertTrue(p.landscape)
        // forzada vertical: no gira
        p = SheetPlanner.plan(listOf(Pair(842f, 595f)), listOf(0), PrintSettings(orientation = OrientationMode.PORTRAIT))
        assertFalse(p.landscape)
        // 4 por hoja con 9 páginas = 3 hojas
        p = SheetPlanner.plan(List(9) { a4 }, (0 until 9).toList(), PrintSettings(perSheet = 4))
        assertEquals(3, p.sheets.size); assertEquals(4, p.sheets[0].size); assertEquals(1, p.sheets[2].size)
        assertTrue(p.sheets[0][0].scale < 0.55f)
        // zoom personalizado al 50 %
        p = SheetPlanner.plan(listOf(a4), listOf(0), PrintSettings(scaleMode = ScaleMode.CUSTOM, zoomPercent = 50))
        assertEquals(0.5f, p.sheets[0][0].scale, 1e-4f)
        // orden y rango se respetan en los índices
        p = SheetPlanner.plan(listOf(a4, a4), listOf(4, 2), PrintSettings())
        assertEquals(4, p.sheets[0][0].page); assertEquals(2, p.sheets[1][0].page)
    }
}
