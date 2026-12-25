/** Draggable, scroll-linked floating next/previous-post control. */
package vn.tuivoz.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import vn.tuivoz.app.ui.screens.ReaderPostSkips
import vn.tuivoz.app.ui.theme.LocalForumMotion

internal class SkipVisibility(private val threshold: Float) : NestedScrollConnection {
    private var distance = 0f
    var shown by mutableStateOf(true)
        private set

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (source == NestedScrollSource.UserInput && consumed.y != 0f) {
            if (distance * consumed.y < 0f) distance = 0f
            distance += consumed.y
            if (kotlin.math.abs(distance) >= threshold) {
                // Match the header: hide on forward scroll (negative y), reveal on backscroll.
                shown = distance > 0f
                distance = 0f
            }
        }
        return Offset.Zero
    }
}

internal class SkipPosition(x: Float = 1f, y: Float = 1f, private val persist: (Float, Float) -> Unit = { _, _ -> }) {
    var x by mutableFloatStateOf(x)
        private set
    var y by mutableFloatStateOf(y)
        private set

    fun finishDrag(horizontal: Float, vertical: Float) {
        x = horizontal.coerceIn(0f, 1f)
        y = vertical.coerceIn(0f, 1f)
        persist(x, y)
    }
}

// One device-wide placement, independent of thread, server and account.
@Composable
internal fun rememberSkipPosition(preferencesName: String = "thread_skip_positions"): SkipPosition {
    val app = LocalContext.current.applicationContext
    return remember(app, preferencesName) {
        val prefs = app.getSharedPreferences(preferencesName, android.content.Context.MODE_PRIVATE)
        fun coordinate(axis: String) = prefs.getFloat(axis, 1f).takeIf { it in 0f..1f } ?: 1f
        SkipPosition(coordinate("x"), coordinate("y")) { x, y ->
            prefs.edit().putFloat("x", x).putFloat("y", y).apply()
        }
    }
}

@Composable
internal fun ThreadFloatingSkip(
    threadKey: Any?,
    header: ForumHeaderState,
    skips: ReaderPostSkips,
    modifier: Modifier = Modifier,
    shown: Boolean = true,
    position: SkipPosition = rememberSkipPosition()
) {
    val next = skips.available(1)
    val previous = skips.available(-1)
    if (!next && !previous && !skips.directionAvailable(1) && !skips.directionAvailable(-1)) return
    if (!skips.directionAvailable(1) && !skips.directionAvailable(-1)) return

    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val size = 52.dp
    val buffer = 8.dp
    val margin = 12.dp
    val controlPx = with(density) { size.toPx() }
    val marginPx = with(density) { margin.toPx() }

    var dragging by remember { mutableStateOf(false) }
    var dragX by remember { mutableFloatStateOf(0f) }
    var dragY by remember { mutableFloatStateOf(0f) }

    val motion = LocalForumMotion.current
    val targetOpacity = if (shown || header.keepControlsVisible) 1f else 0f
    val opacity = if (motion.enabled) animateFloatAsState(targetOpacity,
        motion.effectSpec(if (targetOpacity == 0f) 100 else 140), label = "Post skip").value.coerceIn(0f, 1f) else targetOpacity
    val glyph = Modifier.size(26.dp).graphicsLayer {
        val remaining = if (motion.standard) 1f - opacity else 0f
        translationY = 4.dp.toPx() * remaining
        scaleX = 1f - .14f * remaining
        scaleY = scaleX
    }
    val interactions = remember { MutableInteractionSource() }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val widthPx = with(density) { maxWidth.toPx() }
        val heightPx = with(density) { maxHeight.toPx() }
        val travelX = (widthPx - controlPx - marginPx * 2f).coerceAtLeast(0f)
        val travelY = (heightPx - controlPx - marginPx * 2f).coerceAtLeast(0f)
        if (minOf(widthPx, heightPx) < controlPx + 2 * marginPx) return@BoxWithConstraints
        val shownX = marginPx + if (dragging) dragX.coerceIn(0f, travelX) else position.x * travelX
        val y = if (dragging) dragY.coerceIn(0f, travelY) else position.y * travelY
        val shownY = marginPx + y
        val placement = Modifier
            .offset { IntOffset(shownX.roundToInt(), shownY.roundToInt()) }
            .graphicsLayer { alpha = opacity }
            .size(size)
        if (targetOpacity == 0f || opacity < .8f) {
            LaunchedEffect(Unit) { dragging = false }
            // Surface itself consumes touches; draw only during the inactive fade.
            if (opacity > 0f) Box(placement.background(MaterialTheme.colorScheme.tertiary, CircleShape),
                contentAlignment = Alignment.Center) {
                Icon(Icons.Default.ArrowDownward, null, glyph, tint = MaterialTheme.colorScheme.onTertiary)
            }
            return@BoxWithConstraints
        }
        val interactive = placement.clip(CircleShape)
            .pointerInput(threadKey, travelX, travelY, layoutDirection) {
                detectDragGestures(
                    onDragStart = {
                        dragX = position.x * travelX
                        dragY = position.y * travelY
                        dragging = true
                    },
                    onDrag = { change, amount ->
                        if (dragging) {
                            change.consume()
                            val deltaX = if (layoutDirection == LayoutDirection.Ltr) amount.x else -amount.x
                            dragX = (dragX + deltaX).coerceIn(0f, travelX)
                            dragY = (dragY + amount.y).coerceIn(0f, travelY)
                        }
                    },
                    onDragEnd = {
                        if (dragging) {
                            dragging = false
                            position.finishDrag(
                                if (travelX > 0f) dragX / travelX else position.x,
                                if (travelY > 0f) dragY / travelY else position.y
                            )
                        }
                    },
                    onDragCancel = { dragging = false }
                )
            }
            .then(
                when {
                    next -> Modifier.combinedClickable(
                        interactionSource = interactions,
                        indication = androidx.compose.foundation.LocalIndication.current,
                        role = Role.Button,
                        onClickLabel = "Bài tiếp theo",
                        onClick = { if (!dragging) skips.move(1) },
                        onLongClickLabel = "Bài trước",
                        onLongClick = if (previous) ({ skips.move(-1) }) else null
                    ).semantics {
                        contentDescription = "Bài tiếp theo"
                    }
                    else -> Modifier.pointerInput(previous, skips) {
                        if (previous) detectTapGestures(onLongPress = { skips.move(-1) })
                    }.clearAndSetSemantics {
                        contentDescription = "Nhấn giữ để về bài trước"
                        role = Role.Button
                        onLongClick("Bài trước") {
                            if (previous) skips.move(-1)
                            previous
                        }
                    }
                }
            )

        Box(Modifier.fillMaxSize()) {
            Box(Modifier.offset { IntOffset(shownX.roundToInt() - buffer.roundToPx(), shownY.roundToInt() - buffer.roundToPx()) }
                .size(size + buffer * 2).pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) awaitPointerEvent().changes.forEach { it.consume() }
                    }
                })
            Surface(
                modifier = interactive,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.tertiary,
                contentColor = MaterialTheme.colorScheme.onTertiary,
                shadowElevation = 4.dp
            ) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Default.ArrowDownward,
                        contentDescription = null,
                        modifier = glyph,
                        tint = if (next || previous) LocalContentColor.current else LocalContentColor.current.copy(alpha = .38f)
                    )
                }
            }
        }
    }
}
