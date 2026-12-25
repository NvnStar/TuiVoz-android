package vn.tuivoz.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import vn.tuivoz.app.ui.LocalEntryActive
import vn.tuivoz.app.ui.components.ActionSheetContainer
import vn.tuivoz.app.ui.components.ForumHeaderRow
import vn.tuivoz.app.ui.components.ForumIconButton
import vn.tuivoz.app.ui.components.PageJumpSheet
import vn.tuivoz.app.ui.components.PagerControls
import vn.tuivoz.app.ui.components.forumHeadingStyle
import vn.tuivoz.app.ui.components.pageAnnouncement

internal class ReaderPostSkips(
    private val state: LazyListState, private val count: Int, private val scope: CoroutineScope,
    private val headerCount: Int = 0, private val blocked: () -> Boolean, private val onMove: (Int) -> Unit
) {
    private var advancing by mutableStateOf(false)

    private fun target(direction: Int): Int? {
        if (blocked() || state.layoutInfo.totalItemsCount != count + headerCount || direction > 0 && !state.canScrollForward) return null
        val current = state.firstVisibleItemIndex - headerCount
        return (current + direction).takeIf { it in 0 until count }
    }

    fun directionAvailable(direction: Int) = target(direction) != null

    fun available(direction: Int) = !advancing && target(direction) != null

    fun move(direction: Int) {
        if (advancing || !directionAvailable(direction)) return
        advancing = true
        scope.launch {
            try {
                target(direction)?.let {
                    onMove(it)
                    state.scrollToItem(it + headerCount)
                }
            } finally { advancing = false }
        }
    }
}

@Composable
internal fun rememberReaderPostSkips(
    state: LazyListState, count: Int, blocked: Boolean, content: Any?, headerCount: Int = 0, onMove: (Int) -> Unit = {}
): ReaderPostSkips = key(state, count, content, headerCount) {
    val scope = rememberCoroutineScope()
    val latestBlocked by rememberUpdatedState(blocked)
    val latestMove by rememberUpdatedState(onMove)
    remember { ReaderPostSkips(state, count, scope, headerCount, { latestBlocked }, { latestMove(it) }) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderBottomSheet(
    title: String,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state) {
        Column(Modifier.fillMaxWidth().imePadding().padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)) {
            ActionSheetContainer(title) {
                Column(Modifier.fillMaxWidth().heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState())) { content() }
            }
        }
    }
}

@Composable internal fun ThreadPager(
    page: Int, lastPage: Int, loading: Boolean,
    onPage: (Int) -> Unit, onReply: (() -> Unit)? = null,
    phoneChrome: Boolean = false, onMenu: (() -> Unit)? = null,
    loaded: Boolean = !loading, replyLabel: String = "Trả lời chủ đề", replyBusy: Boolean = false,
    draftCount: Int? = null
) {
    var jumpOpen by remember { mutableStateOf(false) }
    val active by rememberUpdatedState(LocalEntryActive.current)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val menu = onMenu?.takeIf { maxWidth >= 96.dp }
        val reply = onReply?.takeIf { maxWidth >= (if (menu != null) 144.dp else 96.dp) }
        PagerControls(
            label = "$page / $lastPage",
            announcement = pageAnnouncement(page, lastPage),
            previousEnabled = !loading && page > 1,
            nextEnabled = !loading && page < lastPage,
            onPrevious = { if (!loading && page > 1) onPage(page - 1) },
            onNext = { if (!loading && page < lastPage) onPage(page + 1) },
            onIndicatorClick = { if (active) jumpOpen = true },
            indicatorEnabled = !loading,
            modifier = Modifier.fillMaxWidth().then(if (loaded && page >= lastPage)
                Modifier.semantics { stateDescription = "Trang cuối" } else Modifier),
            trailingReserve = (if (reply != null) 48.dp else 0.dp) + (if (menu != null) 48.dp else 0.dp),
            trailing = {
                if (reply != null) Box(Modifier.size(48.dp)) {
                    ReaderAction(replyLabel, Icons.AutoMirrored.Filled.Reply, !loading && !replyBusy, onClick = reply)
                    if (draftCount != null) Badge(Modifier.align(Alignment.TopEnd).clearAndSetSemantics {}) {
                        Text(if (draftCount > 99) "99+" else draftCount.toString())
                    }
                }
                if (menu != null) ReaderAction("Thao tác chủ đề", Icons.Default.MoreVert, true, onClick = menu)
            }
        )
    }
    if (jumpOpen) {
        PageJumpSheet(
            page = page,
            lastPage = lastPage,
            loading = loading,
            wide = !phoneChrome,
            onDismiss = { jumpOpen = false },
            onPage = { target -> if (active) { jumpOpen = false; onPage(target) } }
        )
    }
}

@Composable
internal fun ReaderHeader(forumName: String, onUp: () -> Unit, trailing: @Composable () -> Unit = {}) {
    ForumHeaderRow(leading = {
        ReaderAction("Quay lại", Icons.AutoMirrored.Filled.ArrowBack, onClick = onUp)
    }, title = {
        Text(forumName, Modifier.fillMaxWidth().semantics { heading() },
            style = forumHeadingStyle(), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }, trailing = trailing)
}

@Composable
private fun ReaderAction(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, enabled: Boolean = true, onClick: () -> Unit) {
    ForumIconButton(label, icon, enabled = enabled, onClick = onClick)
}
