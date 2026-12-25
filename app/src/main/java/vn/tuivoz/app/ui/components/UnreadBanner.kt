/** Independently openable and dismissible foreground activity banner. */
package vn.tuivoz.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import vn.tuivoz.app.data.alerts.UnreadItem

@Composable fun UnreadQueue(items: MutableList<UnreadItem>, navigate: (String) -> Unit) {
    val item = items.firstOrNull() ?: return
    UnreadBanner(item.label, dismiss = { items.remove(item) }, open = {
        if (items.remove(item)) navigate(item.destination)
    })
}

@Composable fun UnreadBanner(label: String, dismiss: () -> Unit, open: () -> Unit = {}) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
    ) {
        Row(Modifier.padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).heightIn(min = 56.dp)
                .clickable(role = Role.Button, onClickLabel = "Mở thông báo", onClick = open)
                .semantics { liveRegion = LiveRegionMode.Polite }
                .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Notifications, null)
                Text(label, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            ForumIconButton("Đóng thông báo", Icons.Default.Close, onClick = dismiss)
        }
    }
}
