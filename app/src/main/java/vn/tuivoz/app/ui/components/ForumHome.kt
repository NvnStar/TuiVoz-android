/** Personal forum home panel, reading history, sheets, editor and local pickers. */
package vn.tuivoz.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import vn.tuivoz.app.data.api.ForumEntry
import vn.tuivoz.app.data.preferences.DisplayPreferences
import vn.tuivoz.app.data.preferences.ForumHomePreferences
import vn.tuivoz.app.data.preferences.ReadThread
import vn.tuivoz.app.data.preferences.MAX_FORUM_PINS
import vn.tuivoz.app.ui.navigation.CHOOSE_FORUM_LABEL
import vn.tuivoz.app.ui.navigation.DEFAULT_NEWS_TITLE
import vn.tuivoz.app.ui.navigation.ForumPresentation
import vn.tuivoz.app.ui.navigation.ForumSlot
import vn.tuivoz.app.ui.navigation.ForumSlotState
import vn.tuivoz.app.ui.navigation.duplicateForumTitles
import vn.tuivoz.app.ui.navigation.eligibleForums
import vn.tuivoz.app.ui.navigation.isEligibleForum
import vn.tuivoz.app.ui.navigation.normalizeForumTitle
import vn.tuivoz.app.ui.theme.LocalDisplayPreferences
import vn.tuivoz.app.ui.theme.LocalForumPalette
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion

/** One shared directory snapshot keyed by repository and account generation. */
data class ForumDirectorySnapshot(
    val nodes: List<ForumEntry> = emptyList(),
    val loading: Boolean = true,
    val loaded: Boolean = false,
    val error: String? = null
)

internal enum class ForumHomeSheet {
    EDITOR, PICKER_SLOT_FIRST, PICKER_SLOT_SECOND, PICKER_PIN, HISTORY, TOPIC_FINDER;

    val parent: ForumHomeSheet?
        get() = when (this) {
            PICKER_SLOT_FIRST, PICKER_SLOT_SECOND, PICKER_PIN -> EDITOR
            else -> null
        }
}

/** Measure both groups at pane width so a crowded heading never squeezes its actions. */
@Composable
private fun HomeHeading(
    title: String, page: Boolean = false, icon: ImageVector? = null,
    actions: @Composable RowScope.() -> Unit = {}
) {
    val palette = LocalForumPalette.current
    Layout(modifier = Modifier.fillMaxWidth(), content = {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (icon != null) Icon(icon, null, Modifier.size(20.dp),
                tint = if (icon == Icons.Default.PushPin) palette.pinned else palette.link)
            Text(title, Modifier.semantics { heading() }, color = palette.text, fontWeight = FontWeight.SemiBold,
                style = if (page) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            content = actions)
    }) { children, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val label = children[0].measure(loose)
        val controls = children[1].measure(loose)
        val width = constraints.maxWidth
        val wrap = controls.width > 0 && label.width + 8.dp.roundToPx() + controls.width > width
        val height = if (wrap) label.height + controls.height else maxOf(label.height, controls.height)
        layout(width, height) {
            label.placeRelative(0, if (wrap) 0 else (height - label.height) / 2)
            controls.placeRelative(width - controls.width, if (wrap) label.height else (height - controls.height) / 2)
        }
    }
}

@Composable
internal fun ForumHomeIntro(
    gutter: Dp,
    onOpenLatest: () -> Unit,
    onEdit: (() -> Unit)?,
    onNewPost: (() -> Unit)? = null
) {
    Box(Modifier.fillMaxWidth().padding(horizontal = gutter, vertical = 8.dp)) {
        HomeHeading("Tất cả chuyên mục", page = true) {
            FilledTonalButton(onClick = onOpenLatest, modifier = Modifier.weight(1f, fill = false).heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) { Text("Bài mới") }
            if (onNewPost != null) FilledTonalButton(onClick = onNewPost,
                modifier = Modifier.weight(1f, fill = false).heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) { Text("Soạn bài") }
            if (onEdit != null) IconButton(onClick = onEdit, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Default.Edit, contentDescription = "Chỉnh sửa trang diễn đàn")
            }
        }
    }
}

@Composable
internal fun HomeForumRow(
    node: ForumEntry, first: Boolean, last: Boolean, divider: Boolean,
    modifier: Modifier = Modifier, pinned: Boolean = false, inPinnedList: Boolean = false, enabled: Boolean = true,
    nested: Boolean = !inPinnedList,
    onOpen: (Long) -> Unit
) {
    val palette = LocalForumPalette.current
    val colors = MaterialTheme.colorScheme
    val corners = MaterialTheme.shapes.large
    val square = CornerSize(0.dp)
    val shape = corners.copy(
        topStart = if (first) corners.topStart else square, topEnd = if (first) corners.topEnd else square,
        bottomStart = if (last) corners.bottomStart else square, bottomEnd = if (last) corners.bottomEnd else square
    )
    val category = node.type == "Category"
    val eligible = isEligibleForum(node)
    val indent = if (nested) ((node.depth - 1).coerceIn(0, 3) * 8).dp else 0.dp
    val largeText = LocalDensity.current.fontScale * LocalDisplayPreferences.current.uiSize / 100f > 1.3f
    Column(modifier.fillMaxWidth().clip(shape).background(if (category) palette.quote else palette.content)) {
        if (divider) HorizontalDivider(Modifier.padding(start = indent + 52.dp), Dp.Hairline, palette.divider)
        val action = if (eligible) {
            Modifier.clickable(enabled = enabled, role = Role.Button, onClickLabel = "Mở chuyên mục") { onOpen(node.id) }
                .then(if (inPinnedList) Modifier.semantics { contentDescription = "Đã ghim: ${node.title}" } else Modifier)
                .then(if (pinned) Modifier.semantics { stateDescription = "Đã ghim" } else Modifier)
        } else Modifier
        val target = if (category) Modifier.padding(12.dp) else action.heightIn(min = 56.dp)
            .padding(start = indent + if (eligible) 8.dp else 52.dp, end = 12.dp, top = 8.dp, bottom = 8.dp)
        Row(Modifier.fillMaxWidth().then(target), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (category) {
                Box(Modifier.align(Alignment.Top).padding(top = 4.dp).size(4.dp, 20.dp).background(palette.link, CircleShape))
            } else if (eligible) {
                Box(Modifier.size(36.dp).background(colors.secondaryContainer, CircleShape),
                    contentAlignment = Alignment.Center) {
                    Icon(if (node.type == "Forum") Icons.Default.Forum else Icons.Default.Search,
                        null, Modifier.size(20.dp), tint = colors.onSecondaryContainer)
                }
            }
            Column(Modifier.weight(1f)) {
                Text(node.title, if (category) Modifier.semantics { heading() } else Modifier,
                    style = if (category) forumHeadingStyle() else MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Normal),
                    color = if (eligible) palette.threadTitle else palette.text)
                if (!inPinnedList && node.description.isNotBlank()) {
                    Text(node.description, style = MaterialTheme.typography.bodySmall, color = palette.secondaryText)
                }
            }
            if (eligible && (pinned || !largeText)) {
                Icon(if (pinned) Icons.Default.PushPin else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    null, Modifier.size(20.dp), tint = if (pinned) palette.pinned else palette.secondaryText)
            }
        }
    }
}

@Composable
private fun ReadingRow(thread: ReadThread, onOpen: (ReadThread) -> Unit) {
    val palette = LocalForumPalette.current
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Đọc tiếp") { onOpen(thread) }
        .heightIn(min = 56.dp).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Text(thread.title, style = MaterialTheme.typography.titleMedium, color = palette.threadTitle,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("${thread.forum} · Trang ${thread.page} · ${forumRelativeTime(thread.visited)}",
                color = palette.secondaryText, style = MaterialTheme.typography.bodySmall)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp), tint = palette.secondaryText)
    }
}

@Composable
internal fun ReadingHistorySheet(threads: List<ReadThread>, onOpen: (ReadThread) -> Unit) {
    ActionSheetContainer("Lịch sử đọc") {
        LazyColumn(Modifier.heightIn(max = 520.dp)) {
            items(threads, key = { it.id }) { thread ->
                ReadingRow(thread, onOpen)
            }
        }
    }
}

@Composable
internal fun ForumHomeEditorContent(
    preferences: ForumHomePreferences,
    slots: List<ForumSlot>,
    nodes: List<ForumEntry>?,
    loading: Boolean,
    busy: Boolean,
    errorMessage: String?,
    corrupt: Boolean,
    onPickSlot: (Int) -> Unit,
    onSwapSlots: () -> Unit,
    onResetSlots: () -> Unit,
    onAddPin: () -> Unit,
    onTogglePin: (Long) -> Unit,
    onMovePin: (Long, Boolean) -> Unit,
    onResetCorrupt: () -> Unit
) {
    val palette = LocalForumPalette.current
    val eligible = remember(nodes) { eligibleForums(nodes.orEmpty()).associateBy { it.id } }
    Column(Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Chỉnh sửa", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        if (corrupt) {
            Text("Không đọc được lựa chọn đã lưu. Đang dùng mặc định.",
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = onResetCorrupt, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Đặt lại lựa chọn lưu")
            }
        }
        errorMessage?.let {
            Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        Text("Thanh điều hướng", Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleMedium)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            slots.sortedBy { it.position }.forEach { slot ->
                val label = when (slot.state) {
                    ForumSlotState.LOADING -> "Đang tải…"
                    ForumSlotState.UNAVAILABLE -> CHOOSE_FORUM_LABEL
                    ForumSlotState.RESOLVED -> slot.title
                }
                OutlinedButton(
                    onClick = { onPickSlot(slot.position) },
                    enabled = !busy && !loading,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics {
                        contentDescription = "Vị trí ${slot.position + 1}: $label"
                    },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(label, maxLines = 2, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onSwapSlots, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Đổi vị trí")
            }
            TextButton(onClick = onResetSlots, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Dùng mặc định")
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Đã ghim", Modifier.weight(1f).semantics { heading() },
                style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = onAddPin, enabled = !busy && !loading,
                modifier = Modifier.heightIn(min = 48.dp)) { Text("Thêm chuyên mục") }
        }
        if (preferences.pinnedIds.size >= MAX_FORUM_PINS) {
            Text("Đã đủ 6 chuyên mục. Bỏ ghim một mục để thêm.",
                style = MaterialTheme.typography.bodySmall, color = palette.secondaryText)
        }
        if (preferences.pinnedIds.isEmpty()) {
            Text("Chưa ghim chuyên mục nào.", style = MaterialTheme.typography.bodySmall,
                color = palette.secondaryText)
        }
        preferences.pinnedIds.forEachIndexed { index, id ->
            val node = eligible[id]
            Surface(color = palette.content, shape = MaterialTheme.shapes.small) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                    Text(
                        node?.title ?: "Chuyên mục #$id (không khả dụng)",
                        Modifier.padding(top = 8.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (node == null) palette.secondaryText else palette.text
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { onMovePin(id, true) }, enabled = !busy && index > 0,
                            modifier = Modifier.heightIn(min = 48.dp)) { Text("Lên") }
                        TextButton(onClick = { onMovePin(id, false) }, enabled = !busy && index < preferences.pinnedIds.lastIndex,
                            modifier = Modifier.heightIn(min = 48.dp)) { Text("Xuống") }
                        TextButton(onClick = { onTogglePin(id) }, enabled = !busy,
                            modifier = Modifier.heightIn(min = 48.dp)) { Text("Bỏ ghim") }
                    }
                }
            }
        }
    }
}

@Composable
private fun PickerRow(
    title: String,
    secondary: String?,
    disabledReason: String?,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val palette = LocalForumPalette.current
    Surface(color = palette.content, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .then(if (enabled) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
                    .padding(horizontal = 4.dp, vertical = 8.dp)
                    .semantics {
                        if (disabledReason != null) stateDescription = disabledReason
                        if (selected) this.selected = true
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium,
                        color = if (enabled) palette.link else palette.secondaryText)
                    if (!secondary.isNullOrBlank()) {
                        Text(secondary, style = MaterialTheme.typography.bodySmall, color = palette.secondaryText)
                    }
                    if (disabledReason != null) {
                        Text(disabledReason, style = MaterialTheme.typography.bodySmall,
                            color = palette.secondaryText)
                    }
                }
            }
            HorizontalDivider(color = palette.divider)
        }
    }
}

@Composable
internal fun ForumPickerContent(
    picker: ForumHomeSheet,
    nodes: List<ForumEntry>?,
    loading: Boolean,
    preferences: ForumHomePreferences,
    slots: List<ForumSlot>,
    busy: Boolean,
    errorMessage: String?,
    onPick: (Long) -> Unit,
    onRetryDirectory: (() -> Unit)? = null
) {
    var query by remember { mutableStateOf("") }
    val duplicates = remember(nodes) { duplicateForumTitles(nodes.orEmpty()) }
    val eligible = remember(nodes) { eligibleForums(nodes.orEmpty()) }
    val parentTitles = remember(nodes) { nodes.orEmpty().associate { it.id to it.title } }
    val normalizedQuery = normalizeForumTitle(query)
    val otherSlotId = when (picker) {
        ForumHomeSheet.PICKER_SLOT_FIRST -> slots.firstOrNull { it.position == 1 }?.forumId
        ForumHomeSheet.PICKER_SLOT_SECOND -> slots.firstOrNull { it.position == 0 }?.forumId
        else -> null
    }
    val results = remember(eligible, normalizedQuery) {
        if (normalizedQuery.isEmpty()) eligible
        else eligible.filter { normalizeForumTitle(it.title).contains(normalizedQuery) }
    }
    val pinMode = picker == ForumHomeSheet.PICKER_PIN
    val atCap = pinMode && preferences.pinnedIds.size >= MAX_FORUM_PINS
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(if (pinMode) "Thêm chuyên mục" else "Chọn mục", Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleLarge)
        if (loading) {
            Text("Đang tải…", style = MaterialTheme.typography.bodyMedium)
        }
        errorMessage?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        if (onRetryDirectory != null) {
            TextButton(onClick = onRetryDirectory, enabled = !busy,
                modifier = Modifier.heightIn(min = 48.dp)) { Text("Thử lại danh mục") }
        }
        if (atCap) {
            Text("Đã đủ 6 chuyên mục. Bỏ ghim một mục để thêm.",
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        OutlinedTextField(
            query,
            { query = it.take(80) },
            Modifier.fillMaxWidth(),
            label = { Text("Tìm chuyên mục") },
            singleLine = true
        )
        if (!loading) {
            Column(Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                if (results.isEmpty()) {
                    Text("Không có chuyên mục phù hợp.", Modifier.padding(8.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = LocalForumPalette.current.secondaryText)
                }
                results.forEach { node ->
                    val alreadyPinned = node.id in preferences.pinnedIds
                    val isOtherSlot = otherSlotId != null && node.id == otherSlotId
                    val disabledReason = when {
                        !pinMode && isOtherSlot -> "Đang dùng ở vị trí còn lại. Dùng Đổi vị trí để hoán đổi."
                        pinMode && alreadyPinned -> "Đã ghim"
                        pinMode && atCap -> "Đã đủ 6 chuyên mục. Bỏ ghim một mục để thêm."
                        else -> null
                    }
                    val enabled = disabledReason == null && !busy
                    val duplicate = normalizeForumTitle(node.title) in duplicates
                    val parent = if (duplicate) parentTitles[node.parent] else null
                    PickerRow(
                        title = node.title,
                        secondary = listOfNotNull(node.description.takeIf { it.isNotBlank() },
                            parent?.let { "Trong $it" }).joinToString(" · ").takeIf { it.isNotBlank() },
                        disabledReason = disabledReason,
                        selected = alreadyPinned && pinMode,
                        enabled = enabled,
                        onClick = { if (!busy) onPick(node.id) }
                    )
                }
            }
        }
    }
}

@Composable
internal fun ForumPersonalSections(
    pins: List<ForumEntry>,
    history: List<ReadThread>,
    busy: Boolean,
    gutter: Dp,
    onOpenForum: (Long) -> Unit,
    onOpenEditor: () -> Unit,
    onOpenHistory: () -> Unit,
    onResume: (ReadThread) -> Unit
) {
    if (pins.isEmpty() && history.isEmpty()) return
    val palette = LocalForumPalette.current
    Column(Modifier.fillMaxWidth().padding(start = gutter, end = gutter, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (pins.isNotEmpty()) {
            Column {
                HomeHeading("Đã ghim", icon = Icons.Default.PushPin) {
                    TextButton(onClick = onOpenEditor, enabled = !busy,
                        modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Chỉnh sửa Đã ghim" }) {
                        Text("Chỉnh sửa")
                    }
                }
                pins.forEachIndexed { index, node ->
                    HomeForumRow(node, first = index == 0, last = index == pins.lastIndex, divider = index > 0,
                        inPinnedList = true, enabled = !busy, onOpen = onOpenForum)
                }
            }
        }
        if (history.isNotEmpty()) {
            Column {
                HomeHeading("Đọc tiếp", icon = Icons.Default.History) {
                    TextButton(onClick = onOpenHistory, modifier = Modifier.heightIn(min = 48.dp)) { Text("Xem tất cả") }
                }
                Column(Modifier.clip(MaterialTheme.shapes.large).background(palette.content)) {
                    history.take(2).forEachIndexed { index, thread ->
                        if (index > 0) HorizontalDivider(Modifier.padding(start = 12.dp), Dp.Hairline, palette.divider)
                        ReadingRow(thread, onResume)
                    }
                }
            }
        }
    }
}

@Composable
internal fun ForumTopicFinderContent(
    query: String,
    onQueryChange: (String) -> Unit,
    results: List<vn.tuivoz.app.data.api.ThreadEntry>,
    onSelect: (Long) -> Unit
) {
    val resultsState = rememberLazyListState()
    LaunchedEffect(query, results) { resultsState.scrollToItem(0) }
    ActionSheetContainer("Tìm chủ đề đã tải") {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                query,
                { onQueryChange(it.take(120)) },
                Modifier.fillMaxWidth(),
                label = { Text("Tìm theo tiêu đề hoặc nhãn") },
                singleLine = true
            )
        }
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp), state = resultsState) {
            if (results.isEmpty()) {
                item("empty-results") {
                    Text("Không có kết quả trong các chủ đề đã tải.", Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = LocalForumPalette.current.secondaryText)
                }
            }
            items(results, key = { it.id }, contentType = { "topic-result" }) { row ->
                ActionRow(
                    icon = Icons.Default.Forum,
                    label = "Mở chủ đề",
                    labelContent = {
                        ThreadTitle(row.title, row.prefix, row.prefixId, MaterialTheme.typography.bodyLarge,
                            color = LocalForumPalette.current.text, maxLines = 2)
                    },
                    onClick = { onSelect(row.id) },
                    showChevron = true
                )
            }
        }
    }
}

/** Bounded dialog on rails and a single Material 3 sheet on phones. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ForumSheetHost(
    wide: Boolean,
    sheet: ForumHomeSheet?,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit
) {
    if (sheet == null) return
    if (wide) {
        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                Modifier.padding(24.dp).widthIn(max = 560.dp).heightIn(max = 640.dp),
                shape = MaterialTheme.shapes.large,
                tonalElevation = 6.dp,
                color = LocalForumPalette.current.content
            ) { content() }
        }
    } else {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = LocalForumPalette.current.content
        ) { content() }
    }
}
