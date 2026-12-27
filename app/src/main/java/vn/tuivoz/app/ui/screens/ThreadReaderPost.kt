package vn.tuivoz.app.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FormatQuote
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Report
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import vn.tuivoz.app.TuiVozApplication
import vn.tuivoz.app.data.api.ApiError
import vn.tuivoz.app.data.api.ApiPayloadReader
import vn.tuivoz.app.data.api.PostActionFields
import vn.tuivoz.app.data.api.PostEntry
import vn.tuivoz.app.data.api.ReactionEntry
import vn.tuivoz.app.data.api.TuiVozRepository
import vn.tuivoz.app.endpointSessions
import vn.tuivoz.app.ui.LocalEntryActive
import vn.tuivoz.app.ui.components.ActionDivider
import vn.tuivoz.app.ui.components.ForumIconButton
import vn.tuivoz.app.ui.components.ActionMenuItem
import vn.tuivoz.app.ui.components.LocalReactionState
import vn.tuivoz.app.ui.components.PostSnapshotShare
import vn.tuivoz.app.ui.components.ReactionIcon
import vn.tuivoz.app.ui.components.ThreadPostCard
import vn.tuivoz.app.ui.components.selectPrimaryReactions
import vn.tuivoz.app.ui.theme.LocalDisplayPreferences
import vn.tuivoz.app.ui.theme.LocalForumMotion
import vn.tuivoz.app.ui.theme.LocalForumPalette
import vn.tuivoz.app.ui.theme.PRESS_MS
import vn.tuivoz.app.ui.theme.entranceCurve
import vn.tuivoz.app.ui.theme.glyphSpring
import vn.tuivoz.app.ui.theme.pressGlyph

internal class ReaderPostActionState {
    val uncertainActions = mutableStateMapOf<String, Boolean>()
    val reactionBusy = mutableStateMapOf<Long, Boolean>()
    val reactionNotices = mutableStateMapOf<Long, String>()
    val reactionErrors = mutableStateMapOf<Long, String>()
    val bookmarkOverrides = mutableStateMapOf<Long, Boolean>()
    val postActionBusy = mutableStateMapOf<String, Boolean>()
    val postActionErrors = mutableStateMapOf<String, String>()
}

private fun Modifier.reactionSemantics(title: String, count: Int?, selected: Boolean) = semantics {
    contentDescription = buildString {
        append(title)
        count?.let { append(", $it") }
        append(if (selected) ", đã thả" else ", chưa thả")
    }
    stateDescription = if (selected) "Đã thả" else "Chưa thả"
}

@Composable internal fun ThreadReaderPost(
    repository: TuiVozRepository, app: TuiVozApplication, threadId: Long, post: PostEntry,
    viewer: vn.tuivoz.app.data.api.Account?, details: ReaderReads<Long, PostActionFields>,
    catalog: List<ReactionEntry>?, catalogLoading: Boolean, catalogError: String?, onRetryCatalog: () -> Unit,
    names: ReaderReads<Long, List<String>>, listState: LazyListState, mutationScope: CoroutineScope, enabled: Boolean,
    actionState: ReaderPostActionState, reactionOverrides: MutableMap<Long, LocalReactionState>,
    allowReply: Boolean, replies: ReplyActions,
    gutter: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier,
    highlighted: Boolean = false, onChanged: () -> Unit
) {
    val sessions = endpointSessions(repository)
    val postId = post.id
    val moderator = viewer?.takeIf { it.canWarn }?.userId
    var definitions by remember(postId) { mutableStateOf<List<JsonObject>>(emptyList()) }
    var warning by remember(postId) { mutableStateOf<Long?>(null) }
    val scope = mutationScope
    val settings = LocalDisplayPreferences.current
    val motion = LocalForumMotion.current
    val visualScope = rememberCoroutineScope()
    val pulseEnabled by rememberUpdatedState(motion.standard && LocalEntryActive.current)
    val pulses = remember(postId, motion) { mutableMapOf<Long?, Animatable<Float, androidx.compose.animation.core.AnimationVector1D>>() }
    fun pulse(id: Long?, added: Boolean) {
        if (!pulseEnabled || listState.layoutInfo.visibleItemsInfo.none { it.key == postId }) return
        val scale = pulses[id] ?: return
        visualScope.launch {
            scale.animateTo(if (added) 1.16f else .9f, tween(PRESS_MS, easing = entranceCurve))
            scale.animateTo(1f, glyphSpring)
        }
    }
    @Composable fun Modifier.successGlyph(id: Long?): Modifier {
        if (!motion.standard) return this
        val scale = remember(pulses, id) { Animatable(1f) }
        DisposableEffect(pulses, id) {
            pulses[id] = scale
            onDispose { pulses.remove(id) }
        }
        return graphicsLayer { scaleX = scale.value; scaleY = scale.value }
    }
    var additional by remember(details, postId) { mutableStateOf(details.cached(postId)) }
    val fields = additional?.let(post.actions::withDetails) ?: post.actions
    val override = reactionOverrides[postId]
    val mine = if (override != null) override.reaction else fields.reaction
    val counts = override?.counts ?: fields.reactionCounts
    var detailLoading by remember(details, postId) { mutableStateOf(false) }
    var reactorNames by remember(names, postId) { mutableStateOf(names.cached(postId)) }
    var reactorNamesLoading by remember(names, postId) { mutableStateOf(false) }
    var namesOpen by remember(postId) { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<String?>(null) }
    var report by remember { mutableStateOf("") }
    var edit by remember(postId, viewer?.userId) { mutableStateOf<String?>(null) }
    var editingBusy by remember(edit) { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    fun actionKey(action: String) = "$postId:$action"
    fun isUncertain(action: String) = actionState.uncertainActions[actionKey(action)] == true
    fun isActionBusy(action: String) = actionState.postActionBusy[actionKey(action)] == true
    fun actionError(action: String) = actionState.postActionErrors[actionKey(action)]
    fun isReactionBusy() = actionState.reactionBusy[postId] == true

    suspend fun loadNames() {
        reactorNamesLoading = true
        try { reactorNames = names.read(postId) }
        catch (e: Exception) {
            if (e is CancellationException) throw e
            error = e.message ?: "Không tải được danh sách người thả cảm xúc."
        } finally { reactorNamesLoading = false }
    }
    fun acknowledge(action: String) {
        if (isUncertain(action)) {
            actionState.uncertainActions.remove(actionKey(action))
            actionState.postActionErrors.remove(actionKey(action))
            error = null
        }
    }
    fun act(action: String, operation: () -> Unit, success: () -> Unit = {}) {
        if (busy || isActionBusy(action) || isUncertain(action)) return
        busy = true; error = null
        actionState.postActionBusy[actionKey(action)] = true
        actionState.postActionErrors.remove(actionKey(action))
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    operation()
                    repository.invalidateThreadCache(threadId)
                }
                success(); onChanged(); dialog = null
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if ((e as? ApiError)?.uncertain == true) {
                    actionState.uncertainActions[actionKey(action)] = true
                    val message = "Thao tác có thể đã thành công. Hãy kiểm tra kết quả trước khi gửi lại."
                    actionState.postActionErrors[actionKey(action)] = message
                    error = message
                } else {
                    val message = e.message ?: "Máy chủ từ chối thao tác."
                    actionState.postActionErrors[actionKey(action)] = message
                    error = message
                }
            } finally {
                busy = false
                actionState.postActionBusy.remove(actionKey(action))
            }
        }
    }
    fun withDetails(after: (PostActionFields) -> Unit) {
        val cached = additional
        if (cached != null) { after(post.actions.withDetails(cached)); return }
        if (detailLoading) return
        detailLoading = true; error = null
        scope.launch {
            try {
                val loaded = details.read(postId)
                additional = loaded
                after(post.actions.withDetails(loaded))
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                error = e.message ?: "Không tải được thao tác."
            } finally { detailLoading = false }
        }
    }

    val canWarn = moderator != null && fields.author != moderator
    val canEdit = fields.canEdit == true && viewer != null
    val canBookmark = fields.canBookmark == true
    val canReport = fields.canReport == true
    val canDelete = fields.canDelete == true
    val reactionCapabilityUnknown = fields.canReact == null && additional == null && viewer != null
    val canReactNow = fields.canReact == true || reactionCapabilityUnknown
    val reactionControlsEnabled = enabled && !busy && !isReactionBusy() && !isUncertain("reaction") && canReactNow

    fun react(item: ReactionEntry) {
        if (!reactionControlsEnabled || isReactionBusy()) return
        actionState.reactionBusy[postId] = true
        error = null
        actionState.reactionErrors.remove(postId)
        actionState.reactionNotices.remove(postId)
        scope.launch {
            try {
                var activeFields = fields
                if (activeFields.canReact == null) {
                    val loaded = details.read(postId)
                    additional = loaded
                    activeFields = post.actions.withDetails(loaded)
                }
                check(activeFields.canReact == true) { "Không có quyền thả cảm xúc." }
                val previous = reactionOverrides[postId] ?: LocalReactionState(activeFields.reaction, activeFields.reactionCounts)
                val result = withContext(Dispatchers.IO) {
                    val raw = repository.react(postId, item.id)
                    repository.invalidateThreadCache(threadId)
                    ApiPayloadReader.root(raw)
                }
                val removed = ApiPayloadReader.text(result, "action") == "delete"
                val next = if (removed) null else item.id
                reactionOverrides[postId] = previous.after(next)
                if (previous.reaction != next) pulse(item.id, !removed)
                names.invalidate(postId)
                reactorNames = null
                actionState.reactionNotices[postId] = if (removed) "Đã bỏ cảm xúc" else "Đã thả ${item.title.ifBlank { "cảm xúc" }}"
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if ((e as? ApiError)?.uncertain == true) {
                    actionState.uncertainActions[actionKey("reaction")] = true
                } else actionState.reactionErrors[postId] = e.message ?: "Không cập nhật được cảm xúc."
            } finally { actionState.reactionBusy.remove(postId) }
        }
    }

    fun startEdit() {
        val original = fields.originalMessage
        if (original != null) { edit = original; return }
        withDetails { loaded ->
            if (loaded.originalMessage != null) edit = loaded.originalMessage
            else error = "Không có nội dung gốc để sửa."
        }
    }
    fun startWarn() {
        withDetails { loaded ->
            val author = loaded.author
            if (author == null || moderator == null || author == moderator) {
                error = "Không thể cảnh cáo thành viên này."
                return@withDetails
            }
            busy = true; error = null
            scope.launch {
                try {
                    definitions = withContext(Dispatchers.IO) { ApiPayloadReader.rows(repository.warnings(), "warnings") }
                    if (definitions.isEmpty()) error = "Không có loại cảnh cáo nào."
                    else { warning = null; dialog = "warn" }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    error = e.message ?: "Không tải được loại cảnh cáo."
                } finally { busy = false }
            }
        }
    }
    fun toggleBookmark() {
        fun write(target: Boolean) = act("bookmark", { repository.bookmarkPost(postId, target) }, success = {
            actionState.bookmarkOverrides[postId] = target
            pulse(null, target)
        })
        val current = actionState.bookmarkOverrides[postId] ?: fields.bookmarked
        if (current != null) { write(!current); return }
        withDetails { loaded ->
            when {
                loaded.canBookmark == false -> error = "Không có quyền lưu bài viết."
                loaded.bookmarked != null -> write(loaded.bookmarked != true)
                else -> error = "Không tải được trạng thái lưu bài."
            }
        }
    }

    val primaryReactions = remember(catalog) { catalog?.let(::selectPrimaryReactions) }

    PostSnapshotShare(postId, "${repository.origin}/p/$postId", gutter) { snapshotModifier, openShare ->
        ThreadPostCard(
            post = post, fullNumbers = settings.fullNumbers,
            highlighted = highlighted, modifier = modifier, snapshotModifier = snapshotModifier, gutter = gutter,
            footer = {
                Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp)) {
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val compact = maxWidth < 600.dp
                        FlowRow(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (catalog != null) {
                                primaryReactions?.available?.forEach { entry ->
                                    val selected = mine == entry.id
                                    val count = counts[entry.id]
                                    val title = entry.title.ifBlank { "Cảm xúc" }
                                    val label = buildString {
                                        append(title)
                                        count?.let { append(" $it") }
                                    }
                                    val buttonModifier = Modifier.heightIn(min = 48.dp)
                                        .reactionSemantics(title, count, selected)
                                    val padding = PaddingValues(horizontal = if (compact) 6.dp else 8.dp)
                                    val glyph = Modifier.size(18.dp).successGlyph(entry.id)
                                    val reactionContent: @Composable () -> Unit = {
                                        ReactionIcon(entry, glyph)
                                        if (!compact) {
                                            Spacer(Modifier.width(4.dp))
                                            Text(label, maxLines = 1)
                                        } else if (count != null) {
                                            Spacer(Modifier.width(3.dp))
                                            Text(count.toString(), maxLines = 1)
                                        }
                                    }
                                    if (selected) FilledTonalButton(onClick = { react(entry) }, enabled = reactionControlsEnabled,
                                        modifier = buttonModifier, contentPadding = padding) { reactionContent() }
                                    else OutlinedButton(onClick = { react(entry) }, enabled = reactionControlsEnabled,
                                        modifier = buttonModifier, contentPadding = padding) { reactionContent() }
                                }
                                val extras = primaryReactions?.extras.orEmpty()
                                if (extras.isNotEmpty()) {
                                    Box {
                                        var showExtras by remember(postId) { mutableStateOf(false) }
                                        if (compact) {
                                            IconButton(onClick = { showExtras = true },
                                                enabled = reactionControlsEnabled,
                                                modifier = Modifier.size(48.dp).semantics { contentDescription = "Cảm xúc khác" }) {
                                                Icon(Icons.Default.Add, contentDescription = null, Modifier.size(18.dp))
                                            }
                                        } else {
                                            TextButton(onClick = { showExtras = true },
                                                enabled = reactionControlsEnabled,
                                                modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Cảm xúc khác" },
                                                contentPadding = PaddingValues(horizontal = 8.dp)) {
                                                Icon(Icons.Default.Add, contentDescription = null, Modifier.size(18.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text("Khác")
                                            }
                                        }
                                        DropdownMenu(expanded = showExtras, onDismissRequest = { showExtras = false }) {
                                            extras.forEach { entry ->
                                                val selected = mine == entry.id
                                                val count = counts[entry.id]
                                                val title = entry.title.ifBlank { "Cảm xúc" }
                                                DropdownMenuItem(
                                                    text = { Text("$title${count?.let { " $it" }.orEmpty()}") },
                                                    leadingIcon = { ReactionIcon(entry, Modifier.size(20.dp)) },
                                                    trailingIcon = if (selected) ({ Icon(Icons.Default.Check, contentDescription = null) }) else null,
                                                    enabled = reactionControlsEnabled,
                                                    onClick = { showExtras = false; react(entry) },
                                                    modifier = Modifier.heightIn(min = 48.dp).reactionSemantics(title, count, selected)
                                                )
                                            }
                                        }
                                    }
                                }
                            } else if (catalogError != null) {
                                TextButton(enabled = enabled && !catalogLoading, onClick = onRetryCatalog,
                                    modifier = Modifier.heightIn(min = 48.dp)) { Text("Thử lại cảm xúc") }
                            }
                            }
                            Row {
                            if (canBookmark) {
                                val bookmarked = actionState.bookmarkOverrides[postId] ?: (fields.bookmarked == true)
                                val palette = LocalForumPalette.current
                                val bookmarkTarget = if (bookmarked) palette.accent else palette.secondaryText
                                val bookmarkAnimated by animateColorAsState(
                                    bookmarkTarget,
                                    animationSpec = motion.effectSpec(),
                                    label = "bookmarkTint"
                                )
                                val bookmarkInteractions = remember { MutableInteractionSource() }
                                IconButton(
                                    onClick = ::toggleBookmark,
                                    enabled = enabled && !busy && !detailLoading && !isUncertain("bookmark"),
                                    interactionSource = bookmarkInteractions,
                                    modifier = Modifier.size(48.dp).semantics {
                                        contentDescription = if (bookmarked) "Bỏ lưu" else "Lưu bài"
                                        stateDescription = if (bookmarked) "Đã lưu" else "Chưa lưu"
                                    }
                                ) {
                                    Icon(if (bookmarked) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                                        contentDescription = null,
                                        modifier = Modifier.successGlyph(null).pressGlyph(bookmarkInteractions),
                                        tint = if (motion.enabled) bookmarkAnimated else bookmarkTarget)
                                }
                            }
                            Box {
                                var showOverflow by remember(postId) { mutableStateOf(false) }
                                ForumIconButton("Thao tác khác của bài viết", Icons.Default.MoreVert,
                                    enabled = enabled, onClick = { showOverflow = true })
                                DropdownMenu(expanded = showOverflow, onDismissRequest = { showOverflow = false }) {
                                    if (settings.reactorNames) ActionMenuItem(Icons.Default.People, "Người thả cảm xúc",
                                        enabled = enabled && !reactorNamesLoading && !isReactionBusy()) {
                                        showOverflow = false
                                        scope.launch {
                                            if (reactorNames == null) loadNames()
                                            if (reactorNames != null) namesOpen = true
                                        }
                                    }
                                    ActionMenuItem(Icons.Default.Share, "Chia sẻ") {
                                        showOverflow = false; openShare()
                                    }
                                    if (canReport) ActionMenuItem(Icons.Default.Report, "Báo cáo",
                                        enabled = enabled && !busy && !isActionBusy("report") && !isUncertain("report")) {
                                        showOverflow = false; dialog = "report"
                                    }
                                    if (canEdit) ActionMenuItem(Icons.Default.Edit, "Sửa bài",
                                        enabled = enabled && !busy && !detailLoading) {
                                        showOverflow = false; startEdit()
                                    }
                                    if (canWarn) ActionMenuItem(Icons.Default.Warning, "Cảnh cáo",
                                        enabled = enabled && !busy && !detailLoading && !isActionBusy("warn") && !isUncertain("warn")) {
                                        showOverflow = false; startWarn()
                                    }
                                    if (canDelete) ActionDivider()
                                    if (canDelete) ActionMenuItem(Icons.Default.Delete, "Xóa bài", destructive = true,
                                        enabled = enabled && !busy && !isActionBusy("delete") && !isUncertain("delete")) {
                                        showOverflow = false; confirmDelete = true
                                    }
                                }
                            }
                            }
                            if (allowReply) FlowRow(
                                if (compact) Modifier.fillMaxWidth() else Modifier,
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
                            ) {
                                val included = replies.summary?.sources?.any { it.postId == postId } == true
                                val who = post.author + post.position?.let { ", bài số ${it + 1}" }.orEmpty()
                                val canReply by rememberUpdatedState(enabled && allowReply)
                                TextButton(onClick = { if (canReply) replies.collect(post, false) }, enabled = !replies.busy,
                                    modifier = Modifier.heightIn(min = 48.dp).semantics {
                                        contentDescription = "Trích dẫn bài của $who"
                                        selected = included
                                    }) {
                                    Icon(if (included) Icons.Default.Check else Icons.Default.FormatQuote, null, Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Trích dẫn")
                                }
                                FilledTonalButton(onClick = { if (canReply) replies.collect(post, true) }, enabled = !replies.busy,
                                    modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Trả lời $who" }) {
                                    Icon(Icons.AutoMirrored.Filled.Reply, null, Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Trả lời")
                                }
                            }
                        }
                    }
                    if (detailLoading) Text("Đang tải thao tác…", style = MaterialTheme.typography.bodySmall,
                        color = LocalForumPalette.current.secondaryText)
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    actionState.reactionErrors[postId]?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    actionState.reactionNotices[postId]?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    listOf("reaction" to "Đã hiểu, mở khóa cảm xúc",
                        "bookmark" to "Đã hiểu, mở khóa lưu bài",
                        "report" to "Đã hiểu, mở khóa báo cáo",
                        "warn" to "Đã hiểu, mở khóa cảnh cáo",
                        "delete" to "Đã hiểu, mở khóa xóa bài").forEach { (action, label) ->
                        if (isUncertain(action)) {
                            Text(actionError(action) ?: "Thao tác có thể đã thành công; hãy kiểm tra kết quả trước khi gửi lại.",
                                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = { acknowledge(action) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(label) }
                        }
                    }
                }
            }
        )
    }
    if (dialog == "warn") AlertDialog(onDismissRequest = { if (!busy) dialog = null }, title = { Text("Cảnh cáo thành viên") },
         text = { Column {
             LazyColumn { items(definitions.size) { index ->
             val row = definitions[index]
             val id = ApiPayloadReader.id(row, "warning_definition_id")
             if (id != null) FilterChip(selected = warning == id, onClick = { warning = id }, label = { Text(ApiPayloadReader.text(row, "title")) })
             } }
             actionError("warn")?.let { Text(it, color = MaterialTheme.colorScheme.error) }
             if (isUncertain("warn")) {
                 TextButton(onClick = { acknowledge("warn") }) { Text("Đã hiểu, mở khóa") }
             }
         } },
         confirmButton = { TextButton(enabled = !busy && !isUncertain("warn") && warning != null, onClick = {
            val id = requireNotNull(warning)
            act("warn", {
                val current = sessions.current()
                check(current.loggedIn && current.me?.canWarn == true && current.me.userId == moderator) { "Quyền cảnh cáo đã thay đổi." }
                repository.warnPost(postId, id)
            })
        }) { Text("Xác nhận") } },
        dismissButton = { TextButton(onClick = { dialog = null }) { Text("Hủy") } })
    if (namesOpen) AlertDialog(onDismissRequest = { namesOpen = false }, title = { Text("Người thả cảm xúc") },
        text = { Text(reactorNames.orEmpty().takeIf { it.isNotEmpty() }?.joinToString("\n") ?: "Không có tên người thả cảm xúc.") },
        confirmButton = { TextButton(onClick = { namesOpen = false }) { Text("Đóng") } })
    if (dialog == "report") AlertDialog(onDismissRequest = { if (!busy) dialog = null }, title = { Text("Báo cáo bài viết") }, text = { Column {
        OutlinedTextField(report, { report = it.take(2000) }, enabled = !isUncertain("report"), label = { Text("Lý do") }, minLines = 3)
        actionError("report")?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (isUncertain("report")) {
            TextButton(onClick = { acknowledge("report") }) { Text("Đã hiểu, mở khóa") }
        }
    } }, confirmButton = { TextButton(enabled = !busy && !isActionBusy("report") && !isUncertain("report") && report.isNotBlank(), onClick = { act("report", { repository.reportPost(postId, report) }) }) { Text("Gửi báo cáo") } }, dismissButton = { TextButton(onClick = { dialog = null }) { Text("Hủy") } })
    if (edit != null && viewer != null) androidx.compose.ui.window.Dialog(
        onDismissRequest = { if (!editingBusy) edit = null },
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(enabled = !editingBusy, onClick = { edit = null }) { Text("Đóng") }
                    Text("Sửa bài viết", Modifier.padding(top = 12.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    DraftForm(app, viewer, edit.orEmpty(), "editPost", postId.toString(),
                        onEditFinished = { edit = null; onChanged() }, onWorking = { editingBusy = it })
                }
            }
        }
    }
    if (confirmDelete) AlertDialog(onDismissRequest = { if (!busy && !isActionBusy("delete")) confirmDelete = false }, title = { Text("Xóa bài viết?") }, text = {
        Column {
            Text("Máy chủ sẽ áp dụng quyền xóa hiện có.")
            actionError("delete")?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (isUncertain("delete")) {
                TextButton(onClick = { acknowledge("delete") }) { Text("Đã hiểu, mở khóa") }
            }
        }
    }, confirmButton = { TextButton(enabled = !busy && !isActionBusy("delete") && !isUncertain("delete"), onClick = { act("delete", { repository.deletePost(postId) }) { confirmDelete = false } }) { Text("Xóa") } }, dismissButton = { TextButton(onClick = { if (!isActionBusy("delete")) confirmDelete = false }) { Text("Hủy") } })
}
