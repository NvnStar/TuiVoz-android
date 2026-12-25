package vn.tuivoz.app.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import java.util.concurrent.ConcurrentHashMap
import java.text.Normalizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import vn.tuivoz.app.data.api.ApiPayloadReader
import vn.tuivoz.app.data.api.PostActionFields
import vn.tuivoz.app.data.api.PostEntry
import vn.tuivoz.app.data.api.ThreadEntry
import vn.tuivoz.app.data.filters.FilterContext
import vn.tuivoz.app.data.filters.FilterMatcher
import vn.tuivoz.app.data.filters.FilterRule
import vn.tuivoz.app.ui.components.BBCodeRenderer
import vn.tuivoz.app.ui.components.BBNode
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight

internal class RowFilters(rules: List<FilterRule>, private val kind: String, private val path: String) {
    private val applicable = rules.filter { rule ->
        rule.enabled && rule.conditions.isNotEmpty() &&
            (kind in rule.scopes || "custom" in rule.scopes && rule.customUrls.any { FilterMatcher.urlMatches(it, path) })
    }
    private val needsPostText = kind == "posts" && applicable.any { rule ->
        rule.conditions.any { it.field == "post_text" }
    }

    fun match(fields: Map<String, String>, message: String = ""): FilterRule? {
        if (applicable.isEmpty()) return null
        val prepared = if (needsPostText) fields + ("post_text" to FilterMatcher.plainPostText(message)) else fields
        return FilterMatcher.match(applicable, FilterContext(kind, path, prepared))
    }

    fun match(thread: ThreadEntry): FilterRule? {
        if (applicable.isEmpty()) return null
        return match(thread.filterFields + mapOf(
            "thread_title" to thread.title, "thread_starter" to thread.author, "username" to thread.author
        ))
    }
}

private val postWhitespace = Regex("[\\s\\p{Z}]+")

internal fun normalizedPostQuery(value: String): String =
    Normalizer.normalize(value, Normalizer.Form.NFC).replace(postWhitespace, " ").trim()

internal fun searchablePostBody(message: String, excludeQuotes: Boolean = false): String {
    fun visible(nodes: List<BBNode>): List<BBNode> = nodes.mapNotNull { node ->
        when (node) {
            is BBNode.Text -> node
            is BBNode.Element -> when (node.tag) {
                "img", "attach", "media", "embed", "spoiler", "ispoiler" -> BBNode.Text(" ")
                else -> if (excludeQuotes && node.tag == "quote") BBNode.Text(" ")
                    else node.copy(children = visible(node.children))
            }
        }
    }
    return normalizedPostQuery(BBCodeRenderer.preview(visible(BBCodeRenderer.parse(message))))
}

internal data class PostSnippet(val text: String, val matchStart: Int = 0, val matchEnd: Int = 0) {
    fun annotated() = buildAnnotatedString {
        append(text)
        if (matchEnd > matchStart) addStyle(SpanStyle(fontWeight = FontWeight.Bold), matchStart, matchEnd)
    }
}

/** Main search receives normalized author text. Thread find keeps its centered window below. */
internal fun searchSnippet(body: String, query: String, combined: Boolean = false): PostSnippet? {
    if (body.isBlank()) return null
    var hit = if (query.isEmpty()) -1 else body.indexOf(query, ignoreCase = true)
    var length = query.length
    if (hit < 0 && combined) return null
    if (hit < 0 && ' ' in query) {
        for (token in query.split(' ')) {
            val index = body.indexOf(token, ignoreCase = true)
            if (index >= 0 && (hit < 0 || index < hit || index == hit && token.length > length)) {
                hit = index
                length = token.length
            }
        }
    }

    fun insideCharacter(i: Int) = i in 1 until body.length &&
        (body[i].isLowSurrogate() || body[i].category == CharCategory.NON_SPACING_MARK)

    val limit = 240
    val matchEnd = if (hit < 0) 0 else hit + length
    var start = (hit - 24).coerceAtLeast(0)
    val requiredEnd = matchEnd + if (matchEnd < body.length) 1 else 0
    if (requiredEnd > limit) {
        // Reserve one more unit for the leading ellipsis when the start must move.
        start = maxOf(start, minOf(hit, requiredEnd + 1 - limit))
    }
    if (start > 0 && body[start - 1] != ' ') {
        (start until hit).firstOrNull { body[it] == ' ' }?.let { start = it + 1 }
    }
    while (start < hit && insideCharacter(start)) start++
    val prefix = if (start > 0) "…" else ""
    var end = minOf(body.length, start + limit - prefix.length)
    val suffix = if (end < body.length) "…" else ""
    end -= suffix.length
    while (end > start && insideCharacter(end)) end--
    val text = prefix + body.substring(start, end) + suffix
    if (hit < 0 || end <= hit) return PostSnippet(text)
    return PostSnippet(text, prefix.length + hit - start, prefix.length + minOf(end, matchEnd) - start)
}

internal fun postSnippet(body: String, query: String, limit: Int = 240, requireMatch: Boolean = false): PostSnippet? {
    if (body.isBlank()) return null
    val match = if (query.isEmpty()) -1 else body.indexOf(query, ignoreCase = true)
    if (requireMatch && match < 0) return null
    val desiredStart = if (match < 0) 0 else (match - ((limit - query.length) / 2).coerceIn(0, 48)).coerceAtLeast(0)
    var start = desiredStart.coerceAtMost((body.length - limit + 1).coerceAtLeast(0))
    if (start > 0 && body[start].isLowSurrogate()) start--
    val prefix = if (start > 0) "…" else ""
    var end = (start + limit - prefix.length).coerceAtMost(body.length)
    val suffix = if (end < body.length) "…" else ""
    end -= suffix.length
    if (end < body.length && body[end].isLowSurrogate()) end--
    val from = if (match < 0) 0 else (match - start + prefix.length).coerceAtLeast(0)
    val to = if (match < 0) 0 else (minOf(match + query.length, end) - start + prefix.length).coerceAtLeast(from)
    return PostSnippet(prefix + body.substring(start, end) + suffix, from, to)
}

internal class RowKeys {
    private val occurrences = mutableMapOf<Pair<String, Long>, Int>()

    fun key(kind: String, id: Long?, page: Int, index: Int): String {
        if (id == null) return "$kind:page:$page:$index"
        val identity = kind to id
        val occurrence = occurrences[identity] ?: 0
        occurrences[identity] = occurrence + 1
        return "$kind:id:$id:$occurrence"
    }
}

internal data class PreparedPost(val post: PostEntry, val rule: FilterRule?)

/** Resolve an index in the full page, preferring the next surviving row over an earlier one. */
internal fun resolvePostAnchor(rows: List<PreparedPost>, targetIndex: Int): Long? {
    if (targetIndex !in rows.indices) return null
    for (i in targetIndex until rows.size) {
        if (rows[i].rule?.action != "delete") return rows[i].post.id
    }
    for (i in targetIndex - 1 downTo 0) {
        if (rows[i].rule?.action != "delete") return rows[i].post.id
    }
    return null
}

internal data class FeedPost(
    val key: String, val id: Long?, val message: String, val author: String,
    val fields: Map<String, String>, val canAct: Boolean
)

internal fun feedPosts(rows: List<JsonObject>, idField: String, page: Int, capability: String? = null): List<FeedPost> {
    val keys = RowKeys()
    return rows.mapIndexed { index, row ->
        val id = ApiPayloadReader.id(row, idField)
        val fields = ApiPayloadReader.filterFields(row)
        FeedPost(keys.key(idField, id, page, index), id, ApiPayloadReader.text(row, "message"),
            fields["username"].orEmpty(), fields, capability?.let { ApiPayloadReader.text(row, it) } == "true")
    }
}

internal data class FeedVisibility(val rawCount: Int, val renderableCount: Int) {
    val allDeleted get() = rawCount > 0 && renderableCount == 0
}

internal fun <T> Collection<T>.feedVisibility(ruleOf: (T) -> FilterRule?) =
    FeedVisibility(size, count { ruleOf(it)?.action != "delete" })

internal suspend fun filterFeed(posts: List<FeedPost>, rules: List<FilterRule>, path: String): List<Pair<FeedPost, FilterRule?>> =
    withContext(Dispatchers.Default) {
        val filters = RowFilters(rules, "posts", path)
        posts.map { post ->
            ensureActive()
            post to filters.match(post.fields, post.message)
        }
    }

internal data class PreparedFeed<T>(
    val rows: List<T>?, val preparing: Boolean
)

internal data class PreparedSnapshot<Source, Value>(val source: Source, val value: Value)

internal data class PreparedThreadList(
    val rows: List<ThreadEntry>,
    val rules: List<FilterRule>,
    val decisions: List<FilterRule?>
) {
    private val decisionsById = rows.indices.associate { rows[it].id to decisions[it] }
    fun rule(thread: ThreadEntry): FilterRule? = decisionsById[thread.id]
    fun visibility() = FeedVisibility(rows.size, decisions.count { it?.action != "delete" })
    fun appendHasRenderableRow(start: Int) = decisions.drop(start).any { it?.action != "delete" }
    fun finderExcludedIds() = rows.indices.asSequence()
        .filter { decisions[it]?.action == "hide" || decisions[it]?.action == "delete" }
        .map { rows[it].id }.toSet()
}

internal suspend fun prepareThreadList(
    rows: List<ThreadEntry>,
    rules: List<FilterRule>,
    path: String,
    previous: PreparedThreadList? = null
): PreparedThreadList = withContext(Dispatchers.Default) {
    val filters = RowFilters(rules, "threads", path)
    val prior = if (previous?.rules == rules) previous.rows.indices.associate { previous.rows[it] to previous.decisions[it] } else emptyMap()
    val decisions = rows.map { row ->
        ensureActive()
        if (prior.containsKey(row)) prior[row] else filters.match(row)
    }
    PreparedThreadList(rows.toList(), rules.toList(), decisions)
}

internal class PreparationSlot<Source : Any, Value> {
    var snapshot by mutableStateOf<PreparedSnapshot<Source, Value>?>(null)
        private set

    suspend fun replace(source: Source, prepare: suspend (Source) -> Value) {
        val value = prepare(source)
        currentCoroutineContext().ensureActive()
        snapshot = PreparedSnapshot(source, value)
    }

    fun clear() { snapshot = null }
}

/** Keep the last compatible snapshot while preparing its replacement. */
@Composable
internal fun <Source : Any, Value> rememberPreparedSnapshot(
    source: Source?,
    rules: List<FilterRule>?,
    prepare: suspend (Source, List<FilterRule>) -> Value
): PreparedSnapshot<Source, Value>? {
    val slot = remember(rules) { PreparationSlot<Source, Value>() }
    LaunchedEffect(source, rules) {
        if (source == null) slot.clear()
        else if (rules != null) slot.replace(source) { prepare(it, rules) }
    }
    return slot.snapshot.takeIf { source != null }
}

/** The caller scopes this to its resource and page. Previous rows can stay visible during refresh. */
@Composable
internal fun <Row, Prepared> rememberPreparedFeed(
    rows: List<Row>?, rules: List<FilterRule>?,
    prepare: suspend (List<Row>, List<FilterRule>) -> List<Prepared>
): PreparedFeed<Prepared> {
    val prepared = rememberPreparedSnapshot(rows, rules) { source, filters ->
        if (source.isEmpty()) emptyList() else prepare(source, filters)
    }
    return when {
        rows == null -> PreparedFeed(null, preparing = true)
        rows.isEmpty() -> PreparedFeed(emptyList(), preparing = false)
        else -> PreparedFeed(prepared?.value, preparing = prepared?.source != rows)
    }
}

internal suspend fun prepareReadingPage(posts: List<PostEntry>, rules: List<FilterRule>, path: String): List<PreparedPost> =
    withContext(Dispatchers.Default) {
        val filters = RowFilters(rules, "posts", path)
        posts.map { post ->
            ensureActive()
            PreparedPost(post, filters.match(post.filterFields, post.message))
        }
    }

/** One cache belongs to one active page (or the current reader for shared catalogs). */
internal class ReaderReads<K : Any, V : Any>(
    private val scope: CoroutineScope,
    private val load: suspend (K) -> V
) {
    private class Entry<V : Any> {
        @Volatile var value: V? = null
        lateinit var request: Deferred<Result<V>>
    }

    private val entries = ConcurrentHashMap<K, Entry<V>>()

    fun cached(key: K): V? = entries[key]?.value

    suspend fun read(key: K): V {
        val entry = entries.computeIfAbsent(key) {
            val slot = Entry<V>()
            slot.request = scope.async(start = CoroutineStart.LAZY) {
                try {
                    val value = load(key)
                    ensureActive()
                    slot.value = value
                    Result.success(value)
                } catch (e: CancellationException) {
                    entries.remove(key, slot)
                    throw e
                } catch (e: Exception) {
                    entries.remove(key, slot)
                    Result.failure(e)
                }
            }
            slot
        }
        return entry.request.await().getOrThrow()
    }

    fun invalidate(key: K) {
        entries.remove(key)?.request?.cancel()
    }
}

internal fun PostActionFields.withDetails(detail: PostActionFields): PostActionFields {
    fun permission(page: Boolean?, extra: Boolean?) = when {
        page == false || extra == false -> false
        else -> page ?: extra
    }
    return PostActionFields(
        author = author ?: detail.author, originalMessage = originalMessage ?: detail.originalMessage,
        canReact = permission(canReact, detail.canReact), canBookmark = permission(canBookmark, detail.canBookmark),
        canReport = permission(canReport, detail.canReport), canEdit = permission(canEdit, detail.canEdit),
        canDelete = permission(canDelete, detail.canDelete), bookmarked = bookmarked ?: detail.bookmarked,
        reaction = if (reactionKnown) reaction else detail.reaction,
        reactionKnown = reactionKnown || detail.reactionKnown,
        reactionCounts = detail.reactionCounts + reactionCounts
    )
}
