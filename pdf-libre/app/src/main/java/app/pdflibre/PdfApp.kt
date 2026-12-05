package app.pdflibre

import android.app.Application
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import java.io.File

class PdfApp : Application() {
    override fun onCreate() {
        super.onCreate()
        PDFBoxResourceLoader.init(applicationContext)
        // Limpia copias de trabajo antiguas (más de un día)
        runCatching {
            File(cacheDir, "work").listFiles()?.forEach {
                if (System.currentTimeMillis() - it.lastModified() > 24 * 3600 * 1000L) it.delete()
            }
        }
    }
}
