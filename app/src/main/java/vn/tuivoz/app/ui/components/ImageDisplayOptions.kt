/** Applies native image proxy and sizing preferences. */
package vn.tuivoz.app.ui.components

import java.net.URI
import java.net.URLEncoder
import vn.tuivoz.app.data.api.ApiOrigin

object ImageDisplayOptions {
    private val attachmentPath = Regex("""/attachments/(?:[^/]+\.)?([0-9]+)/?""")
    fun vozAttachmentId(value: String): Long? = runCatching {
        val uri = URI(value.trim())
        if (uri.scheme != "https" || !uri.host.equals("voz.vn", true) || uri.userInfo != null || uri.port !in listOf(-1, 443)) return null
        attachmentPath.matchEntire(uri.path)?.groupValues?.get(1)?.toLongOrNull()?.takeIf { it > 0 }
    }.getOrNull()

    fun source(url: String, apiOrigin: ApiOrigin, proxyEnabled: Boolean?): String? {
        if (proxyEnabled == null) return null
        return runCatching {
            val image = URI(url)
            if (!image.scheme.equals("https", true) || image.host.isNullOrBlank() ||
                image.rawUserInfo != null || image.rawAuthority.endsWith(':') ||
                (image.port != -1 && image.port !in 1..65535)
            ) return null
            if (!proxyEnabled || apiOrigin.matches(image)) return url
            if (!apiOrigin.isHttps) return null
            "$apiOrigin/api/image-download?url=${URLEncoder.encode(url, Charsets.UTF_8.name())}"
        }.getOrNull()
    }

    fun optimizedMaxHeight(enabled: Boolean): Int? = if (enabled) 500 else null
}
