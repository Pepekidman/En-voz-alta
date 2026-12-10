package app.pdflibre

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import app.pdflibre.office.*
import java.io.File

class Session(
    val work: File,
    val name: String,
    val sourceUri: Uri?,
    val renderer: PageRenderer,
    val sizes: List<Pair<Float, Float>>,
) {
    val pageCount get() = sizes.size
    fun copy(name: String = this.name, sourceUri: Uri? = this.sourceUri) =
        Session(work, name, sourceUri, renderer, sizes)
}

class OfficeSession(val doc: OfficeDoc, val name: String, val sourceUri: Uri?, val isNew: Boolean = false) {
    val dirty get() = isNew || doc.dirty
}

class PasswordRequest(val file: File, val name: String, val uri: Uri?, val wrong: Boolean = false)

class AppViewModel(private val app: Application) : AndroidViewModel(app) {

    private val recentsStore = Recents(app)

    var screen by mutableStateOf<Screen>(Screen.Home)
    var session by mutableStateOf<Session?>(null)
    var busy by mutableStateOf<String?>(null)
    var message by mutableStateOf<String?>(null)
    var recents by mutableStateOf(recentsStore.load())
    var passwordRequest by mutableStateOf<PasswordRequest?>(null)

    /** Hay cambios que aún no se escribieron en el archivo de origen. */
    var unsaved by mutableStateOf(false)

    /** Nombre sugerido para "Guardar como"; la interfaz lo consume y lo pone en null. */
    var saveAsRequest by mutableStateOf<String?>(null)

    // ---- edición
    val annots = mutableStateListOf<Annot>()
    var tool by mutableStateOf(Tool.VIEW)
    var color by mutableStateOf(0xFF1565C0.toInt())
    var penWidth by mutableStateOf(4f)       // milésimas del ancho de página
    var highlightWidth by mutableStateOf(24f)
    var textSize by mutableStateOf(20f)
    var selectedId by mutableStateOf<Long?>(null)
    var signature by mutableStateOf<Bitmap?>(loadSignature())
    private var nextId = 1L
    private var closeAfterSave = false

    val hasPendingChanges get() = (session != null && (unsaved || annots.isNotEmpty())) || (office?.dirty == true)

    // ---- Office
    var office by mutableStateOf<OfficeSession?>(null)
    var officeSaveAsRequest by mutableStateOf<String?>(null)
    private var pendingOfficeBytes: ByteArray? = null
    private var officeCloseAfterSave = false

    // ------------------------------------------------------------ utilidades

    fun toast(msg: String) { message = msg }

    private val opMutex = Mutex()

    /** Ejecuta una operación a la vez; si ya hay una en curso, se ignora la nueva. */
    private fun launchBusy(text: String, block: suspend () -> Unit) {
        if (busy != null) return
        busy = text
        viewModelScope.launch {
            try {
                opMutex.withLock { block() }
            } catch (e: Throwable) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                message = "Error: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                busy = null
            }
        }
    }

    private fun loadSignature(): Bitmap? = runCatching {
        val f = File(app.filesDir, "firma.png")
        if (f.exists()) BitmapFactory.decodeFile(f.absolutePath) else null
    }.getOrNull()

    fun saveSignature(bmp: Bitmap) {
        signature = bmp
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { File(app.filesDir, "firma.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        }
    }

    // ------------------------------------------------------------ abrir / cerrar

    /** Documento que el usuario quiere abrir pero hay cambios sin guardar en el actual. */
    var pendingOpen by mutableStateOf<Uri?>(null)

    fun openUri(uri: Uri) {
        if (hasPendingChanges) pendingOpen = uri else doOpen(uri)
    }

    fun confirmPendingOpen() {
        val u = pendingOpen ?: return
        pendingOpen = null
        pendingOfficeBytes = null
        officeCloseAfterSave = false
        doOpen(u)
    }

    private fun doOpen(uri: Uri) = launchBusy("Abriendo…") {
        val name = app.displayName(uri)
        val f = app.newWorkFile()
        try {
            app.copyUriToFile(uri, f)
        } catch (e: Exception) {
            f.delete()
            recentsStore.remove(uri.toString()).also { recents = it }
            error("No se pudo leer el archivo (puede que se haya movido o ya no haya permiso)")
        }
        val persisted = runCatching {
            app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }.isSuccess || runCatching {
            app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }.isSuccess
        val head = ByteArray(8)
        val n = withContext(Dispatchers.IO) { f.inputStream().use { it.read(head) } }
        when {
            n >= 2 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte() -> {
                if (openOffice(f, name, uri) && persisted) recents = recentsStore.add(uri, name)
            }
            n >= 4 && head[0] == 0xD0.toByte() && head[1] == 0xCF.toByte() && head[2] == 0x11.toByte() && head[3] == 0xE0.toByte() -> {
                f.delete()
                message = "Formato antiguo (.doc/.xls/.ppt): guárdalo como .docx/.xlsx/.pptx para abrirlo"
            }
            else -> {
                tryOpen(f, name, uri, unsavedFlag = false)
                if (session?.sourceUri == uri || persisted) recents = recentsStore.add(uri, name)
            }
        }
    }

    // ------------------------------------------------------------ Office

    private suspend fun openOffice(f: File, name: String, uri: Uri?): Boolean {
        try {
            val doc = withContext(Dispatchers.Default) { OfficePackage.open(OfficePackage.read(f)) }
            showOffice(OfficeSession(doc, name, uri))
            return true
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            message = "No se pudo abrir el archivo: ${e.message ?: "formato no compatible"}"
            return false
        } finally {
            f.delete()
        }
    }

    private fun showOffice(o: OfficeSession) {
        val oldPdf = session
        if (oldPdf != null) {
            session = null
            annots.clear()
            unsaved = false
            viewModelScope.launch(NonCancellable) { oldPdf.renderer.close(); oldPdf.work.delete() }
        }
        office = o
        screen = Screen.Office
    }

    fun newOffice(kind: OfficeKind) {
        val doc = when (kind) {
            OfficeKind.DOCX -> DocxDoc.empty()
            OfficeKind.XLSX -> XlsxDoc.empty()
            else -> return
        }
        showOffice(OfficeSession(doc, if (kind == OfficeKind.DOCX) "Nuevo documento.docx" else "Nueva hoja.xlsx", null, isNew = true))
    }

    fun closeOffice() {
        office = null
        pendingOfficeBytes = null
        screen = Screen.Home
    }

    private suspend fun writeBytes(uri: Uri, bytes: ByteArray) {
        val tmp = app.newWorkFile(".tmp")
        try {
            withContext(Dispatchers.IO) { tmp.writeBytes(bytes) }
            app.copyFileToUri(tmp, uri)
        } finally { tmp.delete() }
    }

    private suspend fun afterOfficeSaved(o: OfficeSession, bytes: ByteArray, uri: Uri, name: String) {
        pendingOfficeBytes = null
        if (officeCloseAfterSave) {
            officeCloseAfterSave = false
            closeOffice()
            return
        }
        // Se recarga desde lo guardado para que la edición continúe sobre el estado real
        val doc = withContext(Dispatchers.Default) { OfficePackage.open(OfficePackage.readBytes(bytes)) }
        office = OfficeSession(doc, name, uri)
        message = "Guardado"
    }

    fun saveOffice(andClose: Boolean = false) = launchBusy("Guardando…") {
        val o = office ?: return@launchBusy
        officeCloseAfterSave = andClose
        val bytes = withContext(Dispatchers.Default) { o.doc.save() }
        val uri = o.sourceUri
        if (uri == null) {
            pendingOfficeBytes = bytes
            officeSaveAsRequest = o.name
            return@launchBusy
        }
        try {
            writeBytes(uri, bytes)
        } catch (e: Exception) {
            pendingOfficeBytes = bytes
            officeSaveAsRequest = o.name
            message = "No se puede escribir en el archivo original; elige dónde guardar"
            return@launchBusy
        }
        afterOfficeSaved(o, bytes, uri, o.name)
    }

    fun requestOfficeSaveAs() = launchBusy("Preparando…") {
        val o = office ?: return@launchBusy
        officeCloseAfterSave = false
        pendingOfficeBytes = withContext(Dispatchers.Default) { o.doc.save() }
        officeSaveAsRequest = o.name
    }

    fun officeSaveAs(uri: Uri) = launchBusy("Guardando…") {
        val o = office ?: return@launchBusy
        val bytes = pendingOfficeBytes ?: withContext(Dispatchers.Default) { o.doc.save() }
        writeBytes(uri, bytes)
        runCatching {
            app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        val name = app.displayName(uri)
        recents = recentsStore.add(uri, name)
        afterOfficeSaved(o, bytes, uri, name)
    }

    fun cancelOfficeSaveAs() {
        pendingOfficeBytes = null
        officeCloseAfterSave = false
    }

    fun shareOffice() = launchBusy("Preparando…") {
        val o = office ?: return@launchBusy
        val bytes = withContext(Dispatchers.Default) { o.doc.save() }
        val dir = File(app.cacheDir, "share").apply { mkdirs() }
        val out = File(dir, o.name.replace(Regex("[\\\\/:*?\"<>|]"), "_"))
        withContext(Dispatchers.IO) { out.writeBytes(bytes) }
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", out)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = o.doc.kind.mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        app.startActivity(Intent.createChooser(send, "Compartir").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** PDF con el texto del documento (Word o PowerPoint), para guardarlo con [exportFile]. */
    suspend fun officePdfFile(): File? {
        val o = office ?: return null
        val text = when (val d = o.doc) {
            is DocxDoc -> d.plainText()
            is PptxDoc -> d.plainText()
            else -> return null
        }
        busy = "Creando PDF…"
        return try {
            val out = app.newWorkFile()
            PdfEngine.textToPdf("", text, 12f, out)
            out
        } catch (e: Exception) {
            message = "No se pudo crear el PDF: ${e.message}"
            null
        } finally { busy = null }
    }

    private suspend fun tryOpen(f: File, name: String, uri: Uri?, unsavedFlag: Boolean) {
        try {
            show(loadSession(f, name, uri), unsavedFlag)
        } catch (e: SecurityException) {
            passwordRequest = PasswordRequest(f, name, uri)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            f.delete()
            message = "No se pudo abrir el PDF (¿está dañado?)"
        }
    }

    private suspend fun loadSession(f: File, name: String, uri: Uri?): Session {
        val r = PageRenderer(f)
        try {
            if (r.pageCount == 0) error("sin páginas")
            return Session(f, name, uri, r, r.sizes())
        } catch (e: Throwable) {
            r.close()
            throw e
        }
    }

    private suspend fun show(s: Session, unsavedFlag: Boolean) {
        office = null
        val old = session
        session = s
        annots.clear()
        selectedId = null
        tool = Tool.VIEW
        unsaved = unsavedFlag
        screen = Screen.Viewer
        if (old != null && old.renderer !== s.renderer) {
            old.renderer.close()
            if (old.work != s.work) old.work.delete()
        }
    }

    fun submitPassword(pw: String) {
        val req = passwordRequest ?: return
        launchBusy("Descifrando…") {
            val out = app.newWorkFile()
            try {
                PdfEngine.decrypt(req.file, pw, out)
            } catch (e: InvalidPasswordException) {
                out.delete()
                passwordRequest = PasswordRequest(req.file, req.name, req.uri, wrong = true)
                return@launchBusy
            }
            passwordRequest = null
            req.file.delete()
            tryOpen(out, req.name, req.uri, unsavedFlag = false)
        }
    }

    fun cancelPassword() {
        passwordRequest?.file?.delete()
        passwordRequest = null
    }

    /** Abre un archivo recién generado (unir, imágenes, texto...). Queda pendiente de guardar. */
    fun openGenerated(file: File, name: String) = launchBusy("Abriendo…") {
        tryOpen(file, name, null, unsavedFlag = true)
    }

    fun newBlank() = launchBusy("Creando…") {
        val f = app.newWorkFile()
        PdfEngine.blank(f)
        tryOpen(f, "Nuevo documento.pdf", null, unsavedFlag = true)
    }

    fun closeDocument() {
        val old = session
        session = null
        annots.clear()
        selectedId = null
        unsaved = false
        tool = Tool.VIEW
        screen = Screen.Home
        if (old != null) viewModelScope.launch(NonCancellable) {
            old.renderer.close()
            old.work.delete()
        }
    }

    fun forgetRecent(uri: String) { recents = recentsStore.remove(uri) }

    // ------------------------------------------------------------ guardar

    /** Estampa las anotaciones pendientes en la copia de trabajo. */
    private suspend fun commit() {
        val s = session ?: return
        if (annots.isEmpty()) return
        val out = app.newWorkFile()
        PdfEngine.applyAnnots(s.work, out, annots.toList())
        val ns = try {
            loadSession(out, s.name, s.sourceUri)
        } catch (e: Throwable) {
            out.delete(); throw e
        }
        session = ns
        annots.clear()
        selectedId = null
        unsaved = true
        s.renderer.close()
        s.work.delete()
    }

    fun save() = launchBusy("Guardando…") {
        closeAfterSave = false
        commit()
        val s = session ?: return@launchBusy
        val uri = s.sourceUri
        if (uri == null) {
            saveAsRequest = ensurePdfName(s.name)
            return@launchBusy
        }
        try {
            app.copyFileToUri(s.work, uri)
            unsaved = false
            message = "Guardado"
        } catch (e: Exception) {
            // Sin permiso de escritura (p. ej. se abrió desde otra app): pedir destino
            saveAsRequest = ensurePdfName(s.name)
            message = "No se puede escribir en el archivo original; elige dónde guardar"
        }
    }

    fun requestSaveAs() = launchBusy("Preparando…") {
        closeAfterSave = false
        commit()
        saveAsRequest = ensurePdfName(session?.name ?: "documento.pdf")
    }

    fun saveAs(uri: Uri) = launchBusy("Guardando…") {
        val closeAfter = closeAfterSave
        closeAfterSave = false
        commit()
        val s = session ?: return@launchBusy
        app.copyFileToUri(s.work, uri)
        runCatching {
            app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        val name = app.displayName(uri)
        session = s.copy(name = name, sourceUri = uri)
        recents = recentsStore.add(uri, name)
        unsaved = false
        message = "Guardado como $name"
        if (closeAfter) closeDocument()
    }

    fun cancelSaveAs() { closeAfterSave = false }

    fun requestOrganize() = launchBusy("Preparando…") {
        commit()
        screen = Screen.Organize
    }

    /** Guarda y, si el usuario cierra, vuelve al inicio. */
    fun saveAndClose() = launchBusy("Guardando…") {
        commit()
        val s = session ?: return@launchBusy
        val uri = s.sourceUri
        if (uri == null) {
            closeAfterSave = true
            saveAsRequest = ensurePdfName(s.name)
            return@launchBusy
        }
        try {
            app.copyFileToUri(s.work, uri)
            closeDocument()
        } catch (e: Exception) {
            closeAfterSave = true
            saveAsRequest = ensurePdfName(s.name)
            message = "No se puede escribir en el archivo original; elige dónde guardar"
        }
    }

    /** Aplica las anotaciones pendientes y entrega el archivo listo (para imprimir). */
    fun prepareExport(onReady: (File, String) -> Unit) = launchBusy("Preparando…") {
        commit()
        val s = session ?: return@launchBusy
        onReady(s.work, ensurePdfName(s.name))
    }

    fun share() = launchBusy("Preparando…") {
        commit()
        val s = session ?: return@launchBusy
        val dir = File(app.cacheDir, "share").apply { mkdirs() }
        val out = File(dir, ensurePdfName(s.name.replace(Regex("[\\\\/:*?\"<>|]"), "_")))
        withContext(Dispatchers.IO) { s.work.copyTo(out, overwrite = true) }
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", out)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        app.startActivity(Intent.createChooser(send, "Compartir PDF").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    // ------------------------------------------------------------ páginas

    fun applyPages(specs: List<PageSpec>) = launchBusy("Aplicando cambios…") {
        commit()
        val s = session ?: return@launchBusy
        val out = app.newWorkFile()
        try {
            PdfEngine.rebuild(s.work, out, specs)
            val ns = loadSession(out, s.name, s.sourceUri)
            session = ns
            unsaved = true
            s.renderer.close()
            s.work.delete()
        } catch (e: Throwable) {
            out.delete(); throw e
        }
        screen = Screen.Viewer
    }

    /** Crea un PDF con solo las páginas elegidas y devuelve el archivo (para guardarlo como copia). */
    suspend fun extract(specs: List<PageSpec>): File? {
        var result: File? = null
        busy = "Extrayendo…"
        try {
            commit()
            val s = session ?: return null
            val out = app.newWorkFile()
            try {
                PdfEngine.rebuild(s.work, out, specs)
                result = out
            } catch (e: Throwable) {
                out.delete(); throw e
            }
        } catch (e: Throwable) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            message = "Error: ${e.message ?: e.javaClass.simpleName}"
        } finally {
            busy = null
        }
        return result
    }

    fun exportFile(file: File, uri: Uri) = launchBusy("Guardando…") {
        app.copyFileToUri(file, uri)
        file.delete()
        message = "Guardado ${app.displayName(uri)}"
    }

    suspend fun search(q: String): List<Pair<Int, String>> {
        val s = session ?: return emptyList()
        return PdfEngine.search(s.work, q)
    }

    // ------------------------------------------------------------ anotaciones

    private fun newId() = nextId++

    fun addInk(page: Int, pts: List<Offset>, highlight: Boolean) {
        if (pts.isEmpty()) return
        val w = (if (highlight) highlightWidth else penWidth) / 1000f
        annots += InkAnnot(newId(), page, pts, color, w, highlight)
    }

    fun addText(page: Int, pos: Offset, text: String) {
        if (text.isBlank()) return
        val a = TextAnnot(newId(), page, pos, text, color, textSize / 1000f)
        annots += a
        selectedId = a.id
    }

    fun updateText(id: Long, text: String) {
        val i = annots.indexOfFirst { it.id == id }
        val a = annots.getOrNull(i) as? TextAnnot ?: return
        if (text.isBlank()) annots.removeAt(i) else annots[i] = a.copy(text = text)
    }

    fun addImage(page: Int, pos: Offset, w: Float, bmp: Bitmap, opaque: Boolean) {
        val a = ImageAnnot(newId(), page, pos, w, bmp, opaque)
        annots += a
        selectedId = a.id
        tool = Tool.MOVE
    }

    fun placeSignature(page: Int, center: Offset, pageAspect: Float) {
        val sig = signature ?: return
        val w = 0.3f
        val hNorm = w * sig.height / sig.width * pageAspect // pageAspect = ancho/alto de la página
        val pos = Offset((center.x - w / 2).coerceIn(0f, 1f - w), (center.y - hNorm / 2).coerceIn(0f, (1f - hNorm).coerceAtLeast(0f)))
        addImage(page, pos, w, sig, opaque = false)
    }

    fun moveAnnot(id: Long, delta: Offset) {
        val i = annots.indexOfFirst { it.id == id }
        if (i < 0) return
        annots[i] = when (val a = annots[i]) {
            is TextAnnot -> a.copy(pos = a.pos + delta)
            is ImageAnnot -> a.copy(pos = a.pos + delta)
            is InkAnnot -> a.copy(points = a.points.map { it + delta })
        }
    }

    fun resizeSelected(factor: Float) {
        val id = selectedId ?: return
        val i = annots.indexOfFirst { it.id == id }
        if (i < 0) return
        annots[i] = when (val a = annots[i]) {
            is TextAnnot -> a.copy(size = (a.size * factor).coerceIn(0.008f, 0.2f))
            is ImageAnnot -> a.copy(w = (a.w * factor).coerceIn(0.05f, 1f))
            is InkAnnot -> a
        }
    }

    fun removeAnnot(id: Long) {
        annots.removeAll { it.id == id }
        if (selectedId == id) selectedId = null
    }

    fun undo() {
        val last = annots.removeLastOrNull() ?: return
        if (selectedId == last.id) selectedId = null
    }
}
