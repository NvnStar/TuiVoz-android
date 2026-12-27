package vn.tuivoz.app.ui.navigation

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import vn.tuivoz.app.ui.LocalEntryActive
import vn.tuivoz.app.ui.LocalEntryIsCurrent
import vn.tuivoz.app.ui.theme.*

internal class BackPreview {
    var showing by mutableStateOf(false)
    var progress by mutableFloatStateOf(0f)
    var committing = false
    var settlement: Job? = null
    var valid = true
}

private fun Modifier.foreground(preview: BackPreview, motion: ForumMotion, rtl: Boolean) = graphicsLayer {
    val fraction = backCurve.transform(preview.progress.coerceIn(0f, 1f))
    if (motion.standard) {
        translationX = fraction * size.width * if (rtl) -1 else 1
        scaleX = 1f - fraction * (1f - vn.tuivoz.app.ui.theme.POP_SCALE)
        scaleY = scaleX
    } else if (motion.enabled) alpha = 1f - fraction
}

@Composable
internal fun rememberBackPreview(owner: Any?, enabled: Boolean, eligible: Boolean = true,
    onCommit: (previewed: Boolean) -> Unit): BackPreview {
    val scope = rememberCoroutineScope()
    val motion by rememberUpdatedState(LocalForumMotion.current)
    val commit by rememberUpdatedState(onCommit)
    val state = remember(owner, enabled, eligible) { BackPreview() }
    DisposableEffect(state) {
        onDispose { state.valid = false; state.settlement?.cancel() }
    }
    fun settle(complete: Boolean) {
        if (!state.valid) return
        state.settlement?.cancel()
        state.committing = complete
        state.settlement = scope.launch {
            val target = if (complete) 1f else 0f
            val ms = motion.settlementMillis(complete, state.progress)
            if (state.showing && motion.enabled && ms > 0) {
                animate(state.progress, target, animationSpec = tween(ms,
                    easing = androidx.compose.animation.core.LinearEasing)) { value, _ -> state.progress = value }
            }
            if (state.valid && complete) {
                commit(state.showing)
                // The outgoing graphics layer still reads progress until its owner is replaced.
                // Resetting it in the commit frame flashes the foreground at its starting position.
                withFrameNanos { }
            }
            state.showing = false
            state.progress = 0f
            state.committing = false
            state.settlement = null
        }
    }
    PredictiveBackHandler(enabled = enabled) { events ->
        val accepted = enabled && state.valid && !state.committing
        if (accepted) state.settlement?.cancel()
        try {
            events.collect { event ->
                if (accepted && state.valid && eligible && motion.enabled) {
                    state.showing = true
                    state.progress = event.progress.coerceIn(0f, 1f)
                }
            }
            if (accepted) settle(true)
        } catch (cancel: CancellationException) {
            if (accepted) settle(false)
            throw cancel
        }
    }
    return state
}

internal fun Modifier.inactiveLayer() = clearAndSetSemantics { hideFromAccessibility() }
    .focusProperties { canFocus = false; onEnter = { cancelFocusChange() } }.focusGroup()
    .pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
        }
    }

/** Keep the same keyed composition when a preview becomes current. */
@Composable
internal fun <T> BackLayers(preview: BackPreview, source: T, target: T, modifier: Modifier = Modifier,
    content: @Composable BoxScope.(T, Boolean) -> Unit) {
    val motion = LocalForumMotion.current
    val showing = preview.showing && motion.enabled && source != target
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val current = LocalEntryIsCurrent.current
    val active = LocalEntryActive.current
    Box(modifier.clipToBounds()) {
        val layers = if (showing) listOf(target, source) else listOf(source)
        layers.forEach { layer -> key(layer) {
            val passive = layer != source
            val transform = when {
                passive -> Modifier.inactiveLayer()
                showing -> Modifier.foreground(preview, motion, rtl)
                else -> Modifier
            }
            CompositionLocalProvider(LocalEntryIsCurrent provides (current && !passive),
                LocalEntryActive provides (active && !passive)) {
                Box(Modifier.fillMaxSize().then(transform).background(LocalForumPalette.current.canvas)) {
                    content(layer, passive)
                }
            }
        } }
    }
}
