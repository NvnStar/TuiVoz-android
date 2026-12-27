package vn.tuivoz.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import vn.tuivoz.app.ui.components.avoidForumCutout
import vn.tuivoz.app.ui.components.ForumIconButton

internal enum class FindDirection(val step: Int, val label: String) {
    PREVIOUS(-1, "Tìm ở các trang trước"),
    NEXT(1, "Tìm ở các trang sau");

    fun exhaustedMessage() = if (this == PREVIOUS) "Không còn kết quả ở các trang trước." else "Không còn kết quả ở các trang sau."
}

internal data class ThreadMatch(val postId: Long, val snippet: PostSnippet)

internal suspend fun threadFindIndex(posts: List<PreparedPost>): List<Pair<Long, String>> = withContext(Dispatchers.Default) {
    posts.mapNotNull { (post, rule) ->
        ensureActive()
        if (rule?.action == "hide" || rule?.action == "delete") null
        else post.id to searchablePostBody(post.message)
    }
}

internal suspend fun threadMatches(index: List<Pair<Long, String>>, query: String): List<ThreadMatch> = withContext(Dispatchers.Default) {
    if (query.isBlank()) emptyList() else index.mapNotNull { (id, body) ->
        ensureActive()
        postSnippet(body, query, limit = 108, requireMatch = true)?.let { ThreadMatch(id, it) }
    }
}

internal sealed interface FindScan {
    data class Hit(val page: Int, val postId: Long) : FindScan
    data class Stopped(val nextPage: Int?, val error: String? = null) : FindScan
}

internal suspend fun scanThreadPages(
    firstPage: Int, lastPage: Int, direction: FindDirection,
    onPage: (Int) -> Unit = {}, readMatches: suspend (Int) -> List<ThreadMatch>
): FindScan {
    var page = firstPage
    repeat(5) {
        if (page !in 1..lastPage) return FindScan.Stopped(null)
        onPage(page)
        val hits = try {
            readMatches(page)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return FindScan.Stopped(page, e.message ?: "Không tải được trang.")
        }
        kotlin.coroutines.coroutineContext.ensureActive()
        val hit = if (direction == FindDirection.NEXT) hits.firstOrNull() else hits.lastOrNull()
        if (hit != null) return FindScan.Hit(page, hit.postId)
        page += direction.step
    }
    return FindScan.Stopped(page.takeIf { it in 1..lastPage })
}

internal data class FindRequest(val direction: FindDirection, val firstPage: Int, val sequence: Int)

internal class ThreadFindState {
    var open by mutableStateOf(false)
    var query by mutableStateOf("")
        private set
    var selected by mutableStateOf<Long?>(null)
    var handoff by mutableStateOf<FindScan.Hit?>(null)
    var request by mutableStateOf<FindRequest?>(null)
        private set
    var scanningPage by mutableStateOf<Int?>(null)
    var notice by mutableStateOf<String?>(null)
    val stopped = mutableStateMapOf<FindDirection, FindScan.Stopped>()
    private var sequence = 0

    fun search(value: String) {
        if (query != value) {
            invalidate()
            query = value
        }
    }

    fun cancel() {
        request = null
        scanningPage = null
    }

    fun invalidate(keepHandoff: Boolean = false) {
        cancel()
        selected = null
        if (!keepHandoff) handoff = null
        notice = null
        stopped.clear()
    }

    fun close() {
        open = false
        search("")
        invalidate()
    }

    fun start(direction: FindDirection, firstPage: Int) {
        if (request != null) return
        notice = null
        request = FindRequest(direction, firstPage, ++sequence)
        scanningPage = firstPage
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ThreadFindBar(
    find: ThreadFindState, page: Int, lastPage: Int, gutter: Dp, maxHeight: Dp,
    matches: List<ThreadMatch>?, ready: Boolean, onSelect: (Long) -> Unit
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    val active = vn.tuivoz.app.ui.LocalEntryActive.current
    LaunchedEffect(active) { if (active) focus.requestFocus() }
    BackHandler(enabled = vn.tuivoz.app.ui.LocalEntryIsCurrent.current && !WindowInsets.isImeVisible) { find.close() }
    val selected = matches.orEmpty().indexOfFirst { it.postId == find.selected }
    val next = matches?.getOrNull(selected + 1)
    val previous = if (selected < 0) matches?.lastOrNull() else matches?.getOrNull(selected - 1)
    val busy = find.request != null
    val queryPresent = normalizedPostQuery(find.query).isNotEmpty()
    Column(Modifier.fillMaxWidth().heightIn(max = maxHeight).avoidForumCutout()
        .verticalScroll(rememberScrollState()).padding(horizontal = gutter)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(find.query, find::search, Modifier.weight(1f).focusRequester(focus),
                singleLine = true, label = { Text("Tìm trong chủ đề") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    keyboard?.hide()
                    if (ready && !busy && selected < 0) next?.let { onSelect(it.postId) }
                }))
            if (find.query.isNotEmpty()) TextButton(onClick = { find.search("") }, Modifier.heightIn(min = 48.dp)) { Text("Xóa") }
            ForumIconButton("Đóng tìm trong chủ đề", Icons.Default.Close,
                onClick = { keyboard?.hide(); find.close() })
        }
        FlowRow(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.Center) {
            ForumIconButton("Kết quả trước", Icons.Default.KeyboardArrowUp,
                enabled = ready && !busy && previous != null,
                onClick = { previous?.let { onSelect(it.postId) } })
            ForumIconButton("Kết quả tiếp theo", Icons.Default.KeyboardArrowDown,
                enabled = ready && !busy && next != null,
                onClick = { next?.let { onSelect(it.postId) } })
            val status = when {
                busy -> "Đang tìm ở trang ${find.scanningPage}…"
                !queryPresent -> "Trang $page"
                matches == null || !ready -> "Đang tìm trên trang $page…"
                matches.isEmpty() -> "Không tìm thấy trên trang này"
                selected < 0 -> "Trang $page · ${matches.size} bài"
                else -> "Trang $page · ${selected + 1}/${matches.size} bài"
            }
            Text(status, Modifier.padding(horizontal = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodySmall)
            if (busy) TextButton(onClick = find::cancel, Modifier.heightIn(min = 48.dp)) { Text("Hủy") }
        }
        matches?.getOrNull(selected)?.let {
            Text(it.snippet.annotated(), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        find.notice?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodySmall) }
        if (!busy && ready && queryPresent && matches != null) FlowRow {
            for ((direction, local) in listOf(FindDirection.PREVIOUS to previous, FindDirection.NEXT to next)) {
                val cursor = find.stopped[direction]
                val candidate = if (cursor == null) page + direction.step else cursor.nextPage
                if (local == null && candidate != null && candidate in 1..lastPage) {
                    TextButton(onClick = { keyboard?.hide(); find.start(direction, candidate) },
                        modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(if (cursor?.error == null) direction.label else "Thử lại · ${direction.label}")
                    }
                }
            }
        }
    }
}
