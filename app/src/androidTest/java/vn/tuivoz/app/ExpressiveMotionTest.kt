package vn.tuivoz.app

import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import vn.tuivoz.app.data.cache.ReadCacheRepository
import vn.tuivoz.app.data.local.AppDatabase
import vn.tuivoz.app.data.preferences.DisplayPreferences
import vn.tuivoz.app.ui.AdaptiveLayoutPolicy
import vn.tuivoz.app.ui.components.*
import vn.tuivoz.app.ui.navigation.*
import vn.tuivoz.app.ui.screens.ForumMode
import vn.tuivoz.app.ui.screens.ForumScreen
import vn.tuivoz.app.ui.screens.SettingsScreen
import vn.tuivoz.app.ui.screens.ThreadDetailScreen
import vn.tuivoz.app.ui.theme.*

class ExpressiveMotionTest {
    @get:Rule val compose = createComposeRule()

    private fun controlled(block: () -> Unit) {
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        try { block() } finally { compose.mainClock.autoAdvance = true }
    }

    @Test fun reversibleLocalBackHonorsModesAndOnlyCommitsOnce() {
        lateinit var dispatcher: OnBackPressedDispatcher
        var mode by mutableStateOf(ForumMotion.Standard)
        var commits = 0
        var owner by mutableIntStateOf(1)
        compose.setContent {
            dispatcher = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            CompositionLocalProvider(LocalForumMotion provides mode) {
                val back = rememberBackPreview(owner, true) { commits++ }
                BackLayers(back, 1, 0, Modifier.size(160.dp).testTag("layers")) { value, _ ->
                    Box(Modifier.fillMaxSize().background(if (value == 0) Color.Red else Color.Blue).testTag("layer$value"))
                }
            }
        }
        fun pixel() = compose.onNodeWithTag("layers").captureToImage().toPixelMap()[8, 48]
        fun drag() {
            compose.runOnIdle { dispatcher.dispatchOnBackStarted(BackEventCompat(0f, 100f, 0f, 0)) }
            compose.runOnIdle { dispatcher.dispatchOnBackProgressed(BackEventCompat(120f, 100f, .5f, 0)) }
            compose.mainClock.advanceTimeBy(64)
            compose.onNodeWithTag("layer0").assertDoesNotExist()
        }
        controlled {
            assertEquals(Color.Blue, pixel())
            drag()
            assertEquals(Color.Red, pixel())
            compose.runOnIdle { dispatcher.dispatchOnBackCancelled() }
            compose.mainClock.advanceTimeBy(32)
            drag()
            assertEquals(Color.Red, pixel())
            assertEquals(0, commits)
            compose.runOnIdle { dispatcher.dispatchOnBackCancelled() }
            compose.mainClock.advanceTimeBy(200)
            assertEquals(Color.Blue, pixel())
            drag()
            compose.runOnIdle { dispatcher.onBackPressed() }
            compose.mainClock.advanceTimeBy(32)
            compose.runOnIdle { owner++ }
            compose.mainClock.advanceTimeBy(200)
            assertEquals(0, commits)
            compose.runOnIdle { mode = ForumMotion.Minimal }
            compose.mainClock.advanceTimeBy(32)
            drag()
            assertTrue(pixel().red > 0f && pixel().blue > 0f)
            compose.runOnIdle { dispatcher.onBackPressed(); mode = ForumMotion.Off }
            compose.mainClock.advanceTimeBy(200)
            assertEquals(1, commits)
            drag()
            assertEquals(Color.Blue, pixel())
            compose.runOnIdle { dispatcher.onBackPressed() }
            compose.mainClock.advanceTimeBy(32)
            assertEquals(2, commits)
        }
    }

    @Test fun settingsCategoryUsesFullRouteTravelAboveStationaryIndex() {
        var mode by mutableStateOf(ForumMotion.Standard)
        compose.setContent {
            TuiVozTheme {
                CompositionLocalProvider(LocalForumMotion provides mode, LocalDensity provides Density(1f)) {
                    Box(Modifier.size(360.dp, 600.dp).testTag("settings")) { SettingsScreen {} }
                }
            }
        }
        val category = compose.onNodeWithText("Hiển thị")
        val up = compose.onNodeWithContentDescription("Quay lại")
        val rest = up.fetchSemanticsNode().boundsInWindow
        fun frame() = compose.onNodeWithTag("settings").captureToImage().toPixelMap()
        val index = frame()
        fun checkLayers() {
            val current = frame()
            var changes = 0
            var stationary = 0
            // Exclude the pressed row and its Material ripple.
            for (y in 160 until index.height step 3) {
                for (x in 0 until 60 step 3) {
                    if (kotlin.math.abs(index[x, y].red - index[0, y].red) > .25f &&
                        kotlin.math.abs(index[x, y].red - current[x, y].red) < .05f) stationary++
                }
                for (x in 260 until index.width step 3) if (index[x, y] != current[x, y]) changes++
            }
            assertTrue("Missing stationary index icons: $stationary", stationary > 30)
            assertTrue("No foreground category visible", changes > 30)
        }
        controlled {
            category.performClick()
            compose.mainClock.advanceTimeBy(80)
            val entering = up.fetchSemanticsNode().boundsInWindow
            assertTrue("Expected a scaled route entering from the right: $entering", entering.left > rest.left + 80 && entering.height < rest.height)
            compose.onNodeWithText("Sao lưu").assertDoesNotExist()
            checkLayers()
            compose.mainClock.advanceTimeBy(300)
            assertEquals(rest, up.fetchSemanticsNode().boundsInWindow)
            up.performClick()
            compose.mainClock.advanceTimeBy(96)
            checkLayers()
            compose.onNodeWithText("Giao diện").assertDoesNotExist()
            compose.mainClock.advanceTimeBy(250)
            category.assertHasClickAction()
            for (reduced in listOf(ForumMotion.Minimal, ForumMotion.Off)) {
                compose.runOnIdle { mode = reduced }
                compose.mainClock.advanceTimeByFrame()
                category.performClick()
                compose.mainClock.advanceTimeBy(48)
                assertEquals(rest, up.fetchSemanticsNode().boundsInWindow)
                compose.mainClock.advanceTimeBy(120)
                up.performClick()
                compose.mainClock.advanceTimeBy(150)
                category.assertHasClickAction()
            }
        }
    }

    @Test fun forumPreviewKeepsMasterAndReader() = checkPanePreview(forum = true)

    @Test fun adaptivePreviewKeepsMasterAndReader() = checkPanePreview(forum = false)

    private fun checkPanePreview(forum: Boolean) {
        val topic = "Pane example"
        val threshold = if (forum) 720 else 840
        var width by mutableIntStateOf(threshold - 1)
        val prompt = if (forum) "Chọn một chủ đề để đọc." else "Chọn một mục để xem"
        val list = if (forum) "threads" else "watched"
        lateinit var back: OnBackPressedDispatcher
        ForumReadFixture { path -> when (path.substringBefore('?')) {
            "/api/v1/$list" -> 200 to """{"$list":[{"thread_id":42,"title":"$topic","username":"A"}],"pagination":{"last_page":1}}"""
            "/api/v1/threads/42" -> 200 to """{"thread":{"thread_id":42,"title":"Reader"},"posts":[{"post_id":1,"username":"A","message":"Pane content"}],"pagination":{"last_page":1}}"""
            "/api/v1/auth/status" -> 200 to """{"loggedIn":false}"""
            else -> 200 to "{}"
        } }.use { fixture ->
            compose.setContent {
                back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
                TuiVozTheme {
                    CompositionLocalProvider(LocalDensity provides Density(1f)) {
                        Box(Modifier.requiredWidth(width.dp).height(600.dp)) {
                            if (forum) ForumScreen(fixture.repository, listKind = ForumMode.LATEST, onReply = { _, _ -> })
                            else AdaptiveDestination(fixture.repository, "watched", navigate = { fail("Unexpected route $it") })
                        }
                    }
                }
            }
            compose.waitUntil(5000) { compose.onAllNodesWithText(topic).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText(prompt).assertDoesNotExist()
            compose.runOnIdle { width = threshold }
            val region = compose.onNodeWithText(prompt).fetchSemanticsNode().boundsInRoot
            val empty = compose.onRoot().captureToImage().toPixelMap()
            val master = compose.onNodeWithText(topic)
            master.performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Pane content").fetchSemanticsNodes().isNotEmpty() }
            val reader = compose.onRoot().captureToImage().toPixelMap()
            val fixed = master.getUnclippedBoundsInRoot()
            val requests = fixture.requests.toList()
            controlled {
                repeat(2) { attempt ->
                    compose.runOnIdle { back.dispatchOnBackStarted(BackEventCompat(0f, 100f, 0f, 0)) }
                    compose.runOnIdle { back.dispatchOnBackProgressed(BackEventCompat(220f, 100f, .75f, 0)) }
                    compose.mainClock.advanceTimeBy(64)
                    assertEquals(fixed, master.getUnclippedBoundsInRoot())
                    compose.onNodeWithText(prompt).assertDoesNotExist()
                    val held = compose.onRoot().captureToImage().toPixelMap()
                    var matches = 0
                    for (y in region.top.toInt() until region.bottom.toInt()) {
                        for (x in region.left.toInt() until region.right.toInt()) {
                            if (kotlin.math.abs(empty[x,y].red - reader[x,y].red) > .25f && held[x,y] == empty[x,y]) matches++
                        }
                    }
                    assertTrue("Expected visible prompt, got $matches pixels", matches > 20)
                    compose.runOnIdle { if (attempt == 0) back.dispatchOnBackCancelled() else back.onBackPressed() }
                    compose.mainClock.advanceTimeBy(250)
                    if (attempt == 0) {
                        compose.onNodeWithText("Pane content").assertIsDisplayed()
                        assertEquals(requests, fixture.requests.toList())
                    }
                }
            }
            compose.onNodeWithText(prompt).assertIsDisplayed()
            compose.onNodeWithText("Pane content").assertDoesNotExist()
            assertEquals(1, fixture.requests.count { it.startsWith("/api/v1/threads/42") })
            compose.runOnIdle { width = threshold - 1 }
            compose.onNodeWithText(prompt).assertDoesNotExist()
            master.assertIsDisplayed()
        }
    }

    @Test fun navigationKeepsOneAccessibleTargetPerSlotAcrossRailResize() {
        val slots = listOf(
            ForumDestination(FORUMS_SECTION_KEY, "Home", "Home", Icons.Default.Forum),
            ForumDestination("one", "First", "First", Icons.Default.Forum, slot = 0),
            ForumDestination("two", "Second", "Second", Icons.Default.Forum, slot = 1),
            ForumDestination(INBOX_SECTION_KEY, "Inbox", "Inbox", Icons.Default.Inbox)
        )
        var width by mutableIntStateOf(320)
        var selected by mutableStateOf(slots.last())
        var scale by mutableFloatStateOf(1.3f)
        assertEquals(slots.map { it.icon }, slots.map { it.navigationIcon(false) })
        assertEquals(4, slots.map { it.navigationIcon(true) }.distinct().size)
        for (state in ForumSlotState.entries) for (board in slots.slice(1..2)) {
            assertEquals(board.navigationIcon(true), board.copy(state = state, forumId = 42).navigationIcon(true))
        }
        var appearance by mutableStateOf("light")
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                TuiVozTheme(DisplayPreferences(appearance = appearance, uiSize = 100)) {
                    TestViewport(width.dp, 480.dp, fontScale = scale) {
                        ForumDestinationNavigation(slots, selected, { selected = it },
                            AdaptiveLayoutPolicy.usesNavigationRail(width.toFloat()), unreadCount = 110)
                    }
                }
            }
        }
        for (font in listOf(1.3f, 2f)) for ((size, theme) in listOf(320 to "light", 375 to "dark", 599 to "amoled", 600 to "dark", 375 to "light")) {
            compose.runOnIdle { width = size; appearance = theme; scale = font }
            val bounds = slots.map { destination ->
                val node = compose.onNodeWithContentDescription(destination.accessibilityLabel)
                node.assertIsDisplayed().assertHasClickAction()
                val target = node.fetchSemanticsNode()
                val minimum = with(target.layoutInfo.density) { 48.dp.roundToPx() }
                target.boundsInRoot.also { assertTrue(it.width >= minimum && it.height >= minimum) }
            }
            assertTrue(bounds.zipWithNext().all { (a, b) -> if (size < 600) a.left >= b.right else a.bottom <= b.top })
            compose.onNodeWithContentDescription("Inbox").assert(hasStateDescription("110 chưa đọc")).performClick()
            compose.onNodeWithContentDescription("Inbox").assertIsSelected()
        }
    }

    @Test fun switchingOffDuringTintBindsTargetWithoutReplay() {
        var preference by mutableStateOf("standard")
        var target by mutableStateOf(Color.Black)
        var actual = Color.Unspecified
        var policy = ForumMotion.Off
        compose.setContent {
            TuiVozTheme(DisplayPreferences(motion = preference)) {
                val motion = LocalForumMotion.current
                val color = motionSelectionColor(target)
                SideEffect { actual = color; policy = motion }
            }
        }
        controlled {
            val systemOff = android.provider.Settings.Global.getFloat(
                InstrumentationRegistry.getInstrumentation().targetContext.contentResolver,
                android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
            assertEquals(if (systemOff) ForumMotion.Off else ForumMotion.Standard, policy)
            compose.runOnIdle { target = Color.White }
            compose.mainClock.advanceTimeBy(48)
            if (systemOff) assertEquals(target, actual) else assertTrue(actual != Color.Black && actual != target)
            compose.runOnIdle { preference = "off" }
            compose.mainClock.advanceTimeByFrame()
            assertEquals(target, actual)
            compose.runOnIdle { preference = "standard" }
            repeat(10) {
                compose.mainClock.advanceTimeByFrame()
                assertEquals(target, actual)
            }
            // Only the disposable verifier opts into changing a device-wide setting.
            if (InstrumentationRegistry.getArguments().getString("liveScale") == "true") {
                val instrumentation = InstrumentationRegistry.getInstrumentation()
                val setting = android.provider.Settings.Global.ANIMATOR_DURATION_SCALE
                val original = android.provider.Settings.Global.getString(instrumentation.targetContext.contentResolver, setting)
                require(original?.toFloatOrNull() == 1f)
                fun setScale(value: String, expected: ForumMotion) {
                    val command = "settings put global $setting $value"
                    android.os.ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes() }
                    compose.waitUntil(5000) {
                        compose.mainClock.advanceTimeByFrame()
                        policy == expected
                    }
                }
                compose.runOnIdle { target = Color.Black }
                compose.mainClock.advanceTimeBy(48)
                try {
                    setScale("0", ForumMotion.Off)
                    assertEquals(target, actual)
                } finally { setScale(requireNotNull(original), ForumMotion.Standard) }
                repeat(10) {
                    compose.mainClock.advanceTimeByFrame()
                    assertEquals(target, actual)
                }
            }
        }
    }

    @Test fun headerAndPagerScaleOnlyInStandardAndRecoverAfterCancellation() {
        var mode by mutableStateOf(ForumMotion.Standard)
        var enabled by mutableStateOf(true)
        var taps = 0
        compose.setContent {
            TuiVozTheme {
                CompositionLocalProvider(LocalForumMotion provides mode) {
                    Column {
                        ForumTopBar("Header", onSearch = { taps++ })
                        PagerIconButton("Pager", Icons.Default.Inbox, enabled) { taps++ }
                    }
                }
            }
        }
        controlled {
            for (policy in listOf(ForumMotion.Standard, ForumMotion.Minimal, ForumMotion.Off)) {
                compose.runOnIdle { mode = policy }
                compose.mainClock.advanceTimeByFrame()
                for (label in listOf("Tìm kiếm", "Pager")) {
                    val node = compose.onNodeWithContentDescription(label)
                    val bounds = node.getUnclippedBoundsInRoot()
                    fun width(): Int {
                        val pixels = node.captureToImage().toPixelMap()
                        val background = pixels[0, 0]
                        return (0 until pixels.width).count { x -> (0 until pixels.height).any { y ->
                            kotlin.math.abs(pixels[x, y].red - background.red) > .35f
                        } }
                    }
                    val resting = width()
                    node.performTouchInput { down(center) }
                    compose.mainClock.advanceTimeBy(112)
                    val pressed = width()
                    if (policy.standard) assertTrue("$label: $resting -> $pressed", pressed in 1 until resting)
                    else assertEquals(resting, pressed)
                    assertEquals(bounds, node.getUnclippedBoundsInRoot())
                    node.performTouchInput { cancel() }
                    compose.mainClock.advanceTimeBy(600)
                    assertEquals(resting, width())
                    assertEquals(0, taps)
                }
            }
            compose.runOnIdle { enabled = false }
            compose.mainClock.advanceTimeByFrame()
            compose.onNodeWithContentDescription("Pager").assertIsNotEnabled().performTouchInput { click() }
            compose.onNodeWithContentDescription("Tìm kiếm").performTouchInput { click() }
            compose.mainClock.advanceTimeBy(200)
            assertEquals(1, taps)
        }
    }

    @Test fun pressReleaseBadgeAndDisclosureKeepControlBounds() {
        var taps = 0
        var unread by mutableIntStateOf(123)
        val home = ForumDestination(FORUMS_SECTION_KEY, "Home", "Home", Icons.Default.Forum)
        val inbox = ForumDestination(INBOX_SECTION_KEY, "Inbox", "Inbox", Icons.Default.Inbox)
        var selected by mutableStateOf(home)
        var accent = Color.Unspecified
        var unreadColor = Color.Unspecified
        compose.setContent {
            TuiVozTheme {
                val palette = LocalForumPalette.current
                accent = palette.accent
                unreadColor = palette.unread
                Column {
                    ForumDestinationNavigation(listOf(home, inbox), selected, { selected = it }, false, unreadCount = unread)
                    CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides Color.Black) {
                        Box(Modifier.background(Color.White)) {
                            PagerIconButton("Next", Icons.Default.Inbox, true) { taps++ }
                        }
                    }
                    Column(Modifier.testTag("spoiler")) { PostContent("[spoiler]Hidden text[/spoiler]") }
                }
            }
        }
        val next = compose.onNodeWithContentDescription("Next")
        val slot = compose.onNodeWithContentDescription("Inbox")
        val disclosure = compose.onNodeWithTag("spoiler")
        fun colorCount(color: Color): Int {
            val frame = slot.captureToImage().toPixelMap()
            var count = 0
            for (y in 0 until frame.height) for (x in 0 until frame.width) {
                val pixel = frame[x, y]
                if (kotlin.math.abs(pixel.red - color.red) < .03f && kotlin.math.abs(pixel.green - color.green) < .03f &&
                    kotlin.math.abs(pixel.blue - color.blue) < .03f) count++
            }
            return count
        }
        fun glyphWidth(): Int {
            val frame = next.captureToImage().toPixelMap()
            val background = frame[0, 0]
            return (0 until frame.width).count { x ->
                (0 until frame.height).any { y -> kotlin.math.abs(frame[x, y].red - background.red) > .35f }
            }
        }
        controlled {
            val bounds = next.getUnclippedBoundsInRoot()
            val navBounds = slot.getUnclippedBoundsInRoot()
            val height = disclosure.fetchSemanticsNode().size.height
            assertTrue("Expected unread inbox cue", colorCount(unreadColor) > 10)
            assertEquals(0, colorCount(accent))
            val restingWidth = glyphWidth()
            next.performTouchInput { down(center) }
            compose.mainClock.advanceTimeBy(112)
            val pressedWidth = glyphWidth()
            assertTrue("Pressed $pressedWidth, resting $restingWidth", pressedWidth in 1 until restingWidth)
            assertEquals(bounds, next.getUnclippedBoundsInRoot())
            next.performTouchInput { up() }
            compose.mainClock.advanceTimeBy(600)
            assertEquals(1, taps)
            assertEquals(restingWidth, glyphWidth())
            slot.assert(hasStateDescription("123 chưa đọc")).performClick()
            compose.runOnIdle { unread = 0 }
            compose.mainClock.advanceTimeBy(48)
            compose.onNodeWithText("99+", useUnmergedTree = true).assertExists()
            assertEquals(navBounds, slot.getUnclippedBoundsInRoot())
            compose.mainClock.advanceTimeBy(600)
            compose.onNodeWithText("99+", useUnmergedTree = true).assertDoesNotExist()
            slot.assertIsSelected()
            assertTrue("Expected selected accent inbox icon", colorCount(accent) > 10)
            assertEquals(0, colorCount(unreadColor))
            assertEquals(navBounds, slot.getUnclippedBoundsInRoot())
            compose.onNodeWithText("Hiện nội dung ẩn").performClick()
            compose.mainClock.advanceTimeBy(80)
            val intermediate = disclosure.fetchSemanticsNode().size.height
            compose.mainClock.advanceTimeBy(250)
            assertTrue(height < intermediate && intermediate < disclosure.fetchSemanticsNode().size.height)
            compose.onNodeWithText("Ẩn nội dung").performClick()
            compose.mainClock.advanceTimeByFrame()
            compose.onNodeWithText("Hidden text").assertDoesNotExist()
            compose.mainClock.advanceTimeBy(48)
            compose.onNodeWithText("Hiện nội dung ẩn").performClick()
            compose.mainClock.advanceTimeBy(48)
            compose.onNodeWithText("Ẩn nội dung").performClick()
            compose.mainClock.advanceTimeByFrame()
            compose.onNodeWithText("Hidden text").assertDoesNotExist()
            compose.mainClock.advanceTimeBy(224)
            assertEquals(height, disclosure.fetchSemanticsNode().size.height)
        }
    }

    @Test fun reversingLongQuoteSettlesCollapsed() {
        val quote = "[quote]${"Line of text\n".repeat(36)}[/quote]"
        compose.setContent {
            TuiVozTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Column(Modifier.testTag("quote")) { PostContent(quote) }
                }
            }
        }
        val expand = compose.onNodeWithText("Mở rộng trích dẫn")
        expand.assertExists()
        controlled {
            fun height() = compose.onNodeWithTag("quote").fetchSemanticsNode().size.height
            val collapsed = height()
            expand.performClick()
            compose.mainClock.advanceTimeBy(96)
            assertTrue(height() > collapsed)
            // The trailing control can still be outside the animated clip.
            compose.onNodeWithText("Thu gọn trích dẫn").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            compose.mainClock.advanceTimeBy(240)
            compose.onNodeWithText("Mở rộng trích dẫn").assertExists()
            assertEquals(collapsed, height())
        }
    }

    @Test fun inboxBadgeUsesUnreadColorsAndClearsInStandardAndMotionOffModes() {
        val home = ForumDestination(FORUMS_SECTION_KEY, "Home", "Home", Icons.Default.Forum)
        val inbox = ForumDestination(INBOX_SECTION_KEY, "Inbox", "Inbox", Icons.Default.Inbox)
        var motion by mutableStateOf("standard")
        var unread by mutableIntStateOf(7)
        var selected by mutableStateOf(home)
        var unreadColor = Color.Unspecified
        var onUnreadColor = Color.Unspecified
        var secondary = Color.Unspecified
        compose.setContent {
            TuiVozTheme(DisplayPreferences(appearance = "light", motion = motion)) {
                val palette = LocalForumPalette.current
                unreadColor = palette.unread
                onUnreadColor = palette.onUnread()
                secondary = palette.secondaryText
                Box(Modifier.requiredWidth(320.dp).height(120.dp).background(palette.content)) {
                    ForumDestinationNavigation(listOf(home, inbox), selected, { selected = it }, false, unreadCount = unread)
                }
            }
        }
        fun matches(pixel: Color, color: Color) =
            kotlin.math.abs(pixel.red - color.red) < .03f && kotlin.math.abs(pixel.green - color.green) < .03f &&
                kotlin.math.abs(pixel.blue - color.blue) < .03f
        for (mode in listOf("standard", "off")) {
            compose.runOnIdle { motion = mode; unread = 7; selected = home }
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(600)
            compose.waitForIdle()
            val slot = compose.onNodeWithContentDescription("Inbox")
            slot.assert(hasStateDescription("7 chưa đọc"))
            val frame = slot.captureToImage().toPixelMap()
            var unreadPixels = 0
            for (y in 0 until frame.height) for (x in 0 until frame.width) {
                if (matches(frame[x, y], unreadColor)) unreadPixels++
            }
            assertTrue("$mode expected unread badge and icon pixels, got $unreadPixels", unreadPixels > 10)
            val badge = compose.onNodeWithText("7", useUnmergedTree = true)
            badge.assertExists()
            val glyph = badge.captureToImage().toPixelMap()
            var onUnreadPixels = 0
            for (y in 0 until glyph.height) for (x in 0 until glyph.width) {
                if (matches(glyph[x, y], onUnreadColor)) onUnreadPixels++
            }
            assertTrue("$mode expected onUnread badge text, got $onUnreadPixels", onUnreadPixels > 0)
            compose.runOnIdle { unread = 0 }
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(600)
            compose.waitForIdle()
            assertTrue(compose.onAllNodes(hasStateDescription("7 chưa đọc")).fetchSemanticsNodes().isEmpty())
            compose.onNodeWithText("7", useUnmergedTree = true).assertDoesNotExist()
            val cleared = slot.captureToImage().toPixelMap()
            var remaining = 0
            for (y in 0 until cleared.height) for (x in 0 until cleared.width) {
                if (matches(cleared[x, y], unreadColor)) remaining++
            }
            assertEquals("$mode unread cue should clear", 0, remaining)
            var secondaryPixels = 0
            for (y in 0 until cleared.height) for (x in 0 until cleared.width) {
                if (matches(cleared[x, y], secondary)) secondaryPixels++
            }
            assertTrue("$mode expected neutral inbox icon", secondaryPixels > 0)
        }
    }

    @Test fun replacedSelectionContinuesFromDrawnOffsetAndModeChangeBinds() {
        var selection by mutableStateOf("A")
        var direction by mutableIntStateOf(1)
        var mode by mutableStateOf(ForumMotion.Standard)
        compose.setContent {
            CompositionLocalProvider(LocalForumMotion provides mode) {
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.size(80.dp)
                        .detailChangeMotion(selection, 12.dp, direction = direction, duration = 180)
                        .testTag("detail"))
                }
            }
        }
        fun left() = compose.onNodeWithTag("detail").getUnclippedBoundsInRoot().left.value
        controlled {
            val rest = left()
            compose.runOnIdle { selection = "B"; direction = 1 }
            compose.mainClock.advanceTimeBy(64)
            val moving = left()
            assertTrue("Selection should move from rest: $rest -> $moving", moving > rest)
            compose.runOnIdle { selection = "A"; direction = -1 }
            compose.mainClock.advanceTimeByFrame()
            val continued = left()
            assertTrue("Replacement must continue from the drawn offset, not flip: $moving -> $continued",
                continued >= rest - .5f && continued <= moving + .5f)
            compose.mainClock.advanceTimeBy(240)
            assertEquals(rest, left(), .01f)
            compose.runOnIdle { selection = "B"; direction = 1 }
            compose.mainClock.advanceTimeBy(64)
            assertTrue(left() > rest)
            compose.runOnIdle { mode = ForumMotion.Minimal }
            compose.mainClock.advanceTimeByFrame()
            assertEquals(rest, left(), .01f)
            compose.mainClock.advanceTimeBy(200)
            assertEquals(rest, left(), .01f)
            compose.runOnIdle { mode = ForumMotion.Standard }
            compose.mainClock.advanceTimeBy(120)
            assertEquals(rest, left(), .01f)
            compose.runOnIdle { mode = ForumMotion.Off }
            compose.mainClock.advanceTimeByFrame()
            assertEquals(rest, left(), .01f)
        }
    }

    @Test fun pageIntentWaitsForReadyAndDoesNotReplayAfterOff() {
        val state = PageMotionState()
        var page by mutableIntStateOf(1)
        var ready by mutableStateOf(true)
        var mode by mutableStateOf(ForumMotion.Standard)
        compose.setContent {
            CompositionLocalProvider(LocalForumMotion provides mode) {
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.size(80.dp).pageChangeMotion(state, page, ready).testTag("page"))
                }
            }
        }
        fun left() = compose.onNodeWithTag("page").getUnclippedBoundsInRoot().left
        controlled {
            val rest = left()
            compose.runOnIdle { state.request(2); ready = false; page = 2 }
            compose.mainClock.advanceTimeBy(64)
            assertEquals(rest, left())
            compose.runOnIdle { ready = true }
            compose.mainClock.advanceTimeBy(48)
            assertTrue(left() > rest)
            compose.runOnIdle { mode = ForumMotion.Off }
            compose.mainClock.advanceTimeByFrame()
            assertEquals(rest, left())
            compose.runOnIdle { mode = ForumMotion.Standard }
            compose.mainClock.advanceTimeBy(48)
            assertEquals(rest, left())
            compose.runOnIdle { state.request(1); page = 1 }
            compose.mainClock.advanceTimeBy(48)
            assertTrue(left() < rest)
        }
    }

    @Test fun reactionCompletingOffscreenDoesNotReplayOnReturn() {
        val path = "/api/v1/posts/1/react"
        val release = CountDownLatch(1)
        val db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java).build()
        val posts = (1..30).joinToString { id ->
            """{"post_id":$id,"username":"Author","message":"Row $id","can_react":${id == 1},"reaction_counts":{"1":5},"visitor_reaction_id":0}"""
        }
        try {
            ForumReadFixture(postPaths = setOf(path)) { url -> when (url.substringBefore('?')) {
                "/api/v1/threads/42" -> 200 to """{"thread":{"thread_id":42,"title":"Feedback"},"posts":[$posts],"pagination":{"last_page":1}}"""
                "/api/v1/auth/status" -> 200 to """{"loggedIn":true,"me":{"user_id":8,"username":"Reader"}}"""
                "/api/v1/reactions" -> 200 to """{"reactions":[{"reaction_id":1,"title":"Ưng","active":true}]}"""
                path -> {
                    check(release.await(10, TimeUnit.SECONDS))
                    200 to """{"action":"add"}"""
                }
                else -> 200 to "{}"
            } }.use { fixture ->
                fixture.repository.readCache = ReadCacheRepository(db.readCache())
                compose.setContent { TuiVozTheme { ThreadDetailScreen(fixture.repository, 42, initialPage = 1, onReply = { _, _ -> }) } }
                val initial = "Ưng, 5, chưa thả"
                compose.waitUntil(5000) { compose.onAllNodesWithContentDescription(initial).fetchSemanticsNodes().isNotEmpty() }
                compose.onAllNodesWithContentDescription(initial).onFirst().performClick()
                compose.waitUntil(5000) { path in fixture.requests }
                val list = compose.onNode(hasScrollToIndexAction())
                list.performScrollToIndex(28)
                compose.onNodeWithText("Row 1").assertDoesNotExist()
                val invalidated = CountDownLatch(1)
                fixture.repository.onReadCacheInvalidated = { invalidated.countDown() }
                release.countDown()
                assertTrue("Reaction was not accepted off-screen", invalidated.await(5, TimeUnit.SECONDS))
                compose.onNodeWithText("Row 1").assertDoesNotExist()
                val selected = "Ưng, 6, đã thả"
                controlled {
                    list.performScrollToIndex(0)
                    compose.waitUntil(5000) {
                        compose.mainClock.advanceTimeByFrame()
                        compose.onAllNodesWithContentDescription(selected).fetchSemanticsNodes().isNotEmpty()
                    }
                    compose.mainClock.advanceTimeBy(64)
                    val control = compose.onNodeWithContentDescription(selected)
                    val first = control.captureToImage().toPixelMap()
                    compose.mainClock.advanceTimeBy(500)
                    val last = control.captureToImage().toPixelMap()
                    for (y in 0 until first.height step 3) for (x in 0 until first.width step 3)
                        assertEquals(first[x,y], last[x,y])
                }
                assertEquals(1, fixture.requests.count { it == path })
                assertEquals(1, fixture.requests.count { it.startsWith("/api/v1/threads/42") })
            }
        } finally { release.countDown(); db.close() }
    }

    @Test fun confirmedReactionAndBookmarkThenRejectedAndUncertainRemovalNeverRetry() {
        val db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java).build()
        val react = "/api/v1/posts/1/react"
        val save = "/api/v1/posts/1/bookmark"
        var reactions = 0
        var bookmarks = 0
        try {
            ForumReadFixture(postPaths = setOf(react, save)) { path -> when (path.substringBefore('?')) {
                "/api/v1/threads/42" -> 200 to """{"thread":{"thread_id":42,"title":"Feedback"},"posts":[{"post_id":1,"username":"Author","message":"Body","can_bookmark":true,"is_bookmarked":false,"can_react":true,"reaction_counts":{"1":9},"visitor_reaction_id":0}],"pagination":{"last_page":1}}"""
                "/api/v1/auth/status" -> 200 to """{"loggedIn":true,"me":{"user_id":8,"username":"Reader"}}"""
                "/api/v1/reactions" -> 200 to """{"reactions":[{"reaction_id":1,"title":"Ưng","active":true}]}"""
                react -> when (++reactions) {
                    1, 3 -> 200 to """{"action":"add"}"""
                    2 -> 200 to """{"action":"delete"}"""
                    else -> 403 to "{}"
                }
                save -> if (++bookmarks == 1) 200 to "{}" else 503 to "{}"
                else -> 200 to "{}"
            } }.use { fixture ->
                fixture.repository.readCache = ReadCacheRepository(db.readCache())
                compose.setContent { TuiVozTheme { ThreadDetailScreen(fixture.repository, 42, initialPage = 1, onReply = { _, _ -> }) } }
                fun action(label: String): SemanticsNodeInteraction {
                    compose.waitUntil(5000) { compose.onAllNodesWithContentDescription(label).fetchSemanticsNodes().isNotEmpty() }
                    return compose.onNodeWithContentDescription(label)
                }
                action("Ưng, 9, chưa thả").performClick()
                action("Ưng, 10, đã thả").performClick()
                action("Ưng, 9, chưa thả").assertHeightIsAtLeast(48.dp).performClick()
                action("Ưng, 10, đã thả").assertHeightIsAtLeast(48.dp).performClick()
                compose.waitUntil(5000) { fixture.requests.count { it == react } == 4 }
                action("Ưng, 10, đã thả").assertIsEnabled()
                val bookmark = action("Lưu bài")
                controlled {
                    val bounds = bookmark.getUnclippedBoundsInRoot()
                    bookmark.performClick()
                    compose.waitUntil(5000) {
                        compose.mainClock.advanceTimeByFrame()
                        compose.onAllNodesWithContentDescription("Bỏ lưu").fetchSemanticsNodes().isNotEmpty()
                    }
                    val saved = compose.onNodeWithContentDescription("Bỏ lưu")
                    fun iconHeight(): Int {
                        val frame = saved.captureToImage().toPixelMap()
                        val x = frame.width / 2
                        val background = frame[0,0]
                        return (0 until frame.height).count { y ->
                            kotlin.math.abs(frame[x,y].green - background.green) > .25f
                        }
                    }
                    compose.mainClock.advanceTimeBy(80)
                    val pulse = iconHeight()
                    assertEquals(bounds, saved.getUnclippedBoundsInRoot())
                    compose.mainClock.advanceTimeBy(600)
                    val settled = iconHeight()
                    assertTrue("Bookmark pulse $pulse, settled $settled", settled in 1 until pulse)
                }
                action("Bỏ lưu").performClick()
                compose.waitUntil(5000) { fixture.requests.count { it == save } == 2 }
                action("Bỏ lưu").assertIsNotEnabled()
                assertEquals(4, fixture.requests.count { it == react })
                assertEquals(2, fixture.requests.count { it == save })
            }
        } finally { db.close() }
    }
}
