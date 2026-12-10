package app.pdflibre.office

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDate
import java.time.LocalDateTime

/** locked: fórmula compartida o de matriz; editarla dejaría huérfanas a las celdas dependientes. */
data class Cell(val display: String, val raw: String, val locked: Boolean = false)

class Sheet(val name: String, val path: String, val xml: String) {
    val cells = HashMap<Long, Cell>()
    val edits = LinkedHashMap<Long, String>()
    var maxRow = 0   // 1-based, 0 = vacía
    var maxCol = 0
    var rev by mutableIntStateOf(0)

    fun get(row: Int, col: Int): Cell? = cells[key(row, col)]

    companion object {
        fun key(row: Int, col: Int) = row.toLong() * 20000L + col
        fun row(k: Long) = (k / 20000L).toInt()
        fun col(k: Long) = (k % 20000L).toInt()
    }
}

class XlsxDoc(private val pkg: OfficePackage) : OfficeDoc() {
    override val kind = OfficeKind.XLSX
    val sheets: List<Sheet>
    private val wbPath = "xl/workbook.xml"
    private var changed by mutableStateOf(false)
    override val dirty get() = changed

    private var epoch: LocalDate = LocalDate.of(1899, 12, 30)
    private val sst: List<String>
    private val dateStyles: Set<Int>
    private val pctStyles: Set<Int>

    init {
        val wb = pkg.text(wbPath) ?: error("Libro de Excel sin contenido")
        val rels = pkg.relationships(wbPath)
        if (Regex("<(?:\\w+:)?workbookPr\\b[^>]*date1904=\"(1|true)\"").containsMatchIn(wb)) epoch = LocalDate.of(1904, 1, 1)
        sst = parseSharedStrings(pkg.text("xl/sharedStrings.xml"))
        val (dates, pcts) = parseStyles(pkg.text("xl/styles.xml"))
        dateStyles = dates; pctStyles = pcts
        sheets = Regex("<(?:\\w+:)?sheet\\b[^>]*>").findAll(wb).mapNotNull { m ->
            val name = Xml.attr(m.value, "name") ?: return@mapNotNull null
            val rid = Xml.attr(m.value, "r:id") ?: Regex("""\w+:id="([^"]+)"""").find(m.value)?.groupValues?.get(1)
            val path = rid?.let { rels[it] } ?: return@mapNotNull null
            val x = pkg.text(path) ?: return@mapNotNull null
            if (!Regex("<(?:\\w+:)?sheetData\\b").containsMatchIn(x)) return@mapNotNull null // hojas de gráfico
            Sheet(name, path, x)
        }.toList()
        sheets.forEach { parseSheet(it) }
    }

    // ------------------------------------------------------------------ lectura

    private fun parseSharedStrings(xml: String?): List<String> {
        if (xml == null) return emptyList()
        val pf = Xml.prefixFor(xml, MAIN) ?: ""
        return Xml.topLevel(xml, "${pf}si").map { sp ->
            val si = xml.substring(sp.start, sp.end).replace(Regex("<${pf}rPh\\b.*?</${pf}rPh>", RegexOption.DOT_MATCHES_ALL), "")
            Regex("<${pf}t(?=[\\s>])[^>]*?(?<!/)>(.*?)</${pf}t>", RegexOption.DOT_MATCHES_ALL).findAll(si)
                .joinToString("") { Xml.unescape(it.groupValues[1]) }
        }
    }

    private fun parseStyles(xml: String?): Pair<Set<Int>, Set<Int>> {
        if (xml == null) return emptySet<Int>() to emptySet()
        val custom = HashMap<Int, String>()
        Regex("<(?:\\w+:)?numFmt\\b[^>]*>").findAll(xml).forEach {
            val id = Xml.attr(it.value, "numFmtId")?.toIntOrNull() ?: return@forEach
            custom[id] = Xml.attr(it.value, "formatCode") ?: ""
        }
        val pf = Xml.prefixFor(xml, MAIN) ?: ""
        val cellXfs = Xml.topLevel(xml, "${pf}cellXfs").firstOrNull() ?: return emptySet<Int>() to emptySet()
        val dates = HashSet<Int>()
        val pcts = HashSet<Int>()
        val body = xml.substring(cellXfs.start, cellXfs.end)
        Regex("<${pf}xf\\b[^>]*>").findAll(body).forEachIndexed { i, m ->
            val id = Xml.attr(m.value, "numFmtId")?.toIntOrNull() ?: 0
            val code = custom[id]
            when {
                id in 9..10 -> pcts += i
                id in 14..22 || id in 27..36 || id in 45..47 || id in 50..58 -> dates += i
                code != null -> {
                    val c = code.replace(Regex("\"[^\"]*\""), "").replace(Regex("\\[[^\\]]*\\]"), "").replace(Regex("\\\\."), "")
                    if (Regex("[ymdhs]", RegexOption.IGNORE_CASE).containsMatchIn(c)) dates += i
                    else if (c.contains('%')) pcts += i
                }
            }
        }
        return dates to pcts
    }

    private fun fmtNum(v: String): String = try {
        BigDecimal(v.trim()).round(MathContext(12)).stripTrailingZeros().toPlainString()
    } catch (e: Exception) { v }

    private fun fmtDate(v: String): String = try {
        val d = v.trim().toDouble()
        val days = Math.floor(d).toLong()
        val frac = d - days
        val date = epoch.plusDays(days)
        if (frac > 1e-9) {
            val secs = Math.round(frac * 86400.0)
            val dt = LocalDateTime.of(date, java.time.LocalTime.MIDNIGHT).plusSeconds(secs)
            "%04d-%02d-%02d %02d:%02d".format(dt.year, dt.monthValue, dt.dayOfMonth, dt.hour, dt.minute)
        } else "%04d-%02d-%02d".format(date.year, date.monthValue, date.dayOfMonth)
    } catch (e: Exception) { v }

    private fun parseSheet(sh: Sheet) {
        val xml = sh.xml
        val pf = Xml.prefixFor(xml, MAIN) ?: ""
        val sd = Xml.topLevel(xml, "${pf}sheetData").firstOrNull() ?: return
        val rowSpans = Xml.topLevel(xml, "${pf}row", sd.start, sd.end)
        val startTag = Regex("^<[^>]*>")
        val fRe = Regex("<${pf}f(?=[\\s>])([^>]*?)(?<!/)>(.*?)</${pf}f>", RegexOption.DOT_MATCHES_ALL)
        val vRe = Regex("<${pf}v(?=[\\s>])[^>]*?(?<!/)>(.*?)</${pf}v>", RegexOption.DOT_MATCHES_ALL)
        val tRe = Regex("<${pf}t(?=[\\s>])[^>]*?(?<!/)>(.*?)</${pf}t>", RegexOption.DOT_MATCHES_ALL)
        var lastRow = 0
        for (rs in rowSpans) {
            val rowXml = xml.substring(rs.start, rs.end)
            val rowTag = startTag.find(rowXml)?.value ?: continue
            val rowNum = Xml.attr(rowTag, "r")?.toIntOrNull() ?: (lastRow + 1)
            lastRow = rowNum
            var lastCol = 0
            for (cs in Xml.topLevel(rowXml, "${pf}c")) {
                val c = rowXml.substring(cs.start, cs.end)
                val tag = startTag.find(c)!!.value
                val ref = Xml.attr(tag, "r")
                val (row, col) = (if (ref != null) parseRef(ref) else null) ?: (rowNum to (lastCol + 1))
                lastCol = col
                if (row != rowNum) continue
                val t = Xml.attr(tag, "t") ?: "n"
                val style = Xml.attr(tag, "s")?.toIntOrNull() ?: 0
                val fm = fRe.find(c)
                val f = fm?.groupValues?.get(2)?.let { Xml.unescape(it) }
                val fAttrs = fm?.groupValues?.get(1) ?: ""
                val locked = fm != null && (Regex("t=\"array\"").containsMatchIn(fAttrs) || (Regex("t=\"shared\"").containsMatchIn(fAttrs) && !f.isNullOrEmpty()))
                val v = vRe.find(c)?.groupValues?.get(1)?.let { Xml.unescape(it) }
                val display = when (t) {
                    "s" -> v?.toIntOrNull()?.let { sst.getOrNull(it) } ?: ""
                    "inlineStr" -> tRe.findAll(c).joinToString("") { Xml.unescape(it.groupValues[1]) }
                    "b" -> if (v == "1") "VERDADERO" else "FALSO"
                    "str", "e" -> v ?: ""
                    else -> when {
                        v == null -> ""
                        style in dateStyles -> fmtDate(v)
                        style in pctStyles -> v.toDoubleOrNull()?.let { fmtNum((BigDecimal(v.trim()).multiply(BigDecimal(100))).toPlainString()) + "%" } ?: v
                        else -> fmtNum(v)
                    }
                }
                val raw = when {
                    f != null && f.isNotEmpty() -> "=$f"
                    t == "n" && v != null && style !in dateStyles && style !in pctStyles -> v
                    else -> display
                }
                if (display.isEmpty() && raw.isEmpty()) continue
                sh.cells[Sheet.key(row, col)] = Cell(display.ifEmpty { raw }, raw, locked)
                if (row > sh.maxRow) sh.maxRow = row
                if (col > sh.maxCol) sh.maxCol = col
            }
        }
    }

    // ------------------------------------------------------------------ edición

    fun setCell(sheet: Int, row: Int, col: Int, input: String) {
        val sh = sheets[sheet]
        val k = Sheet.key(row, col)
        val cur = sh.cells[k]
        if (cur != null && (cur.locked || cur.raw == input)) return
        if (input.isEmpty()) sh.cells.remove(k) else sh.cells[k] = Cell(if (input.startsWith("'")) input.substring(1) else input, input)
        if (input.isNotEmpty()) {
            if (row > sh.maxRow) sh.maxRow = row
            if (col > sh.maxCol) sh.maxCol = col
        }
        sh.edits[k] = input
        sh.rev++
        changed = true
    }

    // ------------------------------------------------------------------ escritura

    override fun save(): ByteArray {
        if (changed) {
            for (sh in sheets) if (sh.edits.isNotEmpty()) pkg.put(sh.path, patchSheet(sh))
            forceRecalc()
            dropCalcChain()
        }
        return pkg.toBytes()
    }

    private fun forceRecalc() {
        val wb = pkg.text(wbPath) ?: return
        val pf = Xml.prefixFor(wb, MAIN) ?: ""
        val existing = Regex("<${pf}calcPr(?=[\\s/>])[^>]*>").find(wb)
        val out = if (existing != null) {
            var tag = existing.value
            tag = Regex("\\sfullCalcOnLoad=\"[^\"]*\"").replace(tag, "")
            tag = tag.replaceFirst(Regex("(/?>)$"), " fullCalcOnLoad=\"1\"$1")
            wb.replaceRange(existing.range, tag)
        } else {
            val before = Regex("<${pf}(?:oleSize|customWorkbookViews|pivotCaches|smartTagPr|smartTagTypes|webPublishing|fileRecoveryPr|webPublishObjects|extLst)\\b").find(wb)?.range?.first
                ?: wb.lastIndexOf("</${pf}workbook>")
            if (before < 0) return
            wb.substring(0, before) + "<${pf}calcPr fullCalcOnLoad=\"1\"/>" + wb.substring(before)
        }
        pkg.put(wbPath, out)
    }

    /** calcChain.xml listaría celdas que quizá ya no tienen fórmula (Excel pediría reparar el archivo). */
    private fun dropCalcChain() {
        val names = pkg.entries.keys.filter { it.endsWith("calcChain.xml") }
        if (names.isEmpty()) return
        names.forEach { pkg.entries.remove(it) }
        pkg.text("[Content_Types].xml")?.let { ct ->
            pkg.put("[Content_Types].xml", ct.replace(Regex("<Override\\b[^>]*calcChain[^>]*/>"), ""))
        }
        val relsName = "xl/_rels/workbook.xml.rels"
        pkg.text(relsName)?.let { r ->
            pkg.put(relsName, r.replace(Regex("<Relationship\\b[^>]*calcChain[^>]*/>"), ""))
        }
    }

    private fun cellXml(ref: String, styleAttr: String?, input: String, pf: String): String? {
        val s = if (styleAttr != null) " s=\"$styleAttr\"" else ""
        val value = input
        return when {
            value.isEmpty() -> if (styleAttr != null) "<${pf}c r=\"$ref\"$s/>" else null
            value.startsWith("=") && value.length > 1 ->
                "<${pf}c r=\"$ref\"$s><${pf}f>${Xml.escape(normalizeFormula(value.substring(1)))}</${pf}f></${pf}c>"
            value.startsWith("'") ->
                "<${pf}c r=\"$ref\"$s t=\"inlineStr\"><${pf}is><${pf}t xml:space=\"preserve\">${Xml.escape(value.substring(1))}</${pf}t></${pf}is></${pf}c>"
            else -> {
                val num = parseNumber(value)
                if (num != null) "<${pf}c r=\"$ref\"$s><${pf}v>$num</${pf}v></${pf}c>"
                else "<${pf}c r=\"$ref\"$s t=\"inlineStr\"><${pf}is><${pf}t xml:space=\"preserve\">${Xml.escape(value)}</${pf}t></${pf}is></${pf}c>"
            }
        }
    }

    /** Excel guarda las fórmulas en inglés y con coma: se traducen los nombres de función habituales en español. */
    private fun normalizeFormula(f: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < f.length) {
            val ch = f[i]
            if (ch == '"') { // literal de texto: se copia tal cual
                var j = i + 1
                while (j < f.length && !(f[j] == '"' && (j + 1 >= f.length || f[j + 1] != '"'))) j += if (f[j] == '"') 2 else 1
                sb.append(f, i, minOf(j + 1, f.length)); i = j + 1
            } else if (ch == ';') { sb.append(','); i++ }
            else if (ch.isLetter()) {
                var j = i
                while (j < f.length && (f[j].isLetterOrDigit() || f[j] == '.' || f[j] == '_')) j++
                val word = f.substring(i, j)
                if (j < f.length && f[j] == '(') sb.append(FN_ES[word.uppercase()] ?: word) else sb.append(word)
                i = j
            } else { sb.append(ch); i++ }
        }
        return sb.toString()
    }

    private fun parseNumber(s: String): String? {
        val t = s.trim()
        if (t.isEmpty() || t.length > 30) return null
        val norm = if (Regex("^-?\\d+,\\d+$").matches(t)) t.replace(',', '.') else t
        if (!Regex("^-?(\\d+(\\.\\d*)?|\\.\\d+)([eE][+-]?\\d+)?$").matches(norm)) return null
        if (Regex("^-?0\\d").containsMatchIn(norm)) return null // «007» se conserva como texto
        return norm
    }

    private fun patchSheet(sh: Sheet): String {
        var xml = sh.xml
        val pf = Xml.prefixFor(xml, MAIN) ?: ""
        var sd = Xml.topLevel(xml, "${pf}sheetData").firstOrNull() ?: return xml
        if (xml.substring(sd.start, sd.end).endsWith("/>")) {
            xml = xml.substring(0, sd.start) + "<${pf}sheetData></${pf}sheetData>" + xml.substring(sd.end)
            sd = Xml.topLevel(xml, "${pf}sheetData").first()
        }
        val openEnd = xml.indexOf('>', sd.start) + 1
        val closeStart = xml.lastIndexOf("</${pf}sheetData>")
        val inner = xml.substring(openEnd, closeStart)

        // filas existentes: número -> xml
        val rows = java.util.TreeMap<Int, String>()
        var lastRow = 0
        for (rs in Xml.topLevel(inner, "${pf}row")) {
            val rx = inner.substring(rs.start, rs.end)
            val n = Xml.attr(Regex("^<[^>]*>").find(rx)!!.value, "r")?.toIntOrNull() ?: (lastRow + 1)
            lastRow = n
            rows[n] = rx
        }
        val byRow = sh.edits.entries.groupBy { Sheet.row(it.key) }
        for ((rowNum, list) in byRow) {
            rows[rowNum] = patchRow(rows[rowNum], rowNum, list.associate { Sheet.col(it.key) to it.value }, pf)
        }
        val newInner = rows.values.joinToString("")
        return xml.substring(0, openEnd) + newInner + xml.substring(closeStart)
    }

    private fun patchRow(rowXml: String?, rowNum: Int, edits: Map<Int, String>, pf: String): String {
        var openTag = "<${pf}row r=\"$rowNum\">"
        val cells = java.util.TreeMap<Int, String>()
        val styles = HashMap<Int, String?>()
        if (rowXml != null) {
            val tag = Regex("^<[^>]*>").find(rowXml)!!.value
            openTag = tag.removeSuffix("/>").removeSuffix(">").let { it.replace(Regex("\\sspans=\"[^\"]*\""), "") }.trimEnd() + ">"
            if (!tag.endsWith("/>")) {
                val innerStart = tag.length
                val innerEnd = rowXml.lastIndexOf("</${pf}row>")
                val inner = rowXml.substring(innerStart, innerEnd)
                var lastCol = 0
                for (cs in Xml.topLevel(inner, "${pf}c")) {
                    val cx = inner.substring(cs.start, cs.end)
                    val ct = Regex("^<[^>]*>").find(cx)!!.value
                    val ref = Xml.attr(ct, "r")
                    val col = (if (ref != null) parseRef(ref)?.second else null) ?: (lastCol + 1)
                    lastCol = col
                    cells[col] = cx
                    styles[col] = Xml.attr(ct, "s")
                }
            }
        }
        for ((col, input) in edits) {
            val ref = colName(col) + rowNum
            val x = cellXml(ref, styles[col], input, pf)
            if (x == null) cells.remove(col) else cells[col] = x
        }
        return openTag + cells.values.joinToString("") + "</${pf}row>"
    }

    companion object {
        const val MAIN = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"

        private val FN_ES = mapOf(
            "SUMA" to "SUM", "PROMEDIO" to "AVERAGE", "SI" to "IF", "CONTAR" to "COUNT", "CONTARA" to "COUNTA",
            "REDONDEAR" to "ROUND", "Y" to "AND", "O" to "OR", "NO" to "NOT", "BUSCARV" to "VLOOKUP", "BUSCARH" to "HLOOKUP",
            "CONCATENAR" to "CONCATENATE", "HOY" to "TODAY", "AHORA" to "NOW", "CONTAR.SI" to "COUNTIF", "SUMAR.SI" to "SUMIF",
            "SI.ERROR" to "IFERROR", "LARGO" to "LEN", "ENTERO" to "INT", "MAYUSC" to "UPPER", "MINUSC" to "LOWER",
            "IZQUIERDA" to "LEFT", "DERECHA" to "RIGHT", "EXTRAE" to "MID", "ABS" to "ABS", "MAX" to "MAX", "MIN" to "MIN",
            "RAIZ" to "SQRT", "POTENCIA" to "POWER", "AÑO" to "YEAR", "MES" to "MONTH", "DIA" to "DAY", "TEXTO" to "TEXT",
        )

        fun parseRef(ref: String): Pair<Int, Int>? {
            val m = Regex("^([A-Za-z]+)(\\d+)$").find(ref) ?: return null
            var col = 0
            for (ch in m.groupValues[1].uppercase()) col = col * 26 + (ch - 'A' + 1)
            return m.groupValues[2].toInt() to col
        }

        fun colName(col: Int): String {
            var c = col
            val sb = StringBuilder()
            while (c > 0) { val r = (c - 1) % 26; sb.append('A' + r); c = (c - 1) / 26 }
            return sb.reverse().toString()
        }

        fun empty(): XlsxDoc {
            val p = OfficePackage()
            p.put("[Content_Types].xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/></Types>""")
            p.put("_rels/.rels", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>""")
            p.put("xl/workbook.xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Hoja1" sheetId="1" r:id="rId1"/></sheets></workbook>""")
            p.put("xl/_rels/workbook.xml.rels", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/></Relationships>""")
            p.put("xl/worksheets/sheet1.xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData/></worksheet>""")
            return XlsxDoc(p)
        }
    }
}
