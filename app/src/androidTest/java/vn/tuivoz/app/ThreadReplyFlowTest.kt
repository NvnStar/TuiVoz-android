package vn.tuivoz.app

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import vn.tuivoz.app.data.filters.FilterCondition
import vn.tuivoz.app.data.filters.FilterRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import vn.tuivoz.app.navigation.SharedPayload
import vn.tuivoz.app.navigation.TuiVozRoute
import vn.tuivoz.app.ui.TuiVozApp
import vn.tuivoz.app.ui.screens.*
import vn.tuivoz.app.ui.theme.TuiVozTheme

class ThreadReplyFlowTest {
    // Resume reader and composer effects on the UI test clock after asynchronous replies.
    @OptIn(ExperimentalTestApi::class)
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>(effectContext = StandardTestDispatcher())
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TuiVozApplication
    private val viewer = 7272001L
    private val destination = "982741"
    private val posts = "/api/v1/posts"

    @Test fun splitReaderConsumesOnlyMatchingResultAndDoesNotReplayAfterRestore() {
        val result = mutableStateOf<ThreadReplyResult?>(null)
        val restoration = StateRestorationTester(compose)
        var consumptions = 0
        ForumReadFixture { path ->
            when (path.substringBefore('?')) {
                "/api/v1/auth/status" -> 200 to """{"loggedIn":true,"me":{"user_id":$viewer,"username":"An"}}"""
                "/api/v1/threads" -> 200 to """{"threads":[{"thread_id":741,"title":"Trang đọc","username":"A"}],"pagination":{"last_page":1}}"""
                "/api/v1/threads/741" -> 200 to """{"thread":{"thread_id":741,"title":"Nguồn"},"posts":[{"post_id":12,"message":"[QUOTE=\"An, post: 1\"]Mẫu[/QUOTE]"}]}"""
                "/api/v1/posts/1" -> 200 to """{"post":{"thread_id":742,"post_id":1,"position":0}}"""
                "/api/v1/threads/742" -> {
                    val page = if ("page=2" in path) 2 else 1
                    200 to """{"thread":{"thread_id":742,"title":"Trang đọc","can_reply":true},
                        "posts":[{"post_id":$page,"username":"An","message":"Trang đọc $page"}],"pagination":{"last_page":2}}"""
                }
                else -> 200 to "{}"
            }
        }.use { fixture ->
            restoration.setContent {
                TuiVozTheme {
                    Box(Modifier.requiredWidth(840.dp)) {
                        ForumScreen(fixture.repository, listKind = ForumMode.LATEST, onReply = { _, _ -> },
                            replyResult = result.value, consumeReply = { result.value = null; consumptions++ })
                    }
                }
            }
            await("Trang đọc")
            compose.onNodeWithText("Trang đọc").performClick()
            val quote = compose.onNodeWithContentDescription("An đã viết: Bài viết #1")
            compose.waitUntil(5000) { quote.isDisplayed() }
            quote.performClick()
            await("Trang đọc 1")
            fun publish(id: Long, activation: String = fixture.repository.origin.namespace) {
                compose.runOnIdle {
                    result.value = ThreadReplyResult(742, id, ReplyLocation(2, 2), activation)
                }
            }
            publish(viewer + 1)
            compose.waitUntil(5000) { consumptions == 1 }
            publish(viewer, "retired-endpoint")
            compose.waitUntil(5000) { consumptions == 2 }
            compose.onNodeWithText("Trang đọc 1").assertExists()
            publish(viewer)
            await("Trang đọc 2")
            await("Đã gửi trả lời")
            compose.onNodeWithContentDescription("Trang trước").performClick()
            await("Trang đọc 1")
            restoration.emulateSavedInstanceStateRestore()
            await("Trang đọc 1")
            assertEquals(3, consumptions)
            assertEquals(1, fixture.requests.count { it.startsWith("/api/v1/threads/742?") && "page=2" in it })
        }
    }

    private fun journey(status: Int, beforeResponse: () -> Unit = {},
        direct: Boolean = false,
        permission: () -> String = { "true" },
        failRefresh: Boolean = false,
        location: String = """{"post":{"post_id":103},"pagination":{"last_page":2}}""",
        body: (ForumReadFixture) -> Unit) {
        val published = java.util.concurrent.atomic.AtomicBoolean(false)
        ForumReadFixture(postPaths = setOf(posts)) { path ->
            when (path.substringBefore('?')) {
                "/api/v1/auth/status" -> 200 to """{"loggedIn":true,"me":{"user_id":$viewer,"username":"An"},"accounts":[]}"""
                "$posts/101" -> 200 to """{"post":{"thread_id":$destination,"post_id":101,"position":0}}"""
                "$posts/103" -> 200 to """{"post":{"thread_id":$destination,"post_id":103,"position":20}}"""
                "/api/v1/threads/$destination" -> if (published.get() && failRefresh) 503 to "{}" else {
                    val rows = when {
                        published.get() && "page=2" in path -> """{"post_id":103,"username":"An","message":"Đã xuất hiện"}"""
                        "page=2" in path -> """{"post_id":102,"username":"Bình","message":"Bài thứ hai"}"""
                        else -> """{"post_id":101,"username":"Lan","message":"Bài đầu"}"""
                    }
                    200 to """{"thread":{"thread_id":$destination,"title":"Phản hồi thử","can_reply":${permission()}},"posts":[$rows],"pagination":{"last_page":2}}"""
                }
                posts -> {
                    beforeResponse()
                    published.set(status == 200)
                    status to if (status == 200) location
                        else """{"code":"invalid_input","message":"Bị từ chối"}"""
                }
                else -> 200 to "{}"
            }
        }.use { fixture ->
            try {
                compose.setContent {
                    val route = if (direct) TuiVozRoute.Thread(0, postId = 101) else TuiVozRoute.Thread(destination.toLong())
                    TuiVozApp(SharedPayload("", route), repositoryOverride = fixture.repository)
                }
                await("Bài đầu")
                body(fixture)
            } finally {
                runBlocking { app.drafts.discard(viewer, "compose:reply", destination) }
            }
        }
    }

    private fun await(text: String) {
        try {
            compose.waitUntil(10000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        } catch (failure: ComposeTimeoutException) {
            android.util.Log.e("ThreadReplyFlowTest", "Missing fixture label: $text")
            throw failure
        }
    }

    @Test fun inactiveReaderKeepsQuoteAndBlocksInputUntilResume() {
        val active = mutableStateOf(true)
        val account = mutableStateOf(viewer)
        val denied = java.util.concurrent.atomic.AtomicBoolean()
        var launches = 0
        ForumReadFixture { path ->
            when (path.substringBefore('?')) {
                "/api/v1/auth/status" -> 200 to """{"loggedIn":true,"me":{"user_id":${account.value},"username":"An"}}"""
                "/api/v1/threads/$destination" -> 200 to """{"thread":{"thread_id":$destination,"title":"Reader","can_reply":${!denied.get()}},"posts":[{"post_id":101,"username":"Lan","message":"Bài đầu"}]}"""
                "$posts/101" -> 200 to """{"post":{"thread_id":$destination,"post_id":101,"position":0}}"""
                else -> 200 to "{}"
            }
        }.use { fixture ->
            try {
                fixture.repository.updateVerifiedViewer(viewer)
                compose.setContent { TuiVozTheme {
                    androidx.compose.runtime.CompositionLocalProvider(vn.tuivoz.app.ui.LocalEntryActive provides active.value) {
                        ThreadDetailScreen(fixture.repository, destination.toLong(), onReply = { _, _ -> launches++ },
                            phoneChrome = account.value == viewer)
                    }
                } }
                await("Trích dẫn")
                val quote = compose.onNode(hasContentDescription("Trích dẫn bài của Lan", substring = true))
                quote.performClick()
                await("Đã thêm trích dẫn của Lan")
                compose.onNodeWithText("Đóng").performClick()
                val reply = compose.onNodeWithText("Trả lời")
                val button = compose.onNodeWithContentDescription("Trả lời Lan", substring = true, useUnmergedTree = true)
                val bounds = button.fetchSemanticsNode().boundsInRoot
                val draft = runBlocking { app.drafts.restoreSnapshot(viewer, "compose:reply", destination) }
                compose.runOnIdle { active.value = false }
                reply.assertDoesNotExist()
                assertEquals(bounds, button.fetchSemanticsNode().boundsInRoot)
                compose.onRoot().performTouchInput { click(bounds.center) }
                compose.runOnIdle { active.value = true }
                quote.assertIsSelected()
                assertEquals(bounds, button.fetchSemanticsNode().boundsInRoot)
                assertEquals(0, launches)
                assertEquals(draft, runBlocking { app.drafts.restoreSnapshot(viewer, "compose:reply", destination) })
                assertEquals(1, fixture.requests.count { it.substringBefore('?') == "/api/v1/threads/$destination" })
                compose.runOnIdle { active.value = false }
                compose.runOnIdle {
                    denied.set(true)
                    account.value = viewer + 1
                    fixture.repository.updateVerifiedViewer(account.value)
                }
                compose.waitUntil(5000) { compose.onAllNodesWithText("Bạn không thể trả lời chủ đề này.", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithText("Trích dẫn", useUnmergedTree = true).assertDoesNotExist()
                compose.runOnIdle { active.value = true }
                await("Bạn không thể trả lời chủ đề này.")
                assertEquals(0, launches)
            } finally { runBlocking { app.drafts.discard(viewer, "compose:reply", destination) } }
        }
    }

    @Test fun unknownAndDeniedPermissionsKeepBothPostActionsUnavailable() {
        val allowed = java.util.concurrent.atomic.AtomicReference("null")
        journey(200, permission = allowed::get) { fixture ->
            await("Thử lại quyền trả lời")
            fun assertReadOnly() {
                listOf("Trích dẫn", "Trả lời", "Trả lời chủ đề").forEach {
                    compose.onNodeWithText(it).assertDoesNotExist()
                }
                assertFalse(fixture.requests.contains(posts))
            }
            assertReadOnly()
            allowed.set("false")
            compose.onNodeWithText("Thử lại quyền trả lời").performScrollTo().performClick()
            await("Bạn không thể trả lời chủ đề này.")
            assertReadOnly()
        }
    }

    // The focused editor can scroll back indefinitely during performScrollTo, including after a rejected send.
    private fun clickComposerControl(target: SemanticsMatcher, description: String) {
        val window = compose.activity.window
        val ime = WindowInsetsCompat.Type.ime()
        val form = compose.onNode(hasScrollAction() and hasAnyDescendant(target))
        val control = compose.onNode(target)
        compose.waitUntil(description, 5_000) {
            val hidden = compose.runOnIdle {
                if (ViewCompat.getRootWindowInsets(window.decorView)?.isVisible(ime) == false) true else {
                    WindowCompat.getInsetsController(window, window.decorView).hide(ime)
                    false
                }
            }
            if (!hidden) return@waitUntil false
            if (!control.isDisplayed()) {
                val offset = form.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
                if (offset > 0) form.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -offset) }
            }
            control.isDisplayed()
        }
        control.assertIsEnabled().performClick()
    }

    @Test fun collectAcrossPagesRemoveOneAndPublishOnce() = journey(200) { fixture ->
        await("Trích dẫn")
        compose.onNodeWithText("Trích dẫn").performTouchInput { click() }
        await("Đã thêm trích dẫn của Lan")
        compose.onNodeWithText("Trích dẫn").performClick()
        await("Đã có trong bản nháp")
        compose.onNodeWithContentDescription("Trang sau").performClick()
        await("Bài thứ hai")
        await("Trả lời")
        compose.onNodeWithText("Trả lời").performClick()
        await("2 trích dẫn")
        compose.onNode(hasSetTextAction()).assertIsFocused().performTextInput("Đồng ý")
        clickComposerControl(hasText("Xem tất cả trích dẫn"), "Show all quotes visible")
        clickComposerControl(hasContentDescription("Bỏ trích dẫn của Lan, số 1"), "Remove first quote visible")
        assertFalse(fixture.requests.contains(posts))
        compose.onNodeWithText("Gửi trả lời").assertIsDisplayed().performTouchInput { doubleClick() }
        await("Đã gửi trả lời")
        compose.onNodeWithText("Đã xuất hiện").assertIsDisplayed()
        assertEquals(1, fixture.requests.count { it == posts })
        val json = fixture.searchBodies.single()
        assertTrue(json.contains("post: 102") && json.contains("Đồng ý") && !json.contains("post: 101"))
        assertEquals("[QUOTE=\"Bình, post: 102\"]\nBài thứ hai\n[/QUOTE]\nĐồng ý",
            org.json.JSONObject(json).getString("message"))
        assertNull(runBlocking { app.drafts.restore(viewer, "compose:reply", destination) })
    }

    private fun sendGeneral(fixture: ForumReadFixture) {
        await("Trả lời chủ đề")
        compose.onNodeWithText("Trả lời chủ đề").performClick()
        await("Gửi trả lời")
        compose.waitUntil(5000) { compose.onAllNodes(hasSetTextAction() and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasSetTextAction()).performTextInput("Giữ lại")
        compose.onNodeWithText("Gửi trả lời").performClick()
        compose.waitUntil(5000) { fixture.requests.contains(posts) }
    }

    @Test fun rejectionKeepsText() = journey(400) { fixture ->
        sendGeneral(fixture)
        compose.waitUntil(5000) { compose.onAllNodes(hasSetTextAction() and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Giữ lại").assertExists()
        assertEquals(1, fixture.requests.count { it == posts })
        clickComposerControl(hasText("Đóng"), "Close visible after rejection")
        await("Bài đầu")
    }

    @Test fun postOnlyResolvesPositionAndReadsTheMatchingPage() = journey(200, direct = true, location = """{"post_id":103}""") { fixture ->
        sendGeneral(fixture)
        await("Đã gửi trả lời")
        compose.onNodeWithText("Đã xuất hiện").assertIsDisplayed()
        assertEquals(1, fixture.requests.count { it == "$posts/103" })
        assertTrue(fixture.requests.any { it.startsWith("/api/v1/threads/$destination?") && "page=2" in it })
        assertEquals(1, fixture.requests.count { it == posts })
    }

    @Test fun filteredPublicationDoesNotRevealHiddenTextOrRetry() {
        val original = runBlocking { app.preferences.backup.first().filters }
        val hidden = FilterRule(action = "hide", conditions = listOf(FilterCondition("post_text", value = "Đã xuất hiện")))
        try {
            runBlocking { app.preferences.update { it.copy(filters = listOf(hidden)) } }
            journey(200) { fixture ->
                sendGeneral(fixture)
                await("Đã gửi trả lời")
                await("Bài viết đã ẩn · Hiện")
                compose.onNodeWithText("Đã xuất hiện").assertDoesNotExist()
                assertEquals(1, fixture.requests.count { it == posts })
            }
        } finally {
            runBlocking { app.preferences.update { it.copy(filters = original) } }
        }
    }

    @Test fun readFailureAfterAcceptanceKeepsSuccessAndClearsDraft() = journey(200, failRefresh = true) { fixture ->
        sendGeneral(fixture)
        await("Đã gửi trả lời")
        compose.onNodeWithText("Gửi trả lời").assertDoesNotExist()
        assertNull(runBlocking { app.drafts.restore(viewer, "compose:reply", destination) })
        assertEquals(1, fixture.requests.count { it == posts })
    }

    @Test fun noMetadataRefreshesLastPageWithoutAnotherWrite() = journey(200, location = "{}") { fixture ->
        sendGeneral(fixture)
        await("Đã xuất hiện")
        await("Đã gửi trả lời")
        compose.onNodeWithContentDescription("Đến trang, Trang 2 trên 2").assertIsDisplayed()
        assertEquals(1, fixture.requests.count { it == posts })
    }

    @Test fun quoteOnlyCanBeCancelledAndReopenedWithoutPosting() = journey(200) { fixture ->
        await("Trả lời")
        compose.onNodeWithText("Trả lời").performClick()
        await("Gửi trả lời")
        compose.waitUntil(5000) { compose.onAllNodes(hasText("Gửi trả lời") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Gửi trả lời").performClick()
        compose.onNodeWithText("Chỉ gửi trích dẫn?").assertIsDisplayed()
        compose.onNodeWithText("Viết thêm").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("Ghi chú")
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        fun shell(command: String) = android.os.ParcelFileDescriptor.AutoCloseInputStream(
            automation.executeShellCommand(command)
        ).bufferedReader().use { it.readText() }
        val window = compose.activity.window
        val ime = WindowInsetsCompat.Type.ime()
        fun keyboardVisible() = compose.runOnIdle {
            ViewCompat.getRootWindowInsets(window.decorView)?.isVisible(ime) == true
        }
        compose.waitUntil("Composer keyboard opens", 15_000) { keyboardVisible() }
        shell("input keyevent KEYCODE_BACK")
        compose.waitUntil("First Back hides the keyboard", 5_000) { !keyboardVisible() }
        compose.onNodeWithText("Ghi chú").assertExists()
        shell("input keyevent KEYCODE_BACK")
        await("Tiếp tục trả lời (1)")
        compose.onNodeWithText("Tiếp tục trả lời (1)").performClick()
        await("Ghi chú")
        compose.onNodeWithText("Lan").assertExists()
        assertFalse(fixture.requests.contains(posts))
    }

    @Test fun ambiguousWriteStaysLockedAcrossReopen() = journey(503) { fixture ->
        sendGeneral(fixture)
        await("Tải lại đích")
        compose.onNodeWithText("Gửi trả lời").assertIsNotEnabled()
        clickComposerControl(hasText("Đóng"), "Close visible after ambiguous response")
        await("Khôi phục bản nháp")
        compose.onNodeWithText("Khôi phục bản nháp").performClick()
        await("Tải lại đích")
        compose.onNodeWithText("Gửi trả lời").assertIsNotEnabled()
        assertEquals(1, fixture.requests.count { it == posts })
    }

    @Test fun competingRevisionAfterAcceptancePreventsNormalCompletion() = journey(200, beforeResponse = {
        runBlocking {
            val revision = app.drafts.restoreSnapshot(viewer, "compose:reply", destination)
            val pending = requireNotNull(revision.effective).text
            check("sendPending" in pending)
            app.drafts.save(viewer, "compose:reply", destination, pending, revision)
        }
    }) { fixture ->
        sendGeneral(fixture)
        await("Đã gửi nhưng không xóa được bản nháp. Không gửi lại.")
        compose.onNodeWithText("Gửi trả lời").assertIsNotEnabled()
        assertEquals(1, fixture.requests.count { it == posts })
    }
}
