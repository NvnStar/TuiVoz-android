package vn.tuivoz.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import vn.tuivoz.app.ui.theme.LocalForumPalette

private const val PrefixKey = "thread-prefix"
private val BadgeShape = RoundedCornerShape(5.dp)

/** The alt text keeps selection, copying and accessibility in the same layout as the title. */
private fun inlineThreadTitle(text: String, label: String) = buildAnnotatedString {
    val bracketed = "[$label]"
    val duplicate = text.startsWith(bracketed, ignoreCase = true)
    appendInlineContent(PrefixKey, if (duplicate) text.take(bracketed.length) else bracketed)
    val rest = if (duplicate) text.drop(bracketed.length) else text
    if (rest.isNotEmpty() && !rest.first().isWhitespace()) append(' ')
    append(rest)
}

@Composable
internal fun ThreadTitle(
    title: String, prefix: String?, prefixId: Long?, style: TextStyle,
    modifier: Modifier = Modifier, color: Color = Color.Unspecified,
    fontWeight: FontWeight? = null, maxLines: Int = Int.MAX_VALUE
) {
    val titleText = title.ifBlank { "Chủ đề không có tiêu đề" }
    val overflow = if (maxLines == Int.MAX_VALUE) TextOverflow.Clip else TextOverflow.Ellipsis
    val label = prefix?.trim()?.removeSurrounding("[", "]")?.trim()
    if (label.isNullOrEmpty()) {
        Text(titleText, modifier, color = color, style = style, fontWeight = fontWeight,
            maxLines = maxLines, overflow = overflow)
        return
    }

    val formatted = remember(titleText, label) { inlineThreadTitle(titleText, label) }
    val colors = LocalForumPalette.current.prefix(prefixId)
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer(cacheSize = 1)
    val badgeStyle = style.copy(color = colors.foreground, fontWeight = FontWeight.Medium,
        fontSize = style.fontSize * .82f, lineHeight = TextUnit.Unspecified)
    BoxWithConstraints(modifier) {
        val width = constraints.maxWidth
        val inline = remember(label, badgeStyle, colors, width, measurer, density) {
            // Measure just the label. Even a custom, oversized prefix must fit the text column.
            val padding = with(density) { 6.dp.roundToPx() }
            val text = measurer.measure(label, badgeStyle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                constraints = Constraints(maxWidth = (width - 2 * padding).coerceAtLeast(0)))
            val slot = with(density) {
                Placeholder((text.size.width + 2 * padding).coerceAtMost(width).toSp(),
                    (text.size.height + 4.dp.roundToPx()).toSp(), PlaceholderVerticalAlign.TextCenter)
            }
            mapOf(PrefixKey to InlineTextContent(slot) {
                // Paint the measured glyphs once; a second Text would create a second selection target.
                Canvas(Modifier.fillMaxSize().background(colors.background, BadgeShape)
                    .border(1.dp, colors.border, BadgeShape)) {
                    drawText(text, topLeft = Offset((size.width - text.size.width) / 2, (size.height - text.size.height) / 2))
                }
            })
        }
        Text(formatted, color = color, style = style, fontWeight = fontWeight, inlineContent = inline,
            maxLines = maxLines, overflow = overflow)
    }
}
