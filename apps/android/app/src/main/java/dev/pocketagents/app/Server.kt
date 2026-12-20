package dev.pocketagents.app

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Where the agent server is and how to talk to it before the web UI takes over. */
object Server {
    const val DEFAULT_URL = "http://127.0.0.1:3773"

    /** Normalizes user input like "192.168.1.5:3773" into an origin, or null if unusable. */
    fun normalizeOrigin(input: String): String? {
        val trimmed = input.trim().trimEnd('/')
        if (trimmed.isEmpty()) return null
        val withScheme = if ("://" in trimmed) trimmed else "http://$trimmed"
        val uri = Uri.parse(withScheme)
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.takeIf { it.isNotBlank() } ?: return null
        val port = if (uri.port > 0) ":${uri.port}" else ""
        val hostPart = if (':' in host) "[$host]" else host
        return "$scheme://$hostPart$port"
    }

    fun isLocal(origin: String): Boolean {
        val host = Uri.parse(origin).host?.lowercase() ?: return false
        return host == "127.0.0.1" || host == "localhost" || host == "::1" || host == "[::1]"
    }

    fun port(origin: String): Int {
        val uri = Uri.parse(origin)
        return when {
            uri.port > 0 -> uri.port
            uri.scheme == "https" -> 443
            else -> 80
        }
    }

    fun sameOrigin(url: Uri, origin: String): Boolean {
        val o = Uri.parse(origin)
        return url.scheme.equals(o.scheme, ignoreCase = true) &&
            url.host.equals(o.host, ignoreCase = true) &&
            port(url.toString()) == port(origin)
    }

    /** Any HTTP answer means the server is listening; the static UI is served without auth. */
    suspend fun isUp(origin: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val connection = URL("$origin/").openConnection() as HttpURLConnection
            connection.connectTimeout = 1500
            connection.readTimeout = 2500
            connection.instanceFollowRedirects = false
            connection.requestMethod = "GET"
            try {
                connection.responseCode > 0
            } finally {
                connection.disconnect()
            }
        } catch (_: Exception) {
            false
        }
    }

    suspend fun waitUntilUp(origin: String, timeoutMs: Long, onTick: (Long) -> Unit = {}): Boolean {
        val started = System.currentTimeMillis()
        while (System.currentTimeMillis() - started < timeoutMs) {
            if (isUp(origin)) return true
            onTick(System.currentTimeMillis() - started)
            delay(1000)
        }
        return false
    }

    data class Pairing(val origin: String?, val token: String)

    /**
     * Accepts what `t3 auth pairing create --json` prints, a `/pair#token=…` link (from `t3 pair`
     * or `t3 serve`), or a bare token.
     */
    fun parsePairing(text: String): Pairing? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null

        val jsonStart = trimmed.indexOf('{')
        if (jsonStart >= 0) {
            try {
                val json = JSONObject(trimmed.substring(jsonStart, trimmed.lastIndexOf('}') + 1))
                val credential = json.optString("credential")
                if (credential.isNotBlank()) {
                    val pairUrl = json.optString("pairUrl").takeIf { it.isNotBlank() }
                    return Pairing(pairUrl?.let { normalizeOrigin(it) }, credential)
                }
            } catch (_: Exception) {
                // Not JSON after all; try the other shapes.
            }
        }

        LINK.find(trimmed)?.let { match ->
            val origin = normalizeOrigin(match.groupValues[1])
            return Pairing(origin, Uri.decode(match.groupValues[2]))
        }
        TOKEN_LINE.find(trimmed)?.let { return Pairing(null, it.groupValues[1]) }
        if (BARE_TOKEN.matches(trimmed)) return Pairing(null, trimmed)
        return null
    }

    fun pairingUrl(origin: String, token: String) = "$origin/pair#token=${Uri.encode(token)}"

    private val LINK = Regex("""(https?://[^\s/#?]+)/pair[^\s#]*#(?:.*&)?token=([^\s&]+)""")
    private val TOKEN_LINE = Regex("""(?m)^\s*Token:\s*(\S+)\s*$""")
    private val BARE_TOKEN = Regex("""[A-Za-z0-9._~+/=-]{16,}""")
}
