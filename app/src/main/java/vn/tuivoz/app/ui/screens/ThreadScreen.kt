/** Thread detail surface with post content and reply affordance. */
package vn.tuivoz.app.ui.screens

import android.content.Intent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import vn.tuivoz.app.LocalEndpointServices
import vn.tuivoz.app.TuiVozApplication
import vn.tuivoz.app.data.api.ApiError
import vn.tuivoz.app.data.api.ApiPayloadReader
import vn.tuivoz.app.data.api.PostActionFields
import vn.tuivoz.app.data.api.PostEntry
import vn.tuivoz.app.data.api.ReactionEntry
import vn.tuivoz.app.data.api.TuiVozRepository
import vn.tuivoz.app.data.api.effectiveDataSaving
import vn.tuivoz.app.data.api.firstUnread
import vn.tuivoz.app.data.api.mayWatch
import vn.tuivoz.app.data.preferences.AnonymousIdentity
import vn.tuivoz.app.data.preferences.PrivateBackup
import vn.tuivoz.app.data.preferences.ReadThread
import vn.tuivoz.app.data.preferences.ReadingHistory
import vn.tuivoz.app.endpointSessions
import vn.tuivoz.app.ui.LocalEntryActive
import vn.tuivoz.app.ui.LocalEntryIsCurrent
import vn.tuivoz.app.ui.LocalReadingHistory
import vn.tuivoz.app.ui.components.ActionDivider
import vn.tuivoz.app.ui.components.ActionGroupHeading
import vn.tuivoz.app.ui.components.ActionMenuItem
import vn.tuivoz.app.ui.components.CollapsibleForumHeader
import vn.tuivoz.app.ui.components.FeedEmptyMessage
import vn.tuivoz.app.ui.components.ForumBarSlot
import vn.tuivoz.app.ui.components.LoadingSkeleton
import vn.tuivoz.app.ui.components.RetainedProgress
import vn.tuivoz.app.ui.components.LocalOpenPost
import vn.tuivoz.app.ui.components.LocalQuoteRow
import vn.tuivoz.app.ui.components.LocalReactionState
import vn.tuivoz.app.ui.components.LocalReadOnlyFocus
import vn.tuivoz.app.ui.components.LocalThreadLinkPreviews
import vn.tuivoz.app.ui.components.MoreAction
import vn.tuivoz.app.ui.components.ReadError
import vn.tuivoz.app.ui.components.ReadOnlyFocus
import vn.tuivoz.app.ui.components.SkeletonKind
import vn.tuivoz.app.ui.components.SkipVisibility
import vn.tuivoz.app.ui.components.ThreadFloatingSkip
import vn.tuivoz.app.ui.components.ThreadTitleHeader
import vn.tuivoz.app.ui.components.avoidForumCutout
import vn.tuivoz.app.ui.components.dismissReadOnlySelection
import vn.tuivoz.app.ui.components.observeForumScroll
import vn.tuivoz.app.ui.components.observeHeaderFocus
import vn.tuivoz.app.ui.components.rememberForumHeader
import vn.tuivoz.app.ui.components.rememberSkipPosition
import vn.tuivoz.app.ui.components.threadPrefix
import vn.tuivoz.app.ui.navigation.inactiveLayer
import vn.tuivoz.app.ui.theme.LocalForumMotion
import vn.tuivoz.app.ui.theme.LocalForumPalette
import vn.tuivoz.app.ui.theme.PageMotionState
import vn.tuivoz.app.ui.theme.pageChangeMotion

@Composable internal fun ThreadPostList(
    state: LazyListState, posts: List<PostEntry>?,
    modifier: Modifier = Modifier,
    horizontalGutter: androidx.compose.ui.unit.Dp = 16.dp,
    header: (@Composable () -> Unit)? = null,
    bottomPadding: androidx.compose.ui.unit.Dp = 0.dp,
    item: @Composable (PostEntry) -> Unit
) {
    if (posts.isNullOrEmpty()) return
    LazyColumn(modifier.fillMaxSize(), state = state,
        contentPadding = PaddingValues(start = horizontalGutter, end = horizontalGutter, bottom = bottomPadding)) {
        if (header != null) item(key = "thread-title", contentType = "title") {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                Box(Modifier.widthIn(max = 840.dp).fillMaxWidth()) { header() }
            }
        }
        items(posts.size, key = { posts[it].id }, contentType = { "post" }) { index ->
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 840.dp).fillMaxWidth()) { item(posts[index]) }
            }
        }
    }
}

@Composable fun ThreadDetailScreen(repository: TuiVozRepository, threadId: Long, initialPage: Int = 0, onReply: (Long, ThreadReplyContext) -> Unit, onThreadDeleted: () -> Unit = {}, selectedPost: Long = 0L, onUp: () -> Unit = {}, onHeaderVisible: (Boolean) -> Unit = {}, pageRequestId: Long = 0, requestedPage: Int? = null, onPageRequestApplied: (Long) -> Unit = {}, phoneChrome: Boolean = false,
    replyResult: ThreadReplyResult? = null, consumeReply: () -> Unit = {}) {
    val nav = LocalReaderNavigation.current ?: rememberReaderNavigation(if (selectedPost > 0) 0 else threadId, initialPage)
    val active = LocalEntryActive.current
    val current = LocalEntryIsCurrent.current
    val viewerScope = repository.viewerCacheScope()
    var seed by remember(repository, viewerScope, nav) { mutableStateOf<LocatedPage?>(null) }
    var revision by remember(nav) { mutableIntStateOf(0) }
    var attempt by remember(nav) { mutableIntStateOf(0) }
    var failed by remember(nav, attempt) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val activeNow by rememberUpdatedState(active)
    val app = LocalContext.current.applicationContext as TuiVozApplication
    val previews = LocalThreadLinkPreviews.current
    suspend fun checkedDestination(id: Long, expected: Long, hint: Int, size: Int?): LocatedPage {
        val loaded = locateThreadPost(repository, id, expected, hint, size, preview = previews?.postHint(id, expected))
        val rules = app.preferences.backup.first().filters
        val rows = prepareReadingPage(loaded.snapshot.posts, rules, "/t/${loaded.point.thread}")
        val index = rows.indexOfFirst { it.post.id == id }
        check(index >= 0)
        val target = resolvePostAnchor(rows, index)
            ?: return loaded.copy(point = ReaderPoint(loaded.point.thread, loaded.point.page))
        return loaded.copy(point = loaded.point.copy(key = target, highlight = if (target == id) id else 0))
    }
    fun valid() = activeNow && !repository.api.retired && repository.viewerCacheScope() == viewerScope
    DisposableEffect(nav, repository, viewerScope, active) { onDispose { nav.cancel() } }
    if (nav.thread == 0L) {
        LaunchedEffect(nav, active, viewerScope, attempt) {
            if (!active || failed) return@LaunchedEffect
            try {
                val result = checkedDestination(selectedPost, threadId, initialPage, null)
                currentCoroutineContext().ensureActive()
                if (valid()) { seed = result; nav.history = ReaderHistory(result.point) }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                failed = true
            }
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val gutter = if (maxWidth >= 600.dp) 16.dp else 12.dp
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                ReaderHeader("Chủ đề", onUp)
                Box(Modifier.avoidForumCutout().widthIn(max = 840.dp).fillMaxWidth()) {
                    if (failed) ReadError("Không mở được bài viết.", gutter = gutter) { attempt++ }
                    else LoadingSkeleton(SkeletonKind.Reader, gutter = gutter)
                }
            }
        }
        return
    }
    fun remote(source: ReaderPoint, id: Long, expected: Long, hint: Int, size: Int?, returning: ReaderPoint?) {
        nav.start(scope, if (returning == null) id else -1) {
            try {
                val loaded = if (returning != null) locateThreadPost(repository, 0, returning.thread, returning.page, null, returning)
                    else checkedDestination(id, expected, hint, size)
                currentCoroutineContext().ensureActive()
                if (valid()) {
                    revision++
                    seed = loaded
                    nav.history = if (returning == null) ReaderHistory(loaded.point, source) else ReaderHistory(loaded.point)
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (returning != null) nav.history = ReaderHistory(nav.history.current)
                nav.retry = { remote(source, id, expected, hint, size, returning) }
            }
        }
    }
    val up: () -> Unit = {
        val previous = nav.history.previous
        when {
            nav.pending != 0L -> nav.cancel()
            previous == null -> onUp()
            previous.thread == nav.thread && previous.page == nav.history.current.page -> {
                nav.cancel(); nav.restoreLocal?.invoke(previous); nav.history = ReaderHistory(previous)
            }
            else -> remote(nav.history.current, 0, previous.thread, previous.page, null, previous)
        }
    }
    androidx.activity.compose.BackHandler(current && (nav.pending != 0L || nav.history.previous != null)) { up() }
    key(repository.origin.namespace, viewerScope?.accountScope, nav.thread, revision) {
        ReaderBody(repository, nav.thread, nav.history.current.page, onReply, onThreadDeleted, { up() }, onHeaderVisible,
            pageRequestId, requestedPage, onPageRequestApplied, phoneChrome, replyResult, consumeReply, nav, seed,
            { source, id, expected, hint, size -> remote(source, id, expected, hint, size, null) })
    }
}

@Composable private fun ReaderBody(repository: TuiVozRepository, threadId: Long, initialPage: Int,
    onReply: (Long, ThreadReplyContext) -> Unit, onThreadDeleted: () -> Unit, onUp: () -> Unit,
    onHeaderVisible: (Boolean) -> Unit, pageRequestId: Long, requestedPage: Int?, onPageRequestApplied: (Long) -> Unit,
    phoneChrome: Boolean, replyResult: ThreadReplyResult?, consumeReply: () -> Unit, nav: ReaderNavigation,
    seed: LocatedPage?, remote: (ReaderPoint, Long, Long, Int, Int?) -> Unit) {
    val selectedPost = nav.history.current.highlight
    val entryActive = LocalEntryActive.current
    val cacheScope = repository.viewerCacheScope()
    val pageMotion = remember(repository, cacheScope, threadId) { PageMotionState() }
    var page by rememberSaveable(threadId) { mutableIntStateOf(initialPage.coerceAtLeast(1)) }
    var resume by rememberSaveable(threadId) { mutableStateOf(initialPage == 0 && selectedPost == 0L) }
    var appliedPageRequest by rememberSaveable(threadId) { mutableLongStateOf(0) }
    var pendingTopPage by rememberSaveable(threadId) { mutableIntStateOf(0) }
    var lastPage by remember(threadId) { mutableIntStateOf(1) }
    var refresh by remember { mutableIntStateOf(0) }
    val listState = key(repository.origin.namespace, cacheScope?.accountScope, threadId, page) { rememberLazyListState() }
    val skipPosition = rememberSkipPosition()
    var candidate by remember(repository, cacheScope, threadId, page) { mutableStateOf<ParsedThreadPage?>(null) }
    var resolvedPage by remember(repository, cacheScope, threadId, page) { mutableStateOf<ParsedThreadPage?>(null) }
    var loading by remember(threadId, page, refresh) { mutableStateOf(true) }
    var error by remember(threadId, page, refresh) { mutableStateOf<String?>(null) }
    var staleNotice by remember(threadId, page) { mutableStateOf<String?>(null) }
    var observedRefresh by remember(threadId, page) { mutableIntStateOf(refresh) }
    val context = LocalContext.current
    val app = context.applicationContext as TuiVozApplication
    val sessions = endpointSessions(repository)
    val observedBackup by app.preferences.backup.collectAsState(initial = null)
    val backup = observedBackup ?: PrivateBackup()
    val lifecycleOwner = LocalLifecycleOwner.current
    val prepared = key(repository, cacheScope, threadId, page) {
        rememberPreparedSnapshot(candidate, observedBackup?.filters) { snapshot, rules ->
            prepareReadingPage(snapshot.posts, rules, "/t/$threadId")
        }
    }
    var retained by remember(repository, cacheScope, threadId, page, observedBackup?.filters) {
        mutableStateOf<PreparedSnapshot<ParsedThreadPage, List<PreparedPost>>?>(null)
    }
    val displayed = prepared?.takeIf { it.source == resolvedPage } ?: retained
    SideEffect { if (displayed != null) retained = displayed }
    val preparedPosts = displayed?.value
    val posts = displayed?.source?.posts
    val thread = displayed?.source?.metadata
    val title = thread?.let { ApiPayloadReader.text(it, "title") }.orEmpty().ifBlank { "Chủ đề #$threadId" }
    val forumName = remember(thread) {
        ApiPayloadReader.forumTitle(thread)?.takeIf { it.isNotBlank() } ?: "Chủ đề"
    }
    var watching by rememberSaveable(threadId) { mutableStateOf<Boolean?>(null) }
    var canWatch by rememberSaveable(threadId) { mutableStateOf(false) }
    var viewer by remember(repository, cacheScope, threadId) { mutableStateOf<vn.tuivoz.app.data.api.Account?>(null) }
    val history = LocalReadingHistory.current
    var sessionReady by remember(repository, cacheScope, threadId) { mutableStateOf(false) }
    val services = LocalEndpointServices.current
    var permissionPage by remember(repository, cacheScope, threadId, page, refresh) { mutableStateOf<ParsedThreadPage?>(null) }
    val permissionReady = permissionPage != null && permissionPage == displayed?.source
    var watchBusy by remember(threadId) { mutableStateOf(false) }
    var pageDate by remember(threadId, page) { mutableLongStateOf(0) }
    var watchError by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    var pendingPost by rememberSaveable(threadId) { mutableLongStateOf(0) }
    var automaticAnchor by rememberSaveable(threadId) { mutableLongStateOf(0) }
    var firstLoad by remember { mutableStateOf(true) }
    val restore = remember(page) { nav.history.current.takeIf { it.page == page && (it.key != 0L || it.offset > 0) } }
    var restored by remember(page) { mutableStateOf(restore == null) }
    var presented by remember(listState) { mutableStateOf(false) }
    var placedAnchor by remember(listState) { mutableLongStateOf(0) }
    var published by remember(threadId) { mutableStateOf<ThreadReplyResult?>(null) }
    var redirected by remember(threadId) { mutableStateOf(false) }
    var sentNotice by remember(threadId) { mutableStateOf(false) }
    var freshPage by remember(threadId, page, refresh) { mutableStateOf(false) }
    val signals = repository.readingSignals
    val pagesViewed = remember(threadId) { mutableSetOf<Int>() }
    val loadedPostIds = remember(threadId) { mutableSetOf<Long>() }
    val readStartedAt = remember(threadId) { longArrayOf(android.os.SystemClock.elapsedRealtime()) }
    var openRecorded by remember(threadId) { mutableStateOf(false) }
    var signalDepth by remember(threadId) { mutableIntStateOf(0) }
    var wasActive by remember(repository, cacheScope, threadId) { mutableStateOf(false) }
    SideEffect { if (entryActive) wasActive = true }
    val signalAllowed = backup.settings.readingSignals && viewer != null && sessionReady &&
        !effectiveDataSaving(context, backup.settings.dataSaving) && !repository.api.retired
    fun signalRead() {
        if (!wasActive) return
        if (!signalAllowed) { signals.clear(); return }
        val elapsed = ((android.os.SystemClock.elapsedRealtime() - readStartedAt[0]) / 1000L)
        readStartedAt[0] = android.os.SystemClock.elapsedRealtime()
        if (loadedPostIds.isEmpty()) return
        signals.enqueueRead(threadId, elapsed, loadedPostIds.size, signalDepth, pagesViewed.size, allowed = true)
        signals.flushAsync()
    }
    val currentSignalRead by rememberUpdatedState(::signalRead)
    DisposableEffect(threadId, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) currentSignalRead()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            currentSignalRead()
        }
    }
    LaunchedEffect(entryActive, threadId, viewer?.userId, backup.settings.readingSignals, repository.api.retired) {
        if (entryActive && (!backup.settings.readingSignals || repository.api.retired || viewer == null)) signals.clear()
    }
    LaunchedEffect(viewer?.userId, entryActive) { if (entryActive && !openRecorded) signals.clear() }
    LaunchedEffect(entryActive, threadId, posts, thread, sessionReady, viewer?.userId, backup.settings.readingSignals,
        observedBackup?.settings?.dataSaving, signalAllowed) {
        if (entryActive && signalAllowed && !openRecorded && posts != null && thread != null) {
            if (signals.enqueueOpen(threadId, "thread", page, allowed = true)) openRecorded = true
        }
    }
    LaunchedEffect(repository, cacheScope, threadId, page, refresh) {
        val publication = published
        val force = publication != null || refresh != observedRefresh
        observedRefresh = refresh
        staleNotice = null; error = null
        try {
            val cacheViewer = repository.verifiedViewerId
            var cachedPayload: String? = null
            var cachedPage: ParsedThreadPage? = null
            val initial = seed?.takeIf { firstLoad && it.point.page == page && !force }
            firstLoad = false
            val result = initial?.result ?: repository.cachedThread(threadId, page, force, onCached = { raw, _ ->
                if (publication != null) return@cachedThread
                val snapshot = parseThreadPage(raw, threadId)
                cachedPayload = raw
                cachedPage = snapshot
                candidate = snapshot
                if (!resume && (pendingPost == 0L || snapshot.posts.any { it.id == pendingPost })) {
                    lastPage = snapshot.lastPage
                    resolvedPage = snapshot
                }
            })
            val raw = result.payload
            val rawError = result.error
            if (publication != null && rawError != null) throw rawError
            val snapshot = initial?.snapshot ?: cachedPage?.takeIf { raw == cachedPayload } ?: parseThreadPage(raw, threadId)
            val (root, loadedThread, rows, pages) = snapshot
            candidate = snapshot
            if (!resume && publication == null &&
                (pendingPost == 0L || rows.any { it.id == pendingPost })) {
                lastPage = pages
                resolvedPage = snapshot
            }
            if (!sessionReady || force) {
                sessionReady = false
                try {
                    val session = withContext(Dispatchers.IO) { sessions.current() }
                    viewer = session.me?.takeIf { session.verified && session.loggedIn && it.userId > 0 }
                    sessionReady = session.verified
                } catch (e: Exception) { if (e is CancellationException) throw e }
            }
            if (publication != null && (!sessionReady || viewer?.userId != publication.viewer)) {
                published = null
                pendingPost = 0
                automaticAnchor = 0
            } else if (publication != null && !redirected && publication.location.page == null &&
                publication.location.post == null && pages != page) {
                redirected = true
                page = pages
                return@LaunchedEffect
            } else if (resume && replyResult == null) {
                val readDate = ApiPayloadReader.id(loadedThread, "visitor_read_date")
                val saved = if (sessionReady) {
                    ReadingHistory(app, repository.origin.namespace, viewer?.userId ?: 0L).position(threadId)
                } else null
                val unread = if (viewer != null && readDate != null && flag(loadedThread, "is_unread")) {
                    try {
                        val dated = withContext(Dispatchers.Default) { ApiPayloadReader.rows(root, "posts") }
                        withContext(Dispatchers.IO) {
                            firstUnread(pages, readDate) { number ->
                                if (number == page) dated else ApiPayloadReader.rows(repository.threadPosts(threadId, number), "posts")
                            }
                        }
                    } catch (e: Exception) { if (e is CancellationException) throw e; null }
                } else null
                if (resume) {
                    val target = unread?.page ?: saved?.first?.coerceIn(1, pages) ?: 1
                    pendingPost = unread?.postId ?: saved?.second ?: 0
                    automaticAnchor = pendingPost
                    resume = false
                    if (target != page) { pageMotion.cancel(); page = target; return@LaunchedEffect }
                }
            }
            val perPage = ApiPayloadReader.pagination(root)?.let { ApiPayloadReader.id(it, "per_page") } ?: 20L
            if (pendingPost > 0 && rows.none { it.id == pendingPost } &&
                (publication == null || !redirected && publication.location.page == null)) {
                val anchor = pendingPost
                val target = try {
                    val postRaw = withContext(Dispatchers.IO) { repository.post(anchor) }
                    withContext(Dispatchers.Default) { ApiPayloadReader.detail(ApiPayloadReader.root(postRaw), "post") }
                } catch (e: Exception) {
                    if (e is CancellationException || selectedPost > 0 && publication == null) throw e
                    null // A deleted reading anchor must not block opening the thread.
                }
                if (pendingPost == anchor && target != null && ApiPayloadReader.id(target, "thread_id") == threadId) {
                    val position = ApiPayloadReader.text(target, "position").toIntOrNull()
                    if (position != null && position >= 0) {
                        val resolved = (position / perPage + 1).toInt()
                        if (resolved != page) { redirected = true; pageMotion.cancel(); page = resolved; return@LaunchedEffect }
                    }
                }
                if (publication == null) { pendingPost = 0; automaticAnchor = 0 }
            }
            if (publication != null && publication.location.post == null) {
                published = null
                sentNotice = true
            } else freshPage = publication != null
            resolvedPage = snapshot
            lastPage = pages
            permissionPage = snapshot.takeIf {
                rawError == null && (!result.fromCache ||
                    cacheViewer != null && cacheViewer == viewer?.userId && cacheViewer == repository.verifiedViewerId)
            }
            pageDate = rows.maxOfOrNull { it.date ?: 0 } ?: 0
            watching = flag(loadedThread, "is_watching")
            canWatch = mayWatch(loadedThread)
            staleNotice = if (rawError != null) "Không thể làm mới chủ đề. Đang hiển thị nội dung đã lưu." else null
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            pageMotion.cancel()
            if (publication != null) {
                published = null
                pendingPost = 0
                automaticAnchor = 0
                sentNotice = true
            }
            if (resolvedPage != null) {
                staleNotice = "Không thể làm mới chủ đề. Đang hiển thị nội dung đã lưu."
                error = null
            } else error = e.message ?: "Lỗi kết nối"
        } finally { loading = false }
    }
    LaunchedEffect(entryActive, threadId, page, posts) {
        if (!entryActive || posts == null) return@LaunchedEffect
        pagesViewed.add(page)
        loadedPostIds.addAll(posts.map { it.id })
        signalDepth = maxOf(signalDepth, posts.maxOfOrNull { it.position ?: 0 } ?: posts.size, loadedPostIds.size)
    }
    val readAttempts = remember(repository, cacheScope, threadId) { mutableSetOf<Long>() }
    LaunchedEffect(entryActive, threadId, pageDate, viewer, thread) {
        if (!entryActive) return@LaunchedEffect
        val metadata = thread ?: return@LaunchedEffect
        val date = pageDate
        if (viewer != null && flag(metadata, "is_unread") &&
            date > (ApiPayloadReader.id(metadata, "visitor_read_date") ?: 0) && readAttempts.add(date)) {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        repository.markThreadRead(threadId, date)
                        repository.invalidateThreadCache(threadId)
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    watchError = "Không lưu được vị trí đã đọc."
                }
            }
        }
    }
    var menuOpen by remember(threadId) { mutableStateOf(false) }
    val find = remember(repository, threadId) { ThreadFindState() }
    val header = rememberForumHeader(threadId, page,
        pinned = observedBackup?.settings?.autoHideTopBar == false || find.open)
    fun selectPage(target: Int) {
        if (!entryActive || repository.api.retired || target <= 0) return
        nav.cancel(clear = true)
        nav.history = ReaderHistory(ReaderPoint(threadId, target))
        resume = false
        pendingPost = 0
        automaticAnchor = 0
        placedAnchor = 0
        find.invalidate()
        header.expand()
        restored = true
        if (page == target) {
            pendingTopPage = 0
            listState.requestScrollToItem(0, 0)
        } else {
            pendingTopPage = target
            pageMotion.request(target)
            page = target
        }
    }
    LaunchedEffect(pageRequestId, requestedPage, threadId, entryActive) {
        if (!entryActive || repository.api.retired) return@LaunchedEffect
        val requestId = pageRequestId
        val target = requestedPage
        if (requestId > appliedPageRequest && target != null && target > 0) {
            appliedPageRequest = requestId
            selectPage(target)
            onPageRequestApplied(requestId)
        }
    }
    val rendered = remember(preparedPosts) { preparedPosts?.filter { it.rule?.action != "delete" } }
    val readyPosts = remember(rendered) { rendered?.map(PreparedPost::post) }
    val ids = remember(readyPosts) { readyPosts.orEmpty().map { it.id } }
    // The outgoing collector can run before composition disposes its list.
    val listPage = page
    val currentList by rememberUpdatedState(listState)
    fun matchingLayout(): Boolean {
        if (page != listPage || currentList !== listState || pendingTopPage != 0 || !restored ||
            nav.thread != threadId || nav.pending != 0L || pendingPost != 0L || resume || repository.api.retired) return false
        val layout = listState.layoutInfo
        val index = listState.firstVisibleItemIndex
        val first = layout.visibleItemsInfo.firstOrNull { it.index == index } ?: return false
        return layout.totalItemsCount == ids.size + 1 &&
            (if (index == 0) first.key == "thread-title" else first.key == ids.getOrNull(index - 1))
    }
    fun position(): ReaderPoint {
        val index = listState.firstVisibleItemIndex
        val key = ids.getOrNull(index - 1) ?: 0L
        return ReaderPoint(threadId, listPage, key, index, listState.firstVisibleItemScrollOffset,
            nav.history.current.highlight, nav.expanded[key].orEmpty())
    }
    fun place(point: ReaderPoint) {
        listState.requestScrollToItem(point.restoredIndex(ids), point.offset)
    }
    DisposableEffect(nav, listState, ids) {
        nav.restoreLocal = ::place
        onDispose { nav.restoreLocal = null }
    }
    LaunchedEffect(readyPosts, entryActive, listState, pendingPost, nav.pending, pendingTopPage) {
        if (!entryActive || readyPosts == null || pendingPost != 0L || nav.pending != 0L || listPage != page) return@LaunchedEffect
        if (pendingTopPage == listPage) {
            if (readyPosts.isNotEmpty()) listState.requestScrollToItem(0, 0)
            restored = true
            pendingTopPage = 0
        } else if (!restored && restore != null) {
            place(restore)
            restored = true
        }
        snapshotFlow { if (matchingLayout()) position() else null }.collect { point ->
            if (point != null && matchingLayout()) nav.record(point)
        }
    }
    val animate = LocalForumMotion.current.standard
    fun jump(id: Long, expected: Long, hint: Int) {
        if (!entryActive || id <= 0 || nav.pending == id || repository.api.retired) return
        val source = position()
        nav.cancel()
        find.close(); resume = false; pendingPost = 0; automaticAnchor = 0; pendingTopPage = 0
        val rows = preparedPosts.orEmpty()
        val at = rows.indexOfFirst { it.post.id == id }
        if (at < 0) {
            remote(source, id, expected, hint, displayed?.source?.pageSize())
            return
        }
        if (expected != 0L && expected != threadId) {
            nav.retry = { jump(id, expected, hint) }; return
        }
        val target = resolvePostAnchor(rows, at)
        if (target == null) {
            nav.history = nav.history.copy(current = ReaderPoint(threadId, page))
            return
        }
        val index = ids.indexOf(target) + 1
        nav.start(scope, id) {
            if (animate) listState.animateScrollToItem(index) else listState.scrollToItem(index)
            currentCoroutineContext().ensureActive()
            if (repository.api.retired || repository.viewerCacheScope() != cacheScope) return@start
            val point = position().copy(highlight = if (target == id) id else 0)
            nav.history = if (source.index == point.index && source.offset == point.offset)
                nav.history.copy(current = point) else ReaderHistory(source).jump(point)
        }
    }
    val resolvedPost = remember(preparedPosts, pendingPost) {
        val preparedRows = preparedPosts.orEmpty()
        val target = preparedRows.indexOfFirst { it.post.id == pendingPost }
        resolvePostAnchor(preparedRows, target) ?: pendingPost
    }
    LaunchedEffect(listState, readyPosts, pendingPost, resolvedPost, published, freshPage, entryActive) {
        val rows = readyPosts ?: return@LaunchedEffect
        if (pendingPost == 0L || replyResult != null) return@LaunchedEffect
        if (published != null && (!entryActive || !freshPage || displayed?.source != candidate)) return@LaunchedEffect
        val match = if (published == null) resolvedPost else pendingPost.takeIf { id ->
            rendered?.any { it.post.id == id && it.rule?.action != "hide" } == true
        }
        val index = rows.indexOfFirst { it.id == match }
        val automatic = published == null && automaticAnchor == pendingPost && pendingPost != 0L
        if (index >= 0) listState.requestScrollToItem(if (automatic && index == 0) 0 else index + 1)
        placedAnchor = pendingPost
        if (entryActive) {
            if (published != null) { sentNotice = true; published = null }
            if (automatic) automaticAnchor = 0
            pendingPost = 0
        }
    }
    val visiblePosts = readyPosts.takeIf { pendingTopPage != page && restored && (
        presented || pendingPost == 0L || placedAnchor == pendingPost || replyResult != null)
    }
    SideEffect { if (visiblePosts != null) presented = true }
    val canRecord = entryActive && sessionReady && history?.account == (viewer?.userId ?: 0L) &&
        pendingPost == 0L && pendingTopPage == 0 &&
        nav.pending == 0L && !resume && restored && !visiblePosts.isNullOrEmpty()
    LaunchedEffect(history, canRecord, listState, ids, title, forumName, page, pendingTopPage) {
        if (!canRecord) return@LaunchedEffect
        // Ignore intermediate rows during flings and stale layouts while a new page is being placed.
        snapshotFlow {
            if (!matchingLayout() || listState.isScrollInProgress) return@snapshotFlow null
            val row = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index > 0 } ?: return@snapshotFlow null
            ids.getOrNull(row.index - 1)?.takeIf { it == row.key }
        }.collect { id ->
            if (id != null && matchingLayout()) {
                history.record(ReadThread(threadId, title, forumName, listPage, id))
            }
        }
    }
    val pageBodyMotion = Modifier.pageChangeMotion(pageMotion, page, visiblePosts != null)
    LaunchedEffect(entryActive, replyResult, sessionReady, error, staleNotice, loading, permissionReady, nav.pending) {
        if (!entryActive || nav.pending != 0L) return@LaunchedEffect
        val result = replyResult ?: return@LaunchedEffect
        if (!sessionReady && error == null && staleNotice == null && (loading || !permissionReady)) return@LaunchedEffect
        consumeReply()
        if (result.thread != threadId || result.activation != (services?.activation ?: repository.origin.namespace) ||
            result.viewer != viewer?.userId || repository.api.retired || !sessionReady) {
            if (!sessionReady) sentNotice = true
            return@LaunchedEffect
        }
        resume = false
        nav.cancel(clear = true)
        find.close()
        redirected = false
        published = result
        automaticAnchor = 0
        pendingTopPage = 0
        pendingPost = result.location.post ?: 0
        pageMotion.cancel()
        page = result.location.page ?: page
        refresh++
    }
    val skips = rememberReaderPostSkips(listState, visiblePosts.orEmpty().size,
        loading || pendingPost > 0 || resume, visiblePosts, headerCount = 1, onMove = { target ->
            find.invalidate()
            if (target == 0) header.expand()
        })
    val query = remember(find.query) { normalizedPostQuery(find.query) }
    var findIndex by remember(find.open, preparedPosts) { mutableStateOf<List<Pair<Long, String>>?>(null) }
    val indexNeeded = find.open && query.isNotEmpty() && findIndex == null
    LaunchedEffect(indexNeeded, preparedPosts) {
        if (indexNeeded) preparedPosts?.let { findIndex = threadFindIndex(it) }
    }
    var matches by remember(findIndex, query) { mutableStateOf<List<ThreadMatch>?>(null) }
    LaunchedEffect(findIndex, query) { findIndex?.let { matches = threadMatches(it, query) } }
    val filterRevision = observedBackup?.filters
    LaunchedEffect(page, refresh, filterRevision) {
        find.invalidate(keepHandoff = find.handoff?.page == page)
    }
    val request = find.request
    LaunchedEffect(find.open, page, refresh, filterRevision, request, query, lastPage) {
        if (!find.open || request == null || query.isEmpty() || filterRevision == null) return@LaunchedEffect
        val scanned = scanThreadPages(request.firstPage, lastPage, request.direction,
            onPage = { find.scanningPage = it }) { candidate ->
            val raw = withContext(Dispatchers.IO) { repository.threadPosts(threadId, candidate) }
            val postsOnPage = withContext(Dispatchers.Default) { ApiPayloadReader.posts(raw).distinctBy { it.id } }
            threadMatches(threadFindIndex(prepareReadingPage(postsOnPage, filterRevision, "/t/$threadId")), query)
        }
        ensureActive()
        if (find.request != request) return@LaunchedEffect
        find.cancel()
        when (scanned) {
            is FindScan.Hit -> {
                nav.cancel(clear = true)
                find.handoff = scanned
                pendingTopPage = 0
                automaticAnchor = 0
                pageMotion.cancel()
                page = scanned.page
            }
            is FindScan.Stopped -> {
                find.stopped[request.direction] = scanned
                find.notice = scanned.error ?: if (scanned.nextPage == null) request.direction.exhaustedMessage()
                    else "Không có kết quả trong 5 trang vừa kiểm tra."
            }
        }
    }
    val findReady = !loading && error == null && visiblePosts != null && pendingPost == 0L
    LaunchedEffect(find.handoff, matches, findReady, page) {
        val hit = find.handoff ?: return@LaunchedEffect
        if (page == hit.page && findReady && matches != null) {
            find.handoff = null
            if (matches.orEmpty().any { it.postId == hit.postId }) find.selected = hit.postId
            else find.notice = "Không còn bài viết khớp đã chọn trên trang này."
        }
    }
    val selectedMatch = find.selected
    LaunchedEffect(listState, selectedMatch, query, visiblePosts, findReady) {
        if (!findReady || selectedMatch == null) return@LaunchedEffect
        val index = visiblePosts.orEmpty().indexOfFirst { it.id == selectedMatch }
        if (index >= 0) listState.scrollToItem(index + 1)
    }
    val detailReads = key(repository, threadId, page, refresh, viewer?.userId, sessionReady) {
        val readScope = rememberCoroutineScope()
        remember {
            ReaderReads<Long, PostActionFields>(readScope) { id ->
                val raw = withContext(Dispatchers.IO) { repository.post(id) }
                withContext(Dispatchers.Default) {
                    val row = ApiPayloadReader.detail(ApiPayloadReader.root(raw), "post") ?: error("Không tìm thấy bài viết.")
                    ApiPayloadReader.postActions(row)
                }
            }
        }
    }
    val nameReads = key(repository, threadId, page, refresh, viewer?.userId, sessionReady) {
        val readScope = rememberCoroutineScope()
        remember {
            ReaderReads<Long, List<String>>(readScope) { id ->
                withContext(Dispatchers.IO) {
                    try { repository.reactionUsers(id) }
                    catch (error: vn.tuivoz.app.data.api.ApiError) {
                        if (error.status == 502 && error.code == "reactions_unavailable") emptyList() else throw error
                    }
                }
            }
        }
    }
    val catalog = key(repository, threadId, refresh) {
        val readScope = rememberCoroutineScope()
        remember {
            ReaderReads<Unit, List<ReactionEntry>>(readScope) {
                val raw = withContext(Dispatchers.IO) { repository.cachedReactions() }
                withContext(Dispatchers.Default) { ApiPayloadReader.reactions(raw) }
            }
        }
    }
    var reactionCatalog by remember(catalog) { mutableStateOf(catalog.cached(Unit)) }
    var reactionCatalogLoading by remember(catalog) { mutableStateOf(false) }
    var reactionCatalogError by remember(catalog) { mutableStateOf<String?>(null) }
    fun loadReactionCatalog() {
        if (reactionCatalogLoading || reactionCatalog != null) return
        reactionCatalogLoading = true; reactionCatalogError = null
        scope.launch {
            try { reactionCatalog = catalog.read(Unit) }
            catch (e: Exception) {
                if (e is CancellationException) throw e
                reactionCatalogError = e.message ?: "Không tải được cảm xúc."
            } finally { reactionCatalogLoading = false }
        }
    }
    LaunchedEffect(catalog, visiblePosts) {
        if (!visiblePosts.isNullOrEmpty() && reactionCatalog == null) loadReactionCatalog()
    }
    val reactionOverrides = remember(threadId, page, refresh, viewer?.userId) {
        mutableStateMapOf<Long, LocalReactionState>()
    }
    val postActions = remember(repository, threadId, viewer?.userId) { ReaderPostActionState() }
    LaunchedEffect(header, refresh, pendingPost) { if (refresh > 0 || pendingPost > 0) header.expand() }
    val headerVisible = header.visible
    val threshold = with(LocalDensity.current) { 48.dp.toPx() }
    val skipVisibility = remember(listState, threshold) { SkipVisibility(threshold) }
    SideEffect { header.menuOpen = menuOpen; onHeaderVisible(headerVisible) }
    val latestJump by rememberUpdatedState { id: Long, expected: Long, hint: Int -> jump(id, expected, hint) }
    val selection = remember { ReadOnlyFocus() }
    CompositionLocalProvider(LocalReadOnlyFocus provides selection, LocalOpenPost provides remember { { id -> latestJump(id, 0L, 1) } },
        LocalPostLink provides remember { { id, thread, hint -> latestJump(id, thread, hint) } }) {
    val activeNow by rememberUpdatedState(entryActive && !repository.api.retired)
    BoxWithConstraints(Modifier.fillMaxSize().then(if (entryActive) Modifier else Modifier.inactiveLayer())) {
       val gutter = if (maxWidth >= 600.dp) 16.dp else 12.dp
       val findMaxHeight = (maxHeight - 96.dp).coerceAtLeast(56.dp)
       val palette = LocalForumPalette.current
      Column(Modifier.fillMaxSize().observeHeaderFocus(header)) {
        ThreadModerationControls(repository, threadId, thread ?: JsonObject(emptyMap()), onChanged = { refresh++ },
            onDeleted = onThreadDeleted, closeMenu = { menuOpen = false }, enabled = !loading && posts != null) { moderation ->
             val actionItems: @Composable ColumnScope.() -> Unit = {
                 ActionMenuItem(Icons.Default.Share, "Chia sẻ chủ đề") {
                     menuOpen = false; shareText(context, "${repository.origin}/t/$threadId")
                 }
                 val lastDate = thread?.let { ApiPayloadReader.id(it, "last_post_date") }
                 if (viewer != null && lastDate != null && thread?.let { flag(it, "is_unread") } == true) {
                     ActionMenuItem(Icons.Default.DoneAll, "Đánh dấu đã đọc", enabled = !loading && posts != null) {
                         menuOpen = false
                         scope.launch {
                             try {
                                 withContext(Dispatchers.IO) { repository.markThreadRead(threadId, lastDate); repository.invalidateThreadCache(threadId) }
                                 refresh++
                             } catch (e: Exception) { if (e is CancellationException) throw e; watchError = e.message }
                         }
                     }
                 }
                 if (viewer != null && canWatch) {
                     val following = watching == true
                     ActionMenuItem(
                         if (following) Icons.Default.NotificationsOff else Icons.Default.Notifications,
                         if (following) "Bỏ theo dõi" else "Theo dõi chủ đề",
                         enabled = !loading && !watchBusy && posts != null
                     ) {
                         menuOpen = false
                         val current = following
                         watchError = null
                         watchBusy = true
                         scope.launch {
                             try {
                                 withContext(Dispatchers.IO) {
                                     repository.watchThread(threadId, !current)
                                     repository.invalidateThreadCache(threadId)
                                 }
                                 watching = !current
                             } catch (e: Exception) { if (e is CancellationException) throw e; watchError = e.message }
                             finally { watchBusy = false }
                         }
                     }
                 }
                 moderation()
                 ActionDivider()
                 ActionMenuItem(Icons.Default.Search, "Tìm trong chủ đề") {
                     menuOpen = false; header.expand(); find.open = true
                 }
                 ActionMenuItem(Icons.Default.Refresh, "Tải lại", enabled = !loading) { menuOpen = false; refresh++ }
             }
             CollapsibleForumHeader(header) {
                 if (find.open && !phoneChrome) ThreadFindBar(find, page, lastPage, gutter, findMaxHeight,
                     matches, findReady) { find.selected = it }
                 else
                 ReaderHeader(forumName, onUp) {
                     if (!phoneChrome) Box {
                         MoreAction("Thao tác chủ đề") { menuOpen = true }
                         DropdownMenu(menuOpen, onDismissRequest = { menuOpen = false }) {
                             actionItems()
                         }
                     }
                 }
             }
             if (phoneChrome && menuOpen) ReaderBottomSheet("Thao tác chủ đề", onDismiss = { menuOpen = false }) {
                 actionItems()
             }
        }
        watchError?.let { Text(it, Modifier.avoidForumCutout().fillMaxWidth(), color = MaterialTheme.colorScheme.error) }
        val rulesById = remember(rendered) { rendered.orEmpty().associate { it.post.id to it.rule } }
        val pageReady = !loading && visiblePosts != null && displayed?.source == candidate
        val currentActions = entryActive && pageReady
        val showReply = observedBackup != null && !repository.api.retired &&
            AnonymousIdentity.shouldShowReply(backup.settings.anonMode, backup.settings.anonHideReply)
        val permission = thread?.let { ApiPayloadReader.text(it, "can_reply").toBooleanStrictOrNull() }
        val viewerId = viewer?.userId ?: 0L
        val allowReply = showReply && pageReady && permissionReady && sessionReady && viewerId > 0 && permission == true
        val guest = showReply && pageReady && sessionReady && viewerId == 0L && repository.origin.isHttps
        val canInteract by rememberUpdatedState(currentActions && (allowReply || guest))
        val replies = rememberReplies(services?.drafts ?: app.drafts, threadId, viewerId, title, entryActive && (allowReply || guest),
            detailReads, verify = {
                val identity = sessions.current()
                identity.verified && !repository.api.retired &&
                    (if (identity.loggedIn) identity.me?.userId else 0L) == viewerId
            }, launch = onReply)
        val endEntry: @Composable () -> Unit = {
            if (showReply && pageReady) Column(Modifier.fillMaxWidth().padding(12.dp)) {
                when {
                    allowReply || guest -> FilledTonalButton(onClick = { if (canInteract) replies.collect(null, true) },
                        enabled = !replies.busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(if (guest) "Đăng nhập để trả lời" else replies.label)
                    }
                    !sessionReady || viewerId > 0 && (!permissionReady || permission == null) ->
                        TextButton(onClick = { if (activeNow) refresh++ }) { Text("Thử lại quyền trả lời") }
                    viewerId > 0 && permission == false -> Text("Bạn không thể trả lời chủ đề này.")
                }
            }
        }
        val finding = phoneChrome && find.open
        val atEnd by remember(listState, visiblePosts) {
            derivedStateOf {
                val layout = listState.layoutInfo
                visiblePosts != null && (visiblePosts.isEmpty() ||
                    layout.totalItemsCount == visiblePosts.size + 1 &&
                    layout.visibleItemsInfo.lastOrNull()?.index == visiblePosts.size && !listState.canScrollForward)
            }
        }
        val motion = LocalForumMotion.current
        val endPagerTarget = if (pageReady && error == null && atEnd) 1f else 0f
        val reveal = if (motion.standard) animateFloatAsState(endPagerTarget,
            motion.progressSpec(endPagerTarget != 0f), label = "End pager").value.coerceIn(0f, 1f)
            else endPagerTarget
        // Overlay the pager over the list's existing end padding so revealing it
        // cannot change canScrollForward or displace the last post.
        Box(Modifier.weight(1f).fillMaxWidth()) {
        Column(Modifier.fillMaxSize()) {
            nav.retry?.let { ReadError("Không mở được bài viết.", gutter = gutter, retry = it) }
            error?.let { Box(Modifier.avoidForumCutout().fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                Box(Modifier.widthIn(max = 840.dp).fillMaxWidth()) {
                    ReadError("Không tải được chủ đề: $it", gutter = gutter) { refresh++ }
                }
            } }
            when {
                visiblePosts == null && error == null -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    LoadingSkeleton(SkeletonKind.Reader, Modifier.widthIn(max = 840.dp).fillMaxWidth(), gutter)
                }
                visiblePosts?.isEmpty() == true && error == null -> {
                    Column(pageBodyMotion) {
                        if (!preparedPosts.isNullOrEmpty() && preparedPosts.all { it.rule?.action == "delete" }) {
                            FeedEmptyMessage("Chủ đề chưa có bài viết.", gutter, page, allDeleted = true)
                        } else Text("Chủ đề chưa có bài viết.", Modifier.padding(gutter))
                        endEntry()
                    }
                }
            }
            if (visiblePosts != null) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    ThreadPostList(listState, visiblePosts,
                        modifier = pageBodyMotion.dismissReadOnlySelection(selection).observeForumScroll(header, listState).nestedScroll(skipVisibility),
                        horizontalGutter = 0.dp,
                        header = {
                            ThreadTitleHeader(title, thread?.threadPrefix(), thread?.let { ApiPayloadReader.prefixId(it) }, gutter)
                        }, bottomPadding = 84.dp) { post ->
                        val rule = rulesById[post.id]
                        var reveal by remember(post.id, rule?.id) { mutableStateOf(false) }
                        if (rule?.action == "hide" && !reveal) {
                            TextButton(onClick = { reveal = true }, Modifier.padding(horizontal = gutter)) { Text("Bài viết đã ẩn · Hiện") }
                        } else {
                            val highlighted = post.id == selectedPost || rule?.action == "highlight"
                            val findDecoration = if (post.id == selectedMatch) Modifier
                                .border(2.dp, MaterialTheme.colorScheme.primary)
                                .semantics { stateDescription = "Kết quả hiện tại" } else Modifier
                            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                if (bannedAuthor(repository, backup.settings.bannedUsers, post.filterFields)) Text("Thành viên bị cấm",
                                    Modifier.padding(horizontal = gutter), color = MaterialTheme.colorScheme.error)
                                CompositionLocalProvider(LocalQuoteRow provides (post.id to nav.expanded)) {
                                ThreadReaderPost(
                                    repository = repository, app = app, threadId = threadId, post = post,
                                    viewer = viewer, details = detailReads, catalog = reactionCatalog,
                                    catalogLoading = reactionCatalogLoading, catalogError = reactionCatalogError,
                                    onRetryCatalog = ::loadReactionCatalog, names = nameReads, listState = listState,
                                    mutationScope = scope,
                                    actionState = postActions,
                                    enabled = currentActions, reactionOverrides = reactionOverrides,
                                    allowReply = allowReply && post.id > 0, replies = replies,
                                    gutter = gutter, modifier = findDecoration,
                                    highlighted = highlighted, onChanged = { refresh++ }
                                )
                                }
                            }
                        }
                        if (post.id == visiblePosts.last().id) endEntry()
                    }
                    RetainedProgress(loading, Modifier.align(Alignment.TopCenter).fillMaxWidth())
                    if (allowReply) replies.feedback?.let { feedback ->
                        Snackbar(Modifier.align(Alignment.TopCenter).semantics { liveRegion = LiveRegionMode.Polite },
                            dismissAction = { TextButton(onClick = { if (canInteract) replies.feedback = null }) { Text("Đóng") } },
                            action = {
                                TextButton(onClick = {
                                    if (!canInteract) return@TextButton
                                    if (replies.failed) { replies.feedback = null; replies.reload++ }
                                    else replies.collect(null, true)
                                }) { Text(if (replies.failed) "Tải lại" else "Mở bản nháp") }
                            }) { Text(feedback) }
                    }
                }
            }
        }
        staleNotice?.let { notice ->
            Surface(Modifier.align(Alignment.BottomCenter).padding(bottom = 64.dp).avoidForumCutout()
                .widthIn(max = 840.dp).fillMaxWidth(), color = palette.quote, contentColor = palette.text) {
                Row(Modifier.padding(start = gutter, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(notice, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                        color = palette.secondaryText)
                    TextButton(onClick = { refresh++ }, enabled = !loading && entryActive,
                        modifier = Modifier.heightIn(min = 48.dp)) { Text("Thử lại") }
                }
            }
        }
        if (sentNotice) Snackbar(Modifier.align(Alignment.TopCenter).semantics { liveRegion = LiveRegionMode.Polite },
            action = { TextButton(onClick = { if (activeNow) { sentNotice = false; refresh++ } }) { Text("Tải lại") } },
            dismissAction = { TextButton(onClick = { if (activeNow) sentNotice = false }) { Text("Đóng") } }) { Text("Đã gửi trả lời") }
        if (!finding) ForumBarSlot(header, bottom = true, readerReveal = reveal,
            modifier = Modifier.align(Alignment.BottomCenter).background(MaterialTheme.colorScheme.surface)) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(Modifier.widthIn(max = 840.dp).fillMaxWidth()) {
                    ThreadPager(page, lastPage, loading || (visiblePosts == null && error == null),
                         onPage = { target -> selectPage(target) },
                         onReply = if (allowReply) ({ if (canInteract) replies.collect(null, true) }) else null,
                         replyLabel = replies.label, replyBusy = replies.busy,
                         draftCount = replies.summary?.takeIf { it.exists }?.sources?.size,
                         phoneChrome = phoneChrome,
                         onMenu = if (phoneChrome) ({ if (activeNow) menuOpen = true }) else null,
                         loaded = pageReady && error == null)
                }
            }
        }
        }
        if (finding) ForumBarSlot(header, bottom = true) {
            Box(Modifier.fillMaxWidth().imePadding()) {
                ThreadFindBar(find, page, lastPage, gutter, findMaxHeight,
                    matches, findReady) { find.selected = it }
            }
        }
      }
      // Reserve pager clearance even when the header and pager collapse.
      if (visiblePosts != null && !find.open) {
            ThreadFloatingSkip(threadKey = threadId, header = header, skips = skips,
                shown = skipVisibility.shown, position = skipPosition,
                modifier = Modifier.align(Alignment.TopCenter).padding(bottom = 60.dp).widthIn(max = 840.dp))
      }
    }
    }
}

@Composable private fun ThreadModerationControls(
    repository: TuiVozRepository, threadId: Long, thread: JsonObject, onChanged: () -> Unit, onDeleted: () -> Unit,
    closeMenu: () -> Unit, enabled: Boolean, menu: @Composable (@Composable ColumnScope.() -> Unit) -> Unit
) {
    val scope = rememberCoroutineScope()
    var dialog by remember { mutableStateOf<String?>(null) }
    var title by remember(threadId) { mutableStateOf(ApiPayloadReader.text(thread, "title")) }
    var nodeId by remember { mutableStateOf<Long?>(null) }
    var nodes by remember { mutableStateOf<List<vn.tuivoz.app.data.api.ForumEntry>>(emptyList()) }
    var hardDelete by remember { mutableStateOf(false) }
    var alert by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val canEdit = flag(thread, "can_edit")
    val canLock = flag(thread, "can_lock_unlock")
    val canStick = flag(thread, "can_stick_unstick")
    val canMove = flag(thread, "can_move")
    val canDelete = flag(thread, "can_soft_delete")
    fun write(fields: Map<String, Any?>, done: () -> Unit = onChanged) {
        busy = true; error = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    repository.updateThread(threadId, fields)
                    repository.invalidateThreadCache(threadId)
                    repository.invalidateForumCache()
                }
                done(); dialog = null
            }
            catch (e: Exception) { if (e is CancellationException) throw e; error = e.message }
            finally { busy = false }
        }
    }
    menu {
        val hasAny = canEdit || canLock || canStick || canMove || canDelete
        if (hasAny) ActionGroupHeading("Quản trị")
        @Composable fun option(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, destructive: Boolean = false, action: () -> Unit) {
            ActionMenuItem(icon, label, enabled = enabled && !busy, destructive = destructive) { closeMenu(); action() }
        }
        if (canEdit) option("Sửa chủ đề", Icons.Default.Edit) { title = ApiPayloadReader.text(thread, "title"); dialog = "edit" }
        if (canLock) {
            val open = flag(thread, "discussion_open")
            option(if (open) "Khóa" else "Mở khóa", if (open) Icons.Default.Lock else Icons.Default.LockOpen) { write(mapOf("discussion_open" to !open)) }
        }
        if (canStick) {
            val sticky = flag(thread, "sticky")
            option(if (sticky) "Bỏ ghim" else "Ghim", Icons.Default.PushPin) { write(mapOf("sticky" to !sticky)) }
        }
        if (canMove) option("Di chuyển", Icons.Default.DriveFileMove) {
            dialog = "move"; busy = true; error = null
            scope.launch {
                try { nodes = withContext(Dispatchers.IO) { ApiPayloadReader.forumNodes(repository.nodes()) }.filter { it.id != (ApiPayloadReader.id(thread, "node_id") ?: -1) }; nodeId = nodes.firstOrNull()?.id }
                catch (e: Exception) { if (e is CancellationException) throw e; error = e.message }
                finally { busy = false }
            }
        }
        if (canDelete) option("Xóa chủ đề", Icons.Default.Delete, destructive = true) { dialog = "delete"; error = null }
    }
    if (dialog == null) error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    if (dialog == "edit") AlertDialog(onDismissRequest = { if (!busy) dialog = null }, title = { Text("Sửa chủ đề") }, text = { OutlinedTextField(title, { title = it.take(150) }, label = { Text("Tiêu đề") }) }, confirmButton = { TextButton(enabled = !busy && title.isNotBlank(), onClick = { write(mapOf("title" to title.trim())) }) { Text("Lưu") } }, dismissButton = { TextButton(onClick = { dialog = null }) { Text("Hủy") } })
    if (dialog == "move") AlertDialog(onDismissRequest = { if (!busy) dialog = null }, title = { Text("Di chuyển chủ đề") }, text = { Column {
        if (nodes.isEmpty()) Text(error ?: "Không có diễn đàn đích khả dụng.")
        nodes.forEach { node -> Row { RadioButton(nodeId == node.id, { nodeId = node.id }); TextButton(onClick = { nodeId = node.id }) { Text(node.title) } } }
        Row { Checkbox(alert, { alert = it }); Text("Thông báo tác giả") }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    } }, confirmButton = { TextButton(enabled = !busy && nodeId != null, onClick = {
        val destination = nodeId ?: return@TextButton
        busy = true; scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    repository.moveThread(threadId, destination, alert)
                    repository.invalidateThreadCache(threadId)
                    repository.invalidateForumCache()
                }
                dialog = null; onChanged()
            }
            catch (e: Exception) { if (e is CancellationException) throw e; error = e.message }
            finally { busy = false }
        }
    }) { Text("Di chuyển") } }, dismissButton = { TextButton(onClick = { dialog = null }) { Text("Hủy") } })
    if (dialog == "delete") AlertDialog(onDismissRequest = { if (!busy) dialog = null }, title = { Text("Xóa chủ đề?") }, text = { Column {
        Text("${ApiPayloadReader.text(thread, "title")} sẽ bị xóa.")
        Row { Checkbox(alert, { alert = it }); Text("Thông báo tác giả") }
        if (flag(thread, "can_hard_delete")) Row { Checkbox(hardDelete, { hardDelete = it }); Text("Xóa vĩnh viễn") }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    } }, confirmButton = { TextButton(enabled = !busy, onClick = {
        busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    repository.deleteThread(threadId, buildMap { if (alert) put("starter_alert", true); if (hardDelete && flag(thread, "can_hard_delete")) put("hard_delete", true) })
                    repository.invalidateThreadCache(threadId)
                    repository.invalidateForumCache()
                }
                dialog = null; onDeleted()
            }
            catch (e: Exception) { if (e is CancellationException) throw e; error = e.message }
            finally { busy = false }
        }
    }) { Text("Xóa") } }, dismissButton = { TextButton(onClick = { dialog = null }) { Text("Hủy") } })
}

private fun flag(row: JsonObject, key: String): Boolean = row[key]?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content?.toBooleanStrictOrNull() } == true

private fun shareText(context: android.content.Context, value: String) {
    val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, value)
    context.startActivity(Intent.createChooser(intent, "Chia sẻ liên kết TuiVoz"))
}
