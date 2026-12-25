package vn.tuivoz.app.data.api

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.URI
import java.security.MessageDigest
import java.util.Locale

/** The scheme, host and effective port used to bind transport and local state. */
class ApiOrigin private constructor(val url: HttpUrl) {
    val value: String = url.toString().removeSuffix("/")
    val host: String get() = url.host
    val isHttps: Boolean get() = url.isHttps
    val namespace: String by lazy {
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    fun matches(other: HttpUrl): Boolean =
        url.scheme == other.scheme && host == other.host && url.port == other.port

    fun matches(other: URI): Boolean {
        val scheme = other.scheme?.lowercase(Locale.ROOT)
        if (scheme != url.scheme || other.rawUserInfo != null || other.host == null) return false
        if (other.rawAuthority.endsWith(':')) return false
        val requestUrl = other.toString().toHttpUrlOrNull() ?: return false
        return matches(requestUrl) && requestUrl.port == other.effectivePort(scheme)
    }

    override fun equals(other: Any?): Boolean = other is ApiOrigin && value == other.value
    override fun hashCode(): Int = value.hashCode()
    override fun toString(): String = value

    companion object {
        private val dnsHost = Regex("[a-z0-9.-]+")
        fun parse(input: String): ApiOrigin? = parseOrigin(input, allowHttp = false)

        internal fun parseGuest(input: String): ApiOrigin? = parseOrigin(input, allowHttp = true)

        internal fun fromBuild(input: String): ApiOrigin =
            requireNotNull(parseGuest(input)) { "Invalid configured API origin" }

        private fun parseOrigin(input: String, allowHttp: Boolean): ApiOrigin? {
            val trimmed = input.trim()
            if (trimmed.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return null
            val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
            val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
            if (scheme != "https" && !(allowHttp && scheme == "http")) return null
            val host = uri.host?.lowercase(Locale.ROOT) ?: return null
            if (!dnsHost.matches(host) || host.endsWith('.') || uri.rawAuthority.endsWith(':') || uri.rawUserInfo != null ||
                uri.rawPath !in setOf("", "/") || uri.rawQuery != null || uri.rawFragment != null
            ) return null
            val port = uri.effectivePort(scheme)
            if (port !in 1..65535) return null
            val url = trimmed.toHttpUrlOrNull() ?: return null
            if (url.scheme != scheme || url.host != host || url.port != port) return null
            return ApiOrigin(url)
        }

        private fun URI.effectivePort(scheme: String): Int =
            if (port != -1) port else if (scheme == "https") 443 else 80
    }
}
