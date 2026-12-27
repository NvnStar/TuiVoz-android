/** Deterministic forum row and reader action coverage. */
package vn.tuivoz.app

import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import vn.tuivoz.app.data.api.ThreadEntry
import vn.tuivoz.app.data.api.ForumEntry
import vn.tuivoz.app.ui.components.ForumDirectorySnapshot
import vn.tuivoz.app.data.api.InboxIdentity
import vn.tuivoz.app.data.api.TuiVozRepository
import vn.tuivoz.app.data.filters.FilterCondition
import vn.tuivoz.app.data.filters.FilterRule
import vn.tuivoz.app.data.preferences.DisplayPreferences
import vn.tuivoz.app.ui.components.ForumThreadRow
import vn.tuivoz.app.ui.components.LocalOpenMember
import vn.tuivoz.app.ui.screens.AlertDestinationScreen
import vn.tuivoz.app.ui.screens.AlertReadState
import vn.tuivoz.app.ui.screens.ConversationScreen
import vn.tuivoz.app.ui.screens.ForumMode
import vn.tuivoz.app.ui.screens.ForumScreen
import vn.tuivoz.app.ui.screens.InboxPrimaryRow
import vn.tuivoz.app.ui.screens.InboxScreen
import vn.tuivoz.app.ui.screens.ProfileScreen
import vn.tuivoz.app.ui.screens.SearchScreen
import vn.tuivoz.app.ui.screens.ThreadDetailScreen
import vn.tuivoz.app.ui.TuiVozApp
import vn.tuivoz.app.ui.theme.LocalForumPalette
import vn.tuivoz.app.ui.theme.TuiVozTheme
import vn.tuivoz.app.ui.theme.onUnread
import vn.tuivoz.app.ui.theme.unreadSurface
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.serialization.json.JsonPrimitive
import kotlin.concurrent.thread
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody

class ForumExperienceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun inboxPrimaryAndExplicitReadAreSeparateTouchTargets() {
        var opens = 0
        var reads = 0
        compose.setContent {
            TuiVozTheme(DisplayPreferences(uiSize = 200, appearance = "dark")) {
                Box(Modifier.requiredWidth(320.dp)) {
                    InboxPrimaryRow("Có phản hồi", InboxIdentity("Minh"), "Nội dung mẫu", unread = true,
                        conversation = false, gutter = 12.dp, highlighted = true, onOpen = { opens++ }, onMarkRead = { reads++ })
                }
            }
        }
        compose.onNode(hasText("Có phản hồi") and hasText("Minh") and hasClickAction())
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Chưa đọc"))
            .assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        compose.onNodeWithText("Chưa đọc").assertDoesNotExist()
        compose.onNodeWithText("Đánh dấu đã đọc").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        compose.onNodeWithText("Nội dung mẫu", useUnmergedTree = true).performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, opens); assertEquals(0, reads) }
        compose.onNodeWithText("Đánh dấu đã đọc").performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, opens); assertEquals(1, reads) }
        compose.onNodeWithText("Mở").assertDoesNotExist()
    }

    @Test fun inboxUnreadRowsUseColorPlusStatusAcrossThemesAndLargeText() {
        val appearance = mutableStateOf("light")
        val color = mutableStateOf("voz")
        var unreadColor = Color.Unspecified
        var onUnreadColor = Color.Unspecified
        var unreadSurfaceColor = Color.Unspecified
        var contentColor = Color.Unspecified
        var selectedColor = Color.Unspecified
        compose.setContent {
            TuiVozTheme(DisplayPreferences(appearance = appearance.value, color = color.value, uiSize = 200)) {
                val palette = LocalForumPalette.current
                unreadColor = palette.unread
                onUnreadColor = palette.onUnread()
                unreadSurfaceColor = palette.unreadSurface()
                contentColor = palette.content
                selectedColor = palette.selectedContainer
                Column(Modifier.requiredWidth(320.dp)) {
                    InboxPrimaryRow("Mục chưa đọc", InboxIdentity("Minh"), "Xem nội dung", unread = true,
                        conversation = false, gutter = 12.dp, highlighted = false, onOpen = {}, onMarkRead = {})
                    InboxPrimaryRow("Mục đã đọc", InboxIdentity("Lan"), "Nội dung", unread = false,
                        conversation = false, gutter = 12.dp, highlighted = false, onOpen = {})
                    InboxPrimaryRow("Mục chưa rõ", InboxIdentity("An"), "Nội dung", unread = null,
                        conversation = false, gutter = 12.dp, highlighted = false, onOpen = {})
                    InboxPrimaryRow("Mục tô sáng", InboxIdentity("Bình"), "Nội dung", unread = true,
                        conversation = false, gutter = 12.dp, highlighted = true, onOpen = {})
                }
            }
        }
        for ((mode, settings) in listOf(
            "light" to "voz", "dark" to "voz", "amoled" to "voz", "mocha" to "catppuccin_mocha"
        )) {
            compose.runOnIdle {
                appearance.value = when (mode) {
                    "light" -> "light"
                    "amoled" -> "amoled"
                    else -> "dark"
                }
                color.value = settings
            }
            compose.waitForIdle()
            val expected = listOf(
                Triple("Mục chưa đọc", "Chưa đọc", unreadSurfaceColor),
                Triple("Mục đã đọc", "Đã đọc", contentColor),
                Triple("Mục chưa rõ", "Chưa rõ trạng thái", contentColor),
                Triple("Mục tô sáng", "Chưa đọc", selectedColor)
            )
            for ((index, row) in expected.withIndex()) {
                val (title, status, background) = row
                val target = compose.onNode(hasText(title) and hasClickAction())
                target.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, status))
                    .assertHeightIsAtLeast(48.dp)
                val pixels = target.captureToImage().toPixelMap()
                assertEquals("$mode $title background", background, pixels[pixels.width - 3, pixels.height / 2])
                assertEquals("$mode $title start bar",
                    if (index == 0 || index == 3) unreadColor else contentColor,
                    pixels[1, pixels.height / 2])
                if (index == 0 || index == 3) {
                    var unreadPixels = 0
                    var onUnreadPixels = 0
                    for (y in 0 until pixels.height) for (x in 0 until pixels.width) {
                        val pixel = pixels[x, y]
                        if (kotlin.math.abs(pixel.red - unreadColor.red) < .03f &&
                            kotlin.math.abs(pixel.green - unreadColor.green) < .03f &&
                            kotlin.math.abs(pixel.blue - unreadColor.blue) < .03f) unreadPixels++
                        if (kotlin.math.abs(pixel.red - onUnreadColor.red) < .03f &&
                            kotlin.math.abs(pixel.green - onUnreadColor.green) < .03f &&
                            kotlin.math.abs(pixel.blue - onUnreadColor.blue) < .03f) onUnreadPixels++
                    }
                    assertTrue("$mode $title unread pill", unreadPixels > 20)
                    assertTrue("$mode $title visible status text", onUnreadPixels > 0)
                }
                val layouts = mutableListOf<TextLayoutResult>()
                compose.onNodeWithText(title, useUnmergedTree = true)
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                assertEquals(if (index == 0 || index == 3) FontWeight.Bold else FontWeight.Normal,
                    layouts.single().layoutInput.style.fontWeight)
            }
            compose.onAllNodesWithText("Chưa đọc", useUnmergedTree = true).assertCountEquals(0)
            compose.onAllNodesWithText("Chưa rõ trạng thái", useUnmergedTree = true).assertCountEquals(0)
            compose.onNodeWithText("Đánh dấu đã đọc")
                .assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        }
    }

    private fun withAlertPreference(settings: DisplayPreferences = DisplayPreferences(), test: () -> Unit) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TuiVozApplication
        val original = runBlocking { app.preferences.backup.first() }
        try {
            runBlocking { app.preferences.update { it.copy(settings = settings) } }
            test()
        } finally { runBlocking { app.preferences.update { original } } }
    }

    private fun alertStatus(title: String, status: String) = compose.onNode(hasText(title) and
        SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, status))

    @Test fun signedInAlertOpensBeforeMarkCompletesAndRefreshesBadgeAndBackList() = openSignedInAlert(success = true)

    @Test fun failedMarkRemainsVisibleAfterReturningToUnreadAlert() = openSignedInAlert(success = false)

    private fun openSignedInAlert(success: Boolean) = withAlertPreference {
        val mark = "/api/v1/alerts/1/mark"
        val release = CountDownLatch(1)
        val read = AtomicBoolean()
        ForumReadFixture(postPaths = setOf(mark)) { path ->
            when (path) {
                "/api/v1/nodes" -> 200 to """{"nodes":[]}"""
                "/api/v1/auth/status" -> 200 to """{"loggedIn":true,"me":{"user_id":987654321,"username":"Mẫu"}}"""
                "/api/v1/alerts?unread=1" -> 200 to if (read.get()) """{"alerts":[]}""" else """{"alerts":[{"alert_id":1}]}"""
                "/api/v1/conversations?unread=1" -> 200 to """{"conversations":[]}"""
                "/api/v1/alerts?page=1" -> 200 to """{"alerts":[{"alert_id":1,"alert_text":"Mở bài mẫu","content_type":"post","content_id":18,"read_date":${if (read.get()) 123 else 0}}]}"""
                mark -> {
                    release.await(10, TimeUnit.SECONDS)
                    read.set(success)
                    (if (success) 200 else 403) to "{}"
                }
                "/api/v1/posts/18" -> 200 to """{"post":{"thread_id":50,"position":0}}"""
                "/api/v1/threads/50?page=1" -> 200 to """{"thread":{"thread_id":50,"title":"Mẫu"},"posts":[{"post_id":18,"message":"Bài đích"}]}"""
                else -> 404 to "{}"
            }
        }.use { fixture ->
            compose.setContent { TuiVozApp(shared = null, repositoryOverride = fixture.repository) }
            compose.waitUntil(5000) { "/api/v1/conversations?unread=1" in fixture.requests }
            compose.onNodeWithContentDescription("Hộp thư").performClick()
            val row = alertStatus("Mở bài mẫu", "Chưa đọc")
            compose.waitUntil(5000) { row.isDisplayed() }
            try {
                row.performClick()
                compose.waitUntil(5000) { mark in fixture.requests }
                compose.waitUntil(5000) { compose.onNodeWithContentDescription("Quay lại").isDisplayed() && !row.isDisplayed() }
                assertTrue(!read.get())
            } finally { release.countDown() }
            compose.waitUntil(5000) { compose.onNodeWithText("Bài đích").isDisplayed() }
            if (success) compose.waitUntil(5000) { fixture.requests.count { it == "/api/v1/alerts?unread=1" } == 2 }
            compose.onNodeWithContentDescription("Quay lại").performClick()
            if (success) {
                compose.waitUntil(5000) { alertStatus("Mở bài mẫu", "Đã đọc").isDisplayed() }
                compose.onNodeWithText("Đánh dấu đã đọc").assertDoesNotExist()
            } else {
                compose.waitUntil(5000) { row.isDisplayed() && compose.onNodeWithText("Không đánh dấu được thông báo.").isDisplayed() }
                compose.onNodeWithText("Đánh dấu đã đọc").assertIsEnabled()
                assertEquals(1, fixture.requests.count { it == "/api/v1/alerts?unread=1" })
            }
            assertEquals(listOf(mark), fixture.requests.filter { it.endsWith("/mark") })
            assertEquals(listOf("""{"read":true}"""), fixture.searchBodies)
        }
    }

    @Test fun manualMarkIsIndependentAndSerializesWithResolvedOpen() = withAlertPreference {
        val mark = "/api/v1/alerts/2/mark"
        val release = CountDownLatch(1)
        val read = AtomicBoolean()
        val opened = mutableListOf<Long>()
        ForumReadFixture(postPaths = setOf(mark)) { path ->
            when (path) {
                "/api/v1/alerts?page=1" -> 200 to """{"alerts":[{"alert_id":2,"alert_text":"Tin mới","read_date":${if (read.get()) 5 else 0}},
                    {"alert_id":3,"alert_text":"Đã xem","read_date":9,"content_type":"conversation","content_id":77}]}"""
                mark -> {
                    release.await(10, TimeUnit.SECONDS)
                    read.set(true)
                    200 to "{}"
                }
                "/api/v1/alerts/2" -> 200 to """{"alert":{"content_type":"conversation_message","content_id":12,"read_date":null}}"""
                "/api/v1/conversation-messages/12" -> 200 to """{"message":{"conversation_id":88}}"""
                else -> 404 to "{}"
            }
        }.use { fixture ->
            fixture.repository.updateVerifiedViewer(42)
            compose.setContent { TuiVozTheme { InboxScreen(fixture.repository, onConversation = { opened += it }) } }
            val button = compose.onNodeWithText("Đánh dấu đã đọc")
            compose.waitUntil(5000) { button.isDisplayed() }
            try {
                button.performTouchInput { click(); click() }
                compose.waitUntil(5000) { mark in fixture.requests }
                button.assertIsNotEnabled()
                assertTrue(opened.isEmpty())
                alertStatus("Tin mới", "Chưa đọc").performClick()
            } finally { release.countDown() }
            compose.waitUntil(5000) { opened.size == 1 && alertStatus("Tin mới", "Đã đọc").isDisplayed() }
            button.assertDoesNotExist()
            alertStatus("Đã xem", "Đã đọc").performClick()
            compose.waitUntil(5000) { opened.size == 2 }
            assertEquals(listOf(88L, 77L), opened)
            assertEquals(listOf(mark), fixture.requests.filter { it.endsWith("/mark") })
        }
    }

    @Test fun resolvedUnreadMarksOnceAndUncertainResultRequiresReload() = withAlertPreference {
        val mark = "/api/v1/alerts/1/mark"
        val opened = mutableListOf<Long>()
        ForumReadFixture(postPaths = setOf(mark)) { path ->
            when (path) {
                "/api/v1/alerts?page=1" -> 200 to """{"alerts":[{"alert_id":1,"alert_text":"Chờ chi tiết"}]}"""
                "/api/v1/alerts/1" -> 200 to """{"alert":{"content_type":"thread","content_id":77,"read_date":0}}"""
                mark -> 503 to "{}"
                else -> 404 to "{}"
            }
        }.use { fixture ->
            fixture.repository.updateVerifiedViewer(42)
            compose.setContent { TuiVozTheme { InboxScreen(fixture.repository, onThread = { opened += it }) } }
            val row = alertStatus("Chờ chi tiết", "Chưa rõ trạng thái")
            compose.waitUntil(5000) { row.isDisplayed() }
            row.performClick()
            compose.waitUntil(5000) { compose.onNodeWithText("Chưa rõ kết quả.", substring = true).isDisplayed() }
            val button = compose.onNodeWithText("Đánh dấu đã đọc")
            button.assertIsNotEnabled()
            compose.onNodeWithText("Tải lại").performClick()
            compose.waitUntil(5000) { fixture.requests.count { it == "/api/v1/alerts?page=1" } == 2 &&
                compose.onAllNodes(hasText("Đánh dấu đã đọc") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
            assertEquals(listOf(77L), opened)
            assertEquals(1, fixture.requests.count { it == mark })
        }
    }

    @Test fun wideAlertRefreshKeepsReaderAndScrollAndFailedWriteIsNotReplayed() = withAlertPreference {
        val mark = "/api/v1/alerts/1/mark"
        val read = AtomicBoolean()
        val before = (10..30).joinToString(",") { """{"alert_id":$it,"alert_text":"Trước $it","read_date":99}""" }
        val after = (31..51).joinToString(",") { """{"alert_id":$it,"alert_text":"Sau $it","read_date":99}""" }
        ForumReadFixture(postPaths = setOf(mark)) { path ->
            when (path.substringBefore('?')) {
                "/api/v1/alerts" -> 200 to """{"alerts":[$before,{"alert_id":1,"alert_text":"Mở rộng","content_type":"post","content_id":18,
                    "read_date":${if (read.get()) 123 else 0}},$after]}"""
                mark -> if (!read.getAndSet(true)) 403 to "{}" else 200 to "{}"
                "/api/v1/posts/18" -> 200 to """{"post":{"thread_id":50,"position":0}}"""
                "/api/v1/threads/50" -> 200 to """{"thread":{"thread_id":50,"title":"Mẫu"},"posts":[{"post_id":18,"message":"Bài bên phải"}]}"""
                else -> 404 to "{}"
            }
        }.use { fixture ->
            fixture.repository.updateVerifiedViewer(42)
            compose.setContent { TuiVozTheme(DisplayPreferences(appearance = "amoled", motion = "off")) {
                Box(Modifier.requiredWidth(840.dp).requiredHeight(390.dp)) {
                    vn.tuivoz.app.ui.navigation.AdaptiveDestination(fixture.repository, "alerts", navigate = { error(it) })
                }
            } }
            compose.waitUntil(5000) { compose.onAllNodesWithText("Trước 10").fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(hasScrollToIndexAction()).performScrollToIndex(21)
            val row = alertStatus("Mở rộng", "Chưa đọc")
            row.performClick()
            compose.waitUntil(5000) { compose.onNodeWithText("Không đánh dấu được thông báo.").isDisplayed() }
            compose.waitUntil(5000) { compose.onNodeWithText("Bài bên phải").isDisplayed() }
            assertEquals(1, fixture.requests.count { it == mark })
            row.assertIsDisplayed()
            compose.onNodeWithText("Đánh dấu đã đọc").performClick()
            compose.waitUntil(5000) { alertStatus("Mở rộng", "Đã đọc").isDisplayed() &&
                fixture.requests.count { it == "/api/v1/alerts?page=1" } == 2 }
            compose.onNodeWithText("Bài bên phải").assertIsDisplayed()
            compose.onNodeWithText("Trước 10").assertDoesNotExist()
            assertEquals(2, fixture.requests.count { it == mark })
        }
    }

    @Test fun enabledAlertsSkipUnknownUnsupportedAndFailedTargets() = withAlertPreference {
        val opened = mutableListOf<Long>()
        ForumReadFixture { path ->
            when (path) {
                "/api/v1/alerts?page=1" -> 200 to """{"alerts":[
                    {"alert_id":1,"alert_text":"Không rõ","content_type":"post","content_id":18},
                    {"alert_id":2,"alert_text":"Loại lạ","content_type":"other","content_id":19,"read_date":0},
                    {"alert_id":3,"alert_text":"Mất đích","read_date":0}]}"""
                else -> 404 to "{}"
            }
        }.use { fixture ->
            fixture.repository.updateVerifiedViewer(42)
            compose.setContent { TuiVozTheme { InboxScreen(fixture.repository, onPost = { opened += it }) } }
            val unknown = alertStatus("Không rõ", "Chưa rõ trạng thái")
            compose.waitUntil(5000) { unknown.isDisplayed() }
            unknown.performClick()
            compose.waitUntil(5000) { opened.size == 1 }
            compose.onNodeWithText("Loại lạ").performClick()
            compose.waitUntil(5000) { compose.onNodeWithText("Chưa hỗ trợ", substring = true).isDisplayed() }
            compose.onNodeWithText("Mất đích").performClick()
            compose.waitUntil(5000) { compose.onNodeWithText("Không thể mở thông báo", substring = true).isDisplayed() &&
                "/api/v1/alerts/3" in fixture.requests }
            assertEquals(listOf(18L), opened)
            assertEquals(listOf("/api/v1/alerts?page=1", "/api/v1/alerts/3"), fixture.requests)
        }
    }

    @Test fun inactiveAndReplacedAlertRowsCannotCompleteResolution() = withAlertPreference {
        val active = mutableStateOf(false)
        val generation = mutableStateOf(1L)
        val releases = List(2) { CountDownLatch(1) }
        val details = AtomicInteger()
        val opened = mutableListOf<Long>()
        ForumReadFixture { path ->
            when (path.substringBefore('?')) {
                "/api/v1/alerts" -> 200 to """{"alerts":[{"alert_id":1,"alert_text":"Đang chờ","read_date":0}]}"""
                "/api/v1/alerts/1" -> {
                    releases[details.getAndIncrement()].await(10, TimeUnit.SECONDS)
                    200 to """{"alert":{"content_type":"post","content_id":18}}"""
                }
                "/api/v1/conversations" -> 200 to """{"conversations":[]}"""
                else -> 404 to "{}"
            }
        }.use { fixture ->
            fixture.repository.updateVerifiedViewer(42)
            compose.setContent { TuiVozTheme {
                CompositionLocalProvider(vn.tuivoz.app.ui.LocalEntryActive provides active.value) {
                    InboxScreen(fixture.repository, accountKey = generation.value, onPost = { opened += it })
                }
            } }
            val row = alertStatus("Đang chờ", "Chưa đọc")
            compose.waitUntil(5000) { row.isDisplayed() }
            row.performClick()
            compose.onNodeWithText("Đánh dấu đã đọc").performClick()
            compose.runOnIdle { active.value = true }
            assertEquals(listOf("/api/v1/alerts?page=1"), fixture.requests)
            try {
                row.performClick()
                compose.waitUntil(5000) { details.get() == 1 }
                compose.onNodeWithText("Tin nhắn").performClick()
                compose.waitForIdle()
                releases[0].countDown()
                compose.waitUntil(5000) { compose.onNodeWithText("Chưa có hội thoại.").isDisplayed() }
                compose.onNodeWithText("Thông báo").performClick()
                compose.waitUntil(5000) { row.isDisplayed() }
                row.performClick()
                compose.waitUntil(5000) { details.get() == 2 }
                compose.runOnIdle { generation.value++ }
                compose.waitForIdle()
                releases[1].countDown()
                compose.waitUntil(5000) { row.isDisplayed() }
                assertTrue(opened.isEmpty() && fixture.requests.none { it.endsWith("/mark") })
            } finally { releases.forEach { it.countDown() } }
        }
    }

    @Test fun inboxOpensDirectAndResolvedAlertsWithoutWritesOrProfileReads() = withAlertPreference(
        DisplayPreferences(autoMarkAlertsRead = false)
    ) {
        val resolved = AtomicInteger()
        val allowResponse = CountDownLatch(1)
        ForumReadFixture { path ->
            when (path.substringBefore('?')) {
                "/api/v1/alerts" -> 200 to """{"alerts":[
                    {"alert_id":1,"alert_text":"Nhắc đến bạn","read_date":0,"content_type":"post","content_id":18,"User":{"username":"Minh"}},
                    {"alert_id":2,"alert_text":"Tin nhắn được nhắc","User":{"username":"Lan"}},
                    {"alert_id":3,"alert_text":"Nội dung không hỗ trợ","content_type":"unsupported","content_id":9}]}"""
                "/api/v1/alerts/2" -> {
                    resolved.incrementAndGet()
                    allowResponse.await(5, TimeUnit.SECONDS)
                    200 to """{"alert":{"content_type":"conversation_message","content_id":12}}"""
                }
                "/api/v1/conversation-messages/12" -> 200 to """{"message":{"conversation_id":88}}"""
                else -> 404 to "{}"
            }
        }.use { fixture ->
            val opened = mutableListOf<String>()
            fixture.repository.updateVerifiedViewer(42)
            compose.setContent {
                TuiVozTheme {
                    InboxScreen(fixture.repository, onPost = { opened += "post/$it" },
                        onConversation = { opened += "conversation/$it" })
                }
            }
            val direct = compose.onNode(hasText("Nhắc đến bạn") and hasText("Minh") and hasClickAction())
            compose.waitUntil(5000) { direct.isDisplayed() }
            direct.performTouchInput { click(androidx.compose.ui.geometry.Offset(28.dp.toPx(), center.y)) }
            compose.runOnIdle { assertEquals(listOf("post/18"), opened) }
            val fallback = compose.onNode(hasText("Tin nhắn được nhắc") and hasClickAction())
            fallback.performTouchInput { click(); click() }
            compose.waitUntil(5000) { resolved.get() == 1 }
            allowResponse.countDown()
            compose.waitUntil(5000) { opened.size == 2 }
            assertEquals(listOf("post/18", "conversation/88"), opened)
            compose.onNodeWithText("Nội dung không hỗ trợ").performClick()
            compose.waitUntil(5000) { compose.onNodeWithText("Chưa hỗ trợ mở loại thông báo này.", substring = true).isDisplayed() }
            assertEquals(listOf("/api/v1/alerts?page=1", "/api/v1/alerts/2", "/api/v1/conversation-messages/12"), fixture.requests)
        }
    }

    @Test fun bannerAlertMarksAfterOpeningDestinationAndRefreshesUnreadBadge() = withAlertPreference {
        val mark = "/api/v1/alerts/1/mark"
        val release = CountDownLatch(1)
        val read = AtomicBoolean()
        ForumReadFixture(postPaths = setOf(mark), parallelPaths = setOf(mark)) { path ->
            when (path) {
                "/api/v1/nodes" -> 200 to """{"nodes":[]}"""
                "/api/v1/auth/status" -> 200 to """{"loggedIn":true,"me":{"user_id":987654321,"username":"Mẫu"}}"""
                "/api/v1/alerts?unread=1" -> 200 to
                    if (read.get()) """{"alerts":[]}""" else """{"alerts":[{"alert_id":1,"alert_text":"Thông báo từ banner"}]}"""
                "/api/v1/conversations?unread=1" -> 200 to """{"conversations":[]}"""
                "/api/v1/alerts/1" -> 200 to """{"alert":{"content_type":"post","content_id":18,"read_date":0}}"""
                mark -> {
                    release.await(10, TimeUnit.SECONDS)
                    read.set(true)
                    200 to "{}"
                }
                "/api/v1/posts/18" -> 200 to """{"post":{"thread_id":50,"position":0}}"""
                "/api/v1/threads/50?page=1" -> 200 to """{"thread":{"thread_id":50,"title":"Mẫu"},"posts":[{"post_id":18,"message":"Bài đích"}]}"""
                else -> 404 to "{}"
            }
        }.use { fixture ->
            compose.setContent { TuiVozApp(shared = null, repositoryOverride = fixture.repository) }
            compose.waitUntil(5000) { compose.onAllNodesWithText("Thông báo từ banner").fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(hasText("Thông báo từ banner") and hasClickAction()).performClick()
            try {
                compose.waitUntil(5000) { mark in fixture.requests }
                compose.waitUntil(5000) { compose.onNodeWithText("Bài đích").isDisplayed() }
                assertTrue(!read.get())
                assertEquals(1, fixture.requests.count { it == mark })
            } finally { release.countDown() }
            compose.waitUntil(5000) { fixture.requests.count { it == "/api/v1/alerts?unread=1" } == 2 }
            compose.waitForIdle()
            assertEquals(listOf(mark), fixture.requests.filter { it.endsWith("/mark") })
            assertEquals(listOf("""{"read":true}"""), fixture.searchBodies)
        }
    }

    @Test fun bannerThreadAlertTreatsNullReadDateAsUnreadAndMarksAlertId() = withAlertPreference {
        val mark = "/api/v1/alerts/2/mark"
        val read = AtomicBoolean()
        ForumReadFixture(postPaths = setOf(mark)) { path ->
            when (path) {
                "/api/v1/nodes" -> 200 to """{"nodes":[]}"""
                "/api/v1/auth/status" -> 200 to """{"loggedIn":true,"me":{"user_id":987654321,"username":"Mẫu"}}"""
                "/api/v1/alerts?unread=1" -> 200 to
                    if (read.get()) """{"alerts":[]}""" else """{"alerts":[{"alert_id":2,"alert_text":"Chủ đề từ banner"}]}"""
                "/api/v1/conversations?unread=1" -> 200 to """{"conversations":[]}"""
                "/api/v1/alerts/2" -> 200 to """{"alert":{"content_type":"thread","content_id":50,"read_date":null}}"""
                mark -> { read.set(true); 200 to "{}" }
                "/api/v1/threads/50?page=1" -> 200 to """{"thread":{"thread_id":50,"title":"Mẫu"},"posts":[{"post_id":1,"message":"Bài chủ đề"}]}"""
                else -> 404 to "{}"
            }
        }.use { fixture ->
            compose.setContent { TuiVozApp(shared = null, repositoryOverride = fixture.repository) }
            compose.waitUntil(5000) { compose.onAllNodesWithText("Chủ đề từ banner").fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(hasText("Chủ đề từ banner") and hasClickAction()).performClick()
            compose.waitUntil(5000) { compose.onNodeWithText("Bài chủ đề").isDisplayed() && mark in fixture.requests }
            compose.waitUntil(5000) { fixture.requests.count { it == "/api/v1/alerts?unread=1" } == 2 }
            compose.waitForIdle()
            assertEquals(listOf(mark), fixture.requests.filter { it.endsWith("/mark") })
            assertEquals(listOf("""{"read":true}"""), fixture.searchBodies)
        }
    }

    @Test fun bannerConversationMessageAlertResolvesParentConversationAndMarks() = withAlertPreference {
        val mark = "/api/v1/alerts/3/mark"
        val read = AtomicBoolean()
        ForumReadFixture(postPaths = setOf(mark)) { path ->
            when (path) {
                "/api/v1/nodes" -> 200 to """{"nodes":[]}"""
                "/api/v1/auth/status" -> 200 to """{"loggedIn":true,"me":{"user_id":987654321,"username":"Mẫu"}}"""
                "/api/v1/alerts?unread=1" -> 200 to
                    if (read.get()) """{"alerts":[]}""" else """{"alerts":[{"alert_id":3,"alert_text":"Tin nhắn từ banner"}]}"""
                "/api/v1/conversations?unread=1" -> 200 to """{"conversations":[]}"""
                "/api/v1/alerts/3" -> 200 to """{"alert":{"content_type":"conversation_message","content_id":12,"read_date":0}}"""
                "/api/v1/conversation-messages/12" -> 200 to """{"message":{"conversation_id":88}}"""
                "/api/v1/conversations/88?page=1" -> 200 to """{"conversation":{"conversation_id":88,"title":"Hội thoại từ banner","can_reply":false,"can_leave":true},"messages":[],"pagination":{"last_page":1}}"""
                mark -> { read.set(true); 200 to "{}" }
                else -> 404 to "{}"
            }
        }.use { fixture ->
            compose.setContent { TuiVozApp(shared = null, repositoryOverride = fixture.repository) }
            compose.waitUntil(5000) { compose.onAllNodesWithText("Tin nhắn từ banner").fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(hasText("Tin nhắn từ banner") and hasClickAction()).performClick()
            compose.waitUntil(5000) { compose.onNodeWithText("Hội thoại từ banner").isDisplayed() && mark in fixture.requests }
            compose.waitUntil(5000) { fixture.requests.count { it == "/api/v1/alerts?unread=1" } == 2 }
            compose.waitForIdle()
            assertEquals(listOf(mark), fixture.requests.filter { it.endsWith("/mark") })
            assertEquals(listOf("""{"read":true}"""), fixture.searchBodies)
        }
    }

    @Test fun staleAlertListCannotRegressConfirmedReadAndReconcilesOnPositiveReadDate() = withAlertPreference {
        val mark = "/api/v1/alerts/1/mark"
        val phase = AtomicInteger(0)
        val opened = mutableListOf<Long>()
        val revision = mutableIntStateOf(0)
        ForumReadFixture(postPaths = setOf(mark)) { path ->
            when (path) {
                "/api/v1/alerts?page=1" -> {
                    val row = when (phase.get()) {
                        2 -> """{"alert_id":1,"alert_text":"Tin chờ","content_type":"post","content_id":18}"""
                        0, 1 -> """{"alert_id":1,"alert_text":"Tin chờ","content_type":"post","content_id":18,"read_date":0}"""
                        else -> """{"alert_id":1,"alert_text":"Tin chờ","content_type":"post","content_id":18,"read_date":123}"""
                    }
                    200 to """{"alerts":[$row]}"""
                }
                mark -> { phase.compareAndSet(0, 1); 200 to "{}" }
                else -> 404 to "{}"
            }
        }.use { fixture ->
            fixture.repository.updateVerifiedViewer(42)
            compose.setContent {
                TuiVozTheme {
                    InboxScreen(fixture.repository, revision = revision.intValue, onPost = { opened += it })
                }
            }
            val row = alertStatus("Tin chờ", "Chưa đọc")
            compose.waitUntil(5000) { row.isDisplayed() }
            row.performClick()
            compose.waitUntil(5000) {
                opened == listOf(18L) && fixture.requests.count { it == mark } == 1 &&
                    fixture.requests.count { it == "/api/v1/alerts?page=1" } >= 2
            }
            compose.waitUntil(5000) { alertStatus("Tin chờ", "Đã đọc").isDisplayed() }
            compose.onNodeWithText("Đánh dấu đã đọc").assertDoesNotExist()
            phase.set(2)
            compose.runOnIdle { revision.intValue++ }
            compose.waitUntil(5000) { fixture.requests.count { it == "/api/v1/alerts?page=1" } >= 3 }
            compose.waitUntil(5000) { alertStatus("Tin chờ", "Đã đọc").isDisplayed() }
            compose.onNodeWithText("Đánh dấu đã đọc").assertDoesNotExist()
            phase.set(3)
            compose.runOnIdle { revision.intValue++ }
            compose.waitUntil(5000) { fixture.requests.count { it == "/api/v1/alerts?page=1" } >= 4 }
            compose.waitUntil(5000) { alertStatus("Tin chờ", "Đã đọc").isDisplayed() }
            compose.onNodeWithText("Đánh dấu đã đọc").assertDoesNotExist()
            assertEquals(listOf(mark), fixture.requests.filter { it.endsWith("/mark") })
            assertEquals(listOf("""{"read":true}"""), fixture.searchBodies)
        }
    }

    @Test fun destinationAlertAutoMarkRequiresExplicitUnreadAndMatchingViewer() = withAlertPreference {
        val opened = mutableListOf<Long>()
        val scenario = mutableIntStateOf(0)
        val active = mutableStateOf(true)
        ForumReadFixture { path ->
            when (path) {
                "/api/v1/alerts/100" -> 200 to """{"alert":{"content_type":"post","content_id":18,"read_date":123}}"""
                "/api/v1/alerts/101" -> 200 to """{"alert":{"content_type":"post","content_id":18}}"""
                "/api/v1/alerts/102" -> 200 to """{"alert":{"content_type":"post","content_id":18,"read_date":-1}}"""
                "/api/v1/alerts/103" -> 200 to """{"alert":{"content_type":"other","content_id":18,"read_date":0}}"""
                "/api/v1/alerts/104" -> 404 to "{}"
                else -> 404 to "{}"
            }
        }.use { fixture ->
            fixture.repository.updateVerifiedViewer(42)
            val ids = listOf(100L, 101L, 102L, 103L, 104L)
            compose.setContent {
                TuiVozTheme {
                    CompositionLocalProvider(vn.tuivoz.app.ui.LocalEntryActive provides active.value) {
                        val scope = rememberCoroutineScope()
                        val reads = remember(fixture.repository) {
                            AlertReadState(fixture.repository, scope, { fixture.repository.verifiedViewerId }, {})
                        }
                        key(scenario.intValue) {
                            AlertDestinationScreen(fixture.repository, ids[scenario.intValue.coerceIn(ids.indices)],
                                onPost = { opened += it }, onThread = {}, onConversation = {}, alertReads = reads)
                        }
                    }
                }
            }
            for (index in ids.indices) {
                compose.runOnIdle { scenario.intValue = index }
                when (index) {
                    0, 1, 2 -> compose.waitUntil(5000) { opened.size == index + 1 }
                    3 -> compose.waitUntil(5000) {
                        compose.onAllNodesWithText("Thông báo này chưa có đích được hỗ trợ.").fetchSemanticsNodes().isNotEmpty()
                    }
                    else -> compose.waitUntil(5000) {
                        compose.onAllNodesWithText("Thử lại").fetchSemanticsNodes().isNotEmpty()
                    }
                }
                compose.waitForIdle()
            }
            assertEquals(listOf(18L, 18L, 18L), opened)
            assertTrue(fixture.requests.none { it.endsWith("/mark") })
        }
    }

    @Test fun confirmedDestinationAlertDoesNotMarkAgainOnReopen() = withAlertPreference {
        val mark = "/api/v1/alerts/105/mark"
        val details = AtomicInteger()
        val opened = mutableListOf<Long>()
        val runKey = mutableIntStateOf(0)
        ForumReadFixture(postPaths = setOf(mark)) { path ->
            when (path) {
                "/api/v1/alerts/105" -> {
                    details.incrementAndGet()
                    200 to """{"alert":{"content_type":"post","content_id":18,"read_date":0}}"""
                }
                mark -> 200 to "{}"
                else -> 404 to "{}"
            }
        }.use { fixture ->
            fixture.repository.updateVerifiedViewer(42)
            compose.setContent {
                TuiVozTheme {
                    val scope = rememberCoroutineScope()
                    val reads = remember(fixture.repository) {
                        AlertReadState(fixture.repository, scope, { fixture.repository.verifiedViewerId }, {})
                    }
                    key(runKey.intValue) {
                        AlertDestinationScreen(fixture.repository, 105, onPost = { opened += it },
                            onThread = {}, onConversation = {}, alertReads = reads)
                    }
                }
            }
            compose.waitUntil(5000) { fixture.requests.count { it == mark } == 1 && opened == listOf(18L) }
            compose.waitForIdle()
            compose.runOnIdle { runKey.intValue++ }
            compose.waitUntil(5000) { details.get() == 2 }
            compose.waitForIdle()
            assertEquals(1, fixture.requests.count { it == mark })
            assertEquals(listOf("""{"read":true}"""), fixture.searchBodies)
        }
    }

    @Test fun disabledPreferenceDoesNotMarkDestinationAlert() = withAlertPreference(
        DisplayPreferences(autoMarkAlertsRead = false)
    ) {
        val opened = mutableListOf<Long>()
        ForumReadFixture { path ->
            when (path) {
                "/api/v1/alerts/106" -> 200 to """{"alert":{"content_type":"post","content_id":18,"read_date":0}}"""
                else -> 404 to "{}"
            }
        }.use { fixture ->
            fixture.repository.updateVerifiedViewer(42)
            compose.setContent {
                TuiVozTheme {
                    val scope = rememberCoroutineScope()
                    val reads = remember(fixture.repository) {
                        AlertReadState(fixture.repository, scope, { fixture.repository.verifiedViewerId }, {})
                    }
                    AlertDestinationScreen(fixture.repository, 106, onPost = { opened += it },
                        onThread = {}, onConversation = {}, alertReads = reads)
                }
            }
            compose.waitUntil(5000) { opened == listOf(18L) }
            compose.waitForIdle()
            assertTrue(fixture.requests.none { it.endsWith("/mark") })
        }
    }

    @Test fun viewerChangeDuringAlertResolutionPreventsAutoMark() = withAlertPreference {
        val release = CountDownLatch(1)
        val started = CountDownLatch(1)
        val opened = mutableListOf<Long>()
        ForumReadFixture { path ->
            when (path) {
                "/api/v1/alerts/107" -> {
                    started.countDown()
                    release.await(10, TimeUnit.SECONDS)
                    200 to """{"alert":{"content_type":"post","content_id":18,"read_date":0}}"""
                }
                else -> 404 to "{}"
            }
        }.use { fixture ->
            try {
                fixture.repository.updateVerifiedViewer(42)
                compose.setContent {
                    TuiVozTheme {
                        val scope = rememberCoroutineScope()
                        val reads = remember(fixture.repository) {
                            AlertReadState(fixture.repository, scope, { fixture.repository.verifiedViewerId }, {})
                        }
                        AlertDestinationScreen(fixture.repository, 107, onPost = { opened += it },
                            onThread = {}, onConversation = {}, alertReads = reads)
                    }
                }
                compose.waitUntil(5000) { started.count == 0L }
                fixture.repository.updateVerifiedViewer(43)
                release.countDown()
                compose.waitUntil(5000) { opened == listOf(18L) }
                compose.waitForIdle()
                assertTrue(fixture.requests.none { it.endsWith("/mark") })
            } finally { release.countDown() }
        }
    }

    @Test fun inactiveAlertPreviewDoesNotResolveOrMark() = withAlertPreference {
        val active = mutableStateOf(false)
        val opened = mutableListOf<Long>()
        ForumReadFixture { path ->
            when (path) {
                "/api/v1/alerts/108" -> 200 to """{"alert":{"content_type":"post","content_id":18,"read_date":0}}"""
                else -> 404 to "{}"
            }
        }.use { fixture ->
            fixture.repository.updateVerifiedViewer(42)
            compose.setContent {
                TuiVozTheme {
                    CompositionLocalProvider(vn.tuivoz.app.ui.LocalEntryActive provides active.value) {
                        val scope = rememberCoroutineScope()
                        val reads = remember(fixture.repository) {
                            AlertReadState(fixture.repository, scope, { fixture.repository.verifiedViewerId }, {})
                        }
                        AlertDestinationScreen(fixture.repository, 108, onPost = { opened += it },
                            onThread = {}, onConversation = {}, alertReads = reads)
                    }
                }
            }
            compose.waitForIdle()
            assertTrue(opened.isEmpty())
            assertTrue(fixture.requests.isEmpty())
        }
    }

    @Test fun keywordPreviewKeepsStyledHitVisibleAtPhoneAndSplitWidths() {
        val width = mutableStateOf(320.dp)
        val scale = mutableStateOf(1f)
        val appearance = mutableStateOf("light")
        val message = JsonPrimitive("[quote]CÀ PHÊ secret[/quote]" + "W".repeat(180) + "CÀ PHÊ")
        ForumReadFixture(searchPosts = setOf("/api/v1/search")) { path ->
            when (path) {
                "/api/v1/search" -> 200 to """{"search":{"search_id":11}}"""
                "/api/v1/search/11?page=1" -> 200 to """{"results":[{"result":{"post_id":18,"message":$message}},
                    {"result":{"post_id":19,"message":"[quote]secret cà phê[/quote]","Thread":{"title":"Chỉ trích dẫn"}}}]}"""
                else -> 404 to "{}"
            }
        }.use { fixture ->
            compose.setContent { TuiVozTheme(DisplayPreferences(appearance = appearance.value)) {
                val colors = androidx.compose.material3.MaterialTheme.colorScheme
                assertTrue(vn.tuivoz.app.ui.theme.contrastRatio(colors.onSecondaryContainer, colors.secondaryContainer) >= 4.5)
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale.value)) {
                    Box(Modifier.requiredWidth(width.value).requiredHeight(if (width.value == 840.dp) 390.dp else 640.dp)) {
                        vn.tuivoz.app.ui.navigation.AdaptiveDestination(fixture.repository, "search", navigate = { error(it) })
                    }
                }
            } }
            compose.onNodeWithText("Từ khóa").performTextInput("cà phê")
            compose.onNodeWithText("Tìm").performClick()
            val hit = compose.onNodeWithText("CÀ PHÊ", substring = true, useUnmergedTree = true)
            compose.waitUntil(5000) { hit.isDisplayed() }
            compose.onNodeWithText("Chỉ trích dẫn").assertExists()
            compose.onNodeWithText("secret", substring = true).assertDoesNotExist()
            for (size in listOf(320.dp, 840.dp)) for (font in listOf(1f, 2f)) {
                compose.runOnIdle {
                    width.value = size
                    scale.value = font
                    appearance.value = if (size == 840.dp) "amoled" else if (font == 2f) "dark" else "light"
                }
                val results = mutableListOf<TextLayoutResult>()
                hit.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
                val layout = results.single()
                val text = layout.layoutInput.text
                val span = text.spanStyles.single { it.item.fontWeight == FontWeight.Bold }
                assertTrue(vn.tuivoz.app.ui.theme.contrastRatio(span.item.color, span.item.background) >= 4.5)
                assertEquals("CÀ PHÊ", text.text.substring(span.start, span.end))
                assertTrue(layout.lineCount <= 3 && span.end <= layout.getLineEnd(layout.lineCount - 1, visibleEnd = true))
            }
            assertEquals(listOf("/api/v1/search", "/api/v1/search/11?page=1"), fixture.requests)
        }
    }

    @Test fun searchUsesOneMemberSearchAcrossAnEmptyPageAndDeliversThePostId() {
        val message = JsonPrimitive("Đầu bài ".repeat(60) + "[b]Cà phê[/b] và đoạn trích")
        ForumReadFixture(searchPosts = setOf("/api/v1/search/member")) { path ->
            when (path) {
                "/api/v1/search/member" -> 200 to """{"search":{"search_id":23}}"""
                "/api/v1/search/23?page=1" -> 200 to """{"results":[{"result":{"post_id":1,"message":"[quote]cà phê[/quote]cà"}}],"pagination":{"last_page":2}}"""
                "/api/v1/search/23?page=2" -> 200 to """{"results":[{"result":{"post_id":42,"thread_id":50,"message":$message,
                    "User":{"user_id":8,"username":"Minh"},"Thread":{"title":"Chủ đề mẫu","prefix":"thắc mắc","prefix_id":16}}}],"pagination":{"last_page":2}}"""
                else -> 404 to "{}"
            }
        }.use { fixture ->
            var opened: Long? = null
            compose.setContent {
                TuiVozTheme { SearchScreen(fixture.repository, onPost = { opened = it }, onThread = { error("Opened a thread") }) }
            }
            compose.onNodeWithText("Từ khóa").performTextInput("cà phê")
            compose.onNodeWithText("Bởi thành viên").performTextInput("8")
            assertTrue(fixture.requests.isEmpty())
            compose.onNodeWithText("Tìm").performClick()
            compose.waitUntil(5000) { compose.onNodeWithText("Không có bài khớp trên trang này", substring = true).isDisplayed() }
            compose.onNodeWithContentDescription("Trang sau").performClick()
            val result = compose.onNode(hasText("[thắc mắc] Chủ đề mẫu") and hasText("đoạn trích", substring = true) and hasClickAction())
            compose.waitUntil(5000) { result.isDisplayed() }
            compose.onNode(hasText("Minh") and hasClickAction()).assertIsDisplayed()
            compose.onNodeWithText("Mở kết quả").assertDoesNotExist()
            compose.onNodeWithText("đoạn trích", substring = true, useUnmergedTree = true).performTouchInput { click() }
            compose.runOnIdle { assertEquals(42L, opened) }
            assertEquals(listOf("/api/v1/search/member", "/api/v1/search/23?page=1", "/api/v1/search/23?page=2"), fixture.requests)
            assertEquals(listOf("""{"user_id":8,"content":"post"}"""), fixture.searchBodies)
        }
    }

    @Test fun searchResultOpensThePostInTheWideReader() {
        ForumReadFixture(searchPosts = setOf("/api/v1/search/member")) { path ->
            when (path) {
                "/api/v1/search/member" -> 200 to """{"search":{"search_id":23}}"""
                "/api/v1/search/23?page=1" -> 200 to """{"results":[{"result":{"post_id":42,"thread_id":50,"message":"[quote]secret[/quote]Cà phê","User":{"user_id":8,"username":"Minh"},"Thread":{"title":"Mẫu"}}}],"pagination":{"last_page":1}}"""
                "/api/v1/posts/42" -> 200 to """{"post":{"thread_id":50,"position":0}}"""
                "/api/v1/threads/50?page=1" -> 200 to """{"thread":{"thread_id":50,"title":"Mẫu"},"posts":[{"post_id":42,"message":"Bài trong chủ đề"}]}"""
                else -> 200 to "{}"
            }
        }.use { fixture ->
            compose.setContent { TuiVozTheme { Box(Modifier.requiredWidth(840.dp)) {
                vn.tuivoz.app.ui.navigation.AdaptiveDestination(fixture.repository, "search", navigate = { error(it) })
            } } }
            compose.onNodeWithText("Bởi thành viên").performTextInput("8")
            compose.onNodeWithText("Tìm").performClick()
            val result = compose.onNode(hasText("Cà phê", substring = true) and hasClickAction())
            compose.waitUntil(5000) { result.isDisplayed() }
            compose.onNodeWithText("secret", substring = true).assertDoesNotExist()
            assertTrue(fixture.requests.none { it.startsWith("/api/v1/posts/") })
            result.performClick()
            compose.waitUntil(5000) { compose.onNodeWithText("Bài trong chủ đề").isDisplayed() }
            assertEquals(1, fixture.requests.count { it == "/api/v1/posts/42" })
        }
    }

    @Test fun replacingAKeywordSubmissionDiscardsItsLateSearchId() {
        val started = CountDownLatch(1)
        val finishFirst = CountDownLatch(1)
        val creates = AtomicInteger()
        ForumReadFixture(searchPosts = setOf("/api/v1/search")) { path ->
            when (path) {
                "/api/v1/search" -> if (creates.incrementAndGet() == 1) {
                    started.countDown()
                    finishFirst.await(5, TimeUnit.SECONDS)
                    200 to """{"search":{"search_id":10}}"""
                } else 200 to """{"search":{"search_id":11}}"""
                "/api/v1/search/11?page=1" -> 200 to """{"results":[{"result":{"post_id":9,
                    "Thread":{"title":"Đúng kết quả"},"message":"Máy chủ không cần khớp nguyên văn."}}]}"""
                else -> 404 to "{}"
            }
        }.use { fixture ->
            try {
                compose.setContent { TuiVozTheme { SearchScreen(fixture.repository) } }
                compose.onNodeWithText("Từ khóa").performTextInput("trước")
                compose.onNodeWithText("Tìm").performClick()
                compose.waitUntil(5000) { started.count == 0L }
                compose.onNodeWithText("Sửa tìm kiếm").performClick()
                compose.onNodeWithContentDescription("Xóa từ khóa").performClick()
                compose.onNodeWithText("Từ khóa").performTextInput("sau")
                compose.onNodeWithText("Tìm").performClick()
                finishFirst.countDown()
                compose.waitUntil(5000) { compose.onNodeWithText("Đúng kết quả").isDisplayed() }
                assertEquals(listOf("/api/v1/search", "/api/v1/search", "/api/v1/search/11?page=1"), fixture.requests)
                assertEquals(2, fixture.searchBodies.size)
            } finally { finishFirst.countDown() }
        }
    }

    @Test fun threadRowUsesOneOpenTargetAndExposesStatus() {
        var opened = 0
        compose.setContent {
            TuiVozTheme {
                ForumThreadRow(
                    ThreadEntry(
                        id = 42,
                        title = "Chủ đề kiểm tra",
                        author = "Người viết",
                        unread = true,
                        sticky = true,
                        open = false,
                        prefix = "Tin tức",
                        date = 1_700_000_000,
                        filterFields = mapOf("reply_count" to "12", "view_count" to "345")
                    ),
                    nowSeconds = 1_700_000_060,
                    onOpen = { opened++ }
                )
            }
        }
        compose.onNodeWithText("[Tin tức] Chủ đề kiểm tra").assertIsDisplayed()
            .assert(SemanticsMatcher("unread status") { it.config[SemanticsProperties.StateDescription].contains("Chưa đọc") })
            .performClick()
        compose.onNodeWithText("1 phút trước").assertIsDisplayed()
        compose.onNodeWithText("12 trả lời").assertIsDisplayed()
        compose.runOnIdle { assertEquals(1, opened) }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun mixedUnreadRowsKeepTheirWeightAndNeutralSurfacesAcrossThemes() {
        val appearance = mutableStateOf("dark")
        val color = mutableStateOf("catppuccin_mocha")
        val rows = listOf(
            ThreadEntry(11, "Chủ đề chưa đọc", "Người viết", unread = true),
            ThreadEntry(12, "Chủ đề đã đọc", "Người viết", unread = false),
            ThreadEntry(13, "Chủ đề không có trạng thái", "Người viết"),
            ThreadEntry(14, "Chủ đề được chọn", "Người viết", unread = true),
            ThreadEntry(15, "Chủ đề tô sáng", "Người viết", unread = true)
        )
        compose.setContent {
            TuiVozTheme(DisplayPreferences(appearance = appearance.value, color = color.value)) {
                Column {
                    rows.forEach { row -> ForumThreadRow(row, selected = row.id == 14L, highlighted = row.id == 15L) {} }
                }
            }
        }
        for ((mode, settings, fills) in listOf(
            Triple("mocha", "catppuccin_mocha", Color(0xFF1E1E2E) to Color(0xFF473F5E)),
            Triple("light", "voz", Color.White to Color(0xFFE9E1F5)),
            Triple("dark", "voz", Color(0xFF202324) to Color(0xFF3B3152))
        )) {
            compose.runOnIdle { appearance.value = if (mode == "light") "light" else "dark"; color.value = settings }
            for ((index, row) in rows.withIndex()) {
                val target = compose.onNode(hasText(row.title) and hasClickAction())
                val pixels = target.captureToImage().toPixelMap()
                assertEquals("$mode ${row.title}", if (index >= 3) fills.second else fills.first, pixels[pixels.width - 3, pixels.height / 2])
                val status = target.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)
                assertEquals(row.unread == true, status?.contains("Chưa đọc") == true)
                val layouts = mutableListOf<TextLayoutResult>()
                compose.onNodeWithText(row.title, useUnmergedTree = true)
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                assertEquals(if (row.unread == true) FontWeight.Bold else FontWeight.Normal, layouts.single().layoutInput.style.fontWeight)
                compose.onAllNodes(hasText(row.title) and hasClickAction()).assertCountEquals(1)
            }
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun ordinaryPostStaysNeutralForGuestAndOwnPostWithExplicitHighlights() {
        val signedIn = AtomicBoolean(false)
        val revision = mutableStateOf(0)
        val anchor = mutableStateOf(0L)
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TuiVozApplication
        val original = runBlocking { app.preferences.backup.first().filters }
        val highlight = FilterRule(action = "highlight", conditions = listOf(FilterCondition("post_text", value = "Bình luận thứ hai")))
        ForumReadFixture { path ->
            when (path.substringBefore('?')) {
                "/api/v1/threads/440" -> 200 to """{"thread":{"thread_id":440,"title":"Mẫu màu bài viết","is_unread":${signedIn.get()}},
                    "posts":[{"post_id":1,"user_id":88,"username":"Người viết","message":"Bình luận của tôi"},
                    {"post_id":2,"user_id":99,"username":"Thành viên","message":"Bình luận thứ hai"}],"pagination":{"last_page":1}}"""
                "/api/v1/auth/status" -> 200 to if (signedIn.get()) """{"loggedIn":true,"me":{"user_id":88,"username":"Người viết"}}"""
                    else """{"loggedIn":false}"""
                else -> 404 to "{}"
            }
        }.use { fixture ->
            try {
                runBlocking { app.preferences.update { it.copy(filters = emptyList()) } }
                compose.setContent {
                    TuiVozTheme(DisplayPreferences(appearance = "dark", color = "catppuccin_mocha")) {
                        key(revision.value, anchor.value) {
                            ThreadDetailScreen(fixture.repository, 440, initialPage = 1, selectedPost = anchor.value, onReply = { _, _ -> })
                        }
                    }
                }
                val list = compose.onNode(hasScrollToIndexAction())
                val neutral = Color(0xFF1E1E2E)
                val selected = Color(0xFF473F5E)
                fun postPixel(message: String): Color {
                    val body = compose.onNodeWithText(message).fetchSemanticsNode().boundsInWindow
                    val bounds = list.fetchSemanticsNode().boundsInWindow
                    val pixels = list.captureToImage().toPixelMap()
                    return pixels[pixels.width - 4, (body.center.y - bounds.top).toInt()]
                }
                fun awaitPosts() = compose.waitUntil(5000) { compose.onAllNodesWithText("Bình luận thứ hai").fetchSemanticsNodes().isNotEmpty() }
                awaitPosts()
                assertEquals(neutral, postPixel("Bình luận của tôi"))
                assertEquals(neutral, postPixel("Bình luận thứ hai"))
                compose.runOnIdle { signedIn.set(true); revision.value++ }
                awaitPosts()
                assertEquals(2, fixture.requests.count { it == "/api/v1/auth/status" })
                assertEquals(neutral, postPixel("Bình luận của tôi"))
                assertEquals(neutral, postPixel("Bình luận thứ hai"))
                runBlocking { app.preferences.update { it.copy(filters = listOf(highlight)) } }
                compose.waitUntil(5000) { postPixel("Bình luận thứ hai") == selected }
                assertEquals(neutral, postPixel("Bình luận của tôi"))
                runBlocking { app.preferences.update { it.copy(filters = emptyList()) } }
                compose.runOnIdle { anchor.value = 1L }
                awaitPosts()
                assertEquals(selected, postPixel("Bình luận của tôi"))
                assertEquals(neutral, postPixel("Bình luận thứ hai"))
            } finally {
                runBlocking { app.preferences.update { it.copy(filters = original) } }
            }
        }
    }

    @Test fun skipAndPendingPostUseRenderedIndicesIncludingHiddenPosts() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TuiVozApplication
        val original = runBlocking { app.preferences.backup.first().filters }
        val anchor = mutableStateOf(0L)
        val posts = (1..5).joinToString(",") { id ->
            val message = JsonPrimitive(when (id) {
                2, 5 -> "Bài xóa $id"
                3 -> "Bài ẩn 3"
                else -> "Bài thường $id\n" + "Dòng để cuộn.\n".repeat(70)
            })
            """{"post_id":$id,"username":"Người viết","message":$message}"""
        }
        ForumReadFixture { path ->
            if (path.startsWith("/api/v1/threads/441")) 200 to """{"thread":{"thread_id":441,"title":"Chủ đề đã lọc"},
                "posts":[$posts],"pagination":{"last_page":1}}"""
            else 200 to """{"loggedIn":false}"""
        }.use { fixture ->
            try {
                runBlocking { app.preferences.update { it.copy(filters = listOf(
                    FilterRule(action = "delete", conditions = listOf(FilterCondition("post_text", value = "Bài xóa"))),
                    FilterRule(action = "hide", conditions = listOf(FilterCondition("post_text", value = "Bài ẩn")))
                )) } }
                compose.setContent {
                    TuiVozTheme {
                        key(anchor.value) {
                            ThreadDetailScreen(fixture.repository, 441, initialPage = 1, selectedPost = anchor.value, onReply = { _, _ -> })
                        }
                    }
                }
                val skip = compose.onNodeWithContentDescription("Bài tiếp theo")
                val hidden = compose.onNodeWithText("Bài viết đã ẩn · Hiện")
                val last = compose.onNodeWithText("Bài thường 4", substring = true)
                compose.waitUntil(5000) { skip.isDisplayed() && skip.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Disabled) == null }
                skip.performClick()
                compose.onNodeWithText("Bài thường 1", substring = true).assertIsDisplayed()
                skip.performClick()
                hidden.assertIsDisplayed()
                skip.performClick()
                last.assertIsDisplayed()
                 val reverse = compose.onNodeWithContentDescription("Nhấn giữ để về bài trước")
                 reverse.performTouchInput { longClick() }
                 hidden.assertIsDisplayed()
                 compose.onNodeWithContentDescription("Bài tiếp theo").performTouchInput { longClick() }
                 compose.onNodeWithText("Bài thường 1", substring = true).assertIsDisplayed()
                assertEquals(1, fixture.requests.count { it.startsWith("/api/v1/threads/441") })
                assertTrue(fixture.requests.none { it.startsWith("/api/v1/posts") })
                compose.runOnIdle { anchor.value = 2L }
                compose.waitUntil(5000) { hidden.isDisplayed() }
                hidden.assertIsDisplayed()
                compose.runOnIdle { anchor.value = 5L }
                compose.waitUntil(5000) { last.isDisplayed() }
                last.assertIsDisplayed()
                hidden.assertIsNotDisplayed()
            } finally {
                runBlocking { app.preferences.update { it.copy(filters = original) } }
            }
        }
    }

    @Test fun renderedPageEndRevealsPagerWithoutFetchingNextPage() {
        ForumReadFixture { path ->
            val page = path.substringAfter("page=", "1").substringBefore('&').toInt()
            val rows = (1..if (page <= 2) 20 else 1).joinToString(",") {
                """{"post_id":${page * 100 + it},"message":"Nội dung $page.$it"}"""
            }
            when (path.substringBefore('?')) {
                "/api/v1/threads/445", "/api/v1/threads/445/posts" -> 200 to
                    """{"thread":{"thread_id":445,"title":"Đọc trang"},"posts":[$rows],"pagination":{"last_page":3}}"""
                else -> 200 to """{"loggedIn":false}"""
            }
        }.use { fixture ->
            compose.setContent {
                TuiVozTheme { ThreadDetailScreen(fixture.repository, 445, initialPage = 1, onReply = { _, _ -> }) }
            }
            fun awaitPage(page: Int) = compose.waitUntil(5000) {
                compose.onNodeWithText("Nội dung $page.1").isDisplayed()
            }
            awaitPage(1)
            val list = compose.onNode(hasScrollToIndexAction())
            list.performTouchInput { swipeUp(durationMillis = 550) }
            compose.waitForIdle()
            val next = compose.onNodeWithContentDescription("Trang sau")
            next.assertDoesNotExist()
            val requests = fixture.requests.count { it.startsWith("/api/v1/threads/445") }
            list.performScrollToIndex(20)
            compose.waitUntil(5000) { next.isDisplayed() }
            compose.onNodeWithContentDescription("Đến trang, Trang 1 trên 3").assertIsDisplayed()
            assertEquals(requests, fixture.requests.count { it.startsWith("/api/v1/threads/445") })
            next.assertIsEnabled().performClick()
            awaitPage(2)
            compose.onNodeWithText("Đọc trang").assertIsDisplayed()
            compose.onNodeWithContentDescription("Đến trang, Trang 2 trên 3").assertIsDisplayed()
            next.assertIsEnabled().performClick()
            awaitPage(3)
            compose.onNodeWithContentDescription("Đến trang, Trang 3 trên 3").assertIsDisplayed()
            next.assertIsNotEnabled()
            compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Trang cuối")).assertExists()
            assertTrue(fixture.requests.none { it.contains("page=4") })
        }
    }

    @Test fun threadFindHighlightsLocalHitsAndOnlyLoadsTheMatchedPage() {
        fun posts(page: Int) = when (page) {
            1 -> """{"post_id":1,"message":"Đầu bài. Cà phê một"},{"post_id":2,"message":"Cà phê hai"}"""
            3 -> """{"post_id":31,"message":"Cà phê trang ba"},{"post_id":31,"message":"Trùng ID"}"""
            else -> """{"post_id":20,"message":"[spoiler]Cà phê kín[/spoiler] Một trang khác"}"""
        }
        ForumReadFixture { path ->
            val page = path.substringAfter("page=", "1").toInt()
            when (path.substringBefore('?')) {
                "/api/v1/threads/443" -> 200 to """{"thread":{"thread_id":443,"title":"Đọc và tìm"},
                    "posts":[${posts(page)}],"pagination":{"last_page":4}}"""
                "/api/v1/threads/443/posts" -> 200 to """{"posts":[${posts(page)}]}"""
                else -> 200 to """{"loggedIn":false}"""
            }
        }.use { fixture ->
            compose.setContent {
                TuiVozTheme { ThreadDetailScreen(fixture.repository, 443, initialPage = 1, onReply = { _, _ -> }) }
            }
            compose.waitUntil(5000) { compose.onNodeWithText("Đầu bài.", substring = true).isDisplayed() }
            compose.onNodeWithContentDescription("Thao tác chủ đề").performClick()
            compose.onNodeWithText("Tìm trong chủ đề").performClick()
            compose.onNodeWithText("Tìm trong chủ đề").performTextInput("cà PHÊ")
            compose.waitUntil(5000) { compose.onNodeWithText("Trang 1 · 2 bài").isDisplayed() }
            compose.onNodeWithContentDescription("Kết quả trước").performClick()
            compose.onNodeWithText("Trang 1 · 2/2 bài").assertIsDisplayed()
            compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Kết quả hiện tại")).assertIsDisplayed()
            compose.onNodeWithContentDescription("Kết quả trước").performClick()
            compose.onNodeWithText("Trang 1 · 1/2 bài").assertIsDisplayed()
            compose.onNodeWithContentDescription("Kết quả tiếp theo").performClick()
            assertTrue(fixture.requests.none { it.contains("/posts") })
            compose.onNodeWithText("Tìm ở các trang sau").performClick()
            compose.waitUntil(5000) { compose.onNodeWithText("Trang 3 · 1/1 bài").isDisplayed() }
            compose.onNodeWithContentDescription("Đóng tìm trong chủ đề").performClick()
            compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Kết quả hiện tại")).assertDoesNotExist()
            compose.onNodeWithText("Cà phê trang ba").assertIsDisplayed()
            assertEquals(listOf("/api/v1/threads/443/posts?page=2", "/api/v1/threads/443/posts?page=3"),
                fixture.requests.filter { it.contains("/posts") })
            assertTrue(fixture.requests.none { it.contains("with_posts") && it.endsWith("page=2") })
        }
    }

    @Test fun closingThreadFindDiscardsAnInFlightHit() {
        val allowHit = CountDownLatch(1)
        val pageRead = CountDownLatch(1)
        ForumReadFixture { path ->
            when (path.substringBefore('?')) {
                "/api/v1/threads/444" -> 200 to """{"thread":{"thread_id":444,"title":"Vị trí ban đầu"},
                    "posts":[{"post_id":1,"message":"Bài đang đọc"}],"pagination":{"last_page":3}}"""
                "/api/v1/threads/444/posts" -> {
                    pageRead.countDown()
                    allowHit.await(5, TimeUnit.SECONDS)
                    200 to """{"posts":[{"post_id":22,"message":"Cà phê"}]}"""
                }
                else -> 200 to """{"loggedIn":false}"""
            }
        }.use { fixture ->
            try {
                compose.setContent {
                    TuiVozTheme { ThreadDetailScreen(fixture.repository, 444, initialPage = 1, onReply = { _, _ -> }) }
                }
                compose.waitUntil(5000) { compose.onNodeWithText("Bài đang đọc").isDisplayed() }
                compose.onNodeWithContentDescription("Thao tác chủ đề").performClick()
                compose.onNodeWithText("Tìm trong chủ đề").performClick()
                compose.onNodeWithText("Tìm trong chủ đề").performTextInput("Cà phê")
                compose.waitUntil(5000) { compose.onNodeWithText("Không tìm thấy trên trang này").isDisplayed() }
                compose.onNodeWithText("Tìm ở các trang sau").performClick()
                compose.waitUntil(5000) { pageRead.count == 0L }
                compose.onNodeWithText("Hủy").assertIsDisplayed()
                compose.onNodeWithContentDescription("Đóng tìm trong chủ đề").performClick()
                allowHit.countDown()
                compose.onNodeWithText("Bài đang đọc").assertIsDisplayed()
                compose.onNodeWithText("Cà phê").assertDoesNotExist()
                assertEquals(listOf("/api/v1/threads/444/posts?page=2"), fixture.requests.filter { it.contains("/posts") })
                assertEquals(1, fixture.requests.count { it == "/api/v1/threads/444/posts?page=2" })
            } finally { allowHit.countDown() }
        }
    }

    @Test fun forumTreeShowsLoadingRetryThenOnlyOpensNavigableNodes() {
        ForumReadFixture().use { fixture ->
            val opened = mutableListOf<Long>()
            compose.setContent {
                TuiVozTheme {
                    ForumScreen(fixture.repository, onForum = { opened.add(it) }, onReply = { _, _ -> })
                }
            }
            compose.onNodeWithContentDescription("Đang tải…").assertIsDisplayed().assertHasNoClickAction()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, androidx.compose.ui.semantics.LiveRegionMode.Polite))
            compose.onNodeWithText("Bài mới").assertIsDisplayed().assertHasClickAction()
            compose.onNodeWithContentDescription("Thêm").assertDoesNotExist()
            compose.onNodeWithContentDescription("Chỉnh sửa trang diễn đàn").assertDoesNotExist()
            compose.onNodeWithText("Chưa có chuyên mục.").assertDoesNotExist()
            fixture.respond(503, """{"errors":[{"message":"Không tải được dữ liệu mẫu."}]}""")
            compose.waitUntil(5000) { compose.onAllNodesWithText("Thử lại").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Thử lại").performClick()
            compose.onNodeWithContentDescription("Đang tải…").assertIsDisplayed()
            fixture.respond(200, """{"nodes":[
                {"node_id":1,"node_type_id":"Category","title":"Đại sảnh mẫu"},
                {"node_id":2,"parent_node_id":1,"node_type_id":"Forum","title":"Thảo luận mẫu","description":"Một mô tả dài có dấu tiếng Việt để kiểm tra cách trình bày."},
                {"node_id":3,"parent_node_id":1,"node_type_id":"LinkForum","title":"Liên kết mẫu"},
                {"node_id":4,"parent_node_id":1,"node_type_id":"SearchForum","title":"Tìm kiếm mẫu"}
            ]}""")
            compose.waitUntil(5000) { compose.onAllNodesWithText("Đại sảnh mẫu").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Đại sảnh mẫu").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).assertHasNoClickAction()
            compose.onNodeWithText("Liên kết mẫu").assertHasNoClickAction()
                .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Role))
            compose.onNodeWithText("Thảo luận mẫu").performClick()
            val search = compose.onNodeWithText("Tìm kiếm mẫu").assertHeightIsAtLeast(56.dp)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            search.performTouchInput { click(centerRight - androidx.compose.ui.geometry.Offset(22.dp.toPx(), 0f)) }
            search.performTouchInput { click(centerLeft + androidx.compose.ui.geometry.Offset(4.dp.toPx(), 0f)) }
            compose.runOnIdle { assertEquals(listOf(2L, 4L, 4L), opened) }
        }
    }

    @Test fun mixedDirectoryKeepsDepthAndCachedTargetsAfterRefreshFailure() {
        ForumReadFixture().use { fixture ->
            val longTitle = "Chuyên mục thảo luận về thiết bị và linh kiện máy tính ".repeat(2).trim()
            val description = "Mô tả đầy đủ dành cho bạn đọc trên diễn đàn ".repeat(3).trim()
            val nodes = listOf(
                ForumEntry(1, "Đầu"), ForumEntry(2, "Độc lập", type = "Category"),
                ForumEntry(3, "Cha", type = "Category"), ForumEntry(4, "Một", depth = 1),
                ForumEntry(5, "Con", type = "Category", depth = 1), ForumEntry(6, "Hai", depth = 2),
                ForumEntry(7, "Ba", depth = 3), ForumEntry(8, "Bốn", depth = 4),
                ForumEntry(9, "Năm", depth = 5), ForumEntry(10, "Trở về", depth = 1),
                ForumEntry(11, longTitle, description)
            )
            val snapshot = mutableStateOf(ForumDirectorySnapshot(nodes, loading = true, loaded = true))
            val width = mutableStateOf(320.dp)
            var opened = 0L
            compose.setContent {
                TestViewport(width.value, 1100.dp) {
                    TuiVozTheme {
                        ForumScreen(fixture.repository, directory = snapshot.value, onForum = { opened = it },
                            onReply = { _, _ -> })
                    }
                }
            }
            compose.onNodeWithContentDescription("Đang tải…").assertDoesNotExist()
            fun bounds(title: String) = compose.onNodeWithText(title, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val first = compose.onNodeWithText("Đầu").fetchSemanticsNode()
            val density = first.layoutInfo.density
            nodes.zipWithNext().forEach { (a, b) -> assertTrue(a.title, bounds(a.title).bottom < bounds(b.title).top) }
            listOf("Một", "Hai", "Ba", "Bốn", "Năm", "Trở về").zip(listOf(0, 8, 16, 24, 24, 0)).forEach { (name, offset) ->
                val inset = with(density) { (52 + offset).dp.toPx() }
                assertEquals(name, first.boundsInRoot.left + inset, bounds(name).left, 1f)
            }
            val end = compose.onNodeWithText("Năm").fetchSemanticsNode().boundsInRoot.bottom
            assertEquals(with(density) { 12.dp.toPx() }, compose.onNodeWithText("Trở về").fetchSemanticsNode().boundsInRoot.top - end, 1f)
            for (text in listOf(longTitle, description)) {
                val layouts = mutableListOf<TextLayoutResult>()
                compose.onNodeWithText(text, useUnmergedTree = true)
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                assertTrue(layouts.single().run { lineCount > 1 && !hasVisualOverflow && !isLineEllipsized(lineCount - 1) })
            }
            compose.runOnIdle {
                width.value = 640.dp
                snapshot.value = snapshot.value.copy(loading = false, error = "Lỗi cập nhật")
            }
            compose.onNodeWithText("Thử lại").assertIsDisplayed()
            val wideFirst = compose.onNodeWithText("Đầu").fetchSemanticsNode()
            val wideInset = with(wideFirst.layoutInfo.density) { 52.dp.toPx() }
            assertEquals(wideFirst.boundsInRoot.left + wideInset, bounds("Một").left, 1f)
            compose.onNodeWithText("Hai").performClick()
            compose.runOnIdle {
                assertEquals(6L, opened)
                snapshot.value = ForumDirectorySnapshot(loading = false, loaded = true)
            }
            compose.onNodeWithText("Chưa có chuyên mục.").assertIsDisplayed()
        }
    }

    @Test fun guestHomeOnlyRequestsNodesAndStatus() {
        ForumReadFixture { path ->
            when (path.substringBefore('?')) {
                "/api/v1/nodes" -> 200 to """{"nodes":[{"node_id":1,"node_type_id":"Category","title":"Diễn đàn mẫu"}]}"""
                "/api/v1/auth/status" -> 200 to """{"loggedIn":false,"me":null,"accounts":[]}"""
                else -> 404 to "{}"
            }
        }.use { fixture ->
            compose.setContent { TuiVozApp(shared = null, repositoryOverride = fixture.repository) }
            compose.waitUntil(5000) {
                compose.onAllNodesWithText("Diễn đàn mẫu").fetchSemanticsNodes().isNotEmpty() &&
                    fixture.requests.any { it == "/api/v1/auth/status" }
            }
            compose.onNodeWithText("Diễn đàn mẫu").assertIsDisplayed()
            compose.onNodeWithContentDescription("Chọn mục vị trí 1").assertIsDisplayed()
            compose.onNodeWithContentDescription("Chọn mục vị trí 2").assertIsDisplayed()
            assertEquals(listOf("/api/v1/auth/status", "/api/v1/nodes"), fixture.requests.sorted())
        }
    }

    @Test fun signedInHomeAddsOneUnreadRequestForEachInboxKind() {
        ForumReadFixture { path ->
            when (path.substringBefore('?')) {
                "/api/v1/nodes" -> 200 to """{"nodes":[{"node_id":1,"node_type_id":"Category","title":"Trang thành viên mẫu"}]}"""
                "/api/v1/auth/status" -> 200 to """{"loggedIn":true,"me":{"user_id":987654321,"username":"Mẫu"}}"""
                "/api/v1/alerts" -> 200 to """{"alerts":[]}"""
                "/api/v1/conversations" -> 200 to """{"conversations":[]}"""
                else -> 404 to "{}"
            }
        }.use { fixture ->
            compose.setContent { TuiVozApp(shared = null, repositoryOverride = fixture.repository) }
            compose.waitUntil(5000) {
                compose.onAllNodesWithText("Trang thành viên mẫu").fetchSemanticsNodes().isNotEmpty() &&
                    fixture.requests.any { it == "/api/v1/conversations?unread=1" }
            }
            compose.onNodeWithText("Trang thành viên mẫu").assertIsDisplayed()
            assertEquals(listOf("/api/v1/alerts?unread=1", "/api/v1/auth/status", "/api/v1/conversations?unread=1", "/api/v1/nodes"),
                fixture.requests.sorted())
        }
    }

    @Test fun scrollingLeavesActionReadsIdleAndExplicitReadsAreReused() {
        val attempts = AtomicInteger()
        val reactCalls = AtomicInteger()
        val posts = (1..36).joinToString(",") { id ->
            val message = JsonPrimitive("Bài mẫu $id\n" + "Nội dung diễn đàn để cuộn.\n".repeat(8))
            val counts = if (id == 1) ""","reaction_counts":{"1":5,"2":2}""" else ""
            val react = if (id == 1) "" else ""","can_react":false"""
            """{"post_id":$id,"user_id":8,"username":"Tác giả","message":$message$counts$react,
                "can_edit":false,"can_soft_delete":false,"can_bookmark":false,"visitor_reaction_id":0}"""
        }
        ForumReadFixture(postPaths = setOf("/api/v1/posts/1/react")) { path ->
            when (path.substringBefore('?')) {
                "/api/v1/threads/42" -> 200 to """{"thread":{"thread_id":42,"title":"Đọc thử"},"posts":[$posts],"pagination":{"last_page":1}}"""
                "/api/v1/auth/status" -> 200 to """{"loggedIn":true,"me":{"user_id":8,"username":"Tác giả"}}"""
                "/api/v1/posts/1" -> if (attempts.incrementAndGet() == 1) 503 to """{"errors":[{"message":"Lỗi mẫu"}]}"""
                    else 200 to """{"post":{"post_id":1,"can_report":false,"can_react":true,"visitor_reaction_id":0}}"""
                "/api/v1/posts/1/react" -> 200 to if (reactCalls.incrementAndGet() == 2) """{"action":"delete"}""" else """{"action":"add"}"""
                "/api/v1/reactions" -> 200 to """{"reactions":[
                    {"reaction_id":1,"title":"Ưng","active":true},
                    {"reaction_id":2,"title":"Gạch","active":true},
                    {"reaction_id":3,"title":"Haha","active":true}]}"""
                else -> 404 to "{}"
            }
        }.use { fixture ->
            compose.setContent {
                TuiVozTheme { ThreadDetailScreen(fixture.repository, 42, initialPage = 1, onReply = { _, _ -> }) }
            }
            compose.waitUntil(10000) {
                compose.onAllNodesWithContentDescription("Ưng, 5, chưa thả").fetchSemanticsNodes().isNotEmpty()
            }
            val list = compose.onNode(hasScrollToIndexAction())
            fun detailReads() = fixture.requests.count { it.startsWith("/api/v1/posts") && !it.endsWith("/react") }
            fun catalogReads() = fixture.requests.count { it == "/api/v1/reactions" }
            assertEquals(1, catalogReads())
            assertEquals(0, detailReads())
            compose.onNodeWithText("Cảm xúc").assertDoesNotExist()
            compose.onNodeWithContentDescription("Thao tác khác").assertDoesNotExist()
            compose.onNodeWithText("Không có thao tác khác.").assertDoesNotExist()
            compose.onAllNodesWithContentDescription("Cảm xúc khác").onFirst().assertExists()
            compose.onNodeWithContentDescription("Gạch, 2, chưa thả").assertExists()

            list.performScrollToIndex(30)
            list.performScrollToIndex(0)
            compose.waitForIdle()
            assertEquals(0, detailReads())
            assertEquals(1, catalogReads())

            list.performScrollToIndex(1)
            val up = compose.onNodeWithContentDescription("Ưng, 5, chưa thả")
            up.assertIsDisplayed().assertIsEnabled().performClick()
            compose.waitUntil(5000) { detailReads() == 1 }
            compose.waitForIdle()
            compose.onNodeWithContentDescription("Ưng, 5, chưa thả").assertIsEnabled()
            assertEquals(0, reactCalls.get())

            compose.onNodeWithContentDescription("Ưng, 5, chưa thả").performClick()
            compose.waitUntil(5000) {
                compose.onAllNodesWithContentDescription("Ưng, 6, đã thả").fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(2, detailReads())
            assertEquals(1, reactCalls.get())
            assertEquals(1, fixture.requests.count { it.startsWith("/api/v1/threads/42") })

            compose.onNodeWithContentDescription("Ưng, 6, đã thả").performClick()
            compose.waitUntil(5000) {
                compose.onAllNodesWithContentDescription("Ưng, 5, chưa thả").fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(2, detailReads())
            assertEquals(2, reactCalls.get())
            assertEquals(1, catalogReads())
            assertEquals(1, fixture.requests.count { it.startsWith("/api/v1/threads/42") })
            compose.onNodeWithText("Đã bỏ cảm xúc").assertExists()
            up.performClick()
            compose.waitUntil(5000) { compose.onNodeWithContentDescription("Ưng, 6, đã thả").isDisplayed() }
            compose.onNodeWithContentDescription("Gạch, 2, chưa thả").performClick()
            compose.waitUntil(5000) { compose.onNodeWithContentDescription("Gạch, 3, đã thả").isDisplayed() }
            up.assertExists()
            assertEquals(4, reactCalls.get())
            compose.onNodeWithText("Không có thao tác khác.").assertDoesNotExist()
        }
    }

    @Test fun reactionCompletesOnceAfterItsLazyRowLeavesComposition() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val posts = (1..36).joinToString(",") { id ->
            val message = JsonPrimitive("Bài mẫu $id\n" + "Nội dung để cuộn.\n".repeat(8))
            val counts = if (id == 1) "\"reaction_counts\":{\"1\":5}," else ""
            """{"post_id":$id,"user_id":8,"username":"Tác giả","message":$message,$counts"can_react":true,"can_edit":false,"can_soft_delete":false,"can_bookmark":false,"visitor_reaction_id":0}"""
        }
        ForumReadFixture(postPaths = setOf("/api/v1/posts/1/react")) { path ->
            when (path.substringBefore('?')) {
                "/api/v1/threads/42" -> 200 to """{"thread":{"thread_id":42,"title":"Phản ứng đang chờ","can_reply":false},"posts":[$posts],"pagination":{"last_page":1}}"""
                "/api/v1/posts/1/react" -> {
                    started.countDown()
                    check(release.await(10, TimeUnit.SECONDS)) { "Test did not release the delayed reaction." }
                    200 to """{"action":"add"}"""
                }
                "/api/v1/reactions" -> 200 to """{"reactions":[{"reaction_id":1,"title":"Ưng","active":true}]}"""
                "/api/v1/auth/status" -> 200 to """{"loggedIn":true,"me":{"user_id":7,"username":"Người xem"},"accounts":[]}"""
                else -> 200 to "{}"
            }
        }.use { fixture ->
            try {
                compose.setContent { TuiVozTheme { ThreadDetailScreen(fixture.repository, 42, initialPage = 1, onReply = { _, _ -> }) } }
                compose.waitUntil(10000) { compose.onAllNodesWithContentDescription("Ưng, 5, chưa thả").fetchSemanticsNodes().isNotEmpty() }
                val list = compose.onNode(hasScrollToIndexAction())
                list.performScrollToIndex(0)
                compose.onNodeWithContentDescription("Ưng, 5, chưa thả").performClick()
                assertTrue("Reaction request never reached the fixture.", started.await(5, TimeUnit.SECONDS))
                list.performScrollToIndex(30)
                compose.waitForIdle()
                assertTrue(fixture.requests.count { it == "/api/v1/posts/1/react" } == 1)
                release.countDown()
                list.performScrollToIndex(0)
                compose.waitUntil(5000) { compose.onAllNodesWithContentDescription("Ưng, 6, đã thả").fetchSemanticsNodes().isNotEmpty() }
                assertEquals(1, fixture.requests.count { it == "/api/v1/posts/1/react" })
            } finally { release.countDown() }
        }
    }

    @Test fun threadRowLatestPageAndAuthorTargetsAreIndependent() {
        var opened = 0
        var latest: Int? = null
        val members = mutableListOf<Long>()
        compose.setContent {
            TuiVozTheme {
                CompositionLocalProvider(LocalOpenMember provides { members += it }) {
                    ForumThreadRow(
                        ThreadEntry(42, "Chủ đề dài", "Người viết", prefix = "Tin tức",
                            forum = "Điểm báo", date = 1_699_996_600,
                            lastAuthor = "Người cuối", lastDate = 1_700_000_100, lastAuthorId = 9,
                            filterFields = mapOf("user_id" to "7", "reply_count" to "20", "view_count" to "5")),
                        nowSeconds = 1_700_000_200, gutter = 12.dp,
                        onOpenLatestPage = { latest = it }, onOpen = { opened++ })
                }
            }
        }
        compose.onNodeWithText("[Tin tức] Chủ đề dài", useUnmergedTree = true).performTouchInput { click() }
        compose.onNode(hasText("Người viết") and hasClickAction())
            .assertHeightIsAtLeast(48.dp).performTouchInput { click() }
        compose.onNodeWithText("1 phút trước").assertIsDisplayed()
        compose.onNodeWithText("1 giờ trước", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Điểm báo", substring = true).assertDoesNotExist()
        compose.onNodeWithText("lượt xem", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Người cuối").assertDoesNotExist()
        val pageAction = compose.onNode(lastPageRow("Chủ đề dài")).assert(hasText("20 trả lời"))
        pageAction.assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp).performTouchInput { longClick(androidx.compose.ui.geometry.Offset(5f, 10f)) }
        compose.onNodeWithText("Mới nhất").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(1, opened)
            assertEquals(listOf(7L), members)
            assertEquals(2, latest)
        }
    }

    @Test fun threadRowOmitsLatestForMissingMalformedCountsAndPlainAuthorText() {
        compose.setContent {
            TuiVozTheme {
                Column {
                    ForumThreadRow(ThreadEntry(1, "Thiếu trả lời", "A"), onOpen = {})
                    ForumThreadRow(ThreadEntry(2, "Sai trả lời", "B",
                        filterFields = mapOf("reply_count" to "bad")), onOpen = {})
                    ForumThreadRow(ThreadEntry(3, "Âm trả lời", "C",
                        filterFields = mapOf("reply_count" to "-1")), onOpen = {})
                    ForumThreadRow(ThreadEntry(4, "Đúng một trang", "D",
                        filterFields = mapOf("reply_count" to "19")), onOpen = {})
                }
            }
        }
        listOf("Thiếu trả lời", "Sai trả lời", "Âm trả lời", "Đúng một trang").forEach {
            compose.onNodeWithText(it).assertIsDisplayed()
        }
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick)).assertCountEquals(0)
        compose.onNodeWithText("Mới nhất").assertDoesNotExist()
        listOf("A", "B", "C", "D").forEach { name ->
            compose.onAllNodesWithText(name, useUnmergedTree = true).assertCountEquals(2)
                .assertAll(hasClickAction().not())
        }
    }

    @Test fun forumDetailShowsOnlyDirectVisibleChildForumsInOrder() {
        var opened: Long? = null
        ForumReadFixture { path ->
            when (path.substringBefore('?')) {
                "/api/v1/nodes" -> 200 to """{"nodes":[
                    {"node_id":1,"parent_node_id":0,"node_type_id":"Category","title":"Nhóm mẫu"},
                    {"node_id":2,"parent_node_id":1,"node_type_id":"Forum","title":"Diễn đàn cha"},
                    {"node_id":3,"parent_node_id":2,"node_type_id":"Forum","title":"Con bị ẩn","display_in_list":false},
                    {"node_id":4,"parent_node_id":2,"node_type_id":"SearchForum","title":"Con hiển thị"},
                    {"node_id":5,"parent_node_id":2,"node_type_id":"Category","title":"Con nhóm"},
                    {"node_id":6,"parent_node_id":2,"node_type_id":"Forum","title":"Con thứ hai"}]}"""
                "/api/v1/forums/2/threads" -> 200 to """{"threads":[{"thread_id":42,"title":"Chủ đề trong cha","username":"A"}],"pagination":{"last_page":1}}"""
                else -> 200 to "{}"
            }
        }.use { fixture ->
            compose.setContent {
                TuiVozTheme {
                    ForumScreen(fixture.repository, forumId = 2, onForum = { opened = it }, onReply = { _, _ -> })
                }
            }
            compose.waitUntil(5000) { compose.onAllNodesWithText("Chủ đề trong cha").fetchSemanticsNodes().isNotEmpty() }
            val first = compose.onNodeWithText("Con hiển thị", useUnmergedTree = true)
            val second = compose.onNodeWithText("Con thứ hai", useUnmergedTree = true)
            first.assertIsDisplayed(); second.assertIsDisplayed()
            assertTrue(first.getUnclippedBoundsInRoot().top < second.getUnclippedBoundsInRoot().top)
            compose.onNodeWithText("Con bị ẩn").assertDoesNotExist()
            compose.onNodeWithText("Con nhóm").assertDoesNotExist()
            compose.onNodeWithText("Con hiển thị").assertHeightIsAtLeast(56.dp)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)).performClick()
            compose.runOnIdle { assertEquals(4L, opened) }
        }
    }

    @Test fun splitForumReselectsQuoteSource() = compose.checkSplitReselection(false, false)
    @Test fun splitForumReselectsLastPageOfQuoteSource() = compose.checkSplitReselection(false, true)

    @Test fun splitForumLatestActionRequestsPageForAlreadySelectedThread() {
        val fixturePaths = CopyOnWriteArrayList<String>()
        ForumReadFixture { path ->
            fixturePaths.add(path)
            val page = Regex("page=(\\d+)").find(path)?.groupValues?.get(1)?.toIntOrNull() ?: 1
            when (path.substringBefore('?')) {
                "/api/v1/threads" -> 200 to """{"threads":[{"thread_id":742,"title":"Chủ đề dài","username":"A","reply_count":20,"view_count":99}],"pagination":{"last_page":1}}"""
                "/api/v1/threads/742" -> 200 to """{"thread":{"thread_id":742,"title":"Chủ đề dài","can_reply":false},
                    "posts":[{"post_id":${if (page == 1) 1 else 21},"username":"Tác giả","message":"${if (page == 1) "Trang một" else "Trang hai"}","post_date":1700000000}],
                    "pagination":{"last_page":2}}"""
                "/api/v1/auth/status" -> 200 to """{"loggedIn":false}"""
                else -> 200 to "{}"
            }
        }.use { fixture ->
            compose.setContent {
                TuiVozTheme {
                    Box(Modifier.requiredWidth(720.dp)) {
                        ForumScreen(fixture.repository, listKind = ForumMode.LATEST, onReply = { _, _ -> })
                    }
                }
            }
            compose.waitUntil(5000) { compose.onAllNodesWithText("Chủ đề dài").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Chủ đề dài").performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Trang một").fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(lastPageRow("Chủ đề dài")).performSemanticsAction(SemanticsActions.OnLongClick)
            compose.waitUntil(5000) { compose.onAllNodesWithText("Trang hai").fetchSemanticsNodes().isNotEmpty() }
            assertTrue(fixturePaths.any { it.startsWith("/api/v1/threads/742") && it.contains("page=2") })
        }
    }

    @Test fun pendingProfileHasOneAnnouncementAcrossTabsAndPanes() {
        val release = CountDownLatch(1)
        val width = androidx.compose.runtime.mutableIntStateOf(320)
        ForumReadFixture { path ->
            if (path.substringBefore('?') == "/api/v1/users/42") {
                release.await(10, TimeUnit.SECONDS)
                200 to """{"user":{"user_id":42,"username":"Profile42"}}"""
            } else 200 to "{}"
        }.use { fixture ->
            compose.setContent {
                TuiVozTheme {
                    Box(Modifier.requiredWidth(width.intValue.dp)) {
                        ProfileScreen(fixture.repository, 42, onThread = {}, onPost = {}, onProfilePost = {})
                    }
                }
            }
            try {
                compose.waitUntil(5000) { fixture.requests.any { it.startsWith("/api/v1/users/42") } }
                val loading = compose.onAllNodesWithContentDescription("Đang tải…", useUnmergedTree = true)
                loading.assertCountEquals(1)
                compose.runOnIdle { width.intValue = 900 }
                loading.assertCountEquals(1)
                compose.onNodeWithText("Giới thiệu").performClick()
                loading.assertCountEquals(1)
            } finally { release.countDown() }
            compose.waitUntil(5000) { compose.onAllNodesWithText("Profile42").fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodesWithContentDescription("Đang tải…", useUnmergedTree = true).assertCountEquals(0)
            assertEquals(1, fixture.requests.count { it.substringBefore('?') == "/api/v1/users/42" })
        }
    }

    @Test fun profileTabsCreateScopedMemberSearchesAndReuseSearchIdWhenPaging() {
        lateinit var fixtureRef: ForumReadFixture
        val userJson = """{"user":{"user_id":42,"username":"Thành viên","can_post_profile":false}}"""
        val wallJson = """{"profile_posts":[{"profile_post_id":1,"username":"Thành viên","message":"Bài tường mẫu"}],"pagination":{"last_page":1}}"""
        ForumReadFixture(searchPosts = setOf("/api/v1/search/member")) { path ->
            when {
                path.substringBefore('?') == "/api/v1/users/42" -> 200 to userJson
                path.substringBefore('?') == "/api/v1/users/42/profile-posts" -> 200 to wallJson
                path == "/api/v1/search/member" -> {
                    val body = fixtureRef.searchBodies.last()
                    val id = when {
                        body.contains("\"content\":\"thread\"") -> 33
                        body.contains("\"content\":\"post\"") -> 31
                        else -> 32
                    }
                    200 to """{"search":{"search_id":$id}}"""
                }
                path.startsWith("/api/v1/search/31") -> {
                    val page = Regex("page=(\\d+)").find(path)?.groupValues?.get(1)?.toIntOrNull() ?: 1
                    if (page == 1) 200 to """{"results":[{"result":{"post_id":100,"thread_id":200,"message":"Hoạt động một",
                        "post_date":1700000100,"User":{"user_id":42,"username":"Thành viên"},"Thread":{"title":"Chủ đề hoạt động"}}}],"pagination":{"last_page":2}}"""
                    else 200 to """{"results":[{"result":{"post_id":101,"thread_id":200,"message":"Hoạt động hai",
                        "post_date":1700000200,"User":{"user_id":42,"username":"Thành viên"},"Thread":{"title":"Chủ đề hoạt động"}}}],"pagination":{"last_page":2}}"""
                }
                path.startsWith("/api/v1/search/32") -> 200 to """{"results":[
                    {"type":"thread","result":{"thread_id":300,"title":"Chủ đề đăng","prefix":"Tin tức","prefix_id":13,"username":"Thành viên","user_id":42,"message":"Mở đầu chủ đề"}},
                    {"type":"profile_post","result":{"profile_post_id":400,"message":"Bài tường tìm thấy","User":{"user_id":42,"username":"Thành viên"}}}],
                    "pagination":{"last_page":1}}"""
                path.startsWith("/api/v1/search/33") -> 200 to """{"results":[{"type":"thread","result":{"thread_id":301,"title":"Chỉ chủ đề","username":"Thành viên","user_id":42,"message":"Nội dung chủ đề"}}],"pagination":{"last_page":1}}"""
                else -> 200 to "{}"
            }
        }.use { fixture ->
            fixtureRef = fixture
            var threadOpened: Long? = null
            var postOpened: Long? = null
            var profilePostOpened: Long? = null
            compose.setContent {
                TuiVozTheme {
                    ProfileScreen(fixture.repository, 42, onThread = { threadOpened = it }, onPost = { postOpened = it },
                        onProfilePost = { profilePostOpened = it })
                }
            }
            compose.waitUntil(5000) { compose.onAllNodesWithText("Bài tường mẫu").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Hoạt động gần đây").performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Hoạt động một").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Hoạt động gần đây").assertIsSelected()
            assertEquals("""{"user_id":42,"content":"post"}""", fixture.searchBodies.last())
            val activityCreates = fixture.searchBodies.size
            compose.onNodeWithContentDescription("Trang sau").performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Hoạt động hai").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(activityCreates, fixture.searchBodies.size)
            assertTrue(fixture.requests.contains("/api/v1/search/31?page=2"))
            compose.onNodeWithText("Hoạt động một").assertDoesNotExist()
            compose.onNodeWithText("Chủ đề hoạt động").assertExists()

            compose.onNodeWithText("Bài đã đăng").performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("[Tin tức] Chủ đề đăng").fetchSemanticsNodes().isNotEmpty() }
            assertEquals("""{"user_id":42}""", fixture.searchBodies.last())
            assertTrue(fixture.requests.contains("/api/v1/search/32?page=1"))
            compose.onNode(hasText("Bài trên tường") and hasText("Bài tường tìm thấy") and hasClickAction()).performClick()
            compose.runOnIdle { assertEquals(400L, profilePostOpened) }
            compose.onNode(hasText("[Tin tức] Chủ đề đăng") and hasClickAction()).performClick()
            compose.runOnIdle { assertEquals(300L, threadOpened); assertEquals(null, postOpened) }

            compose.onNodeWithText("Chủ đề đã đăng").performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Chỉ chủ đề").fetchSemanticsNodes().isNotEmpty() }
            assertEquals("""{"user_id":42,"content":"thread"}""", fixture.searchBodies.last())
            assertTrue(fixture.requests.contains("/api/v1/search/33?page=1"))
        }
    }

    @Test fun profileSummaryAboutAndMessageActionRespectViewerAndSafety() {
        val viewer = mutableStateOf<Long?>(7L)
        val userJson = """{"user":{"user_id":42,"username":"Hồ Sơ","user_title":"Thành viên tích cực",
            "location":"Hà Nội","register_date":1700000000,"last_activity":1700003600,
            "message_count":12,"reaction_score":34,"trophy_points":5,"can_post_profile":false,
            "can_converse":true,"website":"https://safe.example",
            "about":"[b]Giới thiệu riêng[/b] [url=https://safe.example/a]Liên kết an toàn[/url]",
            "signature":"[i]Chữ ký mẫu[/i]",
            "custom_fields":{"facebook":"fb-name","skype":"sky-name","hidden":{"nested":"bí mật"},"empty":null}}}"""
        ForumReadFixture { path ->
            when (path.substringBefore('?')) {
                "/api/v1/users/42" -> 200 to userJson
                "/api/v1/users/42/profile-posts" -> 200 to """{"profile_posts":[],"pagination":{"last_page":1}}"""
                else -> 200 to "{}"
            }
        }.use { fixture ->
            var composed: Pair<String, Long>? = null
            compose.setContent {
                TuiVozTheme {
                    vn.tuivoz.app.ui.components.ExternalLinkHost(fixture.repository) {
                        ProfileScreen(fixture.repository, 42, onCompose = { kind, id -> composed = kind to id },
                            accountKey = 1, viewerId = viewer.value)
                    }
                }
            }
            compose.waitUntil(5000) { compose.onAllNodesWithText("Hồ Sơ").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Thành viên tích cực").assertIsDisplayed()
            compose.onNodeWithText("Từ Hà Nội").assertIsDisplayed()
            compose.onNodeWithText("Tham gia", substring = true).assertIsDisplayed()
            compose.onNodeWithText("Hoạt động gần nhất", substring = true).assertIsDisplayed()
            compose.onNodeWithText("Bài viết: 12 · Điểm tương tác: 34 · Điểm thành tích: 5").assertIsDisplayed()
            compose.onNodeWithText("Gửi tin nhắn").assertIsDisplayed().performClick()
            compose.runOnIdle { assertEquals("conversation" to 42L, composed) }

            compose.onNodeWithText("Giới thiệu").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            compose.waitUntil(5000) { compose.onAllNodesWithText("Liên kết an toàn", substring = true).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Giới thiệu riêng", substring = true).assertIsDisplayed()
            compose.onNodeWithText("Chữ ký mẫu", substring = true).assertIsDisplayed()
            compose.onNodeWithText("fb-name").assertIsDisplayed()
            compose.onNodeWithText("https://safe.example").assertIsDisplayed().performSemanticsAction(SemanticsActions.OnLongClick)
            compose.onNodeWithText("Liên kết bên ngoài").assertIsDisplayed()
            compose.onNodeWithText("safe.example").assertIsDisplayed()
            compose.onNodeWithText("Hủy").performClick()
            compose.onNodeWithText("bí mật").assertDoesNotExist()
            compose.onNodeWithText("null", substring = true).assertDoesNotExist()

            compose.runOnIdle { viewer.value = null }
            compose.waitUntil(5000) { compose.onAllNodesWithText("Gửi tin nhắn").fetchSemanticsNodes().isEmpty() }
        }
    }

    @Test fun profileAboutEmptyStateAndNonConversableTargetHideMessageAction() {
        ForumReadFixture { path ->
            when (path.substringBefore('?')) {
                "/api/v1/users/43" -> 200 to """{"user":{"user_id":43,"username":"Trống","can_converse":false}}"""
                "/api/v1/users/43/profile-posts" -> 200 to """{"profile_posts":[],"pagination":{"last_page":1}}"""
                else -> 200 to "{}"
            }
        }.use { fixture ->
            compose.setContent { TuiVozTheme { ProfileScreen(fixture.repository, 43, accountKey = 1, viewerId = 7) } }
            compose.waitUntil(5000) { compose.onAllNodesWithText("Trống").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Gửi tin nhắn").assertDoesNotExist()
            compose.onNodeWithText("Giới thiệu").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            compose.waitUntil(5000) {
                compose.onAllNodesWithText("Thành viên này chưa điền thông tin giới thiệu.").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Bài viết", substring = true).assertDoesNotExist()
            compose.onNodeWithText("null", substring = true).assertDoesNotExist()
        }
    }

    @Test fun uncertainConversationEditNeedsASuccessfulReadAndAcknowledgmentDespiteMarkReadFailure() {
        val failReads = java.util.concurrent.atomic.AtomicBoolean(false)
        val holdRead = java.util.concurrent.atomic.AtomicBoolean(false)
        val started = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        ForumReadFixture(postPaths = setOf("/api/v1/conversation-messages/1", "/api/v1/conversations/9/mark-read")) { path ->
            when (path.substringBefore('?')) {
                "/api/v1/conversation-messages/1" -> { failReads.set(true); 503 to "{}" }
                "/api/v1/conversations/9/mark-read" -> 403 to "{}"
                "/api/v1/conversations/9" -> {
                    if (holdRead.get()) { started.countDown(); check(release.await(10, java.util.concurrent.TimeUnit.SECONDS)) }
                    if (failReads.get()) 503 to "{}"
                    else 200 to """{"conversation":{"conversation_id":9,"title":"Kiểm tra sửa","can_reply":false,"can_leave":true,
                        "is_unread":true,"last_message_date":123},"messages":[{"message_id":1,"message":"Tin nhắn gốc","can_edit":true,
                        "User":{"user_id":5,"username":"Minh"}}],"pagination":{"last_page":1}}"""
                }
                else -> 200 to "{}"
            }
        }.use { fixture ->
            try {
                compose.setContent { TuiVozTheme { ConversationScreen(fixture.repository, 9, {}, {}) } }
                compose.waitUntil(5000) { compose.onAllNodesWithText("Sửa tin nhắn").fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithText("Sửa tin nhắn").performClick()
                compose.onNode(hasSetTextAction()).performTextReplacement("Nội dung đã sửa")
                compose.onNodeWithText("Lưu").performClick()
                compose.waitUntil(5000) { compose.onAllNodesWithText("Kiểm tra kết quả").fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithText("Lưu").assertIsNotEnabled()
                compose.onNodeWithText("Nội dung đã sửa").assertExists()
                compose.onNodeWithText("Kiểm tra kết quả").performClick()
                compose.waitUntil(5000) { fixture.requests.count { it.startsWith("/api/v1/conversations/9?") } >= 3 }
                compose.onNodeWithText("Đã kiểm tra, cho phép sửa lại").assertDoesNotExist()
                compose.onNodeWithText("Hủy").performClick()
                compose.onNodeWithText("Đánh dấu đã đọc").performClick()
                compose.waitUntil(5000) { fixture.requests.contains("/api/v1/conversations/9/mark-read") }
                compose.onNodeWithText("Rời hội thoại").assertIsNotEnabled()
                compose.waitUntil(5000) { compose.onAllNodes(hasText("Kiểm tra kết quả sửa") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
                failReads.set(false)
                holdRead.set(true)
                compose.onNodeWithText("Kiểm tra kết quả sửa").assertIsDisplayed().assertIsEnabled().performClick()
                compose.waitUntil(5000) { started.count == 0L }
                compose.onNodeWithText("Đã kiểm tra, cho phép tiếp tục").assertDoesNotExist()
                release.countDown()
                compose.waitUntil(5000) { compose.onAllNodesWithText("Đã kiểm tra, cho phép tiếp tục").fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithText("Đã kiểm tra, cho phép tiếp tục").performClick()
                compose.onNodeWithText("Rời hội thoại").assertIsEnabled()
                compose.onNodeWithText("Sửa tin nhắn").assertIsEnabled()
                assertEquals(1, fixture.requests.count { it == "/api/v1/conversation-messages/1" })
            } finally { release.countDown() }
        }
    }

    @Test fun uncertainReportStaysLockedAcrossDialogDismissalWithoutASecondWrite() = checkReportLock(false)

    @Test fun uncertainReportStaysLockedOnlyForItsPostAcrossPages() = checkReportLock(true)

    private fun checkReportLock(changePage: Boolean) {
        ForumReadFixture(postPaths = setOf("/api/v1/posts/1/report", "/api/v1/posts/2/report")) { path ->
            val id = if (path.endsWith("?page=2")) 2 else 1
            when (path.substringBefore('?')) {
                "/api/v1/threads/42" -> 200 to """{"thread":{"thread_id":42,"title":"Kiểm tra báo cáo","can_reply":false},
                    "posts":[{"post_id":$id,"user_id":8,"username":"Tác giả","message":"Bài được báo cáo $id","can_report":true,
                        "can_react":false,"can_edit":false,"can_soft_delete":false,"can_hard_delete":false,"can_warn":false,"can_bookmark":false}],
                    "pagination":{"last_page":${if (changePage) 2 else 1}}}"""
                "/api/v1/posts/1/report" -> 503 to "{}"
                "/api/v1/auth/status" -> 200 to """{"loggedIn":true,"me":{"user_id":7,"username":"Người xem"},"accounts":[]}"""
                else -> 200 to "{}"
            }
        }.use { fixture ->
            fun pressBack() {
                val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
                android.os.ParcelFileDescriptor.AutoCloseInputStream(
                    automation.executeShellCommand("input keyevent KEYCODE_BACK")
                ).use { it.readBytes() }
            }
            compose.setContent { TuiVozTheme { ThreadDetailScreen(fixture.repository, 42, initialPage = 1, onReply = { _, _ -> }) } }
            compose.waitUntil(5000) { compose.onAllNodesWithContentDescription("Thao tác khác của bài viết").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("Thao tác khác của bài viết").performClick()
            compose.onNodeWithText("Báo cáo").performClick()
            compose.onNode(hasSetTextAction()).performTextReplacement("Lý do mẫu")
            compose.onNodeWithText("Gửi báo cáo").performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Đã hiểu, mở khóa").fetchSemanticsNodes().isNotEmpty() }
            repeat(2) { compose.onNodeWithText("Gửi báo cáo").assertIsNotEnabled().performClick() }
            compose.onNodeWithText("Hủy").performClick()
            if (changePage) {
                compose.onNodeWithContentDescription("Trang sau").performClick()
                compose.waitUntil(5000) { compose.onNodeWithText("Bài được báo cáo 2").isDisplayed() }
                compose.onNodeWithContentDescription("Thao tác khác của bài viết").performClick()
                compose.onNodeWithText("Báo cáo").assertIsEnabled()
                pressBack()
                compose.onNodeWithContentDescription("Trang trước").performClick()
                compose.waitUntil(5000) { compose.onNodeWithText("Bài được báo cáo 1").isDisplayed() }
            }
            compose.onNodeWithContentDescription("Thao tác khác của bài viết").performClick()
            compose.onNodeWithText("Báo cáo").assertIsNotEnabled()
            pressBack()
            compose.onNodeWithText("Đã hiểu, mở khóa báo cáo").performScrollTo().performClick()
            compose.onNodeWithContentDescription("Thao tác khác của bài viết").performClick()
            compose.onNodeWithText("Báo cáo").assertIsEnabled()
            assertEquals(1, fixture.requests.count { it == "/api/v1/posts/1/report" })
            assertEquals(1, fixture.requests.count { it.endsWith("/report") })
        }
    }

    @Test fun uncertainWarningAndDeleteStayLockedAcrossDialogDismissal() {
        val requests = CopyOnWriteArrayList<Pair<String, String>>()
        val interceptor = okhttp3.Interceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath
            requests += request.method to path
            val (status, body) = when {
                request.method == "GET" && path == "/api/v1/threads/42" -> 200 to """{"thread":{"thread_id":42,"title":"Kiểm tra khóa cảnh cáo","can_reply":false},
                    "posts":[{"post_id":1,"user_id":8,"username":"Tác giả","message":"Bài thử","can_report":true,
                        "can_soft_delete":true,"can_react":false,"can_bookmark":false}],"pagination":{"last_page":1}}"""
                request.method == "GET" && path == "/api/v1/auth/status" -> 200 to """{"loggedIn":true,"me":{"user_id":7,"username":"Điều hành","can_warn":true},"accounts":[]}"""
                request.method == "GET" && path == "/api/v1/posts/1" -> 200 to """{"post":{"post_id":1,"user_id":8,"can_warn":true,"can_report":true,"can_soft_delete":true}}"""
                request.method == "GET" && path == "/api/v1/warnings" -> 200 to """{"warnings":[{"warning_definition_id":2,"title":"Nhắc nhở"}]}"""
                (request.method == "POST" && path in setOf("/api/v1/posts/1/report", "/api/v1/posts/1/warn")) ||
                    (request.method == "DELETE" && path == "/api/v1/posts/1") -> 503 to "{}"
                else -> 200 to "{}"
            }
            okhttp3.Response.Builder().request(request).protocol(okhttp3.Protocol.HTTP_1_1).code(status)
                .message("Fixture").body(wrapFixtureResponse(status, body).toResponseBody("application/json".toMediaType())).build()
        }
        val origin = requireNotNull(vn.tuivoz.app.data.api.ApiOrigin.parse("https://moderation-fixture.invalid"))
        val repository = TuiVozRepository(origin, transport = interceptor)
        compose.setContent { TuiVozTheme { ThreadDetailScreen(repository, 42, initialPage = 1, onReply = { _, _ -> }) } }
        fun pressBack() {
            val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
            android.os.ParcelFileDescriptor.AutoCloseInputStream(
                automation.executeShellCommand("input keyevent KEYCODE_BACK")
            ).use { it.readBytes() }
        }
        fun openOverflow() = compose.onNodeWithContentDescription("Thao tác khác của bài viết").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithContentDescription("Thao tác khác của bài viết").fetchSemanticsNodes().isNotEmpty() }

        openOverflow()
        compose.onNodeWithText("Báo cáo").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("Lý do mẫu")
        compose.onNodeWithText("Gửi báo cáo").performClick()
        compose.waitUntil(5000) { requests.count { it == ("POST" to "/api/v1/posts/1/report") } == 1 }
        compose.waitUntil(5000) { compose.onAllNodesWithText("Đã hiểu, mở khóa").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Đã hiểu, mở khóa").performClick()
        compose.onNodeWithText("Hủy").performClick()
        openOverflow()
        compose.onNodeWithText("Báo cáo").assertIsEnabled()
        compose.onNodeWithText("Cảnh cáo").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("Cảnh cáo thành viên").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Nhắc nhở").performClick()
        compose.onNodeWithText("Xác nhận").performClick()
        compose.waitUntil(5000) { requests.count { it == ("POST" to "/api/v1/posts/1/warn") } == 1 }
        compose.onNodeWithText("Hủy").performClick()
        openOverflow()
        compose.onNodeWithText("Cảnh cáo").assertIsNotEnabled()
        pressBack()
        compose.onNodeWithText("Đã hiểu, mở khóa cảnh cáo").performClick()
        openOverflow()
        compose.onNodeWithText("Cảnh cáo").assertIsEnabled()
        compose.onNodeWithText("Xóa bài").performClick()
        compose.onNodeWithText("Xóa").performClick()
        compose.waitUntil(5000) { requests.count { it == ("DELETE" to "/api/v1/posts/1") } == 1 }
        compose.onNodeWithText("Hủy").performClick()
        openOverflow()
        compose.onNodeWithText("Xóa bài").assertIsNotEnabled()
        pressBack()
        compose.onNodeWithText("Đã hiểu, mở khóa xóa bài").performClick()
        openOverflow()
        compose.onNodeWithText("Xóa bài").assertIsEnabled()
        assertEquals(1, requests.count { it == ("POST" to "/api/v1/posts/1/report") })
        assertEquals(1, requests.count { it == ("POST" to "/api/v1/posts/1/warn") })
        assertEquals(1, requests.count { it == ("DELETE" to "/api/v1/posts/1") })
    }

    @Test fun reactorNamesAreRequestedOnlyExplicitlyAndReusedAfterClosing() {
        ForumReadFixture { path ->
            when (path.substringBefore('?')) {
                "/api/v1/threads/42" -> 200 to """{"thread":{"thread_id":42,"title":"Tên cảm xúc","can_reply":false},
                    "posts":[{"post_id":1,"user_id":8,"username":"Tác giả","message":"Bài cảm xúc","can_react":false}],"pagination":{"last_page":1}}"""
                "/api/v1/posts/1/reactions" -> 200 to """{"users":[{"username":"Người thả mẫu"}]}"""
                "/api/v1/auth/status" -> 200 to """{"loggedIn":false,"me":null,"accounts":[]}"""
                else -> 200 to "{}"
            }
        }.use { fixture ->
            compose.setContent {
                TuiVozTheme(DisplayPreferences(reactorNames = true)) {
                    ThreadDetailScreen(fixture.repository, 42, initialPage = 1, onReply = { _, _ -> })
                }
            }
            val reactorNames = hasContentDescription("Người thả cảm xúc") or hasText("Người thả cảm xúc")
            val overflow = compose.onNodeWithContentDescription("Thao tác khác của bài viết")
            compose.waitUntil(5000) { overflow.isDisplayed() }
            overflow.performClick()
            compose.waitUntil(5000) { compose.onAllNodes(reactorNames).fetchSemanticsNodes().isNotEmpty() }
            assertEquals(0, fixture.requests.count { it == "/api/v1/posts/1/reactions" })
            compose.onNode(reactorNames).performScrollTo().performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Người thả mẫu").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Đóng").performClick()
            overflow.performClick()
            compose.onNode(reactorNames).performScrollTo().performClick()
            compose.onNodeWithText("Người thả mẫu").assertExists()
            assertEquals(1, fixture.requests.count { it == "/api/v1/posts/1/reactions" })
        }
    }

    @Test fun conversationHeaderUsesPayloadTitleAndOnlyMarksReadExplicitly() {
        var reads = 0
        ForumReadFixture(postPaths = setOf("/api/v1/conversations/9/mark-read")) { path ->
            when (path.substringBefore('?')) {
                "/api/v1/conversations/9" -> 200 to """{"conversation":{"conversation_id":9,"title":"Tiêu đề hội thoại",
                    "is_unread":true,"last_message_date":123,"can_reply":false,"can_leave":false},
                    "messages":[{"message_id":1,"message":"Nội dung hội thoại","User":{"user_id":5,"username":"Minh"}}],
                    "pagination":{"last_page":1}}"""
                "/api/v1/conversations/9/mark-read" -> 200 to "{}"
                else -> 200 to "{}"
            }
        }.use { fixture ->
            compose.setContent {
                TuiVozTheme { ConversationScreen(fixture.repository, 9, onReply = {}, onLeave = {}, onRead = { reads++ }) }
            }
            compose.waitUntil(5000) { compose.onAllNodesWithText("Tiêu đề hội thoại").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Hội thoại #9").assertDoesNotExist()
            compose.onNodeWithText("Nội dung hội thoại").assertIsDisplayed()
            assertTrue(fixture.requests.none { it.contains("mark-read") })
            compose.runOnIdle { assertEquals(0, reads) }
            compose.onNodeWithText("Đánh dấu đã đọc").performClick()
            compose.waitUntil(5000) { fixture.requests.any { it.contains("mark-read") } }
            compose.waitUntil(5000) { reads == 1 }
            assertEquals(1, fixture.requests.count { it.contains("mark-read") })
        }
    }

    @Test fun conversationHeaderFallsBackToStableIdForBlankTitle() {
        ForumReadFixture { path ->
            when (path.substringBefore('?')) {
                "/api/v1/conversations/10" -> 200 to """{"conversation":{"conversation_id":10,"title":"   "},
                    "messages":[],"pagination":{"last_page":1}}"""
                else -> 200 to "{}"
            }
        }.use { fixture ->
            compose.setContent { TuiVozTheme { ConversationScreen(fixture.repository, 10, {}, {}) } }
            compose.waitUntil(5000) { compose.onAllNodesWithText("Hội thoại #10").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Hội thoại #10").assertIsDisplayed()
        }
    }

    @Test fun largeTextKeepsForumLatestAndAuthorTargetsReachableAndLabeled() {
        val members = mutableListOf<Long>()
        var latest: Int? = null
        var opened = 0
        val title = "Chủ đề rất dài để kiểm tra thao tác mới nhất trên màn hình nhỏ"
        compose.setContent {
            TuiVozTheme {
                CompositionLocalProvider(
                    LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f),
                    LocalOpenMember provides { members += it }
                ) {
                    Box(Modifier.requiredWidth(320.dp)) {
                        ForumThreadRow(
                            ThreadEntry(42, title, "Người viết", prefix = "Tin tức",
                                lastAuthor = "Người cuối", lastDate = 1_700_000_100, lastAuthorId = 9,
                                filterFields = mapOf("user_id" to "7", "reply_count" to "40", "view_count" to "5")),
                            nowSeconds = 1_700_000_200, gutter = 12.dp,
                            onOpenLatestPage = { latest = it }, onOpen = { opened++ })
                    }
                }
            }
        }
        fun SemanticsNodeInteraction.assert48(): SemanticsNodeInteraction {
            assertHeightIsAtLeast(48.dp)
            assertWidthIsAtLeast(48.dp)
            return this
        }
        val main = compose.onNode(hasText(title, substring = true) and hasClickAction())
        main.assertIsDisplayed().assert48()
        val latestNode = compose.onNode(lastPageRow(title))
        latestNode.assertIsDisplayed().assert48()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        latestNode.assert(hasText("40 trả lời"))
        compose.onNodeWithText("1 phút trước").assertIsDisplayed()
        val starter = compose.onNode(hasText("Người viết") and hasClickAction())
        starter.assertIsDisplayed().assert48()
        val starterNode = starter.fetchSemanticsNode()
        assertEquals(Role.Button, starterNode.config[SemanticsProperties.Role])
        assertEquals("Mở hồ sơ Người viết", starterNode.config[SemanticsActions.OnClick].label)
        compose.onNodeWithText("Người cuối").assertDoesNotExist()
        latestNode.performSemanticsAction(SemanticsActions.OnLongClick)
        starter.performClick()
        compose.runOnIdle {
            assertEquals(3, latest)
            assertEquals(listOf(7L), members)
            assertEquals(0, opened)
        }
    }

    @Test fun largeTextKeepsProfileTabsSummaryAboutAndConversationHeaderReachable() {
        val userJson = """{"user":{"user_id":42,"username":"Hồ Sơ","user_title":"Thành viên tích cực",
            "location":"Hà Nội","register_date":1700000000,"last_activity":1700003600,
            "message_count":12,"reaction_score":34,"trophy_points":5,"can_post_profile":false,
            "can_converse":true,"website":"https://safe.example",
            "about":"[b]Giới thiệu riêng[/b] [url=https://safe.example/a]Liên kết an toàn[/url]",
            "signature":"[i]Chữ ký mẫu[/i]","custom_fields":{"facebook":"fb-name"}}}"""
        val longTitle = "Hội thoại rất dài để kiểm tra nhãn đầy đủ khi tiêu đề bị rút gọn trên màn hình hẹp"
        ForumReadFixture { path ->
            when (path.substringBefore('?')) {
                "/api/v1/users/42" -> 200 to userJson
                "/api/v1/users/42/profile-posts" -> 200 to """{"profile_posts":[],"pagination":{"last_page":1}}"""
                "/api/v1/conversations/9" -> 200 to """{"conversation":{"conversation_id":9,"title":"$longTitle",
                    "is_unread":true,"last_message_date":123,"can_reply":false,"can_leave":false},
                    "messages":[{"message_id":1,"message":"Nội dung hội thoại","User":{"user_id":5,"username":"Minh"}}],
                    "pagination":{"last_page":1}}"""
                else -> 200 to "{}"
            }
        }.use { fixture ->
            val profileCompose = mutableStateOf<Pair<String, Long>?>(null)
            val members = mutableListOf<Long>()
            val profile = mutableStateOf(true)
            compose.setContent {
                TuiVozTheme {
                    CompositionLocalProvider(
                        LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f),
                        LocalOpenMember provides { members += it }
                    ) {
                        Box(Modifier.requiredWidth(320.dp).requiredHeight(480.dp)) {
                            if (profile.value) {
                                ProfileScreen(fixture.repository, 42, onCompose = { kind, id -> profileCompose.value = kind to id },
                                    accountKey = 1, viewerId = 7)
                            } else {
                                ConversationScreen(fixture.repository, 9, {}, {})
                            }
                        }
                    }
                }
            }
            compose.waitUntil(5000) { compose.onAllNodesWithText("Hồ Sơ").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Thành viên tích cực").assertIsDisplayed()
            compose.onNodeWithText("Từ Hà Nội").assertIsDisplayed()
            compose.onNodeWithText("Gửi tin nhắn").performScrollTo().assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp).performClick()
            compose.runOnIdle { assertEquals("conversation" to 42L, profileCompose.value) }

            val aboutTab = compose.onNodeWithText("Giới thiệu")
            aboutTab.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
            compose.onNode(hasText("Giới thiệu") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected))
                .assertIsSelected()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Giới thiệu riêng", substring = true).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Liên kết an toàn", substring = true).assertIsDisplayed()
            compose.onNodeWithText("fb-name").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("https://safe.example").performScrollTo()
                .assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            compose.onNodeWithText("Chữ ký mẫu", substring = true).performScrollTo().assertIsDisplayed()

            compose.runOnIdle { profile.value = false }
            compose.waitUntil(5000) { compose.onAllNodesWithText(longTitle).fetchSemanticsNodes().isNotEmpty() }
            val heading = compose.onNode(hasText(longTitle) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
            heading.assertIsDisplayed()
            assertEquals(longTitle, heading.fetchSemanticsNode().config[SemanticsProperties.Text].joinToString("") { it.text })
            compose.onNodeWithText("Hội thoại #9").assertDoesNotExist()
            val author = compose.onNode(hasText("Minh") and hasClickAction())
            author.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            assertEquals("Mở hồ sơ Minh", author.fetchSemanticsNode().config[SemanticsActions.OnClick].label)
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Đánh dấu đã đọc"))
            compose.onNodeWithText("Đánh dấu đã đọc").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun splitForumLatestPageSurvivesRestorationAndBackClosesPane() {
        val restoration = StateRestorationTester(compose)
        val paths = CopyOnWriteArrayList<String>()
        ForumReadFixture { path ->
            paths.add(path)
            val page = Regex("page=(\\d+)").find(path)?.groupValues?.get(1)?.toIntOrNull() ?: 1
            when (path.substringBefore('?')) {
                "/api/v1/threads" -> 200 to """{"threads":[{"thread_id":742,"title":"Chủ đề dài","username":"A","reply_count":20,"view_count":99}],"pagination":{"last_page":1}}"""
                "/api/v1/threads/742" -> 200 to """{"thread":{"thread_id":742,"title":"Chủ đề dài","can_reply":false},
                    "posts":[{"post_id":${if (page == 1) 1 else 21},"username":"Tác giả","message":"${if (page == 1) "Trang một" else "Trang hai"}","post_date":1700000000}],
                    "pagination":{"last_page":2}}"""
                "/api/v1/auth/status" -> 200 to """{"loggedIn":false}"""
                else -> 200 to "{}"
            }
        }.use { fixture ->
            var dispatcher: androidx.activity.OnBackPressedDispatcher? = null
            restoration.setContent {
                TuiVozTheme {
                    val owner = androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current
                    SideEffect { dispatcher = owner?.onBackPressedDispatcher }
                    Box(Modifier.requiredWidth(720.dp)) {
                        ForumScreen(fixture.repository, listKind = ForumMode.LATEST, onReply = { _, _ -> })
                    }
                }
            }
            compose.waitUntil(5000) { compose.onAllNodesWithText("Chủ đề dài").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Chủ đề dài").performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Trang một").fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(lastPageRow("Chủ đề dài")).performSemanticsAction(SemanticsActions.OnLongClick)
            compose.waitUntil(5000) { compose.onAllNodesWithText("Trang hai").fetchSemanticsNodes().isNotEmpty() }
            assertTrue(paths.any { it.startsWith("/api/v1/threads/742") && it.contains("page=2") })

            restoration.emulateSavedInstanceStateRestore()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Trang hai").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Trang một").assertDoesNotExist()
            compose.runOnIdle { requireNotNull(dispatcher).onBackPressed() }
            compose.waitUntil(5000) {
                compose.onAllNodesWithText("Chọn một chủ đề để đọc.").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Trang hai").assertDoesNotExist()
            compose.onNode(lastPageRow("Chủ đề dài")).assertExists()
                .assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        }
    }
}

internal fun lastPageRow(title: String) = hasText(title, substring = true) and SemanticsMatcher("Mở trang cuối") {
    it.config.getOrNull(SemanticsActions.OnLongClick)?.label == "Mở trang cuối"
}

internal fun androidx.compose.ui.test.junit4.ComposeContentTestRule.checkSplitReselection(adaptive: Boolean, last: Boolean) {
    val gate = CountDownLatch(1)
    val source = if (last) "A page 2" else "A page 1"
    val collection = if (adaptive) "watched" else "threads"
    val restoration = StateRestorationTester(this)
    ForumReadFixture(parallelPaths = setOf("/api/v1/posts/99")) { path ->
        val page = if ("page=2" in path) 2 else 1
        when (path.substringBefore('?')) {
            "/api/v1/$collection" -> 200 to """{"$collection":[{"thread_id":741,"title":"Select A","username":"An","reply_count":20}],"pagination":{"last_page":1}}"""
            "/api/v1/threads/741" -> 200 to """{"thread":{"thread_id":741,"title":"Source"},"posts":[{"post_id":12,"message":"A page $page"},{"post_id":13,"message":"[QUOTE=\"An, post: 1\"]B[/QUOTE]"}],"pagination":{"last_page":2}}"""
            "/api/v1/posts/1" -> 200 to """{"post":{"thread_id":742,"post_id":1,"position":0}}"""
            "/api/v1/threads/742" -> 200 to """{"thread":{"thread_id":742,"title":"Other"},"posts":[{"post_id":1,"message":"B page $page"},{"post_id":14,"message":"[QUOTE=\"An, post: 99\"]Late[/QUOTE]"}],"pagination":{"last_page":2}}"""
            "/api/v1/posts/99" -> {
                gate.await(10, TimeUnit.SECONDS)
                200 to """{"post":{"thread_id":743,"post_id":99,"position":0}}"""
            }
            "/api/v1/threads/743" -> 200 to """{"thread":{"thread_id":743},"posts":[{"post_id":99,"message":"Late result"}]}"""
            "/api/v1/auth/status" -> 200 to """{"loggedIn":false}"""
            else -> 200 to "{}"
        }
    }.use { fixture ->
        restoration.setContent { TuiVozTheme {
            Box(Modifier.requiredWidth(if (adaptive) 840.dp else 720.dp)) {
                if (adaptive) vn.tuivoz.app.ui.navigation.AdaptiveDestination(fixture.repository, "watched", navigate = { error(it) })
                else ForumScreen(fixture.repository, listKind = ForumMode.LATEST, onReply = { _, _ -> })
            }
        } }
        fun await(text: String) = waitUntil(5000) { onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        fun select() {
            if (last) onNode(lastPageRow("Select A")).performSemanticsAction(SemanticsActions.OnLongClick) else onNodeWithText("Select A").performClick()
        }
        await("Select A")
        select()
        await(source)
        onNodeWithContentDescription("An đã viết: Bài viết #1").performClick()
        await("B page 1")
        try {
            onNodeWithContentDescription("An đã viết: Bài viết #99").performClick()
            waitUntil(5000) { fixture.requests.any { it.startsWith("/api/v1/posts/99") } }
            select()
        } finally { gate.countDown() }
        await(source)
        restoration.emulateSavedInstanceStateRestore()
        await(source)
        assertTrue(fixture.requests.none { it.startsWith("/api/v1/threads/742?") && "page=2" in it })
        assertTrue(fixture.requests.none { it.startsWith("/api/v1/threads/743") })
        if (last) assertTrue(fixture.requests.none { it.startsWith("/api/v1/threads/741?") && "page=1" in it })
    }
}

/** Public reads by default; search tests can opt in to the two local search creation paths. */
internal class ForumReadFixture(
    private val searchPosts: Set<String> = emptySet(),
    private val postPaths: Set<String> = emptySet(),
    private val parallelPaths: Set<String> = emptySet(),
    private val responseFor: ((String) -> Pair<Int, String>)? = null
) : AutoCloseable {
    init { require(searchPosts.all { it == "/api/v1/search" || it == "/api/v1/search/member" }) }
    private val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
    private val responses = LinkedBlockingQueue<Pair<Int, String>>()
    val requests = CopyOnWriteArrayList<String>()
    val searchBodies = CopyOnWriteArrayList<String>()
    val repository = TuiVozRepository("http://127.0.0.1:${server.localPort}")
    private val worker = thread(isDaemon = true, name = "forum-read-fixture") {
        try {
            while (!server.isClosed) {
                val client = server.accept()
                val input = client.getInputStream()
                fun readLine(): String? {
                    val bytes = java.io.ByteArrayOutputStream()
                    while (true) {
                        val value = input.read()
                        if (value < 0) return if (bytes.size() == 0) null else bytes.toString(Charsets.UTF_8.name())
                        if (value == '\n'.code) break
                        if (value != '\r'.code) bytes.write(value)
                    }
                    return bytes.toString(Charsets.UTF_8.name())
                }
                val line = readLine()
                if (line == null) { client.close(); continue }
                val path = line.substringAfter(' ').substringBefore(' ')
                val method = line.substringBefore(' ')
                var length = 0
                val headers = mutableListOf<String>()
                while (true) {
                    val header = readLine()?.takeIf(String::isNotEmpty) ?: break
                    headers.add(header)
                    if (header.substringBefore(':').equals("Content-Length", ignoreCase = true)) {
                        length = header.substringAfter(':').trim().toInt()
                    }
                }
                check(headers.none { it.startsWith("Cookie:", ignoreCase = true) }) { "Cookie auth is forbidden" }
                check(method == "GET" && path.startsWith("/api/") || method == "POST" && (path in searchPosts || path in postPaths))
                if (method == "POST") {
                    val body = ByteArray(length)
                    var offset = 0
                    while (offset < length) {
                        val count = input.read(body, offset, length - offset)
                        check(count > 0)
                        offset += count
                    }
                    searchBodies.add(body.toString(Charsets.UTF_8))
                }
                requests.add(path)
                fun respond(client: java.net.Socket, pair: Pair<Int, String>) {
                    val body = wrapFixtureResponse(pair.first, pair.second)
                    val bytes = body.toByteArray()
                    client.getOutputStream().apply {
                        write("HTTP/1.1 ${pair.first} Fixture\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        write(bytes)
                        flush()
                    }
                }
                if (path in parallelPaths) {
                    thread(isDaemon = true, name = "forum-read-parallel") {
                        try {
                            val pair = responseFor?.invoke(path)
                                ?: responses.poll(10, TimeUnit.SECONDS) ?: return@thread
                            respond(client, pair)
                        } catch (_: Exception) {
                        } finally { runCatching { client.close() } }
                    }
                } else client.use {
                    val pair = responseFor?.invoke(path)
                        ?: responses.poll(10, TimeUnit.SECONDS) ?: return@use
                    respond(client, pair)
                }
            }
        } catch (error: SocketException) {
            if (!server.isClosed) throw error
        } catch (error: InterruptedException) {
            if (!server.isClosed) throw error
        }
    }

    fun respond(status: Int, body: String) { responses.add(status to body) }

    override fun close() {
        server.close()
        worker.interrupt()
    }
}
