package app.imprimirlibre.ipp

import java.io.OutputStream

/** Escritor de PWG Raster (RFC / PWG 5102.4), formato que toda impresora IPP Everywhere acepta. */
class PwgRasterWriter(private val out: OutputStream) {
    private var started = false

    class PageInfo(
        val widthPx: Int,
        val heightPx: Int,
        val dpi: Int,
        val pageWidthPt: Int,
        val pageHeightPt: Int,
        val gray: Boolean,
        val duplex: Boolean,
        val tumble: Boolean,
        val copies: Int,
        val totalPages: Int,
        val mediaName: String
    )

    fun startPage(p: PageInfo) {
        if (!started) { out.write("RaS2".toByteArray(Charsets.US_ASCII)); started = true }
        val h = java.nio.ByteBuffer.allocate(1796).order(java.nio.ByteOrder.BIG_ENDIAN)
        fun str(off: Int, s: String) { val b = s.toByteArray(Charsets.US_ASCII); h.position(off); h.put(b, 0, minOf(b.size, 63)) }
        fun u32(off: Int, v: Int) { h.putInt(off, v) }
        str(0, "PwgRaster")
        u32(272, if (p.duplex) 1 else 0)
        u32(276, p.dpi); u32(280, p.dpi)
        u32(340, p.copies)
        u32(368, if (p.tumble) 1 else 0)
        u32(352, p.pageWidthPt); u32(356, p.pageHeightPt)
        u32(372, p.widthPx); u32(376, p.heightPx)
        val bpp = if (p.gray) 8 else 24
        u32(384, 8); u32(388, bpp)
        u32(392, p.widthPx * (bpp / 8))
        u32(396, 0)
        u32(400, if (p.gray) 18 else 19)
        u32(420, if (p.gray) 1 else 3)
        u32(452, p.totalPages)
        u32(456, 1); u32(460, 1)
        u32(464, 0); u32(468, 0); u32(472, p.widthPx); u32(476, p.heightPx)
        str(1732, p.mediaName)
        out.write(h.array())
    }

    private var prev: ByteArray? = null
    private var repeat = 0
    private var pixelSize = 1

    fun beginRaster(gray: Boolean) { pixelSize = if (gray) 1 else 3; prev = null; repeat = 0 }

    /** Entrega una línea ya en formato gris (1 byte/px) o RGB (3 bytes/px). */
    fun writeLine(line: ByteArray) {
        val p = prev
        if (p != null && repeat < 255 && p.contentEquals(line)) { repeat++; return }
        flushLine()
        prev = line.copyOf(); repeat = 0
    }

    fun endRaster() { flushLine(); prev = null }

    private fun flushLine() {
        val l = prev ?: return
        out.write(repeat)
        packBits(l, pixelSize, out)
    }

    companion object {
        /** PackBits por píxeles: 0..127 = repetir (n+1) veces; -1..-127 = (1-n) píxeles literales. */
        fun packBits(line: ByteArray, bpp: Int, out: OutputStream) {
            val n = line.size / bpp
            fun same(a: Int, b: Int): Boolean { for (k in 0 until bpp) if (line[a * bpp + k] != line[b * bpp + k]) return false; return true }
            var i = 0
            while (i < n) {
                var run = 1
                while (i + run < n && run < 128 && same(i, i + run)) run++
                if (run >= 2) {
                    out.write(run - 1)
                    out.write(line, i * bpp, bpp)
                    i += run
                } else {
                    var lit = 1
                    while (i + lit < n && lit < 128) {
                        if (i + lit + 1 < n && same(i + lit, i + lit + 1)) break
                        lit++
                    }
                    if (lit == 1) {
                        out.write(0); out.write(line, i * bpp, bpp)
                    } else {
                        out.write(257 - lit)
                        out.write(line, i * bpp, lit * bpp)
                    }
                    i += lit
                }
            }
        }

        /** Inverso, para pruebas. */
        fun unpackLine(src: ByteArray, pos: IntArray, bpp: Int, widthPx: Int): ByteArray {
            val dst = ByteArray(widthPx * bpp)
            var d = 0
            var p = pos[0]
            while (d < dst.size) {
                val c = src[p++].toInt()
                if (c >= 0) {
                    val times = c + 1
                    repeat(times) { for (k in 0 until bpp) dst[d++] = src[p + k] }
                    p += bpp
                } else {
                    val count = 257 - (c and 0xFF)
                    for (k in 0 until count * bpp) dst[d++] = src[p + k]
                    p += count * bpp
                }
            }
            pos[0] = p
            return dst
        }
    }
}

/** Escritor de Apple Raster (image/urf), el formato nativo de AirPrint. Comparte la compresión de líneas con PWG. */
class UrfRasterWriter(private val out: OutputStream, private val pageCount: Int) {
    val lines = PwgRasterWriter(out)
    private var started = false

    fun startPage(widthPx: Int, heightPx: Int, dpi: Int, gray: Boolean, duplex: Int, quality: Int) {
        if (!started) {
            out.write("UNIRAST\u0000".toByteArray(Charsets.ISO_8859_1))
            out.write(java.nio.ByteBuffer.allocate(4).putInt(pageCount).array())
            started = true
        }
        val h = java.nio.ByteBuffer.allocate(32)
        h.put(0, (if (gray) 8 else 24).toByte())
        h.put(1, (if (gray) 0 else 1).toByte())
        h.put(2, duplex.toByte())
        h.put(3, quality.toByte())
        h.putInt(12, widthPx); h.putInt(16, heightPx); h.putInt(20, dpi)
        out.write(h.array())
    }
}
