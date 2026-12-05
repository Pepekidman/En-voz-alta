package app.imprimirlibre.doc

import android.graphics.Color
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

/** Lector de .docx: texto con formato, listas, tablas e imágenes en línea. No es un motor Word completo. */
object Docx {
    private class Props {
        var bold: Boolean? = null; var italic: Boolean? = null; var underline: Boolean? = null; var strike: Boolean? = null
        var size: Float? = null; var color: Int? = null; var family: Int? = null; var vert: Int? = null
        var jc: Int? = null; var before: Float? = null; var after: Float? = null; var line: Float? = null
        var left: Float? = null; var right: Float? = null; var first: Float? = null; var hanging: Float? = null
        var numId: Int? = null; var ilvl: Int? = null; var pageBreakBefore: Boolean? = null

        fun overlay(o: Props) {
            o.bold?.let { bold = it }; o.italic?.let { italic = it }; o.underline?.let { underline = it }
            o.strike?.let { strike = it }; o.size?.let { size = it }; o.color?.let { color = it }
            o.family?.let { family = it }; o.vert?.let { vert = it }; o.jc?.let { jc = it }
            o.before?.let { before = it }; o.after?.let { after = it }; o.line?.let { line = it }
            o.left?.let { left = it }; o.right?.let { right = it }; o.first?.let { first = it }
            o.hanging?.let { hanging = it }; o.numId?.let { numId = it }; o.ilvl?.let { ilvl = it }
            o.pageBreakBefore?.let { pageBreakBefore = it }
        }

        fun copy(): Props = Props().also { it.overlay(this) }
    }

    private class StyleDef(val id: String, val basedOn: String?, val props: Props)
    private class Level(val fmt: String, val text: String, val left: Float?, val hanging: Float?)

    private fun parse(bytes: ByteArray): Element? = try {
        val f = DocumentBuilderFactory.newInstance()
        f.isNamespaceAware = false
        try { f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) } catch (_: Exception) {}
        f.newDocumentBuilder().parse(bytes.inputStream()).documentElement
    } catch (_: Exception) { null }

    private fun kids(e: Element, tag: String): List<Element> {
        val out = ArrayList<Element>()
        var n: Node? = e.firstChild
        while (n != null) { if (n is Element && n.tagName == tag) out.add(n); n = n.nextSibling }
        return out
    }

    private fun kid(e: Element?, tag: String): Element? = e?.let { kids(it, tag).firstOrNull() }

    private fun elems(e: Element): List<Element> {
        val out = ArrayList<Element>()
        var n: Node? = e.firstChild
        while (n != null) { if (n is Element) out.add(n); n = n.nextSibling }
        return out
    }

    private fun descendants(e: Element, tag: String, out: MutableList<Element> = ArrayList()): MutableList<Element> {
        for (c in elems(e)) { if (c.tagName == tag) out.add(c); descendants(c, tag, out) }
        return out
    }

    private fun attr(e: Element?, name: String): String? = e?.getAttribute(name)?.takeIf { it.isNotEmpty() }
    private fun tw(v: String?): Float? = v?.toFloatOrNull()?.div(20f)

    private fun toggle(e: Element?): Boolean? {
        e ?: return null
        val v = attr(e, "w:val") ?: return true
        return !(v == "0" || v == "false" || v == "off")
    }

    private fun family(name: String?): Int? {
        val n = name?.lowercase() ?: return null
        return when {
            Regex("courier|consolas|mono|lucida console|menlo").containsMatchIn(n) -> 2
            Regex("times|georgia|cambria|garamond|palatino|book|minion|serif").containsMatchIn(n) && !n.contains("sans") -> 1
            else -> 0
        }
    }

    private fun readRPr(r: Element?, p: Props) {
        r ?: return
        kid(r, "w:b")?.let { p.bold = toggle(it) }
        kid(r, "w:i")?.let { p.italic = toggle(it) }
        kid(r, "w:strike")?.let { p.strike = toggle(it) }
        kid(r, "w:u")?.let { p.underline = attr(it, "w:val") != "none" }
        attr(kid(r, "w:sz"), "w:val")?.toFloatOrNull()?.let { p.size = it / 2f }
        attr(kid(r, "w:color"), "w:val")?.let { c ->
            if (c.length == 6) try { p.color = Color.parseColor("#$c") } catch (_: Exception) {}
        }
        kid(r, "w:rFonts")?.let { f -> family(attr(f, "w:ascii") ?: attr(f, "w:hAnsi"))?.let { p.family = it } }
        attr(kid(r, "w:vertAlign"), "w:val")?.let { p.vert = when (it) { "superscript" -> 1; "subscript" -> -1; else -> 0 } }
    }

    private fun readPPr(pp: Element?, p: Props) {
        pp ?: return
        attr(kid(pp, "w:jc"), "w:val")?.let { p.jc = when (it) { "center" -> 1; "right", "end" -> 2; "both", "distribute" -> 3; else -> 0 } }
        kid(pp, "w:spacing")?.let { s ->
            tw(attr(s, "w:before"))?.let { p.before = it }
            tw(attr(s, "w:after"))?.let { p.after = it }
            attr(s, "w:line")?.toFloatOrNull()?.let { l -> if (attr(s, "w:lineRule") in listOf(null, "auto")) p.line = l / 240f }
        }
        kid(pp, "w:ind")?.let { i ->
            (tw(attr(i, "w:left")) ?: tw(attr(i, "w:start")))?.let { p.left = it }
            (tw(attr(i, "w:right")) ?: tw(attr(i, "w:end")))?.let { p.right = it }
            tw(attr(i, "w:firstLine"))?.let { p.first = it }
            tw(attr(i, "w:hanging"))?.let { p.hanging = it }
        }
        kid(pp, "w:numPr")?.let { n ->
            attr(kid(n, "w:numId"), "w:val")?.toIntOrNull()?.let { p.numId = it }
            attr(kid(n, "w:ilvl"), "w:val")?.toIntOrNull()?.let { p.ilvl = it }
        }
        kid(pp, "w:pageBreakBefore")?.let { p.pageBreakBefore = toggle(it) }
        readRPr(kid(pp, "w:rPr"), p) // propiedades del marcador de párrafo
    }

    fun load(file: File): FlowSource {
        ZipFile(file).use { zip ->
            fun read(name: String): ByteArray? = zip.getEntry(name)?.let { e -> zip.getInputStream(e).use { it.readBytes() } }
            val docEl = parse(read("word/document.xml") ?: throw IllegalArgumentException("No es un .docx válido"))
                ?: throw IllegalArgumentException("No se pudo leer el documento")
            val body = kid(docEl, "w:body") ?: throw IllegalArgumentException("Documento vacío")

            // relaciones (imágenes)
            val rels = HashMap<String, String>()
            read("word/_rels/document.xml.rels")?.let { parse(it) }?.let { r ->
                for (rel in kids(r, "Relationship")) {
                    val id = attr(rel, "Id") ?: continue
                    val t = attr(rel, "Target") ?: continue
                    rels[id] = if (t.startsWith("/")) t.trimStart('/') else "word/$t"
                }
            }

            // estilos
            val defaults = Props()
            val styles = HashMap<String, StyleDef>()
            read("word/styles.xml")?.let { parse(it) }?.let { st ->
                kid(st, "w:docDefaults")?.let { d ->
                    readRPr(kid(kid(d, "w:rPrDefault"), "w:rPr"), defaults)
                    readPPr(kid(kid(d, "w:pPrDefault"), "w:pPr"), defaults)
                }
                for (s in kids(st, "w:style")) {
                    val id = attr(s, "w:styleId") ?: continue
                    val p = Props()
                    readPPr(kid(s, "w:pPr"), p)
                    readRPr(kid(s, "w:rPr"), p)
                    styles[id] = StyleDef(id, attr(kid(s, "w:basedOn"), "w:val"), p)
                }
            }
            if (defaults.size == null) defaults.size = 11f
            fun resolveStyle(id: String?): Props {
                val chain = ArrayList<StyleDef>()
                var cur = id
                var guard = 0
                while (cur != null && guard++ < 12) { val s = styles[cur] ?: break; chain.add(0, s); cur = s.basedOn }
                val out = defaults.copy()
                chain.forEach { out.overlay(it.props) }
                return out
            }

            // numeración
            val abstract = HashMap<Int, HashMap<Int, Level>>()
            val numToAbs = HashMap<Int, Int>()
            read("word/numbering.xml")?.let { parse(it) }?.let { nm ->
                for (a in kids(nm, "w:abstractNum")) {
                    val id = attr(a, "w:abstractNumId")?.toIntOrNull() ?: continue
                    val lv = HashMap<Int, Level>()
                    for (l in kids(a, "w:lvl")) {
                        val il = attr(l, "w:ilvl")?.toIntOrNull() ?: continue
                        val ind = kid(kid(l, "w:pPr"), "w:ind")
                        lv[il] = Level(attr(kid(l, "w:numFmt"), "w:val") ?: "decimal", attr(kid(l, "w:lvlText"), "w:val") ?: "%1.",
                            tw(attr(ind, "w:left")), tw(attr(ind, "w:hanging")))
                    }
                    abstract[id] = lv
                }
                for (n in kids(nm, "w:num")) {
                    val id = attr(n, "w:numId")?.toIntOrNull() ?: continue
                    attr(kid(n, "w:abstractNumId"), "w:val")?.toIntOrNull()?.let { numToAbs[id] = it }
                }
            }
            val counters = HashMap<Int, IntArray>()

            fun label(numId: Int, ilvl: Int): Pair<String, Level?> {
                val lv = abstract[numToAbs[numId]]?.get(ilvl)
                val c = counters.getOrPut(numId) { IntArray(10) }
                c[ilvl]++
                for (k in ilvl + 1 until c.size) c[k] = 0
                if (lv == null) return Pair("•", null)
                if (lv.fmt == "bullet") return Pair(if (ilvl % 2 == 0) "•" else "–", lv)
                var t = lv.text
                for (k in 0..ilvl) {
                    val n = c[k]
                    val s = when (abstract[numToAbs[numId]]?.get(k)?.fmt) {
                        "lowerLetter" -> ('a' + (n - 1) % 26).toString()
                        "upperLetter" -> ('A' + (n - 1) % 26).toString()
                        "lowerRoman" -> roman(n).lowercase()
                        "upperRoman" -> roman(n)
                        else -> n.toString()
                    }
                    t = t.replace("%${k + 1}", s)
                }
                return Pair(t, lv)
            }

            fun styleOf(p: Props) = RunStyle(
                bold = p.bold == true, italic = p.italic == true, underline = p.underline == true, strike = p.strike == true,
                sizePt = p.size ?: 11f, color = p.color ?: Color.BLACK, family = p.family ?: 0, vertAlign = p.vert ?: 0
            )

            fun image(el: Element): Inline.Image? {
                val blip = descendants(el, "a:blip").firstOrNull()
                val id = attr(blip, "r:embed") ?: attr(descendants(el, "v:imagedata").firstOrNull(), "r:id") ?: return null
                val target = rels[id] ?: return null
                val data = read(target) ?: return null
                val ext = descendants(el, "wp:extent").firstOrNull()
                val w = (attr(ext, "cx")?.toFloatOrNull() ?: 0f) / 12700f
                val h = (attr(ext, "cy")?.toFloatOrNull() ?: 0f) / 12700f
                return Inline.Image(data, w, h)
            }

            fun runs(container: Element, base: Props, out: MutableList<Inline>) {
                for (c in elems(container)) when (c.tagName) {
                    "w:r" -> {
                        val rp = base.copy()
                        attr(kid(kid(c, "w:rPr"), "w:rStyle"), "w:val")?.let { sid -> rp.overlay(resolveStyle(sid).also { it.jc = null; it.left = null }) }
                        readRPr(kid(c, "w:rPr"), rp)
                        val st = styleOf(rp)
                        val sb = StringBuilder()
                        fun flush() { if (sb.isNotEmpty()) { out.add(Inline.Text(sb.toString(), st)); sb.setLength(0) } }
                        for (x in elems(c)) when (x.tagName) {
                            "w:t" -> sb.append(x.textContent)
                            "w:tab" -> sb.append("    ")
                            "w:br", "w:cr" -> if (attr(x, "w:type") == "page") { flush(); out.add(Inline.PageBreak) } else sb.append('\n')
                            "w:noBreakHyphen" -> sb.append('-')
                            "w:drawing", "w:pict", "mc:AlternateContent" -> { flush(); image(x)?.let { out.add(it) } }
                        }
                        flush()
                    }
                    "w:hyperlink", "w:smartTag", "w:sdt", "w:sdtContent", "w:ins", "w:fldSimple" -> runs(c, base, out)
                }
            }

            fun paragraph(pEl: Element, inTable: Boolean): Para {
                val ppr = kid(pEl, "w:pPr")
                val sid = attr(kid(ppr, "w:pStyle"), "w:val")
                val props = resolveStyle(sid)
                val direct = Props()
                readPPr(ppr, direct)
                props.overlay(direct)
                val inl = ArrayList<Inline>()
                runs(pEl, props, inl)
                var prefix: String? = null
                var left = props.left ?: 0f
                var hanging = props.hanging ?: 0f
                val numId = props.numId
                if (numId != null && numId != 0) {
                    val (lab, lv) = label(numId, props.ilvl ?: 0)
                    prefix = lab
                    if (props.left == null) left = lv?.left ?: (36f * ((props.ilvl ?: 0) + 1))
                    if (props.hanging == null) hanging = lv?.hanging ?: 18f
                    left = (left - hanging).coerceAtLeast(0f)
                }
                return Para(
                    inlines = inl, align = props.jc ?: 0,
                    before = props.before ?: 0f, after = props.after ?: 0f,
                    indentLeft = left, indentRight = props.right ?: 0f,
                    firstLine = if (prefix == null) (props.first ?: 0f) else 0f, hanging = if (prefix != null) hanging else 0f,
                    lineMult = (props.line ?: 1f).coerceIn(0.8f, 3f),
                    prefix = prefix, prefixStyle = styleOf(props),
                    pageBreakBefore = props.pageBreakBefore == true
                )
            }

            fun table(tEl: Element): Table {
                val grid = kid(tEl, "w:tblGrid")?.let { g -> kids(g, "w:gridCol").mapNotNull { tw(attr(it, "w:w")) } } ?: emptyList()
                val tblPr = kid(tEl, "w:tblPr")
                val bordersEl = kid(tblPr, "w:tblBorders")
                var borders = bordersEl != null && elems(bordersEl).any { attr(it, "w:val") !in listOf(null, "nil", "none") }
                val styleName = attr(kid(tblPr, "w:tblStyle"), "w:val")
                if (!borders && styleName != null && styleName.contains("Grid", true)) borders = true
                val rows = kids(tEl, "w:tr").map { tr ->
                    kids(tr, "w:tc").map { tc ->
                        val span = attr(kid(kid(tc, "w:tcPr"), "w:gridSpan"), "w:val")?.toIntOrNull() ?: 1
                        Cell(kids(tc, "w:p").map { paragraph(it, true) }, span)
                    }
                }
                return Table(grid, rows, borders)
            }

            val blocks = ArrayList<Block>()
            fun walk(container: Element) {
                for (c in elems(container)) when (c.tagName) {
                    "w:p" -> blocks.add(Block.P(paragraph(c, false)))
                    "w:tbl" -> blocks.add(Block.T(table(c)))
                    "w:sdt", "w:sdtContent", "w:customXml" -> walk(c)
                }
            }
            walk(body)

            val sect = kid(body, "w:sectPr")
            val pgSz = kid(sect, "w:pgSz")
            val mar = kid(sect, "w:pgMar")
            var pw = tw(attr(pgSz, "w:w")) ?: 595.3f
            var ph = tw(attr(pgSz, "w:h")) ?: 841.9f
            if (attr(pgSz, "w:orient") == "landscape" && pw < ph) { val t = pw; pw = ph; ph = t }
            val doc = FlowDoc(
                pw, ph,
                tw(attr(mar, "w:left")) ?: 72f, tw(attr(mar, "w:top")) ?: 72f,
                tw(attr(mar, "w:right")) ?: 72f, tw(attr(mar, "w:bottom")) ?: 72f,
                blocks
            )
            return FlowSource(doc)
        }
    }

    private fun roman(n: Int): String {
        val v = intArrayOf(1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1)
        val s = arrayOf("M", "CM", "D", "CD", "C", "XC", "L", "XL", "X", "IX", "V", "IV", "I")
        var x = n.coerceIn(1, 3999)
        val sb = StringBuilder()
        for (i in v.indices) while (x >= v[i]) { sb.append(s[i]); x -= v[i] }
        return sb.toString()
    }
}
