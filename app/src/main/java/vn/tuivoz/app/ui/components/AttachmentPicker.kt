/** Photo Picker uploads bounded image data under a persisted destination attachment key. */
package vn.tuivoz.app.ui.components

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import android.net.Uri
import coil3.compose.AsyncImage
import android.provider.OpenableColumns
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import vn.tuivoz.app.LocalEndpointServices
import vn.tuivoz.app.endpointRepository
import vn.tuivoz.app.endpointSessions
import vn.tuivoz.app.ui.screens.AttachmentJournal
import vn.tuivoz.app.ui.screens.CompositionDraft
import vn.tuivoz.app.data.api.ApiPayloadReader

@Serializable data class StagedAttachment(val id: Long, val name: String, val previewUri: String? = null)

@Composable internal fun LocalPhotoPreview(uri: Uri?, name: String, description: String = "Ảnh đính kèm trên thiết bị") {
    var failed by remember(uri) { mutableStateOf(false) }
    if (uri?.scheme == "content" && !failed) {
        AsyncImage(uri, description, Modifier.fillMaxWidth().heightIn(min = 80.dp, max = 280.dp),
            onError = { failed = true })
    } else Text("Không còn quyền xem ảnh trên thiết bị: $name")
}

@Composable internal fun PhotoConfirmation(uri: Uri, onDismiss: () -> Unit, onUpload: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Xem trước ảnh") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            LocalPhotoPreview(uri, "Ảnh đã chọn")
            Text("Ảnh chỉ có trên thiết bị. Chọn Tải lên để đính kèm vào bản nháp.")
        } },
        confirmButton = { TextButton(onClick = onUpload) { Text("Tải lên") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Hủy") } })
}

@Composable internal fun AttachmentPicker(
    accountId: Long, kind: String, draft: CompositionDraft, journal: AttachmentJournal,
    enabled: Boolean, onBusy: (Boolean) -> Unit, requestRemoval: ((Long) -> Unit)? = null
) {
    val target = draft.target
    val attachments = draft.attachments
    val attachmentKey = draft.attachmentKey
    val context = LocalContext.current
    val services = LocalEndpointServices.current
    val repository = endpointRepository()
    val sessions = endpointSessions(repository)
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    var uploadJob by remember { mutableStateOf<Job?>(null) }
    fun busy(value: Boolean) { working = value; onBusy(value) }
    suspend fun checkAccount() {
        if (services?.active == false) throw CancellationException("Endpoint changed")
        val session = withContext(Dispatchers.IO) { sessions.current() }
        check(session.loggedIn && session.me?.userId == accountId) { "Tài khoản đã thay đổi." }
    }
    var selected by remember(accountId, kind, target) { mutableStateOf<Uri?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (enabled && !working) selected = uri
    }
    fun upload(uri: Uri) {
        if (enabled && !working) uploadJob = scope.launch {
            busy(true); error = null
            try {
                checkAccount()
                val destination = requireNotNull(target.toLongOrNull()?.takeIf { it > 0 }) { "Nhập ID đích trước khi đính kèm." }
                require(attachments.size < 20) { "Tối đa 20 tệp trong một bản nháp." }
                val file = withContext(Dispatchers.IO) {
                    val mime = context.contentResolver.getType(uri).orEmpty()
                    require(mime in setOf("image/png", "image/jpeg", "image/gif", "image/webp")) { "Chọn ảnh PNG, JPEG, GIF hoặc WebP." }
                    val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }?.take(200) ?: "image"
                    val bytes = requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                        val output = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        while (true) { val count = input.read(buffer); if (count < 0) break; require(output.size() + count <= 8 * 1024 * 1024) { "Ảnh vượt quá 8 MB." }; output.write(buffer, 0, count) }
                        output.toByteArray().also { require(it.isNotEmpty()) { "Tệp rỗng." } }
                    }
                    Triple(name, mime, bytes)
                }
                checkAccount()
                val key = attachmentKey ?: withContext(Dispatchers.IO) {
                    val raw = ApiPayloadReader.root(repository.composerAttachmentKey(kind, destination))
                    ApiPayloadReader.text(raw, "key").ifBlank { ApiPayloadReader.text(raw, "attachment_key") }.ifBlank { (raw["keys"] as? JsonObject)?.let { ApiPayloadReader.text(it, "key") }.orEmpty() }.also { require(it.isNotBlank()) { "Không lấy được khóa đính kèm." } }
                }
                journal.upload(draft, key, file.first, file.second, file.third, uri.toString())
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                error = e.message ?: "Không tải được ảnh."
            } finally { uploadJob = null; busy(false) }
        }
    }
    selected?.let { uri ->
        PhotoConfirmation(uri, onDismiss = { selected = null }, onUpload = { selected = null; upload(uri) })
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedButton(enabled = enabled && !working && target.toLongOrNull()?.let { it > 0 } == true, onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(if (working) "Đang xử lý đính kèm…" else "Chọn ảnh đính kèm (tối đa 8 MB)") }
        if (working) LinearProgressIndicator(Modifier.fillMaxWidth())
        uploadJob?.let { job -> TextButton(onClick = { job.cancel(CancellationException("Người dùng đã hủy tải ảnh.")) }) { Text("Hủy tải ảnh") } }
        attachments.forEach { attachment -> Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(attachment.name, Modifier.weight(1f), maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            TextButton(enabled = enabled && !working, onClick = {
                if (requestRemoval != null) requestRemoval(attachment.id) else scope.launch {
                busy(true)
                try {
                    checkAccount()
                    error = null
                    journal.delete(draft, attachment.id)
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    error = e.message
                }
                finally { busy(false) }
            } }) { Text("Xóa tệp") }
        } }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}
