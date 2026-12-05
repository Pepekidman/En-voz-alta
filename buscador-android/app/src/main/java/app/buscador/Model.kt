package app.buscador

import androidx.compose.ui.graphics.Color

enum class Cat(val label: String, val emoji: String, val color: Color, val exts: Set<String>) {
    IMAGES("Imágenes", "🖼️", Color(0xFFE91E63), setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "svg", "dng", "raw", "tiff")),
    VIDEOS("Videos", "🎬", Color(0xFF7C4DFF), setOf("mp4", "mkv", "avi", "mov", "webm", "3gp", "flv", "wmv", "m4v", "ts")),
    AUDIO("Audio", "🎵", Color(0xFFFF9800), setOf("mp3", "m4a", "wav", "ogg", "flac", "aac", "opus", "amr", "wma", "mid")),
    DOCS("Documentos", "📄", Color(0xFF2196F3), setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "odt", "ods", "odp", "rtf", "csv", "epub", "md", "html", "htm", "json", "xml", "vcf")),
    ARCHIVES("Comprimidos", "🗜️", Color(0xFF795548), setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz", "iso")),
    APPS("Apps", "📦", Color(0xFF4CAF50), setOf("apk", "xapk", "apks", "aab")),
    OTHER("Otros", "📁", Color(0xFF607D8B), emptySet());

    companion object {
        private val byExt: Map<String, Cat> = entries.flatMap { c -> c.exts.map { it to c } }.toMap()
        fun of(ext: String): Cat = byExt[ext] ?: OTHER
    }
}

class FileItem(val path: String, val size: Long, val modified: Long) {
    val name: String = path.substringAfterLast('/')
    val dir: String = path.substringBeforeLast('/')
    val ext: String = name.substringAfterLast('.', "").lowercase()
    val cat: Cat = Cat.of(ext)
    val lname: String = name.lowercase()
    val lpath: String = path.lowercase()
}

class Stats(
    val count: Int = 0,
    val size: Long = 0,
    val perCat: Map<Cat, Pair<Int, Long>> = emptyMap(),
    val biggest: List<FileItem> = emptyList(),
    val folders: List<Pair<String, Long>> = emptyList(),
)

enum class Sort(val label: String) {
    RELEVANCE("Relevancia"), DATE("Más recientes"), SIZE("Más pesados"), NAME("Nombre A-Z")
}
