/** Structured draft serialization preserves title, target and BBCode text. */
package vn.tuivoz.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.view.accessibility.AccessibilityWindowInfo
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import vn.tuivoz.app.ui.screens.CompositionDraft
import androidx.compose.ui.test.*
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import vn.tuivoz.app.ui.components.PhotoConfirmation
import vn.tuivoz.app.ui.components.writePostSnapshot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import vn.tuivoz.app.data.api.Account
import vn.tuivoz.app.ui.components.StagedAttachment
import vn.tuivoz.app.ui.screens.DraftForm
import vn.tuivoz.app.ui.theme.TuiVozTheme

class ComposerFlowTest {
    private lateinit var compose: ComposeContentTestRule
    @get:Rule val composeRule = composeTestRule { compose = it }

    @QueueEffects
    @Test fun guestTitleIsAHeading() = checkTitle("guest", "Đăng nhập để soạn bài")
    @QueueEffects
    @Test fun largeNewTitleLeavesCloseReachable() = checkTitle("thread", "Tạo nội dung")
    @QueueEffects
    @Test fun largeReplyTitleLeavesCloseReachable() = checkTitle("reply", "Chủ đề #123")

    private fun checkTitle(kind: String, title: String) {
        var closed = 0
        ForumReadFixture { path ->
            when {
                !path.startsWith("/api/v1/auth/status") -> 200 to "{}"
                kind == "guest" -> 200 to """{"loggedIn":false,"me":null,"accounts":[]}"""
                else -> 200 to """{"loggedIn":true,"me":{"user_id":54321,"username":"Test"},"accounts":[]}"""
            }
        }.use { fixture ->
            val services = fixture.accountServices()
            compose.setContent {
                val density = androidx.compose.ui.platform.LocalDensity.current.density
                CompositionLocalProvider(LocalEndpointServices provides services,
                    androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density, 2f)) {
                    TuiVozTheme {
                        Box(Modifier.width(320.dp)) {
                            vn.tuivoz.app.ui.screens.ComposerScreen(kind = kind, destination = "123",
                                onLogin = {}, onClose = { closed++ })
                        }
                    }
                }
            }
            compose.waitUntil(5000) { compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
            val heading = compose.onNodeWithText(title).assertIsDisplayed().assert(SemanticsMatcher.keyIsDefined(
                androidx.compose.ui.semantics.SemanticsProperties.Heading))
            if (kind != "guest") {
                val close = compose.onNodeWithText("Đóng").assertIsDisplayed().assertIsEnabled()
                assertTrue(heading.getUnclippedBoundsInRoot().right <= close.getUnclippedBoundsInRoot().left)
                close.assertHeightIsAtLeast(48.dp).performClick()
                compose.waitUntil(5000) { closed == 1 }
            }
        }
    }

    @Test fun oneFieldAroundStickerAndDeletionCanBeCancelledWithoutChangingTheDraft() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TuiVozApplication
        val id = -93L
        val draft = CompositionDraft("""Trước[IMG size="80x80"]https://image.invalid/example.png[/IMG]giữa[ATTACH]7[/ATTACH]sau""",
            target = "123", attachmentKey = "old", attachments = listOf(StagedAttachment(7, "file.png")))
        val encoded = Json.encodeToString(CompositionDraft.serializer(), draft)
        runBlocking { app.drafts.save(id, "compose:reply", "123", encoded) }
        try {
            compose.setContent {
                CompositionLocalProvider(LocalMediaPreferencesReady provides false) {
                    TuiVozTheme { DraftForm(app, Account(id, "test"), "", "reply", "123") }
                }
            }
            compose.waitUntil(5000) { compose.onAllNodesWithText("Trước①giữa②sau").fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodes(hasSetTextAction()).assertCountEquals(1)
            compose.onNode(hasSetTextAction()).performTextReplacement("Trước①giữasau")
            compose.onNodeWithText("Xóa tệp đính kèm?").assertExists()
            compose.onNodeWithText("Giữ tệp").performClick()
            compose.onNodeWithText("Trước①giữa②sau").assertExists()
            assertEquals(encoded, runBlocking { app.drafts.restore(id, "compose:reply", "123") })
        } finally { runBlocking { app.drafts.discard(id, "compose:reply", "123") } }
    }

    @Test fun photoPreviewCanBeCancelledWithoutUploading() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TuiVozApplication
        val bitmap = android.graphics.Bitmap.createBitmap(64, 64, android.graphics.Bitmap.Config.ARGB_8888)
        val uri = writePostSnapshot(app, 42, bitmap)
        var dismissed = false
        var uploads = 0
        try {
            compose.setContent { TuiVozTheme { PhotoConfirmation(uri, { dismissed = true }, { uploads++ }) } }
            compose.onNodeWithText("Hủy").performClick()
            compose.runOnIdle { assertTrue(dismissed); assertEquals(0, uploads) }
        } finally { app.contentResolver.delete(uri, null, null) }
    }

    @Test fun editRestoresStagedPhotoAndPreviewsLocalPixelsBeforePublishing() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TuiVozApplication
        val bitmap = android.graphics.Bitmap.createBitmap(120, 80, android.graphics.Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.RED)
        val uri = writePostSnapshot(app, 42, bitmap)
        val id = -92L
        val draft = CompositionDraft("Đã sửa\n[ATTACH]7[/ATTACH]", target = "42", attachmentKey = "staged",
            attachments = listOf(StagedAttachment(7, "test.png", uri.toString())))
        try {
            runBlocking { app.drafts.save(id, "compose:editPost", "42", Json.encodeToString(CompositionDraft.serializer(), draft)) }
            compose.setContent { TuiVozTheme { DraftForm(app, Account(id, "test"), "Bài gốc", "editPost", "42") } }
            compose.waitUntil(5000) { compose.onAllNodesWithText("test.png").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Chọn ảnh đính kèm", substring = true).assertIsEnabled()
            compose.onNodeWithText("Lưu thay đổi").assertExists()
            compose.onNodeWithText("Xem trước").performScrollTo().performClick()
            val image = compose.onNodeWithContentDescription("Ảnh đính kèm trên thiết bị")
            image.performScrollTo()
            compose.waitUntil(5000) {
                val pixels = image.captureToImage().toPixelMap()
                val center = pixels[pixels.width / 2, pixels.height / 2]
                center.red > 0.9f && center.green < 0.1f
            }
            compose.onNodeWithText("Thử tải lại ảnh").assertDoesNotExist()
            val saved = runBlocking { app.drafts.restore(id, "compose:editPost", "42") }
            assertEquals(draft, Json.decodeFromString(CompositionDraft.serializer(), requireNotNull(saved)))
        } finally {
            runBlocking { app.drafts.discard(id, "compose:editPost", "42") }
            app.contentResolver.delete(uri, null, null)
        }
    }

    @Test fun stickerIsVisualInEditorButOriginalMarkupSurvivesTyping() {
        val sticker = """[IMG size="80x80"]https://image.invalid/example.png[/IMG]"""
        val body = androidx.compose.runtime.mutableStateOf(sticker)
        compose.setContent {
            CompositionLocalProvider(LocalMediaPreferencesReady provides false) {
                TuiVozTheme { androidx.compose.foundation.layout.Column {
                    vn.tuivoz.app.ui.screens.MessageEditor(body.value, true) { body.value = it }
                } }
            }
        }
        compose.onNodeWithContentDescription("Sticker trong bản nháp").assertIsDisplayed()
        compose.onNodeWithText("[IMG", substring = true).assertDoesNotExist()
        compose.onNode(hasSetTextAction()).performTextInput("Xin chào")
        compose.runOnIdle { assertEquals(sticker + "Xin chào", body.value) }
        compose.onNodeWithText("Bỏ ảnh").performClick()
        compose.runOnIdle { assertEquals("Xin chào", body.value) }
    }

    @Test fun replyHidesQuoteMarkupAndEditingPreservesAttribution() {
        val quote = "[QUOTE=\"Lan, post: 42, member: 15\"]\nXin chào\n[/QUOTE]\n\n"
        val body = androidx.compose.runtime.mutableStateOf(quote)
        compose.setContent {
            TuiVozTheme { androidx.compose.foundation.layout.Column {
                vn.tuivoz.app.ui.screens.MessageEditor(body.value, true) { body.value = it }
            } }
        }
        compose.onNodeWithText("Lan").assertExists()
        compose.onNodeWithText("[QUOTE", substring = true).assertDoesNotExist()
        compose.onNode(hasSetTextAction()).performTextInput("Hi Lan")
        compose.onNode(hasSetTextAction()).performTextInputSelection(androidx.compose.ui.text.TextRange(3, 6))
        compose.onNodeWithText("Đậm").performClick()
        compose.runOnIdle { assertEquals(quote + "Hi [b]Lan[/b]", body.value) }
        compose.onNodeWithText("Emoji và sticker").assertExists()
        compose.onNodeWithText("Bỏ trích dẫn").performClick()
        compose.runOnIdle { assertEquals("Hi [b]Lan[/b]", body.value) }
    }

    @Test fun quoteIsAppendedOnlyAfterConfirmationAndKeepsStagedFiles() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TuiVozApplication
        val id = -45L
        val draft = CompositionDraft("Đã lưu [ATTACH]7[/ATTACH]", target = "123", attachmentKey = "old",
            attachments = listOf(StagedAttachment(7, "photo.png")))
        val quote = "[QUOTE=\"Tên, post: 42, member: 15\"]\nXin chào\n[/QUOTE]\n\n"
        runBlocking { app.drafts.save(id, "compose:reply", "123", Json.encodeToString(CompositionDraft.serializer(), draft)) }
        try {
            compose.setContent { TuiVozTheme { DraftForm(app, Account(id, "test"), quote, "reply", "123") } }
            compose.waitUntil(5000) { compose.onAllNodesWithText("Thêm vào bản nháp").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Đã lưu ①").assertExists()
            compose.onNodeWithText("Thêm vào bản nháp").performScrollTo().performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Bản nháp đã lưu").fetchSemanticsNodes().isNotEmpty() }
            val saved = runBlocking { app.drafts.restore(id, "compose:reply", "123") }
            assertEquals(draft.copy(message = "${draft.message}\n$quote"), Json.decodeFromString(CompositionDraft.serializer(), requireNotNull(saved)))
        } finally { runBlocking { app.drafts.discard(id, "compose:reply", "123") } }
    }

    @Test fun interruptedSendRemainsLockedWhenReopened() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TuiVozApplication
        val id = -43L
        val draft = CompositionDraft("Chưa xác nhận", target = "123", sendPending = true)
        val encoded = Json.encodeToString(CompositionDraft.serializer(), draft)
        runBlocking { app.drafts.save(id, "compose:conversationReply", "123", encoded) }
        try {
            compose.setContent { TuiVozTheme { DraftForm(app, Account(id, "test"), "", "conversationReply", "123") } }
            compose.waitUntil(5000) { compose.onAllNodesWithText("Tải lại đích").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Gửi").assertIsNotEnabled()
            compose.onNodeWithText("Bỏ bản nháp").assertIsNotEnabled()
            assertEquals(encoded, runBlocking { app.drafts.restore(id, "compose:conversationReply", "123") })
        } finally { runBlocking { app.drafts.discard(id, "compose:conversationReply", "123") } }
    }

    @Test fun sharingIntoExistingDraftRequiresExplicitAppend() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TuiVozApplication
        val id = -44L
        val draft = CompositionDraft("Đã lưu", "Tiêu đề cũ", "123")
        val encoded = Json.encodeToString(CompositionDraft.serializer(), draft)
        runBlocking { app.drafts.save(id, "compose:conversation", "new", encoded) }
        try {
            compose.setContent { TuiVozTheme { DraftForm(app, Account(id, "test"), "Chia sẻ", "conversation", "new") } }
            compose.waitUntil(5000) { compose.onAllNodesWithText("Thêm vào bản nháp").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(encoded, runBlocking { app.drafts.restore(id, "compose:conversation", "new") })
            compose.onNodeWithText("Thêm vào bản nháp").performScrollTo().performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Bản nháp đã lưu").fetchSemanticsNodes().isNotEmpty() }
            val saved = runBlocking { app.drafts.restore(id, "compose:conversation", "new") }
            assertEquals(draft.copy(message = "Đã lưu\nChia sẻ"), Json.decodeFromString(CompositionDraft.serializer(), requireNotNull(saved)))
        } finally { runBlocking { app.drafts.discard(id, "compose:conversation", "new") } }
    }

    @Test fun lateSharePersistsOnceAndAnIdenticalNewShareStillRequiresADecision() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TuiVozApplication
        val id = -144L
        val incoming = androidx.compose.runtime.mutableStateOf("")
        val entry = androidx.compose.runtime.mutableIntStateOf(0)
        val consumed = java.util.concurrent.atomic.AtomicInteger()
        try {
            compose.setContent {
                TuiVozTheme {
                    androidx.compose.runtime.key(entry.intValue) {
                        DraftForm(app, Account(id, "test"), incoming.value, "reply", "123", onPrefillConsumed = {
                            consumed.incrementAndGet()
                            incoming.value = ""
                        })
                    }
                }
            }
            compose.waitUntil(5000) { compose.onAllNodes(hasSetTextAction() and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
            compose.runOnIdle { incoming.value = "Chia sẻ đến muộn" }
            compose.waitUntil(5000) { consumed.get() == 1 }
            compose.onNodeWithText("Chia sẻ đến muộn").assertExists()
            fun saved() = Json.decodeFromString<CompositionDraft>(requireNotNull(runBlocking { app.drafts.restore(id, "compose:reply", "123") }))
            assertEquals("Chia sẻ đến muộn", saved().message)
            compose.runOnIdle {
                entry.intValue++
                incoming.value = "Chia sẻ đến muộn"
            }
            compose.waitUntil(5000) { compose.onAllNodesWithText("Thêm vào bản nháp").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Giữ nguyên bản nháp").performScrollTo().performClick()
            compose.runOnIdle { assertEquals(2, consumed.get()) }
            assertEquals("Chia sẻ đến muộn", saved().message)
        } finally { runBlocking { app.drafts.discard(id, "compose:reply", "123") } }
    }

    @QueueEffects
    @Test fun lateShareKeepsLocalInputAndDoesNotAdoptAnotherEditorsRevision() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TuiVozApplication
        val id = -145L
        val incoming = androidx.compose.runtime.mutableStateOf("")
        val original = CompositionDraft("Đã lưu", target = "123")
        runBlocking { app.drafts.save(id, "compose:reply", "123", Json.encodeToString(CompositionDraft.serializer(), original)) }
        try {
            compose.setContent { TuiVozTheme { DraftForm(app, Account(id, "test"), incoming.value, "reply", "123") } }
            compose.waitUntil(5000) { compose.onAllNodesWithText("Đã lưu").fetchSemanticsNodes().isNotEmpty() }
            val local = original.copy(message = "Nội dung đang gõ")
            compose.onNode(hasSetTextAction()).performTextReplacement(local.message)
            // Let the composer finish its autosave before the competing editor reads a revision.
            compose.waitUntil(5000) { compose.onAllNodesWithText("Bản nháp đã lưu").fetchSemanticsNodes().isNotEmpty() }
            compose.waitForIdle()
            val other = original.copy(message = "Phiên khác")
            val encoded = Json.encodeToString(CompositionDraft.serializer(), other)
            val competingRevision = runBlocking {
                val snapshot = app.drafts.restoreSnapshot(id, "compose:reply", "123")
                assertEquals(local, Json.decodeFromString<CompositionDraft>(requireNotNull(snapshot.effective).text))
                app.drafts.save(id, "compose:reply", "123", encoded, snapshot)
            }
            compose.runOnIdle { incoming.value = "Chia sẻ đến muộn" }
            compose.waitUntil(5000) { compose.onAllNodesWithText("Thêm vào bản nháp").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText(local.message).assertExists()
            compose.onNodeWithText("Thêm vào bản nháp").performScrollTo().performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Tải lại bản nháp hiện tại").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText(local.message, substring = true).assertExists()
            assertEquals(competingRevision, runBlocking { app.drafts.restoreSnapshot(id, "compose:reply", "123") })
        } finally { runBlocking { app.drafts.discard(id, "compose:reply", "123") } }
    }

    @Test fun restoredStagedFilesRemainLocallyDetachableAfterARejectedDelete() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TuiVozApplication
        val id = -146L
        val draft = CompositionDraft("Giữ lại[ATTACH]7[/ATTACH]", target = "123", attachmentKey = "old",
            attachments = listOf(StagedAttachment(7, "photo.png")))
        val encoded = Json.encodeToString(CompositionDraft.serializer(), draft)
        runBlocking { app.drafts.save(id, "compose:reply", "123", encoded) }
        try {
            compose.setContent { TuiVozTheme { DraftForm(app, Account(id, "test"), "", "reply", "123") } }
            compose.waitUntil(5000) { compose.onAllNodesWithText("Tách ảnh khỏi bản nháp").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Xóa tệp").performScrollTo().performClick()
            compose.onNodeWithText("Giữ tệp").performClick()
            compose.onNodeWithText("Bỏ bản nháp").performScrollTo().performClick()
            compose.onNodeWithText("Giữ nguyên bản nháp").performClick()
            assertEquals(encoded, runBlocking { app.drafts.restore(id, "compose:reply", "123") })
            compose.onNodeWithText("Tách ảnh khỏi bản nháp").performScrollTo().performClick()
            compose.onNodeWithText("Quay lại").performClick()
            assertEquals(encoded, runBlocking { app.drafts.restore(id, "compose:reply", "123") })
            compose.onNodeWithText("Tách ảnh khỏi bản nháp").performClick()
            compose.onNodeWithText("Tách ảnh").performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Đã tách ảnh khỏi bản nháp").fetchSemanticsNodes().isNotEmpty() }
            val saved = runBlocking { app.drafts.restore(id, "compose:reply", "123") }
            assertEquals(CompositionDraft("Giữ lại", target = "123"), Json.decodeFromString(CompositionDraft.serializer(), requireNotNull(saved)))
        } finally { runBlocking { app.drafts.discard(id, "compose:reply", "123") } }
    }

    @Test fun interruptedUploadRestoresLockedThenDetachesWithoutSending() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TuiVozApplication
        val id = -42L
        val draft = CompositionDraft("Giữ lại[ATTACH]7[/ATTACH]", target = "123", attachmentKey = "old",
            attachments = listOf(StagedAttachment(7, "photo.png")), uploadPending = true)
        runBlocking { app.drafts.save(id, "compose:reply", "123", Json.encodeToString(CompositionDraft.serializer(), draft)) }
        try {
            compose.setContent { TuiVozTheme { DraftForm(app, Account(id, "test"), "", "reply", "123") } }
            val detach = "Tách ảnh khỏi bản nháp"
            compose.waitUntil(5000) { compose.onAllNodesWithText(detach).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Gửi trả lời").assertIsNotEnabled()
            compose.onNodeWithText(detach).performScrollTo().performClick()
            compose.onNodeWithText("Tách ảnh").performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Đã tách ảnh khỏi bản nháp").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Gửi trả lời").assertIsEnabled()
            val saved = runBlocking { app.drafts.restore(id, "compose:reply", "123") }
            assertEquals(CompositionDraft("Giữ lại", target = "123"), Json.decodeFromString(CompositionDraft.serializer(), requireNotNull(saved)))
        } finally { runBlocking { app.drafts.discard(id, "compose:reply", "123") } }
    }

    @Test fun dockedSendStaysReachableAcrossResizeWithSelectionAndStagedFile() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TuiVozApplication
        val bitmap = android.graphics.Bitmap.createBitmap(64, 64, android.graphics.Bitmap.Config.ARGB_8888)
        val uri = writePostSnapshot(app, 42, bitmap)
        val id = -95L
        val draft = CompositionDraft("Xin chào thế giới\n[ATTACH]7[/ATTACH]", target = "123", attachmentKey = "staged",
            attachments = listOf(StagedAttachment(7, "test.png", uri.toString())))
        runBlocking { app.drafts.save(id, "compose:reply", "123", Json.encodeToString(CompositionDraft.serializer(), draft)) }
        try {
            val height = mutableIntStateOf(600)
            compose.setContent {
                TuiVozTheme {
                    Box(Modifier.width(375.dp).height(height.intValue.dp)) {
                        DraftForm(app, Account(id, "test"), "", "reply", "123")
                    }
                }
            }
            compose.waitUntil(5000) {
                compose.onAllNodesWithText("test.png").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithText("Gửi trả lời").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Gửi trả lời").assertIsDisplayed()
            compose.onAllNodesWithText("Gửi trả lời").assertCountEquals(1)
            compose.onAllNodes(hasSetTextAction()).assertCountEquals(1)

            compose.onNode(hasSetTextAction()).performTextInputSelection(androidx.compose.ui.text.TextRange(0, 3))
            // Hide the IME while keeping the selection; the short-height box simulates a resize.
            val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
            fun shell(command: String): String =
                android.os.ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))
                    .bufferedReader().use { it.readText() }
            fun keyboardVisible() = automation.windows.any {
                it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD
            }
            val info = automation.serviceInfo
            val flagsBefore = info.flags
            try {
                automation.serviceInfo = info.apply {
                    flags = flagsBefore or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
                }
                compose.waitUntil("Composer keyboard opens", 15_000) { keyboardVisible() }
                shell("input keyevent KEYCODE_BACK")
                compose.waitUntil("First Back hides the keyboard", 5_000) { !keyboardVisible() }
            } finally {
                automation.serviceInfo = info.apply { flags = flagsBefore }
            }
            compose.runOnIdle { height.intValue = 220 }
            compose.waitForIdle()
            compose.onAllNodesWithText("Gửi trả lời").assertCountEquals(1)
            compose.onAllNodes(hasSetTextAction()).assertCountEquals(1)
            compose.onNodeWithText("Gửi trả lời").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Bỏ bản nháp").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Đậm").performScrollTo().performClick()
            compose.waitUntil(5000) {
                runBlocking {
                    app.drafts.restore(id, "compose:reply", "123")?.let { saved ->
                        Json.decodeFromString(CompositionDraft.serializer(), saved).message.startsWith("[b]Xin[/b]")
                    } == true
                }
            }
            compose.onNodeWithText("test.png").performScrollTo().assertIsDisplayed()
            compose.onAllNodesWithText("test.png").assertCountEquals(1)

            compose.runOnIdle { height.intValue = 600 }
            compose.waitForIdle()
            compose.onNodeWithText("Gửi trả lời").assertIsDisplayed()
            compose.onAllNodesWithText("Gửi trả lời").assertCountEquals(1)
            compose.onAllNodes(hasSetTextAction()).assertCountEquals(1)
            compose.onAllNodesWithText("test.png").assertCountEquals(1)
            val saved = runBlocking { app.drafts.restore(id, "compose:reply", "123") }
            val decoded = Json.decodeFromString(CompositionDraft.serializer(), requireNotNull(saved))
            assertTrue(decoded.message.startsWith("[b]Xin[/b]"))
            assertEquals(listOf(StagedAttachment(7, "test.png", uri.toString())), decoded.attachments)
        } finally {
            runBlocking { app.drafts.discard(id, "compose:reply", "123") }
            app.contentResolver.delete(uri, null, null)
        }
    }

    @Test fun structuredDraftSurvivesSerializationWithoutSubmission() {
        val original = CompositionDraft("[quote]saved[/quote]\nreply", "Thread title", "12")
        val saved = Json.encodeToString(CompositionDraft.serializer(), original)
        assertEquals(original, Json.decodeFromString<CompositionDraft>(saved))
    }
}
