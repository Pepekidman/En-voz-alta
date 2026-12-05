package app.imprimirlibre.doc

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.os.ParcelFileDescriptor
import java.io.Closeable
import java.io.File

/**
 * Origen de páginas. Las coordenadas de dibujo son puntos (1/72") de la página;
 * el [Canvas] ya trae escala, rotación y recorte aplicados por el llamador.
 */
interface DocSource : Closeable {
    val pageCount: Int
    fun pageSize(index: Int): Pair<Float, Float>

    /** @param pxPerPt píxeles de salida por punto de página, para elegir resolución al rasterizar. */
    fun drawPage(index: Int, canvas: Canvas, pxPerPt: Float)
}

class PdfSource(file: File) : DocSource {
    private val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = PdfRenderer(pfd)
    private val lock = Any()
    private val sizes: List<Pair<Float, Float>> = (0 until renderer.pageCount).map {
        renderer.openPage(it).use { p -> Pair(p.width.toFloat(), p.height.toFloat()) }
    }
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    override val pageCount get() = sizes.size
    override fun pageSize(index: Int) = sizes[index]

    override fun drawPage(index: Int, canvas: Canvas, pxPerPt: Float) {
        val (pw, ph) = sizes[index]
        val cb = canvas.clipBounds
        val l = maxOf(0f, cb.left - 2f)
        val t = maxOf(0f, cb.top - 2f)
        val r = minOf(pw, cb.right + 2f)
        val b = minOf(ph, cb.bottom + 2f)
        if (r <= l || b <= t) return
        var k = pxPerPt.coerceIn(0.2f, 12f)
        val px = (r - l) * k * ((b - t) * k)
        if (px > 40_000_000f) k *= Math.sqrt(40_000_000.0 / px).toFloat()
        val w = Math.ceil(((r - l) * k).toDouble()).toInt().coerceAtLeast(1)
        val h = Math.ceil(((b - t) * k).toDouble()).toInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            bmp.eraseColor(android.graphics.Color.WHITE)
            synchronized(lock) {
                renderer.openPage(index).use { page ->
                    val m = Matrix()
                    m.postScale(k, k)
                    m.postTranslate(-l * k, -t * k)
                    page.render(bmp, null, m, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                }
            }
            canvas.save()
            canvas.translate(l, t)
            canvas.scale(1f / k, 1f / k)
            canvas.drawBitmap(bmp, 0f, 0f, paint)
            canvas.restore()
        } finally {
            bmp.recycle()
        }
    }

    override fun close() {
        try { renderer.close() } catch (_: Exception) {}
        try { pfd.close() } catch (_: Exception) {}
    }
}

class ImageSource(private val files: List<File>) : DocSource {
    private class Info(val w: Int, val h: Int, val rotation: Int)

    private val infos: List<Info> = files.map { f ->
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        val rot = exifRotation(f)
        if (rot == 90 || rot == 270) Info(o.outHeight, o.outWidth, rot) else Info(o.outWidth, o.outHeight, rot)
    }
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)

    /** Se asume 300 ppp para calcular el tamaño "real" de una foto. */
    override val pageCount get() = files.size
    override fun pageSize(index: Int): Pair<Float, Float> = infos[index].let { Pair(it.w * 72f / 300f, it.h * 72f / 300f) }

    override fun drawPage(index: Int, canvas: Canvas, pxPerPt: Float) {
        val info = infos[index]
        val (pw, ph) = pageSize(index)
        val wantW = (pw * pxPerPt).toInt().coerceAtLeast(1)
        var sample = 1
        while (info.w / (sample * 2) >= wantW && sample < 64) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        var bmp = BitmapFactory.decodeFile(files[index].path, opts) ?: return
        if (info.rotation != 0) {
            val m = Matrix().apply { postRotate(info.rotation.toFloat()) }
            val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (rotated !== bmp) { bmp.recycle(); bmp = rotated }
        }
        try {
            canvas.drawBitmap(bmp, null, RectF(0f, 0f, pw, ph), paint)
        } finally {
            bmp.recycle()
        }
    }

    override fun close() {}

    private fun exifRotation(f: File): Int = try {
        when (ExifInterface(f.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
    } catch (_: Exception) { 0 }
}
