package nz.atboard

import nz.atboard.core.BoardSettings
import nz.atboard.core.Stop
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class StopList(val stops: List<Stop>, val etag: String?)

/** [message] is short enough to show on the board. */
class ApiException(msg: String, val code: Int = 0, val retryAfterSec: Long? = null) : IOException(msg)

/** The build's server; null if it has none. The on-device tests, which are debug builds, point it at their own. */
fun BoardSettings.source(): ServerApi? =
    (serverUrl.takeIf { BuildConfig.DEBUG && it.isNotBlank() } ?: BuildConfig.SERVER_URL).takeIf { it.isNotBlank() }?.let(::ServerApi)

internal class HttpReply(val body: String, val etag: String?)

/** GET as text. Null means 304 Not Modified. Throws [ApiException] on any other non-2xx status. */
internal fun httpGet(url: String, etag: String? = null, readTimeoutMs: Int = 6000): HttpReply? {
    val c = URL(url).openConnection() as HttpURLConnection
    c.setRequestProperty("Accept", "application/json")
    c.setRequestProperty("User-Agent", "AKLLiveDepartureWidget/${BuildConfig.VERSION_NAME}")
    if (etag != null) c.setRequestProperty("If-None-Match", etag)
    c.connectTimeout = 4000; c.readTimeout = readTimeoutMs
    var ok = false
    try {
        val code = c.responseCode
        if (code == 304) { ok = true; return null }
        if (code !in 200..299) throw ApiException(
            when (code) {
                401, 403 -> "Access denied"
                404 -> "Stop not found"
                429 -> "Server busy"
                else -> "Server error $code"
            },
            code, c.getHeaderField("Retry-After")?.trim()?.toLongOrNull()?.coerceIn(0, 900),
        )
        return HttpReply(c.inputStream.bufferedReader().use { it.readText() }, c.getHeaderField("ETag")).also { ok = true }
    } finally { if (!ok) c.disconnect() } // else kept open for the next request, which saves a new handshake
}
