package vn.tuivoz.app.ui.screens

import kotlinx.coroutines.*
import kotlinx.serialization.json.Json
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import vn.tuivoz.app.data.api.ApiError
import vn.tuivoz.app.data.api.TuiVozRepository
import vn.tuivoz.app.ui.components.StagedAttachment
import java.util.concurrent.TimeUnit

class AttachmentJournalTest {
    @Test fun editingAcrossImagesKeepsExactMarkupAndDeletesOnlyTheLastReference() {
        val sticker = """[IMG size="80x80"]https://i.imgur.com/sticker.png[/IMG]"""
        val file = "[ATTACH]7[/ATTACH]"
        val source = "a${sticker}b${file}c"
        val editor = EditorText(source)
        assertEquals("a①b②c", editor.text)
        assertEquals("a${sticker}new${file}c", editor.edited("a①new②c"))
        val draft = original.copy(message = source)
        assertTrue(draft.removedFiles("$file $file").isEmpty())
        assertTrue(draft.copy(message = "$file $file").removedFiles(file).isEmpty())
        assertEquals(listOf(7L), draft.removedFiles(editor.edited("a①bc")).map { it.id })
        assertEquals("ab${file}c", editor.edited("ab②c"))
    }

    @Test fun deletingFinalStagedImageClearsKeyAndRetainsSurroundingText() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"ok":true,"data":{}}"""))
        val value = original.copy(message = "A[attach=full]7[/attach]B", attachments = original.attachments.take(1))
        journal.delete(value, 7)
        assertEquals(value.copy(attachmentKey = null, attachments = emptyList(), message = "AB"), writes.last())
        assertEquals("/api/v1/attachments/7?key=key", server.takeRequest().path)
    }
    @get:Rule val server = MockWebServer()
    private val original = CompositionDraft(
        "Đầu [ATTACH]7[/ATTACH] giữa [ATTACH]8[/ATTACH] cuối", "Tiêu đề", "123", "key",
        listOf(StagedAttachment(7, "a.png"), StagedAttachment(8, "b.png"))
    )
    private val writes = mutableListOf<CompositionDraft>()
    private val journal by lazy {
        AttachmentJournal(TuiVozRepository(server.url("/").toString())) {
            val encoded = Json.encodeToString(CompositionDraft.serializer(), it)
            writes.add(Json.decodeFromString(CompositionDraft.serializer(), encoded))
        }
    }

    private suspend fun transfer(upload: Boolean, draft: CompositionDraft = original) {
        if (upload) journal.upload(draft, "key", "c.png", "image/png", byteArrayOf(1))
        else journal.delete(draft, 7)
    }

    @Test fun rejectedUploadAndDeleteRestoreExactEditableDraft() = runBlocking {
        for (upload in listOf(true, false)) {
            val status = if (upload) 413 else 403
            server.enqueue(MockResponse().setResponseCode(status).setBody(failure("rejected", "Không thể xử lý tệp.", status)))
            val failure = runCatching { transfer(upload) }.exceptionOrNull()
            assertTrue(failure is ApiError && failure.definitivelyRejected)
            assertEquals(listOf(original.copy(uploadPending = true), original), writes)
            writes.clear()
        }
        assertEquals(2, server.requestCount)
    }

    @Test fun rejectedFirstUploadReleasesNewKey() = runBlocking {
        val clean = CompositionDraft("Bản nháp", target = "123")
        server.enqueue(MockResponse().setResponseCode(422).setBody(failure("invalid_file", "Tệp không hợp lệ.", 422)))
        assertTrue(runCatching { transfer(true, clean) }.exceptionOrNull() is ApiError)
        assertEquals(clean, writes.last())
    }

    @Test fun uncertainResultsKeepStagedReferencesLockedAndNeverReplay() = runBlocking {
        for (upload in listOf(true, false)) {
            for (status in listOf(408, 502)) {
                server.enqueue(MockResponse().setResponseCode(status))
                assertTrue(runCatching { transfer(upload) }.exceptionOrNull() is ApiError)
                assertEquals(original.copy(uploadPending = true), writes.single())
                assertTrue(runCatching { transfer(upload, writes.single()) }.exceptionOrNull() is IllegalStateException)
                writes.clear()
            }
        }
        assertEquals(4, server.requestCount)
    }

    @Test fun cancellingDuringJournalSaveDoesNotLockOrDispatch() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val local = AttachmentJournal(TuiVozRepository(server.url("/").toString())) {
            writes.add(it)
            if (it.uploadPending) { started.complete(Unit); finish.await() }
        }
        val job = launch { local.delete(original, 7) }
        withTimeout(3000) { started.await() }
        job.cancel()
        finish.complete(Unit)
        job.join()
        assertEquals(original, writes.last())
        assertEquals(0, server.requestCount)
    }

    @Test fun cancellingAfterDispatchRetainsPendingKeyAndText() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val job = launch(Dispatchers.IO) { transfer(true) }
        assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        withTimeout(3000) { job.cancelAndJoin() }
        assertEquals(original.copy(uploadPending = true), writes.single())
        assertEquals(1, server.requestCount)
    }

    @Test fun partialDiscardDoesNotResurrectPreviouslyDeletedFile() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"ok":true,"data":{}}"""))
        server.enqueue(MockResponse().setResponseCode(403).setBody(failure("forbidden", "Không có quyền.", 403)))
        journal.delete(original, 7)
        val remaining = original.copy(message = "Đầu  giữa [ATTACH]8[/ATTACH] cuối", attachments = original.attachments.drop(1))
        assertEquals(remaining, writes.last())
        assertTrue(runCatching { journal.delete(writes.last(), 8) }.exceptionOrNull() is ApiError)
        assertEquals(remaining, writes.last())
        assertEquals(2, server.requestCount)
    }

    private fun failure(code: String, message: String, status: Int) =
        """{"ok":false,"error":{"code":"$code","message":"$message","status":$status}}"""
}
