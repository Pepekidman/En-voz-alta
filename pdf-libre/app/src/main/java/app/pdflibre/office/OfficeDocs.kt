package app.pdflibre.office

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

data class ParaItem(
    val id: Long,
    val seg: Int,            // índice del párrafo original; -1 si es nuevo
    val anchor: Int,         // para nuevos: índice del párrafo original tras el cual se inserta
    val text: String,        // texto editable
    val fullText: String,    // texto completo (exportar)
    val runs: List<RunView>,
    val bold: Boolean,
    val italic: Boolean,
    val origBold: Boolean,
    val origItalic: Boolean,
    val heading: Int,
    val bullet: Boolean,
    val align: String?,
    val images: List<String>,
    val inCell: Boolean,
    val edited: Boolean = false,
) {
    val isNew get() = seg < 0
}

/** Una parte XML con párrafos editables (el cuerpo de un .docx o una diapositiva de un .pptx). */
class XmlPart(val path: String, private val xml: String, val spec: ParaSpec) {
    private val segs = ParaXml.parse(xml, spec)
    private var nextId = 1L
    val items = mutableStateListOf<ParaItem>()
    var dirty by mutableStateOf(false)
        private set

    init {
        segs.forEachIndexed { i, s ->
            val firstRun = s.runs.firstOrNull { it.text.isNotEmpty() } ?: s.runs.firstOrNull()
            val b = firstRun?.bold ?: false
            val it = firstRun?.italic ?: false
            items += ParaItem(nextId++, i, i, s.editText, s.text, s.runs, b, it, b, it, s.heading, s.bullet, s.align, s.images, s.inCell)
        }
    }

    private fun idx(id: Long) = items.indexOfFirst { it.id == id }

    fun edit(id: Long, text: String, bold: Boolean, italic: Boolean) {
        val i = idx(id)
        if (i < 0) return
        val p = items[i]
        if (p.text == text && p.bold == bold && p.italic == italic) return
        items[i] = p.copy(
            text = text, fullText = text, bold = bold, italic = italic, edited = true,
            runs = listOf(RunView(text, bold, italic)),
        )
        dirty = true
    }

    fun delete(id: Long) {
        val i = idx(id)
        if (i < 0) return
        items.removeAt(i)
        dirty = true
    }

    fun addAfter(id: Long, text: String): Long? {
        val i = idx(id)
        if (i < 0) return null
        val prev = items[i]
        val anchor = if (prev.seg >= 0) prev.seg else prev.anchor
        val n = ParaItem(
            nextId++, -1, anchor, text, text, listOf(RunView(text)), false, false, false, false,
            0, prev.bullet, null, emptyList(), prev.inCell, edited = true,
        )
        items.add(i + 1, n)
        dirty = true
        return n.id
    }

    fun plainText(): String = items.joinToString("\n") { it.fullText }

    fun render(): String {
        if (!dirty) return xml
        val bySeg = items.filter { !it.isNew }.associateBy { it.seg }
        val newsByAnchor = items.filter { it.isNew }.groupBy { it.anchor }
        val sb = StringBuilder(xml.length + 256)
        var pos = 0
        for ((i, seg) in segs.withIndex()) {
            sb.append(xml, pos, seg.start)
            pos = seg.end
            val segXml = xml.substring(seg.start, seg.end)
            val it = bySeg[i]
            when {
                it == null -> if (seg.keep) sb.append(ParaXml.rewrite(segXml, spec, "", null, null))
                it.edited -> sb.append(
                    ParaXml.rewrite(
                        segXml, spec, it.text,
                        if (it.bold != it.origBold) it.bold else null,
                        if (it.italic != it.origItalic) it.italic else null,
                    )
                )
                else -> sb.append(segXml)
            }
            newsByAnchor[i]?.forEach { n ->
                var p = ParaXml.newParagraph(spec, n.text, if (n.bullet) ParaXml.pPrOf(segXml, spec) else null)
                if (n.bold || n.italic) p = ParaXml.rewrite(p, spec, n.text, n.bold, n.italic)
                sb.append(p)
            }
        }
        sb.append(xml, pos, xml.length)
        return sb.toString()
    }
}

sealed class OfficeDoc {
    abstract val kind: OfficeKind
    abstract val dirty: Boolean
    abstract fun save(): ByteArray
}

class DocxDoc(private val pkg: OfficePackage) : OfficeDoc() {
    override val kind = OfficeKind.DOCX
    private val mainPath: String = pkg.text("_rels/.rels")?.let { rels ->
        Regex("<Relationship\\b[^>]*>").findAll(rels)
            .firstOrNull { Xml.attr(it.value, "Type")?.endsWith("/officeDocument") == true }
            ?.let { Xml.attr(it.value, "Target") }
            ?.let { OfficePackage.resolve("", it) }
    }?.takeIf { pkg.entries.containsKey(it) } ?: "word/document.xml"
    private val xml = pkg.text(mainPath) ?: error("Documento Word sin contenido")
    val part = XmlPart(mainPath, xml, ParaSpec.docx(xml))
    private val rels = pkg.relationships(mainPath)

    override val dirty get() = part.dirty

    fun image(rid: String): ByteArray? = rels[rid]?.let { pkg.entries[it] }

    override fun save(): ByteArray {
        pkg.put(mainPath, part.render())
        return pkg.toBytes()
    }

    fun plainText() = part.plainText()

    companion object {
        fun empty(): DocxDoc {
            val p = OfficePackage()
            p.put("[Content_Types].xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>""")
            p.put("_rels/.rels", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>""")
            p.put("word/document.xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body><w:p><w:r><w:t></w:t></w:r></w:p><w:sectPr><w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="1417" w:right="1701" w:bottom="1417" w:left="1701" w:header="708" w:footer="708" w:gutter="0"/></w:sectPr></w:body></w:document>""")
            return DocxDoc(p)
        }
    }
}

class PptxDoc(private val pkg: OfficePackage) : OfficeDoc() {
    override val kind = OfficeKind.PPTX
    val slides: List<XmlPart>

    init {
        val pres = pkg.text("ppt/presentation.xml") ?: error("Presentación sin contenido")
        val rels = pkg.relationships("ppt/presentation.xml")
        var paths = Regex("<(?:\\w+:)?sldId\\b[^>]*>").findAll(pres)
            .mapNotNull { Xml.attr(it.value, "r:id") ?: Xml.attr(it.value, "id")?.let { _ -> null } }
            .mapNotNull { rels[it] }.filter { pkg.entries.containsKey(it) }.toList()
        if (paths.isEmpty()) {
            paths = pkg.entries.keys.filter { Regex("ppt/slides/slide\\d+\\.xml").matches(it) }
                .sortedBy { Regex("\\d+").find(it.substringAfterLast('/'))!!.value.toInt() }
        }
        slides = paths.map { p -> val x = pkg.text(p)!!; XmlPart(p, x, ParaSpec.pptx(x)) }
    }

    override val dirty get() = slides.any { it.dirty }

    override fun save(): ByteArray {
        slides.forEach { if (it.dirty) pkg.put(it.path, it.render()) }
        return pkg.toBytes()
    }

    fun plainText() = slides.mapIndexed { i, s -> "Diapositiva ${i + 1}\n" + s.plainText() }.joinToString("\n\n")
}
