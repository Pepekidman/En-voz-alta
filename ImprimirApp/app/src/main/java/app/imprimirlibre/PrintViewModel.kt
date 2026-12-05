package app.imprimirlibre

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.imprimirlibre.doc.DocSource
import app.imprimirlibre.doc.Docx
import app.imprimirlibre.doc.FlowSource
import app.imprimirlibre.doc.ImageSource
import app.imprimirlibre.doc.PdfSource
import app.imprimirlibre.doc.SheetRenderer
import app.imprimirlibre.ipp.IppClient
import app.imprimirlibre.ipp.Printer
import app.imprimirlibre.ipp.PrinterCaps
import app.imprimirlibre.ipp.PrinterDiscovery
import app.imprimirlibre.model.PrintSettings
import app.imprimirlibre.print.PrintJob
import app.imprimirlibre.print.SystemPrint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

class PrintViewModel(private val app: Application) : AndroidViewModel(app) {
    val printers = mutableStateListOf<Printer>()
    var selected by mutableStateOf<Printer?>(null); private set
    var caps by mutableStateOf<PrinterCaps?>(null); private set
    var capsMessage by mutableStateOf<String?>(null); private set
    var searching by mutableStateOf(false); private set

    var docName by mutableStateOf<String?>(null); private set
    var docInfo by mutableStateOf(""); private set
    var source by mutableStateOf<DocSource?>(null); private set
    var settings by mutableStateOf(PrintSettings()); private set

    var previewSheet by mutableIntStateOf(0); private set
    var sheetCount by mutableIntStateOf(0); private set
    var preview by mutableStateOf<Bitmap?>(null); private set
    var rangeError by mutableStateOf<String?>(null); private set

    var status by mutableStateOf<String?>(null); private set
    var statusIsError by mutableStateOf(false); private set
    var progress by mutableStateOf<Float?>(null); private set
    var printing by mutableStateOf(false); private set

    private val prefs = app.getSharedPreferences("imprimir", Context.MODE_PRIVATE)
    private val renderLock = Mutex()
    private var previewJob: Job? = null
    private var capsJob: Job? = null
    private val discovery = PrinterDiscovery(app, onFound = { p -> viewModelScope.launch { addPrinter(p) } }, onBusy = { b -> viewModelScope.launch { searching = b } })

    init {
        loadSaved()
        search()
    }

    // ---------- impresoras ----------

    fun search() { discovery.start(viewModelScope) }

    private fun addPrinter(p: Printer) {
        val i = printers.indexOfFirst { it.id == p.id }
        if (i >= 0) {
            // si ya estaba, conservar la variante sin TLS salvo que la nueva tenga más información
            val old = printers[i]
            if (old.secure && !p.secure) printers[i] = p
            return
        }
        printers.add(p)
        if (selected == null && prefs.getString("last", null) == p.id) select(p)
    }

    fun select(p: Printer) {
        selected = p
        prefs.edit().putString("last", p.id).apply()
        caps = null; capsMessage = "Consultando impresora…"
        capsJob?.cancel()
        capsJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val c = IppClient.getCaps(p)
                withContext(Dispatchers.Main) { caps = c; capsMessage = null }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { capsMessage = "No se pudieron leer las capacidades (${e.message ?: "sin respuesta"}). Se intentará imprimir igualmente." }
            }
        }
    }

    fun addManual(text: String) {
        viewModelScope.launch(Dispatchers.IO) {
            withContext(Dispatchers.Main) { setStatus("Buscando impresora en $text…", false) }
            val p = try { PrinterDiscovery.parseManual(text) } catch (_: Exception) { null }
            withContext(Dispatchers.Main) {
                if (p == null) setStatus("No se encontró una impresora IPP en esa dirección", true)
                else {
                    setStatus(null, false)
                    addPrinter(p); select(p)
                    saveManual(p)
                }
            }
        }
    }

    private fun saveManual(p: Printer) {
        val set = prefs.getStringSet("manual", emptySet())!!.toMutableSet()
        set.add("${p.host}|${p.port}|${p.path}|${p.secure}|${p.name}")
        prefs.edit().putStringSet("manual", set).apply()
    }

    private fun loadSaved() {
        for (s in prefs.getStringSet("manual", emptySet())!!) {
            val f = s.split('|')
            if (f.size >= 5) printers.add(Printer(f[0], f[1].toIntOrNull() ?: 631, f[2], f[3].toBoolean(), f[4], manual = true))
        }
        printers.firstOrNull { it.id == prefs.getString("last", null) }?.let { select(it) }
    }

    // ---------- documento ----------

    private fun setStatus(msg: String?, error: Boolean) { status = msg; statusIsError = error }

    private fun displayName(uri: Uri): String = try {
        app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    } catch (_: Exception) { null } ?: (uri.lastPathSegment ?: "documento")

    fun load(uris: List<Uri>) {
        if (uris.isEmpty()) return
        setStatus("Abriendo documento…", false)
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { open(uris) }
                renderLock.withLock { withContext(Dispatchers.IO) { source?.close() } }
                source = result.first
                docName = result.second
                docInfo = result.third
                settings = settings.copy(rangeText = "")
                previewSheet = 0
                setStatus(result.fourth, false)
                refreshPreview(0)
            } catch (e: Exception) {
                setStatus("No se pudo abrir: ${e.message ?: e.javaClass.simpleName}", true)
            }
        }
    }

    private data class Opened(val first: DocSource, val second: String, val third: String, val fourth: String?)

    private fun open(uris: List<Uri>): Opened {
        val dir = File(app.cacheDir, "docs").apply { deleteRecursively(); mkdirs() }
        val names = uris.map { displayName(it) }
        val kinds = uris.mapIndexed { i, u -> kindOf(names[i], app.contentResolver.getType(u)) }
        val files = uris.mapIndexed { i, u ->
            File(dir, "f$i").also { f ->
                (app.contentResolver.openInputStream(u) ?: throw IllegalStateException("No se pudo leer el archivo"))
                    .use { ins -> f.outputStream().use { ins.copyTo(it) } }
            }
        }
        var note: String? = null
        if (kinds.all { it == "image" }) {
            val src = ImageSource(files)
            return Opened(src, if (uris.size == 1) names[0] else "${uris.size} imágenes", "${uris.size} imagen(es)", note)
        }
        if (uris.size > 1) note = "Se abrió solo el primer archivo (varios archivos solo se admiten con imágenes)"
        val name = names[0]
        return when (kinds[0]) {
            "pdf" -> PdfSource(files[0]).let { Opened(it, name, "PDF · ${it.pageCount} página(s)", note) }
            "docx" -> Docx.load(files[0]).let { Opened(it, name, "Word · ${it.pageCount} página(s) (vista aproximada)", note) }
            "txt" -> FlowSource.fromText(readText(files[0])).let { Opened(it, name, "Texto · ${it.pageCount} página(s)", note) }
            "doc" -> throw IllegalArgumentException("El formato .doc antiguo no se admite. Guárdalo como .docx o PDF.")
            "image" -> ImageSource(listOf(files[0])).let { Opened(it, name, "Imagen", note) }
            else -> throw IllegalArgumentException("Formato no compatible. Usa PDF, imágenes, .docx o texto.")
        }
    }

    private fun readText(f: File): String {
        val b = f.readBytes()
        return try {
            Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(b)).toString()
        } catch (_: Exception) { String(b, Charsets.ISO_8859_1) }
    }

    private fun kindOf(name: String, mime: String?): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when {
            mime == "application/pdf" || ext == "pdf" -> "pdf"
            ext == "docx" || mime == "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> "docx"
            ext == "doc" || mime == "application/msword" -> "doc"
            ext == "txt" || mime == "text/plain" -> "txt"
            mime?.startsWith("image/") == true || ext in setOf("jpg", "jpeg", "png", "webp", "bmp", "gif", "heic", "heif") -> "image"
            else -> "?"
        }
    }

    // ---------- ajustes y vista previa ----------

    fun update(f: (PrintSettings) -> PrintSettings) {
        settings = f(settings)
        refreshPreview(250)
    }

    fun showSheet(i: Int) {
        previewSheet = i.coerceIn(0, (sheetCount - 1).coerceAtLeast(0))
        refreshPreview(0)
    }

    private fun refreshPreview(delayMs: Long) {
        previewJob?.cancel()
        val src = source ?: return
        val s = settings
        val want = previewSheet
        previewJob = viewModelScope.launch {
            if (delayMs > 0) delay(delayMs)
            try {
                val bmp = renderLock.withLock {
                    withContext(Dispatchers.Default) {
                        val r = SheetRenderer(src, s)
                        val idx = want.coerceIn(0, r.sheetCount - 1)
                        withContext(Dispatchers.Main) { sheetCount = r.sheetCount; previewSheet = idx }
                        r.render(idx, 90, false)
                    }
                }
                rangeError = null
                preview = bmp
            } catch (e: IllegalArgumentException) {
                rangeError = e.message
            } catch (e: Exception) {
                rangeError = "No se pudo generar la vista previa: ${e.message}"
            }
        }
    }

    // ---------- imprimir ----------

    fun print() {
        val src = source ?: return
        val p = selected ?: run { setStatus("Elige una impresora", true); return }
        if (printing) return
        val s = settings
        val name = docName ?: "Documento"
        val c = caps
        printing = true
        setStatus(null, false)
        progress = 0f
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                try {
                    renderLock.withLock {
                        PrintJob.run(app, p, c, SheetRenderer(src, s), s, name) { msg, pr ->
                            viewModelScope.launch { status = msg; statusIsError = false; progress = pr }
                        }
                    }
                } catch (e: IllegalArgumentException) {
                    PrintJob.Result(false, e.message ?: "Ajustes inválidos")
                }
            }
            printing = false
            progress = null
            setStatus(res.message, !res.ok)
        }
    }

    fun systemPrint() {
        val src = source ?: return
        try {
            SystemPrint.start(app.applicationContext.let { ctxFromActivity ?: it }, docName ?: "Documento", src, settings)
        } catch (e: Exception) {
            setStatus("No se pudo abrir la impresión del sistema: ${e.message}", true)
        }
    }

    /** El PrintManager necesita un contexto de actividad. */
    var ctxFromActivity: Context? = null

    override fun onCleared() {
        discovery.stop()
        try { source?.close() } catch (_: Exception) {}
    }
}
