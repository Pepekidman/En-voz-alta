package app.buscador

import android.content.Context
import android.os.Environment
import android.os.storage.StorageManager
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import java.io.File

object Scanner {
    fun roots(ctx: Context): List<File> {
        val set = LinkedHashSet<File>()
        set.add(Environment.getExternalStorageDirectory())
        try {
            val sm = ctx.getSystemService(Context.STORAGE_SERVICE) as StorageManager
            sm.storageVolumes.forEach { v -> v.directory?.let { set.add(it) } }
        } catch (_: Throwable) {}
        File("/storage").listFiles()?.forEach {
            if (it.isDirectory && it.name != "emulated" && it.name != "self" && it.canRead()) set.add(it)
        }
        return set.filter { it.exists() && it.canRead() }
    }

    suspend fun scan(roots: List<File>, onProgress: (Int) -> Unit): List<FileItem> {
        val out = ArrayList<FileItem>(100_000)
        for (root in roots) {
            val skip = setOf("${root.path}/Android/data", "${root.path}/Android/obb")
            val stack = ArrayDeque<File>()
            stack.addLast(root)
            while (stack.isNotEmpty()) {
                if (!currentCoroutineContext().isActive) return out
                val dir = stack.removeLast()
                val children = dir.listFiles() ?: continue
                for (f in children) {
                    val n = f.name
                    if (n.startsWith(".")) continue
                    if (f.isDirectory) {
                        if (f.path in skip) continue
                        if (f.path.count { it == '/' } > 30) continue
                        stack.addLast(f)
                    } else {
                        out.add(FileItem(f.path, f.length(), f.lastModified()))
                        if (out.size % 2000 == 0) onProgress(out.size)
                    }
                }
            }
        }
        onProgress(out.size)
        return out
    }

    fun saveCache(ctx: Context, items: List<FileItem>) {
        try {
            File(ctx.filesDir, "index.tsv").bufferedWriter().use { w ->
                for (i in items) { w.write("${i.path}\t${i.size}\t${i.modified}"); w.newLine() }
            }
        } catch (_: Throwable) {}
    }

    fun loadCache(ctx: Context): List<FileItem> {
        val f = File(ctx.filesDir, "index.tsv")
        if (!f.exists()) return emptyList()
        return try {
            f.useLines { lines ->
                lines.mapNotNull {
                    val p = it.split('\t')
                    if (p.size == 3) FileItem(p[0], p[1].toLongOrNull() ?: 0, p[2].toLongOrNull() ?: 0) else null
                }.toList()
            }
        } catch (_: Throwable) { emptyList() }
    }

    fun stats(items: List<FileItem>): Stats {
        val per = HashMap<Cat, LongArray>()
        val dirs = HashMap<String, Long>()
        var total = 0L
        for (i in items) {
            val a = per.getOrPut(i.cat) { LongArray(2) }
            a[0]++; a[1] += i.size; total += i.size
            dirs[i.dir] = (dirs[i.dir] ?: 0L) + i.size
        }
        return Stats(
            count = items.size,
            size = total,
            perCat = per.mapValues { it.value[0].toInt() to it.value[1] },
            biggest = items.sortedByDescending { it.size }.take(60),
            folders = dirs.entries.sortedByDescending { it.value }.take(20).map { it.key to it.value },
        )
    }
}
