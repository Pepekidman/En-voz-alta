package app.pdflibre.office

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

enum class OfficeKind(val label: String, val ext: String, val mime: String) {
    DOCX("Word", "docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
    XLSX("Excel", "xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
    PPTX("PowerPoint", "pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation"),
}

/** Paquete OOXML (zip) en memoria. Las partes que no se editan se vuelven a escribir byte a byte. */
class OfficePackage(val entries: LinkedHashMap<String, ByteArray> = LinkedHashMap()) {

    fun text(name: String): String? = entries[name]?.toString(Charsets.UTF_8)
    fun put(name: String, text: String) { entries[name] = text.toByteArray(Charsets.UTF_8) }

    fun kind(): OfficeKind? = when {
        entries.containsKey("word/document.xml") -> OfficeKind.DOCX
        entries.containsKey("xl/workbook.xml") -> OfficeKind.XLSX
        entries.containsKey("ppt/presentation.xml") -> OfficeKind.PPTX
        else -> null
    }

    fun toBytes(): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zip ->
            val names = entries.keys.sortedBy { if (it == "[Content_Types].xml") 0 else 1 } // se conserva el resto del orden
            for (n in names) {
                zip.putNextEntry(ZipEntry(n))
                zip.write(entries.getValue(n))
                zip.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    /** Relaciones (id -> destino absoluto dentro del paquete) de una parte, p. ej. "word/document.xml". */
    fun relationships(part: String): Map<String, String> {
        val dir = part.substringBeforeLast('/', "")
        val relsName = (if (dir.isEmpty()) "" else "$dir/") + "_rels/" + part.substringAfterLast('/') + ".rels"
        val xml = text(relsName) ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        Regex("<Relationship\\b[^>]*>").findAll(xml).forEach { m ->
            val id = Xml.attr(m.value, "Id") ?: return@forEach
            val target = Xml.attr(m.value, "Target") ?: return@forEach
            if (Xml.attr(m.value, "TargetMode") == "External") return@forEach
            out[id] = resolve(dir, Xml.unescape(target))
        }
        return out
    }

    companion object {
        const val MAX_TOTAL = 300L * 1024 * 1024

        fun read(file: File): OfficePackage {
            val map = LinkedHashMap<String, ByteArray>()
            var total = 0L
            ZipInputStream(file.inputStream().buffered()).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    if (e.isDirectory) continue
                    val bytes = zip.readBytes()
                    total += bytes.size
                    if (total > MAX_TOTAL) error("El archivo es demasiado grande")
                    map[e.name] = bytes
                }
            }
            return OfficePackage(map)
        }

        fun readBytes(bytes: ByteArray): OfficePackage {
            val map = LinkedHashMap<String, ByteArray>()
            ZipInputStream(bytes.inputStream()).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    if (!e.isDirectory) map[e.name] = zip.readBytes()
                }
            }
            return OfficePackage(map)
        }

        fun open(pkg: OfficePackage): OfficeDoc = when (pkg.kind()) {
            OfficeKind.DOCX -> DocxDoc(pkg)
            OfficeKind.XLSX -> XlsxDoc(pkg)
            OfficeKind.PPTX -> PptxDoc(pkg)
            null -> error("No es un documento de Word, Excel o PowerPoint compatible")
        }

        fun resolve(baseDir: String, target: String): String {
            if (target.startsWith("/")) return target.removePrefix("/")
            val parts = ArrayList<String>()
            if (baseDir.isNotEmpty()) parts.addAll(baseDir.split('/'))
            for (p in target.split('/')) {
                when (p) {
                    "", "." -> {}
                    ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
                    else -> parts.add(p)
                }
            }
            return parts.joinToString("/")
        }
    }
}
