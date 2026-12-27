/** Compose root navigation and system back-stack coverage. */
package vn.tuivoz.app

import androidx.compose.ui.test.*
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import android.accessibilityservice.AccessibilityServiceInfo
import android.os.SystemClock
import android.view.MotionEvent
import android.view.InputDevice
import android.view.accessibility.AccessibilityWindowInfo
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import org.junit.Assert.*
import vn.tuivoz.app.data.alerts.ForegroundUpdateMonitor
import vn.tuivoz.app.data.preferences.BackupDocument
import vn.tuivoz.app.data.preferences.DisplayPreferences
import vn.tuivoz.app.data.preferences.PrivateBackup
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.CountDownLatch
import vn.tuivoz.app.ui.screens.LocalReaderNavigation
import vn.tuivoz.app.ui.screens.ReaderNavigation
import vn.tuivoz.app.ui.screens.rememberReaderNavigation
import vn.tuivoz.app.ui.screens.ThreadDetailScreen
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.graphics.toArgb
import vn.tuivoz.app.ui.forumTopInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import vn.tuivoz.app.ui.navigation.AdaptiveDestination
import vn.tuivoz.app.ui.theme.TuiVozTheme
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import vn.tuivoz.app.data.api.PostEntry
import vn.tuivoz.app.ui.screens.ForumPosition
import vn.tuivoz.app.ui.screens.ProfileScreen
import vn.tuivoz.app.ui.screens.ThreadPostList
import vn.tuivoz.app.ui.screens.ThreadPager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.key
import vn.tuivoz.app.ui.components.CollapsibleForumHeader
import vn.tuivoz.app.ui.components.ThreadFloatingSkip
import vn.tuivoz.app.ui.components.SkipVisibility
import vn.tuivoz.app.ui.components.rememberSkipPosition
import vn.tuivoz.app.ui.components.ForumBarSlot
import vn.tuivoz.app.ui.components.PostContent
import vn.tuivoz.app.ui.screens.ReaderPostSkips
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import vn.tuivoz.app.ui.components.ForumTopBar
import vn.tuivoz.app.ui.components.rememberForumHeader
import vn.tuivoz.app.ui.components.observeForumScroll
import vn.tuivoz.app.ui.components.observeHeaderFocus
import java.io.ByteArrayInputStream
import vn.tuivoz.app.ui.TuiVozApp

class AdaptiveNavigationTest {
    @get:Rule val compose = createComposeRule()

    @Test fun readerStripSkipsTallCommentAndOpensLastPage() {
        val requests = mutableListOf<Int>()
        val posts = (1L..4L).map { PostEntry(it, "author", "Post $it") }
        val loading = mutableStateOf(false)
        lateinit var state: androidx.compose.foundation.lazy.LazyListState
        lateinit var scope: kotlinx.coroutines.CoroutineScope
        compose.setContent {
            state = rememberLazyListState()
            scope = androidx.compose.runtime.rememberCoroutineScope()
            val header = rememberForumHeader()
            Column {
                Box(Modifier.height(180.dp).fillMaxWidth()) {
                    ThreadPostList(state, posts) { Text(it.message, Modifier.height(if (it.id == 4L) 60.dp else 700.dp)) }
                    val skips = remember(state) {
                        ReaderPostSkips(state, posts.size, scope, headerCount = 0,
                            blocked = { loading.value }, onMove = {})
                    }
                    ThreadFloatingSkip(threadKey = 1L, header = header, skips = skips)
                }
                ThreadPager(2, 474, loading.value, onPage = { requests.add(it) })
            }
        }
        compose.runOnIdle { scope.launch { state.scrollToItem(0, 350) } }
        val skip = compose.onNodeWithContentDescription("Bài tiếp theo")
        compose.waitUntil(5000) { compose.onAllNodesWithContentDescription("Bài tiếp theo").fetchSemanticsNodes().isNotEmpty() }
        skip.assertIsEnabled().performTouchInput { click() }
        compose.onNodeWithText("Post 2").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(1, state.firstVisibleItemIndex)
            assertEquals(0, state.firstVisibleItemScrollOffset)
            assertTrue(requests.isEmpty())
            loading.value = true
        }
        compose.waitUntil(5000) { compose.onAllNodesWithContentDescription("Bài tiếp theo").fetchSemanticsNodes().isEmpty() }
        compose.runOnIdle { loading.value = false }
        compose.waitUntil(5000) { compose.onAllNodesWithContentDescription("Bài tiếp theo").fetchSemanticsNodes().isNotEmpty() }
        skip.performTouchInput { longClick() }
        compose.runOnIdle { assertEquals(0, state.firstVisibleItemIndex) }
        skip.performClick()
        skip.performClick()
        skip.performClick()
        compose.onNodeWithText("Post 4").assertIsDisplayed()
        skip.assertDoesNotExist()
        val reverse = compose.onNodeWithContentDescription("Nhấn giữ để về bài trước")
        reverse.assert(!hasClickAction()).performTouchInput { click() }
        compose.onNodeWithText("Post 4").assertIsDisplayed()
        reverse.performTouchInput { longClick() }
        compose.runOnIdle { assertEquals(1, state.firstVisibleItemIndex); assertTrue(requests.isEmpty()) }
        compose.onNodeWithContentDescription("Đến trang, Trang 2 trên 474").performClick()
        compose.onNodeWithContentDescription("Trang cuối").performClick()
        compose.runOnIdle { assertEquals(listOf(474), requests) }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun readerStripKeepsSkipOutsideThePickerInNarrowPanes() {
        // A previous Tab key can leave Android in keyboard navigation mode. In that mode
        // the first picker focuses its editor and starts an IME transition as we dismiss it.
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.setInTouchMode(true)
        val width = mutableIntStateOf(200)
        val pages = mutableListOf<Int>()
        var replies = 0
        compose.setContent {
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Rtl,
                androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(
                    androidx.compose.ui.platform.LocalDensity.current.density, fontScale = 1.7f
                )
            ) {
                Box(Modifier.requiredWidth(width.intValue.dp).height(320.dp)) {
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            val state = rememberLazyListState()
                            val scope = androidx.compose.runtime.rememberCoroutineScope()
                            val header = rememberForumHeader()
                            LazyColumn(Modifier.fillMaxSize(), state = state) {
                                items(3) { Text("Post $it", Modifier.height(120.dp).fillMaxWidth()) }
                            }
                            val skips = remember(state) {
                                ReaderPostSkips(state, 3, scope, headerCount = 0, blocked = { false }, onMove = {})
                            }
                            ThreadFloatingSkip(threadKey = 2L, header = header, skips = skips)
                        }
                        ThreadPager(473, 474, false, onPage = { pages.add(it) }, onReply = { replies++ })
                    }
                }
            }
        }
        val skip = compose.onNodeWithContentDescription("Bài tiếp theo")
        val picker = compose.onNodeWithContentDescription("Đến trang, Trang 473 trên 474")
        val reply = compose.onNodeWithContentDescription("Trả lời chủ đề")
        fun targetSize(node: SemanticsNodeInteraction) = node.getUnclippedBoundsInRoot().let {
            (it.right - it.left) to (it.bottom - it.top)
        }
        val (skipWidth, skipHeight) = targetSize(skip)
        val controlSize = with(compose.density) { 52.dp.roundToPx().toDp().value }
        assertEquals(controlSize, skipWidth.value, 0.01f)
        assertEquals(controlSize, skipHeight.value, 0.01f)
        skip.assertIsDisplayed().assertIsEnabled()
        reply.assertIsDisplayed()
        compose.onNodeWithContentDescription("Trang sau").assertDoesNotExist()
        assertTrue(skip.getUnclippedBoundsInRoot().bottom <= picker.getUnclippedBoundsInRoot().top)
        picker.performClick()
        val field = compose.onNode(hasSetTextAction() and hasText("Trang 1–474"))
        field.assertIsNotFocused()
        compose.onNodeWithContentDescription("Trang sau").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(listOf(474), pages); width.intValue = 120 }
        reply.assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, replies); width.intValue = 80 }
        skip.assertIsDisplayed()
        val (narrowWidth, narrowHeight) = targetSize(skip)
        assertEquals(controlSize, narrowWidth.value, 0.01f)
        assertEquals(controlSize, narrowHeight.value, 0.01f)
        assertTrue(skip.getUnclippedBoundsInRoot().bottom <= picker.getUnclippedBoundsInRoot().top)
        picker.performClick()
        compose.onNodeWithContentDescription("Trang đầu").assertIsDisplayed()
        // The second picker owns a new dialog window. It can be drawn before it has input focus.
        val dialog = (field.fetchSemanticsNode().root as ViewRootForTest).view
        compose.waitUntil("Page picker has window focus", 5_000) { compose.runOnIdle { dialog.hasWindowFocus() } }
        val automation = instrumentation.uiAutomation
        val info = automation.serviceInfo
        val flagsBefore = info.flags
        fun keyboardVisible() = automation.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        fun pressBack() {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand("input keyevent KEYCODE_BACK"))
                .use { it.readBytes() }
        }
        try {
            // On a fresh emulator the IME can take several seconds to draw after the show request.
            automation.serviceInfo = info.apply { flags = flagsBefore or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
            field.assertIsDisplayed().assertIsNotFocused().performTouchInput { click() }.assertIsFocused()
            compose.waitUntil("Page entry keyboard opens", 15_000) { keyboardVisible() }
            pressBack()
            compose.waitUntil("First Back hides the keyboard", 5_000) { !keyboardVisible() }
            compose.onNodeWithContentDescription("Trang đầu").assertIsDisplayed()
        } finally {
            automation.serviceInfo = info.apply { flags = flagsBefore }
        }
        pressBack()
        compose.waitUntil("Second Back closes the page picker", 3_000) {
            compose.onAllNodesWithContentDescription("Trang đầu").fetchSemanticsNodes().isEmpty()
        }
    }

    @Test fun arrowPositionPersistsAcrossThreadsAndServers() {
        val reader = mutableStateOf("first-server/thread/8")
        lateinit var position: vn.tuivoz.app.ui.components.SkipPosition
        compose.setContent {
            androidx.compose.runtime.key(reader.value) { position = rememberSkipPosition("skip_position_test") }
        }
        val prefs = InstrumentationRegistry.getInstrumentation().targetContext
            .getSharedPreferences("skip_position_test", android.content.Context.MODE_PRIVATE)
        try {
            val previous = compose.runOnIdle { position }
            compose.runOnIdle { position.finishDrag(.37f, .65f); reader.value = "second-server/thread/9" }
            assertEquals(.37f, prefs.getFloat("x", -1f))
            assertEquals(.65f, prefs.getFloat("y", -1f))
            compose.runOnIdle {
                assertNotSame(previous, position)
                assertEquals(.37f, position.x)
                assertEquals(.65f, position.y)
                position.finishDrag(.12f, .43f)
                reader.value = "first-server/thread/8"
            }
            compose.runOnIdle { assertEquals(.12f, position.x); assertEquals(.43f, position.y) }
        } finally {
            prefs.edit().clear().apply()
        }
    }

    @Test fun readerReservesSixtyDpAtEndWithLongTotalsAndRtl() {
        val scale = mutableStateOf(1f)
        val last = mutableIntStateOf(Int.MAX_VALUE)
        compose.setContent {
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Rtl,
                androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(
                    androidx.compose.ui.platform.LocalDensity.current.density, scale.value)
            ) {
                TuiVozTheme {
                    val state = rememberLazyListState()
                    val header = rememberForumHeader()
                    Box(Modifier.requiredWidth(336.dp).height(360.dp)) {
                        LazyColumn(Modifier.fillMaxSize(), state = state,
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 84.dp)) {
                            items(30) { Text("Post $it", Modifier.height(100.dp)) }
                        }
                        ForumBarSlot(header, bottom = true, readerReveal = 1f,
                            modifier = Modifier.align(androidx.compose.ui.Alignment.BottomCenter)) {
                            ThreadPager(last.intValue - 1, last.intValue, false, onPage = {}, onReply = {}, onMenu = {})
                        }
                    }
                }
            }
        }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(29)
        for (fontScale in listOf(1f, 2f)) {
            compose.runOnIdle { scale.value = fontScale; if (fontScale > 1f) last.intValue = 4 }
            val picker = compose.onNode(hasContentDescription("Đến trang,", substring = true))
                .assertWidthIsEqualTo(48.dp).getUnclippedBoundsInRoot()
            val expectedTop = with(compose.density) { (360.dp.roundToPx() - 48.dp.roundToPx() - 12.dp.roundToPx()).toDp() }
            assertEquals(expectedTop.value, picker.top.value, .01f)
            assertTrue(compose.onNodeWithText("Post 29").getUnclippedBoundsInRoot().bottom < picker.top)
            assertTrue(compose.onNodeWithContentDescription("Trang trước").getUnclippedBoundsInRoot().left >= picker.right)
            assertTrue(compose.onNodeWithContentDescription("Trang sau").getUnclippedBoundsInRoot().right <= picker.left)
        }
    }

    @Test fun compactReaderFitsActionsAndArrowsInOneRow() {
        val width = mutableIntStateOf(320)
        val taps = mutableListOf<Int>()
        compose.setContent {
            TuiVozTheme {
                Box(Modifier.requiredWidth(width.intValue.dp)) {
                    ThreadPager(2, 4, false, onPage = { taps.add(it) },
                        onReply = { taps.add(5) }, onMenu = { taps.add(6) })
                }
            }
        }
        for (pane in listOf(320, 80, 120, 144, 200, 255, 256, 335, 336, 375)) {
            compose.runOnIdle { width.intValue = pane }
            val picker = compose.onNode(hasContentDescription("Đến trang,", substring = true))
            picker.assertHeightIsEqualTo(48.dp).assertWidthIsAtLeast(48.dp)
            compose.onAllNodesWithText("2 / 4").assertCountEquals(if (pane >= 336) 1 else 0)
            for ((label, minimum) in listOf("Thao tác chủ đề" to 96, "Trả lời chủ đề" to 144,
                "Trang trước" to 256, "Trang sau" to 256)) {
                val action = compose.onNodeWithContentDescription(label)
                if (pane < minimum) action.assertDoesNotExist() else {
                    action.assertWidthIsEqualTo(48.dp).assertHeightIsEqualTo(48.dp)
                    assertEquals(picker.getUnclippedBoundsInRoot().top, action.getUnclippedBoundsInRoot().top)
                    if (pane == 320) action.performClick()
                }
            }
        }
        compose.runOnIdle { assertEquals(listOf(6, 5, 1, 3), taps) }
    }

    @Test fun readerPagerNeedsOneWholeTarget() {
        lateinit var header: vn.tuivoz.app.ui.components.ForumHeaderState
        val pages = mutableListOf<Int>()
        compose.setContent {
            TuiVozTheme {
                header = rememberForumHeader()
                ForumBarSlot(header, bottom = true, readerReveal = 0f) {
                    ThreadPager(1, 2, false, onPage = { pages.add(it) })
                }
            }
        }
        fun scroll(y: Float) = compose.runOnIdle {
            header.expandedHeight = 100
            header.connection { true }.onPreScroll(Offset(0f, y), NestedScrollSource.UserInput)
        }
        scroll(-35f)
        compose.onNodeWithContentDescription("Trang sau").assertDoesNotExist()
        scroll(20f)
        compose.onNodeWithContentDescription("Trang sau").performTouchInput { click() }
        compose.runOnIdle { assertEquals(listOf(2), pages) }
    }

    @Test fun floatingSkipDragsFreelyClampsRtlAndPassesThroughWhenHidden() {
        val prefs = InstrumentationRegistry.getInstrumentation().targetContext
            .getSharedPreferences("skip_drag_test", android.content.Context.MODE_PRIVATE)
        prefs.edit().clear().apply()
        val visibility = SkipVisibility(48f)
        fun scroll(y: Float, source: NestedScrollSource = NestedScrollSource.UserInput) {
            compose.runOnIdle { visibility.onPostScroll(Offset(0f, y), Offset.Zero, source) }
        }
        val moves = mutableListOf<Int>()
        val direction = mutableStateOf(androidx.compose.ui.unit.LayoutDirection.Ltr)
        val stageWidth = mutableIntStateOf(320)
        val stageHeight = mutableIntStateOf(400)
        val loaded = mutableStateOf(true)
        val restoration = StateRestorationTester(compose)
        val underlayClicks = AtomicInteger()
        val underlayX = mutableIntStateOf(0)
        val underlayY = mutableIntStateOf(0)
        val underlayVisible = mutableStateOf(false)
        lateinit var listState: androidx.compose.foundation.lazy.LazyListState
        lateinit var header: vn.tuivoz.app.ui.components.ForumHeaderState
        restoration.setContent {
            TuiVozTheme {
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.ui.platform.LocalLayoutDirection provides direction.value
                ) {
                    Box(Modifier.size(stageWidth.intValue.dp, stageHeight.intValue.dp).testTag("stage")) {
                        listState = rememberLazyListState()
                        val scope = androidx.compose.runtime.rememberCoroutineScope()
                        header = rememberForumHeader()
                        LazyColumn(Modifier.fillMaxSize(), state = listState) {
                            items(20) { Text("Post $it", Modifier.height(100.dp).fillMaxWidth()) }
                        }
                        val skips = remember(listState) {
                            ReaderPostSkips(listState, 20, scope, headerCount = 0,
                                blocked = { false }, onMove = { moves.add(it) })
                        }
                        if (underlayVisible.value) Box(Modifier.fillMaxSize()) {
                            Box(Modifier.align(Alignment.TopEnd).absoluteOffset { IntOffset(underlayX.intValue, underlayY.intValue) }.size(52.dp)
                                .clickable { underlayClicks.incrementAndGet() }.testTag("underlay-target"))
                        }
                        val position = rememberSkipPosition("skip_drag_test")
                        if (loaded.value) ThreadFloatingSkip(threadKey = 7L, header = header, skips = skips,
                            shown = visibility.shown, position = position)
                    }
                }
            }
        }
        val stage = compose.onNodeWithTag("stage")
        val skip = compose.onNodeWithContentDescription("Bài tiếp theo")
        fun px(node: SemanticsNodeInteraction) = node.fetchSemanticsNode().boundsInRoot
        val margin = with(compose.density) { 12.dp.toPx() }
        val tolerance = with(compose.density) { 2.dp.toPx() }
        val dx = with(compose.density) { 180.dp.toPx() }
        val dy = with(compose.density) { 40.dp.toPx() }
        val box = px(stage)
        val initial = px(skip)
        assertEquals(margin, box.right - initial.right, tolerance)
        assertEquals(margin, box.bottom - initial.bottom, tolerance)

        skip.performTouchInput {
            down(center)
            moveBy(Offset(-dx / 2f, -dy / 2f), delayMillis = 60)
            moveBy(Offset(-dx / 2f, -dy / 2f), delayMillis = 120)
            up()
        }
        compose.waitForIdle()
        val afterDrag = px(skip)
        assertTrue(afterDrag.left > box.left + margin + tolerance && afterDrag.right < initial.right - tolerance)
        assertTrue("Vertical drag should move the control up", afterDrag.top < initial.top - 4.dp.value)
        assertTrue("Dragging must not fire click", moves.isEmpty())
        assertEquals(0, listState.firstVisibleItemIndex)
        assertEquals(0, listState.firstVisibleItemScrollOffset)

        compose.runOnIdle { loaded.value = false }
        skip.assertDoesNotExist()
        restoration.emulateSavedInstanceStateRestore()
        compose.runOnIdle { loaded.value = true }
        assertEquals("Remember both coordinates even when restored during loading", afterDrag, px(skip))
        compose.runOnIdle {
            underlayX.intValue = (afterDrag.right - box.right).roundToInt()
            underlayY.intValue = (afterDrag.top - box.top).roundToInt()
            underlayVisible.value = true
        }
        assertEquals(afterDrag, px(compose.onNodeWithTag("underlay-target")))
        val bufferTap = with(compose.density) { 4.dp.toPx() }
        compose.runOnIdle { underlayX.intValue += with(compose.density) { 20.dp.roundToPx() } }
        stage.performTouchInput { click(Offset(afterDrag.right - box.left + bufferTap, afterDrag.center.y - box.top)) }
        assertEquals(0, underlayClicks.get())
        assertTrue(moves.isEmpty())
        stage.performTouchInput { click(Offset(afterDrag.right - box.left + 3 * bufferTap, afterDrag.center.y - box.top)) }
        assertEquals(1, underlayClicks.getAndSet(0))
        assertEquals(afterDrag, px(skip))
        compose.runOnIdle { underlayVisible.value = false }
        assertEquals(afterDrag, px(skip))
        compose.runOnIdle { stageHeight.intValue = 250 }
        compose.waitForIdle()
        val boxShort = px(stage)
        val clamped = px(skip)
        fun relativeY(area: androidx.compose.ui.geometry.Rect, button: androidx.compose.ui.geometry.Rect) =
            (button.top - area.top - margin) / (area.height - button.height - 2 * margin)
        assertEquals(relativeY(box, afterDrag), relativeY(boxShort, clamped), .01f)

        compose.runOnIdle { direction.value = androidx.compose.ui.unit.LayoutDirection.Rtl }
        compose.waitForIdle()
        val boxRtl = px(stage)
        val rtlEnd = px(skip)
        assertEquals(clamped.left - boxShort.left, boxRtl.right - rtlEnd.right, tolerance)
        skip.performTouchInput {
            down(center)
            moveBy(Offset(-dx / 2f, 0f), delayMillis = 60)
            moveBy(Offset(-dx / 2f, 0f), delayMillis = 120)
            up()
        }
        compose.waitForIdle()
        val rtlStart = px(skip)
        assertEquals(margin, rtlStart.left - boxRtl.left, tolerance)
        assertTrue(moves.isEmpty())

        val corner = skip.captureToImage().toPixelMap()[2, 2]
        skip.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(150)
        assertEquals(corner, skip.captureToImage().toPixelMap()[2, 2])
        skip.performTouchInput { cancel() }
        val hiddenCenter = Offset(rtlStart.center.x, rtlStart.center.y)
        val targetRadius = with(compose.density) { 26.dp.toPx() }
        compose.runOnIdle {
            underlayX.intValue = (hiddenCenter.x - targetRadius).roundToInt()
            underlayY.intValue = (hiddenCenter.y - targetRadius).roundToInt()
            underlayVisible.value = true
            header.expandedHeight = 100
            header.connection { true }.onPreScroll(Offset(0f, -50f), NestedScrollSource.UserInput)
        }
        compose.waitForIdle()
        scroll(-60f, NestedScrollSource.SideEffect)
        skip.assertIsDisplayed()
        scroll(-39f)
        scroll(4f)
        scroll(-47f)
        skip.assertIsDisplayed()
        scroll(-1f)
        skip.assertDoesNotExist()
        assertTrue("The fully hidden skip must not expose an accessibility node", compose.onAllNodesWithContentDescription("Bài tiếp theo").fetchSemanticsNodes().isEmpty())
        val underlay = compose.onNodeWithTag("underlay-target")
        underlay.assertIsDisplayed()
        val underlayBounds = px(underlay)
        assertTrue("The former control center must be inside the underlying target: point=$hiddenCenter bounds=$underlayBounds", underlayBounds.contains(hiddenCenter))
        val rootBounds = px(compose.onRoot())
        compose.onRoot().performTouchInput {
            click(Offset(hiddenCenter.x - rootBounds.left, hiddenCenter.y - rootBounds.top))
        }
        compose.waitForIdle()
        assertEquals("Tap at the hidden control position must reach the target underneath\n${underlay.printToString()}", 1, underlayClicks.get())
        assertTrue(moves.isEmpty())
        compose.runOnIdle { underlayVisible.value = false }
        scroll(47f)
        skip.assertDoesNotExist()
        scroll(1f)
        compose.waitForIdle()
        skip.assertIsDisplayed()
        assertEquals("The drag position must survive hiding and revealing", rtlStart.top, px(skip).top, tolerance)
        skip.performClick()
        compose.waitUntil(5000) { moves.isNotEmpty() }
        assertEquals(1, moves.first())
        prefs.edit().clear().apply()
    }

    @Test fun draggedSkipStaysFixedWhenReaderChromeAndPostsMove() {
        val prefs = InstrumentationRegistry.getInstrumentation().targetContext
            .getSharedPreferences("thread_skip_positions", android.content.Context.MODE_PRIVATE)
        val saved = prefs.all
        val posts = (1..40).joinToString(",") {
            """{"post_id":$it,"position":${it - 1},"username":"An","message":"Post $it"}"""
        }
        ForumReadFixture { path ->
            if (path.startsWith("/api/v1/threads/91")) 200 to
                """{"thread":{"thread_id":91,"title":"Stable reader","Forum":{"title":"Forum 91"}},
                    "posts":[$posts],"pagination":{"last_page":3}}"""
            else 200 to "{}"
        }.use { fixture ->
            try {
                prefs.edit().remove("x").remove("y").apply()
                compose.setContent {
                    TuiVozTheme(DisplayPreferences(autoHideTopBar = true)) {
                        Box(Modifier.size(320.dp, 420.dp)) {
                            vn.tuivoz.app.ui.screens.ThreadDetailScreen(fixture.repository, 91L, initialPage = 1, onReply = { _, _ -> })
                        }
                    }
                }
                val skip = compose.onNodeWithContentDescription("Bài tiếp theo")
                val list = compose.onNode(hasScrollToIndexAction())
                val pager = compose.onNodeWithContentDescription("Trang sau")
                val heading = compose.onNodeWithText("Forum 91")
                compose.waitUntil(10000) { skip.isDisplayed() }
                pager.assertIsDisplayed()
                heading.assertIsDisplayed()
                val dy = with(compose.density) { 150.dp.toPx() }
                skip.performTouchInput {
                    down(center)
                    moveBy(Offset(0f, -dy / 2), delayMillis = 60)
                    moveBy(Offset(0f, -dy / 2), delayMillis = 120)
                    up()
                }
                val fixed = skip.fetchSemanticsNode().boundsInWindow
                assertTrue(prefs.getFloat("y", 1f) in 0.3f..0.7f)
                // Collapse the header while keeping list travel below the arrow's 48 dp threshold.
                val shortDrag = with(compose.density) { 80.dp.toPx() }
                list.performTouchInput {
                    swipe(center, center - Offset(0f, shortDrag), durationMillis = 500)
                }
                heading.assertDoesNotExist()
                pager.assertDoesNotExist()
                assertEquals(fixed, skip.fetchSemanticsNode().boundsInWindow)
                list.performScrollToIndex(12)
                assertEquals(fixed, skip.fetchSemanticsNode().boundsInWindow)
                val expand = list.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsActions.CustomActions]
                    .single { it.label == "Hiện thanh tiêu đề" }
                compose.runOnIdle { assertTrue(expand.action()) }
                heading.assertIsDisplayed()
                pager.assertIsDisplayed()
                assertEquals(fixed, skip.fetchSemanticsNode().boundsInWindow)
            } finally {
                val edit = prefs.edit()
                for (key in listOf("x", "y")) {
                    val value = saved[key] as? Float
                    if (value == null) edit.remove(key) else edit.putFloat(key, value)
                }
                edit.apply()
            }
        }
    }

    @Test fun floatingSkipVisibilityFollowsRealNestedScrollDirection() {
        val visibility = SkipVisibility(with(compose.density) { 48.dp.toPx() })
        compose.setContent {
            TuiVozTheme {
                val state = rememberLazyListState(initialFirstVisibleItemIndex = 15)
                LazyColumn(Modifier.size(320.dp, 420.dp).nestedScroll(visibility), state = state) {
                    items(40) { Text("Nested post $it", Modifier.fillMaxWidth().height(90.dp)) }
                }
            }
        }
        compose.waitUntil(5000) { compose.onAllNodesWithText("Nested post 15").fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasScrollToIndexAction()).performTouchInput { swipeUp(durationMillis = 400) }
        compose.waitUntil(5000) { !visibility.shown }
        compose.onNode(hasScrollToIndexAction()).performTouchInput { swipeDown(durationMillis = 400) }
        compose.waitUntil(5000) { visibility.shown }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun readerHeaderReclaimsItsHeightAndReappearsMidList() {
        val pinned = androidx.compose.runtime.mutableStateOf(false)
        val motion = androidx.compose.runtime.mutableStateOf("standard")
        val posts = (1L..12L).map { PostEntry(it, "author", "Post $it") }
        var barHeight = 0
        compose.setContent {
            TuiVozTheme(DisplayPreferences(motion = motion.value)) {
                val state = rememberLazyListState()
                val header = rememberForumHeader(pinned = pinned.value)
                Column(Modifier.size(320.dp, 340.dp).observeHeaderFocus(header)) {
                     Box(Modifier.onGloballyPositioned { barHeight = it.size.height }) {
                         CollapsibleForumHeader(header) { ForumTopBar("Chủ đề mẫu", onUp = {}) }
                     }
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        ThreadPostList(state, posts, Modifier.observeForumScroll(header, state)) {
                            Text(it.message, Modifier.height(220.dp).fillMaxWidth())
                        }
                    }
                    ThreadPager(1, 2, false, onPage = {}, onReply = {})
                }
            }
        }
        val list = compose.onNode(hasScrollToIndexAction())
        val title = compose.onNodeWithText("Chủ đề mẫu")
        fun viewportHeight() = list.getUnclippedBoundsInRoot().let { it.bottom - it.top }
        val viewport = viewportHeight()
        title.assertIsDisplayed()
        // Start mid-list on stable, tall rows. Hold contact while advancing the frame clock
        // so any chrome movement after the accepted drag can be measured independently.
        list.performScrollToIndex(3)
        val anchor = compose.onNodeWithText("Post 4")
        fun geometry() = Triple(
            barHeight,
            anchor.getUnclippedBoundsInRoot().top,
            list.getUnclippedBoundsInRoot().top
        )
        val expanded = geometry()
        val delta = with(compose.density) { 45.dp.toPx() }
        compose.mainClock.autoAdvance = false
        try {
            list.performTouchInput {
                down(center)
                moveTo(center.copy(y = center.y - delta), delayMillis = 120)
            }
            compose.mainClock.advanceTimeByFrame()
            val dragging = geometry()
            compose.mainClock.advanceTimeBy(300)
            val paused = geometry()
            android.util.Log.i("ChromeGeometry", "expanded=$expanded dragging=$dragging paused=$paused")
            assertTrue("Anchor drifted while held: $dragging -> $paused",
                kotlin.math.abs((paused.second - dragging.second).value) <= 1f)
            assertEquals("Only the title slot should consume the partial drag", dragging.third, dragging.second)
            list.performTouchInput { moveBy(androidx.compose.ui.geometry.Offset(0f, -delta), delayMillis = 120) }
            compose.mainClock.advanceTimeByFrame()
            val crossed = geometry()
            assertEquals(0, crossed.first)
            assertEquals(45f, (paused.second - crossed.second).value, 1f)
            list.performTouchInput { moveBy(androidx.compose.ui.geometry.Offset(0f, delta), delayMillis = 120) }
            compose.mainClock.advanceTimeByFrame()
            val reversed = geometry()
            assertEquals(45f, (reversed.second - crossed.second).value, 1f)
            android.util.Log.i("ChromeGeometry", "crossed=$crossed reversed=$reversed")
        } finally {
            list.performTouchInput { up() }
            compose.mainClock.autoAdvance = true
        }
        list.performTouchInput { swipeUp(durationMillis = 500) }
        title.assertDoesNotExist()
        assertEquals(56.dp, viewportHeight() - viewport)
        compose.onNodeWithContentDescription("Trang sau").assertIsDisplayed().assertIsEnabled()
        val reveal = with(compose.density) { 80.dp.toPx() }
        list.performTouchInput { swipe(start = center, end = center.copy(y = center.y + reveal), durationMillis = 500) }
        title.assertIsDisplayed()
        list.performTouchInput { swipeUp(durationMillis = 500) }
        title.assertDoesNotExist()
        // Dispatch through Android so Tab changes input mode even when no Compose node owns focus.
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        android.os.ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand("input keyevent KEYCODE_TAB"))
            .use { it.readBytes() }
        compose.waitUntil(3000) { title.isDisplayed() }
        title.assertIsDisplayed()
        compose.runOnIdle { pinned.value = true }
        list.performTouchInput { swipeUp(durationMillis = 500) }
        title.assertIsDisplayed()
        compose.runOnIdle { pinned.value = false; motion.value = "off" }
        list.performTouchInput { swipeUp(durationMillis = 120) }
        title.assertDoesNotExist()
        assertEquals(56.dp, viewportHeight() - viewport)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun partialReaderHeaderAndListPositionRestoreAgainstTheNewMeasuredHeight() {
        val restoration = androidx.compose.ui.test.junit4.StateRestorationTester(compose)
        val height = mutableIntStateOf(56)
        var fraction = 0f
        lateinit var state: androidx.compose.foundation.lazy.LazyListState
        restoration.setContent {
            val header = rememberForumHeader("reader", 7L, 3)
            val density = androidx.compose.ui.platform.LocalDensity.current
            state = rememberLazyListState(initialFirstVisibleItemIndex = 3, initialFirstVisibleItemScrollOffset = 15)
            Column(Modifier.height(320.dp)) {
                Box(Modifier.onGloballyPositioned { coordinates ->
                    fraction = 1f - with(density) { coordinates.size.height.toDp().value } / height.intValue
                }) {
                    CollapsibleForumHeader(header) { Text("Tiêu đề", Modifier.height(height.intValue.dp)) }
                }
                ThreadPostList(state, (1L..20).map { PostEntry(it, "", "Bài $it") },
                    Modifier.observeForumScroll(header, state)) { Text(it.message, Modifier.height(120.dp)) }
            }
        }
        compose.onNode(hasScrollToIndexAction()).performTouchInput {
            down(center); moveBy(androidx.compose.ui.geometry.Offset(0f, -32.dp.toPx()), delayMillis = 400)
            advanceEventTime(400)
            up()
        }
        val before = compose.runOnIdle {
            assertTrue(fraction in 0.15f..0.65f)
            Triple(fraction, state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset)
        }
        compose.runOnIdle { height.intValue = 84 }
        restoration.emulateSavedInstanceStateRestore()
        compose.runOnIdle {
            assertEquals(before.first, fraction, 0.02f)
            assertEquals(before.second, state.firstVisibleItemIndex)
            assertEquals(before.third, state.firstVisibleItemScrollOffset)
        }
    }

    @Test fun postDisplaysHeadingCodeAndTableWithoutExposingMarkup() {
        compose.setContent {
            TuiVozTheme {
                vn.tuivoz.app.ui.components.PostContent(
                    """[HEADING=2][B]Thông báo[/B][/HEADING][HR][CODE lang="kotlin"]val x = 1[/CODE][TABLE][TR][TH]Tên[/TH][TD]Lan[/TD][/TR][/TABLE]"""
                )
            }
        }
        listOf("Thông báo", "val x = 1", "Tên", "Lan").forEach { compose.onNodeWithText(it).assertIsDisplayed() }
        compose.onNodeWithText("[", substring = true).assertDoesNotExist()
    }

    @Test fun inlineMentionOpensOnlyTheReferencedMember() {
        var member: Long? = null
        compose.setContent {
            TuiVozTheme {
                androidx.compose.runtime.CompositionLocalProvider(
                    vn.tuivoz.app.ui.components.LocalOpenMember provides { member = it }
                ) {
                    vn.tuivoz.app.ui.components.PostContent("Hi [USER=123]@Thành viên[/USER] !")
                }
            }
        }
        compose.onNodeWithText("Hi @Thành viên !").assertIsDisplayed().performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(123L, member) }
    }

    @Test fun lastPageJumpsDirectlyAndDisablesAtEnd() {
        val page = mutableIntStateOf(2)
        compose.setContent { ThreadPager(page.intValue, 474, false, onPage = { page.intValue = it }) }
        compose.onNodeWithContentDescription("Đến trang, Trang 2 trên 474").performClick()
        // Set page text without focusing the field so the IME cannot move the picker
        // while its validation message is asserted.
        compose.onNodeWithText("Trang 1–474").performSemanticsAction(SemanticsActions.SetText) {
            it(AnnotatedString("475"))
        }
        compose.onNodeWithText("Mở").performClick()
        compose.onNodeWithText("Nhập số từ 1 đến 474.").assertIsDisplayed()
        compose.onNodeWithContentDescription("Trang cuối").performClick()
        compose.onNodeWithContentDescription("Đến trang, Trang 474 trên 474").assertIsDisplayed()
        compose.onNodeWithContentDescription("Trang sau").assertIsNotEnabled()
    }

    @Test fun nextPageDropsScrolledRowsWhileLoadingThenDisplaysShortLastPage() {
        val page = mutableIntStateOf(1)
        val ready = androidx.compose.runtime.mutableStateOf(false)
        val first = (1L..40L).map { PostEntry(it, "author", "Post $it") }
        compose.setContent {
            val rows = if (page.intValue == 1) first else if (ready.value) listOf(PostEntry(41, "author", "Last post")) else null
            val state = key(page.intValue) { rememberLazyListState() }
            Column {
                Box(Modifier.height(180.dp)) {
                    ThreadPostList(state, rows) { Text(it.message, Modifier.height(80.dp)) }
                }
                ThreadPager(page.intValue, 2, rows == null, onPage = { page.intValue = it })
            }
        }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(37)
        compose.onNodeWithText("Post 38").assertIsDisplayed()
        compose.onNodeWithContentDescription("Trang sau").performClick().assertIsNotEnabled()
        compose.onNodeWithText("Post 38").assertDoesNotExist()
        compose.runOnIdle { ready.value = true }
        compose.onNodeWithText("Last post").assertIsDisplayed()
        compose.onNodeWithContentDescription("Trang trước").performClick()
        compose.onNodeWithText("Post 1").assertIsDisplayed()
    }

    @Test fun restoredForumStartsAtVisiblePageWithLocalOffset() {
        val tester = StateRestorationTester(compose)
        lateinit var position: ForumPosition
        tester.setContent {
            position = rememberSaveable(saver = ForumPosition.Saver) { ForumPosition(2, 43, 12) }
        }
        compose.runOnIdle {
            position.record(0, 0)
            position.record(1, 20)
            position.record(2, 39)
        }
        tester.emulateSavedInstanceStateRestore()
        compose.runOnIdle {
            assertEquals(4, position.page)
            assertEquals(4, position.list.firstVisibleItemIndex)
            assertEquals(12, position.list.firstVisibleItemScrollOffset)
        }
    }

    @Test fun childRowsDoNotMoveTheFirstTopicPageBoundary() {
        val requestedIndex = mutableIntStateOf(0)
        lateinit var position: ForumPosition
        compose.setContent {
            position = remember(requestedIndex.intValue) { ForumPosition(1) }
            androidx.compose.runtime.SideEffect {
                position.record(0, 0, childCount = 2)
                position.record(1, 20, childCount = 2)
            }
            LazyColumn(Modifier.height(180.dp).testTag("forum-position-test"), state = position.list) {
                items((0 until 42).toList(), key = { it }) { index -> Text("Row $index", Modifier.height(24.dp)) }
            }
        }
        listOf(20 to (1 to 20), 21 to (1 to 21), 22 to (2 to 2)).forEach { (index, expected) ->
            compose.runOnIdle { requestedIndex.intValue = index }
            compose.waitForIdle()
            compose.onNodeWithTag("forum-position-test").performScrollToIndex(index)
            compose.runOnIdle {
                position.keepVisiblePage()
                assertEquals(expected.first, position.page)
                assertEquals(expected.second, position.list.firstVisibleItemIndex)
            }
        }
    }

    @Test fun postAnchorDoesNotOverrideManualScrollOnRestoration() {
        val tester = StateRestorationTester(compose)
        val rows = (1..40).joinToString { """{"post_id":$it,"username":"U$it","message":"Post $it"}""" }
        val restoring = CountDownLatch(1)
        val requested = CountDownLatch(1)
        val release = CountDownLatch(1)
        ForumReadFixture { path ->
            if (path == "/api/v1/threads/42?page=1") {
                if (restoring.count == 0L) {
                    requested.countDown()
                    check(release.await(10, TimeUnit.SECONDS))
                }
                200 to """{"thread":{"thread_id":42,"title":"Reader"},"posts":[$rows],"pagination":{"last_page":1}}"""
            } else 200 to "{}"
        }.use { fixture ->
            lateinit var nav: ReaderNavigation
            tester.setContent {
                nav = rememberReaderNavigation(0, 1)
                androidx.compose.runtime.CompositionLocalProvider(LocalReaderNavigation provides nav) {
                    TuiVozTheme { ThreadDetailScreen(fixture.repository, 42, initialPage = 1, selectedPost = 12L, onReply = { _, _ -> }) }
                }
            }
            compose.waitUntil(5000) { compose.onNodeWithText("Post 12").isDisplayed() }
            compose.onNode(hasScrollToIndexAction()).performScrollToIndex(26)
            compose.waitUntil(5000) { compose.runOnIdle { nav.history.current.key == 26L } }
            compose.onNodeWithText("Post 26").assertIsDisplayed()
            try {
                restoring.countDown()
                tester.emulateSavedInstanceStateRestore()
                assertTrue(requested.await(5, TimeUnit.SECONDS))
            } finally {
                release.countDown()
            }
            compose.waitUntil(5000) { compose.onNodeWithText("Post 26").isDisplayed() }
            compose.onNodeWithText("Post 12").assertDoesNotExist()
        }
    }

    @Test fun inlineStylesKeepWordsTogetherAndNestedSpoilerStaysHidden() {
        compose.setContent {
            TuiVozTheme {
                vn.tuivoz.app.ui.components.PostContent("Trước [b]đậm [i]nghiêng[/i][/b] sau[b][spoiler]Nội dung kín[/spoiler][/b]")
            }
        }
        compose.onNodeWithText("Trước đậm nghiêng sau").assertIsDisplayed()
        compose.onNodeWithText("Nội dung kín").assertDoesNotExist()
        compose.onNodeWithText("Hiện nội dung ẩn").performClick()
        compose.onNodeWithText("Nội dung kín").assertIsDisplayed()
    }

    @Test fun blockSpoilerKeepsItsBoundaryAndCollapseControlAroundNestedContent() {
        compose.setContent {
            TuiVozTheme {
                PostContent("[spoiler=Phần cuối]Outer [spoiler]Inner secret[/spoiler][/spoiler]After")
            }
        }
        val outer = compose.onNodeWithText("Spoiler: Phần cuối")
        val inner = compose.onNodeWithText("Spoiler")
        inner.assertDoesNotExist()
        val top = outer.assert(hasStateDescription("Đã thu gọn")).assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot().top
        outer.performClick()
        outer.assert(hasText("Ẩn nội dung")).assert(hasStateDescription("Đã mở rộng"))
        assertEquals(top, outer.getUnclippedBoundsInRoot().top)
        assertTrue(inner.getUnclippedBoundsInRoot().left > outer.getUnclippedBoundsInRoot().left)
        compose.onNodeWithText("Inner secret").assertDoesNotExist()
        inner.performClick()
        compose.onNodeWithText("Inner secret").assertIsDisplayed()
        inner.assert(hasText("Ẩn nội dung")).performClick()
        compose.onNodeWithText("Inner secret").assertDoesNotExist()
        compose.onNodeWithText("Outer", substring = true).assertIsDisplayed()
        outer.performClick()
        inner.assertDoesNotExist()
        compose.onNodeWithText("After").assertIsDisplayed()
    }

    @Test fun inlineSpoilerWithBlockContentUsesDisclosureEvenInLinkLabel() {
        compose.setContent {
            TuiVozTheme(DisplayPreferences(appearance = "dark", motion = "off")) {
                Column(Modifier.requiredWidth(320.dp)) {
                    PostContent("[url=https://example.org][ispoiler][code]Inner secret[/code][/ispoiler][/url]")
                }
            }
        }
        compose.onNodeWithText("Inner secret").assertDoesNotExist()
        compose.onNodeWithText("Mở liên kết").assertIsDisplayed()
        compose.onNodeWithText("Spoiler").assert(hasText("Hiện nội dung ẩn")).performClick()
        compose.onNodeWithText("Inner secret").assertIsDisplayed()
        compose.onNodeWithText("Ẩn nội dung").performClick()
        compose.onNodeWithText("Inner secret").assertDoesNotExist()
    }

    @Test fun spoilerHeaderAndOutlineStayVisibleInBothThemesAtLargeTextSize() {
        val appearance = mutableStateOf("light")
        var palette = vn.tuivoz.app.ui.theme.lightPalette
        compose.setContent {
            val density = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, 2f)
            ) {
                TuiVozTheme(DisplayPreferences(appearance = appearance.value, motion = "off")) {
                    palette = vn.tuivoz.app.ui.theme.LocalForumPalette.current
                    Box(Modifier.requiredWidth(320.dp).testTag("framed-post")) {
                        PostContent("[spoiler=Kết thúc câu chuyện]Nội dung[/spoiler]")
                    }
                }
            }
        }
        val header = compose.onNodeWithText("Spoiler: Kết thúc câu chuyện")
        for (theme in listOf("light", "dark")) {
            compose.runOnIdle { appearance.value = theme }
            // Invoke the accessible action so the touch ripple doesn't tint the sampled pixels.
            header.assertWidthIsEqualTo(320.dp).assert(hasText("Hiện nội dung ẩn"))
                .performSemanticsAction(SemanticsActions.OnClick)
            val body = compose.onNodeWithText("Nội dung").assertIsDisplayed().getUnclippedBoundsInRoot()
            val bounds = header.assert(hasText("Ẩn nội dung")).getUnclippedBoundsInRoot()
            assertTrue(body.top > bounds.bottom)
            val pixels = compose.onNodeWithTag("framed-post").captureToImage().toPixelMap()
            val y = with(compose.density) { ((body.top + body.bottom) / 2 - bounds.top).roundToPx() }
            assertEquals(palette.accent, pixels[0, y])
            assertEquals(palette.accent, pixels[pixels.width - 1, y])
            val headerY = with(compose.density) { ((bounds.bottom - bounds.top) / 2).roundToPx() }
            assertEquals(palette.selectedContainer, pixels[with(compose.density) { 6.dp.roundToPx() }, headerY])
            header.performSemanticsAction(SemanticsActions.OnClick)
        }
    }

    private fun tapInlineText(line: String, link: String, last: Boolean = false) {
        val node = compose.onNodeWithText(line).assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val offset = if (last) line.lastIndexOf(link) else line.indexOf(link)
        val linkPoint = layouts.single().getBoundingBox(offset).center
        node.performTouchInput { click(linkPoint) }
    }

    @Test fun inlineSpoilerCanBeRevealedAndHiddenWithoutLeavingItsTextRun() {
        var member = 0L
        compose.setContent {
            TuiVozTheme {
                androidx.compose.runtime.CompositionLocalProvider(
                    vn.tuivoz.app.ui.components.LocalOpenMember provides { member = it }
                ) {
                    PostContent("Trước [ispoiler][b]bí mật[/b] [user=42]Lan[/user][/ispoiler] sau")
                }
            }
        }
        val hidden = "Trước Spoiler · Hiện sau"
        val revealed = "Trước Spoiler · Ẩn bí mật @Lan sau"
        tapInlineText(hidden, "Spoiler")
        tapInlineText(revealed, "@Lan")
        compose.runOnIdle { assertEquals(42L, member) }
        tapInlineText(revealed, "Spoiler")
        compose.onNodeWithText(hidden).assertIsDisplayed()
    }

    @Test fun equalInlineSpoilersToggleIndependently() {
        compose.setContent {
            TuiVozTheme {
                PostContent("[ispoiler]A[/ispoiler] + [ispoiler]A[/ispoiler]")
            }
        }
        tapInlineText("Spoiler · Hiện + Spoiler · Hiện", "Spoiler", last = true)
        tapInlineText("Spoiler · Hiện + Spoiler · Ẩn A", "Spoiler")
        tapInlineText("Spoiler · Ẩn A + Spoiler · Ẩn A", "Spoiler", last = true)
        compose.onNodeWithText("Spoiler · Ẩn A + Spoiler · Hiện").assertIsDisplayed()
    }

    @Test fun searchFormSurvivesExpansionAndCollapse() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TuiVozApplication
        val width = mutableIntStateOf(320)
        compose.setContent {
            TuiVozTheme {
                Box(Modifier.requiredWidth(width.intValue.dp)) {
                    AdaptiveDestination(app.repository, "search", navigate = { fail("Resizing must not navigate") })
                }
            }
        }
        compose.onNodeWithText("Từ khóa").performTextInput("kiểm tra")
        compose.onNodeWithText("Bởi thành viên").performTextInput("Thành viên mẫu")
        val detail = compose.onNodeWithText("Chọn một mục để xem")
        detail.assertDoesNotExist()
        compose.runOnIdle { width.intValue = 840 }
        detail.assertExists()
        compose.onNodeWithText("kiểm tra").assertExists()
        compose.onNodeWithText("Thành viên mẫu").assertExists()
        compose.runOnIdle { width.intValue = 839 }
        detail.assertDoesNotExist()
        compose.onNodeWithText("kiểm tra").assertExists()
        compose.onNodeWithText("Thành viên mẫu").assertExists()
        compose.onNodeWithContentDescription("Xóa từ khóa").performClick()
        compose.onNodeWithText("kiểm tra").assertDoesNotExist()
        compose.onNodeWithText("Thành viên mẫu").assertExists()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun latestShellRestoresChromeTravelWithItsList() {
        val restoration = androidx.compose.ui.test.junit4.StateRestorationTester(compose)
        val threads = (1..40).joinToString(",") { """{"thread_id":$it,"title":"Chủ đề lưu $it"}""" }
        ForumReadFixture { path ->
            when (path.substringBefore('?')) {
                "/api/v1/threads" -> 200 to """{"threads":[$threads],"pagination":{"last_page":1}}"""
                else -> 200 to """{"loggedIn":false}"""
            }
        }.use { fixture ->
            restoration.setContent { Box(Modifier.requiredWidth(320.dp)) { TuiVozApp(null, repositoryOverride = fixture.repository) } }
            compose.onNodeWithText("Bài mới").performClick()
            val list = compose.onNode(hasScrollToIndexAction())
            compose.waitUntil(5000) { compose.onNodeWithText("Chủ đề lưu 1").isDisplayed() }
            list.performScrollToIndex(10)
            list.performTouchInput {
                down(center); moveBy(androidx.compose.ui.geometry.Offset(0f, -32.dp.toPx()), delayMillis = 400)
                advanceEventTime(400)
                up()
            }
            val anchor = compose.onNodeWithText("Chủ đề lưu 11")
            val viewport = list.getUnclippedBoundsInRoot()
            val rowTop = anchor.getUnclippedBoundsInRoot().top
            restoration.emulateSavedInstanceStateRestore()
            try {
                compose.waitUntil(5000) { anchor.isDisplayed() }
            } catch (failure: Throwable) {
                throw AssertionError("Latest restoration lost its anchor. Root semantics: ${compose.onRoot().printToString()}", failure)
            }
            assertEquals(viewport, list.getUnclippedBoundsInRoot())
            assertEquals(rowTop, anchor.getUnclippedBoundsInRoot().top)
            list.performTouchInput { swipeDown(durationMillis = 500) }
            compose.onNodeWithContentDescription("Hộp thư").assertIsDisplayed()
        }
    }

    @Test fun profileFeedKeepsScrolledPageAcrossSplitWidthChanges() {
        val width = mutableIntStateOf(320)
        val posts = (1..45).joinToString(",") { index ->
            """{"profile_post_id":$index,"username":"Mẫu","message":"Bài hồ sơ $index"}"""
        }
        ForumReadFixture { path ->
            when (path.substringBefore('?')) {
                "/api/v1/users/42" -> 200 to """{"user":{"user_id":42,"username":"Thành viên hồ sơ"}}"""
                "/api/v1/users/42/profile-posts" -> 200 to """{"profile_posts":[$posts],"pagination":{"last_page":3}}"""
                else -> 200 to "{}"
            }
        }.use { fixture ->
            compose.setContent {
                TuiVozTheme {
                    Box(Modifier.requiredWidth(width.intValue.dp)) { ProfileScreen(fixture.repository, 42) }
                }
            }
            compose.waitUntil(5000) { compose.onAllNodesWithText("Bài hồ sơ 1").fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(hasScrollToIndexAction()).performScrollToIndex(22)
            compose.onNodeWithText("Bài hồ sơ 23").assertExists()
            compose.runOnIdle { width.intValue = 840 }
            compose.onNodeWithText("Bài hồ sơ 23").assertExists()
            compose.runOnIdle { width.intValue = 320 }
            compose.onNodeWithText("Bài hồ sơ 23").assertIsDisplayed()
            assertEquals(1, fixture.requests.count { it.startsWith("/api/v1/users/42/profile-posts") })
        }
    }

    @Test fun motionDefaultsOnLegacyNativeAndWebImports() {
        for (json in listOf(
            """{"app":"tuivoz-android","version":1,"settings":{},"filters":[],"stickers":{}}""",
            """{"app":"voz-web","version":"1.2","theme":"dark","albums":[]}"""
        )) {
            val imported = BackupDocument.read(ByteArrayInputStream(json.toByteArray()))
            assertEquals("standard", imported(PrivateBackup(settings = DisplayPreferences(motion = "off"))).settings.motion)
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun profileTabsPageAndRowsSurviveRestoration() {
        val restoration = StateRestorationTester(compose)
        ForumReadFixture(searchPosts = setOf("/api/v1/search/member")) { path ->
            val page = Regex("page=(\\d+)").find(path)?.groupValues?.get(1)?.toIntOrNull() ?: 1
            when (path.substringBefore('?')) {
                "/api/v1/users/42" -> 200 to """{"user":{"user_id":42,"username":"Hồ Sơ","can_post_profile":false}}"""
                "/api/v1/users/42/profile-posts" -> 200 to """{"profile_posts":[],"pagination":{"last_page":1}}"""
                "/api/v1/search/member" -> 200 to """{"search":{"search_id":31}}"""
                "/api/v1/search/31" -> if (page == 1) 200 to """{"results":[{"result":{"post_id":100,"thread_id":200,
                    "message":"Hoạt động một","User":{"user_id":42,"username":"Hồ Sơ"},"Thread":{"title":"Chủ đề hoạt động"}}}],
                    "pagination":{"last_page":2}}"""
                    else 200 to """{"results":[{"result":{"post_id":101,"thread_id":200,
                    "message":"Hoạt động hai","User":{"user_id":42,"username":"Hồ Sơ"},"Thread":{"title":"Chủ đề hoạt động"}}}],
                    "pagination":{"last_page":2}}"""
                else -> 200 to "{}"
            }
        }.use { fixture ->
            restoration.setContent {
                TuiVozTheme { Box(Modifier.requiredWidth(320.dp)) { ProfileScreen(fixture.repository, 42, accountKey = 1, viewerId = 7) } }
            }
            compose.waitUntil(5000) { compose.onAllNodesWithText("Hồ Sơ").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Hoạt động gần đây").performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Hoạt động một").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("Trang sau").performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Hoạt động hai").fetchSemanticsNodes().isNotEmpty() }
            assertTrue(fixture.requests.contains("/api/v1/search/31?page=2"))

            restoration.emulateSavedInstanceStateRestore()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Hoạt động hai").fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(hasText("Hoạt động gần đây") and SemanticsMatcher.keyIsDefined(
                androidx.compose.ui.semantics.SemanticsProperties.Selected)).assertIsSelected()
            compose.onNodeWithText("Hoạt động một").assertDoesNotExist()
            compose.onNodeWithText("Chưa có bài trên hồ sơ.").assertDoesNotExist()
            assertTrue(fixture.requests.count { it == "/api/v1/search/31?page=2" } >= 2)
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun pushedForumChildrenOpenThroughTheAppAndBackRestoresTheirParent() {
        ForumReadFixture { path ->
            when (path.substringBefore('?')) {
                "/api/v1/nodes" -> 200 to """{"nodes":[
                    {"node_id":1,"node_type_id":"Category","title":"Nhóm"},
                    {"node_id":2,"parent_node_id":1,"node_type_id":"Forum","title":"Cha kiểm tra"},
                    {"node_id":3,"parent_node_id":2,"node_type_id":"Forum","title":"Con thường"},
                    {"node_id":4,"parent_node_id":2,"node_type_id":"SearchForum","title":"Con tìm kiếm"},
                    {"node_id":5,"parent_node_id":2,"node_type_id":"Forum","title":"Con ẩn","display_in_list":false}]}"""
                "/api/v1/forums/2/threads" -> 200 to """{"threads":[{"thread_id":42,"title":"Chủ đề cha"}],"pagination":{"last_page":1}}"""
                "/api/v1/forums/3/threads" -> 200 to """{"threads":[{"thread_id":43,"title":"Chủ đề con thường"}],"pagination":{"last_page":1}}"""
                "/api/v1/search-forums/4/threads" -> 200 to """{"threads":[{"thread_id":44,"title":"Chủ đề con tìm kiếm"}],"pagination":{"last_page":1}}"""
                "/api/v1/auth/status" -> 200 to """{"loggedIn":false,"me":null,"accounts":[]}"""
                else -> 200 to "{}"
            }
        }.use { fixture ->
            var dispatcher: androidx.activity.OnBackPressedDispatcher? = null
            compose.setContent {
                val owner = androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current
                androidx.compose.runtime.SideEffect { dispatcher = owner?.onBackPressedDispatcher }
                TuiVozTheme { TuiVozApp(null, repositoryOverride = fixture.repository) }
            }
            compose.waitUntil(5000) { compose.onAllNodesWithText("Cha kiểm tra").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Cha kiểm tra").performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Chủ đề cha").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Con ẩn").assertDoesNotExist()
            listOf("Con thường" to "Chủ đề con thường", "Con tìm kiếm" to "Chủ đề con tìm kiếm").forEach { (child, topic) ->
                compose.waitForIdle()
                compose.onNodeWithText(child).assertIsDisplayed().performClick()
                try {
                    compose.waitUntil(5000) { compose.onAllNodesWithText(topic).fetchSemanticsNodes().isNotEmpty() }
                } catch (failure: Throwable) {
                    throw AssertionError("Expected $topic; requests=${fixture.requests}\n${compose.onRoot().printToString()}", failure)
                }
                compose.runOnIdle { requireNotNull(dispatcher).onBackPressed() }
                compose.waitUntil(5000) { compose.onAllNodesWithText("Chủ đề cha").fetchSemanticsNodes().isNotEmpty() }
            }
            assertEquals(1, fixture.requests.count { it.startsWith("/api/v1/forums/3/threads") })
            assertEquals(1, fixture.requests.count { it.startsWith("/api/v1/search-forums/4/threads") })
        }
    }

    @Test fun failedReaderPageKeepsPreviousPageNavigationAvailable() {
        ForumReadFixture { path ->
            when (path.substringBefore('?')) {
                "/api/v1/threads/42" -> if (path.contains("page=2")) 503 to "{}"
                    else 200 to """{"thread":{"thread_id":42,"title":"Chủ đề lỗi trang","can_reply":false},
                        "posts":[{"post_id":1,"username":"Tác giả","message":"Nội dung trang một"}],"pagination":{"last_page":2}}"""
                "/api/v1/auth/status" -> 200 to """{"loggedIn":false,"me":null,"accounts":[]}"""
                else -> 200 to "{}"
            }
        }.use { fixture ->
            compose.setContent { TuiVozTheme { vn.tuivoz.app.ui.screens.ThreadDetailScreen(fixture.repository, 42, initialPage = 1, onReply = { _, _ -> }) } }
            compose.waitUntil(5000) { compose.onAllNodesWithText("Nội dung trang một").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("Trang sau").performClick()
            compose.waitUntil(5000) { fixture.requests.any { it.startsWith("/api/v1/threads/42") && it.contains("page=2") } }
            compose.waitUntil(5000) {
                val node = compose.onAllNodesWithContentDescription("Trang trước").fetchSemanticsNodes().firstOrNull()
                node != null && node.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Disabled) == null
            }
            compose.onNodeWithText("Nội dung trang một").assertDoesNotExist()
            compose.onNodeWithContentDescription("Trang trước").assertIsEnabled().performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Nội dung trang một").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(1, fixture.requests.count { it.startsWith("/api/v1/threads/42") && it.contains("page=2") })
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun compactLatestPageRestoresAndBackReturnsToLatest() {
        val restoration = StateRestorationTester(compose)
        ForumReadFixture { path ->
            val page = Regex("page=(\\d+)").find(path)?.groupValues?.get(1)?.toIntOrNull() ?: 1
            when (path.substringBefore('?')) {
                "/api/v1/threads" -> 200 to """{"threads":[{"thread_id":42,"title":"Chủ đề dài","username":"A","reply_count":20,"view_count":9}],"pagination":{"last_page":1}}"""
                "/api/v1/threads/42" -> 200 to """{"thread":{"thread_id":42,"title":"Chủ đề dài","can_reply":false},
                    "posts":[{"post_id":${if (page == 1) 1 else 21},"username":"Tác giả","message":"${if (page == 1) "Trang một" else "Trang hai"}","post_date":1700000000}],
                    "pagination":{"last_page":2}}"""
                "/api/v1/auth/status" -> 200 to """{"loggedIn":false}"""
                else -> 200 to "{}"
            }
        }.use { fixture ->
            var dispatcher: androidx.activity.OnBackPressedDispatcher? = null
            restoration.setContent {
                val owner = androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current
                androidx.compose.runtime.SideEffect { dispatcher = owner?.onBackPressedDispatcher }
                Box(Modifier.requiredWidth(320.dp)) { TuiVozApp(null, repositoryOverride = fixture.repository) }
            }
            compose.onNodeWithText("Bài mới").performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Chủ đề dài").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("Mở trang cuối").performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Trang hai").fetchSemanticsNodes().isNotEmpty() }
            assertTrue(fixture.requests.any { it.startsWith("/api/v1/threads/42") && it.contains("page=2") })

            restoration.emulateSavedInstanceStateRestore()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Trang hai").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Trang một").assertDoesNotExist()
            compose.onNodeWithText("Chủ đề dài").assertIsDisplayed()
            compose.runOnIdle { requireNotNull(dispatcher).onBackPressed() }
            compose.waitUntil(5000) {
                compose.onAllNodesWithContentDescription("Mở trang cuối").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithContentDescription("Mở trang cuối").assertIsDisplayed()
            compose.onNodeWithText("Trang hai").assertDoesNotExist()
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun adaptiveReselectsQuoteSource() = compose.checkSplitReselection(true, false)
    @Test fun adaptiveReselectsLastPageOfQuoteSource() = compose.checkSplitReselection(true, true)

    @Test fun splitAdaptiveDestinationLatestPageRestoresAndClosesPaneOnBack() {
        val restoration = StateRestorationTester(compose)
        val navigated = mutableListOf<String>()
        val paths = mutableListOf<String>()
        ForumReadFixture { path ->
            paths.add(path)
            val page = Regex("page=(\\d+)").find(path)?.groupValues?.get(1)?.toIntOrNull() ?: 1
            when (path.substringBefore('?')) {
                "/api/v1/watched" -> 200 to """{"watched":[{"thread_id":742,"title":"Chủ đề dài","username":"A","reply_count":20,"view_count":99}],"pagination":{"last_page":1}}"""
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
                    androidx.compose.runtime.SideEffect { dispatcher = owner?.onBackPressedDispatcher }
                    Box(Modifier.requiredWidth(840.dp)) {
                        AdaptiveDestination(fixture.repository, "watched", navigate = { navigated += it })
                    }
                }
            }
            compose.waitUntil(5000) {
                compose.onAllNodesWithContentDescription("Mở trang cuối").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithContentDescription("Mở trang cuối")
                .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            compose.waitUntil(5000) { compose.onAllNodesWithText("Trang hai").fetchSemanticsNodes().isNotEmpty() }
            assertTrue(paths.any { it.startsWith("/api/v1/threads/742") && it.contains("page=2") })
            assertTrue(navigated.isEmpty())

            restoration.emulateSavedInstanceStateRestore()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Trang hai").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Trang một").assertDoesNotExist()
            compose.runOnIdle { requireNotNull(dispatcher).onBackPressed() }
            compose.waitUntil(5000) {
                compose.onAllNodesWithText("Chọn một mục để xem").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Trang hai").assertDoesNotExist()
            compose.onNodeWithContentDescription("Mở trang cuối").assertExists()
        }
    }
}

class AppNavigationTest {
    private val geometryMode = InstrumentationRegistry.getArguments().getString("geometryMode", "off")
    private val geometryTheme = InstrumentationRegistry.getArguments().getString("geometryTheme", "light")
    @Test fun transientStatusDoesNotStackWithCaptionOrCutout() {
        val status = mutableStateOf(0)
        val confirmed = mutableStateOf(true)
        var measured = emptyList<Int>()
        compose.activityRule.scenario.onActivity { activity -> activity.setContent {
            val density = androidx.compose.ui.platform.LocalDensity.current
            measured = listOf(true, false).map { beside ->
                forumTopInsets(confirmed.value, beside, WindowInsets(top = maxOf(18, status.value)),
                    WindowInsets(top = 8), WindowInsets(top = 12), WindowInsets(top = 18), WindowInsets(0))
                    .getTop(density)
            }
        } }
        for (top in listOf(0, 24, 0, 24)) {
            compose.runOnIdle { status.value = top }
            compose.runOnIdle { assertEquals(listOf(12, 18), measured) }
        }
        compose.runOnIdle { confirmed.value = false }
        compose.runOnIdle { assertEquals(listOf(24, 24), measured) }
    }

    private fun verifyReturnFrames(anchor: SemanticsNodeInteraction, viewport: SemanticsNodeInteraction,
        control: SemanticsNodeInteraction, bandHeight: Int, reveal: Boolean = true) {
        val scenario = compose.activityRule.scenario
        val activity = compose.activity
        val decor = activity.window.decorView
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        fun shell(command: String) = android.os.ParcelFileDescriptor.AutoCloseInputStream(
            automation.executeShellCommand(command)).use { it.readBytes() }
        val nodes = listOfNotNull(viewport, anchor, control.takeIf { it.isDisplayed() })
        fun coordinates() = nodes.map { it.fetchSemanticsNode().layoutInfo.coordinates }
        var coords = coordinates()
        fun geometry(): List<Float>? {
            if (coords.any { !it.isAttached }) return null
            val points = coords.map { it.localToWindow(Offset.Zero) }
            return points.flatMap { listOf(it.x, it.y) } + (points[0].y + coords[0].size.height) + (points[1].y - points[0].y)
        }
        val initial = compose.runOnIdle { requireNotNull(geometry()) }
        val frames = mutableListOf<List<Float>>()
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            android.util.Log.i("ReaderGeometry", "${android.os.SystemClock.uptimeMillis()} $event")
        }
        val listener = android.view.ViewTreeObserver.OnPreDrawListener {
            val sample = geometry()
            val insets = ViewCompat.getRootWindowInsets(decor)
            android.util.Log.i("ReaderGeometry", "${android.os.SystemClock.uptimeMillis()} draw=$sample focus=${decor.hasWindowFocus()} " +
                "status=${insets?.getInsets(WindowInsetsCompat.Type.statusBars())} caption=${insets?.getInsets(WindowInsetsCompat.Type.captionBar())} " +
                "cutout=${insets?.displayCutout} nav=${insets?.getInsets(WindowInsetsCompat.Type.navigationBars())} ime=${insets?.getInsets(WindowInsetsCompat.Type.ime())}")
            if (sample != null && activity.lifecycle.currentState == Lifecycle.State.RESUMED) frames.add(sample)
            true
        }
        fun band(): IntArray {
            val screen = requireNotNull(automation.takeScreenshot())
            return try { IntArray(screen.width * bandHeight).also {
                screen.getPixels(it, 0, screen.width, 0, 0, screen.width, bandHeight)
            } } finally { screen.recycle() }
        }
        fun checkReturn(label: String) {
            compose.waitForIdle()
            val current = coordinates()
            compose.runOnIdle {
                coords = current
                frames.add(requireNotNull(geometry()))
                frames.forEach { frame -> initial.zip(frame).forEach { (a, b) ->
                    assertEquals("$label: $initial -> $frame", a, b, 1f)
                } }
                frames.clear()
            }
            val root = compose.onRoot().captureToImage().toPixelMap()
            val palette = when (geometryTheme) {
                "dark" -> vn.tuivoz.app.ui.theme.darkPalette
                "amoled" -> vn.tuivoz.app.ui.theme.amoledPalette
                else -> vn.tuivoz.app.ui.theme.lightPalette
            }
            val expected = if (reveal) palette.header else palette.content
            fun matches(a: Int, b: Int) = listOf(0, 8, 16).all { shift ->
                kotlin.math.abs(((a ushr shift) and 255) - ((b ushr shift) and 255)) <= 3
            }
            val patches = (2 until root.width - 2 step 4).filter { x ->
                (1..3).all { y -> matches(root[x, y].toArgb(), expected.toArgb()) }
            }
            assertTrue("$label: expected $expected along top edge", patches.size >= 3)
            var display = band()
            compose.waitUntil("$label: settled display matches Compose", 5000) {
                display = band()
                patches.all { x -> matches(root[x, 2].toArgb(), display[x + 2 * decor.width]) }
            }
            val x = root.width / 4
            android.util.Log.i("ReaderGeometry", "$label window=${root.width}x${root.height} root=${root[x, 2]} display=${display[x + 2 * decor.width].toUInt().toString(16)}")
            if (InstrumentationRegistry.getArguments().getString("savedCapture") == "true" &&
                label in setOf("before", "dismissed", "Overview")) {
                // Disposable AVD only. Read only the new System UI capture of this synthetic fixture.
                val directory = "/sdcard/Pictures/Screenshots"
                fun captures() = shell("ls $directory").decodeToString().lines()
                    .filter { it.matches(Regex("Screenshot_[A-Za-z0-9_.-]+\\.png")) }.toSet()
                val prior = captures()
                shell("input keyevent KEYCODE_SYSRQ")
                var saved: android.graphics.Bitmap? = null
                compose.waitUntil("System UI saved screenshot", 8000) {
                    val name = (captures() - prior).singleOrNull() ?: return@waitUntil false
                    val bytes = shell("cat $directory/$name")
                    saved = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    saved != null
                }
                val bitmap = requireNotNull(saved)
                try {
                    assertEquals(root.width, bitmap.width)
                    assertEquals(root.height, bitmap.height)
                    for (y in 0 until bandHeight) {
                        val flat = patches.filter { column ->
                            (column - 1..column + 1).all { matches(root[it, y].toArgb(), expected.toArgb()) }
                        }
                        assertTrue("$label: background samples at y=$y", flat.size >= 3)
                        for (column in flat) {
                            assertTrue("$label saved ($column,$y)", matches(expected.toArgb(), bitmap.getPixel(column, y)))
                        }
                    }
                } finally { bitmap.recycle() }
                compose.waitUntil(8000) { automation.rootInActiveWindow?.packageName == activity.packageName }
            }
        }
        compose.runOnIdle {
            activity.lifecycle.addObserver(observer)
            decor.viewTreeObserver.addOnPreDrawListener(listener)
        }
        try {
            checkReturn("before")
            val overview = InstrumentationRegistry.getArguments().getString("overview") == "true"
            val cycles = if (overview && geometryMode == "standard") 3 else 1
            if (reveal) repeat(cycles) {
                val before = band()
                val x = decor.width / 2
                val target = bandHeight * 3
                shell("input swipe $x 0 $x $target 250")
                compose.waitUntil(2500) { !before.contentEquals(band()) }
                compose.waitUntil(8000) { before.contentEquals(band()) }
                checkReturn("dismissed")
            }
            for (state in listOf(Lifecycle.State.STARTED, Lifecycle.State.CREATED)) {
                scenario.moveToState(state)
                scenario.moveToState(Lifecycle.State.RESUMED)
                checkReturn("from $state")
            }
            // Opt in on the disposable gesture AVD: launcher geometry is device-specific.
            if (overview) repeat(cycles) {
                fun focused() = compose.runOnUiThread { decor.hasWindowFocus() }
                shell("cmd statusbar expand-notifications")
                try {
                    compose.waitUntil(5000) { !focused() }
                } finally { shell("cmd statusbar collapse") }
                compose.waitUntil(5000) { focused() }
                checkReturn("shade")
                shell("input keyevent KEYCODE_APP_SWITCH")
                compose.waitUntil(5000) { !focused() }
                automation.waitForIdle(500, 5000)
                val card = requireNotNull(automation.takeScreenshot())
                try {
                    val center = card.width / 2
                    val samples = (0 until card.height / 3 step 4).map { card.getPixel(center, it).toUInt().toString(16) }
                    android.util.Log.i("ReaderGeometry", "Overview center column every 4px: $samples")
                } finally { card.recycle() }
                shell("input tap ${decor.width / 2} ${decor.height / 2}")
                compose.waitUntil(5000) { focused() }
                assertTrue(activity === compose.activity)
                checkReturn("Overview")
            }
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                decor.viewTreeObserver.removeOnPreDrawListener(listener)
                activity.lifecycle.removeObserver(observer)
            }
        }
    }

    @Test fun fullscreenViewportGeometry() {
        val scenario = compose.activityRule.scenario
        val app = compose.activity.application as TuiVozApplication
        val original = runBlocking { app.preferences.backup.first().settings }
        val threads = (1..38).joinToString(",") { """{"thread_id":$it,"title":"Chủ đề mẫu $it"}""" }
        val tall = kotlinx.serialization.json.JsonPrimitive("Bài viết mẫu\n" + "Dòng để cuộn\n".repeat(75))
        ForumReadFixture { path ->
            when {
                path.startsWith("/api/v1/threads/1") -> 200 to """{"thread":{"thread_id":1,"title":"Đọc thử hình học","Forum":{"title":"Điểm báo"}},
                    "posts":[{"post_id":1,"username":"Tác giả","message":$tall},
                    {"post_id":2,"username":"An","message":"Bài sau"}],"pagination":{"last_page":1}}"""
                path.startsWith("/api/v1/threads") -> 200 to """{"threads":[$threads],"pagination":{"last_page":2}}"""
                else -> 200 to "{}"
            }
        }.use { fixture ->
            try {
                scenario.onActivity { it.setContent { TuiVozApp(shared = null, repositoryOverride = fixture.repository) } }
                compose.onNodeWithText("Bài mới").performClick()
                compose.waitUntil(5000) { compose.onAllNodes(hasScrollToIndexAction()).fetchSemanticsNodes().size == 1 }
                val heading = compose.onNode(hasText("Bài mới") and SemanticsMatcher.keyIsDefined(
                    androidx.compose.ui.semantics.SemanticsProperties.Heading))
                val list = compose.onNode(hasScrollToIndexAction())
                val bottom = compose.onNodeWithContentDescription("Hộp thư")
                val pager = compose.onNodeWithContentDescription("Trang sau")
                fun bounds(node: SemanticsNodeInteraction): Rect = node.fetchSemanticsNode().boundsInWindow
                val tolerance = with(compose.density) { 1.dp.toPx() }
                val actionSpacing = with(compose.density) { 48.dp.toPx() }
                var shownStatusTop = 0
                var clearWindow = false
                var topCutouts = emptyList<android.graphics.Rect>()
                var supportedTop = 0
                for (autoHide in listOf(false, true)) {
                    var shown = emptyList<Rect>()
                    for (hide in listOf(false, true)) {
                        runBlocking { app.preferences.update { it.copy(settings = original.copy(
                            hideStatusBar = hide, autoHideTopBar = autoHide, motion = geometryMode, appearance = geometryTheme, color = "voz")) } }
                        compose.waitUntil(5000) {
                            var matches = false
                            scenario.onActivity {
                                matches = ViewCompat.getRootWindowInsets(it.window.decorView)
                                    ?.isVisible(WindowInsetsCompat.Type.statusBars()) == !hide
                            }
                            matches
                        }
                        list.performScrollToIndex(0)
                        heading.assertIsDisplayed()
                        val expanded = bounds(list)
                        val headingBounds = bounds(heading)
                        val navigationBounds = bounds(bottom)
                        val pagerBounds = bounds(pager.assertIsDisplayed())
                        assertEquals(expanded.bottom, pagerBounds.top, tolerance)
                        assertEquals(pagerBounds.bottom, navigationBounds.top, tolerance)
                        fun measure(label: String) {
                            val ui = "heading=${if (heading.isDisplayed()) bounds(heading) else null} list=${bounds(list)} " +
                                "bottom=${if (bottom.isDisplayed()) bounds(bottom) else null}"
                            scenario.onActivity { activity ->
                                val insets = requireNotNull(ViewCompat.getRootWindowInsets(activity.window.decorView))
                                val caption = insets.getInsets(WindowInsetsCompat.Type.captionBar())
                                topCutouts = insets.displayCutout?.boundingRects.orEmpty()
                                val waterfall = insets.displayCutout?.waterfallInsets
                                supportedTop = maxOf(caption.top, waterfall?.top ?: 0)
                                clearWindow = topCutouts.isEmpty() && supportedTop == 0
                                if (!hide) shownStatusTop = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
                                android.util.Log.i("ReaderGeometry", "$label hide=$hide autoHide=$autoHide " +
                                    "window=${activity.windowManager.currentWindowMetrics.bounds} " +
                                    "status=${insets.getInsets(WindowInsetsCompat.Type.statusBars())} " +
                                    "caption=${insets.getInsets(WindowInsetsCompat.Type.captionBar())} " +
                                    "cutout=${insets.displayCutout?.boundingRects} waterfall=${insets.displayCutout?.waterfallInsets} $ui")
                            }
                        }
                        measure("expanded")
                        val actionLabels = buildList {
                            add("Tìm kiếm")
                            add("Tài khoản")
                            if (compose.onNodeWithContentDescription("Cài đặt").isDisplayed()) add("Cài đặt")
                        }
                        val actions = actionLabels.map { bounds(compose.onNodeWithContentDescription(it)) }
                        assertTrue("Header actions must stay together in order on one row: $actionLabels $actions",
                            actions.zipWithNext().all { (first, second) ->
                                kotlin.math.abs(second.center.x - first.center.x - actionSpacing) <= tolerance &&
                                    kotlin.math.abs(first.center.y - second.center.y) <= tolerance
                            })
                        android.util.Log.i("ReaderGeometry", "Header actions: $actionLabels $actions")
                        var expectedBottom = 0f
                        scenario.onActivity { activity ->
                            val insets = requireNotNull(ViewCompat.getRootWindowInsets(activity.window.decorView))
                            val safeBottom = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()).bottom
                            expectedBottom = activity.windowManager.currentWindowMetrics.bounds.bottom - safeBottom.toFloat()
                        }
                        assertTrue("List must sit above navigation",
                            expanded.bottom <= navigationBounds.top + tolerance)
                        assertTrue("Navigation must clear the gesture/system bar area",
                            navigationBounds.bottom <= expectedBottom + tolerance)
                        for (cutout in topCutouts) {
                            val obstruction = Rect(cutout.left.toFloat(), cutout.top.toFloat(), cutout.right.toFloat(), cutout.bottom.toFloat())
                            assertFalse(headingBounds.overlaps(obstruction))
                            for ((label, action) in actionLabels.zip(actions)) {
                                assertFalse("$label intersects $obstruction", action.overlaps(obstruction))
                            }
                        }
                        if (hide && clearWindow && shownStatusTop > 0) {
                            val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
                            fun topBand(): IntArray {
                                val screen = requireNotNull(automation.takeScreenshot())
                                try {
                                    val pixels = IntArray(screen.width * shownStatusTop)
                                    screen.getPixels(pixels, 0, screen.width, 0, 0, screen.width, shownStatusTop)
                                    return pixels
                                } finally { screen.recycle() }
                            }
                            val before = topBand()
                            val x = (expanded.right / 2).toInt()
                            android.os.ParcelFileDescriptor.AutoCloseInputStream(
                                automation.executeShellCommand("input swipe $x 0 $x ${shownStatusTop * 3} 250")
                            ).use { it.readBytes() }
                            // System UI can draw its first frame after the swipe command returns.
                            var changed = 0
                            compose.waitUntil("Transient bars should draw into the top band", 2_000) {
                                val after = topBand()
                                changed = before.indices.count { before[it] != after[it] }
                                changed > 0
                            }
                            assertEquals(expanded, bounds(list))
                            assertEquals(navigationBounds, bounds(bottom))
                            assertEquals(headingBounds, bounds(heading))
                            compose.waitUntil(8000) { before.contentEquals(topBand()) }
                            android.util.Log.i("ReaderGeometry", "Transient reveal changed $changed pixels with the same heading, viewport and bottom bounds")
                        }
                        list.performTouchInput { swipeUp(durationMillis = 500) }
                        measure("scrolled")
                        val collapsed = bounds(list)
                         if (autoHide) {
                             heading.assertDoesNotExist()
                             bottom.assertDoesNotExist()
                             pager.assertDoesNotExist()
                             if (hide) assertEquals(supportedTop.toFloat(), collapsed.top, tolerance)
                             if (hide && clearWindow && shownStatusTop > 0) {
                                 val row = compose.onAllNodes(hasText("Chủ đề mẫu ", substring = true))[1]
                                 verifyReturnFrames(row, list, bottom, shownStatusTop, reveal = false)
                             }
                             if (clearWindow) assertEquals(with(compose.density) { 56.dp.toPx() }, expanded.top - collapsed.top, tolerance)
                             assertEquals(navigationBounds.height + pagerBounds.height, collapsed.bottom - expanded.bottom, tolerance)
                             scenario.onActivity { activity ->
                                 val insets = requireNotNull(ViewCompat.getRootWindowInsets(activity.window.decorView))
                                 val safeBottom = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()).bottom
                                 val expectedBottom = activity.windowManager.currentWindowMetrics.bounds.bottom - safeBottom.toFloat()
                                 assertTrue("Expanded list must clear the gesture/system bar area",
                                     collapsed.bottom <= expectedBottom + tolerance)
                             }
                             list.performTouchInput { swipeDown(durationMillis = 500) }
                             heading.assertIsDisplayed()
                             bottom.assertIsDisplayed()
                             assertEquals(pagerBounds, bounds(pager))
                        } else {
                            assertEquals(expanded, collapsed)
                            assertEquals(pagerBounds, bounds(pager))
                        }
                        if (!hide) shown = listOf(headingBounds, expanded, collapsed, navigationBounds)
                        else {
                            assertEquals(shown[3], navigationBounds)
                            if (clearWindow) {
                                for ((normal, fullscreen) in shown.take(3).zip(listOf(headingBounds, expanded, collapsed))) {
                                    assertEquals(shownStatusTop.toFloat(), normal.top - fullscreen.top, tolerance)
                                }
                                assertEquals(shown[1].bottom, expanded.bottom, tolerance)
                                assertEquals(shown[2].bottom, collapsed.bottom, tolerance)
                            }
                        }
                    }
                }
                list.performScrollToIndex(0)
                compose.onNodeWithText("Chủ đề mẫu 1").performClick()
                compose.waitUntil(5000) { compose.onAllNodesWithText("Bài viết mẫu", substring = true).fetchSemanticsNodes().isNotEmpty() }
                val readerTitle = compose.onNodeWithText("Đọc thử hình học")
                val forumName = compose.onNodeWithText("Điểm báo")
                val back = compose.onNodeWithContentDescription("Quay lại")
                val readerExpanded = bounds(list)
                assertEquals(readerExpanded.left, bounds(back).left, tolerance)
                assertEquals(bounds(back).right, bounds(forumName).left, tolerance)
                assertEquals(bounds(back).center.y, bounds(forumName).center.y, tolerance)
                val strip = compose.onNodeWithContentDescription("Bài tiếp theo")
                val readerBottom = bounds(strip)
                if (clearWindow && shownStatusTop > 0) verifyReturnFrames(readerTitle, list, strip, shownStatusTop, reveal = true)
                for (cutout in topCutouts) {
                    val obstruction = Rect(cutout.left.toFloat(), cutout.top.toFloat(), cutout.right.toFloat(), cutout.bottom.toFloat())
                    for (control in listOf(readerTitle, forumName, back,
                        compose.onNodeWithContentDescription("Thao tác chủ đề"))) {
                        assertFalse(bounds(control).overlaps(obstruction))
                    }
                }
                list.performTouchInput { swipeUp(durationMillis = 500) }
                readerTitle.assertDoesNotExist()
                assertEquals(supportedTop.toFloat(), bounds(list).top, tolerance)
                strip.assertDoesNotExist()
                if (clearWindow && shownStatusTop > 0) verifyReturnFrames(
                    compose.onNodeWithText("Bài viết mẫu", substring = true), list, strip, shownStatusTop, reveal = false)
                list.performTouchInput { swipeDown(durationMillis = 500) }
                readerTitle.assertIsDisplayed()
                compose.waitForIdle()
                strip.assertIsDisplayed()
                assertEquals(readerBottom, bounds(strip))
                android.util.Log.i("ReaderGeometry", "Reader expanded=$readerExpanded collapsed=${bounds(list)} skip=$readerBottom")
            } finally {
                runBlocking { app.preferences.update { it.copy(settings = original) } }
            }
        }
    }

    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    @Test fun latestPageActionOpensCompactThreadAtRequestedPage() {
        val scenario = compose.activityRule.scenario
        val extraPosts = (22..30).joinToString(",") { """{"post_id":$it,"username":"Lan","message":"Next $it"}""" }
        ForumReadFixture { path ->
            val page = Regex("page=(\\d+)").find(path)?.groupValues?.get(1)?.toIntOrNull() ?: 1
            when (path.substringBefore('?')) {
                "/api/v1/threads" -> 200 to """{"threads":[{"thread_id":42,"title":"Chủ đề dài","username":"A","reply_count":20,"view_count":9}],"pagination":{"last_page":1}}"""
                "/api/v1/threads/42" -> 200 to """{"thread":{"thread_id":42,"title":"Chủ đề dài","can_reply":false},
                    "posts":[{"post_id":${if (page == 1) 1 else 21},"username":"Tác giả","message":"${if (page == 1) "Trang một" else "Trang hai"}","post_date":1700000000},$extraPosts],
                    "pagination":{"last_page":2}}"""
                "/api/v1/auth/status" -> 200 to """{"loggedIn":false}"""
                else -> 200 to "{}"
            }
        }.use { fixture ->
            val imeVisible = java.util.concurrent.atomic.AtomicBoolean()
            scenario.onActivity { it.setContent {
                val visible = WindowInsets.isImeVisible
                androidx.compose.runtime.SideEffect { imeVisible.set(visible) }
                TuiVozApp(shared = null, repositoryOverride = fixture.repository)
            } }
            compose.onNodeWithText("Bài mới").performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Chủ đề dài").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("Mở trang cuối").performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Trang hai").fetchSemanticsNodes().isNotEmpty() }
            assertTrue(fixture.requests.any { it.startsWith("/api/v1/threads/42") && it.contains("page=2") })
            compose.onNodeWithText("Trang một").assertDoesNotExist()
            val skip = compose.onNodeWithContentDescription("Bài tiếp theo")
            skip.assertIsDisplayed()
            val anchor = compose.onNodeWithText("Trang hai").getUnclippedBoundsInRoot()
            compose.onNodeWithContentDescription("Thao tác chủ đề").performClick()
            val find = compose.onNodeWithText("Tìm trong chủ đề")
            find.performClick()
            find.performTextInput("Trang")
            val close = compose.onNodeWithContentDescription("Đóng tìm trong chủ đề")
            close.assertExists()
            fun keyBack() = endpoint.instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            compose.waitUntil("Thread find keyboard opens", 15_000) { imeVisible.get() }
            keyBack()
            compose.waitUntil("First Back hides the keyboard", 5_000) { !imeVisible.get() }
            close.assertExists()
            skip.assertDoesNotExist()
            close.performTouchInput { click() }
            compose.waitUntil(5000) { compose.onAllNodesWithContentDescription("Đóng tìm trong chủ đề").fetchSemanticsNodes().isEmpty() }
            skip.assertIsDisplayed()
            assertEquals(anchor, compose.onNodeWithText("Trang hai").getUnclippedBoundsInRoot())
            assertTrue(compose.onRoot().printToString(), compose.onNodeWithText("Trang hai").isDisplayed())
            assertEquals(1, fixture.requests.count { it.startsWith("/api/v1/threads/42") })
        }
    }

    @Test fun sharedPermalinkRestoresOnceAndCanBeSharedAgain() {
        val fallback = endpoint.handle
        endpoint.handle = { chain -> when (chain.request().url.encodedPath) {
            "/api/v1/posts/44709976" -> 200 to """{"post":{"post_id":44709976,"thread_id":679,"position":0}}"""
            "/api/v1/threads/679" -> 200 to """{"thread":{"thread_id":679,"title":"Chia sẻ"},"posts":[{"post_id":44709976,"message":"Nội dung liên kết được chia sẻ"}],"pagination":{"last_page":1}}"""
            else -> fallback(chain)
        } }
        val scenario = compose.activityRule.scenario
        val body = compose.onNodeWithText("Nội dung liên kết được chia sẻ")
        fun share() {
            scenario.onActivity { activity ->
                InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(activity, android.content.Intent().apply {
                    action = android.content.Intent.ACTION_SEND
                    type = "text/plain"
                    putExtra(android.content.Intent.EXTRA_TEXT, android.text.SpannableString("${endpoint.origin}/p/44709976"))
                })
            }
            compose.waitUntil(5000) { body.isDisplayed() }
            compose.onNodeWithText("Bài viết #44709976").assertDoesNotExist()
        }
        share()
        compose.onNodeWithContentDescription("Diễn đàn").assertDoesNotExist()
        compose.onNodeWithContentDescription("Quay lại").assertIsDisplayed()
        scenario.recreate()
        compose.waitUntil(5000) { body.isDisplayed() }
        assertEquals(1, endpoint.requests.count { it.url.encodedPath == "/api/v1/posts/44709976" })
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithContentDescription("Tài khoản").assertExists()
        body.assertDoesNotExist()
        share()
    }
    @Test fun pollingCancelsRequestAndTimerAndRefreshesOnEachResume() {
        val scenario = compose.activityRule.scenario
        val requests = LinkedBlockingQueue<Job>()
        val timers = LinkedBlockingQueue<Unit>()
        // Moving CREATED -> STARTED can transiently resume a real activity.
        scenario.moveToState(Lifecycle.State.STARTED)
        lateinit var observer: Job
        scenario.onActivity { activity ->
            observer = activity.lifecycleScope.launch {
                var attempt = 0
                ForegroundUpdateMonitor().poll(activity.lifecycle, intervalMillis = {
                    timers.add(Unit)
                    60_000L
                }) {
                    requests.add(currentCoroutineContext().job)
                    when (++attempt) {
                        1 -> awaitCancellation()
                        2 -> throw java.io.IOException("offline")
                    }
                }
            }
        }
        try {
            assertTrue(requests.isEmpty())
            scenario.moveToState(Lifecycle.State.RESUMED)
            val inFlight = requireNotNull(requests.poll(5, TimeUnit.SECONDS))
            scenario.moveToState(Lifecycle.State.CREATED)
            assertTrue(inFlight.isCancelled)
            assertTrue(timers.isEmpty())
            assertTrue(requests.isEmpty())
            scenario.moveToState(Lifecycle.State.RESUMED)
            val waiting = requireNotNull(requests.poll(5, TimeUnit.SECONDS))
            assertNotNull(timers.poll(5, TimeUnit.SECONDS))
            assertTrue(waiting.isActive)
            scenario.moveToState(Lifecycle.State.STARTED)
            assertTrue(waiting.isCancelled)
            assertTrue(requests.isEmpty())
            scenario.moveToState(Lifecycle.State.RESUMED)
            assertNotNull(requests.poll(5, TimeUnit.SECONDS))
            assertNotNull(timers.poll(5, TimeUnit.SECONDS))
            assertTrue(requests.isEmpty())
        } finally { observer.cancel() }
    }
    @get:Rule(order = 0) val endpoint = EndpointFixture(confirmed = true)
    @get:Rule(order = 1) val compose = createAndroidComposeRule<MainActivity>()

    @Test fun busyServerBackCancelsCheckWithoutPreviewOrPop() {
        val app = endpoint.app
        val dispatcher = compose.activity.onBackPressedDispatcher
        val candidate = checkNotNull(vn.tuivoz.app.data.api.ApiOrigin.parse("https://busy.example"))
        val release = java.util.concurrent.CountDownLatch(1)
        endpoint.handle = { chain ->
            if (chain.request().url.host == candidate.host) {
                check(release.await(10, TimeUnit.SECONDS))
                503 to "{}"
            } else 200 to "{}"
        }
        try {
            compose.onNodeWithContentDescription("Cài đặt").performClick()
            compose.onNodeWithText("Máy chủ API").performScrollTo().performClick()
            compose.runOnIdle { app.choose(candidate, useDefault = false) }
            compose.waitUntil(5000) { app.endpoint.value.checking && endpoint.requests.any { it.url.host == candidate.host } }
            val field = compose.onNodeWithText("Địa chỉ máy chủ")
            val bounds = field.getUnclippedBoundsInRoot()
            compose.runOnIdle { dispatcher.dispatchOnBackStarted(androidx.activity.BackEventCompat(0f, 120f, 0f, 0)) }
            compose.runOnIdle { dispatcher.dispatchOnBackProgressed(androidx.activity.BackEventCompat(200f, 120f, .5f, 0)) }
            assertEquals(bounds, field.getUnclippedBoundsInRoot())
            assertTrue(app.endpoint.value.checking)
            compose.runOnIdle { dispatcher.onBackPressed() }
            compose.waitUntil(5000) { !app.endpoint.value.checking }
            field.assertExists()
            assertEquals(endpoint.origin, app.endpoint.value.services?.origin)
            assertEquals(1, endpoint.requests.count { it.url.host == candidate.host })
            compose.runOnIdle { dispatcher.onBackPressed() }
            compose.onNodeWithText("Máy chủ API").assertHasClickAction()
        } finally { release.countDown() }
    }

    @Test fun recreationDiscardsHeldSettingsPreviewAndRapidBackCommitsOnce() {
        compose.onNodeWithContentDescription("Cài đặt").performClick()
        compose.onNodeWithText("Hiển thị").performClick()
        fun start() {
            val back = compose.activity.onBackPressedDispatcher
            compose.runOnIdle { back.dispatchOnBackStarted(androidx.activity.BackEventCompat(0f, 120f, 0f, 0)) }
            compose.runOnIdle { back.dispatchOnBackProgressed(androidx.activity.BackEventCompat(180f, 120f, .5f, 0)) }
            compose.waitForIdle()
        }
        start()
        compose.activityRule.scenario.recreate()
        compose.onNodeWithText("Chuyển động").assertExists()
        start()
        val back = compose.activity.onBackPressedDispatcher
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnIdle { back.onBackPressed() }
            compose.mainClock.advanceTimeBy(32)
            compose.runOnIdle { back.onBackPressed() }
            compose.mainClock.advanceTimeBy(300)
        } finally { compose.mainClock.autoAdvance = true }
        compose.onNodeWithText("Hiển thị").assertHasClickAction()
    }

    @Test fun settingsPreviewReversesBeforeReturningToIndexThenHome() {
        val dispatcher = compose.activity.onBackPressedDispatcher
        compose.onNodeWithContentDescription("Cài đặt").performClick()
        val index = compose.onRoot().captureToImage().toPixelMap()
        val display = compose.onNodeWithText("Hiển thị")
        // Back restores focus to the selected row, changing its pixels after the preview.
        val sampleTop = display.fetchSemanticsNode().boundsInRoot.bottom.roundToInt()
        display.performClick()
        val detail = compose.onRoot().captureToImage().toPixelMap()
        fun matchesIndex(): Int {
            val current = compose.onRoot().captureToImage().toPixelMap()
            var matches = 0
            for (y in sampleTop until index.height * 3 / 4 step 3) {
                for (x in 0 until index.width step 3) {
                    if (kotlin.math.abs(index[x,y].red - detail[x,y].red) > .25f && current[x,y] == index[x,y]) matches++
                }
            }
            return matches
        }
        fun drag(progress: Float): Int {
            compose.runOnIdle { dispatcher.dispatchOnBackProgressed(androidx.activity.BackEventCompat(100f, 120f, progress, 0)) }
            compose.mainClock.advanceTimeBy(48)
            compose.onNodeWithText("Sao lưu").assertDoesNotExist()
            return matchesIndex()
        }
        compose.mainClock.autoAdvance = false
        try {
            repeat(2) { attempt ->
                compose.runOnIdle { dispatcher.dispatchOnBackStarted(androidx.activity.BackEventCompat(0f, 120f, 0f, 0)) }
                val early = drag(.15f)
                val held = drag(.5f)
                val reversed = drag(.25f)
                assertTrue("Index pixels $early/$held/$reversed", early > 0 && held > reversed && reversed > early)
                compose.runOnIdle { if (attempt == 0) dispatcher.dispatchOnBackCancelled() else dispatcher.onBackPressed() }
                if (attempt == 0) {
                    compose.mainClock.advanceTimeBy(200)
                    assertEquals(0, matchesIndex())
                } else {
                    val frames = List(14) {
                        compose.mainClock.advanceTimeByFrame()
                        matchesIndex()
                    }
                    val settled = frames.last()
                    assertTrue("Index never settled: $frames", settled > held)
                    assertTrue("Index flashed during Back: $frames", frames.zipWithNext().all { (before, after) ->
                        after >= before - settled / 20
                    })
                }
            }
        } finally { compose.mainClock.autoAdvance = true }
        compose.onNodeWithText("Hiển thị").assertHasClickAction()
        compose.runOnIdle { dispatcher.onBackPressed() }
        compose.onNodeWithContentDescription("Cài đặt").assertIsDisplayed()
    }

    private fun systemBackGesture(width: Int, height: Int, right: Boolean, commit: Boolean, onHeld: () -> Unit = {}) {
        val automation = endpoint.instrumentation.uiAutomation
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, fraction: Float) {
            val x = 1f + fraction * (width - 2)
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                if (right) width - x else x, height * .45f, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try { assertTrue(automation.injectInputEvent(event, true)) } finally { event.recycle() }
        }
        send(MotionEvent.ACTION_DOWN, 0f)
        try {
            for (step in 1..24) send(MotionEvent.ACTION_MOVE, step / 48f)
            compose.waitForIdle()
            onHeld()
            // Retreat to the edge to cancel. A tiny swipe can register as a tap on the row underneath.
            if (!commit) for (step in 23 downTo 1) send(MotionEvent.ACTION_MOVE, step / 48f)
        } finally { send(MotionEvent.ACTION_UP, if (commit) .5f else 0f) }
    }

    @Test fun systemEdgeProgressOnSettingsCategory() {
        val app = endpoint.app
        val api = android.os.Build.VERSION.SDK_INT
        org.junit.Assume.assumeTrue(api >= 35 && android.provider.Settings.Secure.getInt(app.contentResolver, "navigation_mode", 0) == 2)
        org.junit.Assume.assumeTrue(android.provider.Settings.Global.getFloat(app.contentResolver, "animator_duration_scale", 1f) == 1f)
        val original = runBlocking { app.preferences.backup.first().settings.motion }
        try {
            runBlocking { app.preferences.update { it.copy(settings = it.settings.copy(motion = "standard")) } }
            compose.onNodeWithContentDescription("Cài đặt").performClick()
            val index = compose.onRoot().captureToImage().toPixelMap()
            for (right in listOf(false, true)) {
                compose.onNodeWithText("Hiển thị").performClick()
                val detail = compose.onRoot().captureToImage().toPixelMap()
                for (commit in listOf(false, true)) {
                    var same = 0
                    systemBackGesture(index.width, index.height, right, commit) {
                        val held = compose.onRoot().captureToImage().toPixelMap()
                        for (y in index.height / 5 until index.height * 3 / 4 step 4) {
                            for (x in 0 until index.width / 4 step 4) {
                                if (kotlin.math.abs(index[x,y].red - detail[x,y].red) > .25f && held[x,y] == index[x,y]) same++
                            }
                        }
                    }
                    android.util.Log.i("SystemBackProbe", "API=$api gesture standard Settings right=$right commit=$commit heldIndexPixels=$same")
                    assertTrue("No Settings index visible during held system Back", same > 20)
                    if (commit) compose.waitUntil(5000) { compose.onAllNodesWithText("Sao lưu").fetchSemanticsNodes().isNotEmpty() }
                    else compose.onNodeWithText("Chuyển động").assertExists()
                }
                compose.onNodeWithText("Hiển thị").assertHasClickAction()
            }
        } finally { runBlocking { app.preferences.update { it.copy(settings = it.settings.copy(motion = original)) } } }
    }
    @Test fun switchesTabsAndReturnsFromSettings() {
        compose.onNodeWithContentDescription("Tìm kiếm").performClick()
        compose.onNodeWithText("Từ khóa").assertIsDisplayed().performClick()
        val forums = compose.onNodeWithContentDescription("Diễn đàn")
        val window = compose.activity.window
        val ime = WindowInsetsCompat.Type.ime()
        fun keyboardVisible() = compose.runOnIdle {
            ViewCompat.getRootWindowInsets(window.decorView)?.isVisible(ime)
        }
        // Search autofocus can show the keyboard after the field and tab first appear.
        // A cold emulator can need several seconds to display the IME.
        compose.waitUntil("Search keyboard hides the forum tab", 15_000) {
            keyboardVisible() == true && !forums.isDisplayed()
        }
        compose.runOnIdle { WindowCompat.getInsetsController(window, window.decorView).hide(ime) }
        compose.waitUntil("Forum tab returns after keyboard dismissal", 5_000) {
            keyboardVisible() == false && forums.isDisplayed()
        }
        forums.performClick()
        val settings = compose.onNodeWithContentDescription("Cài đặt")
        compose.waitUntil("Forum settings visible after leaving Search", 5_000) { settings.isDisplayed() }
        settings.performClick()
        compose.onNodeWithText("Hiển thị").performClick()
        compose.onNodeWithText("Ẩn thanh trạng thái").performScrollTo().assertIsDisplayed()
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Hiển thị").assertIsDisplayed()
        if (android.os.Build.VERSION.SDK_INT >= 36 &&
            android.provider.Settings.Secure.getInt(endpoint.app.contentResolver, "navigation_mode", 0) == 2) {
            val metrics = compose.activity.resources.displayMetrics
            systemBackGesture(metrics.widthPixels, metrics.heightPixels, right = false, commit = false)
            compose.onNodeWithText("Hiển thị").assertIsDisplayed()
        }
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithContentDescription("Tài khoản").performClick()
        compose.onNodeWithText("Cài đặt").performClick()
        compose.onNodeWithText("Sao lưu").performScrollTo().performClick()
        compose.onNodeWithText("Xuất cài đặt, bộ lọc và sticker").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Quay lại").performClick()
        compose.onNodeWithText("Sao lưu").assertHasClickAction()
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Bộ lọc").assertIsDisplayed()
    }

    @Test fun rootHasFourDestinationsAndSecondaryLatestEntry() {
        compose.onNodeWithContentDescription("Diễn đàn").assertIsDisplayed().assertIsSelected()
        compose.onNodeWithContentDescription("Hộp thư").assertIsDisplayed()
        compose.waitUntil(5000) {
            compose.onAllNodesWithContentDescription("Chọn mục vị trí 1").fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodesWithContentDescription("Đang tải vị trí 1").fetchSemanticsNodes().isNotEmpty()
        }
        val chooseFirst = compose.onAllNodesWithContentDescription("Chọn mục vị trí 1")
            .fetchSemanticsNodes().isNotEmpty()
        if (chooseFirst) {
            compose.onNodeWithContentDescription("Chọn mục vị trí 1").assertIsDisplayed()
            compose.onNodeWithContentDescription("Chọn mục vị trí 2").assertIsDisplayed()
            compose.onNodeWithContentDescription("Chọn mục vị trí 1").performClick()
            compose.onNodeWithText("Chọn mục").assertIsDisplayed()
            val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
            fun pressBack() {
                android.os.ParcelFileDescriptor.AutoCloseInputStream(
                    automation.executeShellCommand("input keyevent KEYCODE_BACK")
                ).use { it.readBytes() }
            }
            pressBack()
            compose.waitUntil(5000) {
                compose.onAllNodesWithText("Chỉnh sửa").fetchSemanticsNodes().isNotEmpty()
            }
            pressBack()
            compose.waitUntil(5000) {
                compose.onAllNodesWithText("Chỉnh sửa").fetchSemanticsNodes().isEmpty()
            }
        } else {
            compose.onNodeWithContentDescription("Đang tải vị trí 1").assertIsDisplayed()
            compose.onNodeWithContentDescription("Đang tải vị trí 2").assertIsDisplayed()
        }
        compose.onNodeWithText("Bài mới").assertIsDisplayed().performClick()
        compose.waitUntil(5000) {
            compose.onAllNodes(hasText("Bài mới") and SemanticsMatcher.keyIsDefined(
                androidx.compose.ui.semantics.SemanticsProperties.Heading)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription("Diễn đàn").assertIsSelected()
        compose.onNodeWithContentDescription("Hộp thư").performClick()
        compose.onNodeWithContentDescription("Hộp thư").assertIsSelected()
    }

    @Test fun rapidSettingsTapsPushOnceAndMotionSurvivesRecreation() {
        val scenario = compose.activityRule.scenario
        val app = compose.activity.application as TuiVozApplication
        val original = runBlocking { app.preferences.backup.first().settings.motion }
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        fun shell(command: String): String =
            android.os.ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))
                .bufferedReader().use { it.readText().trim() }
        val originalScale = shell("settings get global animator_duration_scale")
        try {
            runBlocking { app.preferences.update { it.copy(settings = it.settings.copy(motion = "standard")) } }
            val openSettings = compose.onNodeWithContentDescription("Cài đặt").fetchSemanticsNode()
                .config[androidx.compose.ui.semantics.SemanticsActions.OnClick].action
            compose.runOnIdle { requireNotNull(openSettings).invoke(); openSettings.invoke() }
            compose.onNodeWithText("Hiển thị").performClick()
            compose.onNodeWithText("Chuyển động").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Mặc định").assertIsSelected()
            compose.onNodeWithText("Tối giản").performScrollTo().performClick()
            compose.onNodeWithText("Tối giản").assertIsSelected()
            compose.onNodeWithText("Khi chuyển trang, chỉ dùng hiệu ứng mờ nhẹ.").performScrollTo().assertIsDisplayed()
            shell("settings put global animator_duration_scale 0")
            compose.waitUntil(5_000) {
                compose.onAllNodesWithText("Hệ thống đang tắt hiệu ứng chuyển động.").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Tối giản").assertIsSelected()
            assertEquals("minimal", runBlocking { app.preferences.backup.first().settings.motion })
            compose.onNodeWithText("Tắt").performScrollTo().performClick().assertIsSelected()
            // Stay clear of the end: the transient save notice disappears on recreation.
            val viewport = compose.onNode(hasScrollAction() and !hasScrollToIndexAction())
            fun scrollRange() = viewport.fetchSemanticsNode().config[
                androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange]
            val range = scrollRange()
            val delta = range.maxValue() / 3f - range.value()
            viewport.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.ScrollBy) { it(0f, delta) }
            val offset = scrollRange().value()
            assertTrue(offset > 0f)
            scenario.recreate()
            compose.onNodeWithText("Tắt").assertIsSelected()
            assertEquals(offset, scrollRange().value(), 1f)
            assertEquals("off", runBlocking { app.preferences.backup.first().settings.motion })
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            compose.onNodeWithText("Hiển thị").assertHasClickAction()
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            compose.onNodeWithContentDescription("Cài đặt").assertIsDisplayed()
        } finally {
            if (originalScale == "null") shell("settings delete global animator_duration_scale")
            else shell("settings put global animator_duration_scale $originalScale")
            runBlocking { app.preferences.update { it.copy(settings = it.settings.copy(motion = original)) } }
        }
    }

    @Test fun fullscreenSwitchChangesWindowInsetsAndSurvivesRecreation() {
        val scenario = compose.activityRule.scenario
        val app = compose.activity.application as TuiVozApplication
        val original = runBlocking { app.preferences.backup.first().settings }
        fun waitForStatusBar(visible: Boolean) {
            compose.waitUntil(5000) {
                var observed: Boolean? = null
                scenario.onActivity { activity ->
                    observed = ViewCompat.getRootWindowInsets(activity.window.decorView)
                        ?.isVisible(WindowInsetsCompat.Type.statusBars())
                }
                observed == visible
            }
        }
        try {
            runBlocking { app.preferences.update { it.copy(settings = it.settings.copy(hideStatusBar = true, autoHideTopBar = true)) } }
            waitForStatusBar(false)
            compose.onNodeWithContentDescription("Cài đặt").performClick()
            compose.onNodeWithText("Hiển thị").performClick()
            val settingsViewport = compose.onNode(hasScrollAction() and !hasScrollToIndexAction())
            val hiddenBounds = settingsViewport.fetchSemanticsNode().boundsInWindow
            compose.onNodeWithText("Ẩn thanh trạng thái").performScrollTo().performClick()
            waitForStatusBar(true)
            var statusHeight = 0
            var hasCutout = false
            scenario.onActivity {
                val insets = requireNotNull(ViewCompat.getRootWindowInsets(it.window.decorView))
                statusHeight = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
                hasCutout = insets.displayCutout != null
            }
            if (!hasCutout) {
                val shownBounds = settingsViewport.fetchSemanticsNode().boundsInWindow
                assertEquals(statusHeight.toFloat(), hiddenBounds.height - shownBounds.height, with(compose.density) { 1.dp.toPx() })
                assertEquals(hiddenBounds.bottom, shownBounds.bottom)
            }
            compose.onNodeWithText("Tự ẩn thanh tiêu đề khi cuộn").assertIsOn()
            scenario.recreate()
            waitForStatusBar(true)
            compose.onNodeWithText("Tự ẩn thanh tiêu đề khi cuộn").performScrollTo().performClick()
            compose.onNodeWithText("Ẩn thanh trạng thái").performScrollTo().assertIsOff().performClick()
            waitForStatusBar(false)
            compose.onNodeWithText("Tự ẩn thanh tiêu đề khi cuộn").assertIsOff()
            scenario.moveToState(Lifecycle.State.CREATED)
            scenario.moveToState(Lifecycle.State.RESUMED)
            waitForStatusBar(false)
            scenario.onActivity { it.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
            compose.waitUntil(5000) {
                var landscape = false
                scenario.onActivity {
                    landscape = it.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
                }
                landscape
            }
            waitForStatusBar(false)
            compose.onNodeWithText("Tự ẩn thanh tiêu đề khi cuộn").assertIsOff()
        } finally {
            scenario.onActivity { it.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
            runBlocking {
                app.preferences.update { it.copy(settings = it.settings.copy(
                    hideStatusBar = original.hideStatusBar, autoHideTopBar = original.autoHideTopBar
                )) }
            }
        }
    }
}
