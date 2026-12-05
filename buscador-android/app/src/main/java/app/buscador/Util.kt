package app.buscador

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Environment
import android.net.Uri
import android.provider.Settings
import android.util.LruCache
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

fun formatSize(b: Long): String {
    if (b < 1024) return "$b B"
    val u = arrayOf("KB", "MB", "GB", "TB")
    var v = b / 1024.0
    var i = 0
    while (v >= 1024 && i < u.size - 1) { v /= 1024; i++ }
    return if (v >= 100) "%.0f %s".format(v, u[i]) else "%.1f %s".format(v, u[i])
}

private val es = Locale("es")
private val fDay = SimpleDateFormat("d MMM yyyy", es)
private val fTime = SimpleDateFormat("HH:mm", es)

private fun startOfDay(t: Long): Long {
    val c = Calendar.getInstance(); c.timeInMillis = t
    c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
    return c.timeInMillis
}

fun dayLabel(t: Long): String {
    val today = startOfDay(System.currentTimeMillis())
    val d = startOfDay(t)
    return when (d) {
        today -> "Hoy"
        today - 86_400_000L -> "Ayer"
        else -> fDay.format(Date(t))
    }
}

fun formatDate(t: Long): String {
    val l = dayLabel(t)
    return if (l == "Hoy" || l == "Ayer") "$l ${fTime.format(Date(t))}" else l
}

fun startOfToday() = startOfDay(System.currentTimeMillis())

fun mimeOf(name: String): String =
    MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "*/*"

private fun uriOf(ctx: Context, path: String): Uri =
    FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", File(path))

fun openFile(ctx: Context, item: FileItem): Boolean {
    if (!File(item.path).exists()) {
        Toast.makeText(ctx, "El archivo ya no existe", Toast.LENGTH_SHORT).show(); return false
    }
    fun go(mime: String) = ctx.startActivity(
        Intent(Intent.ACTION_VIEW).setDataAndType(uriOf(ctx, item.path), mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    )
    try { go(mimeOf(item.name)) } catch (e: ActivityNotFoundException) {
        try { go("*/*") } catch (e2: Exception) {
            Toast.makeText(ctx, "No hay una app para abrir este archivo", Toast.LENGTH_LONG).show(); return false
        }
    } catch (e: Exception) {
        Toast.makeText(ctx, "No se pudo abrir", Toast.LENGTH_SHORT).show(); return false
    }
    return true
}

fun shareFile(ctx: Context, item: FileItem) {
    try {
        val i = Intent(Intent.ACTION_SEND).setType(mimeOf(item.name))
            .putExtra(Intent.EXTRA_STREAM, uriOf(ctx, item.path))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(Intent.createChooser(i, "Compartir"))
    } catch (e: Exception) {
        Toast.makeText(ctx, "No se pudo compartir", Toast.LENGTH_SHORT).show()
    }
}

fun hasAccess(ctx: Context): Boolean =
    if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
    else ctx.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED

fun openAccessSettings(ctx: Context) {
    try {
        ctx.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + ctx.packageName)))
    } catch (e: Exception) {
        ctx.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
    }
}

object Thumbs {
    private val cache = LruCache<String, Bitmap>(120)
    private val miss = HashSet<String>()

    fun load(item: FileItem): Bitmap? {
        cache.get(item.path)?.let { return it }
        if (item.path in miss) return null
        val bmp: Bitmap? = try {
            when (item.cat) {
                Cat.IMAGES -> {
                    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(item.path, o)
                    var s = 1
                    while (o.outWidth / (s * 2) >= 160 && o.outHeight / (s * 2) >= 160) s *= 2
                    BitmapFactory.decodeFile(item.path, BitmapFactory.Options().apply { inSampleSize = s })
                }
                Cat.VIDEOS -> {
                    val r = MediaMetadataRetriever()
                    try { r.setDataSource(item.path); r.getFrameAtTime(0) } finally { r.release() }
                }
                else -> null
            }
        } catch (_: Throwable) { null }
        if (bmp != null) cache.put(item.path, bmp) else synchronized(miss) { miss.add(item.path) }
        return bmp
    }
}
