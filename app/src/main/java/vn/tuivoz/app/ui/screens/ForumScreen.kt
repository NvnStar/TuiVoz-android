/** Native forum hierarchy and paginated latest/forum thread lists. */
package vn.tuivoz.app.ui.screens

import androidx.compose.foundation.layout.*
import vn.tuivoz.app.ui.navigation.BackLayers
import vn.tuivoz.app.ui.navigation.rememberBackPreview
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import vn.tuivoz.app.TuiVozApplication
import vn.tuivoz.app.data.api.*
import vn.tuivoz.app.data.cache.CacheKind
import vn.tuivoz.app.data.preferences.ForumHomePreferences
import vn.tuivoz.app.data.preferences.ForumHomeState
import vn.tuivoz.app.data.preferences.MAX_FORUM_PINS
import vn.tuivoz.app.data.preferences.PrivateBackup
import vn.tuivoz.app.data.filters.FilterRule
import vn.tuivoz.app.ui.AdaptiveLayoutPolicy
import vn.tuivoz.app.ui.components.ForumThreadRow
import vn.tuivoz.app.ui.components.FeedEmptyMessage
import vn.tuivoz.app.ui.components.EmptyDetailPrompt
import vn.tuivoz.app.ui.components.FeedPageBar
import vn.tuivoz.app.ui.components.PageJumpSheet
import vn.tuivoz.app.ui.components.ActionMenuItem
import vn.tuivoz.app.ui.components.ActionDivider
import vn.tuivoz.app.ui.components.ForumTopBar
import vn.tuivoz.app.ui.components.ForumIconButton
import vn.tuivoz.app.ui.components.forumHeadingStyle
import vn.tuivoz.app.ui.components.ForumHeaderState
import vn.tuivoz.app.ui.components.ForumBarSlot
import vn.tuivoz.app.ui.components.ForumPagerState
import vn.tuivoz.app.ui.components.listPadding
import vn.tuivoz.app.ui.components.CollapsibleForumHeader
import vn.tuivoz.app.ui.components.rememberForumHeader
import vn.tuivoz.app.ui.components.observeForumScroll
import vn.tuivoz.app.ui.components.observeHeaderFocus
import vn.tuivoz.app.ui.components.LoadingSkeleton
import vn.tuivoz.app.ui.components.SkeletonKind
import vn.tuivoz.app.ui.components.ReadError
import vn.tuivoz.app.ui.components.ForumDirectorySnapshot
import vn.tuivoz.app.ui.components.ForumHomeSheet
import vn.tuivoz.app.ui.components.ForumHomeIntro
import vn.tuivoz.app.ui.components.HomeForumRow
import vn.tuivoz.app.ui.components.ReadingHistorySheet
import vn.tuivoz.app.data.preferences.ReadThread
import vn.tuivoz.app.ui.LocalReadingHistory
import vn.tuivoz.app.ui.components.ForumPersonalSections
import vn.tuivoz.app.ui.components.ForumHomeEditorContent
import vn.tuivoz.app.ui.components.ForumPickerContent
import vn.tuivoz.app.ui.components.ForumTopicFinderContent
import vn.tuivoz.app.ui.components.ForumSheetHost
import vn.tuivoz.app.ui.navigation.ForumPresentation
import vn.tuivoz.app.ui.navigation.ForumSlot
import vn.tuivoz.app.ui.navigation.availablePinnedForums
import vn.tuivoz.app.ui.navigation.filterLoadedTopics
import vn.tuivoz.app.ui.navigation.forumPresentation
import vn.tuivoz.app.ui.navigation.resolveForumSlots
import vn.tuivoz.app.ui.navigation.swapResolvedSlots
import vn.tuivoz.app.ui.theme.LocalForumPalette
import vn.tuivoz.app.ui.theme.pageChangeMotion
import vn.tuivoz.app.ui.theme.PageMotionState
import vn.tuivoz.app.ui.theme.detailChangeMotion
import vn.tuivoz.app.ui.LocalEntryActive
import vn.tuivoz.app.ui.LocalEntryIsCurrent

// Always save a page-local fallback; absolute coordinates require the original retained window.
internal class ForumPosition(initial: Int, index: Int = 0, offset: Int = 0, childCount: Int = 0,
                             snapshot: ForumListSnapshot? = null) {
    var page by mutableIntStateOf(initial)
        private set
    var list by mutableStateOf(LazyListState(index, offset))
        private set
    var retained = snapshot
        private set
    private val starts = snapshot?.starts?.toMutableList() ?: mutableListOf(0)
    fun boundaries() = starts.toList()
    private var children = childCount.coerceAtLeast(0)

    fun updateChildren(count: Int) { children = count.coerceAtLeast(0) }

    fun record(extra: Int, sizeBeforeAppend: Int, childCount: Int? = null) {
        childCount?.let(::updateChildren)
        if (extra == 0) starts.clear()
        if (extra == starts.size) starts.add(if (extra == 0) 0 else sizeBeforeAppend)
    }

    fun jump(target: Int) {
        retained = null
        page = target
        list = LazyListState()
        record(0, 0)
    }

    private fun visiblePosition(): List<Int> {
        val index = list.firstVisibleItemIndex
        val topicIndex = (index - children).coerceAtLeast(0)
        val extra = starts.indexOfLast { it <= topicIndex }.coerceAtLeast(0)
        return listOf(page + extra, index - starts[extra], list.firstVisibleItemScrollOffset, children)
    }

    fun keepVisiblePage() {
        retained = null
        val (target, index, offset) = visiblePosition()
        page = target
        list = LazyListState(index, offset)
        record(0, 0)
    }

    companion object {
        val Saver = saver(null)
        fun saver(lookup: ((Int, Int, Int) -> ForumListSnapshot?)?) = listSaver<ForumPosition, Int>(
            save = {
                val local = it.visiblePosition()
                if (lookup == null) local else local + listOf(it.page, it.list.firstVisibleItemIndex, it.starts.lastIndex)
            },
            restore = { saved ->
                val children = saved.getOrNull(3) ?: 0
                val retained = if (saved.size == 7) lookup?.invoke(saved[4], saved[6], children) else null
                if (retained != null) ForumPosition(retained.page, saved[5], saved[2], children, retained)
                else ForumPosition(saved[0], saved[1], saved[2], children)
            }
        )
    }
}

enum class ForumMode { TREE, LATEST, FORUM }

@Composable fun ForumScreen(repository: TuiVozRepository, onOpenThread: (Long) -> Unit = {}, onForum: (Long) -> Unit = {}, forumId: Long? = null, onCompose: (Long) -> Unit = {}, onReply: (Long, ThreadReplyContext) -> Unit, initialPage: Int = 1,
    replyResult: ThreadReplyResult? = null, consumeReply: () -> Unit = {},
    onOpenThreadPage: ((Long, Int) -> Unit)? = null,
    listKind: ForumMode = if (forumId == null) ForumMode.TREE else ForumMode.FORUM,
    accountKey: Long = 0, sectionKey: String = listKind.name, retentionKey: String? = null,
    pageRequestId: Long = 0, requestedPage: Int? = null, onRequestApplied: (Long) -> Unit = {},
    resetSignal: Long = 0, paneResetGeneration: Int = 0,
    refreshRequest: Long = 0, onNewPost: (() -> Unit)? = null, onUp: (() -> Unit)? = null,
    rootHeader: ForumHeaderState? = null, onHeaderVisible: (Boolean) -> Unit = {}, onSplitChanged: (Boolean) -> Unit = {},
    directory: ForumDirectorySnapshot? = null,
    onRetryDirectory: (() -> Unit)? = null,
    forumHomeState: ForumHomeState = ForumHomeState(),
    homeEditable: Boolean = false,
    homeBusy: Boolean = false,
    homeErrorMessage: String? = null,
    onUpdateForumHome: ((ForumHomePreferences) -> ForumHomePreferences, () -> Unit) -> Unit = { _, done -> done() },
    onResetForumHomeCorrupt: () -> Unit = {},
    onOpenLatest: () -> Unit = {},
    onOpenSearch: (() -> Unit)? = null,
    onOpenAccount: (() -> Unit)? = null,
    onOpenSettings: (() -> Unit)? = null,
    railChrome: Boolean? = null,
    pickerRequestId: Long = 0,
    requestedPickerSlot: Int? = null,
    onPickerRequestApplied: (Long) -> Unit = {},
) {
    val app = LocalContext.current.applicationContext as TuiVozApplication
    val observedBackup by app.preferences.backup.collectAsState(initial = null)
    val backup = observedBackup ?: PrivateBackup()
    val homePreferences = forumHomeState.preferences
    var pinNotice by remember { mutableStateOf<String?>(null) }
    var selectedThreadId by rememberSaveable(accountKey, sectionKey, listKind, forumId) { mutableStateOf<Long?>(null) }
    var selectedInitialPage by rememberSaveable(accountKey, sectionKey, listKind, forumId) { mutableIntStateOf(0) }
    var selectionRevision by rememberSaveable(accountKey, sectionKey, listKind, forumId) { mutableIntStateOf(0) }
    val reader = key(accountKey, sectionKey, listKind, forumId, selectedThreadId, selectionRevision) {
        rememberReaderNavigation(selectedThreadId ?: 0, selectedInitialPage)
    }
    val handoff = LocalReaderHandoff.current
    var readerRequestId by rememberSaveable { mutableLongStateOf(0) }
    var readerRequestedPage by rememberSaveable(accountKey, sectionKey, listKind, forumId) { mutableStateOf<Int?>(null) }
    var requestedThread by rememberSaveable(accountKey, sectionKey, listKind, forumId) { mutableLongStateOf(0L) }
    val latest = listKind != ForumMode.TREE
    val snapshotKey = remember(repository, accountKey, retentionKey, sectionKey, listKind, forumId) {
        retentionKey?.let { ForumSnapshotStore.key(repository.origin.namespace, accountKey, it, sectionKey, listKind, forumId) }
    }
    val positionSaver = remember(snapshotKey) {
        if (snapshotKey == null) ForumPosition.Saver else ForumPosition.saver { base, appended, children ->
            app.forumSnapshots.matching(snapshotKey, base, appended, children)
        }
    }
    val position = rememberSaveable(repository, snapshotKey, accountKey, sectionKey, listKind, forumId, saver = positionSaver) {
        ForumPosition(initialPage)
    }
    val page = position.page
    val threadsState = position.list
    val restoredSnapshot = position.retained
    val pageMotion = remember(repository, accountKey, sectionKey, listKind, forumId) { PageMotionState() }
    val entryActive = LocalEntryActive.current
    val treeState = key(accountKey) { androidx.compose.foundation.lazy.rememberLazyListState() }
    var appliedRequest by rememberSaveable { mutableLongStateOf(0) }
    var appliedReset by rememberSaveable { mutableLongStateOf(resetSignal) }
    var appliedPaneGeneration by rememberSaveable { mutableIntStateOf(paneResetGeneration) }
    var sheet by remember(accountKey, sectionKey, listKind, forumId) { mutableStateOf<ForumHomeSheet?>(null) }
    var forumMenuOpen by remember(repository, forumId) { mutableStateOf(false) }
    var pageJumpOpen by remember(repository, accountKey, sectionKey, listKind, forumId) { mutableStateOf(false) }
    var appliedPickerRequest by rememberSaveable { mutableLongStateOf(pickerRequestId) }
    var topicQuery by remember { mutableStateOf("") }
    LaunchedEffect(pickerRequestId, requestedPickerSlot, entryActive) {
        if (!entryActive) return@LaunchedEffect
        if (pickerRequestId > appliedPickerRequest) {
            requestedPickerSlot?.let { slot ->
                sheet = if (slot == 0) ForumHomeSheet.PICKER_SLOT_FIRST else ForumHomeSheet.PICKER_SLOT_SECOND
            }
            appliedPickerRequest = pickerRequestId
            onPickerRequestApplied(pickerRequestId)
        }
    }
    LaunchedEffect(pageRequestId, entryActive) {
        if (!entryActive) return@LaunchedEffect
        if (pageRequestId > appliedRequest) {
            pageMotion.cancel()
            snapshotKey?.let(app.forumSnapshots::remove)
            requestedPage?.takeIf { it > 0 }?.let { position.jump(it) }
            selectedThreadId = null
            selectedInitialPage = 0
            readerRequestedPage = null
            appliedRequest = pageRequestId
            onRequestApplied(pageRequestId)
        }
    }
    LaunchedEffect(paneResetGeneration) {
        if (appliedPaneGeneration != paneResetGeneration) {
            selectedThreadId = null
            selectedInitialPage = 0
            readerRequestedPage = null
            appliedPaneGeneration = paneResetGeneration
        }
    }
    val mode = observedBackup?.settings?.infiniteScroll
    var extraPages by remember(repository, threadsState) { mutableIntStateOf(restoredSnapshot?.extraPages ?: 0) }
    var appended by remember(repository, threadsState) { mutableIntStateOf(restoredSnapshot?.appended ?: 0) }
    var previousMode by remember(position) { mutableStateOf<String?>(null) }
    LaunchedEffect(mode, position) {
        if (mode == "off" && previousMode != null && previousMode != "off" && extraPages > 0) {
            position.keepVisiblePage()
        }
        if (mode != null) previousMode = mode
    }
    var refresh by remember { mutableIntStateOf(0) }
    var appliedRefresh by remember { mutableLongStateOf(refreshRequest) }
    var localNodes by remember(repository, accountKey, forumId) { mutableStateOf<List<ForumEntry>>(emptyList()) }
    var localDirectoryLoading by remember(repository, accountKey, forumId, listKind) {
        mutableStateOf(listKind != ForumMode.LATEST || forumId != null)
    }
    var localDirectoryError by remember(repository, accountKey, forumId) { mutableStateOf<String?>(null) }
    var localDirectoryRetry by remember { mutableIntStateOf(0) }
    LaunchedEffect(repository, accountKey, forumId, listKind, localDirectoryRetry, directory) {
        if (directory != null) return@LaunchedEffect
        if (listKind == ForumMode.LATEST && forumId == null) {
            localDirectoryLoading = false
            localDirectoryError = null
            return@LaunchedEffect
        }
        localDirectoryLoading = localNodes.isEmpty()
        localDirectoryError = null
        try {
            val result = repository.readCached(
                repository.viewerCacheScope(), CacheKind.DIRECTORY, "nodes",
                force = localDirectoryRetry > 0
            ) { withContext(Dispatchers.IO) { repository.nodes() } }
            localNodes = withContext(Dispatchers.Default) { ApiPayloadReader.nodeTree(ApiPayloadReader.root(result.payload)) }
            if (result.error != null) localDirectoryError = "Không thể làm mới danh sách chuyên mục."
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            localDirectoryError = e.message ?: "Không tải được diễn đàn."
        } finally {
            localDirectoryLoading = false
        }
    }
    val nodes = directory?.nodes ?: localNodes
    val directoryLoading = directory?.loading ?: localDirectoryLoading
    val directoryError = directory?.error ?: localDirectoryError
    val retryDirectory: () -> Unit = {
        if (directory != null) onRetryDirectory?.invoke() else { localDirectoryRetry++ }
    }
    val slots: List<ForumSlot> = remember(nodes, homePreferences, directoryLoading) {
        resolveForumSlots(nodes, homePreferences, directoryLoading)
    }
    val presentation = remember(nodes, forumId, listKind) {
        if (forumId != null && (listKind == ForumMode.FORUM || listKind == ForumMode.TREE)) {
            forumPresentation(nodes.firstOrNull { it.id == forumId })
        } else ForumPresentation.STANDARD
    }
    val pins = if (homeEditable) availablePinnedForums(nodes, homePreferences).take(MAX_FORUM_PINS) else emptyList()
    fun applyHomeUpdate(change: (ForumHomePreferences) -> ForumHomePreferences, onApplied: () -> Unit = {}) {
        if (!homeEditable || homeBusy) return
        onUpdateForumHome(change, onApplied)
    }
    fun togglePin(id: Long) {
        if (!homeEditable) return
        val current = homePreferences
        if (current.isPinned(id)) {
            pinNotice = null
            applyHomeUpdate({ it.unpin(id) })
        } else if (current.pinnedIds.size >= MAX_FORUM_PINS) {
            pinNotice = "Đã đủ 6 chuyên mục. Bỏ ghim một mục để thêm."
        } else {
            pinNotice = null
            applyHomeUpdate({ it.pin(id) })
        }
    }
    var threads by remember(repository, threadsState) { mutableStateOf(restoredSnapshot?.threads) }
    val rules = observedBackup?.filters
    val resourceScope = remember(repository, accountKey, sectionKey, listKind, forumId, page, threadsState) {
        listOf(repository, accountKey, sectionKey, listKind, forumId, page, threadsState)
    }
    var preparedSnapshot by remember(resourceScope) {
        mutableStateOf(restoredSnapshot?.let { PreparedSnapshot(it.threads, it.prepared) })
    }
    var initialLoadPending by remember(resourceScope) { mutableStateOf(restoredSnapshot == null) }
    var restoredFrame by remember(resourceScope) { mutableStateOf(restoredSnapshot != null) }
    val snapshotEpoch = remember(resourceScope) { longArrayOf(app.forumSnapshots.epoch) }
    LaunchedEffect(resourceScope, threads, rules) {
        val rows = threads ?: return@LaunchedEffect
        val activeRules = rules ?: return@LaunchedEffect
        val previous = preparedSnapshot?.value?.takeIf { it.rules == activeRules }
        val prepared = prepareThreadList(rows, activeRules, if (forumId == null) "/" else "/f/$forumId", previous)
        ensureActive()
        preparedSnapshot = PreparedSnapshot(rows, prepared)
    }
    val compatibleSnapshot = preparedSnapshot?.takeIf { rules == null || it.value.rules == rules }
    val prepared = compatibleSnapshot?.value
    val displayedThreads = prepared?.rows.orEmpty()
    val childForums = remember(nodes, forumId) {
        if (forumId == null) emptyList() else {
            val parent = nodes.firstOrNull { it.id == forumId }
            if (parent == null) emptyList() else nodes.filter { node ->
                node.parent == forumId && node.depth == parent.depth + 1 && node.displayInList &&
                    (node.type == "Forum" || node.type == "SearchForum")
            }
        }
    }
    val visibility = prepared?.visibility()
    SideEffect { if (visibility != null) position.updateChildren(childForums.size) }
    var newestPageStart by remember(repository, threadsState) {
        mutableIntStateOf(restoredSnapshot?.newestPageStart ?: 0)
    }
    val latestPageProgress = remember(prepared, newestPageStart) {
        prepared?.appendHasRenderableRow(newestPageStart) == true
    }
    val initialRestoredState = restoredSnapshot != null && refresh == 0 && extraPages == restoredSnapshot.extraPages
    var loading by remember(repository, threadsState, refresh, extraPages) { mutableStateOf(!initialRestoredState) }
    var error by remember(repository, threadsState, refresh, extraPages) {
        mutableStateOf(if (initialRestoredState) restoredSnapshot?.error else null)
    }
    var lastPage by remember(repository, threadsState) { mutableStateOf(restoredSnapshot?.lastPage) }
    var staleNotice by remember(repository, threadsState) { mutableStateOf(restoredSnapshot?.staleNotice) }
    var observedRefresh by remember(repository, threadsState) { mutableIntStateOf(refresh) }
    fun reload() {
        if (!latest) {
            retryDirectory()
            return
        }
        if (!loading && position.list === threadsState) {
            restoredFrame = false
            snapshotEpoch[0] = app.forumSnapshots.epoch
            loading = true
            refresh++
        }
    }
    LaunchedEffect(resetSignal) {
        if (appliedReset != resetSignal) {
            if (selectedThreadId != null) {
                selectedThreadId = null
                selectedInitialPage = 0
                readerRequestedPage = null
            } else {
                if (listKind == ForumMode.TREE) treeState.scrollToItem(0) else position.list.scrollToItem(0)
                snapshotKey?.let(app.forumSnapshots::remove)
                if (latest) reload()
            }
            appliedReset = resetSignal
        }
    }
    LaunchedEffect(refreshRequest, loading) {
        if (listKind == ForumMode.LATEST && !loading && appliedRefresh != refreshRequest) {
            appliedRefresh = refreshRequest
            reload()
        }
    }
    val needsDirectory = listKind == ForumMode.FORUM
    val forumNode = forumId?.let { id -> nodes.find { it.id == id } }
    val node = forumNode.takeIf { needsDirectory }
    val missing = needsDirectory && node == null
    var loadedType by remember(resourceScope) { mutableStateOf(node?.type) }
    val requestRefresh = refresh
    LaunchedEffect(resourceScope, requestRefresh, extraPages, node?.id, node?.type,
        missing && directoryLoading, directoryError.takeIf { missing }) {
        if (!latest) {
            loading = false
            return@LaunchedEffect
        }
        val typeChanged = node != null && loadedType != null && loadedType != node.type
        val force = initialLoadPending || requestRefresh != observedRefresh || typeChanged
        val append = !typeChanged && extraPages > appended
        if (!force && !append) return@LaunchedEffect
        if (missing) {
            loading = directoryLoading
            error = if (!directoryLoading) directoryError ?: "Không tìm thấy chuyên mục." else null
            return@LaunchedEffect
        }
        snapshotEpoch[0] = app.forumSnapshots.epoch
        loading = true; error = null; staleNotice = null
        val indexes = ((if (append) extraPages else 0)..extraPages).toList()
        suspend fun applyLoaded(rawPages: List<String>, appendMode: Boolean) {
            val existing = if (appendMode) threads.orEmpty() else emptyList()
            val (combined, starts, pageCount) = withContext(Dispatchers.Default) {
                val rows = existing.toMutableList()
                val seen = rows.mapTo(hashSetOf()) { it.id }
                val pageStarts = mutableListOf<Int>()
                var totalPages = 1
                for (raw in rawPages) {
                    ensureActive()
                    val root = ApiPayloadReader.root(raw)
                    pageStarts += rows.size
                    rows += ApiPayloadReader.threads(root, includePins = listKind == ForumMode.FORUM).filter { seen.add(it.id) }
                    totalPages = ApiPayloadReader.lastPage(root)
                }
                Triple(rows, pageStarts, totalPages)
            }
            starts.forEachIndexed { index, start ->
                position.record(if (appendMode) extraPages else index, start)
            }
            if (starts.isNotEmpty()) newestPageStart = starts.last()
            threads = combined
            appended = extraPages
            lastPage = pageCount
        }
        try {
            val loaded = mutableListOf<String>()
            var staleFailure = false
            var appliedPayload: String? = null
            if (!append && indexes.size == 1) {
                val applyCached: suspend (String, Boolean) -> Unit = { raw, _ ->
                    applyLoaded(listOf(raw), false)
                    appliedPayload = raw
                    loading = false
                }
                val first = if (node == null) repository.cachedThreads(page, "post_date", force, onCached = applyCached)
                else repository.cachedNodeThreads(node, page, force, onCached = applyCached)
                if (first.error != null) staleFailure = true
                loaded += first.payload
            } else {
                for (index in indexes) {
                    val nextPage = page + index
                    val result = if (node == null) repository.cachedThreads(nextPage, "post_date", force)
                    else repository.cachedNodeThreads(node, nextPage, force)
                    if (result.error != null) staleFailure = true
                    loaded += result.payload
                }
            }
            if (loaded.singleOrNull() != appliedPayload || appliedPayload == null) applyLoaded(loaded, append)
            if (staleFailure || threads == null) {
                if (threads != null) {
                    staleNotice = "Không thể làm mới danh sách. Đang hiển thị nội dung đã lưu."
                    error = null
                }
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            pageMotion.cancel()
            if (threads != null) {
                staleNotice = "Không thể làm mới danh sách. Đang hiển thị nội dung đã lưu."
                error = null
            } else error = e.message ?: "Không tải được diễn đàn."
        }
        ensureActive()
        loadedType = node?.type
        initialLoadPending = false
        observedRefresh = requestRefresh
        loading = false
    }
    LaunchedEffect(selectedThreadId) { if (selectedThreadId != null) sheet = null }
    val appendPending = extraPages > appended
    val endPage = page + appended
    val hasMore = lastPage?.let { endPage < it } == true
    val ready = threads != null && compatibleSnapshot?.source === threads && visibility != null
    val pageBodyMotion = Modifier.pageChangeMotion(pageMotion, page, ready)
    val listBusy = loading || (error == null && !ready) || mode == null
    var stoppedAtEndPage by remember(repository, threadsState) { mutableStateOf(restoredSnapshot?.stoppedAtEndPage) }
    SideEffect {
        val key = snapshotKey
        val stable = compatibleSnapshot
        if (key != null && ready && !loading && stable != null && stable.source === threads &&
            snapshotEpoch[0] == app.forumSnapshots.epoch) {
            app.forumSnapshots.put(key, ForumListSnapshot(
                origin = repository.origin.namespace,
                threads = stable.source,
                prepared = stable.value,
                page = page,
                lastPage = lastPage,
                extraPages = extraPages,
                appended = appended,
                newestPageStart = newestPageStart,
                stoppedAtEndPage = stoppedAtEndPage,
                staleNotice = staleNotice,
                error = error,
                childCount = childForums.size,
                starts = position.boundaries()
            ))
        }
    }
    LaunchedEffect(ready, endPage, latestPageProgress) {
        if (ready && !latestPageProgress) stoppedAtEndPage = endPage
    }
    val canAppend = mode != null && mode != "off" && hasMore && ready && !loading && error == null && !appendPending
    fun appendNext() {
        if (canAppend && !loading && position.list === threadsState) {
            restoredFrame = false
            snapshotEpoch[0] = app.forumSnapshots.epoch
            loading = true
            extraPages++
        }
    }
    val autoAppend = !restoredFrame && canAppend && mode == "on" && latestPageProgress && stoppedAtEndPage != endPage
    LaunchedEffect(threadsState, endPage, autoAppend) {
        if (autoAppend) {
            snapshotFlow { threadsState.layoutInfo.visibleItemsInfo.any { it.key == "paging" } }.first { it }
            appendNext()
        }
    }
    LaunchedEffect(threadsState, restoredFrame) {
        if (restoredFrame) {
            snapshotFlow { threadsState.isScrollInProgress }.first { it }
            restoredFrame = false
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
      val expanded = AdaptiveLayoutPolicy.forumUsesTwoPane(maxWidth.value)
      val railChromeNow = railChrome ?: expanded
      val localHeader = rememberForumHeader(forumId, page, pinned = expanded || !backup.settings.autoHideTopBar)
      val header = rootHeader ?: localHeader
      val palette = LocalForumPalette.current
      val isHome = !latest && forumId == null
      val historyStore = LocalReadingHistory.current
      val history = if (isHome && homeEditable && historyStore != null) key(historyStore) {
          historyStore.state.collectAsState(initial = null).value?.takeIf { it.enabled }?.threads.orEmpty()
      } else emptyList()
      val split = expanded && (!isHome || pins.isNotEmpty() || history.isNotEmpty())
      val listWidth = if (split) maxWidth * .42f else maxWidth
      val gutter = if (listWidth >= 600.dp) 16.dp else 12.dp
      fun resumeThread(thread: ReadThread) {
          if (!entryActive || thread !in history) return
          sheet = null
          if (handoff != null) handoff(ReaderHistory(ReaderPoint(thread.id, thread.page, thread.post)))
          else onOpenThread(thread.id)
      }
       val finderOpen = sheet == ForumHomeSheet.TOPIC_FINDER
       val finderResults = if (finderOpen && prepared != null) remember(prepared, topicQuery) {
           filterLoadedTopics(displayedThreads, topicQuery, prepared.finderExcludedIds())
       } else emptyList()
      val headerVisible = forumId == null || header.visible
      fun retryList() {
          if (forumId != null && nodes.none { it.id == forumId }) retryDirectory() else reload()
      }
      LaunchedEffect(refresh, header) { if (refresh > 0 && !appendPending) header.expand() }
      LaunchedEffect(refreshRequest, header) { if (refreshRequest > 0 && listKind == ForumMode.LATEST) header.expand() }
      LaunchedEffect(ready, visibility?.renderableCount, header) {
          if (ready && visibility?.renderableCount == 0) header.expand()
      }
      LaunchedEffect(resetSignal) { if (appliedReset != resetSignal) header.expand() }
      fun jump(target: Int) {
          if (!loading && position.list === threadsState && target > 0 &&
              (target < page || lastPage?.let { target in (endPage + 1)..it } == true)) {
              header.expand()
              pageMotion.request(target)
              snapshotKey?.let(app.forumSnapshots::remove)
              restoredFrame = false
              position.jump(target)
          }
      }
      fun jumpToPage(target: Int) {
          val total = lastPage ?: return
          if (loading || position.list !== threadsState || target !in 1..total) return
          header.expand()
          topicQuery = ""
          sheet = null
          forumMenuOpen = false
          extraPages = 0
          appended = 0
          stoppedAtEndPage = null
          restoredFrame = false
          snapshotKey?.let(app.forumSnapshots::remove)
          pageMotion.request(target)
          if (page == target && extraPages == 0) refresh++
          else position.jump(target)
      }
      fun clearSelection() {
          selectedThreadId = null
          selectedInitialPage = 0
          readerRequestedPage = null
      }
      fun selectThread(id: Long, page: Int? = null) {
          val target = page?.takeIf { it > 0 }
          if (reader.thread == id) {
              if (target == null) return
              reader.cancel()
              requestedThread = id
              readerRequestedPage = target
              readerRequestId++
          } else {
              reader.cancel()
              readerRequestedPage = null
              selectedInitialPage = target ?: 0
              selectionRevision++
              selectedThreadId = id
          }
      }
      fun openLatest(id: Long, page: Int) {
          if (expanded) selectThread(id, page)
          else if (onOpenThreadPage != null) onOpenThreadPage(id, page)
          else onOpenThread(id)
      }
      SideEffect {
          if (!isHome) header.menuOpen = forumMenuOpen || pageJumpOpen || sheet != null
          if (forumId != null) onHeaderVisible(headerVisible)
          onSplitChanged(split)
      }
      var previewClosed by remember { mutableStateOf(false) }
      val detailPreview = rememberBackPreview(listOf(repository, accountKey, sectionKey, selectedThreadId, selectionRevision, paneResetGeneration, maxWidth),
          entryActive && LocalEntryIsCurrent.current && expanded && selectedThreadId != null) { previewed ->
          previewClosed = previewed
          clearSelection()
      }
      if (selectedThreadId != null && previewClosed) SideEffect { previewClosed = false }
      LaunchedEffect(expanded, paneResetGeneration, entryActive) {
          if (entryActive && !expanded && paneResetGeneration == appliedPaneGeneration) {
              if (selectedThreadId != null) {
                  clearSelection()
                  if (handoff != null) handoff(reader.history) else onOpenThread(reader.thread)
              }
          }
      }
      Column(Modifier.fillMaxSize().observeHeaderFocus(header)) {
      if (forumId != null) {
          val pinnedHere = homePreferences.isPinned(forumId)
          val pinLabel = if (pinnedHere) "Bỏ ghim ${forumNode?.title ?: "chuyên mục"}" else "Ghim ${forumNode?.title ?: "chuyên mục"}"
          CollapsibleForumHeader(header) { ForumTopBar(
              title = forumNode?.title ?: "Chuyên mục #$forumId",
              onUp = onUp,
              onSearch = if (railChromeNow) onOpenSearch else null,
              onAccount = if (railChromeNow) onOpenAccount else null,
              onSettings = if (railChromeNow) onOpenSettings else null,
              gutter = gutter,
              titleStyle = forumHeadingStyle()
          ) {
              if (forumNode?.type == "Forum" && forumNode.canCreate) {
                  ForumIconButton("Tạo chủ đề tại đây", Icons.Default.Edit) { onCompose(forumId) }
              }
              if (railChromeNow) {
                  ForumIconButton("Làm mới danh sách", Icons.Default.Refresh, enabled = !loading, onClick = ::retryList)
              }
              Box {
                  vn.tuivoz.app.ui.components.MoreAction(label = "Thêm") { forumMenuOpen = true }
                  DropdownMenu(forumMenuOpen, onDismissRequest = { forumMenuOpen = false }) {
                      if (homeEditable && forumNode != null) ActionMenuItem(
                          Icons.Default.PushPin,
                          pinLabel,
                          selected = pinnedHere,
                          enabled = !homeBusy
                      ) { forumMenuOpen = false; togglePin(forumId) }
                      ActionMenuItem(Icons.Default.Search, "Tìm chủ đề đã tải") {
                          forumMenuOpen = false; topicQuery = ""; sheet = ForumHomeSheet.TOPIC_FINDER
                      }
                  }
              }
          } }
      }
      if (forumId != null) {
          pinNotice?.let { Text(it, Modifier.fillMaxWidth().padding(horizontal = gutter, vertical = 4.dp),
              color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
          homeErrorMessage?.let { Text(it, Modifier.fillMaxWidth().padding(horizontal = gutter, vertical = 4.dp),
              color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
      }
      if (isHome) {
          val personal: @Composable () -> Unit = {
              ForumPersonalSections(pins, history, homeBusy, gutter, onForum,
                  onOpenEditor = { sheet = ForumHomeSheet.EDITOR },
                  onOpenHistory = { sheet = ForumHomeSheet.HISTORY }, onResume = ::resumeThread)
          }
          Row(Modifier.fillMaxSize()) {
              if (split) {
                  Column(Modifier.weight(0.42f).fillMaxHeight().verticalScroll(rememberScrollState())) {
                      personal()
                  }
                  VerticalDivider()
              }
              LazyColumn(Modifier.weight(.58f).fillMaxHeight().observeForumScroll(header, treeState), state = treeState) {
                  item("home-intro", contentType = "home-intro") {
                      Column {
                          if (!split && railChromeNow) personal()
                          ForumHomeIntro(gutter, onOpenLatest, onNewPost = onNewPost?.let { open ->
                              { if (entryActive) open() }
                          }, onEdit = if (homeEditable && pins.isEmpty() && !homeBusy) {
                              { sheet = ForumHomeSheet.EDITOR }
                          } else null)
                          if (!split && !railChromeNow) personal()
                          pinNotice?.let { Text(it, Modifier.padding(horizontal = gutter, vertical = 4.dp),
                              color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                          homeErrorMessage?.let { Text(it, Modifier.padding(horizontal = gutter, vertical = 4.dp),
                              color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                          if (directoryError != null) ReadError(directoryError, gutter = gutter) { retryDirectory() }
                      }
                  }
                  if (directoryLoading && nodes.isEmpty() && directoryError == null) item("loading", contentType = "loading") {
                      Box(Modifier.fillMaxWidth().height(320.dp)) {
                          LoadingSkeleton(SkeletonKind.Tree, Modifier.fillMaxSize(), gutter)
                      }
                  } else {
                      if (!directoryLoading && nodes.isEmpty() && directoryError == null) item("empty", contentType = "empty") {
                          Text("Chưa có chuyên mục.", Modifier.padding(horizontal = gutter, vertical = 12.dp))
                      }
                      forumDirectoryEntries(nodes, gutter, onForum, pins)
                  }
              }
          }
      } else Row(Modifier.fillMaxSize()) {
        Column((if (expanded) Modifier.weight(0.42f) else Modifier.fillMaxWidth()).fillMaxHeight()) {
                    val pager = remember(header, threadsState) { ForumPagerState(header, threadsState) }
                    if (error != null && !appendPending && threads == null) ReadError(error.orEmpty(), gutter = gutter, retry = ::retryList)
                    staleNotice?.let { notice ->
                        Surface(color = palette.quote, contentColor = palette.text) {
                            Row(Modifier.fillMaxWidth().padding(start = gutter, end = 4.dp, top = 2.dp, bottom = 2.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text(notice, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                                    color = palette.secondaryText)
                                TextButton(onClick = ::retryList, enabled = !loading,
                                    modifier = Modifier.heightIn(min = 48.dp)) { Text("Thử lại") }
                            }
                        }
                    }
                   androidx.compose.material3.pulltorefresh.PullToRefreshBox(
                        isRefreshing = loading && visibility != null && !appendPending,
                        onRefresh = ::retryList,
                      modifier = Modifier.weight(1f)
                  ) {
                        if (visibility == null && error == null) LoadingSkeleton(SkeletonKind.Threads, Modifier.fillMaxSize().padding(horizontal = gutter))
                        else if (visibility != null) LazyColumn(
                            (if (expanded) Modifier.fillMaxSize() else Modifier.fillMaxSize().observeForumScroll(header, threadsState, pager))
                                .then(pageBodyMotion), state = threadsState,
                            contentPadding = pager.listPadding()
                        ) {
                            itemsIndexed(childForums, key = { _, child -> "child:${child.id}" }, contentType = { _, _ -> "child-forum" }) { index, child ->
                                val last = index == childForums.lastIndex
                                HomeForumRow(child, first = index == 0, last = last, divider = index > 0,
                                    nested = false, onOpen = onForum,
                                    modifier = Modifier.padding(start = gutter, end = gutter,
                                        top = if (index == 0) 8.dp else 0.dp, bottom = if (last) 8.dp else 0.dp))
                            }
                            if (visibility.renderableCount == 0 && (error == null || appendPending)) item("empty") {
                                FeedEmptyMessage("Chưa có chủ đề.", gutter, page, visibility.allDeleted, range = appended > 0)
                            }
                            if (visibility.renderableCount > 0) items(displayedThreads, key = { "thread:${it.id}" }, contentType = { "thread" }) { row ->
                                val rule = prepared?.rule(row)
                               var reveal by rememberSaveable(row.id, row.title, rule?.id) { mutableStateOf(false) }
                              if (rule?.action != "delete") {
                                   if (rule?.action == "hide" && !reveal) TextButton(
                                       onClick = { reveal = true }, Modifier.padding(horizontal = gutter).heightIn(min = 48.dp)
                                   ) { Text("Chủ đề đã ẩn · Hiện") }
                                  else ForumThreadRow(
                                      row,
                                      backup.settings.fullNumbers,
                                       highlighted = rule?.action == "highlight",
                                       selected = expanded && row.id == reader.thread,
                                      authorStyle = MaterialTheme.typography.bodySmall.copy(
                                          textDecoration = if (bannedAuthor(repository, backup.settings.bannedUsers, row.filterFields))
                                              androidx.compose.ui.text.style.TextDecoration.LineThrough else null
                                        ), gutter = gutter, startGutter = maxOf(0.dp, gutter - 4.dp),
                                      presentation = presentation,
                                      onOpen = { if (expanded) selectThread(row.id) else onOpenThread(row.id) },
                                      onOpenLatestPage = { target -> openLatest(row.id, target) }
                                  )
                              }
                          }
                            if (mode != null && mode != "off" && (appendPending || hasMore)) item("paging", contentType = "paging") {
                                when {
                                    appendPending && loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                                    appendPending && error != null -> ReadError(error.orEmpty(), gutter = gutter, retry = ::reload)
                                    canAppend && !autoAppend -> TextButton(onClick = ::appendNext,
                                        modifier = Modifier.padding(horizontal = gutter).heightIn(min = 48.dp)) { Text("Tải thêm") }
                                }
                          }
                      }
                  }
                    ForumBarSlot(header, bottom = true, pager = pager) {
                        FeedPageBar(page, endPage, lastPage, listBusy, gutter,
                            onPrevious = { jump(page - 1) },
                            onNext = lastPage?.let { total -> ({ if (endPage < total) jumpToPage(endPage + 1) }) },
                            onPagePicker = { pageJumpOpen = true },
                            actionsBusy = listBusy)
                    }
        }
        if (expanded) {
            VerticalDivider()
             BackLayers(detailPreview, selectedThreadId, null, Modifier.weight(0.58f).fillMaxHeight()
                 .detailChangeMotion(selectedThreadId, direction = if (selectedThreadId != null) 1 else if (previewClosed) 0 else -1)) { threadId, _ ->
                if (threadId == null) EmptyDetailPrompt("Chọn một chủ đề để đọc.", Modifier.align(androidx.compose.ui.Alignment.Center), showReaderGlyph = true)
                  else key(threadId, selectionRevision) { CompositionLocalProvider(LocalReaderNavigation provides reader) {
                      ThreadDetailScreen(repository, threadId, initialPage = selectedInitialPage, onReply = onReply,
                      replyResult = replyResult?.takeIf { it.thread == reader.thread }, consumeReply = consumeReply,
                      onThreadDeleted = ::clearSelection, onUp = ::clearSelection, pageRequestId = readerRequestId,
                      requestedPage = readerRequestedPage.takeIf { requestedThread == reader.thread },
                      onPageRequestApplied = { if (it == readerRequestId && requestedThread == reader.thread) readerRequestedPage = null }) } }
            }
        }
       }
      }
      ForumSheetHost(
          wide = railChromeNow || expanded,
          sheet = sheet,
          onDismiss = { sheet = sheet?.parent }
      ) {
          when (val currentSheet = sheet) {
              ForumHomeSheet.HISTORY -> ReadingHistorySheet(history, ::resumeThread)
              ForumHomeSheet.EDITOR -> ForumHomeEditorContent(
                  preferences = homePreferences, slots = slots, nodes = nodes,
                  loading = directoryLoading, busy = homeBusy, errorMessage = homeErrorMessage,
                  corrupt = forumHomeState.corrupt,
                  onPickSlot = { position ->
                      sheet = if (position == 0) ForumHomeSheet.PICKER_SLOT_FIRST else ForumHomeSheet.PICKER_SLOT_SECOND
                  },
                  onSwapSlots = { applyHomeUpdate({ it.swapResolvedSlots(slots) }) },
                  onResetSlots = { applyHomeUpdate({ it.resetSlots() }) },
                  onAddPin = { sheet = ForumHomeSheet.PICKER_PIN },
                  onTogglePin = { id -> applyHomeUpdate({ it.unpin(id) }) },
                  onMovePin = { id, up -> applyHomeUpdate({ it.movePin(id, up) }) },
                  onResetCorrupt = onResetForumHomeCorrupt
              )
              ForumHomeSheet.PICKER_SLOT_FIRST, ForumHomeSheet.PICKER_SLOT_SECOND, ForumHomeSheet.PICKER_PIN -> ForumPickerContent(
                  picker = currentSheet, nodes = nodes, loading = directoryLoading,
                  preferences = homePreferences, slots = slots, busy = homeBusy,
                  errorMessage = homeErrorMessage ?: directoryError,
                  onPick = { id ->
                      val position = when (currentSheet) {
                          ForumHomeSheet.PICKER_SLOT_FIRST -> 0
                          ForumHomeSheet.PICKER_SLOT_SECOND -> 1
                          else -> null
                      }
                      if (position != null) {
                          applyHomeUpdate({ it.assignSlot(position, id) }) { sheet = ForumHomeSheet.EDITOR }
                      } else {
                          applyHomeUpdate({ it.pin(id) }) { sheet = ForumHomeSheet.EDITOR }
                      }
                  },
                  onRetryDirectory = if (directoryError != null) retryDirectory else null
              )
              ForumHomeSheet.TOPIC_FINDER -> ForumTopicFinderContent(
                  query = topicQuery,
                  onQueryChange = { topicQuery = it },
                  results = finderResults,
                  onSelect = { id ->
                      sheet = null
                      if (expanded) selectThread(id) else onOpenThread(id)
                  }
              )
              null -> Unit
          }
      }
      if (pageJumpOpen) {
          PageJumpSheet(
              page = page,
              lastPage = lastPage ?: page,
              loading = listBusy,
              wide = expanded || railChromeNow,
              onDismiss = { pageJumpOpen = false },
              onPage = { target -> pageJumpOpen = false; jumpToPage(target) }
          )
      }
    }
 }

private fun LazyListScope.forumDirectoryEntries(
    nodes: List<ForumEntry>,
    gutter: androidx.compose.ui.unit.Dp,
    onOpen: (Long) -> Unit,
    pins: List<ForumEntry>
) {
    var categoryDepth: Int? = null
    var startsGroup = true
    nodes.forEachIndexed { index, node ->
        val category = node.type == "Category"
        val first = startsGroup
        if (first) categoryDepth = if (category) node.depth else null
        val next = nodes.getOrNull(index + 1)
        val last = next == null || next.type == "Category" || categoryDepth?.let { next.depth <= it } == true
        val divider = !first && nodes[index - 1].type != "Category"
        val pinned = pins.any { it.id == node.id }
        item("node:${node.id}", contentType = if (category) "category" else "node") {
            HomeForumRow(node, first, last, divider, pinned = pinned, onOpen = onOpen,
                modifier = Modifier.padding(start = gutter, end = gutter,
                    top = if (first && index > 0) 12.dp else 0.dp))
        }
        startsGroup = last
    }
}
