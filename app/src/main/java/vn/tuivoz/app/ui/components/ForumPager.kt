/** Shared compact pager controls and numeric page picker for forum lists and threads. */
package vn.tuivoz.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import vn.tuivoz.app.ui.theme.LocalDisplayPreferences
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.interaction.MutableInteractionSource
import vn.tuivoz.app.ui.theme.pressGlyph
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.FindInPage
import androidx.compose.material.icons.filled.FirstPage
import androidx.compose.material.icons.filled.LastPage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

internal fun pageAnnouncement(page: Int, total: Int) = "Trang $page trên $total"

/**
 * Compact pager: `‹ [indicator] ›` with 48 dp icon targets.
 * When constrained further, the indicator collapses to an icon while keeping the
 * page picker reachable; it never falls back to word-labeled paging buttons.
 */
@Composable
internal fun PagerControls(
    label: String,
    announcement: String,
    previousEnabled: Boolean,
    nextEnabled: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
    onIndicatorClick: (() -> Unit)? = null,
    indicatorEnabled: Boolean = true,
    showPrevious: Boolean = true,
    showNext: Boolean = true,
    trailingReserve: androidx.compose.ui.unit.Dp = 0.dp,
    trailing: @Composable RowScope.() -> Unit = {}
) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val available = (maxWidth - trailingReserve).coerceAtLeast(0.dp)
        val density = LocalDensity.current
        val style = MaterialTheme.typography.labelLarge
        val arrows = (if (showPrevious) 48.dp else 0.dp) + (if (showNext) 48.dp else 0.dp)
        val labelSlot = available - arrows - 20.dp
        val fullControls = available >= 240.dp &&
            density.fontScale * LocalDisplayPreferences.current.uiSize / 100f <= 1.3f &&
            rememberTextMeasurer().measure(label, style, maxLines = 1).size.width <= with(density) { labelSlot.roundToPx() }
        val inline = fullControls || onIndicatorClick != null && available >= 160.dp
        @Composable fun Previous() {
            if (showPrevious) PagerIconButton("Trang trước", Icons.AutoMirrored.Filled.KeyboardArrowLeft, previousEnabled, onPrevious)
        }
        @Composable fun Next() {
            if (showNext) PagerIconButton("Trang sau", Icons.AutoMirrored.Filled.KeyboardArrowRight, nextEnabled, onNext)
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (inline) Previous()
            if (fullControls) {
                val indicatorModifier = Modifier.weight(1f, fill = false).heightIn(min = 48.dp).semantics {
                    contentDescription = if (onIndicatorClick != null) "Đến trang, $announcement" else announcement
                }
                if (onIndicatorClick != null) {
                    FilledTonalButton(
                        onClick = onIndicatorClick,
                        enabled = indicatorEnabled,
                        modifier = indicatorModifier,
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp)
                    ) {
                        Text(label, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center)
                    }
                } else {
                    Text(
                        label,
                        modifier = indicatorModifier.padding(horizontal = 10.dp),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    val indicatorModifier = Modifier.size(48.dp).semantics {
                        contentDescription = if (onIndicatorClick != null) "Đến trang, $announcement" else announcement
                    }
                    if (onIndicatorClick != null) {
                        val interactions = remember { MutableInteractionSource() }
                        FilledTonalIconButton(
                            interactionSource = interactions,
                            onClick = onIndicatorClick,
                            enabled = indicatorEnabled,
                            modifier = indicatorModifier
                        ) {
                            Icon(Icons.Default.FindInPage, contentDescription = null, modifier = Modifier.pressGlyph(interactions))
                        }
                    } else {
                        Text(
                            label,
                            modifier = Modifier.padding(horizontal = 4.dp).semantics { contentDescription = announcement },
                            style = MaterialTheme.typography.labelLarge,
                            textAlign = TextAlign.Center
                        )
                        FlowRow(horizontalArrangement = Arrangement.Center) {
                            Previous()
                            Next()
                        }
                    }
                }
            }
            if (inline) Next()
            trailing()
        }
    }
}

@Composable
internal fun PagerIconButton(
    description: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    enabled: Boolean,
    onClick: () -> Unit
) {
    ForumIconButton(description, icon, enabled = enabled, onClick = onClick)
}

/** Numeric page picker used by both forum lists and threads. */
@Composable
internal fun PageJumpSheet(
    page: Int,
    lastPage: Int,
    loading: Boolean,
    wide: Boolean,
    onDismiss: () -> Unit,
    onPage: (Int) -> Unit
) {
    val safeLast = lastPage.coerceAtLeast(1)
    val content: @Composable () -> Unit = {
        PageJumpContent(page, safeLast, loading, onDismiss, onPage)
    }
    if (wide) {
        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                Modifier.padding(24.dp).fillMaxWidth().heightIn(max = 560.dp),
                shape = MaterialTheme.shapes.large,
                tonalElevation = 6.dp,
                color = MaterialTheme.colorScheme.surface
            ) { content() }
        }
    } else {
        PageJumpBottomSheet(onDismiss, content)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PageJumpBottomSheet(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface
    ) { content() }
}

@Composable
private fun PageJumpContent(
    page: Int,
    lastPage: Int,
    loading: Boolean,
    onDismiss: () -> Unit,
    onPage: (Int) -> Unit
) {
    var text by remember(page, lastPage) { mutableStateOf(page.coerceIn(1, lastPage).toString()) }
    var error by remember { mutableStateOf<String?>(null) }
    fun jump(target: Int?) {
        if (target == null || target !in 1..lastPage) {
            error = "Nhập số từ 1 đến $lastPage."
            return
        }
        onDismiss()
        onPage(target)
    }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("Đến trang", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        Text(
            "Trang hiện tại $page / $lastPage",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        OutlinedTextField(
            value = text,
            onValueChange = { value ->
                text = value.filter(Char::isDigit).take(7)
                error = null
            },
            label = { Text("Trang 1–$lastPage") },
            isError = error != null,
            supportingText = error?.let { message -> { Text(message) } },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            val previousEnabled = !loading && page > 1
            val nextEnabled = !loading && page < lastPage
            PagerIconButton("Trang đầu", Icons.Default.FirstPage, previousEnabled) { jump(1) }
            PagerIconButton("Trang trước", Icons.AutoMirrored.Filled.KeyboardArrowLeft, previousEnabled) { jump(page - 1) }
            PagerIconButton("Trang sau", Icons.AutoMirrored.Filled.KeyboardArrowRight, nextEnabled) { jump(page + 1) }
            PagerIconButton("Trang cuối", Icons.Default.LastPage, nextEnabled) { jump(lastPage) }
        }
        Button(
            onClick = { jump(text.toIntOrNull()) },
            enabled = !loading,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
        ) { Text("Mở") }
    }
}
