package app.buscador

import android.content.Context
import android.os.Environment
import android.os.storage.StorageManager
import kotlinx.coroutines.*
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

    /** Recorrido en paralelo: una sola lectura de atributos por archivo (java.nio) y varios hilos. */
    suspend fun scan(roots: List<File>, onProgress: (Int) -> Unit): List<FileItem> = coroutineScope {
        val out = java.util.concurrent.ConcurrentLinkedQueue<FileItem>()
        val queue = java.util.concurrent.ConcurrentLinkedQueue<Pair<java.nio.file.Path, Int>>()
        val pending = java.util.concurrent.atomic.AtomicInteger(0)
        val count = java.util.concurrent.atomic.AtomicInteger(0)
        val skip = HashSet<String>()
        for (r in roots) {
            skip.add("${r.path}/Android/data"); skip.add("${r.path}/Android/obb")
            pending.incrementAndGet(); queue.add(r.toPath() to 0)
        }
        val workers = (1..8).map {
            async(Dispatchers.IO) {
                while (isActive) {
                    val job = queue.poll()
                    if (job == null) {
                        if (pending.get() == 0) break
                        delay(2); continue
                    }
                    val (dir, depth) = job
                    try {
                        java.nio.file.Files.newDirectoryStream(dir).use { ds ->
                            for (p in ds) {
                                val name = p.fileName.toString()
                                if (name.startsWith(".")) continue
                                val at = try {
                                    java.nio.file.Files.readAttributes(p, java.nio.file.attribute.BasicFileAttributes::class.java, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                                } catch (_: Throwable) { continue }
                                if (at.isDirectory) {
                                    if (depth < 30 && p.toString() !in skip) { pending.incrementAndGet(); queue.add(p to depth + 1) }
                                } else if (at.isRegularFile) {
                                    out.add(FileItem(p.toString(), at.size(), at.lastModifiedTime().toMillis()))
                                    val n = count.incrementAndGet()
                                    if (n % 3000 == 0) onProgress(n)
                                }
                            }
                        }
                    } catch (_: Throwable) {
                    } finally { pending.decrementAndGet() }
                }
            }
        }
        workers.awaitAll()
        onProgress(count.get())
        out.toList()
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
