/** Record each remote mutation before dispatch, and only undo it on a definite rejection. */
package vn.tuivoz.app.ui.screens

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import vn.tuivoz.app.data.api.ApiError
import vn.tuivoz.app.data.api.ApiPayloadReader
import vn.tuivoz.app.data.api.TuiVozRepository
import vn.tuivoz.app.ui.components.StagedAttachment

internal class AttachmentJournal(
    private val repository: TuiVozRepository,
    private val save: suspend (CompositionDraft) -> Unit
) {
    private suspend fun mutate(
        draft: CompositionDraft, key: String?, operation: suspend () -> CompositionDraft
    ) {
        check(!draft.uploadPending && !draft.sendPending)
        currentCoroutineContext().ensureActive()
        withContext(NonCancellable) { save(draft.copy(attachmentKey = key, uploadPending = true)) }
        val context = currentCoroutineContext()
        if (!context.isActive) {
            withContext(NonCancellable) { save(draft) }
            context.ensureActive()
        }
        val result = try {
            operation()
        } catch (error: ApiError) {
            if (error.definitivelyRejected) withContext(NonCancellable) { save(draft) }
            throw error
        }
        withContext(NonCancellable) { save(result) }
    }

    suspend fun upload(draft: CompositionDraft, key: String, name: String, mime: String, bytes: ByteArray, previewUri: String? = null) =
        mutate(draft, key) {
            val raw = repository.uploadAttachmentCancellable(key, name, mime, bytes)
            val root = ApiPayloadReader.root(raw)
            val attachment = (root["attachment"] ?: root["Attachment"]) as? JsonObject
            val id = attachment?.let { ApiPayloadReader.id(it, "attachment_id") }
                ?: throw ApiError(0, "uncertain_result", "Máy chủ không trả ID ảnh. Kiểm tra đích trước khi tải lại.", uncertain = true)
            draft.copy(
                attachmentKey = key,
                attachments = draft.attachments + StagedAttachment(id, name, previewUri),
                message = draft.message + "\n[ATTACH]$id[/ATTACH]"
            )
        }

    suspend fun delete(draft: CompositionDraft, id: Long) = mutate(draft, draft.attachmentKey) {
        withContext(Dispatchers.IO) { repository.deleteAttachment(id, draft.attachmentKey) }
        draft.copy(
            attachmentKey = draft.attachmentKey.takeIf { draft.attachments.any { file -> file.id != id } },
            attachments = draft.attachments.filterNot { it.id == id },
            message = draft.message.replace(attachmentTag(id), "")
        )
    }
}
