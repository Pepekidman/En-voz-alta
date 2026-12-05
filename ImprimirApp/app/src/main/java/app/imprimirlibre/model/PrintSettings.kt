package app.imprimirlibre.model

enum class Paper(val label: String, val wMm: Float, val hMm: Float, val pwg: String) {
    A4("A4", 210f, 297f, "iso_a4_210x297mm"),
    LETTER("Carta", 215.9f, 279.4f, "na_letter_8.5x11in"),
    LEGAL("Legal", 215.9f, 355.6f, "na_legal_8.5x14in"),
    A5("A5", 148f, 210f, "iso_a5_148x210mm"),
    A3("A3", 297f, 420f, "iso_a3_297x420mm"),
    B5("B5", 176f, 250f, "iso_b5_176x250mm"),
    FOTO_10X15("Foto 10×15", 101.6f, 152.4f, "na_index-4x6_4x6in"),
    FOTO_13X18("Foto 13×18", 127f, 177.8f, "na_5x7_5x7in");

    val wPt: Float get() = wMm * 72f / 25.4f
    val hPt: Float get() = hMm * 72f / 25.4f
}

enum class OrientationMode(val label: String) { AUTO("Auto"), PORTRAIT("Vertical"), LANDSCAPE("Horizontal") }
enum class ScaleMode(val label: String) { FIT("Ajustar"), FILL("Rellenar"), ACTUAL("Tamaño real"), CUSTOM("Zoom") }
enum class DuplexMode(val label: String, val ipp: String) {
    OFF("No", "one-sided"),
    LONG("Borde largo", "two-sided-long-edge"),
    SHORT("Borde corto", "two-sided-short-edge")
}
enum class Quality(val label: String, val ipp: Int) { DRAFT("Borrador", 3), NORMAL("Normal", 4), HIGH("Alta", 5) }
enum class AlignMode(val label: String) { CENTER("Centrado"), TOP_LEFT("Arriba izq.") }

data class PrintSettings(
    val paper: Paper = Paper.A4,
    /** Si no es null, sustituye el tamaño de [paper] (puntos, vertical). Lo usa la impresión del sistema. */
    val customPaperPt: Pair<Float, Float>? = null,
    val orientation: OrientationMode = OrientationMode.AUTO,
    val scaleMode: ScaleMode = ScaleMode.FIT,
    val zoomPercent: Int = 100,
    val align: AlignMode = AlignMode.CENTER,
    val marginMm: Float = 5f,
    val perSheet: Int = 1,
    val border: Boolean = false,
    val color: Boolean = true,
    val duplex: DuplexMode = DuplexMode.OFF,
    val quality: Quality = Quality.NORMAL,
    val copies: Int = 1,
    val rangeText: String = "",
    val reverse: Boolean = false
) {
    val paperWPt: Float get() = customPaperPt?.first ?: paper.wPt
    val paperHPt: Float get() = customPaperPt?.second ?: paper.hPt
}

object PageRange {
    /** "1-3,5,8-" -> índices base 0. Vacío = todas. Lanza IllegalArgumentException si es inválido. */
    fun parse(text: String, total: Int): List<Int> {
        val t = text.trim()
        if (total <= 0) return emptyList()
        if (t.isEmpty()) return (0 until total).toList()
        val out = ArrayList<Int>()
        for (raw in t.split(',', ';')) {
            val part = raw.trim()
            if (part.isEmpty()) continue
            val bits = part.split('-').map { it.trim() }
            val from: Int
            val to: Int
            when {
                bits.size == 1 -> { from = num(bits[0]); to = from }
                bits.size == 2 -> {
                    from = if (bits[0].isEmpty()) 1 else num(bits[0])
                    to = if (bits[1].isEmpty()) total else num(bits[1])
                }
                else -> throw IllegalArgumentException("Rango inválido: $part")
            }
            if (from < 1 || to < from) throw IllegalArgumentException("Rango inválido: $part")
            if (from > total) throw IllegalArgumentException("El documento solo tiene $total páginas")
            for (p in from..minOf(to, total)) out.add(p - 1)
        }
        if (out.isEmpty()) throw IllegalArgumentException("Rango vacío")
        return out
    }

    private fun num(s: String): Int = s.toIntOrNull() ?: throw IllegalArgumentException("Número inválido: $s")
}
