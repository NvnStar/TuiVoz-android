/** Adaptive browsing keeps the active list mounted while a detail is selected. */
package vn.tuivoz.app.ui.navigation

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import vn.tuivoz.app.data.api.TuiVozRepository
import vn.tuivoz.app.ui.AdaptiveLayoutPolicy
import vn.tuivoz.app.ui.LocalEntryActive
import vn.tuivoz.app.ui.LocalEntryIsCurrent
import vn.tuivoz.app.ui.theme.detailChangeMotion
import vn.tuivoz.app.ui.screens.*
import vn.tuivoz.app.ui.components.ForumTopBar
import vn.tuivoz.app.ui.components.EmptyDetailPrompt
import vn.tuivoz.app.ui.components.ForumHeaderState

@Composable internal fun AdaptiveDestination(
    repository: TuiVozRepository,
    destination: String,
    accountKey: Long = 0,
    sectionKey: String = destination,
    tabRequestId: Long = 0,
    requestedTab: String? = null,
    onRequestApplied: (Long) -> Unit = {},
    resetSignal: Long = 0,
    paneResetGeneration: Int = 0,
    rootHeader: ForumHeaderState? = null,
    onSplitChanged: (Boolean) -> Unit = {},
    onRead: () -> Unit = {},
    onReply: (Long, ThreadReplyContext) -> Unit = { _, _ -> },
    replyResult: ThreadReplyResult? = null, consumeReply: () -> Unit = {},
    navigate: (String) -> Unit,
    onUp: (() -> Unit)? = null,
    viewerId: Long? = null,
    phoneChrome: Boolean = false,
    alertReads: AlertReadState? = null,
    inboxActive: () -> Boolean = { true }
) {
    var selection by rememberSaveable(accountKey, sectionKey, destination) { mutableStateOf<String?>(null) }
    var selectionRevision by rememberSaveable(accountKey, sectionKey, destination) { mutableIntStateOf(0) }
    var initialPage by rememberSaveable(accountKey, sectionKey, destination) { mutableIntStateOf(0) }
    val reader = key(accountKey, sectionKey, destination, selection, selectionRevision) {
        rememberReaderNavigation(selection?.removePrefix("thread/")?.toLongOrNull() ?: 0L, initialPage)
    }
    val handoff = LocalReaderHandoff.current
    var revision by rememberSaveable { mutableIntStateOf(0) }
    var appliedGeneration by rememberSaveable { mutableIntStateOf(paneResetGeneration) }
    var readerRequestId by rememberSaveable { mutableLongStateOf(0) }
    var readerRequestedPage by rememberSaveable(accountKey, sectionKey, destination) { mutableStateOf<Int?>(null) }
    var requestedThread by rememberSaveable(accountKey, sectionKey, destination) { mutableLongStateOf(0L) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = AdaptiveLayoutPolicy.profileUsesTwoPane(maxWidth.value)
        SideEffect { onSplitChanged(wide) }
        fun open(kind: String, id: Long, page: Int? = null) {
            val route = "$kind/$id"
            if (wide) {
                val target = page?.takeIf { it > 0 }
                if (kind == "thread" && reader.thread == id) {
                    if (target == null) return
                    reader.cancel()
                    requestedThread = id
                    readerRequestedPage = target
                    readerRequestId++
                } else {
                    if (selection == route && kind != "thread") return
                    reader.cancel()
                    readerRequestedPage = null
                    initialPage = target ?: 0
                    selectionRevision++
                    selection = route
                }
            } else if (kind == "thread" && page != null) navigate("thread/$id?page=$page&post=0")
            else navigate(route)
        }
        fun close() { selection = null; readerRequestedPage = null; revision++ }
        val active = LocalEntryActive.current
        var previewClosed by remember { mutableStateOf(false) }
        val detailPreview = rememberBackPreview(listOf(repository, accountKey, sectionKey, destination, selection, selectionRevision, paneResetGeneration, maxWidth),
            active && LocalEntryIsCurrent.current && wide && selection != null) { previewed ->
            previewClosed = previewed
            close()
        }
        if (selection != null && previewClosed) SideEffect { previewClosed = false }
        LaunchedEffect(wide, paneResetGeneration, active) {
            if (appliedGeneration != paneResetGeneration) {
                selection = null
                readerRequestedPage = null
                appliedGeneration = paneResetGeneration
            } else if (!wide && active) selection?.let {
                selection = null
                readerRequestedPage = null
                if (handoff != null && reader.thread > 0) handoff(reader.history)
                else navigate(if (reader.thread > 0) "thread/${reader.thread}" else it)
            }
        }
        val body: @Composable () -> Unit = {
            Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(if (wide) 0.43f else 1f).fillMaxHeight()) {
                 if (destination == "search") SearchScreen(repository,
                     onThread = { open("thread", it) }, onThreadPage = { id, page -> open("thread", id, page) },
                     onPost = { open("post", it) },
                     onMember = { navigate("profile/$it") }, onReset = { selection = null; readerRequestedPage = null }, showHeading = onUp == null,
                     phoneChrome = phoneChrome)
                  else InboxScreen(repository, initial = destination, accountKey = accountKey, sectionKey = sectionKey,
                      alertReads = alertReads, inboxActive = inboxActive,
                      viewerId = viewerId,
                     tabRequestId = tabRequestId, requestedTab = requestedTab, onRequestApplied = onRequestApplied,
                      resetSignal = resetSignal, rootHeader = rootHeader?.takeUnless { wide },
                    onThread = { open("thread", it) }, onThreadPage = { id, page -> open("thread", id, page) },
                    onPost = { open("post", it) },
                    onConversation = { open("conversation", it) },
                    onNew = { navigate("compose/conversation/new") },
                      onReset = { selection = null; readerRequestedPage = null }, revision = revision, onRead = onRead,
                      phoneChrome = phoneChrome)
            }
            if (wide) {
                VerticalDivider()
                BackLayers(detailPreview, selection, null, Modifier.weight(0.57f).fillMaxHeight()
                    .detailChangeMotion(selection, direction = if (selection != null) 1 else if (previewClosed) 0 else -1)) { route, _ ->
                    if (route == null) EmptyDetailPrompt("Chọn một mục để xem", Modifier.align(Alignment.Center))
                    else key(route, selectionRevision) {
                        val id = route.substringAfter('/').toLong()
                        when (route.substringBefore('/')) {
                             "post", "thread" -> CompositionLocalProvider(LocalReaderNavigation provides reader) {
                                ThreadDetailScreen(repository, if (route.startsWith("post/")) 0L else id,
                                 selectedPost = if (route.startsWith("post/")) id else 0L,
                                 initialPage = initialPage,
                                 onReply = onReply, onThreadDeleted = ::close, onUp = ::close,
                                 replyResult = replyResult?.takeIf { it.thread == reader.thread }, consumeReply = consumeReply,
                                 pageRequestId = readerRequestId, requestedPage = readerRequestedPage.takeIf { requestedThread == reader.thread },
                                 onPageRequestApplied = { if (it == readerRequestId && requestedThread == reader.thread) readerRequestedPage = null },
                                 phoneChrome = phoneChrome)
                             }
                             "conversation" -> ConversationScreen(repository, id, onReply = { navigate("compose/conversationReply/$id") }, onUp = ::close, onLeave = ::close, onRead = { revision++; onRead() })
                        }
                    }
                }
            }
            }
        }
        if (onUp != null) Column(Modifier.fillMaxSize()) {
            ForumTopBar(title = if (destination == "search") "Tìm kiếm" else if (destination == "bookmarks") "Bài đã lưu" else "Chủ đề theo dõi", onUp = onUp)
            Box(Modifier.weight(1f)) { body() }
        } else body()
    }
}
