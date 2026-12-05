package app.pdflibre

import android.app.Application
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import java.io.File

class PdfApp : Application() {
    override fun onCreate() {
        super.onCreate()
        PDFBoxResourceLoader.init(applicationContext)
        // Al arrancar no hay ninguna sesión abierta: borra copias de trabajo y de compartir anteriores
        runCatching {
            File(filesDir, "work").listFiles()?.forEach { it.delete() }
            File(cacheDir, "share").listFiles()?.forEach { it.delete() }
        }
    }
}
