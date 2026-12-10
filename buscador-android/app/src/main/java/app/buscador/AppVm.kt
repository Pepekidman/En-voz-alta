package app.buscador

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class AppVm(app: Application) : AndroidViewModel(app) {
    val files = MutableStateFlow<List<FileItem>>(emptyList())
    val stats = MutableStateFlow(Stats())
    val scanning = MutableStateFlow(false)
    val found = MutableStateFlow(0)
    val opened = MutableStateFlow<List<String>>(emptyList())
    private val prefs = app.getSharedPreferences("buscador", 0)
    private var job: Job? = null
    private var started = false

    init { opened.value = prefs.getString("opened", "")!!.split('\n').filter { it.isNotBlank() } }

    fun start() {
        if (started) return
        started = true
        viewModelScope.launch {
            val cached = withContext(Dispatchers.IO) { Scanner.loadCache(getApplication()) }
            if (cached.isNotEmpty()) publish(cached)
            // Con índice reciente no se vuelve a recorrer todo: la búsqueda es instantánea.
            val fresh = System.currentTimeMillis() - prefs.getLong("scanned", 0) < 15 * 60_000L
            if (cached.isEmpty() || !fresh) rescan()
        }
    }

    private suspend fun publish(list: List<FileItem>) {
        stats.value = withContext(Dispatchers.Default) { Scanner.stats(list) }
        files.value = list
    }

    fun rescan() {
        job?.cancel()
        job = viewModelScope.launch {
            scanning.value = true
            found.value = 0
            val ctx = getApplication<Application>()
            val list = withContext(Dispatchers.IO) { Scanner.scan(Scanner.roots(ctx)) { found.value = it } }
            publish(list)
            scanning.value = false
            withContext(Dispatchers.IO) { Scanner.saveCache(ctx, list) }
            prefs.edit().putLong("scanned", System.currentTimeMillis()).apply()
        }
    }

    fun markOpened(item: FileItem) {
        val l = (listOf(item.path) + opened.value.filter { it != item.path }).take(30)
        opened.value = l
        prefs.edit().putString("opened", l.joinToString("\n")).apply()
    }

    fun delete(item: FileItem): Boolean {
        val ok = File(item.path).delete()
        if (ok) viewModelScope.launch {
            publish(files.value.filter { it.path != item.path })
            opened.value = opened.value.filter { it != item.path }
        }
        return ok
    }
}
