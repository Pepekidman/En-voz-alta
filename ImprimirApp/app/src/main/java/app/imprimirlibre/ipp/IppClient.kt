package app.imprimirlibre.ipp

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

data class Printer(
    val host: String,
    val port: Int = 631,
    /** Ruta sin barra inicial, p. ej. "ipp/print". */
    val path: String = "ipp/print",
    val secure: Boolean = false,
    val name: String = host,
    val model: String? = null,
    val manual: Boolean = false
) {
    val id: String get() = host
    val ippUri: String get() = (if (secure) "ipps" else "ipp") + "://$host:$port/$path"
    val httpUrl: String get() = (if (secure) "https" else "http") + "://$host:$port/$path"
}

class IppException(message: String) : Exception(message)

object IppClient {
    private val trustAll = arrayOf<TrustManager>(object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<X509Certificate>?, authType: String?) {}
        override fun checkServerTrusted(chain: Array<X509Certificate>?, authType: String?) {}
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    })

    private val lenientFactory by lazy {
        SSLContext.getInstance("TLS").apply { init(null, trustAll, SecureRandom()) }.socketFactory
    }

    private fun open(p: Printer, readTimeoutMs: Int): HttpURLConnection {
        val c = URL(p.httpUrl).openConnection() as HttpURLConnection
        if (c is HttpsURLConnection) {
            // Las impresoras usan certificados autofirmados; solo se usa con la IP local elegida por el usuario.
            c.sslSocketFactory = lenientFactory
            c.hostnameVerifier = javax.net.ssl.HostnameVerifier { _, _ -> true }
        }
        c.requestMethod = "POST"
        c.doOutput = true
        c.connectTimeout = 5000
        c.readTimeout = readTimeoutMs
        c.setRequestProperty("Content-Type", "application/ipp")
        c.setRequestProperty("Accept", "application/ipp")
        c.setRequestProperty("User-Agent", "ImprimirLibre/1.0")
        return c
    }

    private fun readAll(s: InputStream): ByteArray {
        val b = ByteArrayOutputStream()
        s.copyTo(b)
        return b.toByteArray()
    }

    private fun finish(c: HttpURLConnection): IppResponse {
        val code = c.responseCode
        val body = try { readAll(if (code in 200..299) c.inputStream else (c.errorStream ?: throw IppException("HTTP $code"))) }
        finally { /* conexión se cierra al desconectar */ }
        c.disconnect()
        if (code !in 200..299) throw IppException("La impresora respondió HTTP $code")
        return IppParser.parse(body)
    }

    fun post(p: Printer, body: ByteArray, timeoutMs: Int = 8000): IppResponse {
        val c = open(p, timeoutMs)
        c.setFixedLengthStreamingMode(body.size)
        c.outputStream.use { it.write(body) }
        return finish(c)
    }

    fun getCaps(p: Printer, timeoutMs: Int = 6000): PrinterCaps {
        val req = IppRequest(IppOp.GET_PRINTER_ATTRIBUTES)
            .standardHeader(p.ippUri)
            .keywords(
                "requested-attributes", listOf(
                    "printer-name", "printer-make-and-model", "document-format-supported", "sides-supported",
                    "color-supported", "print-color-mode-supported", "media-supported", "print-quality-supported",
                    "copies-supported", "pwg-raster-document-resolution-supported",
                    "pwg-raster-document-type-supported", "print-scaling-supported", "urf-supported", "printer-state",
                    "printer-state-reasons"
                )
            ).toBytes()
        val r = post(p, req, timeoutMs)
        if (!r.ok) throw IppException("La impresora rechazó la consulta: ${r.describeStatus()}")
        return PrinterCaps.from(r)
    }

    /** Envía cabecera IPP + archivo de documento (ya generado) en una sola petición. */
    fun sendJob(p: Printer, header: ByteArray, doc: File, onProgress: (Float) -> Unit = {}): IppResponse {
        val c = open(p, 180_000)
        val total = header.size.toLong() + doc.length()
        c.setFixedLengthStreamingMode(total)
        c.outputStream.use { os ->
            os.write(header)
            var sent = 0L
            doc.inputStream().use { ins ->
                val buf = ByteArray(32 * 1024)
                while (true) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    os.write(buf, 0, n)
                    sent += n
                    onProgress(sent.toFloat() / doc.length().coerceAtLeast(1))
                }
            }
        }
        return finish(c)
    }

    /** Estado del trabajo (job-state, motivos). null si la impresora no soporta la consulta. */
    fun jobState(p: Printer, jobId: Int): Pair<Int, String>? = try {
        val req = IppRequest(IppOp.GET_JOB_ATTRIBUTES, 2).standardHeader(p.ippUri)
            .integer("job-id", jobId)
            .keywords("requested-attributes", listOf("job-state", "job-state-reasons", "job-state-message"))
            .toBytes()
        val r = post(p, req, 6000)
        val a = r.attrs(IppTag.JOB)
        val st = a["job-state"]?.firstOrNull() as? Int
        if (!r.ok || st == null) null
        else Pair(st, (a["job-state-reasons"].orEmpty().joinToString(", ") + (a["job-state-message"]?.firstOrNull()?.let { " $it" } ?: "")).trim())
    } catch (_: Exception) { null }
}
