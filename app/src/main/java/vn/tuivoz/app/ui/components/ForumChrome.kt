/** Shared VOZ navigation and title chrome. */
package vn.tuivoz.app.ui.components

import android.content.Context
import android.graphics.Rect
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.animation.EnterTransition
import vn.tuivoz.app.ui.theme.glyphSpring
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Filter1
import androidx.compose.material.icons.filled.Filter2
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.animation.animateColorAsState
import vn.tuivoz.app.ui.theme.LocalForumMotion
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.interaction.MutableInteractionSource
import vn.tuivoz.app.ui.theme.pressGlyph
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.Image as ComposeImage
import vn.tuivoz.app.R
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.selected as selectedSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.core.view.ViewCompat
import vn.tuivoz.app.ui.theme.LocalDisplayPreferences
import vn.tuivoz.app.ui.theme.LocalForumPalette
import vn.tuivoz.app.ui.theme.onUnread
import vn.tuivoz.app.ui.navigation.BOARD_SECTION_PREFIX
import vn.tuivoz.app.ui.navigation.CHOOSE_FORUM_LABEL
import vn.tuivoz.app.ui.navigation.FORUMS_SECTION_KEY
import vn.tuivoz.app.ui.navigation.ForumNavItem
import vn.tuivoz.app.ui.navigation.ForumSlotState
import vn.tuivoz.app.ui.navigation.INBOX_SECTION_KEY
import vn.tuivoz.app.ui.navigation.LATEST_SECTION_KEY
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

class ForumHeaderState internal constructor(restoredFraction: Float = 0f) {
    internal var fraction by mutableFloatStateOf(restoredFraction.coerceIn(0f, 1f))
        private set
    internal var expandedHeight = 0
    internal var navigationHeight = 0
    private var pinActive by mutableStateOf(false)
    internal var pinned: Boolean
        get() = pinActive
        set(value) {
            if (value && !pinActive) expand()
            pinActive = value
        }
    private var menuActive by mutableStateOf(false)
    var menuOpen: Boolean
        get() = menuActive
        set(value) {
            if (value && !menuActive) expand()
            menuActive = value
        }
    private var focused by mutableStateOf(false)
    private var keyboard by mutableStateOf(false)
    internal val keepControlsVisible get() = pinned || menuOpen || focused || keyboard
    private var gesture = false
    private var fling = false
    val visible by derivedStateOf { fraction < 1f }
    internal val fullyShown by derivedStateOf { fraction == 0f }

    fun expand() {
        fraction = 0f
        gesture = false
        fling = false
    }

    fun pinForKeyboard() {
        keyboard = true
        expand()
    }

    fun onFocusChanged(hasFocus: Boolean) {
        focused = hasFocus
        if (hasFocus) expand()
    }

    internal fun connection(pager: ForumPagerState? = null, canScrollForward: () -> Boolean) = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (source == NestedScrollSource.UserInput) {
                fling = false
                gesture = abs(available.y) > abs(available.x)
                if (gesture) keyboard = false
            } else if (!fling) return Offset.Zero
            if (keepControlsVisible || pager?.interacting == true || expandedHeight <= 0 ||
                abs(available.y) <= abs(available.x) || available.y < 0 && !canScrollForward()) return Offset.Zero

            val previous = fraction * expandedHeight
            val hidden = (previous - available.y).coerceIn(0f, expandedHeight.toFloat())
            val next = hidden / expandedHeight
            pager?.onChromeScroll(fraction, next)
            fraction = next
            return Offset(0f, previous - hidden)
        }

        override suspend fun onPreFling(available: Velocity): Velocity {
            fling = gesture
            gesture = false
            return Velocity.Zero
        }

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            fling = false
            return Velocity.Zero
        }
    }
}

internal fun Modifier.observeHeaderKeys(state: ForumHeaderState) = onPreviewKeyEvent {
    when (it.key) {
        Key.Tab, Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight -> state.pinForKeyboard()
    }
    false
}

@Composable
internal fun Modifier.observeHeaderFocus(state: ForumHeaderState): Modifier {
    val inputMode = LocalInputModeManager.current
    return observeHeaderKeys(state).onFocusChanged {
        if (it.hasFocus && inputMode.inputMode == InputMode.Keyboard) state.pinForKeyboard()
    }.focusGroup()
}

@Composable
internal fun Modifier.observeForumScroll(state: ForumHeaderState, list: LazyListState, pager: ForumPagerState? = null): Modifier {
    val connection = remember(state, list, pager) {
        state.connection(pager) { list.canScrollForward }
    }
    LaunchedEffect(state, list) {
        snapshotFlow {
            val layout = list.layoutInfo
            val tail = layout.visibleItemsInfo.lastOrNull()
            val reclaimed = (state.expandedHeight * state.fraction).roundToInt() +
                (state.navigationHeight * state.fraction).roundToInt()
            !state.fullyShown && !list.canScrollBackward && !list.canScrollForward &&
                tail != null && tail.index == layout.totalItemsCount - 1 &&
                tail.offset + tail.size + layout.afterContentPadding <= layout.viewportEndOffset - reclaimed
        }.collect { fitsExpanded -> if (fitsExpanded) state.expand() }
    }
    return observeForumScroll(state, connection)
}

@Composable
internal fun Modifier.observeForumScroll(state: ForumHeaderState, scroll: ScrollState): Modifier {
    val connection = remember(state, scroll) { state.connection { scroll.canScrollForward } }
    return observeForumScroll(state, connection)
}

private fun Modifier.observeForumScroll(state: ForumHeaderState, connection: NestedScrollConnection) =
    observeHeaderKeys(state).nestedScroll(connection).semantics {
        if (!state.fullyShown) customActions = listOf(CustomAccessibilityAction("Hiện thanh tiêu đề") { state.expand(); true })
    }

@Composable
internal fun rememberForumHeader(vararg keys: Any?, pinned: Boolean = false): ForumHeaderState {
    val manager = LocalContext.current.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
    var touchExploration by remember(manager) { mutableStateOf(manager.isTouchExplorationEnabled) }
    DisposableEffect(manager) {
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { touchExploration = it }
        manager.addTouchExplorationStateChangeListener(listener)
        onDispose { manager.removeTouchExplorationStateChangeListener(listener) }
    }
    val keepExpanded = pinned || touchExploration
    val scope = keys.joinToString("|")
    val saver = listSaver<ForumHeaderState, Any>(
        save = { listOf(scope, it.fraction) },
        restore = { if (it[0] == scope) ForumHeaderState(it[1] as Float) else ForumHeaderState() }
    )
    val state = rememberSaveable(*keys, saver = saver) { ForumHeaderState() }
    SideEffect { state.pinned = keepExpanded }
    return state
}

private val LocalExpandedHeaderOrigin = staticCompositionLocalOf<() -> Offset?> { { null } }

@Composable
internal fun CollapsibleForumHeader(state: ForumHeaderState, content: @Composable () -> Unit) {
    val origin = remember(state) { mutableStateOf<Offset?>(null) }
    val expandedOrigin = remember(origin) { { origin.value } }
    CompositionLocalProvider(LocalExpandedHeaderOrigin provides expandedOrigin) {
        ForumBarSlot(state, bottom = false,
            modifier = Modifier.onGloballyPositioned { origin.value = it.localToWindow(Offset.Zero) },
            content = content)
    }
}

/** Trade hidden pager pixels for list end padding. As the last row scrolls up, that
 * padding becomes the visible slot again, leaving the scroll range unchanged. */
internal class ForumPagerState(header: ForumHeaderState, list: LazyListState) {
    var height by mutableIntStateOf(0)
    var pressed by mutableStateOf(false)
    var focused by mutableStateOf(false)
    val interacting get() = pressed || focused
    private var reverseLimit by mutableFloatStateOf(1f)

    fun onChromeScroll(previous: Float, next: Float) {
        // Expanding the header creates more scroll range. Keep a pager already
        // revealed at the end from retreating as that happens.
        reverseLimit = when {
            height == 0 || previous == 0f || next == 0f || next == 1f -> 1f
            next < previous -> minOf(reverseLimit, hidden.toFloat() / height)
            else -> (reverseLimit + next - previous).coerceAtMost(1f)
        }
    }

    val hidden by derivedStateOf {
        val collapse = (height * minOf(header.fraction, reverseLimit)).roundToInt()
        if (collapse == 0 || interacting || !list.canScrollForward) return@derivedStateOf 0
        val layout = list.layoutInfo
        val tail = layout.visibleItemsInfo.lastOrNull() ?: return@derivedStateOf 0
        if (tail.index != layout.totalItemsCount - 1) return@derivedStateOf collapse
        val remaining = tail.offset + tail.size + layout.afterContentPadding - layout.viewportEndOffset
        remaining.coerceIn(0, collapse)
    }
}

@Composable
internal fun ForumPagerState.listPadding(): PaddingValues {
    val density = LocalDensity.current
    return remember(this, density) {
        object : PaddingValues {
            override fun calculateLeftPadding(layoutDirection: LayoutDirection) = 0.dp
            override fun calculateRightPadding(layoutDirection: LayoutDirection) = 0.dp
            override fun calculateTopPadding() = 0.dp
            override fun calculateBottomPadding() = with(density) { hidden.toDp() }
        }
    }
}

@Composable
internal fun ForumBarSlot(
    state: ForumHeaderState, bottom: Boolean, modifier: Modifier = Modifier,
    readerReveal: Float? = null, pager: ForumPagerState? = null, content: @Composable () -> Unit
) {
    if (bottom && pager == null) DisposableEffect(state) { onDispose { state.navigationHeight = 0 } }
    val reader = bottom && readerReveal != null
    val inset = with(LocalDensity.current) { 12.dp.roundToPx() }
    var measured by remember { mutableStateOf(0) }
    // The reader has a trailing 12 dp gutter. All of its controls must be visible.
    val inactive = when {
        pager != null -> remember(pager) { derivedStateOf { pager.hidden > 0 } }.value
        reader -> measured == 0 || (measured * state.fraction * (1f - readerReveal!!.coerceIn(0f, 1f))).roundToInt() > inset
        else -> !state.fullyShown
    }
    Layout(content = {
        Column(Modifier.then(if (inactive) Modifier
            .clearAndSetSemantics { hideFromAccessibility() }
            .focusProperties { canFocus = false }
            .pointerInput(Unit) {
                // A clipped control must not activate, including its extended touch target.
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent(PointerEventPass.Initial).changes
                            .filter { it.pressed && !it.previousPressed }.forEach { it.consume() }
                    }
                }
            } else if (pager != null) Modifier.pointerInput(pager) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    pager.pressed = true
                    try {
                        while (awaitPointerEvent(PointerEventPass.Final).changes.any { it.pressed }) Unit
                    } finally { pager.pressed = false }
                }
            } else Modifier)
            .onFocusChanged {
                if (!bottom) state.onFocusChanged(it.hasFocus)
                pager?.focused = it.hasFocus
            }.focusGroup()) {
            content()
            if (reader) Spacer(Modifier.height(12.dp))
        }
    }, modifier = modifier.clipToBounds()) { children, constraints ->
        val child = children.single().measure(constraints.copy(minHeight = 0))
        when {
            pager != null -> pager.height = child.height
            bottom -> state.navigationHeight = child.height
            else -> state.expandedHeight = child.height
        }
        if (reader) measured = child.height
        val fraction = if (reader) state.fraction * (1f - readerReveal!!.coerceIn(0f, 1f)) else state.fraction
        val hidden = pager?.hidden ?: (child.height * fraction).roundToInt()
        val height = (child.height - hidden).coerceAtLeast(constraints.minHeight)
        layout(child.width, height) {
            if (height > 0) child.placeRelative(0, if (bottom) 0 else -hidden)
        }
    }
}

data class ForumDestination(
    val key: String,
    val label: String,
    val accessibilityLabel: String,
    val icon: ImageVector,
    val title: String = label,
    val forumId: Long? = null,
    val slot: Int? = null,
    val state: ForumSlotState = ForumSlotState.RESOLVED,
    val isHome: Boolean = key == FORUMS_SECTION_KEY,
    val isInbox: Boolean = key == INBOX_SECTION_KEY
) {
    val unavailable: Boolean get() = state == ForumSlotState.UNAVAILABLE
    val loading: Boolean get() = state == ForumSlotState.LOADING
}

internal fun ForumDestination.navigationIcon(iconsOnly: Boolean): ImageVector = when {
    !iconsOnly || isInbox -> icon
    isHome -> Icons.Default.Home
    slot == 0 -> Icons.Default.Filter1
    slot == 1 -> Icons.Default.Filter2
    else -> icon
}

fun ForumNavItem.asDestination(): ForumDestination = ForumDestination(
    key = key,
    label = label,
    accessibilityLabel = accessibilityLabel,
    icon = when {
        isHome -> Icons.Default.Forum
        isInbox -> Icons.Default.Inbox
        key.startsWith(BOARD_SECTION_PREFIX) -> Icons.Default.Forum
        else -> Icons.Default.Forum
    },
    title = title,
    forumId = forumId,
    slot = slot,
    state = state,
    isHome = isHome,
    isInbox = isInbox
)

fun forumDestinations(items: List<ForumNavItem>): List<ForumDestination> =
    items.map { it.asDestination() }

private data class HeaderSpan(val start: Int, val end: Int) {
    val width get() = end - start
}

private data class HeaderBounds(val origin: Offset = Offset.Zero, val size: IntSize = IntSize.Zero)

/** Fixed chrome's position is independent of scroll offsets inside its pane. */
@Composable
private fun topCutoutGeometry(): Pair<Modifier, () -> Pair<HeaderBounds, List<Rect>>> {
    val density = LocalDensity.current
    if (WindowInsets.displayCutout.getTop(density) == 0) return Modifier to { HeaderBounds() to emptyList() }
    val view = LocalView.current
    val expandedOrigin = LocalExpandedHeaderOrigin.current
    var bounds by remember { mutableStateOf(HeaderBounds()) }
    return Modifier.onGloballyPositioned {
        bounds = HeaderBounds(expandedOrigin() ?: it.localToWindow(Offset.Zero), it.size)
    } to {
        val stableBounds = expandedOrigin()?.let { bounds.copy(origin = it) } ?: bounds
        stableBounds to ViewCompat.getRootWindowInsets(view)?.displayCutout?.boundingRects.orEmpty()
    }
}

@Composable
internal fun Modifier.avoidForumCutout(): Modifier {
    val (positioned, cutout) = topCutoutGeometry()
    if (positioned == Modifier) return this
    return then(positioned).layout { measurable, constraints ->
        val (position, bounds) = cutout()
        val (origin, size) = position
        val clearTop = bounds.filter {
            it.right > origin.x && it.left < origin.x + size.width &&
                it.bottom > origin.y && it.top < origin.y + size.height
        }.maxOfOrNull { ceil(it.bottom - origin.y).toInt() } ?: 0
        val child = measurable.measure(constraints.offset(vertical = -clearTop))
        layout(child.width, (child.height + clearTop).coerceAtMost(constraints.maxHeight)) { child.place(0, clearTop) }
    }
}

/** Lay out controls in the clear spans of this header, in logical reading order. */
@Composable
internal fun ForumHeaderRow(
    gutter: Dp = 0.dp,
    leading: @Composable () -> Unit,
    title: @Composable () -> Unit,
    trailing: @Composable () -> Unit
) {
    val palette = LocalForumPalette.current
    Surface(color = palette.header, contentColor = palette.onHeader) {
        val (positioned, cutout) = topCutoutGeometry()
        Layout(contents = listOf(leading, { Box { title() } }, trailing), modifier = Modifier.fillMaxWidth().then(positioned)) { slots, constraints ->
            val width = constraints.maxWidth
            val inset = gutter.roundToPx().coerceAtMost(width / 2)
            val rowHeight = 56.dp.roundToPx()
            val loose = constraints.copy(minWidth = 0, minHeight = 0)
            val start = slots[0].map { it.measure(loose) }
            val end = slots[2].map { it.measure(loose) }
            val (position, bounds) = cutout()
            val origin = position.origin
            val obstructions = bounds.filter {
                it.right > origin.x && it.left < origin.x + width &&
                    it.bottom > origin.y && it.top < origin.y + rowHeight
            }
            val cutoutBottom = obstructions.maxOfOrNull { ceil(it.bottom - origin.y).toInt() } ?: 0
            val whole = HeaderSpan(inset, width - inset)
            val startWidth = start.sumOf { it.width }
            val endWidth = end.sumOf { it.width }
            val minimumHeading = 48.dp.roundToPx()
            if (startWidth + endWidth > whole.width) {
                val heading = slots[1].single().measure(loose.copy(maxWidth = whole.width))
                val children = start + heading + end
                val height = maxOf(rowHeight, children.sumOf { it.height } + cutoutBottom)
                    .coerceAtMost(constraints.maxHeight)
                return@Layout layout(width, height) {
                    var y = cutoutBottom
                    children.forEach { child ->
                        child.placeRelative((width - child.width) / 2, y)
                        y += child.height
                    }
                }
            }
            val focusClearance = 2.dp.roundToPx()
            val blocked = obstructions.map {
                val left = floor(it.left - origin.x).toInt() - focusClearance
                val right = ceil(it.right - origin.x).toInt() + focusClearance
                if (layoutDirection == LayoutDirection.Ltr) HeaderSpan(left, right)
                else HeaderSpan(width - right, width - left)
            }.filter { it.end > whole.start && it.start < whole.end }
            // Keep the title next to Back, even when the far side of a cutout is wider.
            val titleX = whole.start + startWidth
            val endX = whole.end - endWidth
            val titleEnd = blocked.minOfOrNull { it.start } ?: endX
            val separateTitle = endX - titleX < minimumHeading
            // Use the space beside the camera only when it can show as much of
            // the heading as the unobstructed row, including its own padding.
            val available = endX - titleX
            val headingWidth = if (blocked.isEmpty()) minimumHeading else
                slots[1].single().maxIntrinsicWidth(rowHeight).coerceAtMost(available).coerceAtLeast(minimumHeading)
            val belowCutout = separateTitle || titleEnd - titleX < headingWidth || blocked.any { it.end > endX }
            val top = if (belowCutout) cutoutBottom else 0
            val titleWidth = when {
                separateTitle -> whole.width
                belowCutout -> endX - titleX
                else -> titleEnd - titleX
            }
            val heading = slots[1].single().measure(loose.copy(maxWidth = titleWidth))
            val contentHeight = maxOf(rowHeight, if (separateTitle) 0 else heading.height,
                start.maxOfOrNull { it.height } ?: 0, end.maxOfOrNull { it.height } ?: 0)
            val height = (top + contentHeight + if (separateTitle) heading.height else 0).coerceAtMost(constraints.maxHeight)
            layout(width, height) {
                fun centeredY(childHeight: Int) = top + (contentHeight - childHeight) / 2
                if (separateTitle) heading.placeRelative(whole.start, top + contentHeight)
                else heading.placeRelative(titleX, centeredY(heading.height))
                var x = whole.start
                start.forEach { child ->
                    child.placeRelative(x, centeredY(child.height))
                    x += child.width
                }
                x = endX
                end.forEach { child ->
                    child.placeRelative(x, centeredY(child.height))
                    x += child.width
                }
            }
        }
    }
}

@Composable
fun forumHeadingStyle(): TextStyle = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold)

@Composable
fun ForumTopBar(
    title: String,
    onUp: (() -> Unit)? = null,
    onSearch: (() -> Unit)? = null,
    onAccount: (() -> Unit)? = null,
    onSettings: (() -> Unit)? = null,
    gutter: Dp = 12.dp,
    titleStyle: TextStyle = MaterialTheme.typography.titleMedium,
    showMark: Boolean = false,
    actions: @Composable () -> Unit = {}
) {
    ForumHeaderRow(gutter = 4.dp,
        leading = {
            if (onUp != null) ForumIconButton("Quay lại", Icons.AutoMirrored.Filled.ArrowBack, onClick = onUp)
        },
        title = {
            Row(Modifier.fillMaxWidth().padding(start = if (onUp == null) gutter - 4.dp else 4.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                if (showMark) {
                    ComposeImage(painterResource(R.drawable.ic_voz_mark), contentDescription = null,
                        modifier = Modifier.size(32.dp).clearAndSetSemantics {})
                    androidx.compose.foundation.layout.Spacer(Modifier.width(8.dp))
                }
                Text(title, Modifier.weight(1f, fill = false).semantics { heading() },
                    style = titleStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        },
        trailing = {
            if (onSearch != null) ForumIconButton("Tìm kiếm", Icons.Default.Search, onClick = onSearch)
            if (onAccount != null) ForumIconButton("Tài khoản", Icons.Default.AccountCircle, onClick = onAccount)
            if (onSettings != null) ForumIconButton("Cài đặt", Icons.Default.Settings, onClick = onSettings)
            actions()
        })
}

@Composable
fun ForumDestinationNavigation(
    destinations: List<ForumDestination>,
    selectedDestination: ForumDestination?,
    onSelected: (ForumDestination) -> Unit,
    wide: Boolean,
    modifier: Modifier = Modifier,
    unreadCount: Int = 0,
    moving: Boolean = false,
    selectionProgress: Map<String, androidx.compose.runtime.State<Float>> = emptyMap()
) {
    val selectedKey = selectedDestination?.key
    val preferences = LocalDisplayPreferences.current
    val fontScale = LocalDensity.current.fontScale
    val iconsOnly = fontScale * preferences.uiSize / 100f > 1.3f
    val palette = LocalForumPalette.current
    val motion = LocalForumMotion.current
    val isSelected: (ForumDestination) -> Boolean = { destination ->
        val active = selectedKey
        when {
            destination.unavailable || destination.loading -> false
            destination.isHome && (active == FORUMS_SECTION_KEY || active == LATEST_SECTION_KEY) -> true
            else -> destination.key == active
        }
    }
    @Composable fun IconFor(destination: ForumDestination) {
        val badgeCount = if (destination.isInbox) unreadCount else 0
        val selected = isSelected(destination)
        val targetTint = if (selected) palette.accent
            else if (destination.isInbox && unreadCount > 0) palette.unread
            else palette.secondaryText
        val lift = selectionProgress[destination.key] ?: if (motion.standard) animateFloatAsState(
            if (selected) 1f else 0f, glyphSpring, label = "Destination lift"
        ) else null
        val tint = if (motion.enabled) animateColorAsState(
            targetTint,
            animationSpec = motion.effectSpec(if (selected) 140 else 100),
            label = "destinationTint"
        ) else null
        BadgedBox(
            badge = {
                var lastCount by remember { mutableStateOf(badgeCount) }
                SideEffect { if (badgeCount > 0) lastCount = badgeCount }
                val displayCount = if (badgeCount > 0) badgeCount else lastCount
                val badge: @Composable () -> Unit = {
                    Badge(Modifier.clearAndSetSemantics {}, containerColor = palette.unread, contentColor = palette.onUnread()) {
                        Text(if (displayCount > 99) "99+" else displayCount.toString(), color = palette.onUnread())
                    }
                }
                if (motion.enabled) {
                    val grow = if (motion.standard) scaleIn(motion.effectSpec(), initialScale = .8f) else EnterTransition.None
                    AnimatedVisibility(badgeCount > 0, enter = fadeIn(motion.effectSpec()) + grow, exit = fadeOut(motion.effectSpec(100))) {
                        badge()
                    }
                } else if (badgeCount > 0) badge()
            }
        ) {
             Icon(destination.navigationIcon(iconsOnly), contentDescription = null,
                 modifier = Modifier.graphicsLayer {
                     val progress = lift?.value ?: 0f
                     val scale = 1f + .08f * progress
                     translationY = -2.dp.toPx() * progress
                     scaleX = scale
                     scaleY = scale
                     colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(
                         tint?.value ?: targetTint
                     )
                 },
                 tint = androidx.compose.ui.graphics.Color.Unspecified)
        }
    }
    fun Modifier.destinationSemantics(destination: ForumDestination) = semantics {
        contentDescription = destination.accessibilityLabel
        if (destination.isInbox && unreadCount > 0) stateDescription = "$unreadCount chưa đọc"
        if (destination.loading) stateDescription = "Đang tải"
    }
    @Composable fun DestinationLabel(destination: ForumDestination) {
        Text(destination.label, Modifier.clearAndSetSemantics {}, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    if (wide) NavigationRail(modifier = modifier, containerColor = palette.content,
        windowInsets = NavigationRailDefaults.windowInsets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)) {
        destinations.forEach { destination ->
            NavigationRailItem(isSelected(destination), { onSelected(destination) },
                modifier = Modifier.destinationSemantics(destination), icon = { IconFor(destination) },
                label = if (iconsOnly) null else ({ DestinationLabel(destination) }),
                alwaysShowLabel = !iconsOnly)
        }
    } else NavigationBar(modifier = modifier, containerColor = palette.content,
        windowInsets = if (moving) WindowInsets(0, 0, 0, 0) else NavigationBarDefaults.windowInsets) {
        destinations.forEach { destination ->
            NavigationBarItem(
                selected = isSelected(destination),
                onClick = { onSelected(destination) },
                icon = { IconFor(destination) },
                label = if (iconsOnly) null else ({ DestinationLabel(destination) }),
                alwaysShowLabel = !iconsOnly,
                modifier = Modifier.destinationSemantics(destination)
            )
        }
    }
}

@Composable
fun MoreAction(label: String = "Thao tác khác", onClick: () -> Unit) {
    ForumIconButton(label, Icons.Default.MoreVert, onClick = onClick)
}

@Composable
internal fun ForumIconButton(
    label: String, icon: ImageVector, modifier: Modifier = Modifier,
    enabled: Boolean = true, onClick: () -> Unit
) {
    val interactions = remember { MutableInteractionSource() }
    IconButton(onClick, modifier.size(48.dp).semantics { contentDescription = label }, enabled = enabled,
        interactionSource = interactions) {
        Icon(icon, contentDescription = null, modifier = Modifier.pressGlyph(interactions))
    }
}

/** Centered split-pane empty prompt; the reader glyph is optional decoration. */
@Composable
internal fun EmptyDetailPrompt(
    message: String,
    modifier: Modifier = Modifier,
    showReaderGlyph: Boolean = false
) {
    val palette = LocalForumPalette.current
    Column(
        modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)
    ) {
        if (showReaderGlyph) Icon(
            Icons.AutoMirrored.Filled.MenuBook,
            contentDescription = null,
            tint = palette.secondaryText,
            modifier = Modifier.size(40.dp)
        )
        Text(
            message,
            color = palette.secondaryText,
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center
        )
    }
}
