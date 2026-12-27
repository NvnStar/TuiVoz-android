package vn.tuivoz.app

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import androidx.room.Room
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import vn.tuivoz.app.data.filters.FilterCondition
import vn.tuivoz.app.data.filters.FilterRule
import vn.tuivoz.app.data.cache.CacheKind
import vn.tuivoz.app.data.cache.ReadCacheRepository
import vn.tuivoz.app.data.local.AppDatabase
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import vn.tuivoz.app.ui.screens.*
import vn.tuivoz.app.ui.navigation.AdaptiveDestination
import vn.tuivoz.app.ui.theme.TuiVozTheme
import vn.tuivoz.app.ui.TuiVozApp
import vn.tuivoz.app.navigation.ShareIntentParser
import vn.tuivoz.app.data.preferences.DisplayPreferences
import vn.tuivoz.app.navigation.TuiVozRoute
import vn.tuivoz.app.ui.LocalEntryActive
import vn.tuivoz.app.data.preferences.ReadThread
import vn.tuivoz.app.data.preferences.ReadingHistory
import vn.tuivoz.app.ui.components.LocalOpenRoute
import vn.tuivoz.app.ui.components.LocalOpenPost
import vn.tuivoz.app.ui.components.LocalThreadLinkPreviews
import vn.tuivoz.app.ui.components.PostContent
import vn.tuivoz.app.ui.components.ThreadLinkPreviews

@OptIn(ExperimentalTestApi::class)
class ReaderPostNavigationTest {
    @get:Rule val compose = createComposeRule()
    private fun page(thread: Int, vararg posts: Pair<Int, String>, size: Int = 10): String {
        val rows = posts.joinToString { (id, body) -> """{"post_id":$id,"username":"U$id","message":${JsonPrimitive(body)}}""" }
        return """{"thread":{"thread_id":$thread,"title":"Thread $thread"},"posts":[$rows],"pagination":{"per_page":$size,"last_page":4}}"""
    }
    private fun quote(id: Int) = "[QUOTE=\"Q$id, post: $id\"]Edited $id[/QUOTE]"
    private fun click(id: Int) {
        val node = compose.onNodeWithContentDescription("Q$id đã viết: Bài viết #$id")
        compose.waitUntil(5000) { node.isDisplayed() }
        node.performClick()
    }
    private fun await(text: String) = compose.waitUntil(5000) { compose.onNodeWithText(text, useUnmergedTree = true).isDisplayed() }

    @Test fun firstSavedPostIncludesHeading() = resumeAt(1)
    @Test fun freshOpenIncludesHeading() = resumeAt(0)
    @Test fun laterSavedPostRestores() = resumeAt(7)
    @Test fun firstUnreadOverridesLaterHistory() = resumeAt(7, unread = 1)
    @Test fun laterUnreadOverridesFirstHistory() = resumeAt(1, unread = 6)
    @Test fun explicitFirstPostStillTargetsPost() = resumeAt(0, explicit = true)

    private fun resumeAt(saved: Int, unread: Int = 0, explicit: Boolean = false) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val rows = (1..20).joinToString { """{"post_id":$it,"post_date":${100 + it},"username":"U$it","message":"Row $it"}""" }
        ForumReadFixture(postPaths = setOf("/api/v1/threads/919/mark-read")) { path ->
            when (path.substringBefore('?')) {
                "/api/v1/threads/919" -> 200 to """{"thread":{"thread_id":919,"title":"Resume title","is_unread":${unread > 0},"visitor_read_date":${99 + unread}},"posts":[$rows],"pagination":{"last_page":1}}"""
                "/api/v1/auth/status" -> 200 to """{"loggedIn":true,"me":{"user_id":7,"username":"Guest"},"accounts":[]}"""
                else -> 200 to "{}"
            }
        }.use { fixture ->
            val history = ReadingHistory(context, fixture.repository.origin.namespace, 7)
            try {
                if (saved > 0) history.record(ReadThread(919, "Resume title", "Forum", 1, saved.toLong()))
                val tester = StateRestorationTester(compose)
                lateinit var nav: ReaderNavigation
                tester.setContent {
                    nav = rememberReaderNavigation(if (explicit) 0L else 919L, if (explicit) 1 else 0)
                    CompositionLocalProvider(LocalReaderNavigation provides nav) {
                        TuiVozTheme { ThreadDetailScreen(fixture.repository, 919, selectedPost = if (explicit) 1 else 0, onReply = { _, _ -> }) }
                    }
                }
                val target = if (explicit) 1 else unread.takeIf { it > 0 } ?: saved
                await("U${target.coerceAtLeast(1)}")
                val key = if (!explicit && target <= 1) 0L else target.toLong()
                compose.runOnIdle { assertEquals(key, nav.history.current.key) }
                if (key == 0L) await("Resume title")
                compose.onNode(hasScrollToIndexAction()).performScrollToIndex(11)
                compose.waitUntil(5000) { compose.runOnIdle { nav.history.current.key == 11L } }
                tester.emulateSavedInstanceStateRestore()
                await("U11")
            } finally { history.clear() }
        }
    }

    @Test fun coldLinkToDeletedPageKeepsPage() = filteredLink(false)
    @Test fun remoteLinkToDeletedPageKeepsBack() = filteredLink(true)
    @Test fun deletedTargetUsesNextSurvivor() = filteredLink(false, 42)
    @Test fun deletedTargetUsesPreviousSurvivor() = filteredLink(false, 40)

    @Test fun localDeletedQuoteJumpsForwardAndReturnsToSource() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TuiVozApplication
        val original = runBlocking { app.preferences.backup.first().filters }
        val rule = FilterRule(action = "delete", conditions = listOf(FilterCondition("post_text", value = "Deleted")))
        val tall = "Row\n".repeat(40)
        try {
            runBlocking { app.preferences.update { it.copy(filters = listOf(rule)) } }
            ForumReadFixture { path ->
                if (path == "/api/v1/threads/9?page=1") 200 to page(9, 1 to quote(41), 40 to tall, 41 to "Deleted", 42 to tall)
                else 403 to "{}"
            }.use { fixture ->
                val nav = ReaderNavigation(ReaderHistory(ReaderPoint(9, 1)))
                compose.setContent { CompositionLocalProvider(LocalReaderNavigation provides nav) {
                    TuiVozTheme { ThreadDetailScreen(fixture.repository, 9, 1, onReply = { _, _ -> }) }
                } }
                click(41)
                await("U42")
                compose.waitUntil(5000) { compose.runOnIdle { nav.history.current.key == 42L && nav.pending == 0L } }
                compose.runOnIdle { assertEquals(0L, nav.history.current.highlight) }
                compose.onNodeWithText("Deleted", substring = true).assertDoesNotExist()
                compose.onNodeWithContentDescription("Quay lại").performClick()
                await("U1")
                assertEquals(0, fixture.requests.count { it.startsWith("/api/v1/posts/") })
                assertEquals(1, fixture.requests.count { it.startsWith("/api/v1/threads/9?") })
            }
        } finally { runBlocking { app.preferences.update { it.copy(filters = original) } } }
    }

    private fun filteredLink(remote: Boolean, survivor: Int? = null) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TuiVozApplication
        val original = runBlocking { app.preferences.backup.first().filters }
        val rule = FilterRule(action = "delete", conditions = listOf(FilterCondition("post_text", value = "Deleted")))
        val destination = "/api/v1/threads/9?page=1"
        val rows = (40..42).map { it to if (it == survivor) "Survivor $it" else "Deleted $it" }
        try {
            runBlocking { app.preferences.update { it.copy(filters = listOf(rule)) } }
            ForumReadFixture { path -> when (path) {
                "/api/v1/threads/8?page=1" -> 200 to page(8, 1 to quote(41))
                "/api/v1/posts/41" -> 200 to """{"post":{"thread_id":9,"post_id":41,"position":1}}"""
                destination -> 200 to page(9, *rows.toTypedArray())
                else -> 403 to "{}"
            } }.use { fixture ->
                val nav = ReaderNavigation(ReaderHistory(ReaderPoint(if (remote) 8 else 0, 1)))
                compose.setContent { CompositionLocalProvider(LocalReaderNavigation provides nav) {
                    TuiVozTheme { ThreadDetailScreen(fixture.repository, if (remote) 8 else 9, 1,
                        selectedPost = if (remote) 0 else 41, onReply = { _, _ -> }) }
                } }
                if (remote) click(41)
                val expected = survivor?.let { "Survivor $it" } ?: "Bộ lọc đã loại bỏ tất cả nội dung trên trang này."
                val message = compose.onNodeWithText(expected, substring = true)
                compose.waitUntil(8000) { message.isDisplayed() || compose.onNodeWithText("Không mở được bài viết.").isDisplayed() }
                compose.onNodeWithText("Không mở được bài viết.").assertDoesNotExist()
                message.assertIsDisplayed()
                compose.onNodeWithText("Deleted", substring = true).assertDoesNotExist()
                compose.runOnIdle {
                    assertEquals(0L, nav.history.current.highlight)
                    if (survivor == null) assertEquals(ReaderPoint(9, 1), nav.history.current)
                    assertNull(nav.retry)
                }
                if (remote) {
                    compose.onNodeWithContentDescription("Quay lại").performClick()
                    await("U1")
                }
                assertEquals(1, fixture.requests.count { it == destination })
            }
        } finally { runBlocking { app.preferences.update { it.copy(filters = original) } } }
    }

    @Test fun incomingVozThreadAndEmbeddedLinksStayOnTheActiveRepository() {
        ForumReadFixture { path -> when (path) {
            "/api/v1/auth/status" -> 200 to """{"loggedIn":false,"me":null,"accounts":[]}"""
            "/api/v1/threads/8?page=2" -> 200 to page(8, 11 to "[URL=https://voz.vn/threads/other.9/page-3/]Next thread[/URL]")
            "/api/v1/threads/9?page=3" -> 200 to page(9, 21 to "https://voz.vn/posts/41/")
            "/api/v1/posts/41" -> 200 to """{"post":{"thread_id":10,"post_id":41,"position":0}}"""
            "/api/v1/threads/10?page=1" -> 200 to page(10, 41 to "Destination")
            else -> 200 to "{}"
        } }.use { fixture ->
            val view = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://voz.vn/t/original.8/page-2/"))
            val shared = checkNotNull(ShareIntentParser.parse(view, fixture.repository.origin))
            compose.setContent { TuiVozApp(shared, repositoryOverride = fixture.repository) }
            for (label in listOf("Next thread", "https://voz.vn/posts/41/")) {
                await(label)
                compose.onNodeWithText(label).performTouchInput { click() }
            }
            await("Destination")
            assertEquals(1, fixture.requests.count { it == "/api/v1/posts/41" })
            compose.onNodeWithContentDescription("Quay lại").performClick()
            await("https://voz.vn/posts/41/")
        }
    }

    @Test fun vozEmbedJumpsToLinkedPostAndBackToSource() {
        val link = "https://voz.vn/t/khoe-tu-dung-mini-media-server-kiem-nas-tai-nha-phuc-vu-ca-nhan.1295076/post-44257995"
        val embed = """[EMBED content="post-44257995"]$link[/EMBED]"""
        ForumReadFixture { path -> when (path) {
            "/api/v1/threads/1310451?page=1" -> 200 to page(1310451, 44770551 to embed)
            "/api/v1/threads/1295076?page=1" -> 200 to page(1295076, 44257980 to "First post")
            "/api/v1/posts/44257995" -> 200 to """{"post":{"thread_id":1295076,"post_id":44257995,"position":10,
                "username":"Minh","message":"[quote]Bỏ qua[/quote]Máy chủ tại nhà[spoiler]Ẩn[/spoiler]",
                "Thread":{"thread_id":1295076,"title":"Tự dựng NAS","Forum":{"title":"Phần cứng"}}}}"""
            "/api/v1/threads/1295076?page=2" -> 200 to page(1295076, 44257995 to "Linked post")
            else -> 200 to "{}"
        } }.use { fixture ->
            val previews = ThreadLinkPreviews(fixture.repository, emptyList())
            compose.setContent {
                CompositionLocalProvider(LocalEndpointRepository provides fixture.repository, LocalThreadLinkPreviews provides previews) {
                    TuiVozTheme(DisplayPreferences(dataSaving = "off")) {
                        ThreadDetailScreen(fixture.repository, 1310451, initialPage = 1, onReply = { _, _ -> })
                    }
                }
            }
            await("Tự dựng NAS")
            val card = compose.onNode(hasText("Tự dựng NAS") and hasText("Minh · Phần cứng") and
                hasText("Máy chủ tại nhà") and hasClickAction())
            assertFalse(fixture.requests.any { it.startsWith("/api/v1/threads/1295076") })
            card.performClick()
            await("Linked post")
            compose.onNodeWithContentDescription("Quay lại").performClick()
            await("Tự dựng NAS")
            assertEquals(1, fixture.requests.count { it == "/api/v1/posts/44257995" })
            assertFalse(fixture.requests.contains("/api/v1/threads/1295076?page=1"))
        }
    }

    @Test fun threadPreviewWaitsForActiveReaderAndDataAllowanceAndKeepsDestinationPage() {
        ForumReadFixture { path -> when (path) {
            "/api/v1/threads/43/meta" -> 200 to """{"thread":{"thread_id":43,"title":"Cách chọn ổ cứng",
                "username":"Lan","Forum":{"title":"Phần cứng"}}}"""
            else -> 403 to "{}"
        } }.use { fixture ->
            val active = mutableStateOf(false)
            val saving = mutableStateOf("on")
            val previews = ThreadLinkPreviews(fixture.repository, emptyList())
            val opened = mutableListOf<TuiVozRoute>()
            compose.setContent {
                CompositionLocalProvider(LocalEndpointRepository provides fixture.repository, LocalThreadLinkPreviews provides previews,
                    LocalEntryActive provides active.value, LocalOpenRoute provides { opened.add(it) }) {
                    TuiVozTheme(DisplayPreferences(dataSaving = saving.value, appearance = "dark", color = "catppuccin_mocha", uiSize = 200)) {
                        Box(Modifier.requiredWidth(300.dp)) {
                            PostContent("[EMBED content=\"thread-43\"]https://voz.vn/t/abc.43/page-3/[/EMBED]")
                        }
                    }
                }
            }
            await("Mở chủ đề #43")
            compose.mainClock.advanceTimeBy(500)
            compose.runOnIdle { active.value = true }
            compose.mainClock.advanceTimeBy(500)
            compose.runOnIdle {
                assertFalse(fixture.requests.any { it.endsWith("/meta") })
                saving.value = "off"
            }
            await("Cách chọn ổ cứng")
            compose.onNode(hasText("Cách chọn ổ cứng") and hasText("Lan · Phần cứng") and hasClickAction())
                .assertHeightIsAtLeast(48.dp).performClick()
            compose.runOnIdle {
                assertEquals(listOf(TuiVozRoute.Thread(43, 3)), opened)
                assertEquals(1, fixture.requests.count { it == "/api/v1/threads/43/meta" })
            }
        }
    }

    @Test fun inaccessiblePostRetainsNativeButtonAndNoPreviewLeaksAcrossViewers() {
        ForumReadFixture { path -> when (path) {
            "/api/v1/posts/72" -> 403 to "{}"
            "/api/v1/threads/43/meta" -> 200 to """{"thread":{"thread_id":43,"title":"Guest preview"}}"""
            else -> 200 to "{}"
        } }.use { fixture ->
            val previews = ThreadLinkPreviews(fixture.repository, emptyList())
            val opened = mutableListOf<Long>()
            compose.setContent {
                CompositionLocalProvider(LocalEndpointRepository provides fixture.repository, LocalThreadLinkPreviews provides previews,
                    LocalOpenPost provides { opened.add(it) }) {
                    TuiVozTheme(DisplayPreferences(dataSaving = "off")) {
                        PostContent("[EMBED]https://voz.vn/p/72[/EMBED][EMBED]https://voz.vn/t/43[/EMBED]")
                    }
                }
            }
            await("Guest preview")
            compose.waitUntil(5000) { fixture.requests.contains("/api/v1/posts/72") }
            compose.onNodeWithText("Mở bài viết #72").performClick()
            compose.runOnIdle {
                assertEquals(listOf(72L), opened)
                assertNotNull(previews.cached(TuiVozRoute.Thread(43)))
                fixture.repository.updateVerifiedViewer(42)
                assertNull(previews.cached(TuiVozRoute.Thread(43)))
            }
        }
    }

    @Test fun coldReaderKeepsHeaderAndRetryBounds() = checkColdReader(320)
    @Test fun wideColdReaderCapsPlaceholderAndRetry() = checkColdReader(920)

    private fun checkColdReader(width: Int) {
        val release = java.util.concurrent.CountDownLatch(1)
        val calls = java.util.concurrent.atomic.AtomicInteger()
        ForumReadFixture { path -> when (path.substringBefore('?')) {
            "/api/v1/posts/31" -> if (calls.incrementAndGet() == 1) {
                release.await(10, java.util.concurrent.TimeUnit.SECONDS)
                500 to "{}"
            } else 200 to """{"post":{"thread_id":8,"post_id":31,"position":0}}"""
            "/api/v1/threads/8" -> 200 to page(8, 31 to "Ready")
            else -> 200 to "{}"
        } }.use { fixture ->
            compose.setContent {
                TuiVozTheme {
                    Box(Modifier.requiredWidth(width.dp)) {
                        ThreadDetailScreen(fixture.repository, 0, selectedPost = 31, onReply = { _, _ -> })
                    }
                }
            }
            fun heading() = compose.onNodeWithText("Chủ đề").assert(SemanticsMatcher.keyIsDefined(
                androidx.compose.ui.semantics.SemanticsProperties.Heading)).getUnclippedBoundsInRoot()
            val start = try {
                compose.waitUntil(5000) { calls.get() == 1 }
                compose.onAllNodesWithContentDescription("Đang tải…", useUnmergedTree = true).assertCountEquals(1)
                compose.onNodeWithContentDescription("Đang tải…").assertWidthIsEqualTo(minOf(width, 840).dp)
                heading()
            } finally { release.countDown() }
            compose.waitUntil(5000) { compose.onAllNodesWithText("Thử lại").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(start, heading())
            compose.onNodeWithText("Thử lại").assertIsEnabled().performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Ready", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            assertEquals(start.left, heading().left)
            assertEquals(start.bottom - start.top, heading().bottom - heading().top)
            compose.onNodeWithContentDescription("Quay lại").assertHasClickAction()
            assertEquals(2, calls.get())
        }
    }

    @Test fun splitRequestCancelsPendingJumpAndAcknowledgesOnce() {
        val nav = ReaderNavigation(ReaderHistory(ReaderPoint(6, 1)))
        val request = mutableLongStateOf(0)
        val applied = mutableListOf<Long>()
        lateinit var scope: kotlinx.coroutines.CoroutineScope
        ForumReadFixture { path -> when (path) {
            "/api/v1/threads/6?page=1" -> 200 to page(6, 1 to "Source")
            "/api/v1/threads/6?page=3" -> 200 to page(6, *(301..320).map { it to "Target $it" }.toTypedArray())
            else -> 200 to "{}"
        } }.use { fixture ->
            compose.setContent {
                scope = rememberCoroutineScope()
                CompositionLocalProvider(LocalReaderNavigation provides nav) {
                    TuiVozTheme {
                        ThreadDetailScreen(fixture.repository, 6, 1, onReply = { _, _ -> },
                            pageRequestId = request.longValue, requestedPage = 3, onPageRequestApplied = { applied += it })
                    }
                }
            }
            await("Source")
            val jump = compose.runOnIdle {
                nav.start(scope, 42) { kotlinx.coroutines.awaitCancellation() }
                requireNotNull(nav.job)
            }
            compose.runOnIdle { assertEquals(42L, nav.pending); request.longValue = 1 }
            await("Target 301")
            await("Thread 6")
            compose.runOnIdle {
                assertTrue(jump.isCancelled)
                assertEquals(0L, nav.pending)
                assertEquals(ReaderHistory(ReaderPoint(6, 3)), nav.history)
                assertEquals(listOf(1L), applied)
            }
        }
    }

    @Test fun manualPageSurvivesRetryAndDelayedReplacement() = delayedReplacement(scrollBeforeRefresh = true)
    @Test fun manualPageKeepsTitleThroughDelayedReplacement() = delayedReplacement(scrollBeforeRefresh = false)

    private fun delayedReplacement(scrollBeforeRefresh: Boolean) {
        val db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java).build()
        val release = java.util.concurrent.CountDownLatch(1)
        val attempts = java.util.concurrent.atomic.AtomicInteger()
        fun content(number: Int, label: String) = page(6, *(1..20).map {
            number * 100 + it to "$label $it"
        }.toTypedArray())
        try {
            ForumReadFixture { path -> when (path) {
                "/api/v1/threads/6?page=1" -> 200 to content(1, "Start")
                "/api/v1/threads/6?page=2" -> if (attempts.incrementAndGet() == 1) 503 to "{}" else 200 to content(2, "Retry")
                "/api/v1/threads/6?page=3" -> {
                    check(release.await(15, java.util.concurrent.TimeUnit.SECONDS))
                    200 to content(3, "Fresh")
                }
                else -> 200 to "{}"
            } }.use { fixture ->
                val cache = ReadCacheRepository(db.readCache())
                fixture.repository.readCache = cache
                runBlocking {
                    cache.put(requireNotNull(fixture.repository.viewerCacheScope()), CacheKind.THREAD_PAGE, "6",
                        content(3, "Cached"), page = 3, now = System.currentTimeMillis() - 120_000)
                }
                val nav = ReaderNavigation(ReaderHistory(ReaderPoint(6, 1)))
                compose.setContent { CompositionLocalProvider(LocalReaderNavigation provides nav) {
                    TuiVozTheme { ThreadDetailScreen(fixture.repository, 6, 1, onReply = { _, _ -> }) }
                } }
                await("Start 1")
                val list = compose.onNode(hasScrollToIndexAction())
                fun titleTop() = with(compose.density) {
                    (compose.onNodeWithText("Thread 6", useUnmergedTree = true).getUnclippedBoundsInRoot().top -
                        list.getUnclippedBoundsInRoot().top).toPx()
                }
                val baseline = titleTop()
                val next = compose.onNodeWithContentDescription("Trang sau")
                list.performScrollToIndex(10)
                next.performClick()
                await("Thử lại")
                compose.onNodeWithText("Thử lại").performClick()
                await("Retry 1")
                await("Thread 6")
                assertEquals(ReaderPoint(6, 2), nav.history.current)
                list.performScrollToIndex(10)
                next.performClick()
                await("Cached 1")
                await("Thread 6")
                assertEquals(ReaderPoint(6, 3), nav.history.current)
                assertEquals(baseline, titleTop(), 1f)
                if (scrollBeforeRefresh) {
                    list.performScrollToIndex(9)
                    await("Cached 9")
                }
                release.countDown()
                if (!scrollBeforeRefresh) {
                    await("Fresh 1")
                    assertEquals(baseline, titleTop(), 1f)
                    compose.runOnIdle { assertEquals(ReaderPoint(6, 3), nav.history.current) }
                    list.performScrollToIndex(9)
                }
                await("Fresh 9")
                compose.runOnIdle { assertEquals(309L, nav.history.current.key) }
                assertEquals(2, attempts.get())
            }
        } finally { release.countDown(); db.close() }
    }

    @Test fun incompleteFreshHintRefreshesWithoutPublishingWrongRows() {
        val db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java).build()
        try {
            ForumReadFixture { path -> when (path.substringBefore('?')) {
                "/api/v1/threads/6" -> 200 to page(6, 9 to "Verified target")
                else -> 200 to "{}"
            } }.use { fixture ->
                val cache = ReadCacheRepository(db.readCache())
                fixture.repository.readCache = cache
                runBlocking {
                    cache.put(requireNotNull(fixture.repository.viewerCacheScope()), CacheKind.THREAD_PAGE, "6", page(6, 5 to "Incomplete"))
                }
                compose.setContent { TuiVozTheme { ThreadDetailScreen(fixture.repository, 6, 1, selectedPost = 9, onReply = { _, _ -> }) } }
                await("Verified target")
                compose.onNodeWithText("Incomplete").assertDoesNotExist()
                assertEquals(1, fixture.requests.count { it.startsWith("/api/v1/threads/6?") })
                assertFalse(fixture.requests.any { it.startsWith("/api/v1/posts/") })
            }
        } finally { db.close() }
    }

    @Test fun repeatedPendingQuoteIsCanceledByBackAndLateResultIsIgnored() {
        val release = java.util.concurrent.CountDownLatch(1)
        val completed = java.util.concurrent.atomic.AtomicBoolean()
        ForumReadFixture { path -> when (path.substringBefore('?')) {
            "/api/v1/threads/8" -> 200 to page(8, 1 to quote(88))
            "/api/v1/posts/88" -> {
                release.await(5, java.util.concurrent.TimeUnit.SECONDS)
                completed.set(true)
                200 to """{"post":{"thread_id":10,"position":0}}"""
            }
            else -> 200 to "{}"
        } }.use { fixture ->
            var dispatcher: OnBackPressedDispatcher? = null
            compose.setContent {
                dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
                TuiVozTheme { ThreadDetailScreen(fixture.repository, 8, 1, onReply = { _, _ -> }) }
            }
            try {
                click(88); click(88)
                compose.waitUntil(3000) { fixture.requests.contains("/api/v1/posts/88") }
                compose.runOnIdle { dispatcher!!.onBackPressed() }
            } finally { release.countDown() }
            compose.waitUntil(3000) { completed.get() }
            await("U1")
            assertEquals(1, fixture.requests.count { it == "/api/v1/posts/88" })
            assertFalse(fixture.requests.any { it.startsWith("/api/v1/threads/10") })
        }
    }

    @Test fun tenLocalJumpsRestoreOnlyTheLastSourceAndExit() {
        val rows = (1..12).map { it to (quote(it + 1) + "\n" + "line\n".repeat(22)) }
        ForumReadFixture { path -> when (path.substringBefore('?')) {
            "/api/v1/threads/8" -> 200 to page(8, *rows.toTypedArray())
            else -> 200 to "{}"
        } }.use { fixture ->
            var dispatcher: OnBackPressedDispatcher? = null
            var exits = 0
            compose.setContent {
                dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
                androidx.activity.compose.BackHandler { exits++ }
                TuiVozTheme { ThreadDetailScreen(fixture.repository, 8, 1, onReply = { _, _ -> }) }
            }
            for (id in 2..11) { click(id); await("U$id") }
            assertEquals(1, fixture.requests.count { it.startsWith("/api/v1/threads/8?") })
            assertFalse(fixture.requests.any { it.startsWith("/api/v1/posts/") })
            compose.runOnIdle { dispatcher!!.onBackPressed() }
            await("U10")
            compose.runOnIdle { dispatcher!!.onBackPressed() }
            assertEquals(1, exits)
        }
    }

    @Test fun correctedColdLinkAndCrossThreadReturnSurviveRestore() {
        val restore = StateRestorationTester(compose)
        ForumReadFixture { path -> when (path) {
            "/api/v1/posts/31" -> 200 to """{"post":{"thread_id":8,"post_id":31,"position":30}}"""
            "/api/v1/threads/8?page=2" -> 200 to page(8, 11 to "Wrong estimate")
            "/api/v1/threads/8?page=4" -> 200 to page(8, 31 to quote(41))
            "/api/v1/posts/41" -> 200 to """{"post":{"thread_id":9,"post_id":41,"position":0}}"""
            "/api/v1/threads/9?page=1" -> 200 to page(9, 41 to quote(99))
            "/api/v1/posts/99" -> 403 to "{}"
            else -> 200 to "{}"
        } }.use { fixture ->
            restore.setContent { TuiVozTheme { ThreadDetailScreen(fixture.repository, 0, selectedPost = 31, onReply = { _, _ -> }) } }
            click(41)
            click(99)
            await("Không mở được bài viết.")
            compose.onNodeWithText("Thử lại").assertExists()
            restore.emulateSavedInstanceStateRestore()
            await("U41")
            compose.onNodeWithContentDescription("Quay lại").performClick()
            await("U31")
            for (id in listOf(31, 41, 99)) assertEquals(1, fixture.requests.count { it == "/api/v1/posts/$id" })
            assertFalse(fixture.requests.any { it.startsWith("/api/v1/threads/0") })
        }
    }

    @Test fun alertPaneTransfersResolvedJumpOnceOnShrink() {
        val width = mutableStateOf(840.dp)
        val transfers = mutableListOf<ReaderHistory>()
        ForumReadFixture { path -> when (path.substringBefore('?')) {
            "/api/v1/alerts" -> 200 to """{"alerts":[{"alert_id":1,"alert_text":"Mention","content_type":"post","content_id":18,"User":{"username":"Minh"}}]}"""
            "/api/v1/posts/18" -> 200 to """{"post":{"thread_id":4,"post_id":18,"position":0}}"""
            "/api/v1/threads/4" -> 200 to page(4, 18 to quote(19), 19 to "Target")
            else -> 200 to "{}"
        } }.use { fixture ->
            compose.setContent { TuiVozTheme {
                CompositionLocalProvider(LocalReaderHandoff provides { transfers.add(it) }) {
                    Box(Modifier.requiredWidth(width.value)) { AdaptiveDestination(fixture.repository, "alerts", navigate = { error(it) }) }
                }
            } }
            val alert = compose.onNode(hasText("Mention") and hasClickAction())
            compose.waitUntil(5000) { alert.isDisplayed() }
            alert.performClick()
            click(19)
            await("Target")
            compose.runOnIdle { width.value = 375.dp }
            compose.waitUntil(5000) { transfers.size == 1 }
            compose.runOnIdle { width.value = 840.dp }
            await("Chọn một mục để xem")
            assertEquals(4L, transfers.single().current.thread)
            assertEquals(19L, transfers.single().current.highlight)
        }
    }
}
