/** Scoped forum home, pinned rows, reading history and editor interaction coverage. */
package vn.tuivoz.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.SideEffect
import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import vn.tuivoz.app.data.preferences.ForumHomePreferences
import vn.tuivoz.app.data.preferences.ForumHomeState
import vn.tuivoz.app.data.preferences.DisplayPreferences
import vn.tuivoz.app.data.preferences.ReadThread
import vn.tuivoz.app.data.preferences.ReadingHistory
import vn.tuivoz.app.data.preferences.PreferencesCodec
import vn.tuivoz.app.data.preferences.Shortcut
import vn.tuivoz.app.ui.TuiVozApp
import vn.tuivoz.app.ui.components.ForumDirectorySnapshot
import vn.tuivoz.app.ui.screens.ForumMode
import vn.tuivoz.app.ui.screens.ForumScreen
import vn.tuivoz.app.ui.theme.TuiVozTheme
import vn.tuivoz.app.data.api.ForumEntry
import androidx.room.Room
import vn.tuivoz.app.data.local.AppDatabase
import vn.tuivoz.app.data.cache.CacheKind
import vn.tuivoz.app.data.cache.ReadCacheRepository

private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TuiVozApplication

private const val verifiedGuest = """{"loggedIn":false,"me":null,"accounts":[]}"""

private fun nodes(): String = """{"nodes":[
        {"node_id":1,"node_type_id":"Category","title":"Nhóm chuyên mục"},
        {"node_id":33,"parent_node_id":1,"node_type_id":"Forum","title":"Điểm báo"},
        {"node_id":17,"parent_node_id":1,"node_type_id":"Forum","title":"Chuyện trò linh tinh"},
        {"node_id":50,"parent_node_id":1,"node_type_id":"Forum","title":"GPU"},
        {"node_id":51,"parent_node_id":1,"node_type_id":"Forum","title":"CPU"},
        {"node_id":52,"parent_node_id":1,"node_type_id":"Forum","title":"Laptop"},
        {"node_id":53,"parent_node_id":1,"node_type_id":"Forum","title":"Màn hình"},
        {"node_id":54,"parent_node_id":1,"node_type_id":"Forum","title":"Card đồ họa"},
        {"node_id":55,"parent_node_id":1,"node_type_id":"Forum","title":"Ổ cứng"},
        {"node_id":56,"parent_node_id":1,"node_type_id":"Forum","title":"Linh kiện"}
    ]}"""

private fun emptyThreads() = 200 to """{"threads":[],"pagination":{"last_page":1}}"""

class ForumHomeRestorationTest {
    // The default unconfined rule can resume restored effects on the DataStore or HTTP worker.
    // Queue them on the Compose test clock, which advances on the UI thread.
    @OptIn(ExperimentalTestApi::class)
    @get:Rule val compose = createComposeRule(effectContext = StandardTestDispatcher())

    @Test fun restoredBoardWaitsForVerifiedSlots() = restoreBoard(false)
    @Test fun restoredBoardRemovedByDefaultSlotsReturnsHome() = restoreBoard(true)

    private fun restoreBoard(remove: Boolean) {
        val gate = CountDownLatch(1)
        val status = "/api/v1/auth/status"
        val checks = AtomicInteger()
        ForumReadFixture(parallelPaths = setOf(status)) { path -> when (path.substringBefore('?')) {
            status -> if (checks.incrementAndGet() == 1 || gate.await(15, TimeUnit.SECONDS)) 200 to verifiedGuest else 504 to "{}"
            "/api/v1/nodes" -> 200 to nodes()
            else -> emptyThreads()
        } }.use { fixture ->
            val ns = fixture.repository.origin.namespace
            val tester = StateRestorationTester(compose)
            val heading = compose.onNode(hasText("GPU") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
            val slot = compose.onNodeWithContentDescription("GPU")
            try {
                runBlocking { app.preferences.updateForumHome(ns, 0) { ForumHomePreferences(firstForumId = 50) } }
                tester.setContent { TuiVozApp(null, repositoryOverride = fixture.repository) }
                compose.waitUntil(8000) { slot.isDisplayed() }
                slot.performClick()
                compose.waitUntil(8000) { heading.isDisplayed() }
                tester.emulateSavedInstanceStateRestore()
                compose.waitUntil(8000) { checks.get() == 2 && fixture.requests.count { it == "/api/v1/nodes" } == 2 &&
                    (heading.isDisplayed() || compose.onNodeWithText("Tất cả chuyên mục").isDisplayed()) }
                heading.assertIsDisplayed()
                if (remove) runBlocking { app.preferences.resetForumHome(ns, 0) }
                gate.countDown()
                if (remove) compose.waitUntil(8000) { compose.onNodeWithText("Tất cả chuyên mục").isDisplayed() }
                else {
                    compose.waitUntil(8000) { slot.isDisplayed() }
                    slot.assertIsSelected()
                    heading.assertIsDisplayed()
                }
            } finally {
                gate.countDown()
                runBlocking { app.preferences.resetForumHome(ns, 0) }
            }
        }
    }
}

class ForumHomeTest {
    @get:Rule val compose = createComposeRule()

    private val unverified = """{"loggedIn":false}"""
    private val signedIn = """{"loggedIn":true,"me":{"user_id":1,"username":"Một"}}"""

    @Test fun sharedDirectoryIsViewerScoped() = directoryIsolation(true)
    @Test fun standaloneDirectoryIsViewerScoped() = directoryIsolation(false)

    private fun directoryIsolation(shared: Boolean) {
        val viewer = AtomicInteger(1)
        val allowed = nodes().replace("\"GPU\"", "\"GPU\",\"type_data\":{\"can_create_thread\":true}")
        homeFixture(extra = { path -> when (path) {
            "/api/v1/nodes" -> 200 to if (viewer.get() == 1) allowed else nodes()
            "/api/v1/auth/status" -> 200 to if (viewer.get() == 0) verifiedGuest else signedIn.replace("user_id\":1", "user_id\":${viewer.get()}")
            else -> null
        } }) { fixture ->
            val repo = fixture.repository
            val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).build()
            val cache = ReadCacheRepository(db.readCache())
            repo.readCache = cache
            val current = mutableStateOf<Int?>(null)
            try {
                compose.setContent { current.value?.let {
                    if (shared) TuiVozApp(null, repositoryOverride = repo)
                    else TuiVozTheme { ForumScreen(repo, forumId = 50, onReply = { _, _ -> }) }
                } }
                for (id in listOf(1, 0, 2)) {
                    viewer.set(id)
                    repo.updateVerifiedViewer(id.toLong())
                    compose.runOnIdle { current.value = id }
                    if (shared) {
                        compose.waitUntil(8000) { compose.onNodeWithText("GPU").isDisplayed() }
                        compose.onNodeWithText("GPU").performClick()
                    }
                    compose.waitUntil(8000) { compose.onNodeWithText("Chưa có chủ đề.").isDisplayed() }
                    val create = compose.onNodeWithContentDescription("Tạo chủ đề tại đây")
                    if (id == 1) create.assertIsDisplayed() else create.assertDoesNotExist()
                    compose.runOnIdle { current.value = null }
                    compose.waitForIdle()
                    if (id == 1) runBlocking {
                        cache.clearViewerScopes(repo.origin.namespace)
                        cache.put(repo.publicCacheScope(), CacheKind.DIRECTORY, "nodes", allowed)
                    }
                }
                assertEquals(3, fixture.requests.count { it == "/api/v1/nodes" })
            } finally { db.close() }
        }
    }

    @Test fun pendingDirectoryBypassesGuestAndPublicCache() = homeFixture { fixture ->
        val repo = fixture.repository
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).build()
        val cache = ReadCacheRepository(db.readCache())
        repo.readCache = cache
        try {
            val guest = checkNotNull(repo.viewerCacheScope())
            val seed = nodes().replace("GPU", "Guest board")
            runBlocking { cache.put(guest, CacheKind.DIRECTORY, "nodes", seed) }
            repo.api.sessionStore.update("synthetic")
            assertNull(repo.viewerCacheScope())
            compose.setContent { TuiVozTheme { ForumScreen(repo, onReply = { _, _ -> }) } }
            compose.waitUntil(8000) { compose.onNodeWithText("GPU").isDisplayed() }
            assertEquals(1, fixture.requests.count { it == "/api/v1/nodes" })
            runBlocking {
                assertEquals(1, cache.stats().count)
                assertEquals(seed, cache.read(guest, CacheKind.DIRECTORY, "nodes")?.payload)
            }
        } finally { db.close() }
    }

    private fun homeFixture(
        auth: String = verifiedGuest,
        extra: (String) -> Pair<Int, String>? = { null },
        test: (ForumReadFixture) -> Unit
    ) {
        ForumReadFixture { path ->
            extra(path) ?: when (path.substringBefore('?')) {
                "/api/v1/nodes" -> 200 to nodes()
                "/api/v1/auth/status" -> 200 to auth
                "/api/v1/alerts" -> 200 to """{"alerts":[]}"""
                "/api/v1/conversations" -> 200 to """{"conversations":[]}"""
                else -> if (path.startsWith("/api/v1/forums/")) emptyThreads() else 200 to "{}"
            }
        }.use(test)
    }

    private fun awaitStored(ns: String, account: Long, predicate: (ForumHomePreferences) -> Boolean) {
        compose.waitUntil(10_000) {
            runBlocking { predicate(app.preferences.forumHome(ns, account).first()) }
        }
        compose.waitForIdle()
    }

    private fun pressBack() {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        android.os.ParcelFileDescriptor.AutoCloseInputStream(
            automation.executeShellCommand("input keyevent KEYCODE_BACK")
        ).use { it.readBytes() }
    }

    @Test fun phoneHomePushesAssignedForumsIndependentlyOfSlots() = checkHomePush(375)
    @Test fun railHomePushesAssignedForumsIndependentlyOfSlots() = checkHomePush(650)

    private fun checkHomePush(width: Int) {
        val directory = (1..40).joinToString(prefix = """{"nodes":[""", postfix = "]}") {
            """{"node_id":${100 + it},"node_type_id":"Forum","title":"Board $it"}"""
        }
        val rows = (1..40).joinToString { """{"thread_id":$it,"title":"Topic $it"}""" }
        homeFixture(extra = { path ->
            when (path.substringBefore('?')) {
                "/api/v1/nodes" -> 200 to directory
                "/api/v1/forums/121/threads" -> 200 to """{"threads":[$rows],"pagination":{"last_page":2}}"""
                else -> null
            }
        }) { fixture ->
            val ns = fixture.repository.origin.namespace
            try {
                runBlocking { app.preferences.updateForumHome(ns, 0) {
                    ForumHomePreferences(firstForumId = 121L, pinnedIds = listOf(121L))
                } }
                lateinit var back: OnBackPressedDispatcher
                compose.setContent {
                    back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
                    TestViewport(width.dp, 700.dp) {
                        TuiVozApp(null, repositoryOverride = fixture.repository)
                    }
                }
                val pin = compose.onNodeWithContentDescription("Đã ghim: Board 21")
                val slot = compose.onNodeWithContentDescription("Board 21")
                val home = compose.onNodeWithContentDescription("Diễn đàn")
                val list = compose.onNode(hasScrollToIndexAction())
                compose.waitUntil(8000) { pin.isDisplayed() && slot.isDisplayed() }
                slot.performClick()
                compose.waitUntil(8000) { compose.onNodeWithText("Topic 1").isDisplayed() }
                slot.assertIsSelected()
                list.performScrollToIndex(12)
                val saved = compose.onNodeWithText("Topic 13").getUnclippedBoundsInRoot()
                home.performClick()
                pin.assertIsDisplayed().performClick()
                compose.waitUntil(8000) { compose.onNodeWithText("Topic 1").isDisplayed() }
                home.assertIsSelected()
                slot.assertIsNotSelected()
                compose.onNodeWithContentDescription("Quay lại").performClick()
                pin.assertIsDisplayed()
                list.performScrollToIndex(20)
                val neighbor = compose.onNodeWithText("Board 22")
                val anchor = neighbor.getUnclippedBoundsInRoot()
                compose.onNodeWithText("Board 21").performClick()
                compose.waitUntil(8000) { compose.onNodeWithText("Topic 1").isDisplayed() }
                home.assertIsSelected()
                compose.runOnIdle { back.onBackPressed() }
                assertEquals(anchor, neighbor.getUnclippedBoundsInRoot())
                slot.performClick()
                compose.waitUntil(8000) { compose.onNodeWithText("Topic 13").isDisplayed() }
                slot.assertIsSelected()
                assertEquals(saved, compose.onNodeWithText("Topic 13").getUnclippedBoundsInRoot())
                assertEquals(1, fixture.requests.count { it == "/api/v1/nodes" })
            } finally { runBlocking { app.preferences.resetForumHome(ns, 0) } }
        }
    }

    @Test fun assignedBoardsKeepFullTitlesAndBackWithOrWithoutPins() {
        homeFixture(extra = { path ->
            if (path == "/api/v1/nodes") 200 to nodes().replace("GPU", "Android") else null
        }) { fixture ->
            val ns = fixture.repository.origin.namespace
            val original = runBlocking { app.preferences.backup.first().settings }
            try {
                runBlocking {
                    app.preferences.updateForumHome(ns, 0) {
                        ForumHomePreferences(secondForumId = 50L, pinnedIds = listOf(50L))
                    }
                    app.preferences.update { it.copy(settings = original.copy(hideStatusBar = true, motion = "off")) }
                }
                compose.setContent { TuiVozApp(shared = null, repositoryOverride = fixture.repository) }
                var titleStart: Float? = null
                for (name in listOf("Android", "Điểm báo", "CPU")) {
                    // CPU opens as a pushed board; the other two are saved navigation sections.
                    val target = if (name == "CPU") compose.onNodeWithText(name) else compose.onNodeWithContentDescription(name)
                    compose.waitUntil(10_000) { target.isDisplayed() }
                    target.performClick()
                    val title = compose.onNode(hasText(name) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
                    compose.waitUntil(10_000) { title.isDisplayed() }
                    val layouts = mutableListOf<TextLayoutResult>()
                    title.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                    val layout = layouts.single()
                    assertFalse("$name truncated at ${layout.size}", layout.isLineEllipsized(0))
                    val back = compose.onNodeWithContentDescription("Quay lại")
                    back.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
                    val arrow = back.fetchSemanticsNode().boundsInWindow
                    val heading = title.fetchSemanticsNode().boundsInWindow
                    assertEquals(arrow.center.y, heading.center.y, 1f)
                    assertFalse(arrow.overlaps(heading))
                    titleStart?.let { assertEquals(it, heading.left, 1f) }
                    titleStart = heading.left
                    back.performClick()
                    compose.waitUntil(5000) { compose.onNodeWithText("Tất cả chuyên mục").isDisplayed() }
                }
            } finally {
                runBlocking {
                    app.preferences.resetForumHome(ns, 0)
                    app.preferences.update { it.copy(settings = original) }
                }
            }
        }
    }

    @Test fun phoneBarsLeaveThreeFullRowsAndSixPinsFormOneList() = homeFixture { fixture ->
        val ns = fixture.repository.origin.namespace
        val size = mutableStateOf(320 to 640)
        try {
            runBlocking { app.preferences.resetForumHome(ns, 0) }
            compose.setContent {
                TestViewport(size.value.first.dp, size.value.second.dp, maxDensity = 2f) {
                    TuiVozApp(shared = null, repositoryOverride = fixture.repository)
                }
            }
            compose.waitUntil(10_000) { compose.onNodeWithText("GPU").isDisplayed() }
            for (dimensions in listOf(320 to 640, 375 to 812)) {
                compose.runOnIdle { size.value = dimensions }
                compose.onNodeWithContentDescription("Tìm kiếm").assertIsDisplayed()
                compose.onNodeWithText("Nhóm chuyên mục").assertIsDisplayed()
                val bottom = compose.onNodeWithContentDescription("Hộp thư").fetchSemanticsNode().boundsInRoot.top
                for (name in listOf("Điểm báo", "Chuyện trò linh tinh", "GPU")) {
                    val node = compose.onNode(hasText(name) and hasClickAction()).fetchSemanticsNode()
                    val row = node.boundsInRoot
                    assertTrue("$dimensions: $name $row", row.height >= with(node.layoutInfo.density) { 56.dp.roundToPx() } && row.bottom <= bottom)
                }
            }
            runBlocking { app.preferences.updateForumHome(ns, 0) { ForumHomePreferences(pinnedIds = (50L..55L).toList()) } }
            compose.waitUntil(10000) { compose.onNodeWithContentDescription("Đã ghim: Ổ cứng").isDisplayed() }
            val pins = listOf("GPU", "CPU", "Laptop", "Màn hình", "Card đồ họa", "Ổ cứng").map {
                val node = compose.onNodeWithContentDescription("Đã ghim: $it").assertIsDisplayed().fetchSemanticsNode()
                assertTrue(node.boundsInRoot.height >= with(node.layoutInfo.density) { 56.dp.roundToPx() })
                node.boundsInRoot
            }
            pins.zipWithNext().forEach { (a, b) ->
                assertEquals(a.left, b.left, 1f)
                assertEquals(a.bottom, b.top, 1f)
            }
        } finally {
            runBlocking { app.preferences.resetForumHome(ns, 0) }
        }
    }

    @Test fun compactHomeKeepsHeadingAboveSavedPinsAndReadingHistory() = homeFixture { fixture ->
        val ns = fixture.repository.origin.namespace
        val history = ReadingHistory(app, ns, 0)
        try {
            runBlocking { app.preferences.resetForumHome(ns, 0) }
            compose.setContent {
                Box(Modifier.requiredWidth(375.dp)) {
                    TuiVozApp(shared = null, repositoryOverride = fixture.repository)
                }
            }
            compose.waitUntil(10_000) { compose.onNodeWithText("GPU").isDisplayed() }
            compose.onNodeWithText("Gần đây").assertDoesNotExist()
            compose.onNodeWithText("Đã ghim").assertDoesNotExist()
            val heading = compose.onNodeWithText("Tất cả chuyên mục")
            val initial = heading.fetchSemanticsNode().boundsInRoot
            val latest = compose.onNodeWithText("Bài mới").assertHeightIsAtLeast(48.dp).fetchSemanticsNode().boundsInRoot
            val edit = compose.onNodeWithContentDescription("Chỉnh sửa trang diễn đàn").fetchSemanticsNode().boundsInRoot
            assertTrue(initial.right <= latest.left && latest.right < edit.left)
            assertEquals(initial.center.y, latest.center.y, 1f)
            assertEquals(initial.center.y, edit.center.y, 1f)
            runBlocking {
                app.preferences.updateForumHome(ns, 0) {
                    ForumHomePreferences(pinnedIds = listOf(51, 50))
                }
            }
            compose.runOnIdle { history.record(ReadThread(9, "Bài đọc", "Laptop", 2, 120)) }
            compose.waitUntil(10_000) { compose.onNodeWithText("Đọc tiếp").isDisplayed() }
            assertEquals(initial, heading.fetchSemanticsNode().boundsInRoot)
            val cpu = compose.onNodeWithContentDescription("Đã ghim: CPU").fetchSemanticsNode().boundsInRoot
            val gpu = compose.onNodeWithContentDescription("Đã ghim: GPU").fetchSemanticsNode().boundsInRoot
            assertTrue(cpu.bottom <= gpu.top && cpu.left == gpu.left)
            val recent = compose.onNodeWithText("Đọc tiếp").fetchSemanticsNode().boundsInRoot
            assertTrue(initial.bottom < cpu.top && gpu.bottom < recent.top)
            val thread = compose.onNodeWithText("Bài đọc").fetchSemanticsNode().boundsInRoot
            assertTrue(recent.bottom < thread.top && thread.bottom <
                compose.onNodeWithText("Nhóm chuyên mục").fetchSemanticsNode().boundsInRoot.top)
        } finally {
            history.clear()
            runBlocking { app.preferences.resetForumHome(ns, 0) }
        }
    }

    @Test fun enlargedPhoneWrapsActionsAndKeepsTheLastPinReachable() = homeFixture { fixture ->
        val scale = mutableStateOf(2f to 100)
        val title = "Thảo luận chuyên sâu về phần cứng và thiết bị di động"
        val nodes = (1L..6L).map { ForumEntry(it, if (it == 1L) title else "Mục $it") }
        var opened = 0L
        compose.setContent {
            TestViewport(320.dp, 640.dp, maxDensity = 2f, fontScale = scale.value.first) {
                TuiVozTheme(DisplayPreferences(uiSize = scale.value.second, motion = "off")) {
                    ForumScreen(fixture.repository, onReply = { _, _ -> }, onForum = { opened = it },
                        directory = ForumDirectorySnapshot(nodes, loading = false, loaded = true), homeEditable = true,
                        forumHomeState = ForumHomeState(ForumHomePreferences(pinnedIds = nodes.map { it.id })))
                }
            }
        }
        for (setting in listOf(2f to 100, 1f to 200, 2f to 200)) {
            compose.runOnIdle { scale.value = setting }
            val heading = compose.onNodeWithText("Tất cả chuyên mục").fetchSemanticsNode().boundsInRoot
            val latest = compose.onNodeWithText("Bài mới").fetchSemanticsNode().boundsInRoot
            assertTrue("$setting", heading.bottom <= latest.top)
            compose.onNodeWithContentDescription("Chỉnh sửa trang diễn đàn").assertDoesNotExist()
            for (label in listOf(title, "Bài mới", "Tất cả chuyên mục")) {
                val results = mutableListOf<TextLayoutResult>()
                compose.onAllNodesWithText(label, useUnmergedTree = true)[0]
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
                val text = results.single()
                // A wrap-content button can have a paragraph wider than the actual rendered lines.
                repeat(text.lineCount) { line ->
                    assertFalse("$setting: $label", text.isLineEllipsized(line))
                    assertTrue("$setting: $label line $line", text.getLineLeft(line) >= -1f &&
                        text.getLineRight(line) <= text.size.width + 1 && text.getLineBottom(line) <= text.size.height + 1)
                }
                assertEquals(label.length, text.getLineEnd(text.lineCount - 1))
                if (label == title) assertTrue(text.lineCount > 1)
            }
            val first = compose.onNodeWithContentDescription("Đã ghim: $title").getUnclippedBoundsInRoot()
            val second = compose.onNodeWithContentDescription("Đã ghim: Mục 2").getUnclippedBoundsInRoot()
            assertTrue(first.bottom <= second.top && second.top - first.bottom <= 1.dp)
        }
        compose.onNodeWithContentDescription("Đã ghim: Mục 6").performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(6L, opened) }
    }

    @Test fun railAndSplitKeepOneSetOfActionsAndScrollablePins() = homeFixture { fixture ->
        val size = mutableStateOf(600 to 800)
        val nodes = listOf(ForumEntry(50, "GPU"), ForumEntry(51, "CPU"))
        compose.setContent {
            TestViewport(size.value.first.dp, size.value.second.dp) {
                TuiVozTheme {
                    ForumScreen(fixture.repository, onReply = { _, _ -> }, railChrome = true, homeEditable = true,
                        directory = ForumDirectorySnapshot(nodes, loading = false, loaded = true),
                        forumHomeState = ForumHomeState(ForumHomePreferences(pinnedIds = listOf(50, 51))))
                }
            }
        }
        for (width in listOf(600, 720, 960)) {
            compose.runOnIdle { size.value = width to 800 }
            compose.onNodeWithContentDescription("Chỉnh sửa Đã ghim").assertIsDisplayed()
            compose.onNodeWithContentDescription("Chỉnh sửa trang diễn đàn").assertDoesNotExist()
            compose.onNodeWithContentDescription("Thêm").assertDoesNotExist()
            for (label in listOf("Bài mới", "Đã ghim", "Chỉnh sửa")) compose.onNodeWithText(label).assertIsDisplayed()
            val pin = compose.onNodeWithContentDescription("Đã ghim: GPU").assertHasClickAction().fetchSemanticsNode().boundsInRoot
            val heading = compose.onNodeWithText("Tất cả chuyên mục").fetchSemanticsNode().boundsInRoot
            if (width == 600) assertTrue(pin.bottom < heading.top) else assertTrue(pin.right < heading.left)
        }
        compose.runOnIdle { size.value = 900 to 190 }
        compose.onNodeWithContentDescription("Đã ghim: CPU").performScrollTo().assertIsDisplayed().assertHasClickAction()
    }

    @Test fun scrolledHomePreviewHidesActionsAndRestoresPositionWithoutReload() {
        val directory = (1..40).joinToString(prefix = """{"nodes":[""", postfix = "]}") {
            """{"node_id":${100 + it},"node_type_id":"Forum","title":"Chuyên mục $it"}"""
        }
        homeFixture(auth = unverified, extra = { if (it == "/api/v1/nodes") 200 to directory else null }) { fixture ->
            lateinit var back: OnBackPressedDispatcher
            compose.setContent {
                val owner = checkNotNull(LocalOnBackPressedDispatcherOwner.current)
                SideEffect { back = owner.onBackPressedDispatcher }
                TuiVozApp(null, repositoryOverride = fixture.repository)
            }
            compose.waitUntil(10000) { compose.onNodeWithText("Chuyên mục 1").isDisplayed() }
            compose.onNode(hasScrollToIndexAction()).performScrollToIndex(20)
            val neighbor = compose.onNodeWithText("Chuyên mục 22")
            val position = neighbor.getUnclippedBoundsInRoot()
            compose.onNodeWithText("Chuyên mục 21").performClick()
            compose.waitUntil(10000) { compose.onNodeWithText("Chưa có chủ đề.").isDisplayed() }
            compose.mainClock.autoAdvance = false
            try {
                compose.runOnIdle {
                    back.dispatchOnBackStarted(BackEventCompat(0f, 100f, 0f, BackEventCompat.EDGE_LEFT))
                    back.dispatchOnBackProgressed(BackEventCompat(120f, 100f, .6f, BackEventCompat.EDGE_LEFT))
                }
                compose.mainClock.advanceTimeBy(96)
                neighbor.assertDoesNotExist()
                compose.runOnIdle { back.onBackPressed() }
                compose.mainClock.advanceTimeBy(500)
            } finally { compose.mainClock.autoAdvance = true }
            assertEquals(position, neighbor.getUnclippedBoundsInRoot())
            assertEquals(1, fixture.requests.count { it == "/api/v1/nodes" })
        }
    }

    @Test fun readingHistoryIsScopedBoundedAndUpgradesOlderPositions() = homeFixture { fixture ->
        val ns = fixture.repository.origin.namespace
        val guest = ReadingHistory(app, ns, 0)
        val account = ReadingHistory(app, ns, 1)
        val other = ReadingHistory(app, "other-$ns", 1)
        val prefs = app.getSharedPreferences("reading_points", android.content.Context.MODE_PRIVATE)
        try {
            prefs.edit().putString("$ns:1:20", "3:450").apply()
            assertEquals(3 to 450L, account.position(20))
            assertTrue(runBlocking { account.state.first().threads.isEmpty() })
            compose.runOnIdle {
                for (id in 1L..52L) account.record(ReadThread(id, "Chủ đề riêng $id", "GPU", 1, id))
                account.record(ReadThread(20, "Chủ đề riêng 20", "GPU", 4, 500))
            }
            val restored = ReadingHistory(app, ns, 1)
            val entries = runBlocking { restored.state.first().threads }
            assertEquals(50, entries.size)
            assertEquals(50, entries.distinctBy { it.id }.size)
            assertEquals(listOf(20L, 52L), entries.take(2).map { it.id })
            assertEquals(4 to 500L, restored.position(20))
            assertNull(restored.position(2))
            assertNull(guest.position(20))
            assertNull(other.position(20))
            assertFalse(PreferencesCodec.encode(runBlocking { app.preferences.backup.first() }).contains("Chủ đề riêng"))
            guest.clear()
            assertEquals(4 to 500L, restored.position(20))
            restored.setEnabled(false)
            restored.record(ReadThread(53, "Không lưu", "GPU", 1, 1))
            assertNull(restored.position(20))
            restored.setEnabled(true)
            assertEquals(entries, runBlocking { restored.state.first().threads })
            restored.clear()
            assertTrue(runBlocking { account.state.first().threads.isEmpty() })
            assertNull(account.position(20))
        } finally {
            account.clear()
            prefs.edit().remove("$ns:1:enabled").apply()
        }
    }

    @Test fun continueReadingReopensSavedPostAndShowsOnlyTwoUntilViewAll() {
        val posts = (1..20).joinToString { """{"post_id":${200 + it},"username":"Reader","message":"Nội dung số $it"}""" }
        homeFixture(extra = { path ->
            when (path.substringBefore('?')) {
                "/api/v1/forums/50/threads" -> 200 to """{"threads":[{"thread_id":99,"title":"Chọn card đồ họa"}],"pagination":{"last_page":1}}"""
                "/api/v1/threads/99" -> 200 to """{"thread":{"thread_id":99,"title":"Chọn card đồ họa","Forum":{"title":"GPU"}},"posts":[$posts],"pagination":{"last_page":1}}"""
                else -> null
            }
        }) { fixture ->
            val history = ReadingHistory(app, fixture.repository.origin.namespace, 0)
            val instance = mutableStateOf(0)
            try {
                compose.setContent {
                    androidx.compose.runtime.key(instance.value) {
                        TuiVozApp(null, repositoryOverride = fixture.repository)
                    }
                }
                compose.waitUntil(10000) { compose.onNodeWithText("GPU").isDisplayed() }
                compose.onNodeWithText("GPU").performClick()
                compose.waitUntil(10000) { compose.onNodeWithText("Chọn card đồ họa").isDisplayed() }
                compose.onNodeWithText("Chọn card đồ họa").performClick()
                compose.waitUntil(10000) { compose.onNodeWithText("Nội dung số 1").isDisplayed() }
                compose.onNode(hasScrollToIndexAction()).performScrollToIndex(9)
                compose.waitUntil(5000) { history.position(99) == (1 to 209L) }
                compose.runOnIdle { instance.value++ }
                compose.waitUntil(10000) { compose.onNodeWithText("Đọc tiếp").isDisplayed() }
                compose.onNodeWithText("GPU · Trang 1 · Vừa xong").assertIsDisplayed()
                compose.onNodeWithText("Chọn card đồ họa").performClick()
                compose.waitUntil(10000) { compose.onNodeWithText("Nội dung số 9").isDisplayed() }
                compose.onNodeWithText("Nội dung số 1").assertDoesNotExist()
                pressBack()
                compose.waitUntil(10000) { compose.onNodeWithText("Đọc tiếp").isDisplayed() }
                compose.runOnIdle {
                    history.record(ReadThread(100, "Mẫu A", "CPU", 3, 501))
                    history.record(ReadThread(101, "Mẫu B", "Laptop", 2, 601))
                }
                compose.waitUntil(5000) { compose.onNodeWithText("Mẫu B").isDisplayed() }
                compose.onNodeWithText("Mẫu A").assertIsDisplayed()
                compose.onNodeWithText("Chọn card đồ họa").assertDoesNotExist()
                compose.onNodeWithText("Xem tất cả").performClick()
                compose.waitUntil(5000) { compose.onNodeWithText("Lịch sử đọc").isDisplayed() }
                compose.onNodeWithText("Chọn card đồ họa").performClick()
                compose.waitUntil(10000) { compose.onNodeWithText("Nội dung số 9").isDisplayed() }
                assertEquals(3, fixture.requests.count { it.substringBefore('?') == "/api/v1/threads/99" })
                assertTrue(fixture.requests.none { it.startsWith("/api/v1/posts/") })
            } finally { history.clear() }
        }
    }

    @Test fun privacySettingsHideAndClearLocalReadingHistory() = homeFixture { fixture ->
        val ns = fixture.repository.origin.namespace
        val history = ReadingHistory(app, ns, 0)
        try {
            history.record(ReadThread(99, "Lịch sử mẫu", "GPU", 3, 120))
            compose.setContent { TuiVozApp(null, repositoryOverride = fixture.repository) }
            compose.waitUntil(10000) { compose.onNodeWithText("Lịch sử mẫu").isDisplayed() }
            compose.onNodeWithContentDescription("Cài đặt").performClick()
            compose.waitUntil(5000) { compose.onNodeWithText("Quyền riêng tư").isDisplayed() }
            compose.onNodeWithText("Quyền riêng tư").performClick()
            compose.onNodeWithText("Lưu lịch sử đọc").performScrollTo().assertIsOn().performClick()
            compose.waitUntil(5000) { !runBlocking { history.state.first().enabled } }
            compose.onNodeWithText("Xóa lịch sử đọc").performScrollTo().performClick()
            compose.onNodeWithText("Hủy").performClick()
            assertEquals(1, runBlocking { history.state.first().threads.size })
            compose.onNodeWithText("Xóa lịch sử đọc").performClick()
            compose.onNodeWithText("Xóa").performClick()
            compose.waitUntil(5000) { runBlocking { history.state.first().threads.isEmpty() } }
            compose.onNodeWithContentDescription("Quay lại").performClick()
            compose.waitUntil(5000) { compose.onNodeWithText("Cài đặt").isDisplayed() }
            compose.onNodeWithContentDescription("Quay lại").performClick()
            compose.waitUntil(5000) { compose.onNodeWithText("Tất cả chuyên mục").isDisplayed() }
            compose.onNodeWithText("Đọc tiếp").assertDoesNotExist()
        } finally {
            history.clear()
            app.getSharedPreferences("reading_points", android.content.Context.MODE_PRIVATE).edit().remove("$ns:0:enabled").apply()
        }
    }

    @Test fun signedInHomeReopensSharedDraftWithoutChangingForumDraft() {
        val account = 7272850L
        val message = "Shared ${System.nanoTime()}"
        val forum = """{"message":"Only GPU","target":"50"}"""
        homeFixture(auth = signedIn.replace("user_id\":1", "user_id\":$account")) { fixture ->
            try {
                runBlocking { app.drafts.save(account, "compose:thread", "50", forum) }
                compose.setContent {
                    Box(Modifier.requiredWidth(320.dp)) {
                        TuiVozApp(vn.tuivoz.app.navigation.SharedPayload(message), repositoryOverride = fixture.repository)
                    }
                }
                compose.waitUntil(10000) {
                    runBlocking { app.drafts.restore(account, "compose:thread", "new")?.contains(message) == true }
                }
                compose.onNodeWithText("Đóng").performClick()
                compose.waitUntil(5000) { compose.onAllNodesWithText("Soạn bài").fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithText("Bài mới").assertIsDisplayed()
                compose.onNodeWithContentDescription("Chỉnh sửa trang diễn đàn").assertIsDisplayed()
                compose.onNodeWithText("Soạn bài").assertHeightIsAtLeast(48.dp).assertHasClickAction().performClick()
                compose.waitUntil(5000) { compose.onAllNodesWithText(message).fetchSemanticsNodes().isNotEmpty() }
                compose.onAllNodesWithText(message, substring = true).assertCountEquals(1)
                compose.onNodeWithText("Only GPU").assertDoesNotExist()
                assertEquals(forum, runBlocking { app.drafts.restore(account, "compose:thread", "50") })
                assertTrue(fixture.searchBodies.isEmpty())
            } finally {
                runBlocking {
                    app.drafts.discard(account, "compose:thread", "new")
                    app.drafts.discard(account, "compose:thread", "50")
                }
            }
        }
    }

    @Test fun verifiedGuestHomeShowsDefaultsPinsAndOneTapTargets() {
        homeFixture { fixture ->
            val ns = fixture.repository.origin.namespace
            runBlocking { app.preferences.resetForumHome(ns, 0) }
            try {
                compose.setContent {
                    Box(Modifier.requiredWidth(375.dp)) {
                        TuiVozApp(shared = null, repositoryOverride = fixture.repository)
                    }
                }
                compose.waitUntil(10_000) {
                    compose.onAllNodesWithText("Tất cả chuyên mục").fetchSemanticsNodes().isNotEmpty() &&
                        compose.onAllNodesWithText("GPU").fetchSemanticsNodes().isNotEmpty() &&
                        fixture.requests.any { it == "/api/v1/auth/status" }
                }
                compose.onNodeWithContentDescription("Điểm báo").assertIsDisplayed()
                compose.onNodeWithContentDescription("Chuyện trò linh tinh").assertIsDisplayed()
                compose.onNodeWithContentDescription("Hộp thư").assertIsDisplayed()
                compose.onNodeWithText("Đã ghim").assertDoesNotExist()
                compose.onNodeWithText("Mở chuyên mục rồi chọn Ghim trong menu Thêm.").assertDoesNotExist()
                compose.onNodeWithContentDescription("Tìm kiếm").assertIsDisplayed()
                compose.onNodeWithContentDescription("Chỉnh sửa trang diễn đàn").assertIsDisplayed()
                    .assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
                compose.onNodeWithContentDescription("Soạn bài").assertDoesNotExist()
                compose.onNodeWithText("Soạn bài").assertDoesNotExist()
                compose.onAllNodes(hasContentDescription("Ghim GPU")).assertCountEquals(0)
                compose.onAllNodes(hasContentDescription("Bỏ ghim GPU")).assertCountEquals(0)
                assertTrue("No board or Latest prefetch on home",
                    fixture.requests.none { it.startsWith("/api/v1/forums/") || it.startsWith("/api/v1/threads") })

                compose.onNode(hasText("GPU") and hasClickAction()).performClick()
                compose.waitUntil(10_000) {
                    fixture.requests.any { it.startsWith("/api/v1/forums/50/threads") } &&
                        compose.onAllNodesWithText("Chưa có chủ đề.").fetchSemanticsNodes().isNotEmpty()
                }
                assertEquals(1, fixture.requests.count { it.startsWith("/api/v1/forums/50/threads") })
                compose.onNodeWithContentDescription("Thêm").performClick()
                compose.waitUntil(5_000) {
                    compose.onAllNodesWithText("Ghim GPU").fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithText("Ghim GPU").performClick()
                awaitStored(ns, 0) { it.pinnedIds == listOf(50L) }
                compose.onNodeWithContentDescription("Quay lại").performClick()
                compose.waitUntil(10_000) {
                    compose.onAllNodesWithText("Tất cả chuyên mục").fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithText("Đã ghim").assertIsDisplayed()
                compose.onNode(hasText("GPU") and SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Đã ghim"))
                    .assertIsDisplayed().assertHasClickAction()
                compose.onNodeWithContentDescription("Đã ghim: GPU").assertHeightIsAtLeast(48.dp).performClick()
                compose.waitUntil(10_000) {
                    fixture.requests.count { it.startsWith("/api/v1/forums/50/threads") } == 2 &&
                        compose.onAllNodesWithText("Chưa có chủ đề.").fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithContentDescription("Quay lại").performClick()
                compose.waitUntil(10_000) {
                    compose.onAllNodesWithText("Tất cả chuyên mục").fetchSemanticsNodes().isNotEmpty()
                }

                // Opening a board alone adds nothing to Home.
                compose.onNodeWithText("Laptop").performClick()
                compose.waitUntil(10_000) {
                    fixture.requests.any { it.startsWith("/api/v1/forums/52/threads") }
                }
                compose.waitUntil(5000) { compose.onNodeWithText("Chưa có chủ đề.").isDisplayed() }
                compose.onNodeWithContentDescription("Quay lại").performClick()
                compose.waitUntil(5000) { compose.onNodeWithText("Tất cả chuyên mục").isDisplayed() }
                compose.onNodeWithText("Gần đây").assertDoesNotExist()
                compose.onNodeWithText("Đọc tiếp").assertDoesNotExist()

                // Default middle slots are one-tap destinations when the directory resolves.
                compose.onNodeWithContentDescription("Điểm báo").performClick()
                compose.waitUntil(10_000) {
                    fixture.requests.any { it.startsWith("/api/v1/forums/33/threads") } &&
                        compose.onAllNodes(hasText("Điểm báo") and SemanticsMatcher.keyIsDefined(
                            SemanticsProperties.Heading)).fetchSemanticsNodes().isNotEmpty()
                }
                assertEquals(1, fixture.requests.count { it.startsWith("/api/v1/forums/33/threads") })
                compose.onNodeWithContentDescription("Thêm").performClick()
                compose.waitUntil(5_000) {
                    compose.onAllNodesWithText("Ghim Điểm báo").fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithText("Ghim Điểm báo").performClick()
                awaitStored(ns, 0) { it.pinnedIds.contains(33L) }
                compose.onNodeWithContentDescription("Thêm").performClick()
                compose.waitUntil(5_000) {
                    compose.onAllNodesWithText("Bỏ ghim Điểm báo").fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithText("Bỏ ghim Điểm báo").performClick()
                awaitStored(ns, 0) { !it.pinnedIds.contains(33L) }
                compose.onNodeWithContentDescription("Diễn đàn").performClick()
                compose.waitUntil(10_000) {
                    compose.onAllNodesWithText("Tất cả chuyên mục").fetchSemanticsNodes().isNotEmpty()
                }

                compose.onNodeWithContentDescription("Chuyện trò linh tinh").performClick()
                compose.waitUntil(10_000) {
                    fixture.requests.any { it.startsWith("/api/v1/forums/17/threads") }
                }
                compose.waitUntil(5000) { compose.onNodeWithText("Chưa có chủ đề.").isDisplayed() }
                assertEquals(1, fixture.requests.count { it.startsWith("/api/v1/forums/17/threads") })

                // Switching directly between boards loads the selected board once.
                compose.onNodeWithContentDescription("Điểm báo").performClick()
                compose.waitUntil(5000) { fixture.requests.count { it.startsWith("/api/v1/forums/33/threads") } == 2 }
                assertEquals(2, fixture.requests.count { it.startsWith("/api/v1/forums/33/threads") })
            } finally {
                runBlocking { app.preferences.resetForumHome(ns, 0) }
            }
        }
    }

    @Test fun editorReordersPinsAppliesSlotChangesAndEnforcesSixPinLimit() {
        homeFixture { fixture ->
            val ns = fixture.repository.origin.namespace
            runBlocking {
                app.preferences.updateForumHome(ns, 0) {
                    ForumHomePreferences(pinnedIds = (50L..55L).toList())
                }
            }
            try {
                compose.setContent {
                    Box(Modifier.requiredWidth(375.dp)) {
                        TuiVozApp(shared = null, repositoryOverride = fixture.repository)
                    }
                }
                compose.waitUntil(10_000) {
                    compose.onAllNodesWithText("GPU").fetchSemanticsNodes().isNotEmpty() &&
                        fixture.requests.any { it == "/api/v1/auth/status" }
                }
                val labels = listOf("GPU", "CPU", "Laptop", "Màn hình", "Card đồ họa", "Ổ cứng")
                compose.waitUntil(5000) { compose.onNodeWithContentDescription("Đã ghim: GPU").isDisplayed() }
                val rows = labels.map { compose.onNodeWithContentDescription("Đã ghim: $it").assertIsDisplayed().getUnclippedBoundsInRoot() }
                assertTrue(rows.zipWithNext().all { (a, b) -> a.top < b.top })
                compose.onNodeWithText("Chỉnh sửa").assertIsDisplayed().performClick()
                compose.waitUntil(5_000) {
                    compose.onAllNodesWithText("Thanh điều hướng").fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithText("Đã đủ 6 chuyên mục. Bỏ ghim một mục để thêm.").assertIsDisplayed()
                val nodeRequests = fixture.requests.count { it == "/api/v1/nodes" }

                compose.onNodeWithContentDescription("Vị trí 1: Điểm báo").performClick()
                compose.waitUntil(5_000) {
                    compose.onAllNodesWithText("Tìm chuyên mục").fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithText("Tìm chuyên mục").performTextInput("GPU")
                val result = compose.onNode(hasText("GPU") and hasClickAction() and !hasSetTextAction() and
                    hasAnyAncestor(hasAnyDescendant(hasSetTextAction())))
                compose.waitUntil(5_000) { result.isDisplayed() }
                result.assertIsDisplayed().performClick()
                awaitStored(ns, 0) { it.firstForumId == 50L }
                compose.waitUntil(5_000) {
                    compose.onAllNodesWithText("Thanh điều hướng").fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithContentDescription("Vị trí 1: GPU").assertIsDisplayed()
                assertEquals("Local picker filtering must not fetch", nodeRequests,
                    fixture.requests.count { it == "/api/v1/nodes" })
                assertTrue("Picker must not create a server search",
                    fixture.requests.none { it.startsWith("/api/v1/search") })

                compose.onNodeWithText("Đổi vị trí").performClick()
                awaitStored(ns, 0) { it.firstForumId == 17L && it.secondForumId == 50L }
                compose.onNodeWithContentDescription("Vị trí 1: Chuyện trò linh tinh").assertIsDisplayed()
                compose.onNodeWithContentDescription("Vị trí 2: GPU").assertIsDisplayed()

                compose.onNodeWithText("Dùng mặc định").performClick()
                awaitStored(ns, 0) { it.firstForumId == null && it.secondForumId == null }
                compose.onNodeWithContentDescription("Vị trí 1: Điểm báo").assertIsDisplayed()
                compose.onNodeWithContentDescription("Vị trí 2: Chuyện trò linh tinh").assertIsDisplayed()

                compose.waitForIdle()
                compose.onAllNodesWithText("Lên")[1].performClick()
                awaitStored(ns, 0) { it.pinnedIds.take(2) == listOf(51L, 50L) }
                compose.waitForIdle()
                compose.onAllNodesWithText("Bỏ ghim")[0].performClick()
                awaitStored(ns, 0) { it.pinnedIds == listOf(50L, 52L, 53L, 54L, 55L) }
                compose.onAllNodesWithText("Đóng").assertCountEquals(0)
            } finally {
                runBlocking { app.preferences.resetForumHome(ns, 0) }
            }
        }
    }

    @Test fun legacyLinksStayInBackupWhileHomeOpensEditorDirectly() = homeFixture { fixture ->
        val original = runBlocking { app.preferences.backup.first().settings.navShortcuts }
        val legacy = listOf(Shortcut("Chủ đề cũ", "/t/444?page=2"))
        try {
            runBlocking { app.preferences.update { it.copy(settings = it.settings.copy(navShortcuts = legacy)) } }
            compose.setContent { TuiVozApp(null, repositoryOverride = fixture.repository) }
            val edit = compose.onNodeWithContentDescription("Chỉnh sửa trang diễn đàn")
            compose.waitUntil(10000) { edit.isDisplayed() && compose.onNodeWithText("GPU").isDisplayed() }
            compose.onNodeWithContentDescription("Thêm").assertDoesNotExist()
            edit.performClick()
            compose.waitUntil(5000) { compose.onNodeWithText("Thanh điều hướng").isDisplayed() }
            compose.onNodeWithText("Thêm chuyên mục").performScrollTo().assertIsEnabled()
            compose.onNodeWithText("Lối tắt").assertDoesNotExist()
            pressBack()
            val settings = compose.onNode(hasContentDescription("Cài đặt") and hasClickAction() and isEnabled())
            compose.waitUntil(5000) {
                compose.onAllNodesWithText("Thanh điều hướng").fetchSemanticsNodes().isEmpty() && settings.isDisplayed()
            }
            settings.performClick()
            compose.waitUntil(5000) { compose.onNodeWithText("Duyệt diễn đàn").isDisplayed() }
            compose.onNodeWithText("Duyệt diễn đàn").performClick()
            compose.onNodeWithText("Tên người thả cảm xúc").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Lối tắt trên trang diễn đàn").assertDoesNotExist()
            compose.onNodeWithText("Thêm lối tắt").assertDoesNotExist()
            compose.onNodeWithText("Chủ đề cũ", substring = true).assertDoesNotExist()
            val exported = PreferencesCodec.encode(runBlocking { app.preferences.backup.first() })
            assertEquals(legacy, PreferencesCodec.decode(exported).settings.navShortcuts)
        } finally {
            runBlocking { app.preferences.update { it.copy(settings = it.settings.copy(navShortcuts = original)) } }
        }
    }

    @Test fun pendingIdentityWithholdsPersonalDataAndWrites() {
        homeFixture(auth = unverified) { fixture ->
            val ns = fixture.repository.origin.namespace
            val history = ReadingHistory(app, ns, 0)
            history.record(ReadThread(99, "Chủ đề cá nhân", "CPU", 1, 35))
            runBlocking {
                app.preferences.updateForumHome(ns, 0) {
                    ForumHomePreferences(pinnedIds = listOf(50L))
                }
            }
            try {
                compose.setContent {
                    Box(Modifier.requiredWidth(375.dp)) {
                        TuiVozApp(shared = null, repositoryOverride = fixture.repository)
                    }
                }
                compose.waitUntil(10_000) {
                    compose.onAllNodesWithText("GPU").fetchSemanticsNodes().isNotEmpty() &&
                        fixture.requests.any { it == "/api/v1/auth/status" }
                }
                Thread.sleep(300)
                compose.waitForIdle()
                compose.onNodeWithContentDescription("Ghim GPU").assertDoesNotExist()
                compose.onNodeWithContentDescription("Bỏ ghim GPU").assertDoesNotExist()
                compose.onNodeWithText("Mở chuyên mục rồi chọn Ghim trong menu Thêm.").assertDoesNotExist()
                compose.onNodeWithText("Gần đây").assertDoesNotExist()
                compose.onNodeWithText("Đọc tiếp").assertDoesNotExist()
                compose.onNodeWithText("Chủ đề cá nhân").assertDoesNotExist()
                compose.onNodeWithContentDescription("Chỉnh sửa trang diễn đàn").assertDoesNotExist()
                compose.onNodeWithContentDescription("Đã ghim: GPU").assertDoesNotExist()
                compose.onNodeWithContentDescription("GPU").assertDoesNotExist()
                runBlocking {
                    val stored = app.preferences.forumHome(ns, 0).first()
                    assertEquals(listOf(50L), stored.pinnedIds)
                }
            } finally {
                history.clear()
                runBlocking { app.preferences.resetForumHome(ns, 0) }
            }
        }
    }

    @Test fun boardRetryLeavesReadingHistoryEmpty() {
        val attempts = AtomicInteger()
        homeFixture(extra = { path ->
            if (path.startsWith("/api/v1/forums/33/threads")) {
                if (attempts.getAndIncrement() == 0) 503 to """{"errors":[{"message":"Lỗi tải mẫu"}]}"""
                else emptyThreads()
            } else null
        }) { fixture ->
            val ns = fixture.repository.origin.namespace
            runBlocking { app.preferences.resetForumHome(ns, 0) }
            try {
                compose.setContent {
                    Box(Modifier.requiredWidth(375.dp)) {
                        TuiVozApp(shared = null, repositoryOverride = fixture.repository)
                    }
                }
                compose.waitUntil(10_000) {
                    compose.onAllNodesWithText("Tất cả chuyên mục").fetchSemanticsNodes().isNotEmpty() &&
                        fixture.requests.any { it == "/api/v1/auth/status" }
                }
                compose.onNodeWithContentDescription("Điểm báo").performClick()
                compose.waitUntil(10_000) {
                    fixture.requests.any { it.startsWith("/api/v1/forums/33/threads") } &&
                        compose.onAllNodesWithText("Thử lại").fetchSemanticsNodes().isNotEmpty()
                }
                compose.waitForIdle()
                val history = ReadingHistory(app, ns, 0)
                assertTrue(runBlocking { history.state.first().threads.isEmpty() })

                compose.onNodeWithText("Thử lại").performClick()
                compose.waitUntil(5000) { compose.onNodeWithText("Chưa có chủ đề.").isDisplayed() }
                assertTrue(runBlocking { history.state.first().threads.isEmpty() })
                assertEquals(2, fixture.requests.count { it.startsWith("/api/v1/forums/33/threads") })
            } finally {
                runBlocking { app.preferences.resetForumHome(ns, 0) }
            }
        }
    }

    @Test fun loadedTopicFinderKeepsServerOrderIsLazyAndDoesNotSearchTheServer() {
        val topics = (1..40).joinToString(",") { id ->
            val title = when (id) { 1 -> "Finder A"; 2 -> "Finder B"; 3 -> "Finder C"; else -> "Shared fixture $id" }
            """{"thread_id":$id,"title":"$title","prefix":"Shared"}"""
        }
        homeFixture(extra = { path ->
            when {
                path.startsWith("/api/v1/forums/33/threads") -> 200 to
                    """{"threads":[$topics],"pagination":{"last_page":1}}"""
                path.startsWith("/api/v1/threads/") -> 200 to """{"thread":{"thread_id":3,"title":"Finder C"},"posts":[],"pagination":{"last_page":1}}"""
                else -> null
            }
        }) { fixture ->
            var openedThread: Long? = null
            val results = (listOf(1, 3, 2) + (4..40)).map { id ->
                val title = when (id) { 1 -> "Finder A"; 2 -> "Finder B"; 3 -> "Finder C"; else -> "Shared fixture $id" }
                vn.tuivoz.app.data.api.ThreadEntry(id.toLong(), title, prefix = "Shared")
            }
            compose.setContent {
                TuiVozTheme {
                    vn.tuivoz.app.ui.components.ForumTopicFinderContent(
                        query = "shared", onQueryChange = {}, results = results,
                        onSelect = { openedThread = it }
                    )
                }
            }
            compose.waitUntil(5_000) { compose.onAllNodesWithText("[Shared] Finder A").fetchSemanticsNodes().isNotEmpty() }
            val beforeSearch = fixture.requests.size
            compose.onAllNodesWithText("Shared fixture 40").assertCountEquals(0)
            compose.onNodeWithText("[Shared] Finder A").assertIsDisplayed()
            compose.onNode(hasScrollToIndexAction()).performScrollToIndex(39)
            compose.onNodeWithText("[Shared] Shared fixture 40").assertIsDisplayed()
            compose.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
            compose.onNodeWithText("[Shared] Finder B").assertIsDisplayed()
            compose.onNodeWithText("[Shared] Finder C").assertIsDisplayed()
            val reordered = compose.onNodeWithText("[Shared] Finder C").getUnclippedBoundsInRoot().top <
                compose.onNodeWithText("[Shared] Finder B").getUnclippedBoundsInRoot().top
            assertTrue("Finder results preserve refreshed server order", reordered)
            assertEquals("Finder is local", beforeSearch, fixture.requests.size)
            compose.onNodeWithText("[Shared] Finder C").performClick()
            compose.runOnIdle { assertEquals(3L, openedThread) }
            compose.onNodeWithText("Tìm theo tiêu đề hoặc nhãn").assertIsDisplayed()
        }
    }

    @Test fun forumOverflowPinActionSharesStateWithHome() {
        homeFixture { fixture ->
            val ns = fixture.repository.origin.namespace
            runBlocking { app.preferences.resetForumHome(ns, 0) }
            try {
                compose.setContent {
                    Box(Modifier.requiredWidth(375.dp)) {
                        TuiVozApp(shared = null, repositoryOverride = fixture.repository)
                    }
                }
                compose.waitUntil(10_000) {
                    compose.onAllNodesWithText("Tất cả chuyên mục").fetchSemanticsNodes().isNotEmpty() &&
                        fixture.requests.any { it == "/api/v1/auth/status" }
                }
                compose.onNodeWithContentDescription("Điểm báo").performClick()
                compose.waitUntil(10_000) {
                    fixture.requests.any { it.startsWith("/api/v1/forums/33/threads") } &&
                        compose.onAllNodesWithText("Chưa có chủ đề.").fetchSemanticsNodes().isNotEmpty()
                }
                compose.onAllNodes(hasContentDescription("Ghim Điểm báo")).assertCountEquals(0)
                compose.onNodeWithContentDescription("Thêm").performClick()
                compose.waitUntil(5_000) {
                    compose.onAllNodesWithText("Ghim Điểm báo").fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithText("Ghim Điểm báo").performClick()
                awaitStored(ns, 0) { it.pinnedIds == listOf(33L) }

                compose.onNodeWithContentDescription("Thêm").performClick()
                compose.waitUntil(5_000) {
                    compose.onAllNodesWithText("Bỏ ghim Điểm báo").fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithText("Bỏ ghim Điểm báo").performClick()
                awaitStored(ns, 0) { it.pinnedIds.isEmpty() }
                compose.onNodeWithContentDescription("Thêm").performClick()
                compose.waitUntil(5_000) {
                    compose.onAllNodesWithText("Ghim Điểm báo").fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithText("Ghim Điểm báo").performClick()
                awaitStored(ns, 0) { it.pinnedIds == listOf(33L) }
                compose.onNodeWithContentDescription("Thêm").performClick()
                compose.waitUntil(5_000) {
                    compose.onAllNodesWithText("Bỏ ghim Điểm báo").fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNode(hasText("Bỏ ghim Điểm báo") and SemanticsMatcher.expectValue(
                    SemanticsProperties.StateDescription, "Đã chọn")).assertIsDisplayed()
                pressBack()
                val home = compose.onNode(hasContentDescription("Diễn đàn") and hasClickAction() and isEnabled())
                compose.waitUntil(5_000) {
                    compose.onAllNodesWithText("Bỏ ghim Điểm báo").fetchSemanticsNodes().isEmpty() &&
                        (compose.onAllNodesWithText("Tất cả chuyên mục").fetchSemanticsNodes().isNotEmpty() ||
                            (compose.onNodeWithText("Chưa có chủ đề.").isDisplayed() && home.isDisplayed()))
                }
                if (compose.onAllNodesWithText("Tất cả chuyên mục").fetchSemanticsNodes().isEmpty()) {
                    home.performClick()
                    compose.waitUntil(10_000) {
                        compose.onAllNodesWithText("Tất cả chuyên mục").fetchSemanticsNodes().isNotEmpty()
                    }
                }
                compose.onAllNodesWithText("Mở chuyên mục rồi chọn Ghim trong menu Thêm.").assertCountEquals(0)
            } finally {
                runBlocking { app.preferences.resetForumHome(ns, 0) }
            }
        }
    }

    @Test fun scopedChoicesDoNotLeakAcrossRepositoriesOnTheSameAccount() {
        val repository = mutableStateOf<vn.tuivoz.app.data.api.TuiVozRepository?>(null)
        homeFixture(auth = signedIn, extra = { path ->
            if (path.startsWith("/api/v1/forums/")) emptyThreads() else null
        }) { first ->
            homeFixture(auth = signedIn, extra = { path ->
                if (path.startsWith("/api/v1/forums/")) emptyThreads() else null
            }) { second ->
                val firstNs = first.repository.origin.namespace
                val secondNs = second.repository.origin.namespace
                assertNotEquals(firstNs, secondNs)
                runBlocking {
                    app.preferences.updateForumHome(firstNs, 1) {
                        ForumHomePreferences(firstForumId = 50, pinnedIds = listOf(52))
                    }
                    app.preferences.updateForumHome(secondNs, 1) {
                        ForumHomePreferences(firstForumId = 53, pinnedIds = listOf(54))
                    }
                }
                try {
                    val backup = PreferencesCodec.encode(runBlocking { app.preferences.backup.first() })
                    assertFalse("Personal home selections stay out of backups", backup.contains("forum_home"))
                    assertFalse(backup.contains("pinnedIds"))

                    repository.value = first.repository
                    compose.setContent {
                        Box(Modifier.requiredWidth(375.dp)) {
                            TuiVozApp(shared = null, repositoryOverride = repository.value)
                        }
                    }
                    compose.waitUntil(10_000) {
                        fixtureLoaded(first) &&
                            compose.onAllNodesWithContentDescription("GPU").fetchSemanticsNodes().isNotEmpty()
                    }
                    compose.onNodeWithContentDescription("Laptop").assertDoesNotExist()
                    compose.onNodeWithContentDescription("Card đồ họa").assertDoesNotExist()
                    compose.onNodeWithContentDescription("GPU").assertIsDisplayed()

                    compose.runOnIdle { repository.value = second.repository }
                    compose.waitForIdle()
                    // The prior scope's selection disappears before the next scope resolves.
                    compose.onNodeWithContentDescription("Laptop").assertDoesNotExist()
                    compose.onNodeWithContentDescription("GPU").assertDoesNotExist()
                    compose.waitUntil(10_000) {
                        fixtureLoaded(second) &&
                            compose.onAllNodesWithContentDescription("Màn hình").fetchSemanticsNodes().isNotEmpty()
                    }
                    compose.onNodeWithContentDescription("Card đồ họa").assertDoesNotExist()
                    compose.onNodeWithContentDescription("Màn hình").assertIsDisplayed()
                    compose.onNodeWithContentDescription("GPU").assertDoesNotExist()

                    compose.runOnIdle { repository.value = first.repository }
                    compose.waitUntil(10_000) {
                        fixtureLoaded(first) &&
                            compose.onAllNodesWithContentDescription("GPU").fetchSemanticsNodes().isNotEmpty()
                    }
                    compose.onNodeWithContentDescription("Laptop").assertDoesNotExist()
                    compose.onNodeWithContentDescription("GPU").assertIsDisplayed()
                    compose.onNodeWithContentDescription("Card đồ họa").assertDoesNotExist()
                    compose.onNodeWithContentDescription("Màn hình").assertDoesNotExist()

                    runBlocking {
                        assertEquals(ForumHomePreferences(firstForumId = 50, pinnedIds = listOf(52)),
                            app.preferences.forumHome(firstNs, 1).first())
                        assertEquals(ForumHomePreferences(firstForumId = 53, pinnedIds = listOf(54)),
                            app.preferences.forumHome(secondNs, 1).first())
                    }
                } finally {
                    runBlocking {
                        app.preferences.resetForumHome(firstNs, 1)
                        app.preferences.resetForumHome(secondNs, 1)
                    }
                }
            }
        }
    }

    private fun fixtureLoaded(fixture: ForumReadFixture): Boolean =
        fixture.requests.any { it == "/api/v1/nodes" } && fixture.requests.any { it == "/api/v1/auth/status" }
}
