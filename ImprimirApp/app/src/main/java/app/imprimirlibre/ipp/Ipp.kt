package app.imprimirlibre.ipp

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

object IppTag {
    const val OPERATION = 0x01
    const val JOB = 0x02
    const val END = 0x03
    const val PRINTER = 0x04
    const val INTEGER = 0x21
    const val BOOLEAN = 0x22
    const val ENUM = 0x23
    const val TEXT = 0x41
    const val NAME = 0x42
    const val KEYWORD = 0x44
    const val URI = 0x45
    const val CHARSET = 0x47
    const val LANGUAGE = 0x48
    const val MIME = 0x49
    const val RESOLUTION = 0x32
    const val RANGE = 0x33
    const val BEG_COLLECTION = 0x34
    const val END_COLLECTION = 0x37
}

object IppOp {
    const val PRINT_JOB = 0x0002
    const val GET_JOB_ATTRIBUTES = 0x0009
    const val GET_PRINTER_ATTRIBUTES = 0x000B
}

/** Construye una petición IPP 1.1. */
class IppRequest(operation: Int, requestId: Int = 1) {
    private val bytes = ByteArrayOutputStream()
    private val out = DataOutputStream(bytes)

    init {
        out.writeByte(1); out.writeByte(1)
        out.writeShort(operation)
        out.writeInt(requestId)
    }

    fun group(tag: Int): IppRequest { out.writeByte(tag); return this }

    private fun attr(tag: Int, name: String, value: ByteArray): IppRequest {
        out.writeByte(tag)
        val n = name.toByteArray(Charsets.US_ASCII)
        out.writeShort(n.size); out.write(n)
        out.writeShort(value.size); out.write(value)
        return this
    }

    /** Valor adicional del atributo anterior (nombre vacío). */
    private fun more(tag: Int, value: ByteArray): IppRequest = attr(tag, "", value)

    fun string(tag: Int, name: String, value: String) = attr(tag, name, value.toByteArray(Charsets.UTF_8))
    fun keyword(name: String, value: String) = string(IppTag.KEYWORD, name, value)
    fun keywords(name: String, values: List<String>): IppRequest {
        values.forEachIndexed { i, v ->
            if (i == 0) keyword(name, v) else more(IppTag.KEYWORD, v.toByteArray(Charsets.UTF_8))
        }
        return this
    }
    fun uri(name: String, value: String) = string(IppTag.URI, name, value)
    fun charset(name: String, value: String) = string(IppTag.CHARSET, name, value)
    fun language(name: String, value: String) = string(IppTag.LANGUAGE, name, value)
    fun mime(name: String, value: String) = string(IppTag.MIME, name, value)
    fun name(name: String, value: String) = string(IppTag.NAME, name, value)
    fun integer(name: String, value: Int) = attr(IppTag.INTEGER, name, int4(value))
    fun enum(name: String, value: Int) = attr(IppTag.ENUM, name, int4(value))
    fun bool(name: String, value: Boolean) = attr(IppTag.BOOLEAN, name, byteArrayOf(if (value) 1 else 0))

    /** Cabecera estándar: charset, idioma e URI de la impresora. */
    fun standardHeader(printerUri: String): IppRequest {
        group(IppTag.OPERATION)
        charset("attributes-charset", "utf-8")
        language("attributes-natural-language", "es")
        uri("printer-uri", printerUri)
        return this
    }

    fun toBytes(): ByteArray {
        out.writeByte(IppTag.END)
        out.flush()
        return bytes.toByteArray()
    }

    private fun int4(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
}

data class IppResolution(val x: Int, val y: Int, val units: Int)

class IppResponse(val statusCode: Int, val requestId: Int, val groups: List<Pair<Int, Map<String, List<Any>>>>) {
    val ok: Boolean get() = statusCode < 0x0100

    fun attrs(groupTag: Int): Map<String, List<Any>> =
        groups.filter { it.first == groupTag }.fold(LinkedHashMap<String, List<Any>>()) { acc, g -> acc.putAll(g.second); acc }

    fun statusMessage(): String? =
        (attrs(IppTag.OPERATION)["status-message"]?.firstOrNull() as? String)

    fun describeStatus(): String = "0x%04x".format(statusCode) + (statusMessage()?.let { " ($it)" } ?: "")
}

object IppParser {
    fun parse(data: ByteArray): IppResponse {
        require(data.size >= 9) { "Respuesta IPP demasiado corta" }
        var p = 2
        fun u8() = data[p++].toInt() and 0xFF
        fun u16(): Int { val v = ((data[p].toInt() and 0xFF) shl 8) or (data[p + 1].toInt() and 0xFF); p += 2; return v }
        fun i32(at: Int): Int = ((data[at].toInt() and 0xFF) shl 24) or ((data[at + 1].toInt() and 0xFF) shl 16) or
            ((data[at + 2].toInt() and 0xFF) shl 8) or (data[at + 3].toInt() and 0xFF)

        val status = u16()
        val reqId = i32(p); p += 4
        val groups = ArrayList<Pair<Int, Map<String, List<Any>>>>()
        var current: LinkedHashMap<String, MutableList<Any>>? = null
        var currentTag = 0
        var name: String? = null
        var depth = 0

        while (p < data.size) {
            val tag = u8()
            if (tag < 0x10) {
                if (tag == IppTag.END) break
                current?.let { groups.add(Pair(currentTag, it)) }
                current = LinkedHashMap()
                currentTag = tag
                name = null
                depth = 0
                continue
            }
            if (p + 2 > data.size) break
            val nameLen = u16()
            if (p + nameLen + 2 > data.size) break
            val n = String(data, p, nameLen, Charsets.US_ASCII); p += nameLen
            val valLen = u16()
            if (p + valLen > data.size) break
            val vStart = p
            p += valLen

            if (tag == IppTag.BEG_COLLECTION) {
                if (depth == 0) {
                    if (nameLen > 0) name = n
                    name?.let { current?.getOrPut(it) { ArrayList() }?.add("<colección>") }
                }
                depth++
                continue
            }
            if (tag == IppTag.END_COLLECTION) { if (depth > 0) depth--; continue }
            if (depth > 0) continue
            if (nameLen > 0) name = n
            val key = name ?: continue
            val list = current?.getOrPut(key) { ArrayList() } ?: continue
            when (tag) {
                IppTag.INTEGER, IppTag.ENUM -> if (valLen == 4) list.add(i32(vStart))
                IppTag.BOOLEAN -> if (valLen == 1) list.add(data[vStart].toInt() != 0)
                IppTag.RESOLUTION -> if (valLen == 9) list.add(IppResolution(i32(vStart), i32(vStart + 4), data[vStart + 8].toInt()))
                IppTag.RANGE -> if (valLen == 8) list.add(i32(vStart)..i32(vStart + 4))
                else -> list.add(String(data, vStart, valLen, Charsets.UTF_8))
            }
        }
        current?.let { groups.add(Pair(currentTag, it)) }
        return IppResponse(status, reqId, groups)
    }
}

/** Capacidades relevantes de una impresora, extraídas de Get-Printer-Attributes. */
class PrinterCaps(
    val name: String?,
    val makeAndModel: String?,
    val formats: List<String>,
    val sides: List<String>,
    val colorSupported: Boolean?,
    val colorModes: List<String>,
    val media: List<String>,
    val qualities: List<Int>,
    val copiesMax: Int?,
    val pwgResolutions: List<Int>,
    val pwgTypes: List<String>,
    val scalings: List<String>,
    val urf: List<String> = emptyList()
) {
    val supportsPwg get() = formats.any { it.equals("image/pwg-raster", true) }
    val supportsPdf get() = formats.any { it.equals("application/pdf", true) }
    val supportsUrf get() = formats.any { it.equals("image/urf", true) }
    /** Resoluciones (ppp) declaradas en urf-supported (RS300, RS300-600…). */
    val urfDpis: List<Int> get() = urf.filter { it.startsWith("RS") }.flatMap { e ->
        val m = Regex("RS(\\d+)(?:-(\\d+))?").find(e) ?: return@flatMap emptyList<Int>()
        val a = m.groupValues[1].toInt(); val b = m.groupValues[2].toIntOrNull()
        if (b == null) listOf(a) else listOf(a, b) + (if (300 in a..b) listOf(300) else emptyList())
    }.distinct()
    val supportsJpeg get() = formats.any { it.equals("image/jpeg", true) }
    val supportsDuplex get() = sides.any { it.startsWith("two-sided") }

    companion object {
        fun from(r: IppResponse): PrinterCaps {
            val a = r.attrs(IppTag.PRINTER)
            fun strs(k: String) = a[k].orEmpty().filterIsInstance<String>()
            fun ints(k: String) = a[k].orEmpty().filterIsInstance<Int>()
            val dpis = a["pwg-raster-document-resolution-supported"].orEmpty()
                .filterIsInstance<IppResolution>().map { it.x }.distinct()
            val copies = a["copies-supported"]?.firstOrNull()
            return PrinterCaps(
                name = strs("printer-name").firstOrNull(),
                makeAndModel = strs("printer-make-and-model").firstOrNull(),
                formats = strs("document-format-supported"),
                sides = strs("sides-supported"),
                colorSupported = a["color-supported"]?.firstOrNull() as? Boolean,
                colorModes = strs("print-color-mode-supported"),
                media = strs("media-supported"),
                qualities = ints("print-quality-supported"),
                copiesMax = (copies as? IntRange)?.last,
                pwgResolutions = dpis,
                pwgTypes = strs("pwg-raster-document-type-supported"),
                scalings = strs("print-scaling-supported"),
                urf = strs("urf-supported")
            )
        }
    }
}
