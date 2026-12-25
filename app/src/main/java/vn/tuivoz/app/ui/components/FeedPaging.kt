package vn.tuivoz.app.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
internal fun FeedPageBar(
    first: Int, last: Int, total: Int?, busy: Boolean, gutter: Dp,
    onPrevious: () -> Unit, onNext: (() -> Unit)? = null,
    actions: (@Composable RowScope.() -> Unit)? = null,
    onRefresh: (() -> Unit)? = null,
    onMore: (() -> Unit)? = null,
    onCompose: (() -> Unit)? = null,
    actionsBusy: Boolean = busy,
    onPagePicker: (() -> Unit)? = null
) {
    val validTotal = total?.takeIf { it >= last }
    val hasActions = actions != null || onRefresh != null || onMore != null || onCompose != null
    val hidePaging = validTotal == null && (first == 1 || busy) || first == 1 && validTotal == 1
    if (!hasActions && hidePaging) return

    val range = first != last
    val count = when {
        validTotal == null -> "Trang $first"
        range -> "$first–$last / $validTotal"
        else -> "$first / $validTotal"
    }
    val announcement = when {
        validTotal == null -> count
        range -> "Đã tải trang $first đến $last trên $validTotal"
        else -> pageAnnouncement(first, validTotal)
    }
    val previousEnabled = !hidePaging && !busy && first > 1
    val nextEnabled = !hidePaging && !busy && validTotal != null && last < validTotal && onNext != null
    val showNext = onNext != null && validTotal != null

    Box(Modifier.fillMaxWidth().padding(horizontal = gutter)) {
        val actionItems = buildList {
            onRefresh?.let { add(FeedAction("Làm mới danh sách", Icons.Default.Refresh, it, !actionsBusy)) }
            onCompose?.let { add(FeedAction("Tạo chủ đề tại đây", Icons.Default.Edit, it, !actionsBusy)) }
            onMore?.let { add(FeedAction("Thêm", Icons.Default.MoreVert, it, true)) }
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (!hidePaging) {
                PagerControls(
                    label = count,
                    announcement = announcement,
                    previousEnabled = previousEnabled,
                    nextEnabled = nextEnabled,
                    onPrevious = onPrevious,
                    onNext = { if (nextEnabled) onNext?.invoke() },
                    modifier = Modifier.weight(1f),
                    onIndicatorClick = onPagePicker,
                    indicatorEnabled = !busy,
                    showNext = showNext
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
            if (actions != null) actions()
            else actionItems.forEach { action ->
                ForumIconButton(action.label, action.icon, enabled = action.enabled, onClick = action.onClick)
            }
        }
    }
}

private data class FeedAction(
    val label: String, val icon: ImageVector, val onClick: () -> Unit, val enabled: Boolean
)

@Composable
internal fun FeedEmptyMessage(
    message: String, gutter: Dp, page: Int = 1, allDeleted: Boolean = false, range: Boolean = false
) {
    val copy = when {
        allDeleted -> "Bộ lọc đã loại bỏ tất cả nội dung " +
            (if (range) "trong các trang đã tải." else "trên trang này.") +
            "\nXem lại quy tắc trong Tài khoản → Bộ lọc."
        page > 1 -> "Trang này không có nội dung."
        else -> message
    }
    Text(copy, Modifier.fillMaxWidth().padding(horizontal = gutter, vertical = 8.dp)
        .semantics { liveRegion = LiveRegionMode.Polite })
}
