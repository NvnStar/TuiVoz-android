/** Native composition with explicit destinations and account-scoped persistent drafts. */
package vn.tuivoz.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.BackHandler
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import android.provider.OpenableColumns
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import vn.tuivoz.app.TuiVozApplication
import vn.tuivoz.app.LocalEndpointServices
import vn.tuivoz.app.endpointRepository
import vn.tuivoz.app.endpointSessions
import vn.tuivoz.app.data.api.Account
import vn.tuivoz.app.data.api.ApiError
import vn.tuivoz.app.data.api.ApiPayloadReader
import vn.tuivoz.app.data.api.TuiVozRepository
import vn.tuivoz.app.data.local.DraftSnapshot
import vn.tuivoz.app.data.local.DraftConflictException
import vn.tuivoz.app.data.media.PikUpload
import vn.tuivoz.app.ui.components.AttachmentPicker
import vn.tuivoz.app.ui.components.StagedAttachment
import vn.tuivoz.app.ui.components.BBCodeRenderer
import vn.tuivoz.app.ui.components.LocalStagedAttachments
import vn.tuivoz.app.ui.components.SignInFeedback
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics

internal fun TuiVozRepository.recentDestination(kind: String, target: String): List<String> {
    val id = target.substringBefore(',').trim().toLong()
    if (kind == "editPost") {
        val row = ApiPayloadReader.root(post(id))["post"] as? JsonObject ?: return emptyList()
        return listOf(ApiPayloadReader.text(row, "message"))
    }
    fun fetch(page: Int) = when (kind) {
        "reply" -> threadPosts(id, page)
        "conversationReply" -> conversationMessages(id, page)
        "profileComment" -> profileComments(id, page)
        "thread" -> forumThreads(id, page)
        "conversation" -> conversations(page)
        "profile" -> profilePosts(id, page)
        else -> error("Đích không được hỗ trợ.")
    }
    val first = fetch(1)
    val chronological = kind in setOf("reply", "conversationReply", "profileComment")
    val last = ApiPayloadReader.lastPage(first)
    val raw = if (chronological && last > 1) fetch(last) else first
    val rows = ApiPayloadReader.rows(raw, "posts", "messages", "comments", "threads", "conversations", "profile_posts")
    return (if (chronological) rows.asReversed() else rows).take(5).map { row ->
        val text = ApiPayloadReader.text(row, "title").ifBlank { ApiPayloadReader.text(row, "message") }
        "${ApiPayloadReader.text(row, "username")} · ${text.take(240)}"
    }
}

@Serializable
data class CompositionDraft(val message: String = "", val title: String = "", val target: String = "", val attachmentKey: String? = null, val attachments: List<StagedAttachment> = emptyList(), val uploadPending: Boolean = false, val sendPending: Boolean = false, val prefixId: Long? = null) {
    fun removedFiles(next: String): List<StagedAttachment> = attachments.filter { file ->
        val tag = attachmentTag(file.id)
        tag.containsMatchIn(message) && !tag.containsMatchIn(next)
    }
    fun detachUploads(): CompositionDraft {
        val text = attachments.fold(message) { value, file -> value.replace(attachmentTag(file.id), "") }
        return copy(message = text, attachmentKey = null, attachments = emptyList(), uploadPending = false)
    }
}

internal fun attachmentTag(id: Long) =
    Regex("""\[attach(?:[ =][^]\r\n]*)?]\s*$id\s*\[/attach]""", RegexOption.IGNORE_CASE)

@Composable
 fun ComposerScreen(prefill: String = "", kind: String = "new", destination: String = "new", authRevision: Int = 0,
     authBusy: Boolean = false, authMessage: String? = null, onRecovery: (() -> Unit)? = null,
      onLogin: () -> Unit, onClose: () -> Unit = {}, onPrefillConsumed: () -> Unit = {},
      replyContext: ThreadReplyContext? = null, onPublished: (ThreadReplyResult) -> Unit = {}) {
    val app = LocalContext.current.applicationContext as TuiVozApplication
    val repository = endpointRepository()
    val sessions = endpointSessions(repository)
    var account by remember { mutableStateOf<Account?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var loading by remember(retry, authRevision) { mutableStateOf(true) }
    var loadError by remember(retry, authRevision) { mutableStateOf<String?>(null) }
    LaunchedEffect(retry, authRevision) {
        loading = true
        loadError = null
        try {
            val status = withContext(Dispatchers.IO) { sessions.current() }
            if (kind == "reply") check(status.verified)
            val verified = status.me?.takeIf { status.loggedIn && it.userId > 0 }
            if (replyContext != null && verified != null) {
                check(replyContext.viewer == 0L || verified.userId == replyContext.viewer)
                if (replyContext.viewer == 0L) {
                    val root = withContext(Dispatchers.IO) { ApiPayloadReader.root(repository.threadMeta(destination.toLong())) }
                    val meta = ApiPayloadReader.detail(root, "thread") ?: root
                    if (ApiPayloadReader.text(meta, "can_reply") != "true" ||
                        ("thread_id" in meta && ApiPayloadReader.id(meta, "thread_id") != destination.toLong())) {
                        loadError = "Bạn không thể trả lời chủ đề này."
                        return@LaunchedEffect
                    }
                }
            }
            account = verified
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            loadError = "Không kiểm tra được tài khoản."
        } finally { loading = false }
    }
    when {
        loading || loadError != null || account == null -> Box(Modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 440.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (loading) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text("Đang kiểm tra tài khoản…")
                } else if (loadError != null) {
                    Text(loadError.orEmpty(), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { retry++ }) { Text("Thử lại") }
                } else {
                    Text("Đăng nhập để soạn bài", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                    Text("Bạn cần có tài khoản để đăng bài. Xác nhận trên voz.vn rồi chọn mở lại TuiVoz.")
                    if (authBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    Button(enabled = !authBusy, onClick = onLogin, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("Đăng nhập với voz.vn")
                    }
                    SignInFeedback(authMessage, onRecovery.takeUnless { authBusy })
                }
                TextButton(onClick = onClose, modifier = Modifier.heightIn(min = 48.dp)) { Text("Quay lại") }
            }
        }
        else -> key(account!!.userId, kind, destination) {
            CompositionForm(app, account!!, prefill, kind, destination, onClose, onPrefillConsumed, replyContext, onPublished)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CompositionForm(app: TuiVozApplication, account: Account, prefill: String, kind: String, destination: String, onClose: () -> Unit, onPrefillConsumed: () -> Unit,
    replyContext: ThreadReplyContext?, onPublished: (ThreadReplyResult) -> Unit) {
    val choices = listOf("thread" to "Chủ đề", "conversation" to "Tin nhắn", "profile" to "Hồ sơ")
    val repository = endpointRepository()
    val profileWrites = kind !in setOf("new", "profile", "profileComment") || profileWritesAvailable(repository)
    var selected by rememberSaveable { mutableStateOf(if (kind == "new") "thread" else kind) }
    var prefillKind by rememberSaveable { mutableStateOf<String?>(null) }
    SideEffect { if (prefill.isNotBlank() && prefillKind == null) prefillKind = selected }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        if (kind != "reply") Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(if (kind in setOf("reply", "conversationReply", "profileComment")) "Trả lời" else "Tạo nội dung",
                Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = onClose, modifier = Modifier.heightIn(min = 48.dp)) { Text("Đóng") }
        }
        if (profileWrites || selected !in setOf("profile", "profileComment")) key(selected) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                DraftForm(app, account, prefill.takeIf { prefillKind == null || prefillKind == selected }.orEmpty(), selected, destination,
                    onPrefillConsumed = onPrefillConsumed, replyContext = replyContext, onPublished = onPublished,
                    onCloseReply = onClose.takeIf { kind == "reply" }, intro = {
                        Text("Gửi bằng tài khoản ${account.username}", style = MaterialTheme.typography.bodySmall)
                        if (kind != "reply") Text("Loại: ${composerKindLabel(selected)}", style = MaterialTheme.typography.bodySmall)
                        if (kind == "new") FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            choices.forEach { (value, label) ->
                                FilterChip(selected == value, onClick = { selected = value },
                                    enabled = value != "profile" || profileWrites, label = { Text(label) })
                            }
                        }
                        if (!profileWrites) Text("Ghi hồ sơ không khả dụng: cần quyền profile_post:write.", style = MaterialTheme.typography.bodySmall)
                    })
            }
        }
    }
}

private fun composerKindLabel(kind: String): String = when (kind) {
    "thread", "new" -> "Chủ đề"
    "conversation" -> "Tin nhắn"
    "profile" -> "Hồ sơ"
    "reply" -> "Trả lời chủ đề"
    "editPost" -> "Sửa bài viết"
    "conversationReply" -> "Trả lời tin nhắn"
    "profileComment" -> "Bình luận hồ sơ"
    else -> kind
}

private enum class ComposerField { TARGET, TITLE, MESSAGE }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DraftForm(app: TuiVozApplication, account: Account, prefill: String, kind: String, destination: String,
    onEditFinished: () -> Unit = {}, onWorking: (Boolean) -> Unit = {}, onPrefillConsumed: () -> Unit = {},
    replyContext: ThreadReplyContext? = null, onPublished: (ThreadReplyResult) -> Unit = {},
    onCloseReply: (() -> Unit)? = null, intro: (@Composable ColumnScope.() -> Unit)? = null) {
    val services = LocalEndpointServices.current
    val repository = endpointRepository()
    val sessions = endpointSessions(repository)
    val context = LocalContext.current
    val drafts = services?.drafts ?: app.drafts
    fun checkActivation() {
        if (services?.active == false) throw CancellationException("Endpoint changed")
    }
    val editing = kind == "editPost"
    val reply = kind == "reply"
    var confirmSend by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var confirmPik by remember { mutableStateOf(false) }
    var dirty by remember { mutableStateOf(false) }
    var explicitRemoval by remember { mutableStateOf<Long?>(null) }
    val scope = rememberCoroutineScope()
    val mutex = remember { Mutex() }
    val json = remember { Json { ignoreUnknownKeys = true } }
    var draft by remember { mutableStateOf(CompositionDraft(message = if (editing) prefill else "", target = if (destination == "new") "" else destination)) }
    var expected by remember { mutableStateOf<DraftSnapshot?>(null) }
    var conflict by remember { mutableStateOf(false) }
    var restored by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var uploading by remember { mutableStateOf(false) }
    var pikBusy by remember { mutableStateOf(false) }
    var pikJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var pikError by remember { mutableStateOf<String?>(null) }
    SideEffect { onWorking(busy || uploading || pikBusy) }
    var recent by remember { mutableStateOf<List<String>?>(null) }
    var destinationChecked by remember { mutableStateOf(false) }
    var offerShare by rememberSaveable(prefill) { mutableStateOf(false) }
    var confirmDetach by remember { mutableStateOf(false) }
    var confirmAbandon by remember { mutableStateOf(false) }
    var removal by remember { mutableStateOf<String?>(null) }
    val uncertain = draft.sendPending || draft.uploadPending
    var denied by remember(draft.target) { mutableStateOf(false) }
    var forums by remember { mutableStateOf<List<vn.tuivoz.app.data.api.ForumEntry>>(emptyList()) }
    LaunchedEffect(kind) {
        if (kind == "thread") try {
            forums = withContext(Dispatchers.IO) { repository.nodeEntries() }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
        }
    }
    val forum = forums.find { it.id == draft.target.toLongOrNull() && it.type == "Forum" }
    var postingRules by remember(draft.target) { mutableStateOf<vn.tuivoz.app.data.api.PostingRules?>(null) }
    var forumError by remember(draft.target) { mutableStateOf<String?>(null) }
    var forumLoading by remember(draft.target) { mutableStateOf(false) }
    var pickerOpen by remember { mutableStateOf(false) }
    LaunchedEffect(kind, draft.target) {
        if (kind != "thread" || draft.target.toLongOrNull() == null) {
            postingRules = null
            forumError = null
        } else {
            forumLoading = true
            forumError = null
            try {
                postingRules = withContext(Dispatchers.IO) { ApiPayloadReader.postingRules(repository.forum(draft.target.toLong())) }
                if (draft.prefixId != null && postingRules?.prefixes?.containsKey(draft.prefixId) != true) {
                    draft = draft.copy(prefixId = null)
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                postingRules = null
                forumError = e.message ?: "Không tải được quy định của chuyên mục."
            } finally { forumLoading = false }
        }
    }
    val prefixOk = kind != "thread" || (postingRules?.accepts(draft.prefixId) == true)
    val canSend = !denied && (kind != "thread" || (forum?.canCreate == true && prefixOk && !forumLoading))
    var notice by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var targetError by remember { mutableStateOf<String?>(null) }
    var titleError by remember { mutableStateOf<String?>(null) }
    var messageError by remember { mutableStateOf<String?>(null) }
    var blocker by remember { mutableStateOf<ComposerField?>(null) }
    var blockerAttempt by remember { mutableIntStateOf(0) }
    val targetBring = remember { BringIntoViewRequester() }
    val titleBring = remember { BringIntoViewRequester() }
    val bodyBring = remember { BringIntoViewRequester() }
    LaunchedEffect(blocker, blockerAttempt) {
        when (blocker) {
            ComposerField.TARGET -> runCatching { targetBring.bringIntoView() }
            ComposerField.TITLE -> runCatching { titleBring.bringIntoView() }
            ComposerField.MESSAGE -> runCatching { bodyBring.bringIntoView() }
            null -> Unit
        }
    }
    fun validateSend(value: CompositionDraft): ComposerField? {
        targetError = null
        titleError = null
        messageError = null
        val parts = value.target.split(',')
        val ids = parts.mapNotNull { it.trim().toLongOrNull()?.takeIf { id -> id > 0 } }
        if (ids.isEmpty() || ids.size != parts.size || (kind != "conversation" && ids.size != 1)) {
            targetError = "Nhập ID đích hợp lệ."
            return ComposerField.TARGET
        }
        if (editing && value.target != destination) {
            targetError = "Bài viết đã thay đổi."
            return ComposerField.TARGET
        }
        if (kind in setOf("thread", "conversation") && value.title.isBlank()) {
            titleError = "Nhập tiêu đề."
            return ComposerField.TITLE
        }
        if (value.message.isBlank()) {
            messageError = "Nhập nội dung."
            return ComposerField.MESSAGE
        }
        return null
    }
    val draftKind = "compose:$kind"
    suspend fun persist(value: CompositionDraft) {
        checkActivation()
        try {
            expected = drafts.save(account.userId, draftKind, destination,
                json.encodeToString(CompositionDraft.serializer(), value), expected)
        } catch (failure: DraftConflictException) {
            conflict = true
            error = "Bản nháp đã được sửa ở nơi khác. Nội dung hiện tại vẫn được giữ trên màn hình."
            throw failure
        }
    }
    val journal = remember(account.userId, kind, destination) {
        AttachmentJournal(repository) { next ->
            mutex.withLock {
                persist(next)
                draft = next
            }
        }
    }
    fun reloadCurrentDraft() {
        scope.launch {
            try {
                val snapshot = drafts.restoreSnapshot(account.userId, draftKind, destination)
                val restoredDraft = snapshot.effective?.text?.let { json.decodeFromString<CompositionDraft>(it) }
                if (reply && restoredDraft != null) check(restoredDraft.target == destination)
                expected = snapshot
                draft = restoredDraft ?: CompositionDraft(target = destination)
                dirty = false
                conflict = false
                error = null
                notice = "Đã tải lại bản nháp hiện tại"
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                error = "Không tải lại được bản nháp."
            }
        }
    }
    var offerLegacy by remember { mutableStateOf(false) }
    var resolveLegacy by remember { mutableIntStateOf(0) }
    LaunchedEffect(drafts, account.userId, kind, destination, resolveLegacy) {
        try {
            if (resolveLegacy == 0 && services != null && drafts.canAssociate(account.userId, draftKind, destination)) {
                offerLegacy = true
                return@LaunchedEffect
            }
             val snapshot = drafts.restoreSnapshot(account.userId, draftKind, destination)
             expected = snapshot
             val saved = snapshot.effective?.text
             if (saved != null) draft = json.decodeFromString<CompositionDraft>(saved)
            if (reply) check(draft.target == destination)
            if (editing && saved != null && prefill != draft.message) notice = "Đã khôi phục bản sửa trên thiết bị."
            restored = true
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            error = "Không khôi phục được bản nháp. Hãy quay lại để thử lại."
        }
    }
    LaunchedEffect(prefill, restored) {
        if (!restored || editing || prefill.isBlank()) return@LaunchedEffect
        try {
            mutex.withLock {
                if (expected?.effective == null && draft.message.isBlank() && !conflict && !draft.sendPending && !draft.uploadPending) {
                    val seeded = draft.copy(message = prefill)
                    draft = seeded
                    persist(seeded)
                    offerShare = false
                    onPrefillConsumed()
                } else {
                    offerShare = true
                }
            }
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            if (!conflict) error = "Không lưu được nội dung chia sẻ. Hãy quay lại để thử lại."
        }
    }
    if (offerLegacy && services != null) AlertDialog(
        onDismissRequest = { offerLegacy = false; resolveLegacy++ },
        title = { Text("Liên kết bản nháp cũ?") },
        text = {
            Text("Bản nháp cũ không ghi địa chỉ máy chủ. Chỉ chọn liên kết nếu máy chủ bạn đã dùng là ${services.origin.value}. " +
                "Lựa chọn này áp dụng cho các bản nháp cũ trên thiết bị và chỉ thực hiện một lần.")
        },
        confirmButton = {
            TextButton(onClick = {
                scope.launch {
                    try {
                        val session = withContext(Dispatchers.IO) { sessions.current() }
                        checkActivation()
                        check(session.loggedIn && session.me?.userId == account.userId)
                        check(app.endpointStore.associateLegacy(services.selection))
                        offerLegacy = false
                        resolveLegacy++
                    } catch (failure: Exception) {
                        if (failure is CancellationException) throw failure
                        offerLegacy = false
                        resolveLegacy++
                        error = "Không liên kết được bản nháp cũ. Hãy kiểm tra tài khoản và máy chủ."
                    }
                }
            }) { Text("Liên kết") }
        },
        dismissButton = { TextButton(onClick = { offerLegacy = false; resolveLegacy++ }) { Text("Bỏ qua") } }
    )
    fun update(value: CompositionDraft) {
        draft = value
        dirty = true
        if (conflict) return
        notice = "Đang lưu bản nháp…"
        scope.launch {
            try {
                mutex.withLock { persist(value) }
                if (draft == value) {
                    dirty = false
                    notice = "Bản nháp đã lưu"
                    if (error == "Không lưu được bản nháp.") error = null
                }
            }
            catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                if (failure is DraftConflictException) {
                    conflict = true
                    error = "Bản nháp đã được sửa ở nơi khác. Nội dung hiện tại vẫn được giữ trên màn hình."
                } else { notice = null; error = "Không lưu được bản nháp." }
            }
        }
    }
    val pikPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null && restored && !busy && !uploading && !pikBusy && !uncertain) pikJob = scope.launch {
            pikBusy = true
            pikError = null
            try {
                checkActivation()
                val file = withContext(Dispatchers.IO) {
                    val resolver = context.contentResolver
                    val mime = resolver.getType(uri).orEmpty()
                    require(PikUpload.isAllowed(mime)) { "Chỉ hỗ trợ JPEG, PNG, WebP, GIF, BMP hoặc AVIF." }
                    val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                        if (cursor.moveToFirst()) cursor.getString(0) else null
                    }?.take(120) ?: "image"
                    val bytes = requireNotNull(resolver.openInputStream(uri)) { "Không mở được ảnh." }.use { input ->
                        val output = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            require(output.size() + count <= PikUpload.MAX_ORIGINAL_BYTES) { "Ảnh quá lớn (tối đa 12 MB)." }
                            output.write(buffer, 0, count)
                        }
                        output.toByteArray()
                    }
                    Triple(name, mime, bytes)
                }
                val prepared = withContext(Dispatchers.IO) { PikUpload.prepare(file.first, file.second, file.third) }
                checkActivation()
                val uploaded = PikUpload.upload(repository, prepared)
                checkActivation()
                val current = draft
                val tag = "[IMG]${uploaded.url}[/IMG]"
                val next = if (current.message.isBlank()) tag else current.message.trimEnd() + "\n" + tag
                update(current.copy(message = next))
                notice = "Đã chèn ảnh từ pik.vn"
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                pikError = e.message ?: "Không tải được ảnh lên pik.vn."
            } finally {
                pikBusy = false
                pikJob = null
            }
        }
    }
    val editable = restored && !busy && !uploading && !pikBusy && !uncertain && !conflict && !offerShare
    fun closeReply() {
        if (busy || uploading || pikBusy) return
        if (!dirty) { onCloseReply?.invoke(); return }
        if (conflict) return
        busy = true
        scope.launch {
            try {
                mutex.withLock { if (dirty) persist(draft) }
                dirty = false
                onCloseReply?.invoke()
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                error = "Không lưu được bản nháp. Nhấn Đóng để thử lại."
            } finally { busy = false }
        }
    }
    BackHandler(enabled = vn.tuivoz.app.ui.LocalEntryIsCurrent.current && onCloseReply != null && !WindowInsets.isImeVisible,
        onBack = ::closeReply)
    fun send() {
            if (!editable || busy || !canSend || draft.message.isBlank()) return
            val firstBlocker = validateSend(draft)
            if (firstBlocker != null) {
                blocker = firstBlocker
                blockerAttempt++
                return
            }
            blocker = null
            busy = true
            scope.launch {
                var sent = false
                try {
                    val value = draft
                    val ids = value.target.split(',').mapNotNull { it.trim().toLongOrNull()?.takeIf { id -> id > 0 } }
                    require(ids.isNotEmpty() && value.target.split(',').size == ids.size && (kind == "conversation" || ids.size == 1)) { "Nhập ID đích hợp lệ." }
                    if (editing || reply) require(value.target == destination) { "Bài viết đã thay đổi." }
                    if (kind in setOf("thread", "conversation")) require(value.title.isNotBlank()) { "Nhập tiêu đề." }
                    withContext(Dispatchers.IO) {
                        val current = sessions.current()
                        check(current.verified && current.loggedIn && current.me?.userId == account.userId) { "Tài khoản đã thay đổi. Bản nháp vẫn thuộc tài khoản ban đầu." }
                    }
                    val pending = value.copy(sendPending = true)
                    mutex.withLock { persist(pending) }
                    draft = pending
                    val response = withContext(Dispatchers.IO) {
                        checkActivation()
                        when (kind) {
                            "reply" -> repository.createPost(ids.single(), value.message, value.attachmentKey)
                            "editPost" -> repository.editPost(ids.single(), value.message, value.attachmentKey)
                            "conversationReply" -> repository.replyConversation(ids.single(), value.message)
                            "profileComment" -> repository.createProfileComment(ids.single(), value.message)
                            "thread" -> repository.createThread(ids.single(), value.title, value.message, prefixId = value.prefixId, attachmentKey = value.attachmentKey)
                            "conversation" -> repository.createConversation(ids, value.title, value.message)
                            "profile" -> repository.createProfilePost(ids.single(), value.message)
                            else -> error("Đích không được hỗ trợ.")
                        }
                    }
                    sent = true
                    withContext(Dispatchers.IO) {
                        try {
                            when (kind) {
                                "reply" -> repository.invalidateThreadCache(threadId = ids.single())
                                "editPost" -> {
                                    repository.invalidateAllThreadPages()
                                    repository.invalidateThreadCache()
                                }
                                "thread" -> repository.invalidateForumCache(forumId = ids.single())
                                else -> Unit
                            }
                        } catch (e: CancellationException) { throw e } catch (_: Exception) { }
                    }
                     mutex.withLock { checkActivation(); expected = drafts.sent(account.userId, draftKind, destination, expected) }
                    draft = CompositionDraft(target = value.target)
                    dirty = false
                     onPrefillConsumed()
                    error = null
                    notice = "Đã gửi"
                    if (editing) onEditFinished()
                    if (reply) {
                        val location = withContext(Dispatchers.Default) { replyLocation(ids.single(), response) }
                        withContext(Dispatchers.Main.immediate) {
                            checkActivation()
                            onPublished(ThreadReplyResult(ids.single(), account.userId, location,
                                services?.activation ?: repository.origin.namespace))
                        }
                    }
                } catch (failure: Exception) {
                    if (failure is CancellationException) throw failure
                    val apiError = failure as? ApiError
                    if (!sent && draft.sendPending && apiError?.definitivelyRejected == true) {
                        update(draft.copy(sendPending = false))
                    }
                    denied = apiError != null && (apiError.permissionDenied || apiError.missingScope != null || apiError.code == "missing_scope")
                    error = if (denied) "Không khả dụng: ${apiError?.missingScope ?: failure.message}"
                        else if (sent && draft.sendPending) "Đã gửi nhưng không xóa được bản nháp. Không gửi lại."
                        else if (sent) "Đã gửi trả lời. Hãy quay lại chủ đề để kiểm tra."
                        else failure.message ?: "Gửi thất bại; bản nháp được giữ lại."
                } finally { busy = false }
            }
    }
    if (confirmSend) AlertDialog(onDismissRequest = { confirmSend = false }, title = { Text("Chỉ gửi trích dẫn?") },
        dismissButton = { TextButton(onClick = { confirmSend = false }) { Text("Viết thêm") } },
        confirmButton = { TextButton(onClick = { confirmSend = false; send() }) { Text("Gửi trích dẫn") } })
    val sendAction: @Composable () -> Unit = {
        Button(enabled = canSend && editable && draft.message.isNotBlank(), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            onClick = { if (reply && quoteOnly(draft.message)) confirmSend = true else send() }) {
            Text(if (editing) (if (busy) "Đang lưu…" else "Lưu thay đổi") else if (busy) "Đang gửi…" else if (reply) "Gửi trả lời" else "Gửi")
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().imePadding()) {
        val docked = maxHeight >= 240.dp && maxHeight - 64.dp >= 160.dp
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = if (docked) 16.dp else 0.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onCloseReply != null) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(replyContext?.title?.takeIf { it.isNotBlank() } ?: "Chủ đề #$destination",
                        Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = ::closeReply, enabled = !busy && !uploading && !pikBusy) { Text("Đóng") }
                }
                intro?.invoke(this)
                if (restored && offerShare && !busy && !uploading && !uncertain && !conflict) {
                    Text(if (kind == "reply") "Trích dẫn: ${BBCodeRenderer.plainText(prefill).take(160)}" else "Nội dung được chia sẻ: ${prefill.take(160)}")
                    TextButton(onClick = {
                        val appended = draft.copy(message = listOf(draft.message, prefill).filter { it.isNotBlank() }.joinToString("\n"))
                        draft = appended
                        busy = true
                        scope.launch {
                            try {
                                mutex.withLock { persist(appended) }
                                offerShare = false
                                notice = "Bản nháp đã lưu"
                                onPrefillConsumed()
                            } catch (failure: Exception) {
                                if (failure is CancellationException) throw failure
                                if (!conflict) error = "Không lưu được nội dung chia sẻ. Nội dung hiện tại vẫn được giữ trên màn hình."
                            } finally { busy = false }
                        }
                    }) { Text("Thêm vào bản nháp") }
                    TextButton(onClick = { offerShare = false; onPrefillConsumed() }) { Text("Giữ nguyên bản nháp") }
                }
                if (kind == "thread") {
                    Box(Modifier.fillMaxWidth().bringIntoViewRequester(targetBring)) {
                        OutlinedButton(
                            onClick = { pickerOpen = true },
                            enabled = restored && !busy && !uploading && !uncertain && !conflict && draft.attachments.isEmpty() && draft.attachmentKey == null,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        ) { Text(forum?.title ?: if (draft.target.isBlank()) "Chọn chuyên mục" else "Chuyên mục #${draft.target}") }
                        DropdownMenu(expanded = pickerOpen, onDismissRequest = { pickerOpen = false }) {
                            forums.filter { it.type == "Forum" && it.canCreate }.forEach { option ->
                                DropdownMenuItem(text = { Text(option.title) }, onClick = {
                                    pickerOpen = false
                                    if (option.id.toString() != draft.target) {
                                        targetError = null
                                        update(draft.copy(target = option.id.toString(), prefixId = null))
                                    }
                                })
                            }
                            if (forums.none { it.type == "Forum" && it.canCreate }) DropdownMenuItem(text = { Text("Không có chuyên mục khả dụng") }, enabled = false, onClick = {})
                        }
                    }
                    targetError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    if (forumLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                    forumError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    postingRules?.let { rules ->
                        if (rules.prefixes.isNotEmpty()) {
                            if (rules.required) Text("Tiền tố bắt buộc", style = MaterialTheme.typography.bodySmall)
                            var prefixOpen by remember(draft.target) { mutableStateOf(false) }
                            Box {
                                OutlinedButton(onClick = { prefixOpen = true }, enabled = restored && !busy && !uploading && !uncertain && !conflict, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                                    Text(rules.prefixes[draft.prefixId] ?: if (rules.required) "Chọn tiền tố bắt buộc" else "Không dùng tiền tố")
                                }
                                DropdownMenu(expanded = prefixOpen, onDismissRequest = { prefixOpen = false }) {
                                    if (!rules.required) DropdownMenuItem(text = { Text("Không dùng tiền tố") }, onClick = { prefixOpen = false; update(draft.copy(prefixId = null)) })
                                    rules.prefixes.forEach { (id, label) -> DropdownMenuItem(text = { Text(label) }, onClick = { prefixOpen = false; update(draft.copy(prefixId = id)) }) }
                                }
                            }
                        }
                        if (!prefixOk) Text("Chuyên mục yêu cầu tiền tố khả dụng.", color = MaterialTheme.colorScheme.error)
                    }
                } else if (kind !in setOf("reply", "editPost", "conversationReply", "profileComment")) OutlinedTextField(draft.target, { next ->
                    targetError = null
                    update(draft.copy(target = next))
                }, enabled = restored && !busy && !uploading && !uncertain && !conflict && draft.attachmentKey == null,
                    isError = targetError != null,
                    supportingText = targetError?.let { { Text(it) } },
                    label = { Text(when (kind) { "conversation" -> "ID người nhận (cách nhau bằng dấu phẩy)"; else -> "ID thành viên" }) },
                    modifier = Modifier.fillMaxWidth().bringIntoViewRequester(targetBring))
                if (kind in setOf("thread", "conversation")) OutlinedTextField(draft.title, { next ->
                    titleError = null
                    update(draft.copy(title = next))
                }, enabled = restored && !busy && !uploading && !conflict, label = { Text("Tiêu đề") },
                    isError = titleError != null,
                    supportingText = titleError?.let { { Text(it) } },
                    modifier = Modifier.fillMaxWidth().bringIntoViewRequester(titleBring))
                if (kind == "thread" && draft.target.isNotBlank()) Text(if (canSend) forum!!.title else "Không thể tạo chủ đề tại chuyên mục này.")
                if (kind in setOf("editPost", "conversationReply", "profileComment") && destination.isNotBlank()) {
                    val label = when (kind) {
                        "reply" -> "Trả lời chủ đề #$destination"
                        "editPost" -> "Sửa bài viết #$destination"
                        "conversationReply" -> "Trả lời hội thoại #$destination"
                        else -> "Bình luận bài hồ sơ #$destination"
                    }
                    Text(label, style = MaterialTheme.typography.bodySmall)
                }
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    notice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    error?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error) }
                    if (conflict) TextButton(onClick = ::reloadCurrentDraft, enabled = !busy) { Text("Tải lại bản nháp hiện tại") }
                    if (draft.sendPending && !busy) {
                        Text("Kết quả gửi chưa rõ. Kiểm tra đích trước khi gửi lại.")
                        TextButton(onClick = {
                             busy = true
                             scope.launch {
                                 try {
                                     recent = null
                                     destinationChecked = false
                                     recent = withContext(Dispatchers.IO) {
                                        val session = sessions.current()
                                        check(session.loggedIn && session.me?.userId == account.userId) { "Tài khoản đã thay đổi." }
                                        repository.recentDestination(kind, draft.target)
                                    }
                                    error = null
                                } catch (e: Exception) {
                                    if (e is CancellationException) throw e
                                     if ((e as? ApiError)?.status in 403..404) destinationChecked = true
                                     error = e.message
                                } finally { busy = false }
                            }
                        }) { Text("Tải lại đích") }
                         if (recent != null || destinationChecked) {
                             recent?.takeIf { it.isNotEmpty() }?.let { rows ->
                                 Text("Nội dung gần đây (có thể chưa đầy đủ):")
                                 rows.forEach { Text(it) }
                             }
                             if (destinationChecked && recent == null) Text("Không thể xác minh đích. Nội dung hoặc tệp có thể vẫn còn trên máy chủ.")
                            TextButton(onClick = {
                                recent = null
                                destinationChecked = false
                                update(draft.copy(sendPending = false))
                            }) { Text("Đã kiểm tra, tiếp tục soạn") }
                             TextButton(onClick = { confirmAbandon = true }) { Text("Xóa bản nháp trên thiết bị") }
                         }
                     }
                     if ((draft.uploadPending || draft.attachments.isNotEmpty()) && !uploading) {
                         Text(if (draft.uploadPending) "Chưa rõ kết quả tải hoặc xóa ảnh. Kiểm tra đích trước khi tiếp tục."
                             else "Nếu không thể xóa ảnh trên máy chủ, bạn có thể tách ảnh khỏi bản nháp trên thiết bị.")
                         TextButton(enabled = !busy, onClick = { confirmDetach = true }) { Text("Tách ảnh khỏi bản nháp") }
                    }
                }
                CompositionLocalProvider(LocalStagedAttachments provides draft.attachments) {
                    Column(Modifier.fillMaxWidth().bringIntoViewRequester(bodyBring)) {
                        MessageEditor(draft.message, editable, reply = reply, context = replyContext,
                            error = messageError) { next ->
                            messageError = null
                            if (draft.removedFiles(next).isEmpty()) update(draft.copy(message = next))
                            else removal = next
                        }
                    }
                }
                removal?.let { next ->
                    val removed = draft.attachments.filter { it.id == explicitRemoval || it in draft.removedFiles(next) }
                    AlertDialog(onDismissRequest = { removal = null; explicitRemoval = null }, title = { Text("Xóa tệp đính kèm?") },
                        text = { Text("Xóa khỏi bản nháp và máy chủ: ${removed.joinToString { it.name }}") },
                        dismissButton = { TextButton(onClick = { removal = null; explicitRemoval = null }) { Text("Giữ tệp") } },
                        confirmButton = { TextButton(onClick = {
                            removal = null
                            explicitRemoval = null
                            busy = true
                            scope.launch {
                                try {
                                    val session = withContext(Dispatchers.IO) { sessions.current() }
                                    check(session.verified && session.loggedIn && session.me?.userId == account.userId) { "Tài khoản đã thay đổi." }
                                    removed.forEach { journal.delete(draft, it.id) }
                                    update(draft.copy(message = next))
                                } catch (e: Exception) {
                                    if (e is CancellationException) throw e
                                    error = e.message ?: "Không xóa được tệp."
                                } finally { busy = false }
                            }
                        }) { Text("Xóa tệp") } })
                }
                if (editing || kind == "reply" || forum?.canUpload == true || draft.attachments.isNotEmpty()) {
                    AttachmentPicker(account.userId, kind, draft, journal,
                        enabled = restored && !busy && !pikBusy && !uncertain && !conflict && !offerShare && canSend,
                        onBusy = { uploading = it }, requestRemoval = if (reply) ({ id ->
                            explicitRemoval = id
                            removal = draft.message.replace(attachmentTag(id), "")
                        }) else null)
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedButton(
                        enabled = editable && canSend,
                        onClick = { if (reply) confirmPik = true else pikPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                    ) { Text(if (pikBusy) "Đang tải ảnh lên pik.vn…" else "Chèn ảnh pik.vn") }
                    if (confirmPik) AlertDialog(onDismissRequest = { confirmPik = false },
                        title = { Text("Ảnh sẽ được tải lên pik.vn bên ngoài diễn đàn.") },
                        dismissButton = { TextButton(onClick = { confirmPik = false }) { Text("Hủy") } },
                        confirmButton = { TextButton(onClick = {
                            confirmPik = false
                            pikPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        }) { Text("Chọn ảnh") } })
                    if (pikBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    pikJob?.let { job ->
                        TextButton(onClick = { job.cancel(CancellationException("Người dùng đã hủy tải ảnh.")) }) { Text("Hủy tải ảnh pik.vn") }
                    }
                    Text("Ảnh sẽ được tải lên pik.vn và chèn dạng [IMG] vào bài; không tạo tệp đính kèm diễn đàn.", style = MaterialTheme.typography.bodySmall)
                    pikError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
                if (confirmDetach) AlertDialog(
                    onDismissRequest = { confirmDetach = false },
                    title = { Text("Tách tất cả ảnh đã tải?") },
                    text = { Text("Giữ nội dung văn bản và bỏ khóa tải cũ. Ảnh có thể vẫn còn trên máy chủ. Không tự tải lại hoặc gửi bài.") },
                    dismissButton = { TextButton(onClick = { confirmDetach = false }) { Text("Quay lại") } },
                    confirmButton = { TextButton(onClick = {
                        confirmDetach = false
                        busy = true
                        scope.launch {
                            try {
                                 val next = draft.detachUploads()
                                  mutex.withLock { persist(next); draft = next }
                                 error = null
                                notice = "Đã tách ảnh khỏi bản nháp"
                            } catch (e: Exception) {
                                if (e is CancellationException) throw e
                                error = "Không lưu được bản nháp."
                            } finally { busy = false }
                        }
                    }) { Text("Tách ảnh") } }
                )
                if (confirmAbandon) AlertDialog(
                    onDismissRequest = { confirmAbandon = false },
                    title = { Text("Xóa bản nháp trên thiết bị?") },
                    text = { Text("Chỉ xóa bản nháp trên thiết bị. Bài viết hoặc tệp có thể vẫn còn trên máy chủ; ứng dụng sẽ không gửi yêu cầu xóa.") },
                    dismissButton = { TextButton(onClick = { confirmAbandon = false }) { Text("Quay lại") } },
                    confirmButton = { TextButton(onClick = {
                        confirmAbandon = false
                        busy = true
                        scope.launch {
                            try {
                                mutex.withLock { checkActivation(); expected = drafts.sent(account.userId, draftKind, destination, expected) }
                                draft = CompositionDraft(target = draft.target)
                                if (editing) onEditFinished()
                                recent = null
                                destinationChecked = false
                                notice = "Đã xóa bản nháp trên thiết bị"
                            } catch (e: Exception) {
                                if (e is CancellationException) throw e
                                error = e.message
                            } finally { busy = false }
                        }
                    }) { Text("Xóa trên thiết bị") } }
                )
                if (!docked) {
                    Box(Modifier.fillMaxWidth().padding(top = 8.dp)) { sendAction() }
                }
                Spacer(Modifier.height(16.dp))
                fun discard() {
                    if (!editable || busy) return
                    busy = true
                    scope.launch {
                        try {
                            if (draft.attachments.isNotEmpty()) {
                                val session = withContext(Dispatchers.IO) { sessions.current() }
                                check(session.verified && session.loggedIn && session.me?.userId == account.userId) { "Tài khoản đã thay đổi." }
                                draft.attachments.forEach { journal.delete(draft, it.id) }
                            }
                             mutex.withLock { checkActivation(); expected = drafts.discard(account.userId, draftKind, destination, expected) }
                            draft = CompositionDraft(message = if (editing) prefill else "", target = draft.target)
                            dirty = false
                             onPrefillConsumed()
                            notice = "Đã bỏ bản nháp"
                        } catch (failure: Exception) {
                            if (failure is CancellationException) throw failure
                            error = "Không bỏ được bản nháp."
                        } finally { busy = false }
                    }
                }
                TextButton(enabled = editable, onClick = { if (reply) confirmDiscard = true else discard() }) { Text("Bỏ bản nháp") }
                if (confirmDiscard) AlertDialog(onDismissRequest = { confirmDiscard = false },
                    title = { Text("Bỏ bản nháp?") },
                    text = { Text("Nội dung sẽ bị xóa." + if (draft.attachments.isEmpty()) "" else
                        " Xóa tệp khỏi máy chủ: ${draft.attachments.joinToString { it.name }}") },
                    dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("Giữ nguyên bản nháp") } },
                    confirmButton = { TextButton(onClick = { confirmDiscard = false; discard() }) { Text("Xác nhận bỏ") } })
            }
            if (docked) {
                HorizontalDivider()
                Box(Modifier.fillMaxWidth().padding(top = 8.dp)) { sendAction() }
            }
        }
    }
}
