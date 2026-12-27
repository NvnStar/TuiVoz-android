/** One navigation host with three saved root sections and ordinary pushed details. */
package vn.tuivoz.app.ui

import android.annotation.SuppressLint
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import vn.tuivoz.app.ui.navigation.BackLayers
import vn.tuivoz.app.ui.navigation.inactiveLayer
import vn.tuivoz.app.ui.navigation.rememberBackPreview
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.navigation.NavType
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NamedNavArgument
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import vn.tuivoz.app.TuiVozApplication
import vn.tuivoz.app.LocalEndpointRepository
import vn.tuivoz.app.LocalEndpointServices
import vn.tuivoz.app.endpointSessions
import vn.tuivoz.app.LocalMediaPreferencesReady
import vn.tuivoz.app.navigation.SharedPayload
import vn.tuivoz.app.navigation.TuiVozRoute
import vn.tuivoz.app.data.api.ApiPayloadReader
import vn.tuivoz.app.ui.screens.*
import vn.tuivoz.app.ui.theme.TuiVozTheme
import vn.tuivoz.app.ui.theme.ForumSystemBarIcons
import vn.tuivoz.app.ui.theme.ForumMotion
import vn.tuivoz.app.ui.theme.LocalForumMotion
import vn.tuivoz.app.ui.theme.LocalForumPalette
import vn.tuivoz.app.ui.theme.detailChangeMotion
import vn.tuivoz.app.ui.theme.ROOT_DURATION_MS
import vn.tuivoz.app.ui.theme.rootTravel
import vn.tuivoz.app.data.preferences.PrivateBackup
import vn.tuivoz.app.data.cache.CacheKind
import vn.tuivoz.app.data.preferences.ForumHomePreferences
import vn.tuivoz.app.data.preferences.ForumHomeState
import vn.tuivoz.app.data.preferences.ReadingHistory
import vn.tuivoz.app.data.api.ForumEntry
import vn.tuivoz.app.data.api.SessionStatus
import vn.tuivoz.app.data.api.TuiVozRepository
import vn.tuivoz.app.data.alerts.ForegroundUpdateMonitor
import vn.tuivoz.app.data.alerts.UnreadItem
import vn.tuivoz.app.data.preferences.DataSavingPolicy
import vn.tuivoz.app.ui.components.UnreadQueue
import vn.tuivoz.app.ui.components.ForumDestination
import vn.tuivoz.app.ui.components.ForumDestinationNavigation
import vn.tuivoz.app.ui.components.ForumDirectorySnapshot
import vn.tuivoz.app.ui.components.ForumTopBar
import vn.tuivoz.app.ui.components.ForumIconButton
import vn.tuivoz.app.ui.components.CollapsibleForumHeader
import vn.tuivoz.app.ui.components.ForumBarSlot
import vn.tuivoz.app.ui.components.ForumHeaderState
import vn.tuivoz.app.ui.components.rememberForumHeader
import vn.tuivoz.app.ui.components.observeHeaderFocus
import vn.tuivoz.app.ui.components.avoidForumCutout
import vn.tuivoz.app.ui.components.LocalOpenMember
import vn.tuivoz.app.ui.components.LocalOpenPost
import vn.tuivoz.app.ui.components.LocalOpenRoute
import vn.tuivoz.app.ui.components.LocalThreadLinkPreviews
import vn.tuivoz.app.ui.components.ThreadLinkPreviews
import vn.tuivoz.app.ui.components.forumDestinations
import vn.tuivoz.app.ui.navigation.AdaptiveDestination
import vn.tuivoz.app.ui.navigation.BOARD_SECTION_PREFIX
import vn.tuivoz.app.ui.navigation.FORUMS_SECTION_KEY
import vn.tuivoz.app.ui.navigation.INBOX_SECTION_KEY
import vn.tuivoz.app.ui.navigation.LATEST_SECTION_KEY
import vn.tuivoz.app.ui.navigation.boardSectionKey
import vn.tuivoz.app.ui.navigation.forumNavigationDestinations
import vn.tuivoz.app.ui.navigation.resolveForumSlots
import vn.tuivoz.app.ui.navigation.ForumSlotState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

internal val LocalEntryActive = staticCompositionLocalOf { true }
internal val LocalReadingHistory = staticCompositionLocalOf<ReadingHistory?> { null }
internal val LocalEntryIsCurrent = staticCompositionLocalOf { true }

private class EntryChrome(
    val header: ForumHeaderState,
    val onSplitChanged: (Boolean) -> Unit,
    val onHeaderVisible: (Boolean) -> Unit
)

private val LocalEntryChrome = staticCompositionLocalOf<EntryChrome> { error("Missing navigation entry chrome") }

@SuppressLint("MissingPermission")
@OptIn(ExperimentalLayoutApi::class)
@Composable fun TuiVozApp(
    shared: SharedPayload?, onLogin: () -> Unit = {}, authRevision: Int = 0, authBusy: Boolean = false,
    authMessage: String? = null, successfulRevision: Int = -1, onRecovery: (() -> Unit)? = null,
     recovery: @Composable () -> Unit = {}, repositoryOverride: TuiVozRepository? = null,
     onShareHandled: () -> Unit = {}
) {
    val context = LocalContext.current
    val repository = repositoryOverride ?: LocalEndpointServices.current?.repository
        ?: (context.applicationContext as TuiVozApplication).repository
    val activation = LocalEndpointServices.current?.activation ?: repository.origin.namespace
    val observedPreferences by (context.applicationContext as TuiVozApplication).preferences.backup.collectAsState(initial = null)
    val preferences = observedPreferences ?: PrivateBackup()
    val confirmedFullscreen = rememberStatusBarVisibility(observedPreferences?.settings?.hideStatusBar)
    val lifecycleOwner = LocalLifecycleOwner.current
    val nav = rememberNavController()
    val sectionState = rememberSaveableStateHolder()
    val current by nav.currentBackStackEntryAsState()
    var activeSection by rememberSaveable { mutableStateOf(FORUMS_SECTION_KEY) }
    var rootRequestId by rememberSaveable { mutableLongStateOf(0) }
    var forumsReset by rememberSaveable { mutableLongStateOf(0) }
    var latestReset by rememberSaveable { mutableLongStateOf(0) }
    var inboxReset by rememberSaveable { mutableLongStateOf(0) }
    var boardResets by rememberSaveable { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var latestRefresh by remember { mutableLongStateOf(0) }
    var paneGeneration by rememberSaveable { mutableIntStateOf(0) }
    var latestRequestId by rememberSaveable { mutableLongStateOf(0) }
    var inboxRequestId by rememberSaveable { mutableLongStateOf(0) }
    var requestedLatestPage by rememberSaveable { mutableStateOf<Int?>(null) }
    var requestedInboxTab by rememberSaveable { mutableStateOf<String?>(null) }
    var pickerRequestId by rememberSaveable { mutableLongStateOf(0) }
    var requestedPickerSlot by rememberSaveable { mutableStateOf<Int?>(null) }
    var unreadAlerts by remember { mutableIntStateOf(0) }
    var unreadConversations by remember { mutableIntStateOf(0) }
    val banners = remember { mutableStateListOf<UnreadItem>() }
    var accountRevision by remember { mutableIntStateOf(0) }
    val app = context.applicationContext as TuiVozApplication
    val monitor = remember { ForegroundUpdateMonitor() }
    val uiScope = rememberCoroutineScope()
    var activeAccount by rememberSaveable { mutableStateOf<Long?>(null) }
    var verifiedAccount by remember { mutableStateOf<Long?>(null) }
    var verifiedRepository by remember { mutableStateOf(repository) }
    var accountChanging by remember { mutableStateOf(false) }
    var accountGeneration by rememberSaveable { mutableIntStateOf(0) }
    var seededAccount by remember { mutableStateOf<Long?>(null) }
    var seededNamespace by remember { mutableStateOf<String?>(null) }
    var lastSavedCursor by remember { mutableStateOf<Set<String>>(emptySet()) }
    var authInitiator by rememberSaveable { mutableStateOf<String?>(null) }
    var directory by remember(repository, accountGeneration) { mutableStateOf(ForumDirectorySnapshot()) }
    var directoryRequest by remember(repository, accountGeneration) { mutableIntStateOf(0) }
    var homeBusy by remember { mutableStateOf(false) }
    var homeError by remember { mutableStateOf<String?>(null) }
    var knownSectionKeys by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(repository, accountGeneration, directoryRequest) {
        directory = directory.copy(loading = true, error = null)
        try {
            val result = repository.readCached(
                scope = repository.viewerCacheScope(),
                kind = CacheKind.DIRECTORY,
                resourceId = "nodes",
                force = directoryRequest > 0,
                onCached = { raw, _ ->
                    val nodes = withContext(Dispatchers.Default) {
                        ApiPayloadReader.nodeTree(ApiPayloadReader.root(raw))
                    }
                    directory = ForumDirectorySnapshot(nodes = nodes, loading = false, loaded = true, error = null)
                }
            ) { withContext(Dispatchers.IO) { repository.nodes() } }
            val nodes = withContext(Dispatchers.Default) {
                ApiPayloadReader.nodeTree(ApiPayloadReader.root(result.payload))
            }
            directory = ForumDirectorySnapshot(
                nodes = nodes, loading = false, loaded = true,
                error = if (result.error != null) "Không thể làm mới danh sách chuyên mục." else null
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val cached = directory.nodes
            directory = ForumDirectorySnapshot(
                nodes = cached, loading = false, loaded = cached.isNotEmpty(),
                error = e.message?.takeIf { it.isNotBlank() } ?: "Không tải được diễn đàn."
            )
        }
    }
    val personalAccount = verifiedAccount?.takeIf { verifiedRepository === repository && !accountChanging }
    // Reset immediately when the repository, account generation or verified identity changes so
    // a prior scope's saved selections are never rendered while the next scope is loading.
    var observedHome by remember(repository, accountGeneration, personalAccount) {
        mutableStateOf<ForumHomeState?>(null)
    }
    val forumHomeState = observedHome ?: ForumHomeState()
    val slotsReady = directory.loaded && observedHome != null
    LaunchedEffect(repository, accountGeneration, personalAccount) {
        homeBusy = false
        homeError = null
        val account = personalAccount ?: return@LaunchedEffect
        app.preferences.forumHomeState(repository.origin.namespace, account).collect { observedHome = it }
    }
    val canPersonalize = personalAccount != null && !authBusy && !accountChanging
    val readingHistory = remember(repository, personalAccount, canPersonalize) {
        if (canPersonalize) ReadingHistory(app, repository.origin.namespace, personalAccount)
        else null
    }
    val resolvedSlots = remember(directory, forumHomeState.preferences) {
        val nodesForSlots = when {
            directory.loaded -> directory.nodes
            directory.error != null -> emptyList()
            else -> null
        }
        resolveForumSlots(
            nodesForSlots,
            forumHomeState.preferences,
            loading = !directory.loaded && directory.error == null
        )
    }
    val navigationItems = remember(resolvedSlots) { forumNavigationDestinations(resolvedSlots) }
    val destinations = remember(navigationItems) { forumDestinations(navigationItems) }
    val loginBusy by rememberUpdatedState(authBusy)
    val loginSuccess by rememberUpdatedState(successfulRevision)
    val latestSettings by rememberUpdatedState(preferences.settings)
    val alertReads = key(repository, activation, accountGeneration) {
        val ownerScope = rememberCoroutineScope()
        val generation = accountGeneration
        remember {
            AlertReadState(repository, ownerScope, currentViewer = {
                verifiedAccount?.takeIf { it == activeAccount && verifiedRepository === repository &&
                    generation == accountGeneration && !accountChanging && !loginBusy }
            }, onSuccess = { id ->
                banners.removeAll { it.id == "alert:$id" }
                accountRevision++
            })
        }
    }
    fun pushFrom(entry: NavBackStackEntry, route: String) {
        if (nav.currentBackStackEntry == entry) nav.navigate(route)
    }
    @Composable fun CurrentAccount(entry: NavBackStackEntry, content: @Composable () -> Unit) {
        val generation = remember(entry) { accountGeneration }
        if (generation == accountGeneration) content()
    }
    fun requestLogin(guestComposer: Boolean, launch: () -> Unit) {
        if (authBusy) return
        val entry = nav.currentBackStackEntry ?: return
        authInitiator = entry.id
        if (guestComposer) entry.savedStateHandle["guestLoginRevision"] = authRevision + 1
        launch()
    }
    LaunchedEffect(nav) {
        var previous = nav.currentBackStackEntry
        nav.currentBackStackEntryFlow.collect { entry ->
            if (previous != entry) previous?.savedStateHandle?.remove<Int>("guestLoginRevision")
            previous = entry
        }
    }
    LaunchedEffect(authBusy, authMessage, authRevision) {
        if (!authBusy && authMessage != null && successfulRevision != authRevision) {
            nav.currentBackStackEntry?.savedStateHandle?.remove<Int>("guestLoginRevision")
        }
    }
    val sessions = endpointSessions(repository)
    LaunchedEffect(lifecycleOwner, repository, authRevision, accountRevision) {
        monitor.poll(lifecycleOwner.lifecycle, intervalMillis = {
            val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val capabilities = connectivity.activeNetwork?.let(connectivity::getNetworkCapabilities)
            val saving = DataSavingPolicy.enabled(
                latestSettings.dataSaving,
                connectivity.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED,
                capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true,
                capabilities?.linkDownstreamBandwidthKbps ?: 0
            )
            DataSavingPolicy.refreshIntervalMillis(saving)
        }) {
            val status = withContext(Dispatchers.IO) { sessions.current() }
            if (loginBusy) return@poll
            if (!status.verified) {
                verifiedAccount = null
                repository.updateVerifiedViewer(null)
                return@poll
            }
            val account = status.me?.userId?.takeIf { status.loggedIn } ?: 0L
            repository.updateVerifiedViewer(account.takeIf { it > 0 })
            val switched = activeAccount != null && activeAccount != account
            // Keep the generation reset and back-stack update on the UI thread after the status read.
            if (switched) withContext(Dispatchers.Main.immediate) {
                val entry = nav.currentBackStackEntry
                val continuation = entry?.takeIf {
                    activeAccount == 0L && account > 0 && it.destination.route == "compose/{kind}/{destination}" &&
                        it.id == authInitiator && it.savedStateHandle.remove<Int>("guestLoginRevision") == loginSuccess
                }
                val prefill = continuation?.savedStateHandle?.get<String>("prefill")
                val replyTitle = continuation?.savedStateHandle?.get<String>("replyTitle")
                verifiedAccount = null
                homeBusy = false
                homeError = null
                accountGeneration++; paneGeneration++
                unreadAlerts = 0; unreadConversations = 0
                activeSection = FORUMS_SECTION_KEY
                nav.popBackStack("forums", false)
                uiScope.launch(Dispatchers.IO) { app.clearViewerCaches(repository) }
                if (continuation != null && nav.currentBackStackEntry != continuation) {
                    val kind = continuation.arguments?.getString("kind") ?: "reply"
                    val destination = continuation.arguments?.getString("destination") ?: "new"
                    nav.navigate("compose/$kind/$destination")
                    if (prefill != null) nav.currentBackStackEntry?.savedStateHandle?.set("prefill", prefill)
                    if (kind == "reply" && replyTitle != null) nav.currentBackStackEntry?.savedStateHandle?.apply {
                        set("replyTitle", replyTitle)
                        set("guestReturn", true)
                    }
                }
            }
            activeAccount = account
            verifiedAccount = account
            verifiedRepository = repository
            accountChanging = false
            if (seededAccount != account || seededNamespace != repository.origin.namespace) {
                banners.clear(); unreadAlerts = 0; unreadConversations = 0
                val persisted = app.preferences.cursor(repository.origin.namespace, account).first()
                monitor.seed(account, persisted)
                lastSavedCursor = persisted.orEmpty()
                seededAccount = account
                seededNamespace = repository.origin.namespace
            }
            if (account > 0) {
                val (rawAlerts, rawConversations) = withContext(Dispatchers.IO) {
                    repository.unreadAlerts() to repository.unreadConversations()
                }
                val (alerts, conversations) = withContext(Dispatchers.Default) {
                    ForegroundUpdateMonitor.parse(rawAlerts, false) to ForegroundUpdateMonitor.parse(rawConversations, true)
                }
                unreadAlerts = alerts.total; unreadConversations = conversations.total
                banners.addAll(monitor.update(account, alerts.items + conversations.items, switched))
                val cursor = monitor.cursor()
                if (cursor != lastSavedCursor) {
                    app.preferences.saveCursor(repository.origin.namespace, account, cursor)
                    lastSavedCursor = cursor
                }
            }
        }
    }
    fun reply(entry: NavBackStackEntry): (Long, ThreadReplyContext) -> Unit = launch@{ threadId, draft ->
        if (nav.currentBackStackEntry != entry || repository.api.retired || accountChanging ||
            (verifiedAccount != null && verifiedAccount != draft.viewer)) return@launch
        nav.navigate("compose/reply/$threadId")
        nav.currentBackStackEntry?.savedStateHandle?.apply {
            set("readerId", entry.id)
            set("replyTitle", draft.title.take(160))
            set("replyViewer", draft.viewer)
            draft.source?.let { set("replySource", it) }
            set("replyActivation", activation)
        }
    }
    @Composable fun resultFor(entry: NavBackStackEntry): ThreadReplyResult? {
        val bundle by entry.savedStateHandle.getStateFlow<android.os.Bundle?>("replyResult", null).collectAsState()
        return bundle?.let {
            ThreadReplyResult(it.getLong("thread"), it.getLong("viewer"),
                ReplyLocation(it.getLong("post").takeIf { n -> n > 0 }, it.getInt("page").takeIf { n -> n > 0 }),
                it.getString("activation").orEmpty(), it.getString("request").orEmpty())
        }
    }
    fun forwardAlert(route: String) {
        nav.popBackStack()
        nav.navigate(route)
    }
    fun openPushedForum(id: Long, page: Int) {
        nav.navigate("forum/$id?page=$page")
    }
    fun pushForumFrom(entry: NavBackStackEntry, id: Long, page: Int = 1) {
        if (nav.currentBackStackEntry == entry) openPushedForum(id, page)
    }
    fun resetCorruptHome() {
        val account = verifiedAccount ?: return
        if (!canPersonalize) return
        val generation = accountGeneration
        val namespace = repository.origin.namespace
        uiScope.launch {
            if (generation != accountGeneration || verifiedAccount != account) return@launch
            runCatching {
                withContext(Dispatchers.IO) { app.preferences.resetForumHome(namespace, account) }
            }
            if (generation == accountGeneration && verifiedAccount == account) homeError = null
        }
    }
    fun requestPicker(slot: Int) {
        requestedPickerSlot = slot.coerceIn(0, 1)
        pickerRequestId++
    }
    fun updateHome(change: (ForumHomePreferences) -> ForumHomePreferences, onApplied: () -> Unit = {}) {
        val account = verifiedAccount
        if (account == null || !canPersonalize || homeBusy) return
        val generation = accountGeneration
        val namespace = repository.origin.namespace
        homeBusy = true
        homeError = null
        uiScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    app.preferences.updateForumHome(namespace, account, change)
                }
                if (generation != accountGeneration || verifiedAccount != account) return@launch
                onApplied()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (generation == accountGeneration && verifiedAccount == account) {
                    homeError = e.message?.takeIf { it.isNotBlank() } ?: "Không lưu được lựa chọn."
                }
            } finally {
                if (generation == accountGeneration && verifiedAccount == account) homeBusy = false
            }
        }
    }
    var sectionDirection by remember(repository, accountGeneration) { mutableIntStateOf(0) }
    fun selectRoot(section: String, latestPage: Int? = null, inboxTab: String? = null, reset: Boolean = false,
        animate: Boolean = true) {
        val wasPushed = nav.currentBackStackEntry?.destination?.route != "forums"
        val order = destinations.flatMap { if (it.isHome) listOf(it.key, LATEST_SECTION_KEY) else listOf(it.key) }
        sectionDirection = if (animate && !wasPushed && activeSection in order && section in order)
            order.indexOf(section).compareTo(order.indexOf(activeSection)) else 0
        if (activeSection != section) {
            // Switching root sections is forward navigation: drop the snapshot for the
            // section being left so returning to it revalidates; Back from a thread keeps it.
            val rootEntry = nav.currentBackStackEntry?.takeIf { it.destination.route == "forums" }
            if (rootEntry != null) {
                val leavingId = activeSection.takeIf { it.startsWith(BOARD_SECTION_PREFIX) }
                    ?.removePrefix(BOARD_SECTION_PREFIX)?.toLongOrNull()
                val leavingKind = when {
                    activeSection == LATEST_SECTION_KEY -> ForumMode.LATEST
                    leavingId != null -> ForumMode.FORUM
                    else -> ForumMode.TREE
                }
                app.forumSnapshots.remove(
                    ForumSnapshotStore.key(
                        repository.origin.namespace,
                        accountGeneration.toLong(),
                        rootEntry.id,
                        activeSection,
                        leavingKind,
                        leavingId
                    )
                )
            }
        }
        if (wasPushed) nav.popBackStack("forums", false)
        if (activeSection != section || wasPushed) paneGeneration++
        if (reset && activeSection == section && !wasPushed) {
            when {
                section == LATEST_SECTION_KEY -> latestReset++
                section == INBOX_SECTION_KEY -> inboxReset++
                section == FORUMS_SECTION_KEY -> forumsReset++
                section.startsWith(BOARD_SECTION_PREFIX) ->
                    boardResets = boardResets + (section to ((boardResets[section] ?: 0L) + 1L))
            }
        }
        activeSection = section
        if (latestPage != null) { requestedLatestPage = latestPage; latestRequestId = ++rootRequestId }
        if (inboxTab != null) { requestedInboxTab = inboxTab; inboxRequestId = ++rootRequestId }
    }
    fun openRoute(route: TuiVozRoute) {
        when (route) {
            is TuiVozRoute.Thread -> if (route.id == 0L) nav.navigate("post/${route.postId}") else nav.navigate("thread/${route.id}?page=${route.page}&post=${route.postId ?: 0}")
            is TuiVozRoute.Forum -> openPushedForum(route.id, route.page)
            TuiVozRoute.Forums -> selectRoot(FORUMS_SECTION_KEY, reset = true)
            is TuiVozRoute.New -> selectRoot(LATEST_SECTION_KEY, latestPage = route.page)
            TuiVozRoute.Conversations -> selectRoot(INBOX_SECTION_KEY, inboxTab = "conversations")
            is TuiVozRoute.Compose -> nav.navigate("compose/${route.kind}/${route.destination ?: "new"}")
            is TuiVozRoute.Conversation -> nav.navigate("conversation/${route.id}")
            is TuiVozRoute.ProfilePost -> nav.navigate("profilePost/${route.id}")
            is TuiVozRoute.Personal -> nav.navigate(route.kind)
            is TuiVozRoute.Profile -> nav.navigate("profile/${route.id}")
            is TuiVozRoute.Search -> nav.navigate("search")
            is TuiVozRoute.Inbox -> selectRoot(INBOX_SECTION_KEY, inboxTab = "alerts")
        }
    }
    LaunchedEffect(nav, shared) {
        if (shared != null) {
            // A share deferred by setup can already exist when the NavHost is first composed.
            if (nav.currentBackStackEntry == null) nav.currentBackStackEntryFlow.first()
            if (shared.route != null) openRoute(shared.route)
            else if (shared.text.isNotBlank()) {
                nav.navigate("compose/new/new")
                nav.currentBackStackEntry?.savedStateHandle?.set("prefill", shared.text)
            }
            onShareHandled()
        }
    }
    TuiVozTheme(preferences.settings, preferencesReady = observedPreferences != null) {
      if (current?.id == authInitiator) recovery()
      val linkPreviews = if (canPersonalize && observedPreferences != null) {
          remember(repository, accountGeneration, personalAccount, preferences.filters) {
              ThreadLinkPreviews(repository, preferences.filters)
          }
      } else null
      CompositionLocalProvider(
          LocalEndpointRepository provides repository,
          LocalThreadLinkPreviews provides linkPreviews,
          LocalReadingHistory provides readingHistory,
          LocalMediaPreferencesReady provides (observedPreferences != null),
          LocalOpenMember provides remember(nav) { { id: Long -> nav.navigate("profile/$id") } }
      ) {
      val palette = LocalForumPalette.current
      val motion = LocalForumMotion.current
      val motionScope = repository to accountGeneration
      var settledMotionScope by remember { mutableStateOf<Pair<TuiVozRepository, Int>?>(null) }
      LaunchedEffect(motionScope) {
          withFrameNanos { }
          settledMotionScope = motionScope
      }
      val navigationMotion by rememberUpdatedState(if (settledMotionScope == motionScope) motion else ForumMotion.Off)
       val imeVisible = WindowInsets.isImeVisible
       val sectionReset = when {
           activeSection == LATEST_SECTION_KEY -> latestReset
           activeSection == INBOX_SECTION_KEY -> inboxReset
           activeSection == FORUMS_SECTION_KEY -> forumsReset
           else -> boardResets[activeSection] ?: 0L
       }
       BoxWithConstraints(Modifier.fillMaxSize()) {
      val wideWindow = AdaptiveLayoutPolicy.usesNavigationRail(maxWidth.value)
      BoxWithConstraints(Modifier.fillMaxSize().background(palette.canvas)
           .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
        var activeBarColors by remember { mutableStateOf<Pair<Color, Color>?>(null) }
        ForumSystemBarIcons(activeBarColors?.first ?: palette.header, activeBarColors?.second ?: palette.canvas)
        val availableWidth = maxWidth
        val showLatestGear = availableWidth >= 360.dp
        val currentSectionKey = "$accountGeneration:$activeSection"
        SideEffect {
            if (currentSectionKey !in knownSectionKeys) {
                knownSectionKeys = knownSectionKeys + currentSectionKey
            }
        }
        LaunchedEffect(accountGeneration, slotsReady, resolvedSlots, activeSection) {
            val valid = buildSet {
                add("$accountGeneration:$FORUMS_SECTION_KEY")
                add("$accountGeneration:$LATEST_SECTION_KEY")
                add("$accountGeneration:$INBOX_SECTION_KEY")
                resolvedSlots.forEach { slot ->
                    slot.forumId?.let { add("$accountGeneration:${boardSectionKey(it)}") }
                }
                add(currentSectionKey)
            }
            val obsolete = (knownSectionKeys - valid).filter { slotsReady || !it.startsWith("$accountGeneration:") }
            obsolete.forEach(sectionState::removeState)
            if (obsolete.isNotEmpty()) knownSectionKeys = knownSectionKeys - obsolete
        }
        LaunchedEffect(slotsReady, resolvedSlots, activeSection) {
            if (!slotsReady) return@LaunchedEffect
            if (!activeSection.startsWith(BOARD_SECTION_PREFIX)) return@LaunchedEffect
            val id = activeSection.removePrefix(BOARD_SECTION_PREFIX).toLongOrNull()
            if (resolvedSlots.none { it.resolved && it.forumId == id }) {
                selectRoot(FORUMS_SECTION_KEY, animate = false)
            }
        }
        fun selectedFor(section: String) = destinations.firstOrNull { destination ->
            destination.key == section ||
                (destination.isHome && section == LATEST_SECTION_KEY)
        } ?: destinations.firstOrNull { it.isHome } ?: destinations.first()
        val selectedDestination = selectedFor(activeSection)
        val selectDestination: (ForumDestination) -> Unit = { destination ->
            when {
                destination.loading || destination.unavailable -> {
                    if (activeSection != FORUMS_SECTION_KEY ||
                        nav.currentBackStackEntry?.destination?.route != FORUMS_SECTION_KEY) {
                        selectRoot(FORUMS_SECTION_KEY)
                    }
                    requestPicker(destination.slot ?: 0)
                }
                destination.isHome -> selectRoot(FORUMS_SECTION_KEY, reset = true)
                destination.isInbox -> selectRoot(INBOX_SECTION_KEY, reset = true)
                else -> selectRoot(destination.key, reset = true)
            }
        }
        val railTopInsets = forumTopInsets(confirmedFullscreen, false)
        val phoneProgress = key(motionScope, accountChanging) {
            if (wideWindow || accountChanging || !navigationMotion.standard) emptyMap()
            else destinations.associate { destination ->
                destination.key to key(destination.key) {
                    androidx.compose.animation.core.animateFloatAsState(
                        if (destination == selectedDestination) 1f else 0f,
                        vn.tuivoz.app.ui.theme.glyphSpring, label = "Phone selection")
                }
            }
        }
        @Composable fun Destinations(wide: Boolean, moving: Boolean = false, section: String = activeSection, passive: Boolean = false) {
            val selectedDestination = selectedFor(section)
            val select: (ForumDestination) -> Unit = { destination ->
                if (!passive) selectDestination(destination)
            }
            key(motionScope, accountChanging) {
                CompositionLocalProvider(LocalForumMotion provides
                    if (accountChanging || passive) ForumMotion.Off else navigationMotion) {
                    ForumDestinationNavigation(destinations, selectedDestination, select, wide,
                        modifier = if (wide) Modifier.avoidForumCutout()
                            .windowInsetsPadding(railTopInsets.only(WindowInsetsSides.Top)) else Modifier,
                        unreadCount = unreadAlerts + unreadConversations, moving = moving,
                        selectionProgress = if (passive) emptyMap() else phoneProgress)
                }
            }
        }

        @Composable fun EntryFrame(entry: NavBackStackEntry, renderedSection: String = activeSection,
            passive: Boolean = false, bodyMotion: Modifier = Modifier, content: @Composable () -> Unit) {
            val route = entry.destination.route
            val isCurrent = !passive && current?.id == entry.id
            val lifecycle by entry.lifecycle.currentStateAsState()
            val active = isCurrent && lifecycle == Lifecycle.State.RESUMED
            val entryGeneration = remember(entry) { accountGeneration }
            val section = renderedSection
            val reader = route == "thread/{id}?page={page}&post={post}" || route == "post/{id}"
            val composing = route == "compose/{kind}/{destination}"
            val showNavigation = !composing && !imeVisible
            val root = route == FORUMS_SECTION_KEY
            val rootHeader = showNavigation && root && !section.startsWith(BOARD_SECTION_PREFIX)
            val pushedForum = route == "forum/{id}?page={page}"
            val linkedNavigation = root || pushedForum
            val renderedReset = when (section) {
                LATEST_SECTION_KEY -> latestReset
                INBOX_SECTION_KEY -> inboxReset
                FORUMS_SECTION_KEY -> forumsReset
                else -> boardResets[section] ?: 0L
            }
            var split by remember(entry, if (root) section else null) { mutableStateOf(false) }
            val headerState = rememberForumHeader(entry.id, if (root) section else null,
                accountGeneration, if (root) renderedReset else 0L,
                if (root && section == activeSection) rootRequestId else 0L,
                pinned = !preferences.settings.autoHideTopBar || split)
            var headerVisible by rememberSaveable(entry.id) { mutableStateOf(true) }
            val statusBackground = if (root && showNavigation && headerState.visible ||
                !root && !composing && headerVisible) palette.header else palette.canvas
            val bottomBackground = if (showNavigation && !reader && !wideWindow &&
                (!linkedNavigation || headerState.visible)) palette.content else palette.canvas
            SideEffect { if (isCurrent) activeBarColors = statusBackground to bottomBackground }
            val drawsBesideCutout = confirmedFullscreen &&
                (reader || pushedForum || root && section != INBOX_SECTION_KEY)
            val topInsets = forumTopInsets(confirmedFullscreen, drawsBesideCutout)
            val interaction = if (isCurrent) Modifier else Modifier.inactiveLayer()
            Box(Modifier.fillMaxSize().then(interaction).observeHeaderFocus(headerState)
                .background(statusBackground).windowInsetsPadding(topInsets.only(WindowInsetsSides.Top))) {
              if (isCurrent || entryGeneration == accountGeneration) {
                CompositionLocalProvider(
                    LocalEntryActive provides active,
                    LocalReaderHandoff provides remember(entry, active) { { history ->
                        if (active && nav.currentBackStackEntry == entry) {
                            nav.navigate("thread/${history.current.thread}?page=${history.current.page}&post=0")
                            nav.currentBackStackEntry?.savedStateHandle?.set("readerHandoff",
                                androidx.core.os.bundleOf("positions" to history.encode()))
                        }
                    } },
                    LocalOpenPost provides remember(entry, active) { { id -> if (active && id > 0) pushFrom(entry, "post/$id") } },
                    LocalOpenRoute provides { route ->
                        if (active && nav.currentBackStackEntry == entry) openRoute(route)
                    },
                    LocalPostLink provides remember(entry, active) { { id, thread, page ->
                        if (active) pushFrom(entry, if (thread > 0) "thread/$thread?page=$page&post=$id" else "post/$id")
                    } },
                    LocalEntryIsCurrent provides isCurrent,
                    LocalEntryChrome provides EntryChrome(headerState, { split = it }, { headerVisible = it }),
                    LocalForumMotion provides if (passive) ForumMotion.Off else navigationMotion
                ) {
                  Scaffold(
            containerColor = palette.canvas,
            contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom),
            topBar = {
            if (rootHeader || (showNavigation && !reader && banners.isNotEmpty())) Column {
                if (rootHeader) CollapsibleForumHeader(headerState) { ForumTopBar(
                    title = when (section) {
                        FORUMS_SECTION_KEY -> "TuiVoz"
                        LATEST_SECTION_KEY -> "Bài mới"
                        INBOX_SECTION_KEY -> "Hộp thư"
                        else -> selectedFor(section).title
                    },
                    onUp = if (section == LATEST_SECTION_KEY) ({ if (active) selectRoot(FORUMS_SECTION_KEY) }) else null,
                    onSearch = { if (active) nav.navigate("search") { launchSingleTop = true } },
                    onAccount = { if (active) nav.navigate("account") { launchSingleTop = true } },
                    onSettings = if (section != LATEST_SECTION_KEY || showLatestGear) ({
                        if (active) nav.navigate("settings") { launchSingleTop = true }
                    }) else null,
                    gutter = if (wideWindow) 16.dp else 12.dp,
                    showMark = section == FORUMS_SECTION_KEY && !wideWindow,
                    actions = {
                        if (active && section == LATEST_SECTION_KEY && wideWindow) {
                            ForumIconButton("Làm mới danh sách", Icons.Default.Refresh) { latestRefresh++ }
                        }
                    }
                ) }
                 if (isCurrent && showNavigation && !reader && banners.isNotEmpty()) Box(Modifier.avoidForumCutout()) {
                     UnreadQueue(banners) { nav.navigate(it) }
                 }
            }
        }, bottomBar = {
             if (!wideWindow && showNavigation && !reader) {
                 if (linkedNavigation) {
                     Box(Modifier.background(bottomBackground)
                         .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))) {
                         ForumBarSlot(headerState, bottom = true) {
                             Destinations(wide = false, moving = true, section = section, passive = passive)
                         }
                     }
                 } else Destinations(wide = false, section = section, passive = passive)
             }
                   }) { padding ->
                        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).then(bodyMotion)) {
                           vn.tuivoz.app.ui.components.ExternalLinkHost(repository,
                               remember(entry, section, accountGeneration, activation) { Any() }, content)
                       }
                  }
                }
              } else Box(Modifier.fillMaxSize().background(palette.canvas))
            }
        }
        @Composable fun ReaderEntry(entry: NavBackStackEntry, postOnly: Boolean) {
            val id = entry.arguments?.getLong("id") ?: 0L
            val thread = if (postOnly) 0L else id
            val post = if (postOnly) id else entry.arguments?.getLong("post") ?: 0L
            val page = entry.arguments?.getInt("page") ?: 0
            val transfer = remember(entry) { entry.savedStateHandle.get<android.os.Bundle>("readerHandoff")?.getLongArray("positions") }
            val readerState = rememberReaderNavigation(if (post > 0) 0 else thread, page, transfer)
            if (LocalEntryActive.current && transfer != null) SideEffect {
                entry.savedStateHandle.remove<android.os.Bundle>("readerHandoff")
            }
            CompositionLocalProvider(LocalReaderNavigation provides readerState) {
                ThreadDetailScreen(repository, thread, initialPage = page, selectedPost = post, onReply = reply(entry),
                    onThreadDeleted = { nav.popBackStack() }, onUp = { nav.popBackStack() },
                    replyResult = resultFor(entry), consumeReply = { entry.savedStateHandle["replyResult"] = null },
                    onHeaderVisible = LocalEntryChrome.current.onHeaderVisible, phoneChrome = !wideWindow)
            }
        }
        fun NavGraphBuilder.framed(
            route: String,
            arguments: List<NamedNavArgument> = emptyList(),
            content: @Composable (NavBackStackEntry) -> Unit
        ) {
            composable(route, arguments) { entry ->
                EntryFrame(entry) { content(entry) }
            }
        }
        Row(Modifier.fillMaxSize()) {
            if (wideWindow && !imeVisible && current?.destination?.route != "compose/{kind}/{destination}") {
                Destinations(wide = true)
            }
            NavHost(
                navController = nav, startDestination = "forums", modifier = Modifier.weight(1f).fillMaxHeight().clipToBounds(),
                enterTransition = { navigationMotion.enter(this, vertical = targetState.destination.route == "compose/{kind}/{destination}") },
                exitTransition = { navigationMotion.exit(this) },
                popEnterTransition = { navigationMotion.enter(this, pop = true) },
                popExitTransition = { navigationMotion.exit(this, pop = true, vertical = initialState.destination.route == "compose/{kind}/{destination}") }
            ) {
                 composable("forums") { entry ->
                   CompositionLocalProvider(LocalForumMotion provides navigationMotion) {
                    val lifecycle by entry.lifecycle.currentStateAsState()
                    val currentRoot = current == entry && lifecycle == Lifecycle.State.RESUMED
                    val feedback = Modifier.detailChangeMotion(currentSectionKey, rootTravel, sectionDirection, ROOT_DURATION_MS)
                    val source = activeSection
                    val preview = rememberBackPreview(listOf(entry, repository, accountGeneration, source, availableWidth, paneGeneration),
                        currentRoot && source != FORUMS_SECTION_KEY && !accountChanging) { previewed ->
                        if (nav.currentBackStackEntry == entry && activeSection == source)
                            selectRoot(FORUMS_SECTION_KEY, animate = !previewed)
                    }
                    @Composable fun Section(section: String, passive: Boolean) {
                        val chrome = LocalEntryChrome.current
                        when {
                            section == INBOX_SECTION_KEY -> AdaptiveDestination(repository, "alerts", accountKey = accountGeneration.toLong(),
                                alertReads = alertReads, inboxActive = {
                                    !passive && activeSection == INBOX_SECTION_KEY && nav.currentBackStackEntry == entry &&
                                        !accountChanging && !loginBusy && !repository.api.retired
                                },
                                viewerId = activeAccount?.takeIf { it > 0 },
                                sectionKey = INBOX_SECTION_KEY, tabRequestId = inboxRequestId, requestedTab = requestedInboxTab,
                                onRequestApplied = { if (it == inboxRequestId) requestedInboxTab = null }, resetSignal = inboxReset,
                                paneResetGeneration = paneGeneration, onRead = { accountRevision++ }, onReply = reply(entry),
                                replyResult = resultFor(entry), consumeReply = { entry.savedStateHandle["replyResult"] = null },
                                rootHeader = chrome.header,
                                onSplitChanged = chrome.onSplitChanged,
                                navigate = { pushFrom(entry, it) }, phoneChrome = !wideWindow)
                            else -> {
                                val boardId = if (section.startsWith(BOARD_SECTION_PREFIX))
                                    section.removePrefix(BOARD_SECTION_PREFIX).toLongOrNull() else null
                                val isLatest = section == LATEST_SECTION_KEY
                                ForumScreen(repository,
                                    forumId = boardId,
                                    onUp = if (boardId != null) ({ selectRoot(FORUMS_SECTION_KEY) }) else null,
                                    listKind = when {
                                        isLatest -> ForumMode.LATEST
                                        boardId != null -> ForumMode.FORUM
                                        else -> ForumMode.TREE
                                    },
                                    accountKey = accountGeneration.toLong(), sectionKey = section,
                                    retentionKey = entry.id.takeUnless { passive },
                                    pageRequestId = if (isLatest) latestRequestId else 0,
                                    requestedPage = if (isLatest) requestedLatestPage else null,
                                    onRequestApplied = { if (isLatest && it == latestRequestId) requestedLatestPage = null },
                                    resetSignal = if (passive) forumsReset else sectionReset,
                                    paneResetGeneration = if (boardId != null) accountGeneration else paneGeneration,
                                    rootHeader = chrome.header,
                                    onSplitChanged = chrome.onSplitChanged,
                                    onHeaderVisible = chrome.onHeaderVisible,
                                    refreshRequest = latestRefresh,
                                    onNewPost = if (canPersonalize && personalAccount != null && personalAccount > 0 &&
                                        personalAccount == activeAccount && !repository.api.retired) ({
                                        if (!passive && entry.lifecycle.currentState == Lifecycle.State.RESUMED &&
                                            !loginBusy && !accountChanging && personalAccount == activeAccount && !repository.api.retired)
                                            pushFrom(entry, "compose/new/new")
                                    }) else null,
                                    onOpenThread = { pushFrom(entry, "thread/$it") },
                                    onOpenThreadPage = { id, page -> pushFrom(entry, "thread/$id?page=$page&post=0") },
                                    onForum = { id -> pushForumFrom(entry, id, 1) },
                                    onCompose = { id -> pushFrom(entry, "compose/thread/$id") },
                                    onReply = reply(entry),
                                    replyResult = if (passive) null else resultFor(entry), consumeReply = { entry.savedStateHandle["replyResult"] = null },
                                    directory = directory, onRetryDirectory = { directoryRequest++ },
                                    forumHomeState = forumHomeState,
                                    homeEditable = canPersonalize,
                                    homeBusy = homeBusy,
                                    homeErrorMessage = homeError,
                                    onUpdateForumHome = { change, done -> updateHome(change, done) },
                                    onResetForumHomeCorrupt = ::resetCorruptHome,
                                    onOpenLatest = { selectRoot(LATEST_SECTION_KEY) },
                                    onOpenSearch = { nav.navigate("search") { launchSingleTop = true } },
                                    onOpenAccount = { nav.navigate("account") { launchSingleTop = true } },
                                    onOpenSettings = { nav.navigate("settings") { launchSingleTop = true } },
                                    railChrome = wideWindow,
                                    pickerRequestId = if (passive) 0L else pickerRequestId,
                                    requestedPickerSlot = requestedPickerSlot.takeUnless { passive },
                                    onPickerRequestApplied = { if (it == pickerRequestId) requestedPickerSlot = null }
                                )
                            }
                        }
                    }
                    BackLayers(preview, source, FORUMS_SECTION_KEY, Modifier.fillMaxSize()) { section, passive ->
                        sectionState.SaveableStateProvider("$accountGeneration:$section") {
                            EntryFrame(entry, renderedSection = section, passive = passive,
                                bodyMotion = if (passive) Modifier else feedback) {
                                Section(section, passive)
                            }
                        }
                    }
                   }
                }
                 framed("forum/{id}?page={page}", arguments = listOf(navArgument("id") { type = NavType.LongType }, navArgument("page") { type = NavType.IntType; defaultValue = 1 })) { entry ->
                      val chrome = LocalEntryChrome.current
                      CurrentAccount(entry) {
                         val pushedId = entry.arguments?.getLong("id")
                         ForumScreen(repository, forumId = pushedId, initialPage = entry.arguments?.getInt("page") ?: 1,
                             onOpenThread = { pushFrom(entry, "thread/$it") },
                             onOpenThreadPage = { id, page -> pushFrom(entry, "thread/$id?page=$page&post=0") },
                              onUp = { nav.popBackStack() },
                              onForum = { id -> pushForumFrom(entry, id, 1) },
                             onCompose = { pushFrom(entry, "compose/thread/$it") }, onReply = reply(entry),
                             replyResult = resultFor(entry), consumeReply = { entry.savedStateHandle["replyResult"] = null },
                              accountKey = accountGeneration.toLong(), sectionKey = pushedId?.let { boardSectionKey(it) } ?: "forum",
                              retentionKey = entry.id,
                              rootHeader = chrome.header,
                              onSplitChanged = chrome.onSplitChanged,
                              onHeaderVisible = chrome.onHeaderVisible,
                              directory = directory, onRetryDirectory = { directoryRequest++ },
                              forumHomeState = forumHomeState,
                              homeEditable = canPersonalize,
                              homeBusy = homeBusy,
                              homeErrorMessage = homeError,
                              onUpdateForumHome = { change, done -> updateHome(change, done) },
                              onResetForumHomeCorrupt = ::resetCorruptHome,
                              onOpenLatest = { selectRoot(LATEST_SECTION_KEY) },
                              onOpenSearch = { nav.navigate("search") { launchSingleTop = true } },
                              onOpenAccount = { nav.navigate("account") { launchSingleTop = true } },
                              onOpenSettings = { nav.navigate("settings") { launchSingleTop = true } },
                              railChrome = wideWindow)
                      }
                 }
                mapOf("search" to "search", "bookmarks" to "bookmarks", "watched" to "watched").forEach { (route, destination) ->
                    framed(route) { entry ->
                        CurrentAccount(entry) {
                            AdaptiveDestination(repository, destination, onRead = { accountRevision++ }, onReply = reply(entry),
                                replyResult = resultFor(entry), consumeReply = { entry.savedStateHandle["replyResult"] = null },
                                accountKey = accountGeneration.toLong(), viewerId = activeAccount?.takeIf { it > 0 },
                                navigate = { pushFrom(entry, it) }, onUp = { nav.popBackStack() }, phoneChrome = !wideWindow)
                        }
                    }
                }
                framed("conversation/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { entry ->
                    val id = entry.arguments?.getLong("id") ?: 0L
                     CurrentAccount(entry) {
                         ConversationScreen(repository, id, onReply = { pushFrom(entry, "compose/conversationReply/$id") },
                             onUp = { nav.popBackStack() }, onLeave = { nav.popBackStack() }, onRead = { accountRevision++ })
                     }
                }
                 framed("account") { entry -> PushedScreen(title = "Tài khoản", onUp = { nav.popBackStack() }) { AccountScreen(onSettings = { pushFrom(entry, "settings") }, onProfile = { pushFrom(entry, "profile/$it") }, onLogin = { requestLogin(false, onLogin) }, authRevision = authRevision, authBusy = authBusy,
                     authMessage = authMessage.takeIf { entry.id == authInitiator }, onRecovery = onRecovery?.takeIf { entry.id == authInitiator }?.let { open -> { requestLogin(false, open) } },
                     onFilters = { pushFrom(entry, "filters") }, onBookmarks = { pushFrom(entry, "bookmarks") }, onWatched = { pushFrom(entry, "watched") }, onAccountChanged = {
                     accountChanging = true
                     verifiedAccount = null
                     repository.updateVerifiedViewer(null)
                     homeBusy = false
                     homeError = null
                     banners.clear(); unreadAlerts = 0; unreadConversations = 0; accountRevision++
                     uiScope.launch(Dispatchers.IO) { app.clearViewerCaches(repository) }
                }) } }
                framed("settings") { SettingsScreen(onUp = { nav.popBackStack() }) }
                framed("filters") { PushedScreen(title = "Bộ lọc", onUp = { nav.popBackStack() }) { FilterEditorScreen() } }
                framed("thread/{id}?page={page}&post={post}", arguments = listOf(navArgument("id") { type = NavType.LongType }, navArgument("page") { type = NavType.IntType; defaultValue = 0 }, navArgument("post") { type = NavType.LongType; defaultValue = 0L })) { entry ->
                      CurrentAccount(entry) { ReaderEntry(entry, false) }
                }
                framed("compose/{kind}/{destination}") { entry ->
                      val handle = entry.savedStateHandle
                      val prefill by entry.savedStateHandle.getStateFlow("prefill", "").collectAsState()
                       ComposerScreen(prefill = prefill, kind = entry.arguments?.getString("kind") ?: "reply",
                           replyContext = handle.get<String>("replyTitle")?.let {
                               ThreadReplyContext(it, handle.get<Long>("replyViewer") ?: 0L, handle["replySource"])
                           },
                           onPublished = published@{ result ->
                               if (nav.currentBackStackEntry != entry || repository.api.retired ||
                                   result.activation != activation || result.thread.toString() != entry.arguments?.getString("destination") ||
                                   (verifiedAccount != null && verifiedAccount != result.viewer)) return@published
                               val previous = nav.previousBackStackEntry ?: return@published
                               val guest = handle.get<Boolean>("guestReturn") == true
                               if (!guest && (previous.id != handle.get<String>("readerId") ||
                                   activation != handle.get<String>("replyActivation") ||
                                   result.viewer != handle.get<Long>("replyViewer"))) return@published
                               val target = if (guest) {
                                   nav.popBackStack()
                                   nav.navigate("thread/${result.thread}?page=${result.location.page ?: 1}")
                                   nav.currentBackStackEntry ?: return@published
                               } else previous
                               target.savedStateHandle["replyResult"] = androidx.core.os.bundleOf(
                                   "thread" to result.thread, "viewer" to result.viewer, "activation" to activation,
                                   "page" to (result.location.page ?: 0), "post" to (result.location.post ?: 0L),
                                   "request" to result.request)
                               if (!guest) nav.popBackStack()
                           },
                           destination = entry.arguments?.getString("destination") ?: "new", authRevision = authRevision,
                           authBusy = authBusy, authMessage = authMessage.takeIf { entry.id == authInitiator },
                           onRecovery = onRecovery?.takeIf { entry.id == authInitiator }?.let { open -> { requestLogin(true, open) } },
                           onLogin = { requestLogin(true, onLogin) }, onClose = { nav.popBackStack() },
                            onPrefillConsumed = { entry.savedStateHandle["prefill"] = "" })
                }
                 framed("profile/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { entry -> PushedScreen(title = "Hồ sơ", onUp = { nav.popBackStack() }) { ProfileScreen(repository, entry.arguments?.getLong("id") ?: 0L,
                     onCompose = { kind, id -> pushFrom(entry, "compose/$kind/$id") },
                     accountKey = accountGeneration.toLong(), viewerId = activeAccount?.takeIf { it > 0 },
                     onThread = { pushFrom(entry, "thread/$it") }, onPost = { pushFrom(entry, "post/$it") },
                     onProfilePost = { pushFrom(entry, "profilePost/$it") }) } }
                framed("post/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { entry ->
                    CurrentAccount(entry) { ReaderEntry(entry, true) }
                }
                framed("alert/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { entry ->
                    PushedScreen(title = "Thông báo", onUp = { nav.popBackStack() }) {
                        AlertDestinationScreen(repository, entry.arguments?.getLong("id") ?: 0L, onPost = { forwardAlert("post/$it") }, onThread = { forwardAlert("thread/$it") }, onConversation = { forwardAlert("conversation/$it") }, alertReads = alertReads)
                    }
                }
                framed("profilePost/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { entry ->
                    val postId = entry.arguments?.getLong("id") ?: 0L
                    PushedScreen(title = "Bài hồ sơ #$postId", onUp = { nav.popBackStack() }) {
                        ProfilePostScreen(repository, postId) { nav.navigate("compose/profileComment/$it") }
                    }
                }
            }
          }
        }
      }
      }
    }
}

@Composable
internal fun forumTopInsets(confirmed: Boolean, besideCutout: Boolean,
    safe: WindowInsets = WindowInsets.safeDrawing, caption: WindowInsets = WindowInsets.captionBar,
    waterfall: WindowInsets = WindowInsets.waterfall, cutout: WindowInsets = WindowInsets.displayCutout,
    navigation: WindowInsets = WindowInsets.navigationBars): WindowInsets {
    if (!confirmed) return safe.only(WindowInsetsSides.Top)
    val protection = caption.union(waterfall).union(navigation)
    return (if (besideCutout) protection else protection.union(cutout)).only(WindowInsetsSides.Top)
}

@Composable
private fun rememberStatusBarVisibility(hide: Boolean?): Boolean {
    val view = LocalView.current
    val activity = LocalActivity.current ?: return false
    val window = activity.window
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val windowed = activity.isInMultiWindowMode || activity.isInPictureInPictureMode
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val controller = remember(window, view) { WindowCompat.getInsetsController(window, view) }
    val originalBehavior = remember(controller) { controller.systemBarsBehavior }
    var confirmed by remember(window, view, hide, windowed, configuration.orientation) { mutableStateOf(false) }
    DisposableEffect(controller, lifecycle, hide, window) {
        val statusBars = WindowInsetsCompat.Type.statusBars()
        fun applyPreference() {
            if (hide == true) {
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(statusBars)
            } else if (hide == false) {
                controller.systemBarsBehavior = originalBehavior
                controller.show(statusBars)
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) applyPreference()
        }
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) applyPreference()
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            if (hide == true) {
                controller.systemBarsBehavior = originalBehavior
                controller.show(statusBars)
            }
        }
    }
    if (hide == true && !confirmed && !windowed) {
        DisposableEffect(view, window, configuration.orientation) {
            val statusBars = WindowInsetsCompat.Type.statusBars()
            val listener = object : android.view.ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    if (view.isAttachedToWindow) {
                        val insets = ViewCompat.getRootWindowInsets(view)
                        if (insets != null && !insets.isVisible(statusBars) &&
                            insets.getInsets(statusBars).top == 0) {
                            confirmed = true
                            view.viewTreeObserver.removeOnPreDrawListener(this)
                        }
                    }
                    return true
                }
            }
            view.viewTreeObserver.addOnPreDrawListener(listener)
            onDispose { view.viewTreeObserver.removeOnPreDrawListener(listener) }
        }
    }
    return hide == true && confirmed
}

@Composable
private fun PushedScreen(title: String, onUp: () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        ForumTopBar(title = title, onUp = onUp)
        Box(Modifier.weight(1f)) { content() }
    }
}
