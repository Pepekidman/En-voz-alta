package app.pdflibre

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset

/**
 * Anotaciones sobre una página. Todas las coordenadas están normalizadas:
 * x en [0,1] relativo al ancho de la página visible y y en [0,1] relativo a su alto.
 * Los tamaños (grosor, tamaño de letra, ancho de imagen) son fracciones del ancho de la página.
 */
sealed class Annot {
    abstract val id: Long
    abstract val page: Int
}

data class InkAnnot(
    override val id: Long,
    override val page: Int,
    val points: List<Offset>,
    val color: Int,
    val width: Float,
    val highlight: Boolean,
) : Annot()

data class TextAnnot(
    override val id: Long,
    override val page: Int,
    val pos: Offset,
    val text: String,
    val color: Int,
    val size: Float,
) : Annot()

data class ImageAnnot(
    override val id: Long,
    override val page: Int,
    val pos: Offset,
    val w: Float,
    val bitmap: Bitmap,
    val opaque: Boolean,
) : Annot()

enum class Tool(val label: String) {
    VIEW("Leer"),
    PEN("Lápiz"),
    HIGHLIGHT("Resaltar"),
    TEXT("Texto"),
    SIGN("Firma"),
    MOVE("Mover"),
    ERASE("Borrar"),
}

/** Operación sobre una página al reorganizar: orig = -1 significa página en blanco nueva. */
data class PageSpec(val orig: Int, val rotation: Int = 0)

sealed class Screen {
    data object Home : Screen()
    data object Viewer : Screen()
    data object Organize : Screen()
    data object Merge : Screen()
    data object Images : Screen()
    data object TextDoc : Screen()
    data object Office : Screen()
}
