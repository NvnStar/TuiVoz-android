package vn.tuivoz.app.ui.screens

import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.withResumed
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.*
import kotlinx.serialization.json.Json
import vn.tuivoz.app.data.api.ApiPayloadReader
import vn.tuivoz.app.data.api.PostEntry
import vn.tuivoz.app.data.local.DraftConflictException
import vn.tuivoz.app.data.local.DraftRepository
import vn.tuivoz.app.data.local.DraftSnapshot
import vn.tuivoz.app.ui.components.BBCodeRenderer

data class ThreadReplyContext(val title: String, val viewer: Long, val source: Long? = null)
data class ReplyLocation(val post: Long? = null, val page: Int? = null)
data class ThreadReplyResult(val thread: Long, val viewer: Long, val location: ReplyLocation,
    val activation: String, val request: String = java.util.UUID.randomUUID().toString())

internal fun replyLocation(thread: Long, raw: String): ReplyLocation = try {
    val root = ApiPayloadReader.root(raw)
    val post = ApiPayloadReader.detail(root, "post") ?: root
    val pagination = ApiPayloadReader.pagination(root)
    if (listOf(root, post).any { "thread_id" in it && ApiPayloadReader.id(it, "thread_id") != thread }) ReplyLocation()
    else ReplyLocation(ApiPayloadReader.id(post, "post_id") ?: ApiPayloadReader.id(root, "post_id"),
        (pagination?.let { ApiPayloadReader.id(it, "last_page") ?: ApiPayloadReader.id(it, "lastPage") }
            ?: ApiPayloadReader.id(root, "lastPage"))?.takeIf { it <= Int.MAX_VALUE }?.toInt())
} catch (_: Exception) { ReplyLocation() }

internal fun CompositionDraft.appendQuote(thread: Long, post: PostEntry): CompositionDraft {
    if (target != thread.toString() || sendPending || uploadPending) throw DraftConflictException()
    require(post.id > 0)
    if (editorBlocks(message).any { it.source?.postId == post.id }) return this
    val block = BBCodeRenderer.quoteBlock(post.copy(message = post.actions.originalMessage.orEmpty()))
    require(block.substringAfter('\n').substringBeforeLast("[/QUOTE]").isNotBlank()) {
        "Không có nội dung gốc để trích dẫn. Hãy trả lời chủ đề."
    }
    return copy(message = message + (if (message.isEmpty() || message.endsWith('\n')) "" else "\n") + block)
}

internal fun quoteOnly(message: String): Boolean {
    val blocks = editorBlocks(message)
    var cursor = 0
    for (block in blocks) {
        if (block.source == null || message.substring(cursor, block.range.first).isNotBlank()) return false
        cursor = block.range.last + 1
    }
    return cursor > 0 && message.substring(cursor).isBlank()
}

internal data class ReplySnapshot(val revision: DraftSnapshot, val draft: CompositionDraft, val legacy: Boolean) {
    val sources = editorBlocks(draft.message).mapNotNull { it.source }
    val pending = legacy || draft.uploadPending || draft.sendPending
    val exists = revision.effective != null || pending
}

internal class ReplyDrafts(private val store: DraftRepository, private val viewer: Long, private val thread: Long) {
    private val json = Json { ignoreUnknownKeys = true }
    private val destination = thread.toString()
    private val kind = "compose:reply"

    suspend fun read(): ReplySnapshot {
        require(viewer > 0 && thread > 0)
        val legacy = store.canAssociate(viewer, kind, destination)
        val snapshot = store.restoreSnapshot(viewer, kind, destination)
        val draft = snapshot.effective?.let { json.decodeFromString<CompositionDraft>(it.text) }
            ?: CompositionDraft(target = destination)
        if (draft.target != destination) throw DraftConflictException()
        return ReplySnapshot(snapshot, draft, legacy)
    }

    suspend fun save(before: ReplySnapshot, next: CompositionDraft): ReplySnapshot {
        if (before.pending || store.canAssociate(viewer, kind, destination)) throw DraftConflictException()
        val revision = store.save(viewer, kind, destination, json.encodeToString(CompositionDraft.serializer(), next),
            expected = before.revision)
        return ReplySnapshot(revision, next, false)
    }
}

internal class ReplyActions {
    var summary by mutableStateOf<ReplySnapshot?>(null)
    var busy by mutableStateOf(false)
    var feedback by mutableStateOf<String?>(null)
    var reload by mutableIntStateOf(0)
    var failed by mutableStateOf(false)
    var collect: (PostEntry?, Boolean) -> Unit = { _, _ -> }
    val label get() = when {
        summary?.pending == true -> "Khôi phục bản nháp"
        summary?.exists == true -> "Tiếp tục trả lời (${summary?.sources?.size})"
        else -> "Trả lời chủ đề"
    }
}

private data class Addition(val before: ReplySnapshot, val next: CompositionDraft, val post: PostEntry, val open: Boolean)

@Composable
internal fun rememberReplies(
    drafts: DraftRepository, thread: Long, viewer: Long, title: String, allowed: Boolean,
    details: ReaderReads<Long, vn.tuivoz.app.data.api.PostActionFields>,
    verify: suspend () -> Boolean, launch: (Long, ThreadReplyContext) -> Unit
): ReplyActions = key(drafts, thread, viewer) {
    val state = remember { ReplyActions() }
    val store = remember { ReplyDrafts(drafts, viewer, thread) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var accepted by remember { mutableStateOf<DraftSnapshot?>(null) }
    val latestAllowed by rememberUpdatedState(allowed)
    val latestLaunch by rememberUpdatedState(launch)
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) state.reload++
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(state.reload, allowed) {
        if (viewer <= 0 || !allowed) return@LaunchedEffect
        try {
            val previous = state.summary
            val restored = withContext(Dispatchers.IO) { store.read() }
            if (state.busy || state.summary !== previous) return@LaunchedEffect
            state.summary = restored
            state.failed = false
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            state.failed = true
            state.feedback = "Không đọc được bản nháp."
        }
    }
    key(details, allowed) {
        val scope = rememberCoroutineScope()
        var decision by remember { mutableStateOf<Addition?>(null) }
        DisposableEffect(scope) { onDispose { state.busy = false } }
        suspend fun guard() {
            currentCoroutineContext().ensureActive()
            check(latestAllowed && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
                withContext(Dispatchers.IO) { verify() }) { "Tài khoản hoặc chủ đề đã thay đổi." }
        }
        suspend fun open(id: Long?) {
            lifecycle.withResumed { }
            guard()
            state.feedback = null
            withContext(Dispatchers.Main.immediate) {
                lifecycle.withResumed { latestLaunch(thread, ThreadReplyContext(title.take(160), viewer, id)) }
            }
        }
        suspend fun commit(add: Addition) {
            guard()
            val saved = withContext(Dispatchers.IO) { store.save(add.before, add.next) }
            accepted = saved.revision
            state.summary = saved
            if (add.open) open(add.post.id)
            else state.feedback = "Đã thêm trích dẫn của ${add.post.author}"
        }
        fun runAction(action: suspend () -> Unit) {
            if (!allowed || state.busy || decision != null) return
            state.busy = true
            state.failed = false
            state.feedback = null
            scope.launch {
                try {
                    action()
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    state.failed = e !is IllegalArgumentException
                    state.feedback = when (e) {
                        is DraftConflictException -> "Bản nháp đã thay đổi ở nơi khác."
                        is IllegalArgumentException -> "Không có nội dung gốc để trích dẫn. Hãy trả lời chủ đề."
                        else -> "Không thể cập nhật bản nháp."
                    }
                } finally { state.busy = false }
            }
        }
        state.collect = { post, reply ->
            runAction {
                if (post == null) return@runAction open(null)
                val before = withContext(Dispatchers.IO) { store.read() }
                state.summary = before
                if (before.pending) {
                    state.feedback = "Bản nháp cần được khôi phục trước khi trích dẫn."
                    return@runAction
                }
                if (before.sources.any { it.postId == post.id }) {
                    if (reply) open(post.id) else state.feedback = "Đã có trong bản nháp"
                    return@runAction
                }
                require(post.id > 0)
                val original = if (post.actions.originalMessage != null) post else
                    post.copy(actions = post.actions.withDetails(details.read(post.id)))
                val next = withContext(Dispatchers.Default) { before.draft.appendQuote(thread, original) }
                val addition = Addition(before, next, original, reply)
                if (before.exists && before.revision != accepted) decision = addition else commit(addition)
            }
        }
        decision?.let { add ->
            val excerpt = remember(add) { BBCodeRenderer.plainText(add.post.actions.originalMessage.orEmpty()).take(300) }
            AlertDialog(onDismissRequest = { decision = null },
                title = { Text("Trích dẫn ${add.post.author}") },
                text = { Text(excerpt, maxLines = 3) },
                confirmButton = { TextButton(onClick = { decision = null; runAction { commit(add) } }) { Text("Thêm vào bản nháp") } },
                dismissButton = { TextButton(onClick = { decision = null }) { Text("Giữ nguyên bản nháp") } })
        }
    }
    state
}
