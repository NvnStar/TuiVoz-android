/** Extracts a safe TuiVoz URL or plain text from Android shares. */
package vn.tuivoz.app.navigation

import android.content.Intent
import vn.tuivoz.app.data.api.ApiOrigin
import java.net.URI

data class SharedPayload(val text: String, val route: TuiVozRoute? = null)
object ShareIntentParser {
    fun sanitized(intent: Intent?): Intent? {
        if (intent?.action == Intent.ACTION_VIEW) {
            val data = intent.data ?: return null
            val text = data.toString()
            if (text.length > 10_000) return null
            val uri = runCatching { URI(text) }.getOrNull() ?: return null
            if (uri.scheme?.lowercase() !in setOf("http", "https") || uri.host == null || uri.rawUserInfo != null) return null
            return Intent(Intent.ACTION_VIEW, data)
        }
        if (intent?.action != Intent.ACTION_SEND || intent.type != "text/plain") return null
        val text = runCatching { intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.take(10_000)?.toString() }.getOrNull() ?: return null
        return Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    }

    fun parse(intent: Intent?, origin: ApiOrigin): SharedPayload? {
        if (intent?.action == Intent.ACTION_VIEW) {
            val route = intent.dataString?.let { TuiVozDeepLinkParser.parse(it, origin) } ?: return null
            return SharedPayload("", route)
        }
        if (intent?.action != Intent.ACTION_SEND || intent.type != "text/plain") return null
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.take(10_000)?.toString() ?: return null
        val link = Regex("https?://[^\\s]+", RegexOption.IGNORE_CASE).find(text)?.value
        return SharedPayload(text, link?.let { TuiVozDeepLinkParser.parse(it, origin) })
    }
}
