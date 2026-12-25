/** Semantic VOZ palettes shared by the app and Material components. */
package vn.tuivoz.app.ui.theme

import androidx.activity.compose.LocalActivity
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import vn.tuivoz.app.data.preferences.DisplayPreferences

val LocalDisplayPreferences = staticCompositionLocalOf { DisplayPreferences() }

@Immutable
data class PrefixColors(
    val foreground: Color,
    val background: Color,
    val border: Color = Color.Black.copy(alpha = .2f).compositeOver(background)
)

@Immutable
data class ForumPalette(
    val header: Color,
    val onHeader: Color,
    val section: Color,
    val onSection: Color,
    val canvas: Color,
    val content: Color,
    val quote: Color,
    val text: Color,
    val secondaryText: Color,
    val link: Color,
    val onLink: Color,
    val accent: Color,
    val selected: Color,
    val selectedContainer: Color,
    val onSelected: Color,
    val outline: Color,
    val divider: Color,
    val error: Color,
    val positive: Color = accent,
    val warning: Color = accent,
    val unread: Color = accent,
    val pinned: Color = accent,
    val info: Color = link,
    val compose: Color = accent,
    val onBright: Color = onSelected,
    val threadTitle: Color = text,
    private val prefixColors: Map<Long, PrefixColors> = lightPrefixes
) {
    fun prefix(id: Long?): PrefixColors = prefixColors[id] ?: prefixColors.getValue(18L)
}

private fun rgb(value: Int) = Color(value or 0xFF000000.toInt())

// Catppuccin Mocha source colors.
internal val MochaCrust = rgb(0x11111B)
internal val MochaMantle = rgb(0x181825)
internal val MochaBase = rgb(0x1E1E2E)
internal val MochaSurface0 = rgb(0x313244)
internal val MochaSurface1 = rgb(0x45475A)
internal val MochaOverlay0 = rgb(0x6C7086)
internal val MochaText = rgb(0xCDD6F4)
internal val MochaSubtext0 = rgb(0xBAC2DE)
internal val MochaMauve = rgb(0xCBA6F7)
internal val MochaBlue = rgb(0x89B4FA)
internal val MochaPeach = rgb(0xFAB387)
internal val MochaPink = rgb(0xF5C2E7)
internal val MochaYellow = rgb(0xF9E2AF)
internal val MochaGreen = rgb(0xA6E3A1)
internal val MochaRed = rgb(0xF38BA8)
internal val MochaTeal = rgb(0x94E2D5)

private val lightLink = rgb(0x23497B)

private fun prefixes(
    green: PrefixColors, red: PrefixColors, blue: PrefixColors, orange: PrefixColors,
    primary: PrefixColors, accent: PrefixColors, gray: PrefixColors, olive: PrefixColors
): Map<Long, PrefixColors> = buildMap {
    for (id in listOf(4L, 8L, 15L, 21L)) put(id, green)
    for (id in listOf(5L, 9L, 14L, 20L)) put(id, red)
    for (id in listOf(6L, 10L, 17L, 22L)) put(id, blue)
    for (id in listOf(7L, 11L, 16L)) put(id, orange)
    put(12L, primary)
    put(13L, accent)
    put(18L, gray)
    put(19L, olive)
}

private val lightPrefixes = prefixes(
    PrefixColors(Color.White, rgb(0x008000)), PrefixColors(Color.White, rgb(0xE00000)),
    PrefixColors(Color.White, rgb(0x4169E1)), PrefixColors(Color.Black, rgb(0xFFCC00)),
    PrefixColors(lightLink, rgb(0xDFE7F6)), PrefixColors(rgb(0x8A3D00), rgb(0xFFE0CC)),
    PrefixColors(Color.White, rgb(0x757575)), PrefixColors(Color.White, rgb(0x666600))
)

// Precompose both tints so selected and filter-highlighted rows keep the same contrast.
private fun tintedPrefix(text: Color, base: Color) = PrefixColors(
    text, text.copy(alpha = .15f).compositeOver(base), text.copy(alpha = .45f).compositeOver(base)
)

private val darkContent = rgb(0x202324)
private fun darkPrefix(value: Int) = tintedPrefix(rgb(value), darkContent)
private val darkPrefixes = prefixes(
    darkPrefix(0x8BD39A), darkPrefix(0xFF9D9D), darkPrefix(0x96BFFD), darkPrefix(0xFFCC55),
    darkPrefix(0x8AB4F8), darkPrefix(0xFFAE78), darkPrefix(0xB9C2CE), darkPrefix(0xCBDB87)
)

private fun mochaPrefix(text: Color) = tintedPrefix(text, MochaBase)

private val mochaPrefixes = prefixes(
    mochaPrefix(MochaGreen), mochaPrefix(MochaRed), mochaPrefix(MochaBlue), mochaPrefix(MochaPeach),
    mochaPrefix(MochaBlue), mochaPrefix(MochaPeach), mochaPrefix(MochaSubtext0), mochaPrefix(MochaYellow)
) + (16L to mochaPrefix(MochaPink)) // Thắc mắc stays distinct from TuiVoz/Tin tức.

internal val lightPalette = ForumPalette(
    header = rgb(0x363D45), onHeader = Color.White,
    section = rgb(0x303740), onSection = Color.White,
    canvas = rgb(0xF4F5F5), content = Color.White, quote = rgb(0xEAEAEB),
    text = rgb(0x202122), secondaryText = rgb(0x525A63),
    link = lightLink, onLink = Color.White,
    accent = rgb(0x6A4A8C), selected = rgb(0xE9E1F5), selectedContainer = rgb(0xE9E1F5),
    onSelected = Color.White, outline = rgb(0x697685), divider = rgb(0xD5D8DB),
    error = rgb(0xB3261E),
    positive = rgb(0x176B2C), warning = rgb(0x7A5A00), unread = rgb(0xA3245C),
    pinned = rgb(0x7A5A00), info = rgb(0x0F6B6B), compose = rgb(0x9A3412),
    onBright = rgb(0x1B1B1F), threadTitle = lightLink
)

internal val darkPalette = ForumPalette(
    header = rgb(0x181A1B), onHeader = rgb(0xF2F4F8),
    section = rgb(0x2A3038), onSection = rgb(0xF2F4F8),
    canvas = rgb(0x181A1B), content = darkContent, quote = rgb(0x2A3038),
    text = rgb(0xF2F4F8), secondaryText = rgb(0xB9C2CE),
    link = rgb(0x96BFFD), onLink = rgb(0x102138),
    accent = rgb(0xCFB0FF), selected = rgb(0x3B3152), selectedContainer = rgb(0x3B3152),
    onSelected = rgb(0x181825), outline = rgb(0x939EAC), divider = rgb(0x3A4046),
    error = rgb(0xFFB4AB),
    positive = rgb(0x8BD39A), warning = rgb(0xF9E2AF), unread = rgb(0xF5C2E7),
    pinned = rgb(0xF9E2AF), info = rgb(0x94E2D5), compose = rgb(0xFFAE78),
    onBright = rgb(0x181825), prefixColors = darkPrefixes
)

internal val amoledPalette = darkPalette.copy(
    header = Color.Black,
    section = Color.Black,
    canvas = Color.Black,
    content = Color.Black,
    quote = rgb(0x101010),
    divider = rgb(0x2A2A2A)
)
internal val mochaPalette = ForumPalette(
    header = MochaCrust, onHeader = MochaText,
    section = MochaMantle, onSection = MochaText,
    canvas = MochaCrust, content = MochaBase, quote = MochaSurface0,
    text = MochaText, secondaryText = MochaSubtext0,
    link = MochaBlue, onLink = MochaCrust,
    accent = MochaMauve,
    selected = MochaMauve.copy(alpha = .24f).compositeOver(MochaBase),
    selectedContainer = MochaMauve.copy(alpha = .24f).compositeOver(MochaBase),
    onSelected = MochaCrust, outline = MochaOverlay0, divider = MochaSurface1,
    error = MochaRed,
    positive = MochaGreen, warning = MochaYellow, unread = MochaPink,
    pinned = MochaYellow, info = MochaTeal, compose = MochaPeach,
    onBright = MochaCrust, prefixColors = mochaPrefixes
)

val LocalForumPalette = staticCompositionLocalOf { lightPalette }

internal fun ForumPalette.unreadSurface(): Color = lerp(content, unread, .14f)

internal fun ForumPalette.onUnread(): Color = listOf(Color.Black, Color.White).maxBy { contrastRatio(it, unread) }

internal fun ForumPalette.materialColors(inverse: ForumPalette, dark: Boolean): ColorScheme {
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = link, onPrimary = onLink,
        primaryContainer = selectedContainer, onPrimaryContainer = text,
        inversePrimary = inverse.link,
        secondary = accent, onSecondary = onSelected,
        secondaryContainer = selectedContainer, onSecondaryContainer = text,
        tertiary = compose, onTertiary = listOf(Color.Black, Color.White).maxBy { contrastRatio(it, compose) },
        tertiaryContainer = lerp(content, compose, .18f), onTertiaryContainer = text,
        background = canvas, onBackground = text, surface = content, onSurface = text,
        surfaceVariant = quote, onSurfaceVariant = secondaryText, surfaceTint = accent,
        inverseSurface = inverse.content, inverseOnSurface = inverse.text,
        error = error, onError = if (error.luminance() > .35f) rgb(0x181825) else Color.White,
        errorContainer = lerp(content, error, .18f), onErrorContainer = text,
        outline = outline, outlineVariant = divider,
        surfaceBright = content, surfaceDim = quote, surfaceContainerLowest = canvas,
        surfaceContainerLow = content, surfaceContainer = lerp(content, quote, .5f),
        surfaceContainerHigh = quote, surfaceContainerHighest = quote, scrim = Color.Black
    )
}

@Composable
fun TuiVozTheme(
    preferences: DisplayPreferences = DisplayPreferences(),
    preferencesReady: Boolean = true,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val systemDark = isSystemInDarkTheme()
    val dynamicScheme = if (preferences.color == "material_you" && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        dynamicSchemeForAppearance(context, isAppearanceDark(preferences.appearance, systemDark))
    } else null
    val resolved = remember(preferences.appearance, preferences.color, systemDark, dynamicScheme) {
        resolveTheme(preferences.appearance, preferences.color, systemDark, dynamicScheme)
    }
    val palette = resolved.palette
    val colors = remember(palette, resolved.dark) {
        palette.materialColors(if (resolved.dark) lightPalette else darkPalette, resolved.dark)
    }
    val typography = remember(preferences.font, preferences.uiSize) {
        val family = when (preferences.font) {
            "serif" -> FontFamily.Serif
            "monospace" -> FontFamily.Monospace
            else -> FontFamily.Default
        }
        val scale = preferences.uiSize / 100f
        fun TextStyle.scaled() = copy(
            fontFamily = family,
            fontSize = fontSize * scale,
            lineHeight = lineHeight * scale
        )
        fun TextStyle.at(size: Float, line: Float) = copy(
            fontFamily = family, fontSize = size.sp * scale, lineHeight = line.sp * scale
        )
        with(Typography()) {
            Typography(
                displayLarge.scaled(), displayMedium.scaled(), displaySmall.scaled(),
                headlineLarge.scaled(),
                headlineMedium.scaled().at(26f, 32f),
                headlineSmall.scaled().at(22f, 28f),
                titleLarge.scaled().at(20f, 26f),
                titleMedium.scaled().at(16f, 22f),
                titleSmall.scaled().at(14f, 20f),
                bodyLarge.scaled().at(16f, 24f),
                bodyMedium.scaled().at(14f, 20f),
                bodySmall.scaled().at(13f, 18f),
                labelLarge.scaled().at(14f, 20f),
                labelMedium.scaled().at(12f, 16f),
                labelSmall.scaled()
            )
        }
    }
    val motion = rememberForumMotion(preferences.motion.takeIf { preferencesReady })
    CompositionLocalProvider(
        LocalDisplayPreferences provides preferences, LocalForumPalette provides palette, LocalForumMotion provides motion
    ) {
        MaterialTheme(colorScheme = colors, typography = typography, content = content)
    }
}

@RequiresApi(Build.VERSION_CODES.S)
private fun dynamicSchemeForAppearance(context: android.content.Context, dark: Boolean): ColorScheme =
    if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)

/**
 * Reading prose and the settings sample share 16/24 sp at 100%, scaled by
 * [DisplayPreferences.postSize] independently from the app UI scale.
 */
@Composable
fun forumProseStyle(): TextStyle {
    val postScale = LocalDisplayPreferences.current.postSize.coerceIn(80, 200) / 100f
    return MaterialTheme.typography.bodyLarge.copy(
        fontSize = (16f * postScale).sp,
        lineHeight = (24f * postScale).sp
    )
}

@Composable
internal fun ForumSystemBarIcons(statusBackground: Color, navigationBackground: Color) {
    val view = LocalView.current
    val window = LocalActivity.current?.window ?: return
    SideEffect {
        val controller = WindowCompat.getInsetsController(window, view)
        controller.isAppearanceLightStatusBars = statusBackground.luminance() > .179f
        controller.isAppearanceLightNavigationBars = navigationBackground.luminance() > .179f
    }
}
