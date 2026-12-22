package app.imprimirlibre

import app.imprimirlibre.ipp.UrfRasterWriter
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

class UrfTest {
    @Test fun urfHeader() {
        val o = ByteArrayOutputStream()
        val w = UrfRasterWriter(o, 1)
        w.startPage(2480, 3508, 300, true, 1, 4)
        val b = o.toByteArray()
        assertEquals("UNIRAST", String(b, 0, 7))
        assertEquals(1, ByteBuffer.wrap(b).getInt(8))
        assertEquals(12 + 32, b.size)
        assertEquals(8, b[12].toInt())
        assertEquals(2480, ByteBuffer.wrap(b).getInt(12 + 12))
        assertEquals(3508, ByteBuffer.wrap(b).getInt(12 + 16))
        assertEquals(300, ByteBuffer.wrap(b).getInt(12 + 20))
    }
}
