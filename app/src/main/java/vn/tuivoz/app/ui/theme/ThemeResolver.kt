package vn.tuivoz.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance

internal data class ResolvedTheme(val palette: ForumPalette, val dark: Boolean)

internal fun isAppearanceDark(appearance: String, systemDark: Boolean): Boolean = when (appearance) {
    "light" -> false
    "dark", "amoled" -> true
    else -> systemDark
}

internal fun resolveTheme(
    appearance: String,
    color: String,
    systemDark: Boolean,
    dynamicScheme: ColorScheme? = null
): ResolvedTheme {
    val dark = isAppearanceDark(appearance, systemDark)
    val base = when {
        appearance == "amoled" -> amoledPalette
        dark -> darkPalette
        else -> lightPalette
    }
    return when {
        color == "catppuccin_mocha" &&
            (appearance == "dark" || appearance == "amoled" || (appearance == "system" && systemDark)) ->
            ResolvedTheme(mochaPalette, true)
        color == "material_you" && dynamicScheme != null ->
            ResolvedTheme(materialYouPalette(base, dynamicScheme, dark), dark)
        else -> ResolvedTheme(base, dark)
    }
}

internal fun materialYouPalette(base: ForumPalette, dynamic: ColorScheme, dark: Boolean): ForumPalette {
    val backgrounds = listOf(base.canvas, base.content, base.quote)
    fun contrastAdjusted(color: Color): Color {
        if (backgrounds.all { contrastRatio(color, it) >= 4.5 }) return color
        val start = color
        var low = 0f
        var high = 1f
        repeat(24) {
            val amount = (low + high) / 2f
            val candidate = lerp(start, base.text, amount)
            if (backgrounds.all { contrastRatio(candidate, it) >= 4.5 }) high = amount else low = amount
        }
        val adjusted = lerp(start, base.text, high)
        return if (backgrounds.any { contrastRatio(adjusted, it) < 4.5 }) base.text else adjusted
    }
    val accent = contrastAdjusted(dynamic.primary)
    val compose = contrastAdjusted(dynamic.tertiary)

    val onAccent = dynamic.onPrimary.takeIf { contrastRatio(it, accent) >= 4.5 }
        ?: listOf(Color.Black, Color.White).maxBy { contrastRatio(it, accent) }
    var selectedContainer = base.content
    var alpha = .24f
    while (true) {
        val candidate = accent.copy(alpha = alpha).compositeOver(base.content)
        if (contrastRatio(base.text, candidate) >= 4.5 &&
            contrastRatio(base.secondaryText, candidate) >= 4.5 &&
            contrastRatio(accent, candidate) >= 4.5) {
            selectedContainer = candidate
            break
        }
        if (alpha == .001f) break
        alpha = (alpha * .8f).coerceAtLeast(.001f)
    }

    return base.copy(
        link = accent,
        onLink = onAccent,
        accent = accent,
        selected = selectedContainer,
        selectedContainer = selectedContainer,
        onSelected = onAccent,
        compose = compose,
        threadTitle = if (dark) base.text else accent
    )
}

internal fun contrastRatio(first: Color, second: Color): Double {
    val l1 = first.luminance().toDouble()
    val l2 = second.luminance().toDouble()
    return (maxOf(l1, l2) + .05) / (minOf(l1, l2) + .05)
}
