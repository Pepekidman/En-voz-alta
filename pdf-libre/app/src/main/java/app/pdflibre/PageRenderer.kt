package app.pdflibre

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** Envuelve PdfRenderer (que no admite acceso concurrente) con un mutex y una caché de bitmaps. */
class PageRenderer(val file: File) {
    private val pfd: ParcelFileDescriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer: PdfRenderer = try {
        PdfRenderer(pfd)
    } catch (e: Throwable) {
        runCatching { pfd.close() }
        throw e
    }
    private val mutex = Mutex()
    private var closed = false

    val pageCount: Int = renderer.pageCount

    private val cache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 6L).coerceAtMost(160L * 1024 * 1024).toInt()
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    /** Tamaño en puntos de cada página, tal como se muestra (ya con la rotación aplicada). */
    suspend fun sizes(): List<Pair<Float, Float>> = mutex.withLock {
        if (closed) return@withLock emptyList()
        withContext(Dispatchers.IO) {
            (0 until pageCount).map { i ->
                renderer.openPage(i).use { p -> p.width.toFloat().coerceAtLeast(1f) to p.height.toFloat().coerceAtLeast(1f) }
            }
        }
    }

    suspend fun render(index: Int, widthPx: Int): Bitmap? {
        val key = "$index@$widthPx"
        synchronized(cache) { cache.get(key) }?.let { return it }
        return mutex.withLock {
            if (closed) return@withLock null
            synchronized(cache) { cache.get(key) }?.let { return@withLock it }
            withContext(Dispatchers.IO) {
                renderer.openPage(index).use { p ->
                    // limita el tamaño del bitmap (~40 MP) para no agotar la memoria
                    val ratio = p.height.toFloat() / p.width
                    var w = widthPx
                    while (w.toLong() * (w * ratio).toLong() > 40_000_000L && w > 64) w = (w * 0.8f).toInt()
                    val h = (w * ratio).toInt().coerceAtLeast(1)
                    try {
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(Color.WHITE)
                        p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        synchronized(cache) { cache.put(key, bmp) }
                        bmp
                    } catch (e: OutOfMemoryError) {
                        synchronized(cache) { cache.evictAll() }
                        null
                    }
                }
            }
        }
    }

    /**
     * Renderiza solo una región de la página a la resolución real: la página completa mediría [pageWpx] píxeles
     * de ancho y se recorta el rectángulo (left, top, w, h) de ese lienzo. Sirve para zoom nítido en planos.
     */
    suspend fun renderRegion(index: Int, pageWpx: Float, left: Int, top: Int, w: Int, h: Int): Bitmap? = mutex.withLock {
        if (closed || w <= 0 || h <= 0) return@withLock null
        withContext(Dispatchers.IO) {
            renderer.openPage(index).use { p ->
                try {
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    val s = pageWpx / p.width
                    val m = android.graphics.Matrix()
                    m.setScale(s, s)
                    m.postTranslate(-left.toFloat(), -top.toFloat())
                    p.render(bmp, null, m, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bmp
                } catch (e: OutOfMemoryError) {
                    synchronized(cache) { cache.evictAll() }
                    null
                }
            }
        }
    }

    suspend fun close() {
        mutex.withLock {
            if (closed) return
            closed = true
            runCatching { renderer.close() }
            runCatching { pfd.close() }
            synchronized(cache) { cache.evictAll() }
        }
    }
}
