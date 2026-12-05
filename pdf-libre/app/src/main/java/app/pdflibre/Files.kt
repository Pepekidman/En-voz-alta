package app.pdflibre

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

// En filesDir (no en caché) para que el sistema no borre documentos con cambios sin guardar
fun Context.workDir(): File = File(filesDir, "work").apply { mkdirs() }

fun Context.newWorkFile(ext: String = ".pdf"): File = File.createTempFile("doc", ext, workDir())

suspend fun Context.copyUriToFile(uri: Uri, dst: File) = withContext(Dispatchers.IO) {
    val input = contentResolver.openInputStream(uri) ?: error("No se pudo leer el archivo")
    input.use { i -> dst.outputStream().use { o -> i.copyTo(o) } }
}

suspend fun Context.copyFileToUri(src: File, uri: Uri, truncate: Boolean = true) = withContext(Dispatchers.IO) {
    val out = contentResolver.openOutputStream(uri, if (truncate) "wt" else "w")
        ?: error("No se pudo escribir el archivo")
    out.use { o -> src.inputStream().use { i -> i.copyTo(o) } }
    if (truncate) {
        // Comprueba que el destino quedó completo (no hay escritura atómica vía SAF)
        val len = runCatching { contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } }.getOrNull()
        if (len != null && len >= 0 && len != src.length()) {
            error("La escritura quedó incompleta (¿poco espacio?). El archivo original puede estar dañado: usa «Guardar como»")
        }
    }
}

fun Context.displayName(uri: Uri): String {
    runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val n = c.getString(0)
                if (!n.isNullOrBlank()) return n
            }
        }
    }
    return uri.lastPathSegment?.substringAfterLast('/') ?: "documento.pdf"
}

fun ensurePdfName(name: String): String =
    if (name.lowercase().endsWith(".pdf")) name else "$name.pdf"

data class Recent(val uri: String, val name: String, val time: Long)

class Recents(context: Context) {
    private val prefs = context.getSharedPreferences("recents", Context.MODE_PRIVATE)

    fun load(): List<Recent> = runCatching {
        val arr = JSONArray(prefs.getString("list", "[]"))
        (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            Recent(o.getString("uri"), o.getString("name"), o.getLong("time"))
        }
    }.getOrDefault(emptyList())

    private fun save(list: List<Recent>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().put("uri", it.uri).put("name", it.name).put("time", it.time))
        }
        prefs.edit().putString("list", arr.toString()).apply()
    }

    fun add(uri: Uri, name: String): List<Recent> {
        val list = (listOf(Recent(uri.toString(), name, System.currentTimeMillis())) +
            load().filter { it.uri != uri.toString() }).take(20)
        save(list)
        return list
    }

    fun remove(uri: String): List<Recent> {
        val list = load().filter { it.uri != uri }
        save(list)
        return list
    }
}
