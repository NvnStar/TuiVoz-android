/** Device/UI contract for instant Back restoration of forum lists and explicit refresh loading. */
package vn.tuivoz.app

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import vn.tuivoz.app.data.preferences.PrivateBackup
import vn.tuivoz.app.ui.TuiVozApp
import vn.tuivoz.app.ui.theme.TuiVozTheme

internal fun ForumReadFixture.accountServices(): EndpointServices {
    val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TuiVozApplication
    return EndpointServices(
        vn.tuivoz.app.data.preferences.EndpointStore.Selection(repository.origin, "fixture", null),
        repository.api.sessionStore, repository, vn.tuivoz.app.data.auth.SessionRepository(repository.api),
        app.drafts, app.readCache
    )
}

class ForumBackRestoreTest {
    @get:Rule val compose = createComposeRule()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TuiVozApplication

    private fun awaitText(text: String, substring: Boolean = false) {
        compose.waitUntil("Text appears: $text", 8_000) { compose.onAllNodesWithText(text, substring).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun withCleanPreferences(mode: String = "manual", motion: String = "off", test: () -> Unit) {
        val original = runBlocking { app.preferences.backup.first() }
        try {
            runBlocking {
                app.preferences.update {
                    it.copy(
                        settings = it.settings.copy(infiniteScroll = mode, motion = motion),
                        filters = emptyList()
                    )
                }
            }
            test()
        } finally {
            runBlocking {
                app.preferences.update {
                    it.copy(
                        settings = it.settings.copy(
                            infiniteScroll = original.settings.infiniteScroll,
                            motion = original.settings.motion
                        ),
                        filters = original.filters
                    )
                }
            }
        }
    }

    private fun topics(page: Int): Pair<Int, String> {
        val range = if (page == 1) 1..25 else 26..30
        val rows = range.joinToString(",") { id -> """{"thread_id":$id,"title":"Chủ đề $id"}""" }
        return 200 to """{"threads":[$rows],"pagination":{"last_page":2}}"""
    }

    private fun pageNumber(path: String) = Regex("[?&]page=(\\d+)").find(path)?.groupValues?.get(1)?.toInt() ?: 1

    private fun listRequests(fixture: ForumReadFixture, base: String = "/api/v1/threads") =
        fixture.requests.count { it.substringBefore('?') == base }

    private fun appendThreadDetail(path: String): Pair<Int, String>? {
        val id = Regex("^/api/v1/threads/(\\d+)").find(path)?.groupValues?.get(1)?.toLongOrNull() ?: return null
        return 200 to """{"thread":{"thread_id":$id,"title":"Chủ đề $id","can_reply":false},
            "posts":[{"post_id":${id * 10},"username":"Tác giả","message":"Nội dung chủ đề $id","post_date":1700000000}],
            "pagination":{"last_page":1}}"""
    }

    @Test fun appendedAnchorSurvivesRepeatedBackAndFallsBackAfterEviction() = withCleanPreferences {
        ForumReadFixture { path -> when (path.substringBefore('?')) {
            "/api/v1/nodes" -> 200 to """{"nodes":[]}"""
            "/api/v1/auth/status" -> 200 to """{"loggedIn":false,"me":null,"accounts":[]}"""
            "/api/v1/threads" -> {
                val first = (pageNumber(path) - 1) * 25 + 1
                val rows = (first until first + 25).joinToString { """{"thread_id":$it,"title":"Topic $it"}""" }
                200 to """{"threads":[$rows],"pagination":{"last_page":2}}"""
            }
            else -> appendThreadDetail(path) ?: (200 to "{}")
        } }.use { fixture ->
            lateinit var back: OnBackPressedDispatcher
            compose.setContent {
                back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
                Box(Modifier.requiredWidth(350.dp).height(500.dp)) {
                    TuiVozApp(null, repositoryOverride = fixture.repository)
                }
            }
            awaitText("Bài mới")
            compose.onNodeWithText("Bài mới").performClick()
            awaitText("Topic 1")
            val list = compose.onNode(hasScrollToIndexAction())
            list.performScrollToNode(hasText("Tải thêm"))
            compose.onNodeWithText("Tải thêm").performClick()
            val range = compose.onNode(hasContentDescription("Đã tải trang 1 đến 2 trên 2", substring = true))
            awaitText("Topic 26")
            list.performScrollToIndex(28)
            val anchor = compose.onNodeWithText("Topic 29")
            val top = anchor.getUnclippedBoundsInRoot().top
            list.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 17f) }
            val bounds = anchor.assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue(bounds.top < top)
            compose.onNodeWithText("Topic 28").assertIsNotDisplayed()
            repeat(3) { round ->
                compose.onNodeWithText("Topic 30").performClick()
                awaitText("Nội dung chủ đề 30")
                if (round == 2) app.forumSnapshots.clearOrigin(fixture.repository.origin.namespace)
                compose.runOnIdle { back.onBackPressed() }
                if (round < 2) {
                    compose.onNodeWithContentDescription("Đang tải…").assertDoesNotExist()
                    assertEquals(2, listRequests(fixture))
                } else {
                    awaitText("Topic 29")
                    assertEquals(listOf(1, 2, 2), fixture.requests.filter { it.startsWith("/api/v1/threads?") }.map(::pageNumber))
                }
                assertEquals(bounds, anchor.getUnclippedBoundsInRoot())
                if (round == 1) {
                    list.performScrollToIndex(49)
                    range.assertIsDisplayed()
                    list.performScrollToIndex(0)
                    compose.onNodeWithText("Topic 1").assertIsDisplayed()
                    list.performScrollToIndex(28)
                    list.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 17f) }
                }
            }
        }
    }

    @Test fun backRestoresScrollAndAppendedPagesWithoutRequestsOrSkeleton() = withCleanPreferences("manual") {
        ForumReadFixture { path ->
            when {
                path.substringBefore('?') == "/api/v1/nodes" ->
                    200 to """{"nodes":[{"node_id":1,"node_type_id":"Category","title":"Nhóm"}]}"""
                path.substringBefore('?') == "/api/v1/auth/status" -> 200 to """{"loggedIn":false,"me":null,"accounts":[]}"""
                path.substringBefore('?') == "/api/v1/threads" -> topics(pageNumber(path))
                path.startsWith("/api/v1/threads/") -> appendThreadDetail(path.substringBefore('?')) ?: (200 to "{}")
                else -> 200 to "{}"
            }
        }.use { fixture ->
            fixture.repository.onReadCacheInvalidated = { app.forumSnapshots.clearOrigin(it) }
            var dispatcher: OnBackPressedDispatcher? = null
            compose.setContent {
                val owner = LocalOnBackPressedDispatcherOwner.current
                SideEffect { dispatcher = owner?.onBackPressedDispatcher }
                TuiVozTheme { TuiVozApp(null, repositoryOverride = fixture.repository) }
            }
            awaitText("Bài mới")
            compose.onNodeWithText("Bài mới").performClick()
            awaitText("Chủ đề 1")
            val list = compose.onNode(hasScrollToIndexAction())
            list.performScrollToNode(hasText("Tải thêm"))
            compose.onNodeWithText("Tải thêm").performClick()
            compose.waitUntil(8_000) { fixture.requests.any { it.startsWith("/api/v1/threads?") && pageNumber(it) == 2 } }
            list.performScrollToIndex(25)
            awaitText("Chủ đề 26")
            compose.onNodeWithText("Chủ đề 1").assertDoesNotExist()
            val listRequestsBefore = listRequests(fixture)

            compose.onNodeWithText("Chủ đề 26").performClick()
            awaitText("Nội dung chủ đề 26")
            compose.runOnIdle { requireNotNull(dispatcher).onBackPressed() }
            compose.waitForIdle()
            compose.onNodeWithContentDescription("Đang tải…").assertDoesNotExist()
            compose.onNodeWithText("Chủ đề 26").assertIsDisplayed()
            compose.onNodeWithText("Chủ đề 1").assertDoesNotExist()
            assertEquals(listRequestsBefore, listRequests(fixture))
        }
    }

    @Test fun pushedForumBackRestoresSnapshotButNewPushAndManualRefreshLoad() = withCleanPreferences("manual") {
        val forumTitle = "Diễn đàn kiểm tra"
        ForumReadFixture { path ->
            when (path.substringBefore('?')) {
                "/api/v1/nodes" -> 200 to """{"nodes":[
                    {"node_id":1,"node_type_id":"Category","title":"Nhóm"},
                    {"node_id":2,"parent_node_id":1,"node_type_id":"Forum","title":"$forumTitle"}]}"""
                "/api/v1/auth/status" -> 200 to """{"loggedIn":false,"me":null,"accounts":[]}"""
                "/api/v1/forums/2/threads" -> 200 to """{"threads":[{"thread_id":66,"title":"Chủ đề diễn đàn"}],"pagination":{"last_page":1}}"""
                else -> appendThreadDetail(path.substringBefore('?')) ?: (200 to "{}")
            }
        }.use { fixture ->
            fixture.repository.onReadCacheInvalidated = { app.forumSnapshots.clearOrigin(it) }
            var dispatcher: OnBackPressedDispatcher? = null
            compose.setContent {
                val owner = LocalOnBackPressedDispatcherOwner.current
                SideEffect { dispatcher = owner?.onBackPressedDispatcher }
                TuiVozTheme { TuiVozApp(null, repositoryOverride = fixture.repository) }
            }
            awaitText(forumTitle)
            compose.onAllNodesWithText(forumTitle).onFirst().performClick()
            awaitText("Chủ đề diễn đàn")
            val base = "/api/v1/forums/2/threads"
            assertEquals(1, listRequests(fixture, base))

            // Pushed forum list restores after reading a thread without another list request.
            compose.onNodeWithText("Chủ đề diễn đàn").performClick()
            awaitText("Nội dung chủ đề 66")
            compose.runOnIdle { requireNotNull(dispatcher).onBackPressed() }
            compose.waitForIdle()
            compose.onNodeWithText("Chủ đề diễn đàn").assertIsDisplayed()
            assertEquals(1, listRequests(fixture, base))

            // Manual pull-to-refresh always loads.
            compose.onNode(hasScrollToIndexAction()).performTouchInput { swipeDown() }
            compose.waitUntil(8_000) { listRequests(fixture, base) == 2 }

            // Leaving and opening the pushed forum again creates a fresh navigation entry.
            compose.runOnIdle { requireNotNull(dispatcher).onBackPressed() }
            awaitText(forumTitle)
            compose.onAllNodesWithText(forumTitle).onFirst().performClick()
            awaitText("Chủ đề diễn đàn")
            assertEquals(3, listRequests(fixture, base))
        }
    }

    @Test fun pageJumpAndWriteInvalidationLoadAgain() = withCleanPreferences("manual") {
        ForumReadFixture { path ->
            when {
                path.substringBefore('?') == "/api/v1/nodes" ->
                    200 to """{"nodes":[{"node_id":1,"node_type_id":"Category","title":"Nhóm"}]}"""
                path.substringBefore('?') == "/api/v1/auth/status" -> 200 to """{"loggedIn":false,"me":null,"accounts":[]}"""
                path.substringBefore('?') == "/api/v1/threads" -> topics(pageNumber(path))
                path.startsWith("/api/v1/threads/") -> appendThreadDetail(path.substringBefore('?')) ?: (200 to "{}")
                else -> 200 to "{}"
            }
        }.use { fixture ->
            fixture.repository.onReadCacheInvalidated = { app.forumSnapshots.clearOrigin(it) }
            var dispatcher: OnBackPressedDispatcher? = null
            compose.setContent {
                val owner = LocalOnBackPressedDispatcherOwner.current
                SideEffect { dispatcher = owner?.onBackPressedDispatcher }
                TuiVozTheme { TuiVozApp(null, repositoryOverride = fixture.repository) }
            }
            awaitText("Bài mới")
            compose.onNodeWithText("Bài mới").performClick()
            awaitText("Chủ đề 1")
            assertEquals(1, listRequests(fixture))

            // Explicit page jump bypasses the snapshot and fetches the target page.
            compose.onNodeWithContentDescription("Đến trang, Trang 1 trên 2").performClick()
            compose.onNodeWithContentDescription("Trang cuối").performTouchInput { click(); click() }
            awaitText("Chủ đề 26")
            assertTrue(fixture.requests.any { it.startsWith("/api/v1/threads?") && pageNumber(it) == 2 })
            assertEquals(2, listRequests(fixture))

            // Return to page 1 and confirm a write invalidation prevents restoring the old snapshot.
            compose.onNodeWithContentDescription("Trang trước").performClick()
            awaitText("Chủ đề 1")
            val beforeWriteInvalidation = listRequests(fixture)
            runBlocking { fixture.repository.invalidateThreadCache(threadId = 26) }
            compose.waitForIdle()
            compose.onNodeWithText("Chủ đề 1").performClick()
            awaitText("Nội dung chủ đề 1")
            compose.runOnIdle { requireNotNull(dispatcher).onBackPressed() }
            awaitText("Chủ đề 1")
            compose.waitUntil(8_000) { listRequests(fixture) > beforeWriteInvalidation }
        }
    }

    @Test fun bottomClearsPreviousBadgeImmediately() = checkBadgeReset(rail = false)
    @Test fun railClearsPreviousBadgeImmediately() = checkBadgeReset(rail = true)
    @Test fun accountRefreshClearsBeforeGenerationChange() = checkBadgeReset(rail = true, early = true)
    @Test fun bottomAccountRefreshClearsBeforeGenerationChange() = checkBadgeReset(rail = false, early = true)

    private fun checkBadgeReset(rail: Boolean, early: Boolean = false) = withCleanPreferences(motion = "standard") {
        // On the 320 px emulator, TestViewport rounds 600 dp just below the rail breakpoint.
        val width = if (rail) 601.dp else 599.dp
        val revision = mutableIntStateOf(0)
        val user = java.util.concurrent.atomic.AtomicInteger(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val pending = java.util.concurrent.CountDownLatch(1)
        val changes = java.util.concurrent.atomic.AtomicInteger()
        val newUnread = java.util.concurrent.atomic.AtomicInteger(7)
        ForumReadFixture { path ->
            val id = user.get()
            when (path.substringBefore('?')) {
                "/api/v1/auth/status" -> {
                    if (early && id == 2 && changes.incrementAndGet() == 2) {
                        pending.countDown()
                        release.await(10, java.util.concurrent.TimeUnit.SECONDS)
                    }
                    200 to """{"loggedIn":true,"me":{"user_id":$id,"username":"User$id"},"accounts":[]}"""
                }
                "/api/v1/alerts" -> {
                    if (!early && id == 2 && path.contains("unread=1")) {
                        pending.countDown()
                        release.await(10, java.util.concurrent.TimeUnit.SECONDS)
                    }
                    200 to """{"alerts":[],"pagination":{"total":${if (id == 1) 123 else newUnread.get()}}}"""
                }
                "/api/v1/threads" -> topics(1)
                "/api/v1/nodes" -> 200 to """{"nodes":[]}"""
                else -> 200 to "{}"
            }
        }.use { fixture ->
            try {
                val services = fixture.accountServices()
                compose.setContent {
                    androidx.compose.runtime.CompositionLocalProvider(LocalEndpointServices provides services) {
                        TuiVozTheme {
                            TestViewport(width, 720.dp) {
                                TuiVozApp(null, repositoryOverride = fixture.repository, authRevision = revision.intValue)
                            }
                        }
                    }
                }
                awaitText("Bài mới")
                val refresh = compose.onNodeWithText("Tải lại tài khoản")
                if (early) {
                    compose.onNodeWithContentDescription("Tài khoản").performClick()
                    awaitText("User1")
                    // Finish scrolling the button above the bottom bar before pausing the clock.
                    refresh.performScrollTo().assertIsDisplayed().assertIsEnabled()
                } else {
                    compose.onNodeWithText("Bài mới").performClick()
                    awaitText("Chủ đề 1")
                }
                val old = compose.onNodeWithText("99+", useUnmergedTree = true)
                old.assertExists()
                val home = compose.onNodeWithContentDescription("Diễn đàn").fetchSemanticsNode().boundsInRoot
                val inbox = compose.onNodeWithContentDescription("Hộp thư").fetchSemanticsNode().boundsInRoot
                assertEquals("Navigation rail", rail, home.bottom <= inbox.top)
                compose.mainClock.autoAdvance = false
                user.set(2)
                if (early) refresh.performClick()
                else compose.runOnIdle { revision.intValue++ }
                compose.waitUntil("Previous account's unread count clears", 8_000) {
                    compose.mainClock.advanceTimeByFrame()
                    compose.onAllNodes(hasStateDescription("123 chưa đọc")).fetchSemanticsNodes().isEmpty()
                }
                old.assertDoesNotExist()
                compose.waitUntil("New account request is pending", 8_000) {
                    compose.mainClock.advanceTimeByFrame()
                    pending.count == 0L
                }
                compose.mainClock.advanceTimeBy(500)
                old.assertDoesNotExist()
                release.countDown()
                compose.waitUntil("New account's unread count appears", 8_000) {
                    compose.runOnUiThread { compose.mainClock.advanceTimeByFrame() }
                    compose.onAllNodes(hasStateDescription("7 chưa đọc")).fetchSemanticsNodes().isNotEmpty()
                }
                compose.mainClock.advanceTimeBy(500)
                old.assertDoesNotExist()
                // Once the new account settles, an ordinary unread update should animate out again.
                val current = compose.onNodeWithText("7", useUnmergedTree = true)
                current.assertExists()
                newUnread.set(0)
                compose.runOnIdle { revision.intValue++ }
                compose.waitUntil("New account's unread count clears", 8_000) {
                    compose.mainClock.advanceTimeByFrame()
                    compose.onAllNodes(hasStateDescription("7 chưa đọc")).fetchSemanticsNodes().isEmpty()
                }
                current.assertExists()
                compose.mainClock.advanceTimeBy(500)
                current.assertDoesNotExist()
                old.assertDoesNotExist()
            } finally {
                release.countDown()
                compose.mainClock.autoAdvance = true
            }
        }
    }

    @Test fun accountSwitchAndLogoutClearRetainedSnapshots() = withCleanPreferences("manual") {
        var status = """{"loggedIn":true,"me":{"user_id":1,"username":"Một"},"accounts":[]}"""
        ForumReadFixture { path ->
            when {
                path.substringBefore('?') == "/api/v1/nodes" ->
                    200 to """{"nodes":[{"node_id":1,"node_type_id":"Category","title":"Nhóm"}]}"""
                path.substringBefore('?') == "/api/v1/auth/status" -> 200 to status
                path.substringBefore('?') == "/api/v1/threads" -> topics(pageNumber(path))
                path.startsWith("/api/v1/threads/") -> appendThreadDetail(path.substringBefore('?')) ?: (200 to "{}")
                else -> 200 to "{}"
            }
        }.use { fixture ->
            fixture.repository.onReadCacheInvalidated = { app.forumSnapshots.clearOrigin(it) }
            val authRevision = mutableIntStateOf(0)
            var dispatcher: OnBackPressedDispatcher? = null
            compose.setContent {
                val owner = LocalOnBackPressedDispatcherOwner.current
                SideEffect { dispatcher = owner?.onBackPressedDispatcher }
                TuiVozTheme {
                    Box(Modifier.requiredWidth(360.dp)) {
                        TuiVozApp(null, repositoryOverride = fixture.repository, authRevision = authRevision.intValue)
                    }
                }
            }
            awaitText("Bài mới")
            compose.onNodeWithText("Bài mới").performClick()
            awaitText("Chủ đề 1")
            val firstCount = listRequests(fixture)

            status = """{"loggedIn":true,"me":{"user_id":2,"username":"Hai"},"accounts":[]}"""
            compose.runOnIdle { authRevision.intValue++ }
            awaitText("Bài mới")
            compose.onNodeWithText("Bài mới").performClick()
            awaitText("Chủ đề 1")
            compose.waitUntil(8_000) { listRequests(fixture) > firstCount }
        }
    }
}
