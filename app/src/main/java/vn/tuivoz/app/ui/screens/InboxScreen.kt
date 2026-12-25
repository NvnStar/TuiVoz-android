/** Paginated native alerts, bookmarks, watched threads and private messages. */
package vn.tuivoz.app.ui.screens

import vn.tuivoz.app.ui.LocalEntryActive
import vn.tuivoz.app.ui.theme.PageMotionState
import vn.tuivoz.app.ui.theme.motionSelectionColor
import vn.tuivoz.app.ui.theme.pageChangeMotion

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.LayoutDirection
import vn.tuivoz.app.ui.theme.LocalForumPalette
import vn.tuivoz.app.ui.theme.onUnread
import vn.tuivoz.app.ui.theme.unreadSurface
import kotlinx.coroutines.flow.first
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import vn.tuivoz.app.data.api.*
import vn.tuivoz.app.ui.components.PostAuthorBody
import vn.tuivoz.app.ui.components.ForumHeaderState
import vn.tuivoz.app.ui.components.ForumTopBar
import vn.tuivoz.app.ui.components.observeForumScroll
import vn.tuivoz.app.ui.components.BBCodeRenderer
import vn.tuivoz.app.ui.components.ForumThreadRow
import vn.tuivoz.app.ui.components.FeedEmptyMessage
import vn.tuivoz.app.ui.components.FeedPageBar
import vn.tuivoz.app.ui.components.MemberAvatar
import vn.tuivoz.app.ui.components.LoadingSkeleton
import vn.tuivoz.app.ui.components.SkeletonKind
import vn.tuivoz.app.ui.components.ReadError
import vn.tuivoz.app.TuiVozApplication
import vn.tuivoz.app.data.preferences.PrivateBackup

private data class InboxRow(
    val key: String, val id: Long?, val title: String, val message: String, val preview: String,
    val fields: Map<String, String>, val thread: ThreadEntry?,
    val targetId: Long?, val targetType: String, val participants: InboxParticipants?
)


@Composable internal fun InboxScreen(repository: TuiVozRepository, initial: String = "alerts", onThread: (Long) -> Unit = {}, onConversation: (Long) -> Unit = {}, onPost: (Long) -> Unit = {}, onNew: () -> Unit = {}, onReset: () -> Unit = {}, revision: Int = 0, onRead: () -> Unit = {},
    accountKey: Long = 0, sectionKey: String = initial,
    tabRequestId: Long = 0, requestedTab: String? = null, onRequestApplied: (Long) -> Unit = {}, resetSignal: Long = 0,
    rootHeader: ForumHeaderState? = null, viewerId: Long? = null,
    onThreadPage: ((Long, Int) -> Unit)? = null,
    phoneChrome: Boolean = false, alertReads: AlertReadState? = null, inboxActive: () -> Boolean = { true }
) {
    var tab by rememberSaveable(accountKey, sectionKey, initial) { mutableStateOf(initial) }
    val tabMotion = remember(repository, accountKey, sectionKey, initial) { PageMotionState() }
    fun tabIndex(value: String) = if (value == "conversations") 1 else 0
    var page by rememberSaveable(accountKey, sectionKey, tab) { mutableIntStateOf(1) }
    val listState = key(accountKey, sectionKey, tab, page) { androidx.compose.foundation.lazy.rememberLazyListState() }
    var appliedRequest by rememberSaveable { mutableLongStateOf(0) }
    var appliedReset by rememberSaveable { mutableLongStateOf(resetSignal) }
    val entryActive = LocalEntryActive.current
    LaunchedEffect(tabRequestId, entryActive) {
        if (!entryActive) return@LaunchedEffect
        if (tabRequestId > appliedRequest) {
            tabMotion.cancel()
            requestedTab?.takeIf { it == "alerts" || it == "conversations" }?.let {
                rootHeader?.expand()
                tab = it; page = 1; listState.scrollToItem(0)
            }
            onReset()
            appliedRequest = tabRequestId
            onRequestApplied(tabRequestId)
        }
    }
    LaunchedEffect(resetSignal) {
        if (appliedReset != resetSignal) { rootHeader?.expand(); listState.scrollToItem(0); appliedReset = resetSignal }
    }
    var refresh by remember { mutableIntStateOf(0) }
    var rows by remember(repository, accountKey, sectionKey, tab, page) { mutableStateOf<List<InboxRow>?>(null) }
    val latestRead by rememberUpdatedState(onRead)
    val reads = alertReads ?: key(repository, accountKey) {
        val scope = rememberCoroutineScope()
        remember { AlertReadState(repository, scope, { repository.verifiedViewerId }, { latestRead() }) }
    }
    val alertRevision = if (tab == "alerts") reads.revision else 0
    var loading by remember(repository, accountKey, sectionKey, tab, page, refresh, revision, alertRevision) { mutableStateOf(true) }
    var error by remember(repository, accountKey, sectionKey, tab, page, refresh, revision, alertRevision) { mutableStateOf<String?>(null) }
    var lastPage by remember(repository, accountKey, sectionKey, tab, page) { mutableStateOf<Int?>(null) }
    var resolving by remember(accountKey, tab, page) { mutableStateOf(false) }
    var openError by remember(accountKey, tab, page) { mutableStateOf<String?>(null) }
    val active by rememberUpdatedState(entryActive)
    val sectionActive by rememberUpdatedState(inboxActive)
    val app = LocalContext.current.applicationContext as TuiVozApplication
    val observedBackup by app.preferences.backup.collectAsState(initial = null)
    val backup = observedBackup ?: PrivateBackup()
    val pageMotion = remember(repository, accountKey, sectionKey, tab) { PageMotionState() }
    LaunchedEffect(repository, accountKey, sectionKey, tab, page, refresh, revision, alertRevision) {
        try {
            val currentTab = tab
            val currentPage = page
            val completed = if (currentTab == "alerts") reads.completed() else emptyMap()
            val raw = withContext(Dispatchers.IO) {
                when (currentTab) {
                    "conversations" -> repository.conversations(currentPage)
                    "bookmarks" -> repository.bookmarks(currentPage)
                    "watched" -> repository.watched(currentPage)
                    else -> repository.alerts(currentPage)
                }
            }
            val (results, total) = withContext(Dispatchers.Default) {
                val root = ApiPayloadReader.root(raw)
                val list = when (currentTab) {
                    "bookmarks" -> ApiPayloadReader.linkedRows(root, "bookmarks", "Post")
                    "watched" -> ApiPayloadReader.linkedRows(root, currentTab, "Thread").ifEmpty {
                        ApiPayloadReader.linkedRows(root, "threads", "Thread").ifEmpty {
                            ApiPayloadReader.rows(root, "results", "data")
                        }
                    }
                    else -> ApiPayloadReader.rows(root, currentTab, "threads", "results", "data")
                }
                val keys = RowKeys()
                val idKey = when (currentTab) {
                    "alerts" -> "alert_id"
                    "conversations" -> "conversation_id"
                    "bookmarks" -> "content_id"
                    else -> "thread_id"
                }
                list.mapIndexed { index, row ->
                    ensureActive()
                    val thread = if (currentTab == "watched") ApiPayloadReader.threadEntry(row) else null
                    val id = thread?.id ?: if (currentTab == "bookmarks") {
                        ApiPayloadReader.id(row, "post_id") ?: ApiPayloadReader.id(row, idKey)
                    } else ApiPayloadReader.id(row, idKey)
                     val participants = when (currentTab) {
                         "alerts", "conversations" -> ApiPayloadReader.inboxParticipants(row, currentTab == "conversations")
                         else -> null
                     }
                     val titleFields = when (currentTab) {
                         "alerts" -> sequenceOf("alert_text", "content_title", "title")
                         "conversations" -> sequenceOf("title")
                         else -> sequenceOf("title", "username")
                     }
                     val title = titleFields.map { row.inboxText(it) }.firstOrNull(String::isNotBlank)
                         ?: when (currentTab) {
                             "alerts" -> "Thông báo"
                             "conversations" -> "Tin nhắn"
                             else -> "Nội dung #${id ?: ""}"
                         }
                     val message = row.inboxText("message")
                    InboxRow(
                        keys.key(currentTab, id, currentPage, index), id, title, message,
                        if (thread == null) BBCodeRenderer.plainText(message) else "",
                        thread?.filterFields ?: ApiPayloadReader.filterFields(row), thread,
                         ApiPayloadReader.id(row, "content_id"), row.inboxText("content_type"), participants
                    )
                } to ApiPayloadReader.lastPage(root)
            }
            ensureActive()
            if (currentTab == "alerts") {
                if (reads.revision != alertRevision) return@LaunchedEffect
                if (completed.isNotEmpty()) results.forEach { row ->
                    row.id?.let { reads.reconcile(completed, it, row.participants?.unread) }
                }
            }
            rows = results
            lastPage = total
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            pageMotion.cancel()
            tabMotion.cancel()
            error = e.message ?: "Không tải được hộp thư."
        }
        finally { loading = false }
    }
    val (displayed, preparing) = key(repository, accountKey, sectionKey, tab, page) {
        val currentTab = tab
        rememberPreparedFeed(rows, observedBackup?.filters) { currentRows, rules ->
            withContext(Dispatchers.Default) {
                val filters = RowFilters(rules, if (currentTab == "watched") "threads" else "posts", "/$currentTab")
                currentRows.map { row ->
                    ensureActive()
                    row to when (currentTab) {
                        "watched" -> row.thread?.let(filters::match)
                        "alerts", "conversations", "bookmarks" -> filters.match(row.fields, row.message)
                        else -> null
                    }
                }
            }
        }
    }
    val pageBodyMotion = Modifier.pageChangeMotion(pageMotion, page, displayed != null && !preparing && error == null,
        tabMotion, tabIndex(tab))
    val visibility = remember(displayed) { displayed?.feedVisibility { it.second } }
    LaunchedEffect(visibility?.renderableCount, tab, page, rootHeader) {
        if (visibility?.renderableCount == 0) rootHeader?.expand()
    }
    fun changePage(target: Int) {
        if (!loading && target > 0 && (target == page - 1 || target == page + 1 && lastPage?.let { target <= it } == true)) {
            loading = true
            rootHeader?.expand()
            pageMotion.request(target)
            page = target
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
      val gutter = if (maxWidth >= 600.dp) 16.dp else 12.dp
      val shortViewport = maxHeight < 520.dp
      Column(Modifier.fillMaxSize()) {
        val showSwitcher = initial == "alerts" || initial == "conversations"
        fun selectTab(next: String) {
            onReset(); rootHeader?.expand()
            if (next != tab) {
                tabMotion.select(tabIndex(tab), tabIndex(next))
                loading = true; error = null; tab = next
            }
        }
        if (showSwitcher && !phoneChrome) Row(Modifier.padding(horizontal = gutter, vertical = 4.dp)) {
            FilterChip(tab == "alerts", { selectTab("alerts") }, label = { InboxTabLabel("Thông báo", tab == "alerts") })
            Spacer(Modifier.width(8.dp))
            FilterChip(tab == "conversations", { selectTab("conversations") }, label = { InboxTabLabel("Tin nhắn", tab == "conversations") })
        }
        if (tab == "conversations" && !phoneChrome) TextButton(onClick = onNew, Modifier.padding(horizontal = gutter)) { Text("Tin nhắn mới") }
         error?.let { ReadError(it, gutter = gutter) { if (!loading) { loading = true; refresh++ } } }
        openError?.let { Text(it, Modifier.padding(horizontal = gutter), color = MaterialTheme.colorScheme.error) }
         if (displayed == null && error == null) LoadingSkeleton(SkeletonKind.Threads, Modifier.weight(1f).padding(horizontal = gutter))
         else if (displayed == null) Spacer(Modifier.weight(1f))
         else Box(Modifier.weight(1f).fillMaxWidth()) {
          LazyColumn(Modifier.fillMaxSize().then(pageBodyMotion).then(rootHeader?.let { Modifier.observeForumScroll(it, listState) } ?: Modifier), state = listState) {
             if (error == null && visibility?.renderableCount == 0) item("empty") {
                 val message = when (tab) {
                     "conversations" -> "Chưa có hội thoại."
                     "bookmarks" -> "Chưa có bài đã lưu."
                     "watched" -> "Chưa theo dõi chủ đề nào."
                     else -> "Chưa có thông báo."
                 }
                 FeedEmptyMessage(message, gutter, page, visibility.allDeleted)
             }
             if (visibility?.renderableCount != 0) items(displayed, key = { it.first.key }, contentType = { tab }) { (row, rule) ->
                val id = row.id
                var reveal by rememberSaveable(row.key, row.title, row.message, rule?.id) { mutableStateOf(false) }
                if (rule?.action != "delete") {
                    if (rule?.action == "hide" && !reveal) TextButton(onClick = { reveal = true },
                        Modifier.padding(horizontal = gutter).heightIn(min = 48.dp)) { Text("Nội dung đã ẩn · Hiện") }
                    else if (row.thread != null && id != null) {
                        val banned = bannedAuthor(repository, backup.settings.bannedUsers, row.fields)
                        ForumThreadRow(row.thread, backup.settings.fullNumbers, highlighted = rule?.action == "highlight",
                            authorStyle = MaterialTheme.typography.bodySmall.copy(
                                textDecoration = if (banned) androidx.compose.ui.text.style.TextDecoration.LineThrough else null
                            ), gutter = gutter,
                            onOpen = { onThread(id) },
                            onOpenLatestPage = { target ->
                                if (onThreadPage != null) onThreadPage(id, target) else onThread(id)
                            })
                    }
                     else if (row.participants != null) key(reads, sectionKey, tab, page, row.key, row.targetId, row.targetType, entryActive) {
                         val rowScope = rememberCoroutineScope()
                         val tappedPage = page
                         val alert = !row.participants.conversation
                         val result = if (alert) reads[id] else null
                         fun currentRow() = rows?.firstOrNull { it.key == row.key && it.id == id &&
                             it.targetId == row.targetId && it.targetType == row.targetType }
                         fun canOpen() = active && sectionActive() && tab == "alerts" && page == tappedPage &&
                             !repository.api.retired && currentRow() != null
                         fun unread() = if (reads[id] == AlertReadState.Result.Confirmed) false
                             else currentRow()?.participants?.unread
                         var manualRequest by remember { mutableIntStateOf(0) }
                         val dispatch by rememberUpdatedState<(AlertTarget) -> Unit> { target ->
                             when (target.type) {
                                 "post" -> onPost(target.id)
                                 "thread" -> onThread(target.id)
                                 else -> onConversation(target.id)
                             }
                         }
                         val identity = remember(row.participants, viewerId) { row.participants.identity(viewerId) }
                         val onOpen: (() -> Unit)? = if (id == null) null else ({
                             if (!resolving) {
                                 openError = null
                                 if (row.participants.conversation) onConversation(id)
                                 else if (canOpen()) {
                                     resolving = true
                                     val manualAtTap = manualRequest
                                     val viewerAtTap = repository.verifiedViewerId
                                     val autoMarkAtTap = observedBackup?.settings?.autoMarkAlertsRead == true &&
                                         reads[id] == null && unread() != false
                                     rowScope.launch(Dispatchers.Main.immediate) {
                                         val target = try {
                                             alertTarget(repository, id, row.targetId, row.targetType)
                                         } catch (e: CancellationException) {
                                             throw e
                                         } catch (e: Exception) {
                                             openError = e.message?.let { "Không thể mở thông báo: $it" }
                                                 ?: "Không thể mở thông báo này."
                                             return@launch
                                         } finally { resolving = false }
                                         ensureActive()
                                         if (!canOpen() || viewerAtTap != repository.verifiedViewerId) return@launch
                                         val latest = unread()
                                         val mark = autoMarkAtTap && observedBackup?.settings?.autoMarkAlertsRead == true &&
                                             manualAtTap == manualRequest && latest != false && (target.unread ?: latest) == true
                                         dispatch(target)
                                         if (mark) reads.mark(id, automatic = true)
                                     }
                                 }
                             }
                         })
                         val status = if (alert) unread() else row.participants.unread
                         InboxPrimaryRow(row.title, identity, row.preview, status,
                             row.participants.conversation, gutter, rule?.action == "highlight",
                             enabled = !resolving, onOpen = onOpen,
                             onMarkRead = if (!alert || id == null || status == false) null else ({
                                 if (canOpen() && unread() != false) {
                                     manualRequest++
                                     reads.mark(id, automatic = false)
                                 }
                             }), marking = result == AlertReadState.Result.Pending || result == AlertReadState.Result.Uncertain)
                         if (result == AlertReadState.Result.Failed || result == AlertReadState.Result.Uncertain) {
                             val uncertain = result == AlertReadState.Result.Uncertain
                             Text(if (uncertain) "Chưa rõ kết quả. Hãy tải lại trước khi thử lại." else "Không đánh dấu được thông báo.",
                                 Modifier.padding(horizontal = gutter), color = MaterialTheme.colorScheme.error)
                             if (uncertain) TextButton({ refresh++ }, enabled = !loading, modifier = Modifier.padding(horizontal = gutter)) {
                                 Text("Tải lại")
                             }
                         }
                     } else Surface(color = if (rule?.action == "highlight") MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface) {
                         Column(Modifier.fillMaxWidth().padding(horizontal = gutter, vertical = 8.dp)) {
                             Text(row.title, style = MaterialTheme.typography.titleMedium)
                             if (row.preview.isNotBlank()) Text(row.preview, maxLines = 3)
                             TextButton(enabled = id != null, onClick = {
                                 if (id != null) if (tab == "watched") onThread(id) else onPost(id)
                             }) { Text("Mở") }
                             HorizontalDivider()
                         }
                     }
                }
            }
        }
          if ((loading || preparing) && error == null) LinearProgressIndicator(Modifier.fillMaxWidth())
         }
         val shownPage = page
         FeedPageBar(shownPage, shownPage, lastPage, loading || preparing && error == null, gutter,
             onPrevious = { changePage(shownPage - 1) }, onNext = { changePage(shownPage + 1) })
         if (phoneChrome && showSwitcher) {
             if (tab == "conversations" && !shortViewport) {
                 TextButton(onClick = onNew, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                     Text("Tin nhắn mới")
                 }
             }
             Row(Modifier.fillMaxWidth().padding(horizontal = gutter, vertical = 4.dp),
                 verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                 InboxSwitcher(tab, ::selectTab, Modifier.weight(1f))
                 if (tab == "conversations" && shortViewport) {
                     IconButton(onClick = onNew, modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                         .semantics { contentDescription = "Tin nhắn mới" }) {
                         Icon(Icons.Default.Edit, contentDescription = null)
                     }
                 }
             }
         }
      }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InboxSwitcher(tab: String, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    val options = listOf("alerts" to "Thông báo", "conversations" to "Tin nhắn")
    SingleChoiceSegmentedButtonRow(modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        options.forEachIndexed { index, (value, label) ->
            SegmentedButton(
                selected = tab == value,
                onClick = { onSelect(value) },
                shape = SegmentedButtonDefaults.itemShape(index, options.size),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
            ) {
                InboxTabLabel(label, tab == value)
            }
        }
    }
}

@Composable
private fun InboxTabLabel(label: String, selected: Boolean) {
    val colors = MaterialTheme.colorScheme
    Text(label, maxLines = 2, color = motionSelectionColor(if (selected) colors.primary else colors.onSurfaceVariant))
}

private fun JsonObject.inboxText(field: String) = ApiPayloadReader.text(this, field).trim().takeUnless { it == "null" }.orEmpty()

private data class AlertTarget(val type: String, val id: Long, val unread: Boolean?)

private suspend fun resolveAlertTarget(
    repository: TuiVozRepository,
    id: Long,
    targetId: Long?,
    targetType: String,
    requireDetail: Boolean = false,
    missingContent: String = "Không tìm thấy nội dung của thông báo này.",
    unsupported: String = "Chưa hỗ trợ mở loại thông báo này.",
    missingConversation: String = "Không tìm thấy hội thoại của tin nhắn này."
): AlertTarget = withContext(Dispatchers.IO) {
    val alert = if (requireDetail || targetId == null || targetType.isBlank()) {
        ApiPayloadReader.detail(ApiPayloadReader.root(repository.alert(id)), "alert")
    } else null
    if (requireDetail && alert == null) error(missingContent)
    val type = alert?.inboxText("content_type")?.ifBlank { targetType } ?: targetType
    val content = alert?.let { ApiPayloadReader.id(it, "content_id") } ?: targetId
        ?: error(missingContent)
    val unread = alert?.let { ApiPayloadReader.inboxParticipants(it, false).unread }
    when (type) {
        "post", "thread", "conversation" -> AlertTarget(type, content, unread)
        "conversation_message" -> {
            val message = ApiPayloadReader.detail(ApiPayloadReader.root(repository.conversationMessage(content)), "message")
            AlertTarget("conversation", message?.let { ApiPayloadReader.id(it, "conversation_id") }
                ?: error(missingConversation), unread)
        }
        else -> error(unsupported)
    }
}

private suspend fun alertTarget(repository: TuiVozRepository, id: Long, targetId: Long?, targetType: String): AlertTarget =
    resolveAlertTarget(repository, id, targetId, targetType)

@Composable
internal fun InboxPrimaryRow(
    title: String, identity: InboxIdentity, preview: String, unread: Boolean?, conversation: Boolean,
    gutter: androidx.compose.ui.unit.Dp, highlighted: Boolean, enabled: Boolean = true,
    onOpen: (() -> Unit)?, onMarkRead: (() -> Unit)? = null, marking: Boolean = false
) {
    val palette = LocalForumPalette.current
    Surface(
        color = when {
            highlighted -> palette.selectedContainer
            unread == true -> palette.unreadSurface()
            else -> palette.content
        },
        contentColor = palette.text
    ) {
        Column(Modifier.fillMaxWidth().then(if (unread == true) Modifier.drawBehind {
            val barWidth = 4.dp.toPx()
            val start = if (layoutDirection == LayoutDirection.Rtl) size.width - barWidth else 0f
            drawRect(palette.unread, Offset(start, 0f), Size(barWidth, size.height))
        } else Modifier)) {
            val name = identity.name ?: "Thành viên"
            val label = if (identity.others == 0) name else "$name +${identity.others}"
            val status = when (unread) {
                true -> "Chưa đọc"
                false -> "Đã đọc"
                null -> "Chưa rõ trạng thái"
            }
            val open = if (onOpen == null) Modifier else Modifier.clickable(
                enabled = enabled, role = Role.Button,
                onClickLabel = if (conversation) "Mở hội thoại" else "Mở thông báo", onClick = onOpen
            )
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).then(open)
                .semantics(mergeDescendants = true) { if (!conversation || unread == true) stateDescription = status }
                .padding(horizontal = gutter, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                MemberAvatar(name, identity.avatar)
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = when {
                        unread == true -> FontWeight.Bold
                        conversation -> null
                        else -> FontWeight.Normal
                    })
                    val showName = !title.equals(label, ignoreCase = true)
                    if (conversation) {
                        if (showName) Text(label, style = MaterialTheme.typography.bodySmall)
                    } else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (showName) Text(label, style = MaterialTheme.typography.bodySmall)
                        if (unread == true) {
                            Surface(color = palette.unread, contentColor = palette.onUnread(), shape = RoundedCornerShape(50.dp)) {
                                Text(status, Modifier.padding(horizontal = 6.dp, vertical = 1.dp).clearAndSetSemantics {},
                                    style = MaterialTheme.typography.bodySmall, color = palette.onUnread(),
                                    maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                            }
                        } else {
                            Text(status, Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.bodySmall,
                                color = palette.secondaryText, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (preview.isNotBlank()) Text(preview, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
            if (onMarkRead != null) TextButton(onClick = onMarkRead, enabled = !marking,
                modifier = Modifier.padding(horizontal = gutter).heightIn(min = 48.dp)) { Text("Đánh dấu đã đọc") }
            HorizontalDivider()
        }
    }
}

@Composable fun ConversationScreen(repository: TuiVozRepository, id: Long, onReply: () -> Unit, onLeave: () -> Unit, onUp: (() -> Unit)? = null, onRead: () -> Unit = {}) {
    val app = LocalContext.current.applicationContext as TuiVozApplication
    val backup by app.preferences.backup.collectAsState(initial = null)
    var page by rememberSaveable(id) { mutableIntStateOf(1) }
    var refresh by remember { mutableIntStateOf(0) }
    var rows by remember(repository, id, page) { mutableStateOf<List<FeedPost>?>(null) }
    val listState = key(id, page) { androidx.compose.foundation.lazy.rememberLazyListState() }
    var lastPage by remember(repository, id, page) { mutableStateOf<Int?>(null) }
    var error by remember(repository, id, page, refresh) { mutableStateOf<String?>(null) }
    var writeError by remember(id) { mutableStateOf<String?>(null) }
    var loading by remember(repository, id, page, refresh) { mutableStateOf(true) }
    var editId by remember { mutableStateOf<Long?>(null) }
    var editText by remember { mutableStateOf("") }
    var confirmLeave by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var uncertain by remember { mutableStateOf(false) }
    var checkingEditOutcome by remember { mutableStateOf(false) }
    var editOutcomeReady by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun write(operation: () -> Unit, done: () -> Unit = { refresh++ }, trackUncertainty: Boolean = true) { busy = true; writeError = null; scope.launch {
         try { withContext(Dispatchers.IO) { operation() }; done() }
         catch (e: Exception) {
             if (e is CancellationException) throw e
             writeError = e.message
             if (trackUncertainty) uncertain = (e as? ApiError)?.uncertain == true
             refresh++
         }
        finally { busy = false }
    } }
    var canReply by remember(repository, id, page) { mutableStateOf(false) }
    var canLeave by remember(repository, id, page) { mutableStateOf(false) }
    var unreadDate by remember(repository, id, page) { mutableStateOf<Long?>(null) }
    var title by remember(repository, id) { mutableStateOf<String?>(null) }
    val pageMotion = remember(repository, id) { PageMotionState() }
    LaunchedEffect(repository, id, page, refresh) {
        try {
            val currentPage = page
            val raw = withContext(Dispatchers.IO) { repository.conversation(id, currentPage) }
            val (conversation, posts, total) = withContext(Dispatchers.Default) {
                val root = ApiPayloadReader.root(raw)
                val metadata = ApiPayloadReader.detail(root, "conversation") ?: error("Không tìm thấy hội thoại.")
                Triple(metadata, feedPosts(ApiPayloadReader.linkedRows(root, "messages", "Message"),
                    "message_id", currentPage, "can_edit"), ApiPayloadReader.lastPage(root))
            }
            canReply = ApiPayloadReader.text(conversation, "can_reply") != "false"
            canLeave = ApiPayloadReader.text(conversation, "can_leave") != "false"
            title = ApiPayloadReader.text(conversation, "title").trim()
                .takeUnless { it.isEmpty() || it.equals("null", ignoreCase = true) }
            unreadDate = if (ApiPayloadReader.text(conversation, "is_unread") == "true") ApiPayloadReader.id(conversation, "last_message_date") else null
            rows = posts
            lastPage = total
            if (checkingEditOutcome) {
                checkingEditOutcome = false
                editOutcomeReady = true
            }
        }
        catch (e: Exception) {
            if (e is CancellationException) throw e
            pageMotion.cancel()
            checkingEditOutcome = false
            error = e.message ?: "Không tải được hội thoại."
        }
        finally { loading = false }
    }
    val (displayed, preparing) = key(repository, id, page) {
        rememberPreparedFeed(rows, backup?.filters) { messages, rules -> filterFeed(messages, rules, "/conversations/$id") }
    }
    val pageBodyMotion = Modifier.pageChangeMotion(pageMotion, page, displayed != null && !preparing && error == null)
    val visibility = remember(displayed) { displayed?.feedVisibility { it.second } }
    fun reload() {
        if (!loading && !busy) { loading = true; refresh++ }
    }
    fun changePage(from: Int, target: Int) {
        if (page == from && !loading && !busy && target > 0 &&
            (target < from || lastPage?.let { target <= it } == true)) {
            loading = true
            pageMotion.request(target)
            page = target
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
      val gutter = if (maxWidth >= 600.dp) 16.dp else 12.dp
      val shortPane = maxHeight < 520.dp
      val actions: @Composable () -> Unit = {
          if (canReply || unreadDate != null || canLeave) Column(Modifier.fillMaxWidth()) {
              if (canReply) Button(onClick = onReply, enabled = !busy && !loading,
                  modifier = Modifier.fillMaxWidth().padding(horizontal = gutter, vertical = 2.dp)) { Text("Trả lời") }
              unreadDate?.let { date ->
                  TextButton(enabled = !busy && !loading, onClick = {
                      write({ repository.markConversationRead(id, date) }, { refresh++; onRead() }, trackUncertainty = false)
                  }, modifier = Modifier.padding(horizontal = gutter)) { Text("Đánh dấu đã đọc") }
              }
              if (canLeave) TextButton(enabled = !busy && !loading && !uncertain,
                  modifier = Modifier.padding(horizontal = gutter),
                  onClick = { confirmLeave = true }) { Text("Rời hội thoại") }
          }
      }
      Column(Modifier.fillMaxSize()) {
       ForumTopBar(title ?: "Hội thoại #$id", onUp = onUp, gutter = gutter)
       Column(Modifier.weight(1f)) {
         error?.let { ReadError(it, gutter = gutter, retry = ::reload) }
         writeError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
         if (uncertain && editId == null) {
             Text("Lần sửa tin nhắn có thể đã thành công. Hãy kiểm tra hội thoại trước khi sửa lại hoặc rời hội thoại.", color = MaterialTheme.colorScheme.error)
             TextButton(enabled = !busy && !checkingEditOutcome, onClick = {
                 checkingEditOutcome = true
                 loading = true
                 refresh++
             }) { Text("Kiểm tra kết quả sửa") }
             if (editOutcomeReady) TextButton(onClick = {
                 uncertain = false
                 editOutcomeReady = false
                 writeError = null
             }) { Text("Đã kiểm tra, cho phép tiếp tục") }
         }
          if (error == null && (!loading || displayed != null)) {
              TextButton(onClick = ::reload, Modifier.padding(horizontal = gutter), enabled = !loading && !busy) {
                  Text("Tải lại để kiểm tra nội dung")
              }
          }
          if (displayed == null && error == null) LoadingSkeleton(SkeletonKind.Posts, Modifier.weight(1f).padding(horizontal = gutter))
          else if (displayed == null) Spacer(Modifier.weight(1f))
          else Box(Modifier.weight(1f).fillMaxWidth()) {
           LazyColumn(Modifier.fillMaxSize().then(pageBodyMotion), state = listState) {
             if (error == null && visibility?.renderableCount == 0) item("empty") {
                 FeedEmptyMessage("Hội thoại chưa có tin nhắn.", gutter, page, visibility.allDeleted)
             }
              if (visibility?.renderableCount != 0) items(displayed, key = { it.first.key }, contentType = { "message" }) { (row, rule) ->
             var reveal by rememberSaveable(row.key, row.message, row.author, rule?.id) { mutableStateOf(false) }
            if (rule?.action != "delete") {
                 if (rule?.action == "hide" && !reveal) TextButton(onClick = { reveal = true }, Modifier.padding(horizontal = gutter)) { Text("Tin nhắn đã ẩn · Hiện") }
                else Surface(color = if (rule?.action == "highlight") MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface) {
                    Column {
                         PostAuthorBody(row.author, row.fields["avatar_url"], row.message, gutter,
                             authorId = row.fields["user_id"]?.toLongOrNull())
                         if (row.canAct && row.id != null) TextButton(enabled = !busy && !uncertain && !loading,
                             modifier = Modifier.padding(horizontal = gutter),
                             onClick = { editId = row.id; editText = row.message }) { Text("Sửa tin nhắn") }
                        HorizontalDivider()
                    }
                }
            }
        }
          if (shortPane) item(key = "conversation-actions", contentType = "conversation-actions") { actions() }
           }
           if (loading || busy || preparing && error == null) LinearProgressIndicator(Modifier.fillMaxWidth())
          }
          val shownPage = page
          FeedPageBar(shownPage, shownPage, lastPage, loading || busy || preparing && error == null, gutter,
              onPrevious = { changePage(shownPage, shownPage - 1) }, onNext = { changePage(shownPage, shownPage + 1) })
         if (!shortPane) actions()
       }
      }
    }
     if (editId != null) AlertDialog(
         onDismissRequest = { if (!busy) editId = null },
         title = { Text("Sửa tin nhắn #${editId}") },
         text = {
             Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                 OutlinedTextField(editText, { editText = it }, enabled = !busy && !uncertain, label = { Text("Nội dung") })
                 if (writeError != null) Text(writeError.orEmpty(), color = MaterialTheme.colorScheme.error)
                 if (uncertain) {
                     Text("Lần lưu có thể đã thành công. Hãy tải lại hội thoại để kiểm tra trước khi gửi lại.", color = MaterialTheme.colorScheme.error)
                     TextButton(enabled = !busy, onClick = { checkingEditOutcome = true; loading = true; refresh++ }) { Text("Kiểm tra kết quả") }
                     if (editOutcomeReady) TextButton(onClick = { uncertain = false; editOutcomeReady = false; writeError = null }) {
                         Text("Đã kiểm tra, cho phép sửa lại")
                     }
                 }
             }
         },
         confirmButton = { TextButton(enabled = !busy && !uncertain && editText.isNotBlank(), onClick = {
             val messageId = editId!!
             write({ repository.editConversationMessage(messageId, editText) }, { editId = null; refresh++ })
         }) { Text("Lưu") } },
         dismissButton = { TextButton(onClick = { editId = null }) { Text("Hủy") } }
     )
    if (confirmLeave) AlertDialog(onDismissRequest = { confirmLeave = false }, title = { Text("Rời hội thoại?") }, confirmButton = { TextButton(enabled = !busy, onClick = { confirmLeave = false; write({ repository.leaveConversation(id) }, onLeave) }) { Text("Rời") } }, dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text("Hủy") } })
}

@Composable internal fun AlertDestinationScreen(
    repository: TuiVozRepository, id: Long,
    onPost: (Long) -> Unit, onThread: (Long) -> Unit, onConversation: (Long) -> Unit,
    alertReads: AlertReadState? = null
) {
    val app = LocalContext.current.applicationContext as TuiVozApplication
    var resolving by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("Đang mở thông báo…") }
    var refresh by remember { mutableIntStateOf(0) }
    val active = LocalEntryActive.current
    val entryActive by rememberUpdatedState(LocalEntryActive.current)
    LaunchedEffect(repository, id, refresh, active) {
        if (!active) return@LaunchedEffect
        withContext(Dispatchers.Main.immediate) {
            val viewerAtStart = repository.verifiedViewerId?.takeIf { it > 0 }
            resolving = true
            failed = false
            notice = "Đang mở thông báo…"
            try {
                val target = resolveAlertTarget(
                    repository, id, targetId = null, targetType = "",
                    requireDetail = true,
                    missingContent = "Không tìm thấy nội dung thông báo.",
                    unsupported = "Thông báo này chưa có đích được hỗ trợ.",
                    missingConversation = "Không tìm thấy hội thoại."
                )
                if (!entryActive || repository.api.retired) return@withContext
                val reads = alertReads
                var autoMark = false
                if (reads != null && viewerAtStart != null && repository.verifiedViewerId == viewerAtStart &&
                    target.unread == true && reads[id] == null) {
                    autoMark = app.preferences.backup.first().settings.autoMarkAlertsRead
                }
                val mark = autoMark && entryActive && !repository.api.retired &&
                    viewerAtStart != null && repository.verifiedViewerId == viewerAtStart &&
                    reads != null && target.unread == true && reads[id] == null
                when (target.type) {
                    "post" -> onPost(target.id)
                    "thread" -> onThread(target.id)
                    else -> onConversation(target.id)
                }
                if (mark) reads?.mark(id, automatic = true)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                notice = e.message ?: "Không mở được thông báo."
                failed = true
            } finally {
                resolving = false
            }
        }
    }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (resolving) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(notice, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        } else {
            Text(notice)
            if (failed) TextButton(onClick = { refresh++ }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Thử lại") }
        }
    }
}
