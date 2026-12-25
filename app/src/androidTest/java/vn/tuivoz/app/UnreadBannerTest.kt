/** Device coverage for independent unread banner open and dismiss actions. */
package vn.tuivoz.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import vn.tuivoz.app.ui.components.UnreadBanner
import vn.tuivoz.app.ui.components.UnreadQueue
import vn.tuivoz.app.data.alerts.UnreadItem
import vn.tuivoz.app.ui.theme.TuiVozTheme

class UnreadBannerTest {
    @Test fun dismissThenOpenAdvancesToEveryDestination() {
        val items = androidx.compose.runtime.mutableStateListOf(
            UnreadItem("alert:1", "Thông báo đầu", "alert/1"),
            UnreadItem("conversation:3:2", "Tin tiếp theo", "conversation/3")
        )
        val opened = mutableListOf<String>()
        compose.setContent { TuiVozTheme { UnreadQueue(items) { opened.add(it) } } }
        compose.onNodeWithText("Thông báo đầu").assertIsDisplayed()
        compose.onNodeWithContentDescription("Đóng thông báo").performClick()
        compose.onNodeWithText("Tin tiếp theo").performClick()
        compose.onNodeWithContentDescription("Đóng thông báo").assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf("conversation/3"), opened) }
    }
    @get:Rule val compose = createComposeRule()
    @Test fun opensAndDismissesWithSeparateActions() {
        var opened = 0
        var dismissed = 0
        compose.setContent { TuiVozTheme { UnreadBanner("Tin nhắn mới", { dismissed++ }, { opened++ }) } }
        compose.onNodeWithText("Tin nhắn mới").assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle { assertEquals(1, opened); assertEquals(0, dismissed) }
        compose.onNodeWithContentDescription("Đóng thông báo").assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle { assertEquals(1, opened); assertEquals(1, dismissed) }
    }

    @Test fun longLabelsRemainBoundedAndDismissDoesNotOpen() {
        var opened = 0
        var dismissed = 0
        compose.setContent { TuiVozTheme { UnreadBanner("Một thông báo dài có thể xuống dòng mà không che nội dung", { dismissed++ }, { opened++ }) } }
        compose.onNodeWithText("Một thông báo dài có thể xuống dòng mà không che nội dung").assertIsDisplayed()
        compose.onNodeWithContentDescription("Đóng thông báo").performClick()
        compose.runOnIdle { assertEquals(0, opened); assertEquals(1, dismissed) }
    }
}
