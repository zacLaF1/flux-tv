package xyz.flux.tv

import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream

object Http {
    const val DEFAULT_UA = "Mozilla/5.0 (Linux; Android 11; AFTKA) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36"
    var userAgent: String = DEFAULT_UA

    /** Ouvre une connexion en suivant aussi les redirections http → https. */
    fun open(url: String, timeoutMs: Int = 30000, method: String = "GET", gzip: Boolean = true): HttpURLConnection {
        var u = url
        var redirects = 0
        while (true) {
            val c = URL(u).openConnection() as HttpURLConnection
            c.connectTimeout = minOf(timeoutMs, 15000)
            c.readTimeout = timeoutMs
            c.instanceFollowRedirects = false
            c.requestMethod = method
            c.setRequestProperty("User-Agent", userAgent)
            c.setRequestProperty("Accept-Encoding", if (gzip) "gzip" else "identity")
            val code = c.responseCode
            if (code in 300..399 && redirects < 6) {
                val loc = c.getHeaderField("Location") ?: return c
                u = URL(URL(u), loc).toString()
                c.disconnect()
                redirects++
                continue
            }
            return c
        }
    }

    fun stream(c: HttpURLConnection): InputStream {
        val raw = BufferedInputStream(c.inputStream, 65536)
        raw.mark(4)
        val b1 = raw.read()
        val b2 = raw.read()
        raw.reset()
        return if (b1 == 0x1f && b2 == 0x8b) GZIPInputStream(raw, 65536) else raw
    }

    fun text(url: String, timeoutMs: Int = 60000): String {
        val c = open(url, timeoutMs)
        try {
            if (c.responseCode !in 200..299) throw IOException("HTTP ${c.responseCode}")
            return stream(c).bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            c.disconnect()
        }
    }
}
