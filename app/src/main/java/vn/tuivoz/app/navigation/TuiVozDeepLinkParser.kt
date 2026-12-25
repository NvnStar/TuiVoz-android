/** Strict canonical URL parsing with forum composition and selected-post state. */
package vn.tuivoz.app.navigation

import java.net.URI
import java.net.URLDecoder
import vn.tuivoz.app.data.api.ApiOrigin

object TuiVozDeepLinkParser {
    private val voz = checkNotNull(ApiOrigin.parse("https://voz.vn"))
    private val aliases = mapOf("threads" to "t", "forums" to "f", "posts" to "p",
        "members" to "u", "profile-posts" to "pp")

    fun parse(value: String, origin: ApiOrigin): TuiVozRoute? = runCatching {
        val uri = URI(value)
        // Only translate the destination. All reads still go through the selected API origin.
        if (!origin.matches(uri) && !voz.matches(uri)) return null
        val segments = uri.path.orEmpty().split('/').filter(String::isNotEmpty).toMutableList()
        aliases[segments.firstOrNull()]?.let { segments[0] = it }
        val pathPost = if (segments.size == 3 && segments.first() == "t" && segments.last().startsWith("post-")) {
            segments.removeAt(2).removePrefix("post-").toLongOrNull()?.takeIf { it > 0 } ?: return null
        } else null
        val pathPage = if (segments.lastOrNull()?.startsWith("page-") == true && segments.firstOrNull() in setOf("new", "t", "f", "s"))
            segments.last().removePrefix("page-").toIntOrNull()?.takeIf { it > 0 } ?: return null
        else null
        val unreadPath = segments.size == 3 && segments.first() == "t" && segments.last() == "unread"
        val parts = when {
            pathPage != null -> segments.dropLast(1)
            unreadPath -> segments.dropLast(1)
            else -> segments
        }
        val query = uri.rawQuery.orEmpty().split('&').mapNotNull { pair -> pair.split('=', limit = 2).takeIf { it.size == 2 }?.let { URLDecoder.decode(it[0], "UTF-8") to URLDecoder.decode(it[1], "UTF-8") } }.toMap()
        fun id(index: Int): Long? {
            val segment = parts.getOrNull(index) ?: return null
            val number = if (parts.first() in setOf("f", "s", "u", "t", "direct-messages")) segment.substringAfterLast('.') else segment
            return number.takeIf { it.all(Char::isDigit) }?.toLongOrNull()?.takeIf { it > 0 }
        }
        val page = query["page"]?.toIntOrNull()?.takeIf { it > 0 } ?: pathPage ?: if (unreadPath) 0 else 1
        val post = pathPost ?: (query["post"] ?: uri.fragment?.removePrefix("post-"))?.toLongOrNull()?.takeIf { it > 0 }
        when {
            parts.isEmpty() || parts == listOf("f") -> TuiVozRoute.Forums
            parts.first() == "f" && parts.size == 3 && parts[2] == "post-thread" -> TuiVozRoute.Compose("thread", (id(1) ?: return null).toString())
            parts.first() in setOf("f", "s") && parts.size == 2 -> TuiVozRoute.Forum(id(1) ?: return null, page)
            parts.first() == "t" && parts.size == 2 -> TuiVozRoute.Thread(id(1) ?: return null, page, post)
            parts.first() == "p" && parts.size == 2 -> TuiVozRoute.Thread(0, postId = id(1) ?: return null)
            parts == listOf("goto", "post") -> TuiVozRoute.Thread(0, postId = query["id"]?.toLongOrNull()?.takeIf { it > 0 } ?: return null)
            parts.first() == "u" && parts.size == 2 -> TuiVozRoute.Profile(id(1) ?: return null)
            parts.first() == "pp" && parts.size == 2 -> TuiVozRoute.ProfilePost(id(1) ?: return null)
            parts == listOf("search") -> TuiVozRoute.Search
            parts == listOf("new") || parts == listOf("whats-new") || parts == listOf("whats-new", "posts") -> TuiVozRoute.New(page.coerceAtLeast(1))
            parts == listOf("alerts") -> TuiVozRoute.Inbox
            parts == listOf("direct-messages") -> TuiVozRoute.Conversations
            parts == listOf("direct-messages", "new") -> TuiVozRoute.Compose("conversation")
            parts.first() == "direct-messages" && parts.size == 2 -> TuiVozRoute.Conversation(id(1) ?: return null)
            parts == listOf("bookmarks") || parts == listOf("watched") -> TuiVozRoute.Personal(parts.first())
            else -> null
        }
    }.getOrNull()
}
