/** Shared icon-leading action rows for menus, bottom sheets and grouped overflow surfaces. */
package vn.tuivoz.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.remember
import vn.tuivoz.app.ui.theme.pressGlyph
import vn.tuivoz.app.ui.theme.checkmarkMotion
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import vn.tuivoz.app.ui.theme.LocalForumPalette

/** 56 dp minimum action row with leading icon, label, supporting text and trailing state. */
@Composable
internal fun ActionRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    supporting: String? = null,
    selected: Boolean? = null,
    destructive: Boolean = false,
    showChevron: Boolean = false,
    wrapLabel: Boolean = false,
    labelContent: (@Composable () -> Unit)? = null
) {
    val palette = LocalForumPalette.current
    val content = when {
        !enabled -> palette.secondaryText.copy(alpha = .65f)
        destructive -> palette.error
        selected == true -> palette.accent
        else -> palette.text
    }
    val iconTint = when {
        !enabled -> palette.secondaryText.copy(alpha = .65f)
        destructive -> palette.error
        selected == true -> palette.accent
        else -> palette.secondaryText
    }
    val stateModifier = if (selected != null) Modifier.semantics {
        stateDescription = if (selected) "Đã chọn" else "Chưa chọn"
    } else Modifier
    val interactions = remember { MutableInteractionSource() }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .then(stateModifier)
            .clickable(interactionSource = interactions, enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.pressGlyph(interactions))
        Column(Modifier.weight(1f)) {
            if (labelContent != null) labelContent() else Text(
                label,
                color = content,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = if (wrapLabel) Int.MAX_VALUE else 2,
                overflow = TextOverflow.Ellipsis
            )
            if (!supporting.isNullOrBlank()) {
                Text(
                    supporting,
                    color = if (enabled) palette.secondaryText else palette.secondaryText.copy(alpha = .65f),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        when {
            selected != null -> Icon(
                Icons.Default.Check,
                contentDescription = null,
                modifier = Modifier.checkmarkMotion(selected),
                tint = palette.accent
            )
            showChevron -> Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                modifier = if (wrapLabel) Modifier.testTag("category-chevron") else Modifier,
                tint = palette.secondaryText
            )
        }
    }
}

/** Dropdown-menu variant preserving Material menu focus behavior and scrolling. */
@Composable
internal fun ActionMenuItem(
    icon: ImageVector,
    label: String,
    enabled: Boolean = true,
    supporting: String? = null,
    selected: Boolean? = null,
    destructive: Boolean = false,
    onClick: () -> Unit
) {
    val palette = LocalForumPalette.current
    val tint = when {
        !enabled -> palette.secondaryText.copy(alpha = .65f)
        destructive -> palette.error
        selected == true -> palette.accent
        else -> palette.text
    }
    DropdownMenuItem(
        text = {
            Column {
                Text(label, color = if (destructive && enabled) palette.error else Color.Unspecified)
                if (!supporting.isNullOrBlank()) {
                    Text(supporting, style = MaterialTheme.typography.bodySmall,
                        color = palette.secondaryText)
                }
            }
        },
        leadingIcon = { Icon(icon, contentDescription = null, tint = tint) },
        trailingIcon = if (selected != null) ({
            Icon(Icons.Default.Check, contentDescription = null,
                modifier = Modifier.checkmarkMotion(selected), tint = palette.accent)
        }) else null,
        enabled = enabled,
        onClick = onClick,
        modifier = Modifier.heightIn(min = 48.dp).then(
            if (selected != null) Modifier.semantics {
                stateDescription = if (selected) "Đã chọn" else "Chưa chọn"
            } else Modifier
        )
    )
}

@Composable
internal fun ActionGroupHeading(label: String, modifier: Modifier = Modifier) {
    Text(
        label,
        modifier = modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)
            .semantics { heading() },
        style = MaterialTheme.typography.labelMedium,
        color = LocalForumPalette.current.secondaryText
    )
}

@Composable
internal fun ActionDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(modifier.padding(vertical = 4.dp), color = LocalForumPalette.current.divider)
}

/** Standard sheet/dialog content shell with a heading and no trailing "Đóng" row. */
@Composable
internal fun ActionSheetContainer(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    content: @Composable () -> Unit
) {
    val palette = LocalForumPalette.current
    Column(modifier.fillMaxWidth().padding(top = 16.dp, bottom = 12.dp)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = palette.text)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = palette.secondaryText)
            }
        }
        Spacer(Modifier.heightIn(min = 4.dp))
        content()
    }
}
