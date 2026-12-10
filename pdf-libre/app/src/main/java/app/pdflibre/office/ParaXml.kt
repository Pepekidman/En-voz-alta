package app.pdflibre.office

/** Etiquetas de párrafos según el formato: Word usa w:p/w:r/w:t y PowerPoint a:p/a:r/a:t. */
class ParaSpec(val pf: String, val docx: Boolean, val cell: String) {
    val p = pf + "p"
    val r = pf + "r"
    val t = pf + "t"
    val br = pf + "br"
    val tab = pf + "tab"
    val pPr = pf + "pPr"
    val rPr = pf + "rPr"

    companion object {
        const val NS_W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
        const val NS_A = "http://schemas.openxmlformats.org/drawingml/2006/main"
        fun docx(xml: String) = ParaSpec(Xml.prefixFor(xml, NS_W) ?: "w:", true, (Xml.prefixFor(xml, NS_W) ?: "w:") + "tc")
        fun pptx(xml: String) = ParaSpec(Xml.prefixFor(xml, NS_A) ?: "a:", false, (Xml.prefixFor(xml, NS_A) ?: "a:") + "tc")
    }
}

data class RunView(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val color: Int? = null,      // 0xRRGGBB
    val sizePt: Float? = null,
)

data class ParaSeg(
    val start: Int,
    val end: Int,
    val text: String,            // texto completo (para exportar)
    val editText: String,        // texto editable: sin enlaces, campos, cuadros de texto ni saltos de página
    val runs: List<RunView>,
    val heading: Int,
    val bullet: Boolean,
    val align: String?,
    val images: List<String>,    // ids de relación de las imágenes
    val inCell: Boolean,
    val keep: Boolean,           // no se puede eliminar del XML (sección, celda, etc.): se vacía
)

object ParaXml {
    private const val PROTECTED_DOCX = "<w:drawing|<w:pict|<w:object|<w:fldChar|<w:instrText|<mc:AlternateContent|ReferenceMark|<w:footnoteReference|<w:endnoteReference|<w:sym "
    private val PROT = Regex(PROTECTED_DOCX)

    private fun textRegex(s: ParaSpec) = Regex(
        "<${s.t}(?=[\\s>])[^>]*?(?<!/)>(.*?)</${s.t}>|<${s.tab}\\s*/>|<${s.br}(?=[\\s/>])[^>]*>",
        RegexOption.DOT_MATCHES_ALL,
    )

    /** Runs que no se deben tocar al editar el párrafo: enlaces, campos, cuadros de texto, saltos de página, imágenes. */
    fun protectedRuns(seg: String, s: ParaSpec, runs: List<Span>): BooleanArray {
        val prot = BooleanArray(runs.size)
        if (!s.docx) return prot
        val links = Xml.topLevel(seg, "w:hyperlink") + Xml.topLevel(seg, "w:fldSimple") + Xml.topLevel(seg, "w:smartTag") + Xml.topLevel(seg, "w:sdt")
        var depth = 0
        runs.forEachIndexed { i, r ->
            val x = seg.substring(r.start, r.end)
            val begins = Regex("<w:fldChar[^>]*w:fldCharType=\"begin\"").findAll(x).count()
            val ends = Regex("<w:fldChar[^>]*w:fldCharType=\"end\"").findAll(x).count()
            depth += begins
            prot[i] = depth > 0 || begins > 0 || ends > 0 || PROT.containsMatchIn(x) ||
                Regex("<w:br[^>]*w:type=\"(page|column)\"").containsMatchIn(x) ||
                links.any { r.start >= it.start && r.end <= it.end }
            depth = maxOf(0, depth - ends)
        }
        return prot
    }

    fun textOf(seg: String, s: ParaSpec): String {
        val sb = StringBuilder()
        for (m in textRegex(s).findAll(seg)) {
            val g = m.value
            when {
                g.startsWith("<${s.tab}") -> sb.append('\t')
                g.startsWith("<${s.br}") -> if (!g.contains("type=\"page\"")) sb.append('\n')
                else -> sb.append(Xml.unescape(m.groupValues[1]))
            }
        }
        return sb.toString()
    }

    private fun flagDocx(rPr: String, name: String): Boolean {
        val m = Regex("<w:$name(?=[\\s/>])[^>]*>").find(rPr) ?: return false
        val v = Xml.attr(m.value, "w:val")
        return v == null || !(v == "0" || v == "false" || v == "off")
    }

    private fun runView(run: String, s: ParaSpec): RunView {
        val text = textOf(run, s)
        if (s.docx) {
            val rPr = Regex("<w:rPr(?=[\\s>])[^>]*?(?<!/)>.*?</w:rPr>", RegexOption.DOT_MATCHES_ALL).find(run)?.value ?: ""
            val color = Regex("<w:color(?=[\\s/>])[^>]*>").find(rPr)?.let { Xml.attr(it.value, "w:val") }
                ?.takeIf { it.length == 6 }?.toIntOrNull(16)
            val sz = Regex("<w:sz(?=[\\s/>])[^>]*>").find(rPr)?.let { Xml.attr(it.value, "w:val") }?.toFloatOrNull()?.div(2f)
            val u = Regex("<w:u(?=[\\s/>])[^>]*>").find(rPr)?.let { Xml.attr(it.value, "w:val") }
            return RunView(text, flagDocx(rPr, "b"), flagDocx(rPr, "i"), u != null && u != "none", color, sz)
        }
        val tag = Regex("<${s.rPr}(?=[\\s/>])[^>]*>").find(run)?.value ?: ""
        fun on(a: String) = Xml.attr(tag, a).let { it == "1" || it == "true" }
        val color = Regex("<a:srgbClr[^>]*>").find(run)?.let { Xml.attr(it.value, "val") }?.takeIf { it.length == 6 }?.toIntOrNull(16)
        val sz = Xml.attr(tag, "sz")?.toFloatOrNull()?.div(100f)
        val u = Xml.attr(tag, "u")
        return RunView(text, on("b"), on("i"), u != null && u != "none", color, sz)
    }

    /** Párrafos de nivel superior de [xml] (también los de celdas de tabla). */
    fun parse(xml: String, s: ParaSpec): List<ParaSeg> {
        val cells = Xml.topLevel(xml, s.cell)
        return Xml.topLevel(xml, s.p).map { sp ->
            val seg = xml.substring(sp.start, sp.end)
            val runs = Xml.topLevel(seg, s.r).map { runView(seg.substring(it.start, it.end), s) }
            val pPr = Regex("<${s.pPr}(?=[\\s>])[^>]*?(?<!/)>.*?</${s.pPr}>|<${s.pPr}(?=[\\s/>])[^>]*/>", RegexOption.DOT_MATCHES_ALL).find(seg)?.value ?: ""
            var heading = 0
            var bullet = false
            var align: String? = null
            if (s.docx) {
                val style = Regex("<w:pStyle(?=[\\s/>])[^>]*>").find(pPr)?.let { Xml.attr(it.value, "w:val") } ?: ""
                heading = when {
                    Regex("(?i)^(heading|titulo|título|ttulo)\\s*(\\d)").find(style)?.let { it.groupValues[2].toIntOrNull() } != null ->
                        Regex("(?i)^(heading|titulo|título|ttulo)\\s*(\\d)").find(style)!!.groupValues[2].toInt()
                    style.equals("Title", true) -> 1
                    style.equals("Subtitle", true) -> 2
                    else -> 0
                }
                bullet = pPr.contains("<w:numPr") || Regex("(?i)^(list|prrafodelista|listparagraph)").containsMatchIn(style)
                align = Regex("<w:jc(?=[\\s/>])[^>]*>").find(pPr)?.let { Xml.attr(it.value, "w:val") }
            } else {
                bullet = pPr.contains("<a:buChar") || pPr.contains("<a:buAutoNum")
                align = Regex("<a:pPr(?=[\\s/>])[^>]*>").find(pPr)?.let { Xml.attr(it.value, "algn") }
            }
            val images = Regex("""r:(?:embed|id)="([^"]+)"""").findAll(seg).map { it.groupValues[1] }.toList()
                .filter { seg.contains("<w:drawing") || seg.contains("<w:pict") || seg.contains("<a:blip") }
            val inCell = cells.any { sp.start >= it.start && sp.end <= it.end }
            val runSpans = Xml.topLevel(seg, s.r)
            val prot = protectedRuns(seg, s, runSpans)
            val editText = if (s.docx) runSpans.filterIndexed { i, _ -> !prot[i] }.joinToString("") { textOf(seg.substring(it.start, it.end), s) } else textOf(seg, s)
            val after = xml.substring(sp.end, minOf(xml.length, sp.end + 80)).trimStart()
            val atEnd = after.startsWith("<w:sectPr") || after.startsWith("</w:body")
            ParaSeg(
                sp.start, sp.end, textOf(seg, s), editText, runs, heading, bullet, align, images, inCell,
                keep = inCell || !s.docx || atEnd || Regex("<w:(sectPr|fldChar|instrText|bookmarkStart|bookmarkEnd|commentRangeStart|commentRangeEnd|fldSimple)").containsMatchIn(seg),
            )
        }
    }

    // ------------------------------------------------------------------ reescritura

    private fun xmlText(t: String) = Xml.escape(t)

    private fun docxRuns(text: String, rPr: String): String {
        // saltos de línea -> <w:br/>, tabulaciones -> <w:tab/>
        val sb = StringBuilder("<w:r>").append(rPr)
        val lines = text.split("\n")
        lines.forEachIndexed { li, line ->
            if (li > 0) sb.append("<w:br/>")
            line.split("\t").forEachIndexed { ti, piece ->
                if (ti > 0) sb.append("<w:tab/>")
                if (piece.isNotEmpty()) sb.append("<w:t xml:space=\"preserve\">").append(xmlText(piece)).append("</w:t>")
            }
        }
        return sb.append("</w:r>").toString()
    }

    private fun pptxRuns(text: String, rPr: String, pf: String): String {
        val sb = StringBuilder()
        text.replace("\t", "    ").split("\n").forEachIndexed { i, line ->
            if (i > 0) sb.append("<${pf}br/>")
            sb.append("<${pf}r>").append(rPr).append("<${pf}t>").append(xmlText(line)).append("</${pf}t></${pf}r>")
        }
        return sb.toString()
    }

    private val DOCX_ORDER_AFTER_B = listOf("rStyle", "rFonts", "b", "bCs")

    /** Inserta/quita <w:b/> y <w:i/> respetando el orden habitual de hijos de rPr. */
    private fun docxFlags(rPrIn: String, bold: Boolean?, italic: Boolean?): String {
        var rPr = rPrIn
        fun remove(name: String) { rPr = Regex("<w:$name(?=[\\s/>])[^>]*?/>").replace(rPr, "") }
        fun insert(name: String, after: List<String>) {
            if (rPr.isEmpty()) { rPr = "<w:rPr><w:$name/></w:rPr>"; return }
            var pos = Regex("<w:rPr(?=[\\s>])[^>]*>").find(rPr)?.range?.last?.plus(1) ?: return
            for (a in after) Regex("<w:$a(?=[\\s/>])[^>]*?/>").find(rPr)?.let { pos = maxOf(pos, it.range.last + 1) }
            rPr = rPr.substring(0, pos) + "<w:$name/>" + rPr.substring(pos)
        }
        if (rPr.endsWith("/>") && rPr.startsWith("<w:rPr")) rPr = "" // <w:rPr/> vacío
        if (bold != null) { remove("b"); if (bold) insert("b", listOf("rStyle", "rFonts")) }
        if (italic != null) { remove("i"); if (italic) insert("i", DOCX_ORDER_AFTER_B) }
        return rPr
    }

    private fun pptxFlags(rPrIn: String, bold: Boolean?, italic: Boolean?, pf: String): String {
        var rPr = rPrIn
        if (rPr.isEmpty()) rPr = "<${pf}rPr lang=\"es-ES\" dirty=\"0\"/>"
        val open = Regex("<${pf}rPr(?=[\\s/>])[^>]*>").find(rPr) ?: return rPr
        var tag = open.value
        fun setAttr(name: String, v: Boolean?) {
            if (v == null) return
            tag = Regex("\\s$name=\"[^\"]*\"").replace(tag, "")
            tag = tag.replaceFirst(Regex("(/?>)$"), " $name=\"${if (v) 1 else 0}\"$1")
        }
        setAttr("b", bold); setAttr("i", italic)
        return rPr.replaceRange(open.range, tag)
    }

    /** Devuelve el texto XML del párrafo con [newText] (conserva imágenes, campos y propiedades del párrafo). */
    fun rewrite(seg: String, s: ParaSpec, newText: String, bold: Boolean?, italic: Boolean?): String {
        var src = seg
        // <w:p/> vacío -> <w:p></w:p>
        if (src.endsWith("/>") && !src.contains("</${s.p}>")) {
            src = src.removeSuffix("/>").trimEnd() + "></${s.p}>"
        }
        if (!s.docx) {
            // saltos y campos al nivel del párrafo: el texto nuevo ya incluye sus propios saltos
            src = src.replace(Regex("<${s.pf}fld(?=[\\s>])[^>]*?(?<!/)>.*?</${s.pf}fld>", RegexOption.DOT_MATCHES_ALL), "")
                .replace(Regex("<${s.pf}br(?=[\\s/>])[^>]*?/>"), "")
                .replace(Regex("<${s.pf}br(?=[\\s>])[^>]*?(?<!/)>.*?</${s.pf}br>", RegexOption.DOT_MATCHES_ALL), "")
        }
        val runs = Xml.topLevel(src, s.r)
        val prot = protectedRuns(src, s, runs)
        val textRuns = runs.filterIndexed { i, sp ->
            !prot[i] && textRegex(s).containsMatchIn(src.substring(sp.start, sp.end))
        }
        val first = textRuns.firstOrNull()
        val oldRPr = first?.let {
            val r = src.substring(it.start, it.end)
            if (s.docx) Regex("<w:rPr(?=[\\s>])[^>]*?(?<!/)>.*?</w:rPr>", RegexOption.DOT_MATCHES_ALL).find(r)?.value ?: ""
            else Regex("<${s.rPr}(?=[\\s/>])[^>]*?(?:/>|>.*?</${s.rPr}>)", RegexOption.DOT_MATCHES_ALL).find(r)?.value ?: ""
        } ?: ""
        val newRun = if (s.docx) docxRuns(newText, docxFlags(oldRPr, bold, italic))
        else pptxRuns(newText, pptxFlags(oldRPr, bold, italic, s.pf), s.pf)
        if (first == null) {
            val endPara = src.indexOf("<${s.pf}endParaRPr").takeIf { it >= 0 } ?: src.lastIndexOf("</${s.p}>")
            return src.substring(0, endPara) + newRun + src.substring(endPara)
        }
        val sb = StringBuilder()
        var pos = 0
        for (r in textRuns) {
            sb.append(src, pos, r.start)
            if (r === first) sb.append(newRun)
            pos = r.end
        }
        sb.append(src, pos, src.length)
        return sb.toString()
    }

    /** Párrafo nuevo (sin formato propio salvo viñeta heredada en Word). */
    fun newParagraph(s: ParaSpec, text: String, copyPPr: String?): String =
        if (s.docx) "<w:p>${copyPPr ?: ""}${docxRuns(text, "")}</w:p>"
        else "<${s.p}>${pptxRuns(text, "<${s.pf}rPr lang=\"es-ES\" dirty=\"0\"/>", s.pf)}</${s.p}>"

    fun pPrOf(seg: String, s: ParaSpec): String? {
        if (!s.docx) return null
        val pPr = Regex("<w:pPr(?=[\\s>])[^>]*?(?<!/)>.*?</w:pPr>", RegexOption.DOT_MATCHES_ALL).find(seg)?.value ?: return null
        if (!pPr.contains("<w:numPr") || pPr.contains("<w:sectPr")) return null
        return pPr.replace(Regex("<w:rPr(?=[\\s>])[^>]*?(?<!/)>.*?</w:rPr>", RegexOption.DOT_MATCHES_ALL), "")
    }
}
