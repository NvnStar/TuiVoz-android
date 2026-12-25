package vn.tuivoz.app.ui.components

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import vn.tuivoz.app.data.api.ApiPayloadReader
import vn.tuivoz.app.data.api.TuiVozRepository
import vn.tuivoz.app.data.api.effectiveDataSaving
import vn.tuivoz.app.data.filters.FilterRule
import vn.tuivoz.app.navigation.TuiVozRoute
import vn.tuivoz.app.ui.LocalEntryActive
import vn.tuivoz.app.ui.screens.PostTarget
import vn.tuivoz.app.ui.screens.RowFilters
import vn.tuivoz.app.ui.screens.postSnippet
import vn.tuivoz.app.ui.screens.searchablePostBody
import vn.tuivoz.app.ui.theme.LocalDisplayPreferences
import vn.tuivoz.app.ui.theme.LocalForumPalette

internal data class ThreadLinkPreview(
    val threadId: Long, val title: String, val author: String, val forum: String?, val excerpt: String?,
    val position: Int? = null
)

internal fun parseThreadLinkPreview(raw: String, target: TuiVozRoute.Thread, rules: List<FilterRule>): ThreadLinkPreview? {
    val root = ApiPayloadReader.root(raw)
    val post = target.postId?.let { ApiPayloadReader.detail(root, "post") ?: return null }
    val parent = ApiPayloadReader.detail(post ?: root, "thread") ?: return null
    val thread = ApiPayloadReader.threadEntry(parent, fallbackId = post?.let { ApiPayloadReader.id(it, "thread_id") })
        ?: return null
    if (thread.title.isBlank() || target.id != 0L && thread.id != target.id) return null
    val path = "/t/${thread.id}"
    if (RowFilters(rules, "threads", path).match(thread)?.action in setOf("hide", "delete")) return null
    if (post == null) return ThreadLinkPreview(thread.id, thread.title, thread.author, thread.forum, null)

    if (ApiPayloadReader.id(post, "post_id") != target.postId || ApiPayloadReader.id(post, "thread_id") != thread.id) return null
    val fields = ApiPayloadReader.filterFields(post)
    val message = (post["message"] as? JsonPrimitive)?.contentOrNull.orEmpty()
    if (RowFilters(rules, "posts", path).match(fields, message)?.action in setOf("hide", "delete")) return null
    val excerpt = postSnippet(searchablePostBody(message, excludeQuotes = true), "", limit = 180)?.text
    val position = ApiPayloadReader.text(post, "position").toIntOrNull()?.takeIf { it in 0 until Int.MAX_VALUE }
    return ThreadLinkPreview(thread.id, thread.title, fields["username"].orEmpty(), thread.forum, excerpt, position)
}

internal val LocalThreadLinkPreviews = staticCompositionLocalOf<ThreadLinkPreviews?> { null }

/** One short-lived, memory-only cache per verified viewer, server and filter configuration. */
internal class ThreadLinkPreviews(private val repository: TuiVozRepository, private val rules: List<FilterRule>) {
    private val viewer = repository.viewerCacheScope()
    private val lock = Mutex()
    private data class Entry(val preview: ThreadLinkPreview, val loadedAt: Long = SystemClock.elapsedRealtime())
    private val entries = LinkedHashMap<String, Entry>(32, .75f, true)

    private fun current() = viewer != null && !repository.api.retired && viewer == repository.viewerCacheScope()

    private fun key(target: TuiVozRoute.Thread) = target.postId?.let { "post:$it" } ?: "thread:${target.id}"

    // The cache is accessed on the UI thread. Only the request and parsing run on IO.
    fun cached(target: TuiVozRoute.Thread): ThreadLinkPreview? {
        val entry = entries[key(target)] ?: return null
        if (!current() || SystemClock.elapsedRealtime() - entry.loadedAt >= 60_000L) return null
        return entry.preview.takeIf { target.id == 0L || it.threadId == target.id }
    }

    fun postHint(id: Long, expected: Long): PostTarget? {
        val preview = cached(TuiVozRoute.Thread(expected, postId = id)) ?: return null
        return PostTarget(preview.threadId, id, preview.position ?: return null)
    }

    // Serialize background previews so repeated embeds share a read and never fan out during a scroll.
    suspend fun load(target: TuiVozRoute.Thread): ThreadLinkPreview? = lock.withLock {
        if (!current()) return null
        cached(target)?.let { return it }
        val preview = try {
            withContext(Dispatchers.IO) {
                val raw = target.postId?.let(repository::post) ?: repository.threadMeta(target.id)
                parseThreadLinkPreview(raw, target, rules)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } ?: return null
        if (!current()) return null
        entries[key(target)] = Entry(preview)
        if (entries.size > 32) entries.remove(entries.keys.first())
        preview
    }
}

@Composable
internal fun ThreadLinkCard(target: TuiVozRoute.Thread, onOpen: () -> Unit) {
    val previews = LocalThreadLinkPreviews.current
    val active = LocalEntryActive.current
    val mode = LocalDisplayPreferences.current.dataSaving
    val context = LocalContext.current
    var visible by remember { mutableStateOf(false) }
    var preview by remember(previews, target, mode) { mutableStateOf(previews?.cached(target)) }
    LaunchedEffect(previews, target, visible, active, mode) {
        if (previews != null && visible && active && preview == null && !effectiveDataSaving(context, mode)) {
            preview = previews.load(target)
        }
    }
    val label = target.postId?.let { "Mở bài viết #$it" } ?: "Mở chủ đề #${target.id}"
    DisableSelection {
        Box(Modifier.onVisibilityChanged(minDurationMs = 200, minFractionVisible = .1f) { visible = it }) {
            val data = preview
            if (data == null) {
                TextButton(onClick = onOpen) { Text(label) }
            } else {
                val palette = LocalForumPalette.current
                val shape = MaterialTheme.shapes.medium
                Column(Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(shape)
                    .background(palette.content).border(1.dp, palette.divider, shape)
                    .clickable(role = Role.Button, onClickLabel = label, onClick = onOpen)
                    .heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(data.title, Modifier.weight(1f), color = palette.link, style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, null, Modifier.size(18.dp), tint = palette.link)
                    }
                    val byline = listOfNotNull(data.author.takeIf { it.isNotBlank() }, data.forum).joinToString(" · ")
                    if (byline.isNotEmpty()) Text(byline, color = palette.secondaryText, style = MaterialTheme.typography.bodySmall,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    data.excerpt?.let {
                        Text(it, color = palette.text, style = MaterialTheme.typography.bodyMedium,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
