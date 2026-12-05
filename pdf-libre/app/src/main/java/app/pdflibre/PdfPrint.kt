package app.pdflibre

import android.content.Context
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/** Envía el PDF al servicio de impresión del sistema (impresoras, «Guardar como PDF», etc.). */
fun printPdf(context: Context, file: File, name: String) {
    val pm = context.getSystemService(Context.PRINT_SERVICE) as PrintManager
    // El archivo de trabajo puede cambiar mientras se imprime: se usa una copia propia
    val copy = File(context.cacheDir, "share").apply { mkdirs() }.let { File(it, "print_${System.nanoTime()}.pdf") }
    file.copyTo(copy, overwrite = true)
    pm.print(name.removeSuffix(".pdf"), object : PrintDocumentAdapter() {
        override fun onLayout(
            oldAttributes: PrintAttributes?, newAttributes: PrintAttributes?,
            cancellationSignal: CancellationSignal?, callback: LayoutResultCallback, extras: Bundle?,
        ) {
            if (cancellationSignal?.isCanceled == true) { callback.onLayoutCancelled(); return }
            val info = PrintDocumentInfo.Builder(name)
                .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                .setPageCount(PrintDocumentInfo.PAGE_COUNT_UNKNOWN)
                .build()
            callback.onLayoutFinished(info, true)
        }

        override fun onWrite(
            pages: Array<out PageRange>?, destination: ParcelFileDescriptor,
            cancellationSignal: CancellationSignal?, callback: WriteResultCallback,
        ) {
            Thread {
                try {
                    FileInputStream(copy).use { input ->
                        FileOutputStream(destination.fileDescriptor).use { output ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                if (cancellationSignal?.isCanceled == true) { callback.onWriteCancelled(); return@Thread }
                                val n = input.read(buf)
                                if (n < 0) break
                                output.write(buf, 0, n)
                            }
                        }
                    }
                    callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                } catch (e: Exception) {
                    callback.onWriteFailed(e.message)
                }
            }.start()
        }

        override fun onFinish() {
            copy.delete()
        }
    }, null)
}
