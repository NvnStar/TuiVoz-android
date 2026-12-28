/** Device contract for shared pager/page picker, grouped actions and the unified share sheet. */
package vn.tuivoz.app

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import vn.tuivoz.app.ui.screens.LocalReaderNavigation
import vn.tuivoz.app.ui.screens.ReaderHistory
import vn.tuivoz.app.ui.screens.ReaderNavigation
import vn.tuivoz.app.ui.screens.ReaderPoint
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import vn.tuivoz.app.data.preferences.DisplayPreferences
import vn.tuivoz.app.ui.components.PostSnapshotShare
import vn.tuivoz.app.ui.screens.ForumMode
import vn.tuivoz.app.ui.screens.ForumScreen
import vn.tuivoz.app.ui.screens.SettingsScreen
import vn.tuivoz.app.ui.screens.ThreadDetailScreen
import vn.tuivoz.app.ui.theme.TuiVozTheme

class ForumPagerAndShareTest {
    @get:Rule val compose = createComposeRule()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TuiVozApplication

    private fun awaitText(text: String, substring: Boolean = false) {
        compose.waitUntil(8_000) { compose.onAllNodesWithText(text, substring).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun awaitDescription(description: String, substring: Boolean = false) {
        compose.waitUntil(8_000) {
            compose.onAllNodes(hasContentDescription(description, substring = substring)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun ForumReadFixture.pages() = requests.mapNotNull { path ->
        Regex("[?&]page=(\\d+)").find(path)?.groupValues?.get(1)?.toInt()
    }

    // Set page text without focusing the field so the IME cannot cover or move the picker
    // while its validation message and controls are asserted.
    private fun setPageText(text: String) {
        compose.onNode(hasSetTextAction()).performSemanticsAction(SemanticsActions.SetText) {
            it(AnnotatedString(text))
        }
    }

    private fun withPreferences(mode: String, block: () -> Unit) {
        val original = runBlocking { app.preferences.backup.first() }
        try {
            runBlocking { app.preferences.update { it.copy(settings = it.settings.copy(infiniteScroll = mode)) } }
            compose.waitForIdle()
            block()
        } finally {
            compose.waitForIdle()
            runBlocking {
                app.preferences.update { it.copy(settings = it.settings.copy(infiniteScroll = original.settings.infiniteScroll)) }
            }
            compose.waitForIdle()
        }
    }

    @Test fun forumPagePickerValidatesJumpsAndDiscardsAppendedPages() = withPreferences("manual") {
        ForumReadFixture { path ->
            val page = Regex("[?&]page=(\\d+)").find(path)?.groupValues?.get(1)?.toInt()
            if (path.startsWith("/api/v1/threads") && page != null)
                200 to """{"threads":[{"thread_id":$page,"title":"Fixture topic $page"}],"pagination":{"last_page":4}}"""
            else 404 to "{}"
        }.use { fixture ->
            compose.setContent {
                TuiVozTheme(DisplayPreferences(motion = "off")) {
                    ForumScreen(fixture.repository, onReply = { _, _ -> }, listKind = ForumMode.LATEST)
                }
            }
            awaitText("Fixture topic 1")
            compose.onNodeWithText("Tải thêm").performClick()
            awaitText("Fixture topic 2")
            awaitDescription("Đã tải trang 1 đến 2 trên 4", substring = true)
            assertEquals(listOf(1, 2), fixture.pages())

            compose.onNode(hasContentDescription("Đến trang, Đã tải trang 1 đến 2 trên 4", substring = true)).performClick()
            compose.onNodeWithText("Đến trang").assertIsDisplayed()
            compose.onNodeWithText("Trang hiện tại 1 / 4").assertIsDisplayed()
            compose.onNodeWithText("Bài cuối").assertDoesNotExist()
            compose.onAllNodesWithText("Trang cuối").assertCountEquals(0)
            compose.onNodeWithContentDescription("Trang đầu").assertIsNotEnabled()
            compose.onNodeWithContentDescription("Trang cuối").assertIsEnabled()

            setPageText("9")
            compose.onNodeWithText("Mở").performClick()
            compose.onNodeWithText("Nhập số từ 1 đến 4.").assertIsDisplayed()
            compose.onNodeWithText("Đến trang").assertIsDisplayed()

            setPageText("4")
            compose.onNodeWithText("Mở").performClick()
            awaitDescription("Trang 4 trên 4", substring = true)
            awaitText("Fixture topic 4")
            compose.onAllNodesWithText("Đến trang").assertCountEquals(0)
            compose.onNodeWithText("Fixture topic 2").assertDoesNotExist()
            assertEquals(listOf(1, 2, 4), fixture.pages())

            compose.onNode(hasContentDescription("Đến trang, Trang 4 trên 4", substring = true)).performClick()
            compose.onNodeWithContentDescription("Trang đầu").assertIsEnabled()
            compose.onNodeWithContentDescription("Trang cuối").assertIsNotEnabled()
            compose.onNodeWithContentDescription("Trang đầu").performClick()
            awaitDescription("Trang 1 trên 4", substring = true)
            assertEquals(listOf(1, 2, 4, 1), fixture.pages())
        }
    }

    @Test fun threadPagePickerUsesSharedSheetAndLoadsTargetPage() {
        val nav = ReaderNavigation(ReaderHistory(ReaderPoint(77, 1)))
        ForumReadFixture { path ->
            val page = Regex("[?&]page=(\\d+)").find(path)?.groupValues?.get(1)?.toInt() ?: 1
            when (path.substringBefore('?')) {
                "/api/v1/threads/77" -> {
                    val extra = (1..19).joinToString(prefix = ",") { """{"post_id":${page * 100 + it},"message":"Bài $page.$it"}""" }
                    200 to """{"thread":{"thread_id":77,"title":"Chủ đề phân trang","can_reply":false},
                        "posts":[{"post_id":${page * 10},"message":"Nội dung trang $page"}$extra],"pagination":{"last_page":4}}"""
                }
                "/api/v1/auth/status" -> 200 to """{"loggedIn":false}"""
                else -> 200 to "{}"
            }
        }.use { fixture ->
            compose.setContent {
                TuiVozTheme(DisplayPreferences(motion = "off")) {
                    CompositionLocalProvider(LocalReaderNavigation provides nav) {
                        ThreadDetailScreen(fixture.repository, 77, initialPage = 1, onReply = { _, _ -> })
                    }
                }
            }
            awaitText("Nội dung trang 1")
            val list = compose.onNode(hasScrollToIndexAction())
            fun top() = with(compose.density) {
                (compose.onNodeWithText("Chủ đề phân trang", useUnmergedTree = true)
                    .getUnclippedBoundsInRoot().top - list.getUnclippedBoundsInRoot().top).toPx()
            }
            val baseline = top()
            fun checkPage(page: Int) {
                awaitText("Nội dung trang $page")
                compose.waitForIdle()
                assertEquals(baseline, top(), 1f)
                compose.runOnIdle { assertEquals(ReaderPoint(77, page), nav.history.current) }
            }
            fun middle() {
                list.performScrollToIndex(9)
                list.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -47f) }
                compose.waitUntil(5000) { compose.runOnIdle { nav.history.current.offset > 0 } }
            }
            middle()
            compose.onNodeWithContentDescription("Trang trước").assertIsNotEnabled()
            compose.onNodeWithContentDescription("Trang sau").assertIsEnabled()
            compose.onNodeWithContentDescription("Đến trang, Trang 1 trên 4").performClick()
            compose.onNodeWithText("Đến trang").assertIsDisplayed()
            compose.onNodeWithText("Trang hiện tại 1 / 4").assertIsDisplayed()
            compose.onNodeWithText("Bài cuối").assertDoesNotExist()
            compose.onAllNodesWithText("Trang trước").assertCountEquals(0)
            compose.onNodeWithContentDescription("Trang đầu").assertIsNotEnabled()
            setPageText("")
            compose.onNodeWithText("Mở").performClick()
            compose.onNodeWithText("Nhập số từ 1 đến 4.").assertIsDisplayed()
            assertEquals(listOf(1), fixture.pages())
            compose.onNodeWithContentDescription("Trang cuối").assertIsEnabled().performClick()
            checkPage(4)
            compose.onNodeWithText("Nội dung trang 4").assertIsDisplayed()
            awaitDescription("Đến trang, Trang 4 trên 4")
            assertEquals(listOf(1, 4), fixture.pages())
            compose.onNodeWithContentDescription("Trang sau").assertIsNotEnabled()
            compose.onNodeWithContentDescription("Trang trước").assertIsEnabled()

            middle()
            compose.onNodeWithContentDescription("Đến trang, Trang 4 trên 4").performClick()
            setPageText("0")
            compose.onNodeWithText("Mở").performClick()
            compose.onNodeWithText("Nhập số từ 1 đến 4.").assertIsDisplayed()
            setPageText("2")
            compose.onNodeWithText("Mở").performClick()
            checkPage(2)
            awaitDescription("Đến trang, Trang 2 trên 4")
            assertEquals(listOf(1, 4, 2), fixture.pages())
            middle()
            compose.onNodeWithContentDescription("Trang trước").performClick()
            checkPage(1)
            middle()
            compose.onNodeWithContentDescription("Trang sau").performClick()
            checkPage(2)
            middle()
            compose.onNodeWithContentDescription("Đến trang, Trang 2 trên 4").performClick()
            setPageText("2")
            compose.onNodeWithText("Mở").performClick()
            checkPage(2)
            assertEquals(listOf(1, 4, 2, 1, 2), fixture.pages())
            middle()
            compose.onNodeWithContentDescription("Đến trang, Trang 2 trên 4").performClick()
            compose.onNodeWithContentDescription("Trang đầu").performClick()
            checkPage(1)
        }
    }

    @Test fun shareSheetHasTwoTargetsThreeActionsAndCopiesSelectedLink() {
        val clipboard = InstrumentationRegistry.getInstrumentation().targetContext
            .getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        compose.setContent {
            TuiVozTheme(DisplayPreferences(postScreenshot = true)) {
                PostSnapshotShare(314, "https://proxy.test/p/314") { _, share ->
                    TextButton(onClick = share) { Text("Mở chia sẻ") }
                }
            }
        }
        compose.onNodeWithText("Mở chia sẻ").performClick()
        compose.onNodeWithText("Chia sẻ bài viết").assertIsDisplayed()
        compose.onNodeWithText("TuiVoz · proxy.test").assertIsDisplayed()
        compose.onNodeWithText("Voz · voz.vn").assertIsDisplayed()
        compose.onNodeWithText("Sao chép liên kết").assertIsDisplayed()
        compose.onNodeWithText("Chia sẻ…").assertIsDisplayed()
        compose.onNodeWithText("Chia sẻ dưới dạng ảnh").assertIsDisplayed()
        compose.onNodeWithText("Đóng").assertDoesNotExist()
        compose.onNode(
            hasText("TuiVoz · proxy.test") and
                SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Đã chọn")
        ).assertExists()
        compose.onNodeWithText("Voz · voz.vn").performClick()
        compose.onNode(
            hasText("Voz · voz.vn") and
                SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Đã chọn")
        ).assertExists()
        for (label in listOf("TuiVoz · proxy.test", "Voz · voz.vn", "Sao chép liên kết", "Chia sẻ…", "Chia sẻ dưới dạng ảnh")) {
            compose.onNode(hasText(label) and hasClickAction()).assertHeightIsAtLeast(48.dp)
        }
        compose.onNodeWithText("Sao chép liên kết").performClick()
        compose.waitForIdle()
        assertEquals("https://voz.vn/posts/314/",
            clipboard.primaryClip?.getItemAt(0)?.text?.toString())
        compose.onAllNodesWithText("Chia sẻ bài viết").assertCountEquals(0)
    }

    @Test fun settingsIndexRestoresFocusAndOpensStickersDirectly() {
        val original = runBlocking { app.preferences.backup.first() }
        var exits = 0
        lateinit var input: androidx.compose.ui.input.InputModeManager
        lateinit var dispatcher: androidx.activity.OnBackPressedDispatcher
        compose.setContent {
            input = androidx.compose.ui.platform.LocalInputModeManager.current
            dispatcher = checkNotNull(androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            TuiVozTheme(DisplayPreferences(motion = "off")) { SettingsScreen { exits++ } }
        }
        val labels = listOf("Hiển thị", "Kiểu và cỡ chữ", "Duyệt diễn đàn", "Dữ liệu và hình ảnh",
            "Quản lý sticker", "Quyền riêng tư", "Sao lưu")
        compose.onNodeWithText("Đến mục cài đặt").assertDoesNotExist()
        compose.onNodeWithText("Máy chủ API").assertDoesNotExist()
        compose.onNodeWithText("Giao diện").assertDoesNotExist()
        compose.onAllNodesWithTag("category-chevron", true).assertCountEquals(6)
        val tops = labels.map { compose.onNodeWithText(it).getUnclippedBoundsInRoot().top }
        assertTrue(tops.zipWithNext().all { (a, b) -> a < b })
        labels.forEachIndexed { index, label ->
            compose.runOnIdle { input.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard) }
            val row = compose.onNode(hasText(label) and hasClickAction())
            row.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(56.dp)
            val before = row.getUnclippedBoundsInRoot().top
            row.performClick()
            if (label == "Quản lý sticker") {
                compose.onNodeWithText("Album").assertIsDisplayed()
                compose.onNodeWithText("Đóng").performClick()
            } else {
                compose.onNodeWithText(label).assertIsDisplayed().assert(
                    SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.Heading))
                if (index % 2 == 0) compose.onNodeWithContentDescription("Quay lại").performClick()
                else compose.runOnIdle { dispatcher.onBackPressed() }
                row.assertIsFocused()
            }
            assertEquals(before.value, row.getUnclippedBoundsInRoot().top.value, 1f)
        }
        compose.onNodeWithContentDescription("Quay lại").performClick()
        compose.runOnIdle { assertEquals(1, exits) }
        assertEquals(original, runBlocking { app.preferences.backup.first() })
    }

    @Test fun groupedMenusExposeActionsWithoutLegacyPagerOrCloseRows() {
        ForumReadFixture { path ->
            when (path.substringBefore('?')) {
                "/api/v1/threads/88" -> 200 to """{"thread":{"thread_id":88,"title":"Nhóm thao tác","can_reply":true},
                    "posts":[{"post_id":8,"user_id":9,"username":"Tác giả","message":"Bài viết để kiểm tra thao tác",
                        "can_edit":true,"can_report":true,"can_bookmark":true,"can_react":false}],
                    "pagination":{"last_page":1}}"""
                "/api/v1/auth/status" -> 200 to """{"loggedIn":true,"me":{"user_id":7,"username":"Người xem"},"accounts":[]}"""
                "/api/v1/posts/8" -> 200 to """{"post":{"post_id":8,"user_id":9,"can_edit":true,"can_report":true,"can_bookmark":true}}"""
                else -> 200 to "{}"
            }
        }.use { fixture ->
            compose.setContent {
                TuiVozTheme(DisplayPreferences(motion = "off")) {
                    Box(Modifier.width(360.dp).fillMaxHeight()) {
                        ThreadDetailScreen(fixture.repository, 88, initialPage = 1, onReply = { _, _ -> })
                    }
                }
            }
            awaitText("Bài viết để kiểm tra thao tác")
            compose.onNodeWithContentDescription("Thao tác chủ đề").performClick()
            for (label in listOf("Chia sẻ chủ đề", "Tìm trong chủ đề", "Tải lại")) {
                compose.onNode(hasText(label) and hasClickAction()).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            }
            compose.onNodeWithText("Bài trước").assertDoesNotExist()
            compose.onNodeWithText("Bài tiếp theo").assertDoesNotExist()
            compose.onNodeWithText("Đóng").assertDoesNotExist()
            compose.onNodeWithText("Tải lại").performClick()

            for (label in listOf("Trích dẫn", "Trả lời")) {
                awaitText(label)
                compose.onNode(hasText(label) and hasContentDescription("Tác giả", substring = true) and hasClickAction())
                    .assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            }
            compose.onNodeWithContentDescription("Lưu bài").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            compose.onNodeWithContentDescription("Thao tác khác của bài viết").performClick()
            for (label in listOf("Chia sẻ", "Báo cáo", "Sửa bài")) {
                compose.onNode(hasText(label) and hasClickAction()).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            }
            compose.onNodeWithText("Đóng").assertDoesNotExist()
            // Legacy inline action word buttons are replaced by the compact overflow.
            compose.onAllNodes(hasText("Báo cáo") and hasClickAction()).assertCountEquals(1)
        }
    }
}
