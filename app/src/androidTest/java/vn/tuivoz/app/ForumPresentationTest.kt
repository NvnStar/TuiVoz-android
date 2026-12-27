package vn.tuivoz.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.contextmenu.provider.*
import androidx.compose.foundation.text.contextmenu.data.*
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import kotlin.math.roundToInt
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import coil3.annotation.DelicateCoilApi
import coil3.asImage
import okhttp3.ResponseBody.Companion.toResponseBody
import vn.tuivoz.app.data.api.ApiOrigin
import vn.tuivoz.app.data.api.TuiVozRepository
import vn.tuivoz.app.data.preferences.DisplayPreferences
import vn.tuivoz.app.data.api.ThreadEntry
import vn.tuivoz.app.data.api.PostActionFields
import vn.tuivoz.app.data.api.PostEntry
import vn.tuivoz.app.ui.components.ForumThreadRow
import vn.tuivoz.app.ui.components.ForumTopBar
import vn.tuivoz.app.ui.components.LoadingSkeleton
import vn.tuivoz.app.ui.components.ReadError
import vn.tuivoz.app.ui.components.SignInFeedback
import vn.tuivoz.app.ui.components.SignInRecovery
import vn.tuivoz.app.ui.components.SkeletonKind
import vn.tuivoz.app.ui.components.ThreadTitle
import vn.tuivoz.app.ui.components.LocalOpenPost
import vn.tuivoz.app.ui.components.LocalOpenRoute
import vn.tuivoz.app.navigation.TuiVozRoute
import vn.tuivoz.app.ui.components.LocalOpenMember
import vn.tuivoz.app.ui.components.ThreadPostCard
import vn.tuivoz.app.ui.components.PostContent
import vn.tuivoz.app.ui.components.ReadOnlyFocus
import vn.tuivoz.app.ui.components.LocalReadOnlyFocus
import vn.tuivoz.app.ui.components.dismissReadOnlySelection
import vn.tuivoz.app.ui.theme.LocalForumPalette
import vn.tuivoz.app.ui.theme.ForumPalette
import vn.tuivoz.app.ui.theme.TuiVozTheme
import vn.tuivoz.app.ui.theme.forumProseStyle
import vn.tuivoz.app.ui.screens.ThreadDetailScreen
import vn.tuivoz.app.ui.screens.InboxScreen

class ForumPresentationTest {
    @get:Rule val compose = createComposeRule()

    @Test fun protectedDecodeRetryDownloadsAndReusesReplacement() {
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val png = java.io.ByteArrayOutputStream().apply {
            android.graphics.Bitmap.createBitmap(32, 16, android.graphics.Bitmap.Config.ARGB_8888)
                .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, this)
        }.toByteArray()
        val origin = ApiOrigin.fromBuild("https://attachment-${System.nanoTime()}.invalid")
        val repo = TuiVozRepository(origin, transport = okhttp3.Interceptor { chain ->
            check(chain.request().url.encodedPath == "/api/attachment-download")
            val bytes = if (calls.incrementAndGet() == 1) byteArrayOf(1, 2) else png
            okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                .code(200).message("OK").body(bytes.toResponseBody()).build()
        })
        val visible = mutableStateOf(true)
        compose.setContent {
            CompositionLocalProvider(LocalEndpointRepository provides repo) {
                TuiVozTheme(DisplayPreferences(dataSaving = "off")) {
                    if (visible.value) PostContent("[ATTACH]55[/ATTACH]")
                }
            }
        }
        val retry = compose.onNode(hasText("Thử tải lại ảnh") or hasContentDescription("Thử tải lại ảnh"))
        val image = compose.onNode(hasContentDescription("Ảnh bài viết") and hasClickAction())
        compose.waitUntil(8000) { retry.isDisplayed() }
        assertEquals(1, calls.get())
        retry.performClick()
        compose.waitUntil(8000) { image.isDisplayed() || retry.isDisplayed() }
        assertEquals(2, calls.get())
        image.assertIsDisplayed()
        compose.runOnIdle { visible.value = false }
        compose.runOnIdle { visible.value = true }
        compose.waitUntil(8000) { image.isDisplayed() }
        assertEquals(2, calls.get())
    }

    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
    @Test fun readOnlySelectionDismissal() {
        val first = "First second third"
        val second = "Other post"
        val showing = java.util.concurrent.atomic.AtomicBoolean()
        compose.setContent {
            val observer = androidx.compose.runtime.remember {
                object : TextContextMenuProvider {
                    override suspend fun showTextContextMenu(dataProvider: TextContextMenuDataProvider) {
                        try {
                            androidx.compose.runtime.snapshotFlow { dataProvider.data().components.map { it.key } }.collect { keys ->
                                showing.set(TextContextMenuKeys.CopyKey in keys)
                                android.util.Log.i("ReaderTest", "copy=${showing.get()} all=${TextContextMenuKeys.SelectAllKey in keys}")
                            }
                        } finally { showing.set(false) }
                    }
                }
            }
            val state = androidx.compose.runtime.remember { ReadOnlyFocus() }
            CompositionLocalProvider(LocalTextContextMenuToolbarProvider provides observer, LocalReadOnlyFocus provides state) {
                Column(Modifier.width(300.dp).height(360.dp).testTag("gutter").dismissReadOnlySelection(state)) {
                    PostContent(first)
                    PostContent(second)
                }
            }
        }
        val text = compose.onNodeWithText(first)
        text.performTouchInput { click() }
        compose.runOnIdle { assertFalse(showing.get()) }
        for ((index, away) in listOf(text, compose.onNodeWithText(second), compose.onNodeWithTag("gutter")).withIndex()) {
            text.performTouchInput { longClick(centerLeft + androidx.compose.ui.geometry.Offset(12f, 0f)) }
            compose.waitUntil(3000) { showing.get() }
            away.performTouchInput { click(centerRight - androidx.compose.ui.geometry.Offset(8f, 0f)) }
            compose.waitForIdle()
            assertFalse("Selection retained for tap $index", showing.get())
        }
    }

    @Test fun themeSwitchesAndKeepsRepresentativePairsReadable() {
        val appearance = mutableStateOf("light")
        val color = mutableStateOf("voz")
        var checks = emptyList<Pair<Color, Color>>()
        var header = Color.Unspecified
        var systemDark = false
        compose.setContent {
            systemDark = isSystemInDarkTheme()
            TuiVozTheme(DisplayPreferences(appearance = appearance.value, color = color.value)) {
                val palette = LocalForumPalette.current
                val scheme = MaterialTheme.colorScheme
                header = palette.header
                checks = listOf(
                    palette.onHeader to palette.header, palette.onSection to palette.section,
                    palette.text to palette.canvas, palette.secondaryText to palette.quote,
                    palette.accent to palette.selected, palette.text to palette.content,
                    palette.threadTitle to palette.content, palette.threadTitle to palette.selected,
                    palette.secondaryText to palette.content, palette.secondaryText to palette.selected,
                    scheme.onPrimary to scheme.primary, scheme.onSecondaryContainer to scheme.secondaryContainer,
                    scheme.onTertiaryContainer to scheme.tertiaryContainer, scheme.onError to scheme.error,
                    scheme.onSurface to scheme.surfaceColorAtElevation(6.dp)
                )
            }
        }
        for ((name, value) in listOf("light" to ("light" to 0xFF363D45), "dark" to ("dark" to 0xFF181A1B))) {
            compose.runOnIdle { appearance.value = value.first; color.value = "voz" }
            compose.runOnIdle {
                assertEquals(Color(value.second), header)
                checks.forEach { (foreground, background) ->
                    val a = foreground.luminance() + .05f
                    val b = background.luminance() + .05f
                    assertTrue("$name $foreground on $background", maxOf(a, b) / minOf(a, b) >= 4.5f)
                }
            }
        }
        compose.runOnIdle { appearance.value = "dark"; color.value = "catppuccin_mocha" }
        compose.runOnIdle { assertEquals(Color(0xFF11111B), header) }
        compose.runOnIdle { appearance.value = "system" }
        compose.runOnIdle { assertEquals(Color(if (systemDark) 0xFF11111B else 0xFF363D45), header) }
        compose.runOnIdle { color.value = "voz" }
        compose.runOnIdle { assertEquals(Color(if (systemDark) 0xFF181A1B else 0xFF363D45), header) }
    }

    @Test fun longVietnameseTitleWrapsInOneLayoutAndKeepsItsText() {
        val title = "Xin hỏi các bạn về cách đọc chủ đề dài trên điện thoại ở chế độ chữ lớn"
        val text = "[thắc mắc] $title"
        compose.setContent {
            TuiVozTheme(DisplayPreferences(uiSize = 160)) {
                Box(Modifier.width(200.dp)) {
                    ThreadTitle(title, "[thắc mắc]", 16, MaterialTheme.typography.bodyLarge)
                }
            }
        }
        val result = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(result) }
        val layout = result.single()
        assertTrue(layout.lineCount > 2)
        assertEquals(layout.getLineLeft(0), layout.getLineLeft(1), .1f)
        assertTag(compose.onNodeWithText(text), "[thắc mắc]", Color.Black, Color(0xFFFFCC00))
    }

    @Test fun mochaBadgeKeepsOneLabelOnHighlightedUnreadThread() {
        val title = "[thắc mắc] Hỏi về máy ảnh"
        var opened = 0
        compose.setContent {
            TuiVozTheme(DisplayPreferences(appearance = "dark", color = "catppuccin_mocha")) {
                ForumThreadRow(ThreadEntry(1, title, "Minh", unread = true, prefix = "thắc mắc", prefixId = 16),
                    highlighted = true) { opened++ }
            }
        }
        val node = compose.onNodeWithText(title, useUnmergedTree = true)
        val pink = Color(0xFFF5C2E7)
        assertTag(node, "[thắc mắc]", pink, pink.copy(alpha = .15f).compositeOver(Color(0xFF1E1E2E)))
        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        assertEquals(FontWeight.Bold, layout.layoutInput.style.fontWeight)
        assertEquals(1, layout.lineCount)
        assertTrue(layout.getBoundingBox(title.indexOf("Hỏi")).left > layout.placeholderRects.single()!!.right)
        compose.onAllNodes(hasText("thắc mắc", substring = true)).assertCountEquals(1)
        node.performTouchInput { click(layout.placeholderRects.single()!!.center) }
        compose.runOnIdle { assertEquals(1, opened) }
    }

    @Test fun oversizedPrefixStaysInColumnAndRetainsFullAccessibleTitle() {
        val token = "a".repeat(140)
        val prefix = "nhãn ".repeat(12).trim()
        compose.setContent {
            TuiVozTheme(DisplayPreferences(uiSize = 200)) {
                Column(Modifier.width(180.dp)) {
                    ThreadTitle("", null, null, MaterialTheme.typography.bodyLarge)
                    ThreadTitle(token, prefix, null, MaterialTheme.typography.titleMedium, maxLines = 3)
                }
            }
        }
        compose.onNodeWithText("Chủ đề không có tiêu đề").assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText("[$prefix] $token").assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        val slot = checkNotNull(layout.placeholderRects.single())
        assertTrue(slot.left >= 0 && slot.right <= layout.size.width)
        assertTrue(layout.getLineEnd(1, visibleEnd = true) > prefix.length + 3)
        assertTrue(layout.isLineEllipsized(2))
    }

    @Test fun everyPrefixUsesItsThemeColorsAndMeetsTextContrast() {
        val appearance = mutableStateOf("light")
        val colorMode = mutableStateOf("voz")
        lateinit var palette: ForumPalette
        compose.setContent { TuiVozTheme(DisplayPreferences(appearance = appearance.value, color = colorMode.value)) { palette = LocalForumPalette.current } }
        data class Colors(val ids: List<Long>, val text: Long, val fill: Long, val mocha: Long)
        val groups = listOf(
            Colors(listOf(4, 8, 15, 21), 0xFFFFFFFF, 0xFF008000, 0xFFA6E3A1),
            Colors(listOf(5, 9, 14, 20), 0xFFFFFFFF, 0xFFE00000, 0xFFF38BA8),
            Colors(listOf(6, 10, 17, 22), 0xFFFFFFFF, 0xFF4169E1, 0xFF89B4FA),
            Colors(listOf(7, 11), 0xFF000000, 0xFFFFCC00, 0xFFFAB387),
            Colors(listOf(16), 0xFF000000, 0xFFFFCC00, 0xFFF5C2E7),
            Colors(listOf(12), 0xFF23497B, 0xFFDFE7F6, 0xFF89B4FA),
            Colors(listOf(13), 0xFF8A3D00, 0xFFFFE0CC, 0xFFFAB387),
            Colors(listOf(18, 99), 0xFFFFFFFF, 0xFF757575, 0xFFBAC2DE),
            Colors(listOf(19), 0xFFFFFFFF, 0xFF666600, 0xFFF9E2AF)
        )
        val dark = listOf(0xFF8BD39A, 0xFFFF9D9D, 0xFF96BFFD, 0xFFFFCC55, 0xFFFFCC55,
            0xFF8AB4F8, 0xFFFFAE78, 0xFFB9C2CE, 0xFFCBDB87)
        for ((mode, appearanceValue, colorValue) in listOf(Triple("light", "light", "voz"), Triple("dark", "dark", "voz"),
            Triple("amoled", "amoled", "voz"), Triple("dark", "dark", "material_you"), Triple("mocha", "dark", "catppuccin_mocha"))) {
            compose.runOnIdle { appearance.value = appearanceValue; colorMode.value = colorValue }
            compose.runOnIdle {
                for ((index, group) in groups.withIndex()) for (id in group.ids) {
                    val colors = palette.prefix(id)
                    if (mode == "light") {
                        assertEquals(Color(group.text), colors.foreground)
                        assertEquals(Color(group.fill), colors.background)
                        assertNotEquals(colors.background, colors.border)
                    } else {
                        val accent = Color(if (mode == "mocha") group.mocha else dark[index])
                        val base = Color(if (mode == "mocha") 0xFF1E1E2E else 0xFF202324)
                        assertEquals(accent, colors.foreground)
                        assertEquals(accent.copy(alpha = .15f).compositeOver(base), colors.background)
                        assertEquals(accent.copy(alpha = .45f).compositeOver(base), colors.border)
                    }
                    val light = colors.foreground.luminance() + .05f
                    val fill = colors.background.luminance() + .05f
                    assertTrue("$mode prefix $id contrast", maxOf(light, fill) / minOf(light, fill) >= 4.5f)
                }
                assertEquals(palette.prefix(18), palette.prefix(null))
            }
        }
    }

    @Test fun threadRowsPutTheTitleAtTheColumnStartAheadOfStarter() {
        val appearance = mutableStateOf("light")
        val colorMode = mutableStateOf("voz")
        val title = compose.onNodeWithText("[thảo luận] Bài ví dụ", useUnmergedTree = true)
        compose.setContent {
            TuiVozTheme(DisplayPreferences(appearance = appearance.value, color = colorMode.value)) {
                Box(Modifier.width(320.dp)) {
                    ForumThreadRow(ThreadEntry(47, "Bài ví dụ", "Thành viên mẫu", prefix = "thảo luận", prefixId = 12)) {}
                }
            }
        }
        val starter = compose.onNodeWithText("Thành viên mẫu", useUnmergedTree = true)
        val titleBounds = title.getUnclippedBoundsInRoot()
        val starterBounds = starter.getUnclippedBoundsInRoot()
        assertEquals(titleBounds.left, starterBounds.left)
        assertTrue(titleBounds.top < starterBounds.top)
        assertTag(title, "[thảo luận]", Color(0xFF23497B), Color(0xFFDFE7F6))
        compose.onAllNodesWithText("Thành viên mẫu", useUnmergedTree = true).assertCountEquals(1)
        compose.runOnIdle { appearance.value = "dark"; colorMode.value = "catppuccin_mocha" }
        assertTag(title, "[thảo luận]", Color(0xFF89B4FA),
            Color(0xFF89B4FA).copy(alpha = .15f).compositeOver(Color(0xFF1E1E2E)))
        val layouts = mutableListOf<TextLayoutResult>()
        title.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertEquals(Color(0xFFCDD6F4), layouts.single().layoutInput.style.color)
    }

    @OptIn(ExperimentalTestApi::class)
    private fun assertTag(node: SemanticsNodeInteraction, label: String, color: Color, fill: Color) {
        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        val slot = layout.layoutInput.placeholders.single()
        assertEquals(0, slot.start)
        assertEquals(label, layout.layoutInput.text.text.substring(slot.start, slot.end))
        val bounds = checkNotNull(layout.placeholderRects.single())
        val pixels = node.captureToImage().toPixelMap()
        val left = bounds.left.roundToInt()
        val top = bounds.top.roundToInt()
        val middle = bounds.center.y.roundToInt()
        val inset = with(compose.density) { 3.dp.roundToPx() }
        fun close(a: Color, b: Color) = maxOf(kotlin.math.abs(a.red - b.red),
            kotlin.math.abs(a.green - b.green), kotlin.math.abs(a.blue - b.blue)) < .025f
        assertTrue("badge fill", close(fill, pixels[left + inset, middle]))
        assertFalse("rounded corner", close(fill, pixels[left, top]))
        val borderMiddle = with(compose.density) { 1.dp.roundToPx() / 2 }
        assertFalse("outline", close(fill, pixels[left + borderMiddle, middle]))
        assertTrue("label glyphs", (top until bounds.bottom.toInt()).any { y ->
            (left + inset until bounds.right.toInt() - inset).any { x -> close(color, pixels[x, y]) }
        })
    }

    @Test fun nestedWatchedThreadUsesTheSameTitleAndPrefixStyle() {
        ForumReadFixture { path ->
            if (path.startsWith("/api/v1/watched")) 200 to """{"threads":[{"Thread":{
                "thread_id":30,"title":"Bài theo dõi","prefix":"thảo luận","prefix_id":12,"username":"Tác giả mẫu"}}]}"""
            else 404 to "{}"
        }.use { fixture ->
            compose.setContent {
                TuiVozTheme(DisplayPreferences(appearance = "light")) { InboxScreen(fixture.repository, initial = "watched") }
            }
            val title = "[thảo luận] Bài theo dõi"
            compose.waitUntil(5000) { compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
            assertTag(compose.onNodeWithText(title, useUnmergedTree = true), "[thảo luận]", Color(0xFF23497B), Color(0xFFDFE7F6))
        }
    }

    @Test fun loadingRegionHasOneAnnouncementAndRetryReplacesAnError() {
        val phase = mutableStateOf("loading")
        compose.setContent {
            TuiVozTheme(DisplayPreferences(appearance = "dark", color = "catppuccin_mocha")) {
                Column(Modifier.height(320.dp)) {
                    when (phase.value) {
                        "loading" -> LoadingSkeleton(SkeletonKind.Threads)
                        "error" -> ReadError("Không tải được danh sách.") { phase.value = "loading" }
                        "success" -> Text("Chủ đề thử nghiệm")
                        else -> Text("Chưa có chủ đề.")
                    }
                }
            }
        }
        val loading = compose.onNodeWithContentDescription("Đang tải…")
        loading.assertIsDisplayed().assertHasNoClickAction()
        compose.onAllNodesWithContentDescription("Đang tải…", useUnmergedTree = true).assertCountEquals(1)
        compose.runOnIdle { phase.value = "error" }
        loading.assertDoesNotExist()
        compose.onNodeWithText("Không tải được danh sách.").assert(SemanticsMatcher.expectValue(
            androidx.compose.ui.semantics.SemanticsProperties.LiveRegion, androidx.compose.ui.semantics.LiveRegionMode.Polite))
        compose.onNodeWithText("Thử lại").assertHeightIsAtLeast(48.dp).performClick()
        loading.assertIsDisplayed()
        compose.runOnIdle { phase.value = "success" }
        compose.onNodeWithText("Chủ đề thử nghiệm").assertIsDisplayed()
        compose.runOnIdle { phase.value = "empty" }
        compose.onNodeWithText("Chưa có chủ đề.").assertIsDisplayed()
        loading.assertDoesNotExist()
    }

    @Test fun actualReaderShowsForumHeadingTitleHeaderAndFloatingSkip() {
        val thread = mutableStateOf(42L)
        val width = mutableIntStateOf(320)
        val textScale = mutableIntStateOf(100)
        val direction = mutableStateOf(LayoutDirection.Ltr)
        val title = "[thắc mắc] Tiêu đề chủ đề dài để kiểm tra cách đọc trên điện thoại"
        ForumReadFixture { path ->
            val id = path.substringBefore('?').trimEnd('/').substringAfterLast('/')
            if (path.startsWith("/api/v1/threads")) {
                val forum = if (id == "42") ""","Forum":{"title":"Điểm báo"}""" else ""
                val post1 = if (id == "42")
                    """{"post_id":1,"User":{"user_id":7,"username":"Người viết","message_count":12,"reaction_score":34,"register_date":1704067200},
                        "post_date":1700000000,"position":0,"message":"Nội dung mẫu${"\\nDòng để cuộn".repeat(70)}"}"""
                else """{"post_id":1,"username":"Người viết","message":"Nội dung mẫu${"\\nDòng để cuộn".repeat(70)}"}"""
                200 to """{"thread":{"thread_id":$id,"title":"${title.substringAfter("] ")}",
                    "prefix":"thắc mắc","prefix_id":16,"can_reply":${id == "42"}$forum},
                    "posts":[$post1,
                    {"post_id":2,"username":"Người viết","message":"Bài sau${"\\nDòng để cuộn".repeat(70)}"}],
                    "pagination":{"last_page":474}}"""
            } else if (path == "/api/v1/auth/status") 200 to """{"loggedIn":true,"me":{"user_id":70,"username":"An"}}"""
            else 200 to "{}"
        }.use { fixture ->
            compose.setContent {
                TuiVozTheme(DisplayPreferences(appearance = "light", uiSize = textScale.intValue)) {
                    CompositionLocalProvider(LocalLayoutDirection provides direction.value) {
                        Box(Modifier.width(width.intValue.dp).fillMaxHeight()) {
                            ThreadDetailScreen(fixture.repository, thread.value, initialPage = 1, onReply = { _, _ -> })
                        }
                    }
                }
            }
            val reply = hasContentDescription("Trả lời chủ đề")
            compose.waitUntil(10000) {
                compose.onAllNodes(reply).fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithText("Điểm báo").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onAllNodes(reply).onLast().assertIsDisplayed().assertIsEnabled()
            fun height(node: SemanticsNodeInteraction) = node.getUnclippedBoundsInRoot().let { it.bottom - it.top }
            val forumHeading = compose.onNodeWithText("Điểm báo")
            forumHeading.assertIsDisplayed().assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
                .assertHasNoClickAction()
            val titleNode = compose.onNodeWithText(title)
            titleNode.assertIsDisplayed().assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
                .assertHasNoClickAction()
            assertTag(compose.onNodeWithText(title, useUnmergedTree = true), "[thắc mắc]", Color.Black, Color(0xFFFFCC00))
            compose.onAllNodesWithText("Nội dung mẫu", substring = true).onFirst().assertIsDisplayed()
            compose.onNodeWithText("Bài viết").assertExists()
            compose.onNodeWithText("12").assertExists()
            compose.onNodeWithText("Điểm").assertExists()
            compose.onNodeWithText("34").assertExists()
            compose.onNodeWithText("Tham gia").assertExists()
            val skip = compose.onNodeWithContentDescription("Bài tiếp theo")
            val controlHeight = with(compose.density) { 52.dp.roundToPx().toDp().value }
            assertEquals(controlHeight, height(skip).value, .01f)
            compose.onAllNodesWithContentDescription("Trang sau").assertCountEquals(1)
            compose.onNodeWithContentDescription("Thao tác chủ đề").assertIsDisplayed()
            skip.assertIsEnabled()
            compose.onNodeWithText("Tiêu đề chủ đề").assertDoesNotExist()
            compose.runOnIdle { width.intValue = 375 }
            skip.assertIsDisplayed().assertIsEnabled()
            assertEquals(controlHeight, height(skip).value, .01f)
            compose.runOnIdle { width.intValue = 200; textScale.intValue = 160; direction.value = LayoutDirection.Rtl }
            compose.waitUntil(10000) { compose.onAllNodesWithText("Điểm báo").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("Đến trang, Trang 1 trên 474").assertIsDisplayed()
            compose.onNodeWithContentDescription("Trang sau").assertDoesNotExist()
            skip.assertIsDisplayed().assertIsEnabled()
            assertEquals(controlHeight, height(skip).value, .01f)
            compose.runOnIdle { width.intValue = 320; textScale.intValue = 100; direction.value = LayoutDirection.Ltr }
            val list = compose.onNode(hasScrollToIndexAction())
            list.performTouchInput { swipeUp(durationMillis = 500) }
            compose.waitUntil(5000) { compose.onAllNodesWithText("Điểm báo").fetchSemanticsNodes().isEmpty() }
            skip.assertDoesNotExist()
            compose.onNodeWithText(title).assertDoesNotExist()
            compose.onAllNodesWithContentDescription("Trang sau").assertCountEquals(0)
            list.performTouchInput { swipeDown(durationMillis = 500) }
            compose.waitUntil(5000) { compose.onAllNodesWithText("Điểm báo").fetchSemanticsNodes().isNotEmpty() }
            compose.waitForIdle()
            skip.assertIsDisplayed()
            compose.runOnIdle { thread.value = 43L }
            compose.waitUntil(10000) {
                compose.onAllNodesWithText("Chủ đề").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodes(reply).fetchSemanticsNodes().isEmpty()
            }
            compose.onNodeWithText("Chủ đề").assertIsDisplayed()
            compose.onAllNodes(reply).assertCountEquals(0)
            assertEquals(controlHeight, height(skip).value, .01f)
        }
    }


    @Test fun typeRolesScaleWithUiSizeWhileProseFollowsPostSize() {
        val uiSize = mutableIntStateOf(100)
        val postSize = mutableIntStateOf(100)
        var roles: List<Float> = emptyList()
        var prose = 0f to 0f
        compose.setContent {
            TuiVozTheme(DisplayPreferences(uiSize = uiSize.intValue, postSize = postSize.intValue)) {
                val typography = MaterialTheme.typography
                roles = listOf(
                    typography.headlineSmall.fontSize.value,
                    typography.titleLarge.fontSize.value,
                    typography.titleMedium.fontSize.value,
                    typography.bodyLarge.fontSize.value,
                    typography.bodyMedium.fontSize.value,
                    typography.bodySmall.fontSize.value,
                    typography.labelLarge.fontSize.value,
                    typography.labelMedium.fontSize.value
                )
                val style = forumProseStyle()
                prose = style.fontSize.value to style.lineHeight.value
            }
        }
        compose.runOnIdle {
            assertEquals(listOf(22f, 20f, 16f, 16f, 14f, 13f, 14f, 12f), roles)
            assertEquals(16f to 24f, prose)
        }
        compose.runOnIdle { uiSize.intValue = 200 }
        compose.runOnIdle {
            assertEquals(listOf(44f, 40f, 32f, 32f, 28f, 26f, 28f, 24f), roles)
            assertEquals(16f to 24f, prose)
        }
        compose.runOnIdle { uiSize.intValue = 100; postSize.intValue = 200 }
        compose.runOnIdle {
            assertEquals(16f, roles[3])
            assertEquals(32f to 48f, prose)
        }
        compose.runOnIdle { uiSize.intValue = 150; postSize.intValue = 120 }
        compose.runOnIdle {
            assertEquals(24f, roles[3])
            assertEquals(19.2f, prose.first, 0.001f)
            assertEquals(28.8f, prose.second, 0.001f)
        }
    }

    @Test fun phoneReaderProseUsesFullWidthMinusGutterAt320And375() {
        val width = mutableIntStateOf(320)
        val message = "Đoạn văn không thụt lề để đo bề rộng tối đa của vùng đọc trên điện thoại."
        ForumReadFixture { path ->
            if (path.startsWith("/api/v1/threads")) 200 to """{"thread":{"thread_id":42,"title":"Đo bề rộng","Forum":{"title":"Điểm báo"},"can_reply":false},
                "posts":[{"post_id":1,"username":"Tác giả","message":${kotlinx.serialization.json.JsonPrimitive(message)}}],
                "pagination":{"last_page":1}}"""
            else 200 to "{}"
        }.use { fixture ->
            compose.setContent {
                TuiVozTheme(DisplayPreferences(appearance = "light")) {
                    Box(Modifier.requiredWidth(width.intValue.dp).fillMaxHeight()) {
                        ThreadDetailScreen(fixture.repository, 42, initialPage = 1, onReply = { _, _ -> })
                    }
                }
            }
            compose.waitUntil(10000) {
                compose.onAllNodesWithText(message).fetchSemanticsNodes().isNotEmpty()
            }
            fun measuredMaxWidth(): Int {
                val results = mutableListOf<TextLayoutResult>()
                compose.onNodeWithText(message, useUnmergedTree = true)
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
                return results.first().layoutInput.constraints.maxWidth
            }
            fun expectedMaxWidth(): Int = with(compose.density) { (width.intValue - 24).dp.roundToPx() }
            assertTrue(kotlin.math.abs(measuredMaxWidth() - expectedMaxWidth()) <= 1)
            compose.runOnIdle { width.intValue = 375 }
            compose.waitForIdle()
            assertTrue(kotlin.math.abs(measuredMaxWidth() - expectedMaxWidth()) <= 1)
            compose.runOnIdle { width.intValue = 600 }
            compose.waitUntil(5000) { measuredMaxWidth() > with(compose.density) { 400.dp.toPx() } }
            assertTrue("At 600 dp the reader keeps a side rail", measuredMaxWidth() < with(compose.density) { 600.dp.toPx() })
        }
    }

    @Test fun forumPresentationsFollowResolvedIdentity() {
        val presentation = mutableStateOf(vn.tuivoz.app.ui.navigation.ForumPresentation.STANDARD)
        val title = "Tiêu đề kiểm tra"
        compose.setContent {
                TuiVozTheme(DisplayPreferences(appearance = "light")) {
                Box(Modifier.width(320.dp)) {
                    ForumThreadRow(
                        ThreadEntry(42, title, "Người viết", date = 1_700_000_000),
                        nowSeconds = 1_700_000_060,
                        presentation = presentation.value,
                        onOpen = {}
                    )
                }
            }
        }
        fun layout(text: String): TextLayoutResult {
            val results = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(text, useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
            return results.first()
        }
        val standardTitle = layout(title).layoutInput.style.fontSize.value
        val standardMeta = layout("1 phút trước").layoutInput.style.fontWeight
        compose.runOnIdle { presentation.value = vn.tuivoz.app.ui.navigation.ForumPresentation.NEWS }
        assertEquals(standardTitle, layout(title).layoutInput.style.fontSize.value)
        assertEquals(FontWeight.Normal, layout("1 phút trước").layoutInput.style.fontWeight)
        compose.runOnIdle { presentation.value = vn.tuivoz.app.ui.navigation.ForumPresentation.CHAT }
        assertEquals(standardTitle, layout(title).layoutInput.style.fontSize.value)
        assertEquals(FontWeight.SemiBold, layout("1 phút trước").layoutInput.style.fontWeight)
        assertEquals(standardMeta, FontWeight.Normal)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun signedInAccountDestinationsAcceptKeyboardActivation() {
        val actions = mutableListOf<String>()
        ForumReadFixture { 200 to """{"loggedIn":true,"me":{"user_id":54,"username":"Test"},"accounts":[]}""" }.use { fixture ->
            val services = fixture.accountServices()
            lateinit var input: androidx.compose.ui.input.InputModeManager
            compose.setContent {
                input = androidx.compose.ui.platform.LocalInputModeManager.current
                CompositionLocalProvider(LocalEndpointServices provides services) {
                    TuiVozTheme {
                        vn.tuivoz.app.ui.screens.AccountScreen(onBookmarks = { actions.add("saved") },
                            onWatched = { actions.add("watched") })
                    }
                }
            }
            compose.waitUntil(5000) { compose.onAllNodesWithText("Tài khoản đã xác minh").fetchSemanticsNodes().isNotEmpty() }
            compose.runOnIdle { input.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard) }
            compose.onAllNodesWithTag("category-chevron", useUnmergedTree = true).assertCountEquals(4)
            for (label in listOf("Đã lưu", "Đang theo dõi")) {
                val row = compose.onNodeWithText(label).performScrollTo().assertIsEnabled()
                row.performSemanticsAction(SemanticsActions.RequestFocus)
                row.assertIsFocused().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Enter) }
            }
            compose.runOnIdle { assertEquals(listOf("saved", "watched"), actions) }
        }
    }

    @Test fun guestAccountKeepsPublicActionsAndDisablesPrivateDestinations() {
        var clicks = 0
        ForumReadFixture { 200 to """{"loggedIn":false,"me":null,"accounts":[]}""" }.use { fixture ->
            val services = fixture.accountServices()
            compose.setContent {
                CompositionLocalProvider(LocalEndpointServices provides services) {
                    TuiVozTheme {
                        vn.tuivoz.app.ui.screens.AccountScreen(onSettings = { clicks++ }, onFilters = { clicks++ },
                            onBookmarks = { clicks++ }, onWatched = { clicks++ })
                    }
                }
            }
            compose.waitUntil(5000) { compose.onAllNodesWithText("Khách đã xác minh").fetchSemanticsNodes().isNotEmpty() }
            for (label in listOf("Cài đặt", "Bộ lọc")) {
                compose.onNodeWithText(label).performScrollTo().assertIsEnabled().performClick()
            }
            for (label in listOf("Đã lưu", "Đang theo dõi")) {
                compose.onNodeWithText(label).performScrollTo().assertIsNotEnabled().performTouchInput { click() }
            }
            compose.runOnIdle { assertEquals(2, clicks) }
        }
    }

    @Test fun selectionPreservesRowStartsAndMirrorsOnlyTheReadingStripe() {
        val reading = mutableStateOf(false)
        val direction = mutableStateOf(LayoutDirection.Ltr)
        compose.setContent {
            TuiVozTheme {
                CompositionLocalProvider(LocalLayoutDirection provides direction.value) {
                    ForumThreadRow(ThreadEntry(42, "Title", "Author", filterFields = mapOf("user_id" to "7")),
                        highlighted = true, selected = reading.value, startGutter = 8.dp) {}
                }
            }
        }
        for (dir in LayoutDirection.entries) {
            compose.runOnIdle { direction.value = dir; reading.value = false }
            fun starts() = listOf(compose.onNodeWithText("Title", useUnmergedTree = true), compose.onNode(
                hasClickAction() and hasText("Author").not() and hasText("Title").not()
            )).map { node ->
                val bounds = node.getUnclippedBoundsInRoot()
                if (dir == LayoutDirection.Ltr) bounds.left else bounds.right
            }
            fun edges() = compose.onRoot().captureToImage().toPixelMap().let {
                if (dir == LayoutDirection.Ltr) it[1, 8] to it[it.width - 2, 8]
                else it[it.width - 2, 8] to it[1, 8]
            }
            val before = starts()
            val highlight = edges()
            assertEquals(highlight.first, highlight.second)
            compose.runOnIdle { reading.value = true }
            assertEquals(before, starts())
            val selected = edges()
            assertTrue(selected.first != selected.second)
            assertEquals(highlight.second, selected.second)
        }
    }

    @Test fun forumRowsKeepAvatarTargetAndUseReducedStartGutter() {
        val startGutter = mutableIntStateOf(8)
        var opened: Long? = null
        compose.setContent {
            TuiVozTheme {
                CompositionLocalProvider(LocalOpenMember provides { opened = it }) {
                    Box(Modifier.width(320.dp)) {
                        ForumThreadRow(
                            ThreadEntry(42, "Tiêu đề kiểm tra", "An", date = 1_700_000_000,
                                filterFields = mapOf("user_id" to "7", "reply_count" to "40")),
                            nowSeconds = 1_700_000_060, onOpenLatestPage = {},
                            gutter = 12.dp,
                            startGutter = startGutter.intValue.dp,
                            onOpen = {}
                        )
                    }
                }
            }
        }
        val reducedStart = compose.onNodeWithText("Tiêu đề kiểm tra", useUnmergedTree = true).getUnclippedBoundsInRoot().left.value
        compose.runOnIdle { startGutter.intValue = 12 }
        val defaultStart = compose.onNodeWithText("Tiêu đề kiểm tra", useUnmergedTree = true).getUnclippedBoundsInRoot().left.value
        assertEquals(4f, defaultStart - reducedStart, .5f)
        fun bounds(text: String) = compose.onNodeWithText(text, useUnmergedTree = true).getUnclippedBoundsInRoot()
        val title = bounds("Tiêu đề kiểm tra")
        val author = bounds("An")
        val avatar = bounds("A")
        val avatarCenter = (avatar.top + avatar.bottom) / 2
        val avatarShift = with(compose.density) { 1.dp.roundToPx().toDp().value }
        assertEquals(24f + avatarShift, avatarCenter.value, .5f)
        assertEquals(2f, (avatarCenter - avatarShift.dp - (title.top + title.bottom) / 2).value, 1f)
        assertEquals(48f, author.top.value, 1f)
        val rowBottom = compose.onRoot().getUnclippedBoundsInRoot().bottom
        val trailingGap = rowBottom - author.bottom
        assertTrue("Space below metadata including divider: $trailingGap", trailingGap in 12.dp..17.dp)
        compose.onNodeWithText("Tiêu đề kiểm tra").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(320.dp)
        assertTrue(author.top - title.bottom in 0.dp..19.dp)
        assertEquals(author.top.value, bounds("1 phút trước").top.value, 1f)
        assertEquals(author.top.value, bounds("40 trả lời").top.value, 1f)
        compose.onNode(lastPageRow("Tiêu đề kiểm tra")).assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText("A").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText("An").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(7L, opened) }
    }

    @Test fun rowGuttersMetadataAndAuthorBoundsAreIndependent() {
        var opens = 0
        val latest = mutableListOf<Int>()
        val members = mutableListOf<Long>()
        val direction = mutableStateOf(LayoutDirection.Ltr)
        val valid = mutableStateOf(true)
        compose.setContent {
            TuiVozTheme {
                CompositionLocalProvider(LocalLayoutDirection provides direction.value,
                    LocalOpenMember provides { members += it }) {
                    Column(Modifier.width(320.dp).verticalScroll(rememberScrollState())) {
                        ForumThreadRow(ThreadEntry(11, "Tap row", "An", date = 100,
                            filterFields = mapOf("reply_count" to "40", "user_id" to if (valid.value) "7" else "0")),
                            nowSeconds = 160, onOpenLatestPage = { latest += it }) { opens++ }
                        repeat(20) { Text("Other content $it") }
                    }
                }
            }
        }
        val row = compose.onNode(lastPageRow("Tap row"))
        for (dir in LayoutDirection.entries) {
            compose.runOnIdle { direction.value = dir; valid.value = true; opens = 0; members.clear() }
            assertEquals("Mở chủ đề", row.fetchSemanticsNode().config[SemanticsActions.OnClick].label)
            row.performTouchInput {
                click(centerLeft + androidx.compose.ui.geometry.Offset(3f, 0f))
                click(centerRight - androidx.compose.ui.geometry.Offset(3f, 0f))
                click(androidx.compose.ui.geometry.Offset(if (dir == LayoutDirection.Ltr) 28f else width - 28f, height - 5f))
            }
            for (label in listOf("Tap row", "1 phút trước", "40 trả lời", "An", "A")) {
                compose.onNodeWithText(label, useUnmergedTree = true).performTouchInput { click() }
            }
            // Blank space inside the old 48 dp username target belongs to the thread.
            val name = compose.onNodeWithText("An", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val origin = row.fetchSemanticsNode().boundsInRoot.topLeft
            row.performTouchInput {
                val center = name.center - origin
                click(center.copy(y = center.y - 19.dp.toPx()))
                click(center.copy(y = center.y + 19.dp.toPx()))
                val beside = if (dir == LayoutDirection.Ltr) name.left + 38.dp.toPx() else name.right - 38.dp.toPx()
                click(center.copy(x = beside - origin.x))
            }
            compose.runOnIdle { assertEquals(listOf(7L, 7L), members); valid.value = false }
            for (label in listOf("An", "A")) {
                compose.onNodeWithText(label, useUnmergedTree = true).performTouchInput { click(); longClick() }
            }
            compose.runOnIdle { assertEquals(9, opens); assertEquals(2, members.size); assertTrue(latest.isEmpty()) }
        }
        row.performTouchInput { swipeUp() }
        compose.runOnIdle { assertEquals(9, opens); assertTrue(latest.isEmpty()) }
    }

    @Test fun forumHeadingKeepsItsStartWhenActionsAreAdded() {
        compose.setContent {
            TuiVozTheme {
                Column(Modifier.width(375.dp)) {
                    ForumTopBar("Board", onUp = {})
                    ForumTopBar("Board with actions", onUp = {}, onSearch = {}, onSettings = {})
                }
            }
        }
        val plain = compose.onNodeWithText("Board").getUnclippedBoundsInRoot()
        val actions = compose.onNodeWithText("Board with actions").getUnclippedBoundsInRoot()
        assertEquals(plain.left.value, actions.left.value, .5f)
    }

    @OptIn(DelicateCoilApi::class)
    @Test fun quotedImagesOpenOnlyAfterSuccessAndViewerUsesInlinePainter() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val previous = coil3.SingletonImageLoader.get(context)
        val requests = java.util.concurrent.atomic.AtomicInteger()
        val bitmap = android.graphics.Bitmap.createBitmap(200, 60, android.graphics.Bitmap.Config.ARGB_8888)
        val loader = coil3.ImageLoader.Builder(context).components {
            add(object : coil3.intercept.Interceptor {
                override suspend fun intercept(chain: coil3.intercept.Interceptor.Chain): coil3.request.ImageResult {
                    requests.incrementAndGet()
                    return coil3.request.SuccessResult(bitmap.asImage(), chain.request, coil3.decode.DataSource.MEMORY)
                }
            })
        }.build()
        coil3.SingletonImageLoader.setUnsafe(loader)
        try {
            compose.setContent {
                TuiVozTheme(DisplayPreferences(dataSaving = "off", proxyImages = false)) {
                    Column(Modifier.width(320.dp).verticalScroll(rememberScrollState())) {
                        PostContent("""[QUOTE="A, post: 42"]Edited one[IMG alt="First image"]https://images.invalid/a.png[/IMG][/QUOTE]
                            [QUOTE="A, post: 42"]Edited two[IMG alt="Second image"]https://images.invalid/b.png[/IMG][/QUOTE]""")
                    }
                }
            }
            compose.onNodeWithText("Edited one", substring = true).assertExists()
            compose.onNodeWithText("Edited two", substring = true).assertExists()
            compose.onNodeWithText("Mở ảnh trong trình duyệt").assertDoesNotExist()
            val first = compose.onNode(hasContentDescription("First image") and hasClickAction())
            compose.waitUntil(5000) { requests.get() == 2 && first.isDisplayed() }
            first.performClick()
            compose.onNodeWithContentDescription("Phóng to").performClick()
            compose.onNodeWithContentDescription("Đặt lại").performClick()
            compose.onNodeWithContentDescription("Đóng").performClick()
            compose.onNodeWithContentDescription("Đóng").assertDoesNotExist()
            compose.onNodeWithContentDescription("Second image").assertHasClickAction()
            assertEquals(2, requests.get())
        } finally { coil3.SingletonImageLoader.setUnsafe(previous); loader.shutdown() }
    }

    @OptIn(DelicateCoilApi::class)
    @Test fun imagesExposeDistinctAuthorLabelsAndFallbackDescriptions() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val previous = coil3.SingletonImageLoader.get(context)
        val loader = coil3.ImageLoader.Builder(context).components {
            add(object : coil3.intercept.Interceptor {
                override suspend fun intercept(chain: coil3.intercept.Interceptor.Chain): coil3.request.ImageResult = kotlinx.coroutines.awaitCancellation()
            })
        }.build()
        coil3.SingletonImageLoader.setUnsafe(loader)
        try {
            compose.setContent {
                CompositionLocalProvider(LocalMediaPreferencesReady provides true) {
                    TuiVozTheme(DisplayPreferences(dataSaving = "off")) {
                        PostContent("""[IMG alt="Ảnh thứ nhất"]https://images.invalid/one.png[/IMG]
                            [IMG alt='Ảnh thứ hai']https://images.invalid/two.png[/IMG]
                            [IMG]https://images.invalid/three.png[/IMG]
                            [IMG alt="  "]https://images.invalid/four.png[/IMG]""")
                    }
                }
            }
            compose.onNodeWithContentDescription("Ảnh thứ nhất").assertExists()
            compose.onNodeWithContentDescription("Ảnh thứ hai").assertExists()
            compose.onAllNodesWithContentDescription("Ảnh bài viết").assertCountEquals(2)
        } finally { coil3.SingletonImageLoader.setUnsafe(previous); loader.shutdown() }
    }

    @Test fun quoteBodyAndReplyHaveNoStructuralBlankLines() {
        compose.setContent {
            TuiVozTheme { PostContent("[QUOTE=Lan]\nQuoted text\n[/QUOTE]\n\nReply") }
        }
        val quote = compose.onNodeWithText("Quoted text").assertIsDisplayed().getUnclippedBoundsInRoot()
        val reply = compose.onNodeWithText("Reply").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertEquals(20f, (reply.top - quote.bottom).value, 1f)
    }

    @Test fun vozLinksRouteInternallyAndUseReaderJumpsForPosts() {
        val routes = mutableListOf<TuiVozRoute>()
        val posts = mutableListOf<Long>()
        compose.setContent {
            TuiVozTheme(DisplayPreferences(dataSaving = "on")) {
                CompositionLocalProvider(LocalOpenRoute provides { routes.add(it) }, LocalOpenPost provides { posts.add(it) }) {
                    vn.tuivoz.app.ui.components.ExternalLinkHost { Column {
                        PostContent("[url=https://voz.vn/t/chuyen.42/page-2/]Chủ đề[/url]")
                        PostContent("https://voz.vn/f/tin.14/")
                        PostContent("[url=https://voz.vn/posts/72/]Bài viết[/url]")
                        PostContent("""[EMBED content="thread-43"]https://voz.vn/t/chuyen.43/page-3/[/EMBED]""")
                        PostContent("""[EMBED content="post-72"]https://example.org/p/72[/EMBED]""")
                    } }
                }
            }
        }
        compose.onNodeWithText("Mở nội dung trong trình duyệt").assertIsDisplayed()
        for (text in listOf("Chủ đề", "https://voz.vn/f/tin.14/", "Bài viết", "Mở chủ đề #43")) {
            compose.onNodeWithText(text).performTouchInput { click() }
        }
        compose.runOnIdle {
            assertEquals(listOf(TuiVozRoute.Thread(42, 2), TuiVozRoute.Forum(14), TuiVozRoute.Thread(43, 3)), routes)
            assertEquals(listOf(72L), posts)
        }
        compose.onNodeWithText("Liên kết bên ngoài").assertDoesNotExist()
        compose.onNodeWithText("Mở nội dung trong trình duyệt").performTouchInput { longClick() }
        compose.onNodeWithText("https://example.org/p/72").assertIsDisplayed()
        compose.onNodeWithText("Hủy").performClick()
    }

    @OptIn(DelicateCoilApi::class)
    @Test fun blockPhotosNeverOverlapMixedProseAndKeepNoInlinePlaceholders() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val previous = coil3.SingletonImageLoader.get(context)
        val bitmap = android.graphics.Bitmap.createBitmap(320, 80, android.graphics.Bitmap.Config.ARGB_8888)
        val loader = coil3.ImageLoader.Builder(context).components {
            add(object : coil3.intercept.Interceptor {
                override suspend fun intercept(chain: coil3.intercept.Interceptor.Chain) =
                    coil3.request.SuccessResult(bitmap.asImage(), chain.request, coil3.decode.DataSource.MEMORY)
            })
        }.build()
        coil3.SingletonImageLoader.setUnsafe(loader)
        try {
            compose.setContent {
                TuiVozTheme(DisplayPreferences(uiSize = 200, postSize = 200, dataSaving = "off")) {
                    Column(Modifier.width(320.dp)) {
                        PostContent("Before [IMG alt=Photo]https://images.invalid/a.png[/IMG] after")
                    }
                }
            }
            val image = compose.onNode(hasContentDescription("Photo") and hasClickAction())
            compose.waitUntil(5000) { image.isDisplayed() }
            val before = compose.onNodeWithText("Before", substring = true, useUnmergedTree = true)
            val after = compose.onNodeWithText("after", substring = true, useUnmergedTree = true)
            val beforeBounds = before.getUnclippedBoundsInRoot()
            val imageBounds = image.getUnclippedBoundsInRoot()
            val afterBounds = after.getUnclippedBoundsInRoot()
            assertTrue(beforeBounds.bottom <= imageBounds.top)
            assertTrue(imageBounds.bottom <= afterBounds.top)
            for (text in listOf(before, after)) {
                val layouts = mutableListOf<TextLayoutResult>()
                text.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                assertTrue(layouts.single().placeholderRects.isEmpty())
            }
        } finally { coil3.SingletonImageLoader.setUnsafe(previous); loader.shutdown() }
    }

    @OptIn(DelicateCoilApi::class)
    @Test fun adjacentBlockPhotosStayOrderedClickableAndSeparateFromProse() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val previous = coil3.SingletonImageLoader.get(context)
        val bitmap = android.graphics.Bitmap.createBitmap(320, 80, android.graphics.Bitmap.Config.ARGB_8888)
        val loader = coil3.ImageLoader.Builder(context).components {
            add(object : coil3.intercept.Interceptor {
                override suspend fun intercept(chain: coil3.intercept.Interceptor.Chain) =
                    coil3.request.SuccessResult(bitmap.asImage(), chain.request, coil3.decode.DataSource.MEMORY)
            })
        }.build()
        coil3.SingletonImageLoader.setUnsafe(loader)
        try {
            compose.setContent {
                TuiVozTheme(DisplayPreferences(dataSaving = "off", imageDownload = true)) {
                    Column(Modifier.width(320.dp)) {
                        PostContent("Lead [IMG alt=One]https://images.invalid/1.png[/IMG][IMG alt=Two]https://images.invalid/2.png[/IMG][IMG alt=Three]https://images.invalid/3.png[/IMG] tail")
                    }
                }
            }
            val images = listOf("One", "Two", "Three").map { label ->
                compose.onNode(hasContentDescription(label) and hasClickAction())
            }
            compose.waitUntil(5000) { images.all { it.isDisplayed() } }
            val bounds = images.map { it.getUnclippedBoundsInRoot() }
            assertTrue(bounds[0].bottom <= bounds[1].top)
            assertTrue(bounds[1].bottom <= bounds[2].top)
            val lead = compose.onNodeWithText("Lead", substring = true, useUnmergedTree = true).getUnclippedBoundsInRoot()
            val tail = compose.onNodeWithText("tail", substring = true, useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertTrue(lead.bottom <= bounds[0].top)
            assertTrue(bounds[2].bottom <= tail.top)
            for (image in images) {
                image.performClick()
                compose.onNodeWithContentDescription("Đóng").assertIsDisplayed().performClick()
            }
        } finally { coil3.SingletonImageLoader.setUnsafe(previous); loader.shutdown() }
    }

    @OptIn(DelicateCoilApi::class)
    @Test fun explicitStickerStaysInlineBetweenWordsAndOpensViewerWithDownload() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val previous = coil3.SingletonImageLoader.get(context)
        val bitmap = android.graphics.Bitmap.createBitmap(48, 48, android.graphics.Bitmap.Config.ARGB_8888)
        val loader = coil3.ImageLoader.Builder(context).components {
            add(object : coil3.intercept.Interceptor {
                override suspend fun intercept(chain: coil3.intercept.Interceptor.Chain) =
                    coil3.request.SuccessResult(bitmap.asImage(), chain.request, coil3.decode.DataSource.MEMORY)
            })
        }.build()
        coil3.SingletonImageLoader.setUnsafe(loader)
        try {
            compose.setContent {
                TuiVozTheme(DisplayPreferences(dataSaving = "off", imageDownload = true)) {
                    Column(Modifier.width(320.dp)) {
                        PostContent("Before [IMG size=\"80x80\" alt=Sticker]https://images.invalid/s.png[/IMG] after")
                    }
                }
            }
            val sticker = compose.onNode(hasContentDescription("Sticker") and hasClickAction())
            compose.waitUntil(5000) { sticker.isDisplayed() }
            val text = compose.onNodeWithText("Before", substring = true, useUnmergedTree = true)
            val layouts = mutableListOf<TextLayoutResult>()
            text.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.single()
            assertEquals(1, layout.lineCount)
            assertEquals(1, layout.placeholderRects.size)
            val textBounds = text.getUnclippedBoundsInRoot()
            val stickerBounds = sticker.getUnclippedBoundsInRoot()
            assertTrue(stickerBounds.left > textBounds.left && stickerBounds.right < textBounds.right)
            assertTrue(stickerBounds.top >= textBounds.top && stickerBounds.bottom <= textBounds.bottom)
            sticker.performClick()
            compose.onNodeWithContentDescription("Lưu ảnh…").assertIsDisplayed()
            compose.onNodeWithContentDescription("Đóng").performClick()
        } finally { coil3.SingletonImageLoader.setUnsafe(previous); loader.shutdown() }
    }

    @OptIn(DelicateCoilApi::class)
    @Test fun repeatedImagesAndSmiliesFlowInTheSameParagraphAndOpenInViewer() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val previous = coil3.SingletonImageLoader.get(context)
        val bitmap = android.graphics.Bitmap.createBitmap(320, 20, android.graphics.Bitmap.Config.ARGB_8888)
        val loader = coil3.ImageLoader.Builder(context).components {
            add(object : coil3.intercept.Interceptor {
                override suspend fun intercept(chain: coil3.intercept.Interceptor.Chain) =
                    coil3.request.SuccessResult(bitmap.asImage(), chain.request, coil3.decode.DataSource.MEMORY)
            })
        }.build()
        coil3.SingletonImageLoader.setUnsafe(loader)
        try {
            ForumReadFixture { 200 to """{"smilies":[{"codes":[":ops:"],"image_url":"https://images.invalid/ops.png"}]}""" }.use { fixture ->
                val services = fixture.accountServices()
                compose.setContent {
                    CompositionLocalProvider(LocalEndpointServices provides services) {
                        TuiVozTheme(DisplayPreferences(dataSaving = "off", imageDownload = true)) {
                            Column(Modifier.width(320.dp)) {
                                PostContent("Text :ops: end\nWord" + "[IMG]https://images.invalid/a.gif[/IMG]".repeat(5))
                            }
                        }
                    }
                }
                val images = compose.onAllNodes(hasContentDescription("Ảnh bài viết") and hasClickAction())
                compose.waitUntil(5000) { images.fetchSemanticsNodes().size == 5 &&
                    compose.onAllNodesWithContentDescription(":ops:", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
                val layouts = mutableListOf<TextLayoutResult>()
                compose.onNodeWithText("Word", substring = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                assertEquals(1, layouts.single().placeholderRects.size)
                val boxes = images.fetchSemanticsNodes().map { it.boundsInRoot }
                fun intersects(a: androidx.compose.ui.geometry.Rect, b: androidx.compose.ui.geometry.Rect) =
                    a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom
                for (i in boxes.indices) for (j in i + 1 until boxes.size) {
                    assertTrue(!intersects(boxes[i], boxes[j]))
                    assertTrue(boxes[i].top <= boxes[j].top)
                }
                images[1].performClick()
                compose.onNodeWithContentDescription("Lưu ảnh…").assertIsDisplayed()
                compose.onNodeWithContentDescription("Đóng").performClick()
            }
        } finally { coil3.SingletonImageLoader.setUnsafe(previous); loader.shutdown() }
    }

    @OptIn(DelicateCoilApi::class)
    @Test fun inlineImageWaitsForConsentAndKeepsItsPlaceAcrossRetry() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val previous = coil3.SingletonImageLoader.get(context)
        val requests = java.util.concurrent.atomic.AtomicInteger()
        val bitmap = android.graphics.Bitmap.createBitmap(320, 48, android.graphics.Bitmap.Config.ARGB_8888)
        val loader = coil3.ImageLoader.Builder(context).components {
            add(object : coil3.intercept.Interceptor {
                override suspend fun intercept(chain: coil3.intercept.Interceptor.Chain): coil3.request.ImageResult {
                    if (requests.incrementAndGet() <= 2) return coil3.request.ErrorResult(
                        null, chain.request, java.io.IOException("offline"))
                    return coil3.request.SuccessResult(bitmap.asImage(), chain.request, coil3.decode.DataSource.MEMORY)
                }
            })
        }.build()
        coil3.SingletonImageLoader.setUnsafe(loader)
        try {
            compose.setContent {
                TuiVozTheme(DisplayPreferences(dataSaving = "on", imageDownload = false)) {
                    Column(Modifier.width(320.dp)) {
                        PostContent("Before [IMG alt=Photo]https://images.invalid/retry.gif[/IMG] after")
                    }
                }
            }
            val load = compose.onNodeWithText("Tải ảnh").assertIsDisplayed()
            assertEquals(0, requests.get())
            load.performTouchInput { click() }
            val retry = compose.onNodeWithText("Thử tải lại ảnh")
            compose.waitUntil(5000) { retry.isDisplayed() }
            val retryBounds = retry.getUnclippedBoundsInRoot()
            retry.performTouchInput { click() }
            compose.waitUntil(5000) { requests.get() == 2 && retry.isDisplayed() }
            compose.waitForIdle()
            assertEquals(retryBounds, retry.getUnclippedBoundsInRoot())
            retry.performTouchInput { click() }
            val image = compose.onNode(hasContentDescription("Photo") and hasClickAction())
            compose.waitUntil(5000) { image.isDisplayed() }
            val imageBounds = image.getUnclippedBoundsInRoot()
            assertEquals(48f, (imageBounds.bottom - imageBounds.top).value, 1f)
            image.performTouchInput { click() }
            compose.onNodeWithContentDescription("Lưu ảnh…").assertDoesNotExist()
            compose.onNodeWithContentDescription("Đóng").performClick()
            assertEquals(3, requests.get())
        } finally { coil3.SingletonImageLoader.setUnsafe(previous); loader.shutdown() }
    }

    @Test fun quoteHeadersHideMetadataAndLongQuotesCollapse() {
        var opened: Long? = null
        val longBody = "Dòng trích dẫn dài\n".repeat(60)
        val content = "[QUOTE=\"Tên, post: 42, member: 15\"]$longBody[/QUOTE]" +
            "[QUOTE=\"Ngoài, post: 7\"][QUOTE=\"Trong, member: 5\"][b]Nội dung ngắn[/b][/QUOTE][/QUOTE]" +
            "[QUOTE=\"Ngắn\"][media=youtube]abc123[/media][/QUOTE]"
        compose.setContent {
            TuiVozTheme {
                CompositionLocalProvider(LocalOpenPost provides { opened = it }) {
                    Column(Modifier.width(320.dp).verticalScroll(rememberScrollState())) { PostContent(content) }
                }
            }
        }
        val source = compose.onNodeWithContentDescription("Tên đã viết: Bài viết #42")
        source.assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle { assertEquals(42L, opened) }
        compose.onNodeWithContentDescription("Ngoài đã viết: Bài viết #7").assertExists()
        compose.onNodeWithText("Trong đã viết:").assertExists()
        compose.onNodeWithText("Ngắn đã viết:").assertExists()
        compose.onNodeWithText("Nội dung ngắn").assertExists()
        compose.onNodeWithText("Mở youtube trong trình duyệt").assertExists()
        compose.onAllNodesWithText("post:", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("member:", substring = true).assertCountEquals(0)
        compose.onAllNodesWithContentDescription("post:", substring = true).assertCountEquals(0)
        compose.onAllNodesWithContentDescription("member:", substring = true).assertCountEquals(0)
        compose.waitUntil(5000) { compose.onAllNodesWithText("Mở rộng trích dẫn").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText("Mở rộng trích dẫn").assertCountEquals(1)
        compose.onNodeWithText("Mở rộng trích dẫn").performScrollTo().performTouchInput { click(centerLeft + androidx.compose.ui.geometry.Offset(5f, 0f)) }
        compose.onNodeWithText("Thu gọn trích dẫn").performScrollTo().performTouchInput { click(centerRight - androidx.compose.ui.geometry.Offset(5f, 0f)) }
        compose.onNodeWithText("Mở rộng trích dẫn").performScrollTo().performTouchInput { click() }
        compose.onNodeWithText("Thu gọn trích dẫn").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Nội dung ngắn").assertExists()
        compose.onNodeWithText("Mở youtube trong trình duyệt").assertExists()
    }

    @Test fun proseLinksRenderInlineWithExternalAffordanceInsteadOfButtonPills() {
        compose.setContent {
                    TuiVozTheme(DisplayPreferences(appearance = "dark", color = "catppuccin_mocha")) {
                Column(Modifier.width(320.dp)) {
                    PostContent("Xem [url=https://example.com/a]trang mẫu[/url] và [url]https://example.com/raw[/url] [url=javascript:alert(1)]không an toàn[/url]")
                }
            }
        }
        compose.onNodeWithText("Xem trang mẫu ↗", substring = true).assertIsDisplayed()
        compose.onNodeWithText("https://example.com/raw ↗", substring = true).assertIsDisplayed()
        compose.onNodeWithText("không an toàn", substring = true).assertIsDisplayed()
        compose.onAllNodesWithText("không an toàn ↗", substring = true).assertCountEquals(0)
        val buttonRole = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)
        compose.onAllNodes(hasText("trang mẫu", substring = true) and buttonRole).assertCountEquals(0)
        compose.onAllNodes(hasText("https://example.com/raw", substring = true) and buttonRole).assertCountEquals(0)
    }

    @Test fun mixedQuoteBlocksHaveOrderedNonOverlappingBounds() {
        compose.setContent {
            TuiVozTheme {
                Column(Modifier.width(320.dp)) { PostContent("[QUOTE]Before[CODE]example[/CODE]After[/QUOTE]") }
            }
        }
        val before = compose.onNodeWithText("Before").getUnclippedBoundsInRoot()
        val code = compose.onNodeWithText("example").getUnclippedBoundsInRoot()
        val after = compose.onNodeWithText("After").getUnclippedBoundsInRoot()
        assertTrue(before.bottom <= code.top)
        assertTrue(code.bottom <= after.top)
    }

    @Test fun postCardShowsStatsProfileTargetAndKeepsFooterOutsideSnapshot() {
        val linked = mutableStateOf(true)
        val width = mutableStateOf(320.dp)
        val opened = mutableListOf<Long>()
        val density = androidx.compose.ui.unit.Density(compose.density.density, 1f)
        compose.setContent {
            TuiVozTheme {
                CompositionLocalProvider(LocalOpenMember provides { opened.add(it) },
                    androidx.compose.ui.platform.LocalDensity provides density) {
                    Box(Modifier.requiredWidth(width.value)) {
                        ThreadPostCard(
                            post = PostEntry(9, "Nguyễn Văn A", "Nội dung bài",
                                filterFields = mapOf(
                                    "message_count" to "12",
                                    "reaction_score" to "34",
                                    "register_date" to "1704067200"
                                ), date = 1700000000, edited = 1700000100, position = 4,
                                actions = PostActionFields(author = if (linked.value) 7 else null)),
                            snapshotModifier = Modifier.testTag("snapshot"),
                            footer = { Text("Chân bài") }
                        )
                    }
                }
            }
        }
        compose.onNodeWithText("Bài viết").assertExists()
        compose.onNodeWithText("12").assertExists()
        compose.onNodeWithText("Điểm").assertExists()
        compose.onNodeWithText("34").assertExists()
        compose.onNodeWithText("Tham gia").assertExists()
        compose.onNodeWithText("#5").assertExists()
        compose.onNodeWithText("Nguyễn Văn A").assertIsDisplayed()
        fun bounds(text: String) = compose.onNodeWithText(text, useUnmergedTree = true).getUnclippedBoundsInRoot()
        for (size in listOf(320.dp, 375.dp)) {
            compose.runOnIdle { width.value = size; linked.value = true }
            val username = bounds("Nguyễn Văn A")
            val stats = bounds("Bài viết")
            val avatar = compose.onNodeWithTag("stacked-avatar", true).getUnclippedBoundsInRoot()
            assertEquals(48f, (avatar.bottom - avatar.top).value, 1f)
            assertEquals(8f, (username.left - avatar.right).value, 1f)
            assertEquals(username.left.value, stats.left.value, 1f)
            assertTrue(username.top >= avatar.top - 1.dp && username.bottom <= stats.top)
            for (text in listOf("Bài viết", "12", "Điểm", "34", "Tham gia", "01/2024")) {
                val pair = bounds(text)
                assertEquals(stats.top.value, pair.top.value, 1f)
                assertTrue(pair.bottom <= avatar.bottom + 1.dp)
            }
            val attribution = bounds("#5")
            assertEquals(username.top.value, attribution.top.value, 1f)
            assertTrue(attribution.left >= username.right && bounds("Nội dung bài").top >= avatar.bottom)
            assertEquals(20f, (bounds("Nội dung bài").top - avatar.bottom).value, 1f)
            val edited = compose.onNodeWithText("Đã sửa", substring = true).getUnclippedBoundsInRoot()
            assertTrue(edited.top >= bounds("Nội dung bài").bottom && edited.bottom <= bounds("Chân bài").top)
            compose.onNodeWithTag("snapshot").assertWidthIsEqualTo(size)
            compose.onNodeWithText("Nguyễn Văn A").assertHasClickAction().performTouchInput { click() }
            compose.runOnIdle { assertEquals(listOf(7L), opened); opened.clear(); linked.value = false }
            val unlinked = listOf(bounds("Nguyễn Văn A"), bounds("Bài viết"))
            assertEquals(unlinked, listOf(username, stats))
            compose.onNodeWithText("Nguyễn Văn A").assertHasNoClickAction().performTouchInput { click() }
            compose.runOnIdle { assertTrue(opened.isEmpty()) }
        }
        compose.onNodeWithTag("snapshot").assertExists()
        compose.onNode(hasText("Nội dung bài") and hasAnyAncestor(hasTestTag("snapshot"))).assertExists()
        compose.onNode(hasText("Chân bài") and !hasAnyAncestor(hasTestTag("snapshot"))).assertExists()
    }

    @Test fun widePostCardKeepsTheAuthorRail() {
        val width = mutableStateOf(800.dp)
        val scale = mutableIntStateOf(100)
        compose.setContent {
            TuiVozTheme(DisplayPreferences(postSize = scale.intValue)) {
                Box(Modifier.requiredWidth(width.value).testTag("card-width")) {
                    ThreadPostCard(
                        post = PostEntry(9, "Nguyễn Văn A", "Nội dung bài", filterFields = mapOf(
                            "message_count" to "12", "reaction_score" to "34"
                        ), position = 4)
                    )
                }
            }
        }
        for (size in listOf(800.dp, 480.dp)) {
            compose.runOnIdle { width.value = size }
            compose.onNodeWithTag("card-width").assertWidthIsEqualTo(size)
            val username = compose.onNodeWithText("Nguyễn Văn A", true).getUnclippedBoundsInRoot()
            val stats = compose.onNodeWithText("Bài viết", true).getUnclippedBoundsInRoot()
            val body = compose.onNodeWithText("Nội dung bài").getUnclippedBoundsInRoot()
            assertTrue(username.bottom <= stats.top && username.right < body.left && stats.right < body.left)
        }
        compose.runOnIdle { width.value = 479.dp }
        compose.onNodeWithTag("stacked-avatar", true).assertExists()
        compose.runOnIdle { width.value = 800.dp; scale.intValue = 160 }
        compose.onNodeWithTag("stacked-avatar", true).assertExists()
    }

    @Test fun narrowAuthorWrapsFullValuesAndOmitsMissingStats() {
        val name = mutableStateOf("")
        val direction = mutableStateOf(LayoutDirection.Ltr)
        compose.setContent {
            TuiVozTheme(DisplayPreferences(uiSize = if (name.value.isEmpty()) 100 else 200)) {
                CompositionLocalProvider(LocalLayoutDirection provides direction.value) {
                    Column(Modifier.requiredWidth(200.dp).verticalScroll(rememberScrollState())) {
                        ThreadPostCard(PostEntry(1, name.value, "Bài mẫu", position = 1,
                            filterFields = if (name.value.isEmpty()) emptyMap() else mapOf(
                                "message_count" to "1234567", "reaction_score" to "0", "register_date" to "invalid"
                            )), fullNumbers = "all")
                    }
                }
            }
        }
        compose.onNodeWithText("Thành viên").assertHasNoClickAction()
        compose.onNodeWithText("Bài viết").assertDoesNotExist()
        for (author in listOf("Nguyễn Văn Tên Rất Dài", "Nguyễn".repeat(5))) {
            compose.runOnIdle { name.value = author; direction.value = LayoutDirection.Rtl }
            fun bounds(text: String) = compose.onNodeWithText(text, useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertTrue(bounds(author).bottom <= bounds("Bài viết").top)
            val count = bounds("1,234,567")
            assertTrue(count.right > count.left && bounds("#2").right <= bounds(author).left)
            assertTrue(bounds("0").bottom <= bounds("Bài mẫu").top)
            compose.onNodeWithText("Tham gia").assertDoesNotExist()
        }
    }

    @Test fun helperIsOptInAndRequiresOnlyTheVisibleMaskedInputs() {
        val open = mutableStateOf(false)
        val busy = mutableStateOf(false)
        val failure = mutableStateOf<String?>(null)
        var submitted: Pair<String, String>? = null
        compose.setContent {
                TuiVozTheme(DisplayPreferences(appearance = "dark", color = "catppuccin_mocha")) {
                SignInFeedback("Chưa hoàn tất đăng nhập") { open.value = true }
                if (open.value) SignInRecovery(busy.value, false, failure.value, { input, state ->
                    submitted = input to state
                    failure.value = "Liên kết, mã hoặc state không hợp lệ hay không khớp."
                }, onRetry = { open.value = false }, onDismiss = { open.value = false })
            }
        }
        compose.onNodeWithText("Liên kết trả về").assertDoesNotExist()
        compose.onNodeWithText("Đã nhận mã từ VOZ OAuth Helper?").performClick()
        val masked = SemanticsMatcher.keyIsDefined(SemanticsProperties.Password)
        compose.onNodeWithText("Liên kết trả về").assert(masked).performTextInput("fixture-link")
        compose.onNodeWithText("Tôi chỉ có mã").performClick()
        compose.onNodeWithText("Hoàn tất").assertIsNotEnabled()
        compose.onNodeWithText("Mã ủy quyền").assert(masked).performTextInput("fixture-code")
        compose.onNodeWithText("Mã đối chiếu (state)").assert(masked).performTextInput("fixture-state")
        compose.runOnIdle { busy.value = true }
        compose.onNodeWithText("Hoàn tất").assertIsNotEnabled()
        compose.runOnIdle { busy.value = false }
        compose.onNodeWithText("Hoàn tất").performClick()
        compose.runOnIdle { assertEquals("fixture-code" to "fixture-state", submitted) }
        compose.onNodeWithText("Liên kết, mã hoặc state không hợp lệ hay không khớp.").assertExists()
        compose.onNodeWithText("Đăng nhập lại").performClick()
        compose.onNodeWithText("Mã ủy quyền").assertDoesNotExist()
    }
}
