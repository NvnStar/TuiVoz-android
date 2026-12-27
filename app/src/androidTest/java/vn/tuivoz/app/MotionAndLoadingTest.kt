package vn.tuivoz.app

import android.graphics.Bitmap
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.performScrollToIndex
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import coil3.SingletonImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.request.SuccessResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import vn.tuivoz.app.data.cache.CacheKind
import vn.tuivoz.app.data.cache.ReadCacheRepository
import vn.tuivoz.app.data.local.AppDatabase
import vn.tuivoz.app.data.preferences.DisplayPreferences
import vn.tuivoz.app.ui.TuiVozApp
import vn.tuivoz.app.ui.screens.ThreadDetailScreen
import vn.tuivoz.app.ui.theme.ForumMotion
import vn.tuivoz.app.ui.theme.detailChangeMotion
import vn.tuivoz.app.ui.theme.TuiVozTheme
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

@OptIn(coil3.annotation.DelicateCoilApi::class)
class MotionAndLoadingTest {
    @get:Rule val compose = createComposeRule()

    @Test fun interruptedProgressKeepsAnchorAndClearsSemantics() {
        val visible = mutableStateOf(false)
        val mode = mutableStateOf(ForumMotion.Standard)
        compose.setContent {
            CompositionLocalProvider(vn.tuivoz.app.ui.theme.LocalForumMotion provides mode.value) {
                Box(Modifier.size(120.dp)) {
                    Box(Modifier.fillMaxSize().testTag("retained"))
                    vn.tuivoz.app.ui.components.RetainedProgress(visible.value, Modifier.testTag("progress"))
                }
            }
        }
        val anchor = compose.onNodeWithTag("retained")
        val bounds = anchor.getUnclippedBoundsInRoot()
        val progress = androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(
            androidx.compose.ui.semantics.SemanticsProperties.ProgressBarRangeInfo)
        compose.mainClock.autoAdvance = false
        try {
            for (motion in ForumMotion.entries) {
                compose.runOnIdle { mode.value = motion }
                compose.mainClock.advanceTimeByFrame()
                for (show in listOf(true, false, true, false)) {
                    compose.runOnIdle { visible.value = show }
                    compose.mainClock.advanceTimeBy(48)
                    assertEquals(bounds, anchor.getUnclippedBoundsInRoot())
                    assertEquals(if (show) 1 else 0, compose.onAllNodes(progress).fetchSemanticsNodes().size)
                }
                compose.mainClock.advanceTimeBy(144)
                compose.onNodeWithTag("progress").assertDoesNotExist()
            }
        } finally { compose.mainClock.autoAdvance = true }
    }

    @Test fun rootPreviewsHomeWithoutRefetchingOrExposingPassiveActions() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TuiVozApplication
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).build()
        lateinit var back: OnBackPressedDispatcher
        try {
            ForumReadFixture { path -> when (path.substringBefore('?')) {
                "/api/v1/nodes" -> 200 to """{"nodes":[{"node_id":20,"node_type_id":"Category","title":"Directory fixture with text across the screen"},
                    {"node_id":33,"parent_node_id":20,"node_type_id":"Forum","title":"Điểm báo"},
                    {"node_id":504,"parent_node_id":20,"node_type_id":"Forum","title":"Directory row that spans the middle of the preview"},
                    {"node_id":505,"parent_node_id":20,"node_type_id":"Forum","title":"Home fixture"}]}"""
                "/api/v1/auth/status" -> 200 to """{"loggedIn":false}"""
                "/api/v1/forums/33/threads", "/api/v1/threads" -> 200 to """{"threads":[{"thread_id":55,"title":"Section fixture","username":"Reader"}],"pagination":{"last_page":1}}"""
                else -> 200 to "{}"
            } }.use { fixture ->
                fixture.repository.readCache = ReadCacheRepository(db.readCache())
                compose.setContent {
                    back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
                    TuiVozApp(null, repositoryOverride = fixture.repository)
                }
                waitForText("Home fixture")
                for (section in listOf("Bài mới", "Hộp thư", "Điểm báo")) {
                    val home = compose.onRoot().captureToImage().toPixelMap()
                    val offset = compose.onNodeWithText("Home fixture").getUnclippedBoundsInRoot()
                    if (section == "Bài mới") compose.onNodeWithText(section).performClick()
                    else compose.onNodeWithContentDescription(section).performClick()
                    if (section == "Hộp thư") waitForText("Thông báo") else waitForText("Section fixture")
                    val source = compose.onRoot().captureToImage().toPixelMap()
                    val requests = fixture.requests.toList()
                    fun sample(progress: Float): Int {
                        compose.runOnIdle { back.dispatchOnBackProgressed(BackEventCompat(80f, 120f, progress, 0)) }
                        compose.mainClock.advanceTimeBy(64)
                        compose.onNodeWithText("Home fixture").assertDoesNotExist()
                        val frame = compose.onRoot().captureToImage().toPixelMap()
                        var matches = 0
                        for (y in home.height / 6 until home.height * 3 / 4 step 3) {
                            for (x in 0 until home.width step 3) {
                                val target = home[x, y]
                                if (kotlin.math.abs(target.red - source[x,y].red) > .25f && target == frame[x,y]) matches++
                            }
                        }
                        return matches
                    }
                    compose.mainClock.autoAdvance = false
                    try {
                        repeat(2) { attempt ->
                            compose.runOnIdle { back.dispatchOnBackStarted(BackEventCompat(0f, 120f, 0f, 0)) }
                            val early = sample(.15f)
                            val half = sample(.50f)
                            val reversed = sample(.25f)
                            assertTrue("$section Home pixels $early/$half/$reversed",
                                early > 0 && half > reversed && reversed > early)
                            compose.runOnIdle { if (attempt == 0) back.dispatchOnBackCancelled() else back.onBackPressed() }
                            compose.mainClock.advanceTimeBy(250)
                            if (attempt == 0) compose.onNodeWithText("Home fixture").assertDoesNotExist()
                        }
                    } finally { compose.mainClock.autoAdvance = true }
                    waitForText("Home fixture")
                    assertEquals(offset, compose.onNodeWithText("Home fixture").getUnclippedBoundsInRoot())
                    assertEquals(requests, fixture.requests.toList())
                }
            }
        } finally { db.close() }
    }

    @Test fun rootSectionContentMovesOnSectionChange() {
        val section = mutableStateOf("forums")
        compose.setContent {
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.size(80.dp).detailChangeMotion(section.value, 28.dp, duration = 220).testTag("section-content"))
            }
        }
        compose.mainClock.autoAdvance = false
        try {
            compose.waitForIdle()
            val start = compose.onNodeWithTag("section-content").getUnclippedBoundsInRoot()
            compose.runOnIdle { section.value = "board:501" }
            compose.mainClock.advanceTimeBy(64)
            compose.waitForIdle()
            val moving = compose.onNodeWithTag("section-content").getUnclippedBoundsInRoot()
            compose.mainClock.advanceTimeBy(200)
            compose.waitForIdle()
            val end = compose.onNodeWithTag("section-content").getUnclippedBoundsInRoot()
            assertEquals(start.left, end.left)
            assertTrue("Section content should enter from logical end: $start -> $moving -> $end", moving.left > end.left)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun opaqueLayersFollowBackProgressAndReturnOnCancel() {
        lateinit var controller: NavHostController
        lateinit var back: OnBackPressedDispatcher
        val motion = mutableStateOf(ForumMotion.Standard)
        compose.setContent {
            val nav = rememberNavController()
            val owner = checkNotNull(LocalOnBackPressedDispatcherOwner.current)
            SideEffect { controller = nav; back = owner.onBackPressedDispatcher }
            Box(Modifier.fillMaxSize().background(Color.Green).clipToBounds().testTag("motion-frame")) {
                NavHost(nav, "board", Modifier.fillMaxSize(),
                    enterTransition = { motion.value.enter(this, vertical = targetState.destination.route == "composer") },
                    exitTransition = { motion.value.exit(this) },
                    popEnterTransition = { motion.value.enter(this, pop = true) },
                    popExitTransition = { motion.value.exit(this, pop = true, vertical = initialState.destination.route == "composer") }) {
                    composable("composer") { Box(Modifier.fillMaxSize().background(Color.Blue)) }
                    composable("board") { Box(Modifier.fillMaxSize().background(Color.Red)) }
                    composable("reader") { Box(Modifier.fillMaxSize().background(Color.Blue)) }
                }
            }
        }
        fun pixels(): Pair<Color, Color> {
            val frame = compose.onNodeWithTag("motion-frame").captureToImage().toPixelMap()
            for (x in listOf(0, frame.width - 1)) for (y in listOf(0, frame.height - 1)) {
                assertTrue("Host exposed at $x,$y", frame[x, y].green < .01f)
            }
            return frame[frame.width / 8, frame.height / 2] to frame[frame.width * 7 / 8, frame.height / 2]
        }
        fun advance(ms: Long) { compose.mainClock.advanceTimeBy(ms) }
        fun startBack() { back.dispatchOnBackStarted(BackEventCompat(0f, 100f, 0f, BackEventCompat.EDGE_LEFT)) }
        fun dragBack(progress: Float) {
            back.dispatchOnBackProgressed(BackEventCompat(100f, 100f, progress, BackEventCompat.EDGE_LEFT))
        }
        compose.mainClock.autoAdvance = false
        try {
            assertEquals(Color.Red to Color.Red, pixels())
            compose.runOnIdle { controller.navigate("composer") }
            advance(128)
            fun verticalFrame() {
                pixels()
                val frame = compose.onNodeWithTag("motion-frame").captureToImage().toPixelMap()
                assertEquals(Color.Red, frame[frame.width / 2, frame.height / 16])
                assertEquals(Color.Blue, frame[frame.width / 2, frame.height * 15 / 16])
            }
            verticalFrame()
            advance(320)
            compose.runOnIdle { startBack() }
            compose.runOnIdle { dragBack(.5f) }
            advance(48)
            verticalFrame()
            compose.runOnIdle { back.dispatchOnBackCancelled() }
            advance(320)
            assertEquals(Color.Blue to Color.Blue, pixels())
            compose.runOnIdle { controller.popBackStack() }
            advance(320)
            compose.runOnIdle { controller.navigate("reader") }
            advance(128)
            assertEquals(Color.Red to Color.Blue, pixels())
            advance(320)
            assertEquals(Color.Blue to Color.Blue, pixels())
            compose.runOnIdle { startBack() }
            compose.runOnIdle { dragBack(.5f) }
            advance(48)
            assertEquals(Color.Red to Color.Blue, pixels())
            compose.runOnIdle { back.dispatchOnBackCancelled() }
            advance(320)
            assertEquals(Color.Blue to Color.Blue, pixels())
            compose.runOnIdle {
                assertEquals("reader", controller.currentDestination?.route)
                startBack()
            }
            compose.runOnIdle { dragBack(.7f) }
            advance(48)
            compose.runOnIdle { back.onBackPressed() }
            advance(320)
            assertEquals("Off pop current=${controller.currentDestination?.route}", Color.Red to Color.Red, pixels())
            compose.runOnIdle {
                assertEquals("board", controller.currentDestination?.route)
                motion.value = ForumMotion.Minimal
            }
            compose.runOnIdle { controller.navigate("reader") }
            advance(64)
            val (left, right) = pixels()
            assertEquals(left, right)
            assertTrue("Expected a full-width blend over the red backing: $left", left.red > 0f && left.blue > 0f)
            advance(160)
            compose.runOnIdle { motion.value = ForumMotion.Off }
            advance(32)
            compose.runOnIdle {
                assertTrue(controller.popBackStack())
                assertEquals("board", controller.currentDestination?.route)
            }
            repeat(3) {
                compose.mainClock.advanceTimeByFrame()
                compose.waitForIdle()
            }
            advance(320)
            val settledOffFrame = pixels()
            assertEquals("Off pop current=${controller.currentDestination?.route}", Color.Red to Color.Red, settledOffFrame)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun staleRowsStayVisibleThroughRetryAndDelayedAvatarDoesNotMoveText() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TuiVozApplication
        val originalLoader = SingletonImageLoader.get(app)
        val unlockAvatar = CompletableDeferred<Unit>()
        val avatarStarted = CompletableDeferred<Unit>()
        val avatar = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888).apply {
            eraseColor(android.graphics.Color.MAGENTA)
        }.asImage()
        val loader = originalLoader.newBuilder().components {
            add(Interceptor { chain ->
                if ("motion-fixture.example" !in chain.request.data.toString()) chain.proceed()
                else {
                    avatarStarted.complete(Unit)
                    unlockAvatar.await()
                    SuccessResult(avatar, chain.request, DataSource.NETWORK)
                }
            })
        }.build()
        SingletonImageLoader.setUnsafe(loader)
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).build()
        val firstResponse = CountDownLatch(1)
        val secondResponse = CountDownLatch(1)
        val reads = AtomicInteger()
        fun threadBody(text: String) = """{"thread":{"thread_id":602,"title":"Stale fixture","can_reply":false},
            "posts":[{"post_id":603,"username":"Reader","message":"$text",
              "avatar_urls":{"m":"https://motion-fixture.example/delayed.png"}}],"pagination":{"last_page":1}}"""
        try {
            ForumReadFixture { path ->
                when (path.substringBefore('?')) {
                    "/api/v1/threads/602" -> if (reads.incrementAndGet() == 1) {
                        firstResponse.await(5, TimeUnit.SECONDS)
                        503 to "{}"
                    } else {
                        secondResponse.await(5, TimeUnit.SECONDS)
                        200 to threadBody("UPDATED CACHED ROW")
                    }
                    "/api/v1/auth/status" -> 200 to """{"loggedIn":false,"me":null,"accounts":[]}"""
                    else -> 200 to "{}"
                }
            }.use { fixture ->
                val now = 1_000_000L
                val cache = ReadCacheRepository(db.readCache(), clock = { now })
                val viewer = checkNotNull(fixture.repository.viewerCacheScope())
                runBlocking {
                    cache.put(viewer, CacheKind.THREAD_PAGE, "602", threadBody("OLD CACHED ROW"),
                        now = now - CacheKind.THREAD_PAGE.freshForMillis - 1)
                }
                fixture.repository.readCache = cache
                compose.setContent {
                    TuiVozTheme(DisplayPreferences(motion = "standard", proxyImages = false)) {
                        CompositionLocalProvider(LocalEndpointRepository provides fixture.repository) {
                            Box(Modifier.fillMaxSize().testTag("reader-frame")) {
                                ThreadDetailScreen(fixture.repository, 602, initialPage = 1, onReply = { _, _ -> })
                            }
                        }
                    }
                }
                waitForText("OLD CACHED ROW")
                compose.waitUntil(5_000) { avatarStarted.isCompleted && reads.get() == 1 }
                val row = compose.onNodeWithText("OLD CACHED ROW")
                val bounds = row.getUnclippedBoundsInRoot()
                compose.onNodeWithContentDescription("Đang tải…").assertDoesNotExist()
                firstResponse.countDown()
                waitForText("Không thể làm mới chủ đề. Đang hiển thị nội dung đã lưu.")
                assertEquals(bounds, row.getUnclippedBoundsInRoot())
                unlockAvatar.complete(Unit)
                compose.waitUntil(5_000) {
                    val pixels = compose.onNodeWithTag("reader-frame").captureToImage().toPixelMap()
                    (0 until pixels.height step 8).any { y ->
                        (0 until pixels.width step 8).any { x -> pixels[x, y] == Color.Magenta }
                    }
                }
                assertEquals(bounds, row.getUnclippedBoundsInRoot())
                compose.onNodeWithText("Thử lại").performClick()
                compose.waitUntil(5_000) { reads.get() == 2 }
                assertEquals(bounds, row.getUnclippedBoundsInRoot())
                compose.onNodeWithContentDescription("Đang tải…").assertDoesNotExist()
                secondResponse.countDown()
                waitForText("UPDATED CACHED ROW")
                row.assertDoesNotExist()
                compose.onNodeWithContentDescription("Đang tải…").assertDoesNotExist()
            }
        } finally {
            firstResponse.countDown()
            secondResponse.countDown()
            unlockAvatar.complete(Unit)
            SingletonImageLoader.setUnsafe(originalLoader)
            db.close()
        }
    }

    @Test fun api36EdgeBackCancelAndDispatcherCommitRestoreScrolledBoard() = boardBack(false)

    @Test fun signedInReaderKeepsReplyRowsDuringBack() = boardBack(true)

    private fun boardBack(signedIn: Boolean) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as TuiVozApplication
        assumeTrue(android.os.Build.VERSION.SDK_INT >= 36)
        assumeTrue(Settings.Secure.getInt(app.contentResolver, "navigation_mode", 0) == 2)
        val original = runBlocking { app.preferences.backup.first().settings }
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).build()
        lateinit var dispatcher: OnBackPressedDispatcher
        fun gesture(commit: Boolean) {
            val metrics = app.resources.displayMetrics
            val y = metrics.heightPixels * .45f
            val endX = if (commit) metrics.widthPixels * .82f else metrics.widthPixels * .02f
            val command = "input swipe 1 ${y.toInt()} ${endX.toInt()} ${y.toInt()} 450"
            instrumentation.uiAutomation.executeShellCommand(command).use { descriptor ->
                android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { it.readBytes() }
            }
        }
        try {
            runBlocking { app.preferences.update { it.copy(settings = it.settings.copy(motion = "standard")) } }
            ForumReadFixture { path ->
                when (path.substringBefore('?')) {
                    "/api/v1/nodes" -> 200 to """{"nodes":[{"node_id":700,"node_type_id":"Category","title":"Thiết bị"},
                        {"node_id":701,"parent_node_id":700,"node_type_id":"Forum","title":"Android back fixture"}]}"""
                    "/api/v1/forums/701/threads" -> 200 to (0..22).joinToString(
                        prefix = """{"threads":[""", postfix = """],"pagination":{"last_page":1}}"""
                    ) { """{"thread_id":${710 + it},"title":"Back fixture topic $it","username":"Reader"}""" }
                    "/api/v1/threads/719" -> 200 to """{"thread":{"thread_id":719,"title":"Back fixture topic 9","can_reply":$signedIn},
                        "posts":[{"post_id":721,"username":"Reader","message":"EDGE BACK READER"},
                        {"post_id":722,"username":"Next","message":"Neighbor"}],"pagination":{"last_page":1}}"""
                    "/api/v1/posts/721" -> 200 to """{"post":{"post_id":721,"thread_id":719,"username":"Reader","message":"EDGE BACK READER"}}"""
                    "/api/v1/auth/status" -> 200 to if (signedIn) """{"loggedIn":true,"me":{"user_id":7272719,"username":"An"}}""" else """{"loggedIn":false}"""
                    else -> 200 to "{}"
                }
            }.use { fixture ->
                fixture.repository.readCache = ReadCacheRepository(db.readCache())
                compose.setContent {
                    val owner = checkNotNull(LocalOnBackPressedDispatcherOwner.current)
                    SideEffect { dispatcher = owner.onBackPressedDispatcher }
                    TuiVozApp(null, repositoryOverride = fixture.repository)
                }
                waitForText("Android back fixture")
                compose.onNodeWithText("Android back fixture").performClick()
                waitForText("Back fixture topic 0")
                compose.onNode(hasScrollToIndexAction()).performScrollToIndex(9)
                val topic = compose.onNodeWithText("Back fixture topic 9")
                val boardPosition = topic.getUnclippedBoundsInRoot()
                val board = compose.onRoot().captureToImage().toPixelMap()
                topic.performClick()
                waitForText("EDGE BACK READER")
                val quote = compose.onNodeWithContentDescription("Trích dẫn bài của Reader", substring = true)
                if (signedIn) {
                    waitForText("Neighbor")
                    quote.performClick()
                    waitForText("Đã thêm trích dẫn của Reader")
                    compose.onNodeWithText("Đóng").performClick()
                    quote.assertIsSelected()
                }
                // Layout coordinates before the route's scale/translation, even when clipped.
                fun geometry(): List<Int> {
                    val row = compose.onNodeWithContentDescription("Trích dẫn bài của Reader", true, useUnmergedTree = true).fetchSemanticsNode()
                    val next = compose.onNodeWithText("Neighbor", useUnmergedTree = true).fetchSemanticsNode()
                    val pager = compose.onNodeWithContentDescription("Tiếp tục trả lời (1)", useUnmergedTree = true).fetchSemanticsNode()
                    val offset = row.layoutInfo.coordinates.localPositionOf(next.layoutInfo.coordinates, androidx.compose.ui.geometry.Offset.Zero)
                    return listOf(row.size.height, offset.y.toInt(), pager.size.width)
                }
                if (signedIn && InstrumentationRegistry.getArguments().getString("timeBack") == "true") {
                    fun gfx(args: String) = android.os.ParcelFileDescriptor.AutoCloseInputStream(
                        instrumentation.uiAutomation.executeShellCommand("dumpsys gfxinfo ${app.packageName} $args")
                    ).bufferedReader().use { it.readText() }
                    gfx("reset")
                    repeat(6) { index ->
                        compose.runOnIdle { dispatcher.dispatchOnBackStarted(BackEventCompat(0f, 100f, 0f, BackEventCompat.EDGE_LEFT)) }
                        for (progress in listOf(.15f, .5f, .25f)) {
                            compose.runOnIdle { dispatcher.dispatchOnBackProgressed(BackEventCompat(100f, 100f, progress, BackEventCompat.EDGE_LEFT)) }
                            SystemClock.sleep(80)
                        }
                        compose.runOnIdle { if (index == 5) dispatcher.onBackPressed() else dispatcher.dispatchOnBackCancelled() }
                        compose.waitForIdle()
                    }
                    val stats = gfx("framestats").lines()
                    val header = stats.first { it.startsWith("Flags,") }.split(',')
                    val completed = header.indexOf("FrameCompleted")
                    val deadline = header.indexOf("FrameDeadline")
                    val frames = stats.map { it.split(',') }.filter { it.size > completed && it[0] == "0" }
                    require(frames.isNotEmpty())
                    Log.i("BackTiming", "frames=${frames.size} missed=${frames.count { it[completed].toLong() > it[deadline].toLong() }}")
                    return
                }
                val saved = if (signedIn) runBlocking { app.drafts.restoreSnapshot(7272719, "compose:reply", "719") } else null
                val initial = if (signedIn) geometry() else emptyList()
                val anchor = compose.onNodeWithText("EDGE BACK READER").getUnclippedBoundsInRoot()
                val reader = compose.onRoot().captureToImage().toPixelMap()
                fun exposure(checkQuote: Boolean = false): Float {
                    val frame = compose.onRoot().captureToImage().toPixelMap()
                    if (checkQuote) {
                        val row = compose.onNodeWithContentDescription("Trích dẫn bài của Reader", true, useUnmergedTree = true)
                            .fetchSemanticsNode().boundsInRoot
                        val colors = mutableSetOf<Int>()
                        for (y in row.top.toInt().coerceAtLeast(0) until row.bottom.toInt().coerceAtMost(frame.height)) {
                            for (x in row.left.toInt().coerceAtLeast(0) until row.right.toInt().coerceAtMost(frame.width)) {
                                colors.add((frame[x, y].red * 255).toInt())
                            }
                        }
                        assertTrue("No visible quote foreground in $row", colors.size > 12)
                    }
                    var distinct = 0
                    var match = 0
                    for (y in board.height / 5 until board.height * 4 / 5 step 3) {
                        for (x in 0 until board.width step 3) {
                            if (kotlin.math.abs(board[x,y].red - reader[x,y].red) > .25f) {
                                distinct++
                                if (kotlin.math.abs(board[x,y].red - frame[x,y].red) < .03f) match++
                            }
                        }
                    }
                    assertTrue(distinct > 100)
                    return match.toFloat() / distinct
                }
                fun seek(progress: Float): Float {
                    compose.runOnIdle { dispatcher.dispatchOnBackProgressed(BackEventCompat(100f, 100f, progress, BackEventCompat.EDGE_LEFT)) }
                    compose.mainClock.advanceTimeBy(64)
                    if (signedIn) assertEquals(initial, geometry())
                    return exposure(checkQuote = signedIn && progress == .15f)
                }
                compose.mainClock.autoAdvance = false
                try {
                    repeat(2) { attempt ->
                        compose.runOnIdle { dispatcher.dispatchOnBackStarted(BackEventCompat(0f, 100f, 0f, BackEventCompat.EDGE_LEFT)) }
                        val early = seek(.15f)
                        val half = seek(.50f)
                        val reversed = seek(.25f)
                        assertTrue("Board exposure $early → $half → $reversed", early > .02f && half > reversed && reversed > early)
                        // Topic 9 is also the active reader title. Its neighbor belongs only to the board.
                        compose.onNodeWithText("Back fixture topic 10").assertDoesNotExist()
                        compose.runOnIdle { if (attempt == 0) dispatcher.dispatchOnBackCancelled() else dispatcher.onBackPressed() }
                        compose.mainClock.advanceTimeBy(400)
                        if (attempt == 0) {
                            assertEquals(0f, exposure(), .01f)
                            if (signedIn) {
                                assertEquals(anchor, compose.onNodeWithText("EDGE BACK READER").getUnclippedBoundsInRoot())
                                quote.assertIsSelected().performClick()
                                compose.mainClock.advanceTimeBy(300)
                                waitForText("Đã có trong bản nháp")
                                compose.onNodeWithText("Đóng").performClick()
                                compose.mainClock.advanceTimeBy(300)
                            }
                        }
                    }
                } finally { compose.mainClock.autoAdvance = true }
                assertEquals(boardPosition, topic.getUnclippedBoundsInRoot())
                assertEquals(1, fixture.requests.count { it.startsWith("/api/v1/forums/701/threads") })
                if (signedIn) {
                    assertEquals(1, fixture.requests.count { it.substringBefore('?') == "/api/v1/threads/719" })
                    assertEquals(saved, runBlocking { app.drafts.restoreSnapshot(7272719, "compose:reply", "719") })
                    assertTrue(fixture.requests.none { it.endsWith("/mark-read") })
                    compose.onNodeWithText("Tạo nội dung").assertDoesNotExist()
                    return
                }
                topic.performClick()
                waitForText("EDGE BACK READER")
                gesture(commit = false)
                waitForText("EDGE BACK READER")
                gesture(commit = true)
                compose.waitForIdle()
                // Some API 36 builds do not deliver an OnBackInvoked commit for an
                // injected swipe. Fall back to the dispatcher only if the reader remains.
                if (compose.onAllNodesWithText("EDGE BACK READER").fetchSemanticsNodes().isNotEmpty()) {
                    compose.runOnIdle { dispatcher.onBackPressed() }
                }
                try {
                    compose.waitUntil(5_000) {
                        compose.onAllNodesWithText("EDGE BACK READER").fetchSemanticsNodes().isEmpty()
                    }
                } catch (failure: Throwable) {
                    throw AssertionError("Edge commit left reader content visible: ${compose.onRoot().printToString()}", failure)
                }
                try {
                    compose.waitUntil(5_000) {
                        compose.onAllNodesWithText("Back fixture topic 9").fetchSemanticsNodes().isNotEmpty()
                    }
                } catch (failure: Throwable) {
                    throw AssertionError("Board did not restore topic after Back:\n${compose.onRoot().printToString()}", failure)
                }
                assertEquals(boardPosition, compose.onNodeWithText("Back fixture topic 9").getUnclippedBoundsInRoot())
                assertEquals(1, fixture.requests.count { it.startsWith("/api/v1/forums/701/threads") })
                assertEquals(1, fixture.requests.count { it.startsWith("/api/v1/threads/719") })
            }
        } finally {
            db.close()
            runBlocking {
                if (signedIn) app.drafts.discard(7272719, "compose:reply", "719")
                app.preferences.update { it.copy(settings = original) }
            }
        }
    }

    @Test fun androidBoardColdAndFreshReadingProbe() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TuiVozApplication
        val originalLoader = SingletonImageLoader.get(app)
        val originalSettings = runBlocking { app.preferences.backup.first().settings }
        val avatarFinished = AtomicLong()
        val avatar = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply {
            eraseColor(android.graphics.Color.MAGENTA)
        }.asImage()
        val loader = originalLoader.newBuilder().components {
            add(Interceptor { chain ->
                if ("motion-fixture.example" !in chain.request.data.toString()) {
                    chain.proceed()
                } else {
                    delay(450)
                    avatarFinished.set(SystemClock.elapsedRealtime())
                    SuccessResult(avatar, chain.request, DataSource.NETWORK)
                }
            })
        }.build()
        SingletonImageLoader.setUnsafe(loader)
        try {
            runBlocking {
                app.preferences.update {
                    it.copy(settings = it.settings.copy(motion = "standard", proxyImages = false, staticAvatars = false))
                }
            }
            val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).build()
            try {
                val cache = ReadCacheRepository(db.readCache())
                ForumReadFixture { path ->
                    when (path.substringBefore('?')) {
                        "/api/v1/nodes" -> 200 to """{"nodes":[
                            {"node_id":1,"node_type_id":"Category","title":"Thiết bị"},
                            {"node_id":501,"parent_node_id":1,"node_type_id":"Forum","title":"Android fixture"}]}"""
                        "/api/v1/forums/501/threads" -> {
                            SystemClock.sleep(120)
                            200 to """{"threads":[{"thread_id":502,"title":"Fixture topic","username":"Reader"}],"pagination":{"last_page":1}}"""
                        }
                        "/api/v1/threads/502" -> {
                            SystemClock.sleep(120)
                            200 to """{"thread":{"thread_id":502,"title":"Fixture topic","can_reply":false},
                                "posts":[{"post_id":503,"username":"Reader","user_id":504,"message":"FIRST CORRECT ROW",
                                "avatar_urls":{"m":"https://motion-fixture.example/avatar.png"},"post_date":1700000000}],
                                "pagination":{"last_page":1}}"""
                        }
                        "/api/v1/auth/status" -> 200 to """{"loggedIn":false,"me":null,"accounts":[]}"""
                        else -> 200 to "{}"
                    }
                }.use { fixture ->
                    fixture.repository.readCache = cache
                    lateinit var back: OnBackPressedDispatcher
                    compose.setContent {
                        val owner = checkNotNull(LocalOnBackPressedDispatcherOwner.current)
                        SideEffect { back = owner.onBackPressedDispatcher }
                        TuiVozApp(null, repositoryOverride = fixture.repository)
                    }
                    repeat(10) { run ->
                        val cold = run % 2 == 0
                        if (cold) runBlocking {
                            val viewer = checkNotNull(fixture.repository.viewerCacheScope())
                            cache.invalidate(viewer, CacheKind.THREAD_LIST, "forum:501")
                            cache.invalidate(viewer, CacheKind.THREAD_PAGE, "502")
                        }
                        val before = fixture.requests.size
                        waitForText("Android fixture")
                        val boardStart = SystemClock.elapsedRealtime()
                        compose.onAllNodesWithText("Android fixture")[0].performClick()
                        waitForText("Fixture topic")
                        val boardMs = SystemClock.elapsedRealtime() - boardStart
                        avatarFinished.set(0)
                        val readerStart = SystemClock.elapsedRealtime()
                        compose.onNodeWithText("Fixture topic").performClick()
                        waitForText("FIRST CORRECT ROW")
                        val rowMs = SystemClock.elapsedRealtime() - readerStart
                        compose.waitUntil(5_000) { avatarFinished.get() > 0 }
                        val avatarMs = avatarFinished.get() - readerStart
                        val backStart = SystemClock.elapsedRealtime()
                        compose.runOnIdle { back.onBackPressed() }
                        waitForText("Fixture topic")
                        val backMs = SystemClock.elapsedRealtime() - backStart
                        compose.runOnIdle { back.onBackPressed() }
                        waitForText("Android fixture")
                        val requests = fixture.requests.drop(before)
                        val boardGets = requests.count { it.startsWith("/api/v1/forums/501/threads") }
                        val threadGets = requests.count { it.startsWith("/api/v1/threads/502") }
                        Log.i("MotionLoadingProbe", "cold=$cold board=$boardMs row=$rowMs avatar=$avatarMs back=$backMs " +
                            "boardGets=$boardGets threadGets=$threadGets")
                        // Forward forum-list opens (new navigation entries) revalidate even within the Room TTL.
                        assertEquals(1, boardGets)
                        assertEquals(if (cold) 1 else 0, threadGets)
                    }
                }
            } finally {
                db.close()
            }
        } finally {
            SingletonImageLoader.setUnsafe(originalLoader)
            runBlocking { app.preferences.update { it.copy(settings = originalSettings) } }
        }
    }

    private fun waitForText(text: String) {
        try {
            compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        } catch (failure: Throwable) {
            throw AssertionError("Missing '$text' after 5s:\n${compose.onRoot().printToString()}", failure)
        }
    }
}
