/** Shared reply and edit controls preserve the original quote markup on submission. */
package vn.tuivoz.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import vn.tuivoz.app.ui.components.LocalStagedAttachments
import vn.tuivoz.app.ui.components.LocalPhotoPreview
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import vn.tuivoz.app.ui.components.BBCodeRenderer
import vn.tuivoz.app.ui.components.PostContent
import vn.tuivoz.app.ui.components.StickerPicker
import vn.tuivoz.app.ui.components.ImageDisplayOptions
import vn.tuivoz.app.ui.components.rememberScopedImageRequest
import vn.tuivoz.app.ui.theme.LocalDisplayPreferences
import vn.tuivoz.app.LocalMediaPreferencesReady
import vn.tuivoz.app.endpointRepository
import coil3.compose.AsyncImage
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.core.net.toUri

private val editorToken = Regex(
    """\[(/?)(quote|code|icode|html|php|plain)(=[^]\r\n]*|[ \t][^]\r\n]*)?]|\[img(?:[ \t]+size=["']?80x80["']?)?]\s*(https://[^\s\[\]]{1,2048})\s*\[/img]|\[attach(?:[ =][^]\r\n]*)?]\s*(\d+)\s*\[/attach]""",
    RegexOption.IGNORE_CASE
)
internal data class EditorBlock(val range: IntRange, val image: String? = null, val attachment: Long? = null,
    val source: vn.tuivoz.app.ui.components.QuoteSource? = null)

// Previews retain exact source ranges so saving never re-encodes the user's markup.
internal fun editorBlocks(body: String): List<EditorBlock> = buildList {
    var depth = 0
    var start = -1
    var argument = ""
    var literal: String? = null
    for (token in editorToken.findAll(body)) {
        val opening = token.groupValues[1].isEmpty()
        val tag = token.groupValues[2].lowercase()
        if (literal != null) {
            if (!opening && tag == literal) literal = null
        } else if (token.groupValues[5].isNotEmpty()) {
            val id = token.groupValues[5].toLongOrNull()
            if (depth == 0 && id != null) add(EditorBlock(token.range, attachment = id))
        } else if (tag.isEmpty()) {
            val url = BBCodeRenderer.safeExternalUrl(token.groupValues[4])
            if (depth == 0 && url != null) add(EditorBlock(token.range, url))
        } else if (tag != "quote") {
            if (opening) literal = tag
        } else if (opening) {
            if (depth++ == 0 && token.groupValues[3].startsWith("=")) {
                start = token.range.first
                argument = token.groupValues[3].drop(1).trim()
            }
        } else if (depth > 0 && --depth == 0 && start >= 0) {
            val end = token.range.last + 1
            val delimiter = argument.firstOrNull()?.takeIf { it == '"' || it == '\'' }
            if (argument.isNotEmpty() && (delimiter == null || argument.last() == delimiter)) {
                add(EditorBlock(start until BBCodeRenderer.afterQuote(body, end),
                    source = BBCodeRenderer.quoteSource(argument)))
            }
            start = -1
        }
    }
}

// One character per card keeps cursor movement and backspace atomic, even between words.
internal class EditorText(val body: String, source: Boolean = false) {
    internal val blocks = if (source) emptyList() else editorBlocks(body)
    private val offsets = IntArray(body.length + 1)
    fun marker(index: Int) = if (index < 20) ('①' + index).toString() else "◆"
    val text = buildString {
        var cursor = 0
        for ((index, block) in blocks.withIndex()) {
            while (cursor < block.range.first) {
                offsets[length] = cursor
                append(body[cursor++])
            }
            offsets[length] = cursor
            if (cursor != 0 || block.image != null || block.attachment != null) append(marker(index))
            cursor = block.range.last + 1
        }
        while (cursor < body.length) {
            offsets[length] = cursor
            append(body[cursor++])
        }
        offsets[length] = cursor
    }
    fun offset(index: Int) = offsets[index]
    fun edited(next: String): String {
        val left = text.commonPrefixWith(next).length
        val suffix = minOf(text.commonSuffixWith(next).length, minOf(text.length, next.length) - left)
        return body.replaceRange(offset(left), offset(text.length - suffix), next.substring(left, next.length - suffix))
    }
}

@Composable internal fun MessageEditor(body: String, enabled: Boolean, error: String? = null,
    reply: Boolean = false, context: ThreadReplyContext? = null, change: (String) -> Unit) {
    var source by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf(false) }
    val doc = remember(body, source) { EditorText(body, source) }
    val blocks = doc.blocks
    var field by remember(source) { mutableStateOf(TextFieldValue(doc.text, TextRange(doc.text.length))) }
    val value = if (field.text == doc.text) field else TextFieldValue(doc.text, TextRange(doc.text.length))
    val focus = remember { FocusRequester() }
    var focusedOnce by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(enabled, context) {
        if (enabled && context != null && !focusedOnce) {
            withFrameNanos { }
            field = TextFieldValue(doc.text, TextRange(doc.text.length))
            focus.requestFocus()
            focusedOnce = true
        }
    }
    fun insert(prefix: String, suffix: String) {
        val left = doc.offset(value.selection.min)
        val right = doc.offset(value.selection.max)
        val selected = if (suffix.isEmpty()) "" else body.substring(left, right)
        val next = body.replaceRange(left, right, prefix + selected + suffix)
        val rendered = EditorText(next, source)
        val cursor = rendered.text.length - (value.text.length - value.selection.max) - suffix.length
        field = TextFieldValue(rendered.text, TextRange(cursor.coerceIn(0, rendered.text.length)))
        change(next)
    }
    val quotes = blocks.withIndex().filter { it.value.source != null }
    var all by remember { mutableStateOf(false) }
    if (quotes.size > 1) {
        Text("${quotes.size} trích dẫn")
        TextButton(onClick = { all = !all }) { Text(if (all) "Thu gọn danh sách" else "Xem tất cả trích dẫn") }
    }
    val active = quotes.firstOrNull { context?.source != null && it.value.source?.postId == context.source } ?: quotes.lastOrNull()
    for ((order, entry) in quotes.withIndex()) {
        if (!all && entry != active) continue
        val (index, block) = entry
        val author = block.source?.author ?: "Thành viên"
        val raw = body.substring(block.range)
        var expanded by remember(raw) { mutableStateOf(false) }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                Row {
                    if (block.range.first != 0) Text("${doc.marker(index)} ")
                    Text(author, style = MaterialTheme.typography.titleSmall)
                }
                Text(remember(raw) { BBCodeRenderer.plainText(raw).trim() },
                    maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                FlowRow {
                    TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Thu gọn" else "Mở rộng trích dẫn") }
                    TextButton(enabled = enabled, modifier = Modifier.semantics {
                        contentDescription = "Bỏ trích dẫn của $author, số ${order + 1}"
                    }, onClick = { change(body.removeRange(block.range)); focus.requestFocus() }) { Text("Bỏ trích dẫn") }
                }
            }
        }
    }
    OutlinedTextField(value, { next ->
        field = next
        if (next.text != doc.text) change(doc.edited(next.text))
    }, enabled = enabled, label = { Text(if (source) "Nội dung BBCode" else "Nội dung") },
        isError = error != null,
        supportingText = error?.let { { Text(it) } },
        modifier = Modifier.fillMaxWidth().focusRequester(focus), minLines = 4, maxLines = 10)
    for ((index, block) in blocks.withIndex()) {
            val quote = block.range
            if (block.attachment != null) {
                val file = LocalStagedAttachments.current.firstOrNull { it.id == block.attachment }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${doc.marker(index)} ${file?.name ?: "Tệp #${block.attachment}"}", Modifier.weight(1f))
                    if (file?.previewUri != null) Box(Modifier.size(64.dp)) {
                        LocalPhotoPreview(file.previewUri.toUri(), file.name, "Ảnh thu nhỏ")
                    }
                    TextButton(enabled = enabled, onClick = { change(body.removeRange(quote)) }) { Text("Bỏ ảnh") }
                }
                continue
            }
            if (block.image != null) {
                val repository = endpointRepository()
                val proxy = LocalDisplayPreferences.current.proxyImages.takeIf { LocalMediaPreferencesReady.current }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(doc.marker(index))
                    if (body.substring(quote).startsWith("[img]", ignoreCase = true)) {
                        Box(Modifier.weight(1f)) { PostContent(body.substring(quote)) }
                    } else {
                        AsyncImage(rememberScopedImageRequest(ImageDisplayOptions.source(block.image, repository.origin, proxy), "sticker"),
                            "Sticker trong bản nháp", Modifier.size(80.dp))
                    }
                    TextButton(enabled = enabled, onClick = { change(body.removeRange(quote)) }) { Text("Bỏ ảnh") }
                }
                continue
            }
    }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf("b" to "Đậm", "i" to "Nghiêng", "quote" to if (reply) "Trích đoạn" else "Trích dẫn", "spoiler" to "Ẩn").forEach { (tag, label) ->
            TextButton(enabled = enabled, onClick = { insert("[$tag]", "[/$tag]") }) { Text(label) }
        }
    }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (enabled) StickerPicker { insert(it, "") }
        if (reply || source || blocks.isNotEmpty()) TextButton(onClick = { source = !source }) {
            Text(if (source) "Hiện bản xem trước" else "Sửa BBCode")
        }
        TextButton(onClick = { preview = !preview }) { Text(if (preview) "Ẩn xem trước" else "Xem trước") }
    }
    if (preview) PostContent(body)
}
