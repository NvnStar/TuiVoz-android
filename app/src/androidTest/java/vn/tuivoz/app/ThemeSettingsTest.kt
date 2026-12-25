package vn.tuivoz.app

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import vn.tuivoz.app.data.preferences.PrivateBackup
import vn.tuivoz.app.ui.screens.SettingsScreen
import vn.tuivoz.app.ui.theme.TuiVozTheme

@RunWith(AndroidJUnit4::class)
class ThemeSettingsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun alertMarkSwitchPersistsWhenReopeningSettings() = runBlocking {
        val store = (InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TuiVozApplication).preferences
        val original = store.backup.first()
        try {
            store.update { PrivateBackup() }
            val generation = androidx.compose.runtime.mutableIntStateOf(0)
            compose.setContent { androidx.compose.runtime.key(generation.intValue) { TuiVozTheme { SettingsScreen() } } }
            fun open() {
                compose.onNodeWithText("Duyệt diễn đàn").performScrollTo().performClick()
            }
            val toggle = compose.onNodeWithText("Tự đánh dấu đã đọc khi mở thông báo")
            open()
            toggle.performScrollTo().assertIsOn().performClick()
            compose.waitUntil(5000) { runBlocking { !store.backup.first().settings.autoMarkAlertsRead } }
            compose.runOnIdle { generation.intValue++ }
            open()
            toggle.performScrollTo().assertIsOff()
            Unit
        } finally { store.update { original } }
    }

    @Test fun appearanceGatesCatppuccinAndResetsItAtomically() {
        runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TuiVozApplication
        val store = app.preferences
        val original = store.backup.first()
        try {
            store.update { PrivateBackup() }
            var systemDark = false
            compose.setContent {
                systemDark = isSystemInDarkTheme()
                TuiVozTheme { SettingsScreen() }
            }
            compose.onNodeWithText("Hiển thị").performClick()
            compose.onAllNodesWithText("Catppuccin Mocha").assertCountEquals(if (systemDark) 1 else 0)
            compose.onNodeWithText("Tối").performScrollTo().performClick()
            compose.onNodeWithText("Catppuccin Mocha").performScrollTo().assertIsDisplayed().performClick()
            compose.waitForIdle()
            assertEquals("dark", store.backup.first().settings.appearance)
            assertEquals("catppuccin_mocha", store.backup.first().settings.color)

            compose.onNodeWithText("Tối AMOLED").performScrollTo().performClick()
            compose.waitForIdle()
            compose.onNodeWithText("Catppuccin Mocha").performScrollTo().assertIsDisplayed()
            val amoled = store.backup.first().settings
            assertEquals("amoled", amoled.appearance)
            assertEquals("catppuccin_mocha", amoled.color)

            compose.onNodeWithText("Sáng").performScrollTo().performClick()
            compose.waitForIdle()
            compose.onAllNodesWithText("Catppuccin Mocha").assertCountEquals(0)
            assertEquals("light", store.backup.first().settings.appearance)
            assertEquals("voz", store.backup.first().settings.color)

            compose.onAllNodesWithText("Hệ thống")[0].performScrollTo().performClick()
            compose.waitForIdle()
            compose.onAllNodesWithText("Catppuccin Mocha").assertCountEquals(if (systemDark) 1 else 0)
        } finally {
            store.update { original }
        }
        }
    }

    @Test fun materialYouCanBeSelectedWhenPlatformSupportsIt() {
        runBlocking {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return@runBlocking
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TuiVozApplication
        val store = app.preferences
        val original = store.backup.first()
        try {
            store.update { PrivateBackup() }
            compose.setContent { TuiVozTheme { SettingsScreen() } }
            compose.onNodeWithText("Hiển thị").performClick()
            compose.onNodeWithText("Material You").performScrollTo().assertIsDisplayed().performClick()
            compose.waitForIdle()
            assertEquals("material_you", store.backup.first().settings.color)
        } finally {
            store.update { original }
        }
        }
    }

    @Test fun allChoiceGroupsKeepGeometryAndPersistOneSelection() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TuiVozApplication
        val store = app.preferences
        val original = store.backup.first()
        try {
            store.update { PrivateBackup() }
            compose.setContent { TuiVozTheme { SettingsScreen() } }
            var height: Float? = null
            fun checkGroup(category: String, title: String, choice: String, expected: String,
                field: (vn.tuivoz.app.data.preferences.DisplayPreferences) -> String) {
                fun open() = compose.onNodeWithText(category).performScrollTo().performClick()
                fun up() = compose.onNodeWithContentDescription("Quay lại").performClick()
                open()
                val tag = "choices:$title"
                val options = hasAnyAncestor(hasTestTag(tag)) and hasClickAction()
                val target = compose.onNode(options and hasText(choice))
                fun geometry(): List<Float> {
                    compose.onAllNodes(options and isSelected()).assertCountEquals(1)
                    val group = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot()
                    val nodes = compose.onAllNodes(options)
                    return nodes.fetchSemanticsNodes().indices.flatMap { i ->
                        val rect = nodes[i].assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
                            .getUnclippedBoundsInRoot()
                        val actual = (rect.bottom - rect.top).value
                        assertEquals(height ?: actual, actual, 1f)
                        height = actual
                        listOf((rect.left - group.left).value, (rect.top - group.top).value,
                            (rect.right - group.left).value, actual)
                    }
                }
                target.performScrollTo()
                val before = geometry()
                target.performClick()
                compose.waitUntil(5_000) { compose.onAllNodes(options and hasText(choice) and isSelected())
                    .fetchSemanticsNodes().size == 1 }
                val after = geometry()
                assertEquals(before.size, after.size)
                before.zip(after).forEach { (a, b) -> assertEquals(title, a, b, 1f) }
                target.performScrollTo().performClick().assertIsSelected()
                up()
                assertEquals(expected, field(runBlocking { store.backup.first().settings }))
                open()
                target.performScrollTo().assertIsSelected()
                up()
            }
            checkGroup("Hiển thị", "Giao diện", "Tối", "dark") { it.appearance }
            checkGroup("Hiển thị", "Màu sắc", "Catppuccin Mocha", "catppuccin_mocha") { it.color }
            checkGroup("Hiển thị", "Chuyển động", "Tắt", "off") { it.motion }
            checkGroup("Kiểu và cỡ chữ", "Phông chữ", "Serif", "serif") { it.font }
            checkGroup("Duyệt diễn đàn", "Cuộn trang", "Phân trang", "off") { it.infiniteScroll }
            checkGroup("Duyệt diễn đàn", "Số đầy đủ", "Tất cả", "all") { it.fullNumbers }
            checkGroup("Duyệt diễn đàn", "Thành viên bị cấm", "Tất cả", "all") { it.bannedUsers }
            checkGroup("Dữ liệu và hình ảnh", "Tiết kiệm dữ liệu", "Bật", "on") { it.dataSaving }
            checkGroup("Quyền riêng tư", "Hiển thị danh tính", "Thay tên", "mimic") { it.anonMode }
            Unit
        } finally {
            store.update { original }
        }
    }
}
