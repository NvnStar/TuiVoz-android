package vn.tuivoz.app.ui.theme

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

internal val entranceCurve = CubicBezierEasing(.2f, 0f, .2f, 1f)
internal val backCurve = CubicBezierEasing(.25f, .25f, .35f, 1f)
internal val glyphSpring = spring<Float>(dampingRatio = .72f, stiffness = 700f)
internal const val PRESS_MS = 80
internal const val DISCLOSURE_MS = 200
internal const val POP_SCALE = .97f
internal const val ROOT_DURATION_MS = 200
internal val rootTravel = 20.dp

internal enum class ForumMotion {
    Standard, Minimal, Off;

    val enabled: Boolean get() = this != Off
    val standard: Boolean get() = this == Standard

    fun navigationDurationMillis(pop: Boolean): Int =
        when (this) {
            Standard -> if (pop) 250 else 300
            Minimal -> 100
            Off -> 0
        }

    val contentDurationMillis: Int
        get() = when (this) {
            Standard -> 180
            Minimal -> 80
            Off -> 0
        }

    fun selectionDurationMillis(standardMillis: Int): Int = when (this) {
        Standard -> standardMillis
        Minimal -> 80
        Off -> 0
    }

    fun settlementMillis(complete: Boolean, progress: Float): Int {
        if (this == Off) return 0
        val fraction = progress.coerceIn(0f, 1f)
        val maximum = if (this == Minimal) 80 else if (complete) 120 else 140
        return kotlin.math.round(maximum * (if (complete) 1f - fraction else fraction)).toInt()
    }

    val quickDurationMillis: Int
        get() = when (this) {
            Standard -> 140
            Minimal -> 80
            Off -> 0
        }

    fun progressSpec(visible: Boolean): FiniteAnimationSpec<Float> = effectSpec(if (visible) 140 else 100)

    val sizeSpec: FiniteAnimationSpec<IntSize>?
        get() = when (this) {
            Standard -> tween(DISCLOSURE_MS, easing = entranceCurve)
            Minimal, Off -> null
        }

    fun <T> effectSpec(standardMillis: Int = 140): FiniteAnimationSpec<T> =
        if (enabled) tween(if (standard) standardMillis else 80, easing = LinearOutSlowInEasing) else snap()

    fun enter(scope: AnimatedContentTransitionScope<*>, pop: Boolean = false, vertical: Boolean = false): EnterTransition {
        if (pop || !enabled) return EnterTransition.None
        val ms = navigationDurationMillis(false)
        if (!standard) return fadeIn(tween(ms, easing = LinearOutSlowInEasing))
        return scope.slideIntoContainer(
            if (vertical) AnimatedContentTransitionScope.SlideDirection.Up else AnimatedContentTransitionScope.SlideDirection.Start,
            tween(ms, easing = entranceCurve)
        ) + scaleIn(tween(ms, easing = entranceCurve), initialScale = .98f)
    }

    @OptIn(androidx.compose.animation.ExperimentalAnimationApi::class)
    fun exit(scope: AnimatedContentTransitionScope<*>, pop: Boolean = false, vertical: Boolean = false): ExitTransition {
        if (!enabled) return ExitTransition.None
        if (!pop) return with(scope) { ExitTransition.KeepUntilTransitionsFinished }
        val ms = navigationDurationMillis(true)
        if (!standard) return fadeOut(tween(ms, easing = LinearOutSlowInEasing))
        return scope.slideOutOfContainer(
            if (vertical) AnimatedContentTransitionScope.SlideDirection.Down else AnimatedContentTransitionScope.SlideDirection.End,
            tween(ms, easing = backCurve)
        ) + scaleOut(tween(ms, easing = backCurve), targetScale = POP_SCALE)
    }

}
internal val LocalForumMotion = staticCompositionLocalOf { ForumMotion.Standard }

@Composable
internal fun motionSelectionColor(target: Color): Color {
    val motion = LocalForumMotion.current
    if (!motion.enabled) return target
    return animateColorAsState(target, motion.effectSpec(), label = "Selection tint").value
}

@Composable
internal fun Modifier.pressGlyph(source: MutableInteractionSource): Modifier {
    val motion = LocalForumMotion.current
    if (!motion.standard) return this
    val down by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (down) .9f else 1f,
        if (down) tween(PRESS_MS, easing = entranceCurve) else glyphSpring, label = "Glyph press")
    return graphicsLayer { scaleX = scale; scaleY = scale }
}

/** Shared fixed-slot checkmark; initial composition binds to the current selection. */
@Composable
internal fun Modifier.checkmarkMotion(selected: Boolean): Modifier {
    val motion = LocalForumMotion.current
    val target = if (selected) 1f else 0f
    val progress = if (motion.enabled) animateFloatAsState(target,
        motion.progressSpec(selected), label = "Checkmark") else null
    return graphicsLayer {
        val amount = progress?.value ?: target
        val scale = if (motion.standard) .8f + .2f * amount else 1f
        scaleX = scale; scaleY = scale
        alpha = amount
    }
}

internal fun effectiveForumMotion(preference: String?, systemOff: Boolean): ForumMotion = when {
    preference == null || preference == "off" || systemOff -> ForumMotion.Off
    preference == "minimal" -> ForumMotion.Minimal
    else -> ForumMotion.Standard
}

@Composable
internal fun rememberForumMotion(preference: String?): ForumMotion {
    if (preference == null || preference == "off") return ForumMotion.Off
    val resolver = LocalContext.current.contentResolver
    val setting = Settings.Global.ANIMATOR_DURATION_SCALE
    fun systemDisablesAnimations() = Settings.Global.getFloat(resolver, setting, 1f) == 0f
    var systemOff by remember(resolver) { mutableStateOf(systemDisablesAnimations()) }
    DisposableEffect(resolver) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                systemOff = systemDisablesAnimations()
            }
        }
        resolver.registerContentObserver(Settings.Global.getUriFor(setting), false, observer)
        systemOff = systemDisablesAnimations()
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    // Compose applies the nonzero system duration scale itself.
    return effectiveForumMotion(preference, systemOff)
}

internal data class PageMotionIntent(val target: Int, val direction: Int)

/** One tracker belongs to one resource and survives its loading branch. */
internal class PageMotionState {
    private var committed: Int? = null
    private var pending: PageMotionIntent? = null

    fun request(target: Int) {
        val from = committed
        pending = if (from == null || from == target) null else PageMotionIntent(target, target.compareTo(from))
    }

    fun select(from: Int, target: Int) {
        if (committed == null) commit(from)
        pending = if (target == committed || target == from) null else PageMotionIntent(target, target.compareTo(from))
    }

    fun intentFor(page: Int): PageMotionIntent? = pending?.takeIf { it.target == page }

    fun commit(page: Int) {
        committed = page
        pending = null
    }

    fun cancel() { pending = null }
}

internal fun PageMotionIntent.offset(distance: Float, rtl: Boolean): Float =
    direction * distance * if (rtl) -1 else 1

@Composable
internal fun Modifier.pageChangeMotion(state: PageMotionState, page: Int, ready: Boolean,
    selection: PageMotionState? = null, choice: Int = 0): Modifier {
    val tab = remember(selection, choice, page, ready) { if (ready) selection?.intentFor(choice) else null }
    val intent = remember(state, page, choice, ready) { if (ready) tab ?: state.intentFor(page) else null }
    SideEffect { if (ready) { state.commit(page); selection?.commit(choice) } }
    val motion = LocalForumMotion.current
    val distance = with(LocalDensity.current) { (if (tab == null) 16.dp else 12.dp).toPx() }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    return changeFeedback(intent, intent?.offset(distance, rtl) ?: 0f, motion.contentDurationMillis)
}

@Composable
internal fun Modifier.detailChangeMotion(selection: Any?, distance: Dp = 12.dp, direction: Int = 1,
    duration: Int = 180): Modifier {
    var previous by remember { mutableStateOf(selection) }
    val changed = remember(selection) { previous != selection }
    SideEffect { previous = selection }
    val distancePx = with(LocalDensity.current) { distance.toPx() }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    return changeFeedback(if (changed && direction != 0) selection ?: Unit else null,
        direction * (if (rtl) -distancePx else distancePx), duration)
}

@Composable
private fun Modifier.changeFeedback(intent: Any?, distance: Float, standardMillis: Int): Modifier {
    val motion = LocalForumMotion.current
    val offset = remember { Animatable(0f) }
    val opacity = remember { Animatable(1f) }
    var active by remember { mutableStateOf(false) }
    var lastMotion by remember { mutableStateOf(motion) }
    LaunchedEffect(intent, motion) {
        if (lastMotion != motion) {
            lastMotion = motion
            active = false
            offset.snapTo(0f)
            opacity.snapTo(1f)
            return@LaunchedEffect
        }
        if (intent == null || !motion.enabled) {
            active = false
            offset.snapTo(0f)
            opacity.snapTo(1f)
            return@LaunchedEffect
        }
        val wasActive = active
        active = true
        if (motion.standard) {
            val from = if (wasActive) offset.value else distance
            if (from != 0f) {
                offset.snapTo(from)
                offset.animateTo(0f, tween(motion.selectionDurationMillis(standardMillis), easing = entranceCurve))
            }
        } else {
            val from = if (wasActive) opacity.value else .85f
            opacity.snapTo(from)
            opacity.animateTo(1f, motion.progressSpec(true))
        }
        active = false
    }
    if (!motion.enabled) return this
    return graphicsLayer {
        translationX = if (motion.standard) offset.value else 0f
        alpha = if (motion.standard) 1f else opacity.value
    }
}
