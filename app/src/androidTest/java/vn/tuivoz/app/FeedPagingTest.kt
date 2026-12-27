package vn.tuivoz.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import vn.tuivoz.app.data.filters.FilterCondition
import vn.tuivoz.app.data.filters.FilterRule
import vn.tuivoz.app.data.preferences.DisplayPreferences
import vn.tuivoz.app.ui.components.FeedPageBar
import vn.tuivoz.app.ui.components.ForumDirectorySnapshot
import vn.tuivoz.app.data.api.ForumEntry
import vn.tuivoz.app.ui.screens.ConversationScreen
import vn.tuivoz.app.ui.screens.ForumMode
import vn.tuivoz.app.ui.screens.ForumScreen
import vn.tuivoz.app.ui.screens.InboxScreen
import vn.tuivoz.app.ui.screens.SearchScreen
import vn.tuivoz.app.ui.theme.TuiVozTheme

class FeedPagingTest {
    @Test fun childRowsKeepTheirLocalIndicesAndTopicPageBoundaries() {
        listOf(0 to (1 to 0), 1 to (1 to 1), 20 to (1 to 20), 21 to (1 to 21), 22 to (2 to 2)).forEach { (index, expected) ->
            val position = vn.tuivoz.app.ui.screens.ForumPosition(1, index, 12, childCount = 2)
            position.record(0, 0, childCount = 2)
            position.record(1, 20, childCount = 2)
            position.keepVisiblePage()
            assertEquals(expected.first, position.page)
            assertEquals(expected.second, position.list.firstVisibleItemIndex)
            assertEquals(12, position.list.firstVisibleItemScrollOffset)
        }
    }

    private lateinit var compose: ComposeContentTestRule
    @get:Rule val composeRule = composeTestRule { compose = it }

    @Test fun latestSurvivesDirectoryCompletion() = latestDuringDirectoryChange(false)
    @Test fun latestSurvivesDirectoryError() = latestDuringDirectoryChange(true)

    @QueueEffects
    @Test fun boardLoadSurvivesDirectoryMetadataAndChildChanges() = withPreferences("off") {
        val directory = mutableStateOf(ForumDirectorySnapshot(loading = false, error = "Missing board"))
        val gate = CountDownLatch(1)
        val board = ForumEntry(50, "Old board")
        ForumReadFixture {
            if (gate.await(10, TimeUnit.SECONDS)) topics(1) else 504 to "{}"
        }.use { fixture ->
            try {
                compose.setContent { TuiVozTheme {
                    ForumScreen(fixture.repository, forumId = 50, onReply = { _, _ -> }, directory = directory.value, railChrome = true)
                } }
                awaitText("Missing board")
                compose.runOnIdle { directory.value = ForumDirectorySnapshot(listOf(board), loading = true) }
                compose.waitUntil(8000) { fixture.pages().isNotEmpty() }
                compose.runOnIdle {
                    directory.value = ForumDirectorySnapshot(listOf(board.copy(title = "New board"),
                        ForumEntry(51, "Child", parent = 50, depth = 1)), loading = false, error = "Offline", loaded = true)
                }
                awaitText("New board")
            } finally { gate.countDown() }
            awaitText("Child")
            awaitText("Fixture topic 1")
            compose.runOnIdle { directory.value = ForumDirectorySnapshot(listOf(board), loading = false, loaded = true) }
            compose.onNodeWithText("Child").assertDoesNotExist()
            assertEquals(listOf(1), fixture.pages())
            compose.onNodeWithContentDescription("Làm mới danh sách").performClick()
            compose.waitUntil(8000) { fixture.pages().size >= 2 }
            assertEquals(listOf(1, 1), fixture.pages())
        }
    }

    private fun latestDuringDirectoryChange(failed: Boolean) = withPreferences("off") {
        val directory = mutableStateOf(ForumDirectorySnapshot(loading = true))
        val gate = CountDownLatch(1)
        ForumReadFixture {
            if (gate.await(10, TimeUnit.SECONDS)) topics(1) else 504 to "{}"
        }.use { fixture ->
            try {
                compose.setContent { TuiVozTheme {
                    ForumScreen(fixture.repository, listKind = ForumMode.LATEST, onReply = { _, _ -> }, directory = directory.value)
                } }
                compose.waitUntil(8000) { fixture.pages().isNotEmpty() }
                compose.runOnIdle {
                    directory.value = if (failed) ForumDirectorySnapshot(loading = false, error = "Offline")
                    else ForumDirectorySnapshot(listOf(ForumEntry(50, "GPU")), loading = false, loaded = true)
                }
                compose.waitForIdle()
            } finally { gate.countDown() }
            awaitText("Fixture topic 1")
            compose.onNodeWithText("Fixture topic 1").assertIsDisplayed()
            compose.onNodeWithContentDescription("Đang tải…").assertDoesNotExist()
            assertEquals(listOf(1), fixture.pages())
        }
    }

    @Test fun nextReplacesAppendedRangeWithFollowingPage() = withLatest("manual", response = {
        200 to topics(it).second.replace("last_page\":4", "last_page\":3")
    }) { fixture ->
        awaitText("Tải thêm")
        compose.onNodeWithText("Tải thêm").performClick()
        awaitCount("Đã tải trang 1 đến 2 trên 3")
        compose.onNodeWithContentDescription("Trang sau").performClick()
        compose.waitUntil(8000) { fixture.pages().size >= 3 }
        assertEquals(listOf(1, 2, 3), fixture.pages())
        awaitCount("Trang 3 trên 3")
        compose.onNodeWithContentDescription("Trang sau").assertIsNotEnabled()
        compose.onNodeWithText("Fixture topic 2").assertDoesNotExist()
    }

    @Test fun manualAppendRetriesOnlyTheFailedPageAndKeepsTheWindow() {
        val attempts = AtomicInteger()
        withLatest("manual", response = { page ->
            if (page == 3 && attempts.incrementAndGet() == 1) 500 to "{}" else topics(page)
        }) { fixture ->
            awaitText("Fixture topic 1")
            val offeredNext = compose.onAllNodesWithContentDescription("Trang sau").fetchSemanticsNodes().isNotEmpty()
            compose.onNodeWithText("Tải thêm").performTouchInput { click(); click() }
            awaitCount("Đã tải trang 1 đến 2 trên 4")
            assertEquals(true, offeredNext)
            compose.onNodeWithText("Fixture topic 1").assertExists()
            assertEquals(listOf(1, 2), fixture.pages())
            compose.onNodeWithText("Tải thêm").performClick()
            awaitText("Thử lại")
            compose.onNode(hasContentDescription("Đã tải trang 1 đến 2 trên 4", substring = true)).assertIsDisplayed()
            compose.onNodeWithText("Thử lại").performClick()
            awaitCount("Đã tải trang 1 đến 3 trên 4")
            assertEquals(listOf(1, 2, 3, 3), fixture.pages())
        }
    }

    @Test fun orderOnlyRefreshPublishesTheLatestServerOrder() {
        val responses = AtomicInteger()
        val first = """{"threads":[{"thread_id":1,"title":"Order A"},{"thread_id":2,"title":"Order B"},{"thread_id":3,"title":"Order C"}],"pagination":{"last_page":1}}"""
        val reordered = """{"threads":[{"thread_id":1,"title":"Order A"},{"thread_id":3,"title":"Order C"},{"thread_id":2,"title":"Order B"}],"pagination":{"last_page":1}}"""
        withLatest("off", response = { page ->
            if (page != 1) topics(page) else 200 to if (responses.incrementAndGet() == 1) first else reordered
        }) { fixture ->
            awaitText("Order A")
            compose.onNode(hasScrollToIndexAction()).performTouchInput { swipeDown() }
            compose.waitUntil(8_000) { fixture.pages().count { it == 1 } == 2 }
            compose.waitUntil(8_000) {
                compose.onNodeWithText("Order C").getUnclippedBoundsInRoot().top <
                    compose.onNodeWithText("Order B").getUnclippedBoundsInRoot().top
            }
            assertEquals(2, fixture.pages().count { it == 1 })
        }
    }

    @Test fun automaticStopsOnDuplicatePageAndResumesAfterExplicitAppend() =
        withLatest("on", response = { page -> topics(if (page == 2) 1 else page) }) { fixture ->
            awaitCount("Đã tải trang 1 đến 2 trên 4")
            awaitText("Tải thêm")
            assertEquals(listOf(1, 2), fixture.pages())
            compose.onNodeWithText("Tải thêm").performClick()
            awaitCount("Đã tải trang 1 đến 4 trên 4")
            compose.onNodeWithText("Tải thêm").assertDoesNotExist()
            assertEquals(listOf(1, 2, 3, 4), fixture.pages())
        }

    @Test fun automaticEmptyFirstPageOffersExplicitContinuation() =
        withLatest("on", response = { page ->
            if (page == 1) 200 to """{"threads":[],"pagination":{"last_page":4}}""" else topics(page)
        }) { fixture ->
            awaitText("Chưa có chủ đề.")
            compose.onNodeWithText("Tải thêm").assertIsDisplayed()
            assertEquals(listOf(1), fixture.pages())
        }

    @Test fun automaticDeletedPageWaitsForExplicitAppendEvenIfRulesChange() {
        val filter = FilterRule(scopes = listOf("threads"), action = "delete",
            conditions = listOf(FilterCondition("thread_title", value = "Fixture topic 2")))
        withLatest("on", listOf(filter)) { fixture ->
            awaitCount("Đã tải trang 1 đến 2 trên 4")
            awaitText("Tải thêm")
            runBlocking { app.preferences.update { it.copy(filters = emptyList()) } }
            awaitText("Fixture topic 2")
            compose.onNodeWithText("Tải thêm").assertIsDisplayed()
            assertEquals(listOf(1, 2), fixture.pages())
            compose.onNodeWithText("Tải thêm").performClick()
            awaitCount("Đã tải trang 1 đến 4 trên 4")
            assertEquals(listOf(1, 2, 3, 4), fixture.pages())
        }
    }

    @Test fun replacementCanJumpToLastWithoutAppendOrOvershooting() = withLatest("off") { fixture ->
        awaitCount("Trang 1 trên 4")
        compose.onNodeWithText("Tải thêm").assertDoesNotExist()
        compose.onNodeWithContentDescription("Đến trang, Trang 1 trên 4").performClick()
        compose.onNodeWithContentDescription("Trang cuối").performTouchInput { click(); click() }
        awaitCount("Trang 4 trên 4")
        compose.onNodeWithContentDescription("Trang sau").assertIsNotEnabled()
        compose.onNodeWithText("Cuối").assertDoesNotExist()
        assertEquals(listOf(1, 4), fixture.pages())
    }

    @Test fun boardPagerReclaimsSpaceAndReturnsAtEndWithoutCoveringRows() = withPreferences("off") {
        ForumReadFixture { path ->
            when (path.substringBefore('?')) {
                "/api/v1/nodes" -> 200 to """{"nodes":[{"node_id":50,"node_type_id":"Forum","title":"GPU"}]}"""
                "/api/v1/forums/50/threads" -> if (pageNumber(path) == 1) longTopics(1) else topics(4)
                else -> 200 to "{}"
            }
        }.use { fixture ->
            compose.setContent {
                TuiVozTheme { ForumScreen(fixture.repository, forumId = 50, onReply = { _, _ -> }) }
            }
            awaitText("Topic 1/1")
            val list = compose.onNode(hasScrollToIndexAction())
            val pager = compose.onNodeWithContentDescription("Trang sau")
            val expanded = list.getUnclippedBoundsInRoot()
            val slot = pager.getUnclippedBoundsInRoot()
            val distance = with(compose.density) { 120.dp.toPx() }
            list.performTouchInput { swipe(center, center.copy(y = center.y - distance), durationMillis = 600) }
            val hidden = list.getUnclippedBoundsInRoot()
            pager.assertDoesNotExist()
            compose.onNodeWithText("GPU").assertDoesNotExist()
            assertEquals((slot.bottom - slot.top).value, (hidden.bottom - expanded.bottom).value, 1f)
            list.performScrollToIndex(19)
            val last = compose.onNodeWithText("Topic 1/20").assertIsDisplayed()
            val end = last.getUnclippedBoundsInRoot()
            val restored = pager.assertIsDisplayed().getUnclippedBoundsInRoot()
            assertEquals(hidden.top, list.getUnclippedBoundsInRoot().top)
            assertEquals(expanded.bottom, list.getUnclippedBoundsInRoot().bottom)
            assertTrue(end.bottom <= restored.top)
            compose.mainClock.advanceTimeBy(500)
            assertEquals(end, last.getUnclippedBoundsInRoot())
            assertEquals(restored, pager.getUnclippedBoundsInRoot())
            // Reducing the viewport during a slow reverse must not hide the pager again.
            list.performTouchInput {
                down(center)
                moveTo(center.copy(y = center.y + distance / 3), delayMillis = 150)
            }
            try {
                compose.mainClock.advanceTimeBy(200)
                val partial = list.getUnclippedBoundsInRoot()
                assertTrue(partial.top > hidden.top && partial.top < expanded.top)
                assertEquals(restored, pager.assertIsDisplayed().getUnclippedBoundsInRoot())
            } finally { list.performTouchInput { up() } }
            compose.onNodeWithContentDescription("Đến trang, Trang 1 trên 4").performClick()
            compose.onNodeWithContentDescription("Trang cuối").assertIsDisplayed().performClick()
            awaitCount("Trang 4 trên 4")
            list.performTouchInput { swipeUp() }
            compose.onNodeWithContentDescription("Trang trước").assertIsDisplayed().assertIsEnabled()
            compose.onNodeWithText("GPU").assertIsDisplayed()
        }
    }

    @Test fun restoredAppendStartsAtTheVisiblePage() {
        val tester = StateRestorationTester(compose)
        withLatest("manual", tester = tester, response = ::longTopics) { fixture ->
            scrollToAppendedTopic()
            tester.emulateSavedInstanceStateRestore()
            awaitText("Topic 2/4")
            assertEquals(listOf(1, 2, 2), fixture.pages())
        }
    }

    @Test fun switchingToReplacementKeepsTheVisiblePageAndLocalIndex() =
        withLatest("manual", response = ::longTopics) { fixture ->
            scrollToAppendedTopic()
            runBlocking { app.preferences.update { it.copy(settings = it.settings.copy(infiniteScroll = "off")) } }
            awaitCount("Trang 2 trên 4")
            awaitText("Topic 2/4")
            compose.onNodeWithText("Tải thêm").assertDoesNotExist()
            assertEquals(listOf(1, 2, 2), fixture.pages())
        }

    @Test fun deletedRowsShowAnExplanationAndCanBeRestoredLocally() {
        val rule = FilterRule(scopes = listOf("threads"), action = "delete", conditions = listOf(FilterCondition("thread_title", value = "Fixture topic")))
        withLatest("manual", listOf(rule)) { fixture ->
            awaitText("Bộ lọc đã loại bỏ tất cả nội dung trên trang này.", substring = true)
            compose.onNodeWithText("Fixture topic 1").assertDoesNotExist()
            compose.onNodeWithText("Tải thêm").assertIsDisplayed()
            runBlocking { app.preferences.update { it.copy(filters = emptyList()) } }
            awaitText("Fixture topic 1")
            assertEquals(listOf(1), fixture.pages())
        }
    }

    @Test fun retainedInboxAtStart() = checkRetainedRows(conversation = false, index = 0)
    @Test fun retainedInboxScrolled() = checkRetainedRows(conversation = false, index = 10)
    @Test fun retainedConversationAtStart() = checkRetainedRows(conversation = true, index = 0)
    @Test fun retainedConversationScrolled() = checkRetainedRows(conversation = true, index = 10)

    private fun checkRetainedRows(conversation: Boolean, index: Int) {
        val release = CountDownLatch(1)
        val revision = mutableStateOf(0)
        val calls = AtomicInteger()
        val rows = (1..30).joinToString { id ->
            if (conversation) """{"message_id":$id,"message":"Row $id","username":"Alice"}"""
            else """{"alert_id":$id,"alert_text":"Row $id","User":{"username":"Alice"}}"""
        }
        val data = if (conversation) """{"conversation":{"conversation_id":9},"messages":[$rows],"pagination":{"last_page":1}}"""
            else """{"alerts":[$rows],"pagination":{"last_page":1}}"""
        val progress = SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.ProgressBarRangeInfo)
        val reload = "Tải lại để kiểm tra nội dung"
        ForumReadFixture {
            if (calls.incrementAndGet() == 2) release.await(10, TimeUnit.SECONDS)
            200 to data
        }.use { fixture ->
            compose.setContent {
                TuiVozTheme {
                    if (conversation) ConversationScreen(fixture.repository, 9, {}, {})
                    else InboxScreen(fixture.repository, revision = revision.value)
                }
            }
            awaitText("Row 1")
            val list = compose.onNode(hasScrollToIndexAction())
            if (index > 0) list.performScrollToIndex(index)
            fun positions(): List<Float> {
                val viewport = list.getUnclippedBoundsInRoot()
                val row = compose.onNodeWithText("Row ${index + 1}", useUnmergedTree = true).getUnclippedBoundsInRoot()
                return listOf(viewport.top.value, viewport.bottom.value, row.top.value)
            }
            val before = positions()
            var reloadDisabled = false
            val pending = try {
                if (conversation) compose.onNodeWithText(reload).performClick()
                else compose.runOnIdle { revision.value++ }
                compose.waitUntil(5000) { calls.get() == 2 }
                compose.onAllNodes(progress, useUnmergedTree = true).assertCountEquals(1)
                compose.onNodeWithContentDescription("Đang tải…").assertDoesNotExist()
                val bounds = positions()
                compose.mainClock.advanceTimeBy(160)
                assertEquals(bounds, positions())
                compose.onAllNodes(progress, useUnmergedTree = true).assertCountEquals(1)
                if (conversation) reloadDisabled = compose.onNode(hasText(reload) and isNotEnabled()).isDisplayed()
                bounds
            } finally { release.countDown() }
            compose.waitUntil(5000) { compose.onAllNodes(progress).fetchSemanticsNodes().isEmpty() }
            val settled = positions()
            android.util.Log.i("RetainedRows", "conversation=$conversation index=$index $before -> $pending -> $settled")
            for (i in before.indices) {
                assertEquals("$before -> $pending -> $settled", before[i], pending[i], 1f)
                assertEquals(before[i], settled[i], 1f)
            }
            if (conversation) {
                assertEquals(true, reloadDisabled)
                compose.onNodeWithText(reload).assertIsEnabled()
            }
            assertEquals(2, fixture.requests.size)
            assertEquals(fixture.requests.first(), fixture.requests.last())
        }
    }

    @Test fun inboxTabClearsOldTotalAndShowsEmptyAfterLoading() {
        val release = CountDownLatch(1)
        withPreferences("manual") {
            ForumReadFixture { path ->
                when (path.substringBefore('?')) {
                    "/api/v1/alerts" -> 200 to """{"alerts":[],"pagination":{"last_page":3}}"""
                    "/api/v1/conversations" -> {
                        release.await(8, TimeUnit.SECONDS)
                        200 to """{"conversations":[],"pagination":{"last_page":1}}"""
                    }
                    else -> 404 to "{}"
                }
            }.use { fixture ->
                try {
                    compose.setContent { TuiVozTheme { InboxScreen(fixture.repository) } }
                    awaitText("Chưa có thông báo.")
                    awaitCount("Trang 1 trên 3")
                    compose.onNodeWithText("Tin nhắn").performClick()
                    compose.onNodeWithContentDescription("Đang tải…").assertIsDisplayed()
                    compose.onNodeWithContentDescription("Trang 1 trên 3").assertDoesNotExist()
                    release.countDown()
                    awaitText("Chưa có hội thoại.")
                    compose.onNodeWithText("Tiếp").assertDoesNotExist()
                    assertEquals(listOf("/api/v1/alerts?page=1", "/api/v1/conversations?page=1"), fixture.requests)
                } finally {
                    release.countDown()
                }
            }
        }
    }

    @Test fun conversationRetryShowsMixedRowsAndCanRevealHiddenContent() {
        val attempts = AtomicInteger()
        val hidden = postRule("hide", "Hidden reply")
        val deleted = postRule("delete", "Deleted reply")
        withPreferences("manual", listOf(hidden, deleted)) {
            ForumReadFixture { path ->
                if (!path.startsWith("/api/v1/conversations/9")) 404 to "{}"
                else if (attempts.incrementAndGet() == 1) 500 to "{}"
                else 200 to """{"conversation":{"conversation_id":9},"messages":[
                    {"message_id":1,"message":"Visible reply"},
                    {"message_id":2,"message":"Hidden reply"},
                    {"message_id":3,"message":"Deleted reply"}],"pagination":{"last_page":1}}"""
            }.use { fixture ->
                compose.setContent { TuiVozTheme { ConversationScreen(fixture.repository, 9, {}, {}) } }
                awaitText("Thử lại")
                compose.onNodeWithText("Hội thoại chưa có tin nhắn.").assertDoesNotExist()
                compose.onNodeWithText("Thử lại").performClick()
                awaitText("Visible reply")
                compose.onNodeWithText("Tin nhắn đã ẩn · Hiện").performClick()
                awaitText("Hidden reply")
                compose.onNodeWithText("Deleted reply").assertDoesNotExist()
                assertEquals(2, fixture.requests.size)
            }
        }
    }

    @Test fun retainedSearchProgressKeepsFormAndResultInPlace() {
        val gate = CountDownLatch(1)
        val page = """{"results":[{"result":{"post_id":7,"message":"Stable result"}}],"pagination":{"last_page":2}}"""
        ForumReadFixture(searchPosts = setOf("/api/v1/search")) { path ->
            when (path) {
                "/api/v1/search" -> 200 to """{"search":{"search_id":81}}"""
                "/api/v1/search/81?page=1" -> 200 to page
                "/api/v1/search/81?page=2" -> if (gate.await(10, TimeUnit.SECONDS)) 200 to page else 504 to "{}"
                else -> 404 to "{}"
            }
        }.use { fixture ->
            compose.setContent { TuiVozTheme { SearchScreen(fixture.repository) } }
            compose.onNodeWithText("Từ khóa").performTextInput("fixture")
            compose.onNodeWithText("Tìm").performClick()
            awaitText("Stable result")
            fun anchors() = listOf("Sửa tìm kiếm", "Stable result").map {
                compose.onNodeWithText(it).getUnclippedBoundsInRoot()
            }
            val before = anchors()
            val progress = SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.ProgressBarRangeInfo)
            try {
                compose.onNodeWithContentDescription("Trang sau").performClick()
                compose.waitUntil(5000) { compose.onAllNodes(progress).fetchSemanticsNodes().size == 1 }
                assertEquals(before, anchors())
            } finally { gate.countDown() }
            compose.waitUntil(5000) { compose.onAllNodes(progress).fetchSemanticsNodes().isEmpty() }
            compose.waitForIdle()
            assertEquals(before, anchors())
            assertEquals(3, fixture.requests.size)
        }
    }

    @Test fun searchRetryUsesOnePaneGutter() {
        val width = mutableStateOf(320.dp)
        ForumReadFixture(searchPosts = setOf("/api/v1/search")) { 500 to "{}" }.use { fixture ->
            compose.setContent {
                TuiVozTheme { Box(Modifier.requiredWidth(width.value)) { SearchScreen(fixture.repository) } }
            }
            compose.onNodeWithText("Từ khóa").performTextInput("fixture")
            compose.onNodeWithText("Tìm").performClick()
            awaitText("Thử lại")
            for ((pane, inset) in listOf(320 to 12, 600 to 16)) {
                compose.runOnIdle { width.value = pane.dp }
                val list = compose.onNode(hasScrollToIndexAction()).getUnclippedBoundsInRoot()
                val error = compose.onNode(SemanticsMatcher.expectValue(
                    androidx.compose.ui.semantics.SemanticsProperties.LiveRegion,
                    androidx.compose.ui.semantics.LiveRegionMode.Polite) and hasAnySibling(hasText("Thử lại")))
                val expected = with(compose.density) { inset.dp.roundToPx().toDp() }
                assertEquals(expected.value, (error.getUnclippedBoundsInRoot().left - list.left).value, .01f)
                compose.onNodeWithText("Thử lại").assertHeightIsAtLeast(48.dp)
            }
            assertEquals(1, fixture.requests.size)
        }
    }

    @Test fun keywordSearchDistinguishesDeletedResultsFromAnEmptyLaterPage() {
        withPreferences("manual", listOf(postRule("delete", "Deleted search hit"))) {
            ForumReadFixture(searchPosts = setOf("/api/v1/search")) { path ->
                when (path) {
                    "/api/v1/search" -> 200 to """{"search":{"search_id":81}}"""
                    "/api/v1/search/81?page=1" -> 200 to """{"results":[{"result":{"post_id":7,"message":"Deleted search hit"}}],"pagination":{"last_page":2}}"""
                    "/api/v1/search/81?page=2" -> 200 to """{"results":[],"pagination":{"last_page":2}}"""
                    else -> 404 to "{}"
                }
            }.use { fixture ->
                compose.setContent { TuiVozTheme { SearchScreen(fixture.repository) } }
                compose.onNodeWithText("Từ khóa").performTextInput("fixture")
                compose.onNodeWithText("Tìm").performClick()
                awaitText("Bộ lọc đã loại bỏ tất cả nội dung trên trang này.", substring = true)
                compose.onNodeWithContentDescription("Trang sau").performClick()
                awaitText("Trang này không có nội dung.")
                assertEquals(listOf("/api/v1/search", "/api/v1/search/81?page=1", "/api/v1/search/81?page=2"), fixture.requests)
            }
        }
    }

    @Test fun narrowStaticPagerKeepsBothDirections() {
        val taps = mutableListOf<Int>()
        val width = mutableStateOf(180.dp)
        compose.setContent {
            TuiVozTheme {
                Box(Modifier.width(width.value)) {
                    FeedPageBar(2, 2, 4, false, 12.dp, onPrevious = { taps.add(1) }, onNext = { taps.add(3) })
                }
            }
        }
        for (pane in listOf(180, 110)) {
            compose.runOnIdle { width.value = pane.dp }
            compose.onNodeWithContentDescription("Trang 2 trên 4").assertIsDisplayed()
            for (label in listOf("Trang trước", "Trang sau")) {
                compose.onNodeWithContentDescription(label).assertWidthIsAtLeast(48.dp).performClick()
            }
        }
        compose.runOnIdle { assertEquals(listOf(1, 3, 1, 3), taps) }
    }

    @Test fun compactBarFitsLargeLabelsAndAnnouncesBoundsOnce() {
        val onePage = mutableStateOf(false)
        val paneWidth = mutableStateOf(200.dp)
        val appearance = mutableStateOf("light")
        val color = mutableStateOf("voz")
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, 2f)) {
                TuiVozTheme(DisplayPreferences(appearance = appearance.value, color = color.value, uiSize = 200, motion = "off")) {
                    Box(Modifier.width(paneWidth.value)) {
                        FeedPageBar(1, if (onePage.value) 1 else 1234567,
                            if (onePage.value) 1 else 1234567, false, 12.dp, onPrevious = {}, onNext = {})
                    }
                }
            }
        }
        for ((width, appearanceValue, colorValue) in listOf(
            Triple(200, "light", "voz"), Triple(302, "dark", "voz"), Triple(353, "dark", "catppuccin_mocha")
        )) {
            compose.runOnIdle { paneWidth.value = width.dp; appearance.value = appearanceValue; color.value = colorValue }
            for (label in listOf("Trang trước", "Trang sau")) {
                compose.onNodeWithContentDescription(label).assertIsDisplayed().assertIsNotEnabled()
                    .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
            }
            compose.onAllNodesWithContentDescription("Trang cuối").assertCountEquals(0)
            compose.onNode(hasContentDescription("Đã tải trang 1 đến 1234567 trên 1234567", substring = true)).assertIsDisplayed()
        }
        compose.runOnIdle { onePage.value = true }
        compose.onNode(hasContentDescription("Trang 1 trên 1", substring = true)).assertDoesNotExist()
        compose.onNode(hasClickAction()).assertDoesNotExist()
    }


    @Test fun actionOnlyRowStaysForSinglePageAndFailureWhilePagerOnlyHidesOnePage() {
        var refresh = 0
        var more = 0
        var composeCount = 0
        val total = mutableStateOf<Int?>(1)
        compose.setContent {
            TuiVozTheme {
                Column(Modifier.width(320.dp)) {
                    FeedPageBar(1, 1, total.value, false, 12.dp, onPrevious = {}, onNext = {},
                        onRefresh = { refresh++ }, onMore = { more++ }, onCompose = { composeCount++ })
                    FeedPageBar(1, 1, 1, false, 12.dp, onPrevious = {}, onNext = {})
                }
            }
        }
        fun assertActions() {
            for (label in listOf("Làm mới danh sách", "Thêm", "Tạo chủ đề tại đây")) {
                compose.onNodeWithContentDescription(label).assertIsDisplayed()
                    .assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            }
            compose.onAllNodesWithContentDescription("Trang trước").assertCountEquals(0)
            compose.onAllNodesWithContentDescription("Trang sau").assertCountEquals(0)
            compose.onAllNodesWithContentDescription("Trang cuối").assertCountEquals(0)
        }
        assertActions()
        compose.onNodeWithContentDescription("Làm mới danh sách").performClick()
        compose.onNodeWithContentDescription("Thêm").performClick()
        compose.onNodeWithContentDescription("Tạo chủ đề tại đây").performClick()
        compose.runOnIdle { assertEquals(Triple(1, 1, 1), Triple(refresh, more, composeCount)) }

        compose.runOnIdle { total.value = null }
        assertActions()
        compose.onNodeWithContentDescription("Làm mới danh sách").performClick()
        compose.runOnIdle { assertEquals(2, refresh) }
        // A pager-only single-page bar hides the whole row (including its page announcement).
        compose.onAllNodes(hasClickAction()).assertCountEquals(3)
    }

    @Test fun inconsistentTotalOffersOnlyBackFromTheRestoredPage() {
        var previous = 0
        compose.setContent {
            TuiVozTheme { FeedPageBar(4, 4, 1, false, 12.dp, onPrevious = { previous++ }, onNext = {}) }
        }
        compose.onNodeWithContentDescription("Trang 4").assertIsDisplayed()
        compose.onNodeWithContentDescription("Trang 4 trên 1").assertDoesNotExist()
        compose.onNodeWithContentDescription("Trang sau").assertDoesNotExist()
        compose.onNodeWithText("Cuối").assertDoesNotExist()
        compose.onNodeWithContentDescription("Trang trước").assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle { assertEquals(1, previous) }
    }

    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TuiVozApplication

    private fun awaitText(text: String, substring: Boolean = false) {
        compose.waitUntil(8_000) { compose.onAllNodesWithText(text, substring).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun awaitCount(label: String) {
        compose.waitUntil(8_000) {
            compose.onAllNodes(hasContentDescription(label, substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun ForumReadFixture.pages() = requests.mapNotNull { pageNumber(it) }

    private fun pageNumber(path: String) = Regex("[?&]page=(\\d+)").find(path)?.groupValues?.get(1)?.toInt()

    private fun topics(page: Int) =
        200 to """{"threads":[{"thread_id":$page,"title":"Fixture topic $page"}],"pagination":{"last_page":4}}"""

    private fun longTopics(page: Int): Pair<Int, String> {
        val rows = (1..20).joinToString(",") { """{"thread_id":${page * 100 + it},"title":"Topic $page/$it"}""" }
        return 200 to """{"threads":[$rows],"pagination":{"last_page":4}}"""
    }

    private fun scrollToAppendedTopic() {
        awaitText("Topic 1/1")
        val list = compose.onNode(hasScrollToIndexAction())
        list.performScrollToNode(hasText("Tải thêm"))
        compose.onNodeWithText("Tải thêm").performClick()
        awaitCount("Đã tải trang 1 đến 2 trên 4")
        list.performScrollToIndex(23)
        compose.onNodeWithText("Topic 2/4").assertIsDisplayed()
    }

    private fun postRule(action: String, text: String) =
        FilterRule(action = action, conditions = listOf(FilterCondition("post_text", value = text)))

    private fun withLatest(
        mode: String, filters: List<FilterRule> = emptyList(), tester: StateRestorationTester? = null,
        response: (Int) -> Pair<Int, String> = ::topics, test: (ForumReadFixture) -> Unit
    ) {
        withPreferences(mode, filters) {
            ForumReadFixture { path ->
                val page = pageNumber(path)
                if (path.startsWith("/api/v1/threads") && page != null) response(page) else 404 to "{}"
            }.use { fixture ->
                val content: @Composable () -> Unit = {
                    TuiVozTheme { ForumScreen(fixture.repository, onReply = { _, _ -> }, listKind = ForumMode.LATEST) }
                }
                if (tester == null) compose.setContent(content) else tester.setContent(content)
                test(fixture)
            }
        }
    }

    private fun withPreferences(mode: String, filters: List<FilterRule> = emptyList(), test: () -> Unit) {
        val original = runBlocking { app.preferences.backup.first() }
        try {
            runBlocking { app.preferences.update { it.copy(settings = it.settings.copy(infiniteScroll = mode), filters = filters) } }
            test()
        } finally {
            runBlocking {
                app.preferences.update { it.copy(settings = it.settings.copy(infiniteScroll = original.settings.infiniteScroll), filters = original.filters) }
            }
        }
    }
}
