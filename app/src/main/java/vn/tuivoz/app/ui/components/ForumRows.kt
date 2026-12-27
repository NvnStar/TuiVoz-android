/** Compact forum rows with one predictable open target and accessible metadata. */
package vn.tuivoz.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import vn.tuivoz.app.data.api.ApiPayloadReader
import vn.tuivoz.app.data.api.ThreadEntry
import vn.tuivoz.app.data.preferences.NumberDisplay
import vn.tuivoz.app.ui.theme.LocalForumPalette
import vn.tuivoz.app.ui.navigation.ForumPresentation
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.serialization.json.JsonObject

private val fullDateFormatter = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM)
    .withLocale(java.util.Locale.forLanguageTag("vi-VN"))

internal fun JsonObject.threadPrefix(): String? = ApiPayloadReader.prefixLabel(this)

fun forumRelativeTime(
    epochSeconds: Long?,
    nowSeconds: Long = System.currentTimeMillis() / 1000,
    keepRelative: Boolean = false
): String {
    if (epochSeconds == null || epochSeconds <= 0) return "Chưa có hoạt động"
    val delta = (nowSeconds - epochSeconds).coerceAtLeast(0)
    return when {
        delta < 60 -> "Vừa xong"
        delta < 3600 -> "${delta / 60} phút trước"
        delta < 86400 -> "${delta / 3600} giờ trước"
        delta < 2_592_000 -> "${delta / 86400} ngày trước"
        !keepRelative -> Instant.ofEpochSecond(epochSeconds).atZone(ZoneId.systemDefault()).format(fullDateFormatter)
        delta < 31_536_000 -> "${delta / 2_592_000} tháng trước"
        else -> "${delta / 31_536_000} năm trước"
    }
}

private fun threadLastPage(count: Long): Int? {
    // ceil((count + 1) / 20) == count / 20 + 1 for non-negative counts.
    val pages = count / 20 + 1
    return pages.takeIf { it in 1..Int.MAX_VALUE.toLong() }?.toInt()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ForumThreadRow(
    thread: ThreadEntry,
    fullNumbers: String = "compact",
    highlighted: Boolean = false,
    selected: Boolean = false,
    authorStyle: TextStyle = MaterialTheme.typography.bodySmall,
    nowSeconds: Long = System.currentTimeMillis() / 1000,
    gutter: Dp = 12.dp,
    startGutter: Dp = gutter,
    presentation: ForumPresentation = ForumPresentation.STANDARD,
    onOpenLatestPage: ((Int) -> Unit)? = null,
    onOpen: () -> Unit
) {
    val openMember = LocalOpenMember.current
    val username = thread.author.ifBlank { "Thành viên" }
    val starterId = thread.filterFields["user_id"]?.toLongOrNull()?.takeIf { it > 0 }
    val lastActivity = thread.lastDate?.takeIf { it > 0 } ?: thread.date?.takeIf { it > 0 }
    val fullDate = remember(lastActivity) {
        lastActivity?.let { Instant.ofEpochSecond(it).atZone(ZoneId.systemDefault()).format(fullDateFormatter) }
    }
    val status = buildList {
        if (selected) add("Đang đọc")
        if (thread.sticky == true) add("Đã ghim")
        if (thread.open == false) add("Đã khóa")
        if (thread.unread == true) add("Chưa đọc")
        fullDate?.let { add("Hoạt động lúc $it") }
    }
    val palette = LocalForumPalette.current
    val replies = thread.filterFields["reply_count"]?.trim()?.toLongOrNull()?.takeIf { it >= 0 }
    val latestPage = replies?.let(::threadLastPage)?.takeIf { it > 1 && onOpenLatestPage != null }
    val latestActionLabel = "Mở trang cuối".takeIf { latestPage != null }
    val touchTarget = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
    val profileTarget = if (starterId != null)
        Modifier.clickable(role = Role.Button, onClickLabel = "Mở hồ sơ $username") { openMember(starterId) }
    else Modifier.pointerInput(Unit) { detectTapGestures(onTap = {}) }
    val titleStyle = MaterialTheme.typography.titleMedium
    Surface(
        color = if (highlighted || selected) palette.selectedContainer else palette.content,
        contentColor = palette.text,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth()
                    .then(if (selected) Modifier.drawBehind {
                        val width = 4.dp.toPx()
                        val start = if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) size.width - width else 0f
                        drawRect(palette.link, androidx.compose.ui.geometry.Offset(start, 0f), Size(width, size.height))
                    } else Modifier)
                    .combinedClickable(
                        onClickLabel = "Mở chủ đề",
                        role = Role.Button,
                        onLongClickLabel = latestActionLabel,
                        onLongClick = latestPage?.let { page -> { onOpenLatestPage?.invoke(page) } },
                        onClick = onOpen
                    )
                    .semantics { if (status.isNotEmpty()) stateDescription = status.joinToString(" · ") }
            ) {
                Row(
                    Modifier.weight(1f).padding(start = startGutter, end = gutter),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(touchTarget.then(profileTarget), contentAlignment = Alignment.Center) {
                        MemberAvatar(username, thread.filterFields["avatar_url"], Modifier.offset(y = 1.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        // The whole row is the single open target; keep the compact title spacing.
                        Box(Modifier.fillMaxWidth().padding(top = 11.dp)) {
                            ThreadTitle(thread.title, thread.prefix, thread.prefixId, titleStyle, color = palette.threadTitle,
                                fontWeight = if (thread.unread == true || selected) FontWeight.Bold else FontWeight.Normal)
                        }
                        FlowRow(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            itemVerticalAlignment = Alignment.CenterVertically
                        ) {
                            val labelPadding = Modifier.padding(vertical = 4.dp)
                            // Keep the 48 dp layout slot, but let the thread receive taps around the name.
                            // Compose otherwise expands the label's hit area back to the avatar's size.
                            val view = LocalViewConfiguration.current
                            val nameView = remember(view) {
                                object : ViewConfiguration by view {
                                    override val minimumTouchTargetSize = DpSize(28.dp, 28.dp)
                                }
                            }
                            CompositionLocalProvider(LocalViewConfiguration provides nameView) {
                                Box(touchTarget.wrapContentSize(Alignment.CenterStart).then(profileTarget).then(labelPadding)) {
                                    Text(username, style = authorStyle, color = palette.secondaryText)
                                }
                            }
                            val metaStyle = MaterialTheme.typography.bodySmall
                            val emphasis = if (presentation == ForumPresentation.CHAT) FontWeight.SemiBold else FontWeight.Normal
                            if (lastActivity != null) {
                                Text(forumRelativeTime(lastActivity, nowSeconds, keepRelative = true),
                                    modifier = labelPadding, style = metaStyle, fontWeight = emphasis, color = palette.secondaryText)
                            }
                            if (replies != null) {
                                val label = "${NumberDisplay.format(replies.toString(), fullNumbers, "thread")} trả lời"
                                Text(label, modifier = labelPadding, style = metaStyle, fontWeight = emphasis,
                                    color = palette.secondaryText)
                            }
                        }
                    }
                }
            }
            HorizontalDivider(color = palette.divider)
        }
    }
}
