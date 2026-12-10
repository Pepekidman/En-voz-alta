package app.pdflibre.office

import java.util.regex.Pattern

data class Span(val start: Int, val end: Int)

/** Utilidades de texto XML. No se usa DOM: se edita el texto del XML para conservar todo lo demás intacto. */
object Xml {
    private val PATTERNS = java.util.concurrent.ConcurrentHashMap<String, Pattern>()

    fun escape(s: String): String {
        val sb = StringBuilder(s.length + 8)
        for (ch in s) {
            when {
                ch == '&' -> sb.append("&amp;")
                ch == '<' -> sb.append("&lt;")
                ch == '>' -> sb.append("&gt;")
                ch == '"' -> sb.append("&quot;")
                ch.code < 0x20 && ch != '\t' && ch != '\n' && ch != '\r' -> {}
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private val ENT = Regex("&(#x[0-9a-fA-F]+|#[0-9]+|lt|gt|amp|quot|apos);")
    fun unescape(s: String): String {
        if (s.indexOf('&') < 0) return s
        return ENT.replace(s) { m ->
            when (val g = m.groupValues[1]) {
                "lt" -> "<"; "gt" -> ">"; "amp" -> "&"; "quot" -> "\""; "apos" -> "'"
                else -> runCatching {
                    val cp = if (g.startsWith("#x")) g.substring(2).toInt(16) else g.substring(1).toInt()
                    String(Character.toChars(cp))
                }.getOrDefault(m.value)
            }
        }
    }

    /** Valor de un atributo dentro de una etiqueta de apertura. */
    fun attr(tag: String, name: String): String? {
        val m = Regex("""(?:^|[\s<])${Regex.escape(name)}\s*=\s*(?:"([^"]*)"|'([^']*)')""").find(tag) ?: return null
        return unescape(m.groups[1]?.value ?: m.groups[2]?.value ?: "")
    }

    /**
     * Elementos de nombre [tag] que no están anidados en otro del mismo nombre, dentro de [from, to).
     * Incluye los elementos vacíos (<tag/>). Devuelve el rango completo de cada uno.
     */
    fun topLevel(xml: String, tag: String, from: Int = 0, to: Int = xml.length): List<Span> {
        val m = PATTERNS.getOrPut(tag) {
            val q = Pattern.quote(tag)
            Pattern.compile("<$q(?=[\\s/>])[^>]*>|</$q\\s*>")
        }.matcher(xml)
        m.region(from, to)
        val out = ArrayList<Span>()
        var depth = 0
        var start = 0
        while (m.find()) {
            val g = m.group()
            if (g.startsWith("</")) {
                if (depth > 0) { depth--; if (depth == 0) out += Span(start, m.end()) }
            } else if (g.endsWith("/>")) {
                if (depth == 0) out += Span(m.start(), m.end())
            } else {
                if (depth == 0) start = m.start()
                depth++
            }
        }
        return out
    }

    /** Prefijo (con ":") que usa el documento para un espacio de nombres; "" si es el predeterminado; null si no aparece. */
    fun prefixFor(xml: String, ns: String): String? {
        val head = xml.take(4000)
        Regex("""xmlns:([A-Za-z0-9_]+)\s*=\s*["']${Regex.escape(ns)}["']""").find(head)?.let { return it.groupValues[1] + ":" }
        if (Regex("""xmlns\s*=\s*["']${Regex.escape(ns)}["']""").containsMatchIn(head)) return ""
        return null
    }
}
