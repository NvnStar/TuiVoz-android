package vn.tuivoz.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import vn.tuivoz.app.ui.theme.LocalDisplayPreferences
import vn.tuivoz.app.ui.theme.LocalForumMotion
import vn.tuivoz.app.ui.theme.LocalForumPalette

internal enum class SkeletonKind { Tree, Threads, Posts, Identity, Reader }

@Composable
internal fun LoadingSkeleton(kind: SkeletonKind, modifier: Modifier = Modifier, gutter: Dp = 12.dp, announce: Boolean = true) {
    BoxWithConstraints(modifier.fillMaxWidth().clearAndSetSemantics {
        if (announce) {
            contentDescription = "Đang tải…"
            liveRegion = LiveRegionMode.Polite
        }
    }) {
        if (kind == SkeletonKind.Reader) {
            val preferences = LocalDisplayPreferences.current
            val stacked = shouldStackAuthor(maxWidth, LocalDensity.current.fontScale, preferences.uiSize, preferences.postSize)
            val avatarSize = threadAvatarSize(maxWidth, stacked)
            val rows = (maxHeight.value / 160).toInt().coerceIn(1, 12)
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SkeletonShape(Modifier.padding(horizontal = gutter, vertical = 12.dp).fillMaxWidth(.7f).height(22.dp))
                repeat(rows) {
                    if (stacked) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = gutter), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SkeletonAvatar(avatarSize)
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    SkeletonShape(Modifier.fillMaxWidth(.45f).height(16.dp))
                                    SkeletonShape(Modifier.fillMaxWidth(.85f).height(12.dp))
                                }
                            }
                            ReaderSkeletonText()
                        }
                    } else {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Box(Modifier.width(threadAuthorRailWidth(avatarSize)).padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                SkeletonAvatar(avatarSize)
                            }
                            Column(Modifier.weight(1f).padding(end = gutter)) {
                                SkeletonShape(Modifier.fillMaxWidth(.35f).height(16.dp))
                                Spacer(Modifier.height(12.dp))
                                ReaderSkeletonText()
                            }
                        }
                    }
                }
            }
            return@BoxWithConstraints
        }
        val rowHeight = when (kind) {
            SkeletonKind.Posts, SkeletonKind.Reader -> 160
            SkeletonKind.Tree -> 56
            SkeletonKind.Threads -> 72
            SkeletonKind.Identity -> 64
        }
        val avatarSize = when (kind) {
            SkeletonKind.Posts, SkeletonKind.Identity, SkeletonKind.Reader -> 48.dp
            SkeletonKind.Threads -> 36.dp
            SkeletonKind.Tree -> 36.dp
        }
        val rows = when (kind) {
            SkeletonKind.Tree -> 4
            SkeletonKind.Identity -> 1
            else -> (maxHeight.value / rowHeight).toInt().coerceIn(1, 12)
        }
        val tree = kind == SkeletonKind.Tree
        Column(Modifier.fillMaxWidth().padding(horizontal = if (tree) gutter else 0.dp),
            verticalArrangement = Arrangement.spacedBy(if (tree) 0.dp else 8.dp)) {
            if (tree) SkeletonShape(Modifier.fillMaxWidth().height(52.dp))
            repeat(rows) { index ->
                Row(Modifier.fillMaxWidth().heightIn(min = if (tree) 56.dp else (rowHeight - 16).dp).padding(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = if (tree) Alignment.CenterVertically else Alignment.Top) {
                    SkeletonAvatar(avatarSize)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SkeletonShape(Modifier.fillMaxWidth(if (index % 2 == 0) .62f else .82f).height(16.dp))
                        if (kind == SkeletonKind.Posts) {
                            SkeletonShape(Modifier.fillMaxWidth().height(12.dp))
                            SkeletonShape(Modifier.fillMaxWidth(.95f).height(12.dp))
                            SkeletonShape(Modifier.fillMaxWidth(.7f).height(12.dp))
                        }
                        SkeletonShape(Modifier.fillMaxWidth(.42f).height(10.dp))
                    }
                }
            }
        }
    }
}

/** Retained-content progress drawn over existing rows; it never consumes layout height. */
@Composable
internal fun RetainedProgress(visible: Boolean, modifier: Modifier = Modifier) {
    val motion = LocalForumMotion.current
    val target = if (visible) 1f else 0f
    val presence = androidx.compose.runtime.key(motion) {
        if (motion.enabled) animateFloatAsState(target, motion.progressSpec(visible), label = "Retained progress") else null
    }
    if (!visible && (presence == null || presence.value <= 0f)) return
    LinearProgressIndicator(modifier.fillMaxWidth().graphicsLayer {
        val shown = presence?.value ?: target
        translationY = if (motion.standard) -4.dp.toPx() * (1f - shown) else 0f
        alpha = shown
    }.then(if (visible) Modifier else Modifier.clearAndSetSemantics {}))
}

@Composable
private fun SkeletonAvatar(size: Dp) {
    Box(Modifier.size(size).background(LocalForumPalette.current.quote, CircleShape))
}

@Composable
private fun ReaderSkeletonText() {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SkeletonShape(Modifier.fillMaxWidth().height(12.dp))
        SkeletonShape(Modifier.fillMaxWidth(.95f).height(12.dp))
        SkeletonShape(Modifier.fillMaxWidth(.7f).height(12.dp))
    }
}

@Composable
private fun SkeletonShape(modifier: Modifier) {
    Box(modifier.background(LocalForumPalette.current.quote, RoundedCornerShape(4.dp)))
}

@Composable
internal fun ReadError(message: String, modifier: Modifier = Modifier, gutter: Dp = 12.dp, retry: () -> Unit) {
    Column(modifier.fillMaxWidth().padding(horizontal = gutter)) {
        Text(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
        TextButton(onClick = retry, modifier = Modifier.heightIn(min = 48.dp)) { Text("Thử lại") }
    }
}
