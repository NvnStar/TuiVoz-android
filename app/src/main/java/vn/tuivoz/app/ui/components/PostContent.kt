/** Native BBCode blocks with safe browser links and explicit media loading. */
package vn.tuivoz.app.ui.components

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.relocation.BringIntoViewModifierNode
import androidx.compose.ui.relocation.bringIntoView
import androidx.compose.runtime.saveable.rememberSaveable
import vn.tuivoz.app.navigation.TuiVozDeepLinkParser
import vn.tuivoz.app.navigation.TuiVozRoute
import vn.tuivoz.app.ui.screens.LocalPostLink
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.em
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.Icon
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.Color
import androidx.core.graphics.toColorInt
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import vn.tuivoz.app.LocalMediaPreferencesReady
import vn.tuivoz.app.TuiVozApplication
import vn.tuivoz.app.ui.theme.LocalForumMotion
import androidx.compose.animation.animateContentSize
import vn.tuivoz.app.endpointRepository
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import vn.tuivoz.app.ui.theme.LocalDisplayPreferences
import vn.tuivoz.app.ui.theme.LocalForumPalette
import vn.tuivoz.app.ui.theme.forumProseStyle
import vn.tuivoz.app.data.preferences.DataSavingPolicy
import vn.tuivoz.app.data.api.effectiveDataSaving
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

internal val LocalOpenMember = staticCompositionLocalOf<(Long) -> Unit> { {} }
internal val LocalOpenPost = staticCompositionLocalOf<((Long) -> Unit)?> { null }
internal val LocalOpenRoute = staticCompositionLocalOf<((TuiVozRoute) -> Unit)?> { null }
internal val LocalStagedAttachments = staticCompositionLocalOf<List<StagedAttachment>> { emptyList() }
private val LocalQuoteDepth = staticCompositionLocalOf { 0 }
internal val LocalQuoteRow = staticCompositionLocalOf<Pair<Long, MutableMap<Long, Set<Int>>>?> { null }
private val LocalQuoteOrder = staticCompositionLocalOf<Map<BBNode.Element, Int>> { emptyMap() }

internal class ReadOnlyFocus { var owner: Any? = null }
internal val LocalReadOnlyFocus = staticCompositionLocalOf<ReadOnlyFocus?> { null }

@Composable internal fun Modifier.dismissReadOnlySelection(state: ReadOnlyFocus): Modifier {
    val focus = LocalFocusManager.current
    return pointerInput(state, focus) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val owner = state.owner ?: return@awaitEachGesture
            var up = down
            while (up.pressed) {
                up = awaitPointerEvent(PointerEventPass.Final).changes.singleOrNull() ?: return@awaitEachGesture
                if (up.isConsumed || (up.position - down.position).getDistance() >= viewConfiguration.touchSlop) return@awaitEachGesture
            }
            if (owner === state.owner && up.uptimeMillis - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis &&
                (up.position - down.position).getDistance() < viewConfiguration.touchSlop) focus.clearFocus()
        }
    }
}

private data object KeepSelectionInPlace : ModifierNodeElement<SelectionRelocationNode>() {
    override fun create() = SelectionRelocationNode()
    override fun update(node: SelectionRelocationNode) = Unit
    override fun InspectorInfo.inspectableProperties() { name = "keepSelectionInPlace" }
}

private class SelectionRelocationNode : Modifier.Node(), BringIntoViewModifierNode,
    CompositionLocalConsumerModifierNode, PointerInputModifierNode {
    // Android may still report keyboard mode during a touch hold.
    private var pressed = false

    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) {
        if (pass == PointerEventPass.Initial) pressed = pointerEvent.changes.any { it.pressed }
    }

    override fun onCancelPointerInput() { pressed = false }

    override suspend fun bringIntoView(childCoordinates: LayoutCoordinates, boundsProvider: () -> Rect?) {
        // Long-press focuses the entire SelectionContainer. The touched word is already visible.
        val container = requireLayoutCoordinates()
        if (childCoordinates === container && (pressed || currentValueOf(LocalInputModeManager).inputMode == InputMode.Touch)) return

        // Preserve keyboard focus and requests from individual links and controls.
        bringIntoView {
            if (!container.isAttached || !childCoordinates.isAttached) null
            else boundsProvider()?.let { bounds ->
                bounds.translate(container.localPositionOf(childCoordinates, bounds.topLeft) - bounds.topLeft)
            }
        }
    }
}

@Composable internal fun ReadOnlySelection(content: @Composable () -> Unit) {
    val state = LocalReadOnlyFocus.current
    val owner = remember { Any() }
    DisposableEffect(state) { onDispose { if (state?.owner === owner) state.owner = null } }
    val clipboard = LocalClipboard.current
    val focus = LocalFocusManager.current
    val copyAndClear = remember(clipboard, focus) {
        object : Clipboard by clipboard {
            override suspend fun setClipEntry(clipEntry: ClipEntry?) {
                clipboard.setClipEntry(clipEntry)
                if (clipEntry != null) focus.clearFocus()
            }
        }
    }
    CompositionLocalProvider(LocalClipboard provides copyAndClear) {
        Box(Modifier.onFocusChanged {
            if (it.hasFocus) state?.owner = owner else if (state?.owner === owner) state.owner = null
        }.focusGroup()) { SelectionContainer(modifier = KeepSelectionInPlace, content = content) }
    }
}

@Composable fun PostContent(content: String) {
    val nodes = remember(content) { BBCodeRenderer.parse(content) }
    // Structural equality would merge two identical quotes from the same author.
    val order = remember(nodes) {
        val indices = java.util.IdentityHashMap<BBNode.Element, Int>()
        fun visit(children: List<BBNode>) {
            children.forEach { node -> if (node is BBNode.Element) {
                if (node.tag == "quote") indices[node] = indices.size
                visit(node.children)
            } }
        }
        visit(nodes)
        indices
    }
    ReadOnlySelection {
        CompositionLocalProvider(LocalQuoteOrder provides order) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) { NativeNodes(nodes) }
        }
    }
}

private val inlineTags = setOf("b", "i", "u", "s", "user", "url", "color", "size", "font", "icode", "plain", "ispoiler")
private val LocalParagraphAlignment = staticCompositionLocalOf { TextAlign.Start }
private val word = Regex("""\S+""")
private fun inline(node: BBNode, allowSpoiler: Boolean = true): Boolean = when (node) {
    is BBNode.Text -> true
    is BBNode.Element -> node.tag in inlineTags && (allowSpoiler || node.tag != "ispoiler") &&
        node.children.all { inline(it, allowSpoiler && node.tag != "url" && node.tag != "user") }
}

private fun containsSpoiler(node: BBNode): Boolean = node is BBNode.Element &&
    (node.tag == "spoiler" || node.tag == "ispoiler" || node.children.any(::containsSpoiler))

// Only explicit 80x80 stickers stay inline; ordinary photos always render as blocks.
internal fun inlineSticker(nodes: List<BBNode>, index: Int): Boolean {
    val image = nodes[index] as? BBNode.Element ?: return false
    if (image.tag != "img" || image.argument != "80x80") return false
    val url = BBCodeRenderer.safeExternalUrl(BBCodeRenderer.text(image.children).replace("&amp;", "&")) ?: return false
    return url.startsWith("https://") && ImageDisplayOptions.vozAttachmentId(url) == null
}

@Composable internal fun postHalfLine() = with(LocalDensity.current) { forumProseStyle().lineHeight.toDp() / 2 }

@Composable private fun NativeNodes(raw: List<BBNode>, quoteBody: Boolean = false) {
    val nodes = remember(raw, quoteBody) { BBCodeRenderer.displayNodes(raw, quoteBody) }
    var index = 0
    while (index < nodes.size) {
        val first = nodes[index]
        if (first is BBNode.Text) {
            val candidate = first.text.trim()
            val target = if (candidate.isNotEmpty() && candidate.none(Char::isWhitespace) && MediaEmbeds.douyinLink(candidate))
                MediaEmbeds.douyinTarget(null, candidate) else null
            if (target != null) {
                DouyinEmbedCard(endpointRepository(), target, Modifier.padding(vertical = 4.dp))
                index++
                continue
            }
        }
        val start = index
        while (index < nodes.size && (inline(nodes[index]) || inlineSticker(nodes, index))) index++
        if (start < index) InlineRun(nodes.subList(start, index))
        if (index < nodes.size) {
            val block = nodes[index++] as BBNode.Element
            if (block.tag == "quote" && index < nodes.size && inline(nodes[index])) {
                Box(Modifier.padding(bottom = postHalfLine())) { QuoteBlock(block) }
            } else NativeNode(block)
        }
    }
}

@Composable internal fun postLinkHandler(): (String) -> Unit {
    val origin = endpointRepository().origin
    val openExternal = externalLinkOpener()
    val direct = LocalPostLink.current
    val fallback = LocalOpenPost.current
    val openRoute = LocalOpenRoute.current
    return { url ->
        val target = TuiVozDeepLinkParser.parse(url, origin)
        val id = (target as? TuiVozRoute.Thread)?.postId
        when {
            id != null && direct != null -> direct(id, target.id, target.page)
            id != null && fallback != null -> fallback(id)
            target != null && openRoute != null -> openRoute(target)
            else -> openExternal(url)
        }
    }
}

@Composable private fun LinkText(
    text: AnnotatedString,
    style: TextStyle,
    modifier: Modifier = Modifier,
    inlineContent: Map<String, InlineTextContent> = emptyMap(),
    textAlign: TextAlign? = null
) {
    val links = remember(text) {
        text.getLinkAnnotations(0, text.length).filter {
            (it.item as? LinkAnnotation.Clickable)?.tag?.startsWith("url:") == true
        }
    }
    if (links.isEmpty()) {
        Text(text, modifier = modifier, inlineContent = inlineContent, textAlign = textAlign, style = style)
        return
    }
    var layout by remember(text) { mutableStateOf<TextLayoutResult?>(null) }
    val target = modifier.inspectOnHold(linkInspector()) { point ->
        val result = layout ?: return@inspectOnHold null
        // The nearest caret can be on either side of the glyph, even in wrapped or RTL text.
        val caret = result.getOffsetForPosition(point)
        val index = (caret - 1..caret).firstOrNull {
            it in text.indices && result.getBoundingBox(it).contains(point)
        } ?: return@inspectOnHold null
        val link = links.firstOrNull { index in it.start until it.end }?.item as? LinkAnnotation.Clickable
        link?.tag?.removePrefix("url:")
    }
    Text(text, modifier = target, inlineContent = inlineContent, textAlign = textAlign, style = style,
        onTextLayout = { layout = it })
}

@Composable private fun InlineRun(raw: List<BBNode>) {
    val settings = LocalDisplayPreferences.current
    val repository = endpointRepository()
    val preferencesReady = LocalMediaPreferencesReady.current
    val proxy = settings.proxyImages.takeIf { preferencesReady }
    // Keep the identity keys and their nodes together when a post edit leaves this run unchanged.
    val nodes = remember(raw) { raw }
    // Count hidden descendants too, so revealing one spoiler never renumbers its siblings.
    val spoilerIds = remember(nodes) {
        if (nodes.none(::containsSpoiler)) null else {
            val ids = java.util.IdentityHashMap<BBNode.Element, Int>()
            fun visit(node: BBNode) {
                if (node is BBNode.Element) {
                    if (node.tag == "ispoiler") ids[node] = ids.size
                    node.children.forEach(::visit)
                }
            }
            nodes.forEach(::visit)
            ids
        }
    }
    var expanded by remember(nodes) { mutableStateOf(emptySet<Int>()) }
    val mayHaveSmilies = remember(nodes, expanded) {
        fun matches(node: BBNode): Boolean = when (node) {
            is BBNode.Text -> ':' in node.text || ';' in node.text
            is BBNode.Element -> node.tag != "img" && (node.tag != "ispoiler" || spoilerIds?.get(node) in expanded) &&
                node.children.any(::matches)
        }
        nodes.any(::matches)
    }
    val context = LocalContext.current
    val saving = remember(settings.dataSaving, context) { effectiveDataSaving(context, settings.dataSaving) }
    val codes by produceState<Map<String, String>>(emptyMap(), repository, mayHaveSmilies, saving, preferencesReady) {
        value = emptyMap()
        if (preferencesReady && !saving && mayHaveSmilies) {
            try { value = repository.smilies() }
            catch (e: Exception) { if (e is CancellationException) throw e }
        }
    }
    val openMember = LocalOpenMember.current
    val palette = LocalForumPalette.current
    val linkColor = palette.link
    val openUrl by rememberUpdatedState(postLinkHandler())
    val density = LocalDensity.current
    val (content, images) = remember(nodes, codes, repository, proxy, openMember, palette, context, density, expanded) {
        val images = mutableMapOf<String, InlineTextContent>()
        val content = buildAnnotatedString {
            fun link(url: String, label: String, external: Boolean) {
                withLink(LinkAnnotation.Clickable(
                    "url:$url", TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
                ) { openUrl(url) }) {
                    append(label.ifBlank { url })
                    if (external) append(" ↗")
                }
            }
            fun add(node: BBNode) {
                when (node) {
                    is BBNode.Text -> {
                        var offset = 0
                        if (codes.isNotEmpty() || node.text.contains("https://", ignoreCase = true)) for (match in word.findAll(node.text)) {
                            if (match.value.startsWith("https://", ignoreCase = true)) {
                                val raw = match.value.trimEnd('.', ',', ';', '!', '?', ')', ']')
                                val url = raw.replace("&amp;", "&")
                                if (TuiVozDeepLinkParser.parse(url, repository.origin) != null) {
                                    append(node.text.substring(offset, match.range.first))
                                    link(url, raw, external = false)
                                    offset = match.range.first + raw.length
                                    continue
                                }
                            }
                            val url = codes[match.value] ?: continue
                            val source = ImageDisplayOptions.source(url, repository.origin, proxy) ?: continue
                            append(node.text.substring(offset, match.range.first))
                            images.getOrPut(url) {
                                InlineTextContent(Placeholder(1.3.em, 1.3.em, PlaceholderVerticalAlign.TextCenter)) { code ->
                                    AsyncImage(rememberScopedImageRequest(source, "smiley"), code, Modifier.fillMaxSize())
                                }
                            }
                            appendInlineContent(url, match.value)
                            offset = match.range.last + 1
                        }
                        append(node.text.substring(offset))
                    }
                    is BBNode.Element -> {
                        if (node.tag == "ispoiler") {
                            val id = checkNotNull(spoilerIds?.get(node))
                            val visible = id in expanded
                            pushStyle(SpanStyle(background = palette.selectedContainer, color = palette.text))
                            withLink(LinkAnnotation.Clickable(
                                "spoiler:$id",
                                TextLinkStyles(SpanStyle(
                                    color = palette.accent,
                                    textDecoration = TextDecoration.Underline,
                                    fontWeight = FontWeight.SemiBold
                                ))
                            ) { expanded = if (visible) expanded - id else expanded + id }) {
                                append("Spoiler")
                                node.argument?.let { append(": $it") }
                                append(if (visible) " · Ẩn" else " · Hiện")
                            }
                            if (visible) {
                                append(' ')
                                node.children.forEach(::add)
                            }
                            pop()
                            return
                        }
                        if (node.tag == "img") {
                            if (node.argument != "80x80") return
                            val id = "post-image:$length"
                            val size = with(density) { 80.dp.toSp() }
                            images[id] = InlineTextContent(Placeholder(size, size, PlaceholderVerticalAlign.TextCenter)) {
                                NativeNode(node, inlineImage = true)
                            }
                            appendInlineContent(id)
                            return
                        }
                        if (node.tag == "plain" || node.tag == "icode") {
                            if (node.tag == "icode") pushStyle(SpanStyle(fontFamily = FontFamily.Monospace))
                            append(BBCodeRenderer.text(node.children))
                            if (node.tag == "icode") pop()
                            return
                        }
                        if (node.tag == "user") {
                            val id = node.argument?.toLongOrNull()?.takeIf { it > 0 }
                            val name = BBCodeRenderer.text(node.children).trim().removePrefix("@")
                            if (id == null || name.isBlank()) append(name)
                            else withLink(LinkAnnotation.Clickable(
                                "member:$id", TextLinkStyles(SpanStyle(color = linkColor, fontWeight = FontWeight.SemiBold))
                            ) { openMember(id) }) { append("@$name") }
                            return
                        }
                        if (node.tag == "url") {
                            val label = BBCodeRenderer.text(node.children).trim()
                            val url = BBCodeRenderer.safeExternalUrl((node.argument ?: label).replace("&amp;", "&"))
                            if (url == null) {
                                append(label)
                            } else {
                                link(url, label, external = TuiVozDeepLinkParser.parse(url, repository.origin) == null)
                            }
                            return
                        }
                        pushStyle(when (node.tag) {
                            "b" -> SpanStyle(fontWeight = FontWeight.Bold)
                            "i" -> SpanStyle(fontStyle = FontStyle.Italic)
                            "u" -> SpanStyle(textDecoration = TextDecoration.Underline)
                            "s" -> SpanStyle(textDecoration = TextDecoration.LineThrough)
                            "color" -> SpanStyle(color = runCatching {
                                Color(node.argument.orEmpty().toColorInt() or 0xff000000.toInt())
                            }.getOrDefault(Color.Unspecified))
                            "font" -> SpanStyle(fontFamily = when (node.argument?.lowercase()) {
                                "courier new", "monospace", "consolas" -> FontFamily.Monospace
                                "times new roman", "georgia", "serif" -> FontFamily.Serif
                                else -> FontFamily.SansSerif
                            })
                            "size" -> {
                                val raw = node.argument.orEmpty()
                                val n = raw.removeSuffix("px").toIntOrNull()?.coerceIn(1, 48)
                                if (n == null) SpanStyle() else SpanStyle(fontSize =
                                    (if (raw.endsWith("px")) n else 8 + n * 2).coerceIn(10, 48).sp)
                            }
                            else -> SpanStyle()
                        })
                        node.children.forEach(::add)
                        pop()
                    }
                }
            }
            nodes.forEach(::add)
        }
        content to images
    }
    val prose = forumProseStyle()
    val align = LocalParagraphAlignment.current
    LinkText(content, modifier = if (align == TextAlign.Start) Modifier else Modifier.fillMaxWidth(),
        inlineContent = images, textAlign = align,
        style = prose)
}

@Composable private fun NativeNode(node: BBNode.Element, inlineImage: Boolean = false) {
    // Inline spoilers with block children (e.g. photos) need the same gate as a block spoiler.
    if (node.tag == "spoiler" || node.tag == "ispoiler") {
        SpoilerBlock(node)
        return
    }
    val preferences = LocalDisplayPreferences.current
    val context = LocalContext.current
    val style = forumProseStyle()
    val text = BBCodeRenderer.text(node.children)
    when (node.tag) {
        "heading" -> {
            val heading = when (node.argument) {
                "1" -> MaterialTheme.typography.headlineMedium
                "2" -> MaterialTheme.typography.headlineSmall
                else -> MaterialTheme.typography.titleLarge
            }
            Text(BBCodeRenderer.preview(node.children), Modifier.padding(vertical = 6.dp),
                style = heading, fontWeight = FontWeight.Bold)
        }
        "hr" -> HorizontalDivider(Modifier.padding(vertical = 8.dp))
        "left", "right", "justify", "center" -> CompositionLocalProvider(LocalParagraphAlignment provides when (node.tag) {
            "center" -> TextAlign.Center
            "right" -> TextAlign.Right
            "justify" -> TextAlign.Justify
            else -> TextAlign.Left
        }) { Column(Modifier.fillMaxWidth()) { NativeNodes(node.children) } }
        "indent" -> Column(Modifier.padding(start = 16.dp)) { NativeNodes(node.children) }
        "table" -> Column(Modifier.fillMaxWidth()) {
            node.children.filterNot { it is BBNode.Text && it.text.isBlank() }.forEach { row ->
                NativeNodes(listOf(row))
                HorizontalDivider()
            }
        }
        "tr" -> Row(Modifier.fillMaxWidth()) {
            node.children.filterNot { it is BBNode.Text && it.text.isBlank() }.forEach { cell ->
                Column(Modifier.weight(1f).padding(4.dp)) { NativeNodes(listOf(cell)) }
            }
        }
        "th" -> Surface(color = MaterialTheme.colorScheme.surfaceVariant) { Column { NativeNodes(node.children) } }
        "list" -> Column {
            var number = 0
            node.children.forEach { child ->
                if (child is BBNode.Element && child.tag == "*" && node.argument != null) {
                    number++
                    Row { Text("$number. "); Column { NativeNodes(child.children) } }
                } else if (child !is BBNode.Text || child.text.isNotBlank()) NativeNodes(listOf(child))
            }
        }
        "quote" -> QuoteBlock(node)
        "code", "html", "php" -> Surface(color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) { Text(text, Modifier.padding(8.dp), style = style.copy(fontFamily = FontFamily.Monospace)) }
        "url" -> {
            val openLink by rememberUpdatedState(postLinkHandler())
            val origin = endpointRepository().origin
            // Never flatten a spoiler into a link label or infer a destination from its hidden text.
            val hasSpoiler = node.children.any(::containsSpoiler)
            val target = node.argument ?: if (hasSpoiler) "" else text
            val url = BBCodeRenderer.safeExternalUrl(target.replace("&amp;", "&"))
            val douyin = url?.let { MediaEmbeds.douyinTarget(null, it) }
            if (hasSpoiler || node.children.any { it is BBNode.Element && it.tag in setOf("img", "attach") }) {
                NativeNodes(node.children)
                if (url != null && url != text.trim().replace("&amp;", "&")) LinkButton(url) { Text("Mở liên kết") }
            } else if (douyin != null) {
                DouyinEmbedCard(endpointRepository(), douyin, Modifier.padding(vertical = 4.dp))
            } else if (url == null) Text(text, style = style)
            else {
                val linkColor = LocalForumPalette.current.link
                val annotated = remember(url, text, linkColor, origin) {
                    buildAnnotatedString {
                        withLink(LinkAnnotation.Clickable(
                            "url:$url",
                            TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
                        ) { openLink(url) }) {
                            append(text.ifBlank { url })
                            if (TuiVozDeepLinkParser.parse(url, origin) == null) append(" ↗")
                        }
                    }
                }
                LinkText(annotated, style = style)
            }
        }
        "img", "attach" -> {
            val attachmentId = if (node.tag == "attach") text.trim().toLongOrNull()?.takeIf { it > 0 }
                else ImageDisplayOptions.vozAttachmentId(text)
            val staged = LocalStagedAttachments.current.firstOrNull { it.id == attachmentId }
            if (staged != null) {
                Column(if (inlineImage) Modifier else Modifier.padding(vertical = 4.dp)) {
                    LocalPhotoPreview(staged.previewUri?.let(Uri::parse), staged.name)
                }
                return
            }
            val repository = endpointRepository()
            val proxy = preferences.proxyImages.takeIf { LocalMediaPreferencesReady.current }
            val url = if (attachmentId != null) repository.attachmentUrl(attachmentId, "image")
                else if (node.tag == "img") BBCodeRenderer.safeExternalUrl(text.replace("&amp;", "&")) else null
            if (url != null) {
                val saving = remember(preferences.dataSaving) {
                    val network = context.getSystemService(ConnectivityManager::class.java)
                    val caps = network.activeNetwork?.let(network::getNetworkCapabilities)
                    DataSavingPolicy.enabled(preferences.dataSaving,
                        network.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED,
                        caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true,
                        caps?.linkDownstreamBandwidthKbps ?: 0)
                }
                val scope = rememberCoroutineScope()
                val source = if (attachmentId == null) ImageDisplayOptions.source(url, repository.origin, proxy) else null
                val app = context.applicationContext as TuiVozApplication
                val accountScope = repository.viewerCacheScope()?.accountScope
                val cacheKey = "attachment|${repository.origin.namespace}|$accountScope|$attachmentId|image"
                var load by remember(repository, cacheKey, url, saving) { mutableStateOf(!saving) }
                var attempt by remember(repository, cacheKey, url) { mutableIntStateOf(0) }
                var saveError by remember(repository, cacheKey, url) { mutableStateOf<String?>(null) }
                var decodeFailed by remember(repository, cacheKey) { mutableStateOf(false) }
                var refresh by remember(repository, cacheKey, saving) { mutableStateOf(false) }
                suspend fun attachment(id: Long, refresh: Boolean = false): ByteArray {
                    if (accountScope == null) return repository.api.attachmentCancellable(id, "image")
                    return app.images.bytes(cacheKey, refresh) { repository.api.attachmentCancellable(id, "image") }
                }
                val saveImage = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/*")) { destination ->
                    if (destination != null) scope.launch {
                        try {
                            val bytes = if (attachmentId != null) {
                                attachment(attachmentId)
                            } else repository.api.downloadImage(requireNotNull(source))
                            if (repository.api.retired) throw CancellationException("Endpoint changed")
                            withContext(Dispatchers.IO) { requireNotNull(context.contentResolver.openOutputStream(destination)).use { it.write(bytes) } }
                            saveError = null
                        } catch (failure: Exception) {
                            if (failure is CancellationException) throw failure
                            saveError = "Không lưu được ảnh. Hãy kiểm tra kết nối và dung lượng tệp."
                        }
                    }
                }
                var protectedBytes by remember(repository, cacheKey, attempt) {
                    mutableStateOf(if (accountScope != null && attachmentId != null && attempt == 0) app.images.peek(cacheKey) else null)
                }
                if (attachmentId != null && load && protectedBytes == null) LaunchedEffect(repository, cacheKey, attempt) {
                    try {
                        saveError = null
                        protectedBytes = attachment(attachmentId, refresh)
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        load = false
                        saveError = e.message ?: "Không tải được tệp đính kèm."
                    }
                }
                val maxHeight = ImageDisplayOptions.optimizedMaxHeight(preferences.imageOptimize)
                DisableSelection { Column(if (inlineImage) Modifier else Modifier.padding(vertical = 4.dp)) {
                    if (load && attachmentId != null && protectedBytes == null) LinearProgressIndicator()
                    else if (load && (source != null || protectedBytes != null)) key(repository, cacheKey, source, url, attempt) {
                        val model = protectedBytes?.let { bytes ->
                            remember(bytes, cacheKey) {
                                ImageRequest.Builder(context).data(bytes).apply {
                                    if (accountScope == null) memoryCachePolicy(CachePolicy.DISABLED).diskCachePolicy(CachePolicy.DISABLED)
                                    else {
                                        memoryCacheKey(cacheKey).diskCacheKey(cacheKey)
                                        if (refresh) memoryCachePolicy(CachePolicy.WRITE_ONLY).diskCachePolicy(CachePolicy.WRITE_ONLY)
                                    }
                                }.build()
                            }
                        } ?: rememberScopedImageRequest(source.orEmpty(), "post-image")
                        val label = node.alt ?: "Ảnh bài viết"
                        var image by remember { mutableStateOf<androidx.compose.ui.graphics.painter.Painter?>(null) }
                        var show by remember { mutableStateOf(false) }
                        val action = if (image == null) Modifier else Modifier.clickable(role = Role.Button, onClickLabel = "Xem ảnh") {
                            if (!repository.api.retired) show = true
                        }
                        AsyncImage(
                            model = model,
                            contentDescription = label,
                            modifier = (if (inlineImage) Modifier.fillMaxSize() else if (node.argument == "80x80") Modifier.size(80.dp)
                                else Modifier.fillMaxWidth().heightIn(min = 48.dp).then(maxHeight?.let { Modifier.heightIn(max = it.dp) } ?: Modifier)).then(action),
                            onSuccess = { image = it.painter; decodeFailed = false },
                            onError = {
                                decodeFailed = attachmentId != null
                                load = false
                                saveError = "Không hiển thị được ảnh. Hãy thử tải lại."
                            }
                        )
                        if (show && !repository.api.retired) image?.let {
                            PostImageViewer(it, label, save = if (preferences.imageDownload) {
                                { saveImage.launch("tuivoz-image") }
                            } else null, saveError = saveError) { show = false }
                        }
                    }
                    if (!load) {
                        val label = if (saveError == null) "Tải ảnh" else "Thử tải lại ảnh"
                        val retry = {
                            refresh = decodeFailed && saveError != null
                            saveError = null
                            attempt++
                            load = true
                        }
                        if (inlineImage) ForumIconButton(label, if (saveError == null) Icons.Default.Image else Icons.Default.Refresh, onClick = retry)
                        else TextButton(onClick = retry) { Text(label) }
                    }
                    if (!inlineImage && preferences.imageDownload && (source != null || attachmentId != null)) {
                        TextButton(onClick = { saveImage.launch("tuivoz-image") }) { Text("Lưu ảnh…") }
                    }
                    if (!inlineImage) saveError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                } }
            } else Text("[Tệp đính kèm]", style = style)
        }
        "media", "embed" -> {
            if (node.children.any(::containsSpoiler)) {
                NativeNodes(node.children)
                return
            }
            val site = node.argument?.lowercase()
            val destination = text.replace("&amp;", "&")
            val flickrKey = MediaEmbeds.flickrTarget(site, destination)?.takeIf { MediaEmbeds.validFlickrKey(it) }
            val douyin = MediaEmbeds.douyinTarget(site, destination)
            if (flickrKey != null) {
                FlickrEmbedCard(endpointRepository(), flickrKey, Modifier.padding(vertical = 4.dp))
            } else if (douyin != null) {
                DouyinEmbedCard(endpointRepository(), douyin, Modifier.padding(vertical = 4.dp))
            } else {
                val urls = mapOf("youtube" to "https://www.youtube.com/watch?v=", "tiktok" to "https://www.tiktok.com/@_/video/", "facebook" to "https://www.facebook.com/watch/?v=", "reddit" to "https://www.reddit.com/comments/", "twitter" to "https://twitter.com/i/status/", "x" to "https://x.com/i/status/", "soundcloud" to "https://soundcloud.com/", "douyin" to "https://www.douyin.com/video/", "flickr" to "https://www.flickr.com/photos/")
                val url = BBCodeRenderer.safeExternalUrl(destination)
                    ?: urls[site]?.let { base -> if (text.matches(Regex("[a-zA-Z0-9_./-]{1,200}"))) base + text else null }
                // VOZ wraps permalinks in [EMBED content="post-…"]. Trust the URL, not the tag metadata.
                val thread = url?.let { TuiVozDeepLinkParser.parse(it, endpointRepository().origin) as? TuiVozRoute.Thread }
                when {
                    url == null -> Text(text, style = style)
                    thread != null -> {
                        val openLink = postLinkHandler()
                        ThreadLinkCard(thread) { openLink(url) }
                    }
                    else -> LinkButton(url) { Text("Mở ${node.argument ?: "nội dung"} trong trình duyệt") }
                }
            }
        }
        "*" -> Row { Text("• ", style = style); Column { NativeNodes(node.children) } }
        else -> Column { NativeNodes(node.children) }
    }
}

@Composable
private fun CollapsibleQuoteBody(
    expanded: Boolean,
    overflowing: Boolean,
    thresholdPx: Int,
    onFullHeight: (Int) -> Unit,
    content: @Composable () -> Unit
) {
    Layout(
        content = {
            Column(Modifier.fillMaxWidth().onGloballyPositioned { onFullHeight(it.size.height) }) { content() }
        },
        modifier = Modifier.fillMaxWidth().clipToBounds().then(
            if (expanded || !overflowing) Modifier else Modifier.clearAndSetSemantics {}
                .focusProperties { canFocus = false }
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) awaitPointerEvent(PointerEventPass.Initial).changes
                            .filter { it.pressed && !it.previousPressed }.forEach { it.consume() }
                    }
                }
        )
    ) { measurables, constraints ->
        val placeable = measurables.single().measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
        val height = if (expanded) placeable.height else minOf(placeable.height, thresholdPx)
        val width = placeable.width.coerceIn(constraints.minWidth, constraints.maxWidth)
        layout(width, height) { placeable.placeRelative(0, 0) }
    }
}

@Composable
private fun Modifier.disclosureMotion(open: Boolean): Modifier {
    val spec = LocalForumMotion.current.sizeSpec ?: return this
    // Only the measure following a toggle starts a transition. A reversal has its
    // own target even when it returns to the previously settled state.
    var previous by remember { mutableStateOf(open) }
    val changed = previous != open
    SideEffect { previous = open }
    return animateContentSize(if (changed) spec else androidx.compose.animation.core.snap())
}

@Composable
private fun SpoilerBlock(node: BBNode.Element) {
    var expanded by remember(node) { mutableStateOf(false) }
    val palette = LocalForumPalette.current
    val shape = RoundedCornerShape(8.dp)
    val action = if (expanded) "Ẩn nội dung" else "Hiện nội dung ẩn"
    Surface(
        modifier = Modifier.fillMaxWidth().border(1.dp, palette.accent, shape),
        shape = shape, color = palette.content, contentColor = palette.text
    ) {
        Column(Modifier.disclosureMotion(expanded)) {
            DisableSelection {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).background(palette.selectedContainer)
                        .clickable(role = Role.Button) { expanded = !expanded }
                        .semantics { stateDescription = if (expanded) "Đã mở rộng" else "Đã thu gọn" }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(node.argument?.let { "Spoiler: $it" } ?: "Spoiler",
                            style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                        Text(action, style = MaterialTheme.typography.labelMedium, color = palette.accent)
                    }
                    Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null, tint = palette.accent)
                }
            }
            if (expanded) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)) { NativeNodes(node.children) }
            }
        }
    }
}

@Composable
private fun QuoteBlock(node: BBNode.Element) {
    val source = remember(node.argument) { BBCodeRenderer.quoteSource(node.argument) }
    val depth = LocalQuoteDepth.current
    val palette = LocalForumPalette.current
    val surface = palette.quote
    val openPost = LocalOpenPost.current
    val preferences = LocalDisplayPreferences.current
    val threshold = 320.dp * (preferences.postSize.coerceIn(80, 200) / 100f)
    val thresholdPx = with(androidx.compose.ui.platform.LocalDensity.current) { threshold.roundToPx() }
    val row = LocalQuoteRow.current
    val occurrence = LocalQuoteOrder.current[node]
    var expanded by rememberSaveable(node.argument, node.children) {
        mutableStateOf(row != null && occurrence != null && occurrence in row.second[row.first].orEmpty())
    }
    var fullHeight by remember { mutableIntStateOf(0) }
    val overflowing = fullHeight > thresholdPx
    val label = source.author?.let { "$it đã viết:" } ?: "Trích dẫn"
    val sourcePostId = source.postId
    val openSourcePost = sourcePostId?.let { id -> openPost?.let { open -> id to open } }
    val actionableSource = openSourcePost != null
    val sourceModifier = if (openSourcePost != null) {
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = "Mở bài viết được trích dẫn") {
            openSourcePost.second(openSourcePost.first)
        }.semantics { contentDescription = "$label Bài viết #$sourcePostId" }
    } else Modifier.fillMaxWidth()
    Surface(color = surface, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp)) {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            val motion = LocalForumMotion.current
            val accent = if (expanded) palette.accent else palette.link
            val animatedAccent by androidx.compose.animation.animateColorAsState(accent,
                motion.effectSpec(if (expanded) 140 else 100), label = "Quote")
            Box(Modifier.width(3.dp).fillMaxHeight().background(if (motion.enabled) animatedAccent else accent))
            Column(Modifier.weight(1f).disclosureMotion(expanded)) {
                DisableSelection { Box(sourceModifier.padding(horizontal = 10.dp, vertical = if (actionableSource) 0.dp else 6.dp),
                    contentAlignment = Alignment.CenterStart) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(label, modifier = Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelMedium,
                            color = palette.link, fontWeight = FontWeight.SemiBold)
                        if (actionableSource) Icon(Icons.AutoMirrored.Filled.ArrowForward, null, tint = palette.link)
                    }
                } }
                HorizontalDivider(color = palette.divider)
                Box(Modifier.fillMaxWidth().padding(
                    start = if (depth == 0) 10.dp else 4.dp,
                    end = if (depth == 0) 10.dp else 4.dp,
                    top = 6.dp, bottom = 6.dp
                )) {
                    Box(Modifier.fillMaxWidth()) {
                        CollapsibleQuoteBody(expanded, overflowing, thresholdPx, { fullHeight = it }) {
                            CompositionLocalProvider(LocalQuoteDepth provides (depth + 1).coerceAtMost(4)) {
                                if (overflowing && !expanded) DisableSelection { NativeNodes(node.children, quoteBody = true) }
                                else NativeNodes(node.children, quoteBody = true)
                            }
                        }
                        if (overflowing && !expanded) {
                            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(40.dp)
                                .background(Brush.verticalGradient(listOf(Color.Transparent, surface))))
                        }
                    }
                }
                if (overflowing) DisableSelection {
                    TextButton(
                        onClick = {
                            expanded = !expanded
                            if (row != null && occurrence != null) {
                                val flags = row.second[row.first].orEmpty()
                                row.second[row.first] = if (expanded) flags + occurrence else flags - occurrence
                            }
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics {
                            stateDescription = if (expanded) "Đã mở rộng" else "Đã thu gọn"
                        }
                    ) { Text(if (expanded) "Thu gọn trích dẫn" else "Mở rộng trích dẫn") }
                }
            }
        }
    }
}
