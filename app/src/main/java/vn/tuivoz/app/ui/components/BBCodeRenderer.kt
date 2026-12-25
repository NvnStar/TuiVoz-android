/** Bounded BBCode parser producing native nodes without interpreting HTML. */
package vn.tuivoz.app.ui.components

sealed interface BBNode {
    data class Text(val text: String) : BBNode
    data class Element(val tag: String, val argument: String?, val children: List<BBNode>, val alt: String? = null) : BBNode
}

data class QuoteSource(val author: String?, val postId: Long?)

object BBCodeRenderer {
    private val quoteMetadata = Regex("""(?i)(?:^|,)\s*(post|member)\s*:\s*(\d*)""")
    private val quotePost = Regex("""(?i)(?:^|,)\s*post\s*:\s*(\d+)""")
    private val blankLines = Regex("\n{3,}")
    private val altAttribute = Regex("""(?i)(?:^|[\t ])alt\s*=\s*(?:"([^"\r\n]{0,512})"|'([^'\r\n]{0,512})'|([^\s\]"']{1,128}))""")

    fun quoteSource(argument: String?): QuoteSource {
        val raw = argument.orEmpty().trim().let { value ->
            val quote = value.firstOrNull()?.takeIf { it == '"' || it == '\'' }
            if (quote != null && value.length >= 2 && value.last() == quote) value.substring(1, value.length - 1).trim() else value
        }
        if (raw.isEmpty()) return QuoteSource(null, null)
        val first = quoteMetadata.find(raw)
        val authorPart = first?.let { raw.substring(0, it.range.first) } ?: raw
        val author = authorPart.trim().trimEnd(',').trim()
            .removeSurrounding("\"").removeSurrounding("'").trim()
            .takeIf { it.isNotEmpty() }
        val postId = quotePost.find(raw)
            ?.groupValues?.get(1)?.toLongOrNull()?.takeIf { it > 0 }
        return QuoteSource(author, postId)
    }
    fun quoteBlock(post: vn.tuivoz.app.data.api.PostEntry): String {
        val author = post.author.filterNot { it in "\"[]\r\n" }
        val member = post.filterFields["user_id"]?.toLongOrNull()?.takeIf { it > 0 }?.let { ", member: $it" }.orEmpty()
        val body = vn.tuivoz.app.data.filters.FilterMatcher.stripQuotes(post.message)
            .replace(blankLines, "\n\n").trim()
        return "[QUOTE=\"$author, post: ${post.id}$member\"]\n$body\n[/QUOTE]\n"
    }

    // Older drafts used two line breaks after a quote. Share the boundary between
    // the rendered paragraph and the editor card without rewriting the draft.
    internal fun afterQuote(text: String, start: Int): Int {
        var end = start
        repeat(2) {
            end += when {
                text.startsWith("\r\n", end) -> 2
                text.getOrNull(end) == '\n' -> 1
                else -> return end
            }
        }
        return end
    }

    internal fun displayNodes(nodes: List<BBNode>, quoteBody: Boolean): List<BBNode> {
        if (!quoteBody && nodes.none { it is BBNode.Element && it.tag == "quote" }) return nodes
        fun isQuote(index: Int) = (nodes.getOrNull(index) as? BBNode.Element)?.tag == "quote"
        return nodes.mapIndexedNotNull { index, node ->
            if (node !is BBNode.Text) return@mapIndexedNotNull node
            var text = node.text
            if (isQuote(index - 1)) {
                text = text.substring(afterQuote(text, 0))
            } else if (quoteBody && index == 0) {
                text = if (text.startsWith("\r\n")) text.drop(2) else text.removePrefix("\n")
            }
            if (isQuote(index + 1) || (quoteBody && index == nodes.lastIndex)) {
                text = if (text.endsWith("\r\n")) text.dropLast(2) else text.removeSuffix("\n")
            }
            if (text.isEmpty()) null else BBNode.Text(text)
        }
    }
    private val token = Regex(
        """\[(/?)([a-z*]+)(?:[ \t]*=[ \t]*([^]\r\n]*)|(?:[ \t]+[a-z][a-z0-9_-]{0,31}=(?:"[^"\r\n]{0,512}"|'[^'\r\n]{0,512}'|[^\s\]"']{1,128})){1,12})?[ \t]*]""",
        RegexOption.IGNORE_CASE
    )
    private val literals = setOf("code", "icode", "php", "html", "plain")
    private val allowed = literals + setOf(
        "b", "i", "u", "s", "color", "size", "font", "heading", "hr", "indent",
        "left", "center", "right", "justify", "list", "*", "quote", "spoiler", "ispoiler",
        "url", "email", "img", "attach", "media", "embed", "user", "table", "tr", "th", "td"
    )
    fun parse(source: String): List<BBNode> {
        val text = source.take(200_000).replace("&#10;", "\n").replace("&#13;", "\r")
        data class Frame(val tag: String, val arg: String?, val alt: String?, val children: MutableList<BBNode>)
        val stack = mutableListOf(Frame("root", null, null, mutableListOf()))
        fun close() {
            val frame = stack.removeAt(stack.lastIndex)
            stack.last().children.add(BBNode.Element(frame.tag, frame.arg, frame.children, frame.alt))
        }
        var cursor = 0
        for (match in token.findAll(text)) {
            val tag = match.groupValues[2].lowercase()
            val opening = match.groupValues[1].isEmpty()
            val current = stack.last().tag
            if (current in literals && (opening || tag != current)) continue
            if (match.range.first > cursor) stack.last().children.add(BBNode.Text(text.substring(cursor, match.range.first)))
            if (tag !in allowed) stack.last().children.add(BBNode.Text(match.value))
            else if (tag == "hr") {
                if (opening) stack.last().children.add(BBNode.Element(tag, null, emptyList()))
            } else if (opening && stack.size < 24) {
                if (tag == "*" && current == "*") close()
                val argument = if (tag == "img" && match.value.contains("size=\"80x80\"", ignoreCase = true)) "80x80"
                    else match.groupValues[3].trim().removeSurrounding("\"").removeSurrounding("'")
                val alt = if (tag == "img" || tag == "attach") {
                    altAttribute.find(match.value)?.let { it.groupValues.drop(1).firstOrNull(String::isNotEmpty) }
                        ?.filterNot(Char::isISOControl)?.trim()?.takeIf { it.isNotBlank() }
                } else null
                stack.add(Frame(tag, argument.takeIf { it.isNotEmpty() }, alt, mutableListOf()))
            } else if (!opening) {
                val index = stack.indexOfLast { it.tag == tag }
                if (index > 0) while (stack.size > index) close()
                else stack.last().children.add(BBNode.Text(match.value))
            } else stack.last().children.add(BBNode.Text(match.value))
            cursor = match.range.last + 1
        }
        if (cursor < text.length) stack.last().children.add(BBNode.Text(text.substring(cursor)))
        while (stack.size > 1) close()
        return stack.single().children
    }
    fun text(nodes: List<BBNode>, stripQuotes: Boolean = false): String = nodes.joinToString("") { node -> when (node) { is BBNode.Text -> node.text; is BBNode.Element -> if (stripQuotes && node.tag == "quote") "" else text(node.children, stripQuotes) } }
    fun plainText(source: String): String = preview(parse(source))
    fun preview(nodes: List<BBNode>): String = nodes.joinToString("") { node ->
            when (node) {
                is BBNode.Text -> node.text
                is BBNode.Element -> when (node.tag) {
                    "img", "attach" -> "Ảnh"
                    "spoiler", "ispoiler" -> "Nội dung ẩn"
                    "hr" -> "\n"
                    "user" -> "@" + text(node.children).removePrefix("@")
                    else -> preview(node.children)
                }
            }
        }
    fun safeExternalUrl(value: String): String? = value.trim().takeIf { candidate ->
        runCatching { val uri = java.net.URI(candidate); candidate.length <= 4096 && uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank() && uri.userInfo == null }.getOrDefault(false)
    }
}
