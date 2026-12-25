package vn.tuivoz.app.ui.theme

import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** WCAG contrast checks for the Catppuccin Mocha semantic roles and shared palettes. */
class ThemeContrastTest {
    @Test fun fallbackLettersUseTheHigherContrastForeground() {
        for (fill in listOf(Color(0xFF5F70B8), Color(0xFF5F5FB8), Color.Yellow, Color.Blue)) {
            val fg = vn.tuivoz.app.ui.components.reactionForeground(fill)
            assertEquals(listOf(Color.Black, Color.White).maxBy { contrast(it, fill) }, fg)
            assertRatio("fallback letter", fg, fill, 4.5)
        }
    }

    @Test fun selectedTitlesAndLinksStayReadable() {
        for (base in listOf(lightPalette, darkPalette, amoledPalette, mochaPalette)) {
            val dark = base != lightPalette
            val variants = listOf(base) + listOf(0xFF686868, 0xFF223344, 0xFFCCDDEE).map {
                materialYouPalette(base, lightColorScheme(primary = Color(it)), dark)
            }
            for (palette in variants) {
                assertEquals(palette.selected, palette.selectedContainer)
                for (fg in listOf(palette.text, palette.secondaryText, palette.link, palette.threadTitle, palette.accent)) {
                    assertRatio("$fg on selection", fg, palette.selectedContainer, 4.5)
                }
            }
        }
    }

    private fun luminance(color: androidx.compose.ui.graphics.Color): Double {
        fun channel(value: Float): Double {
            val c = value.toDouble()
            return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(color.red) + 0.7152 * channel(color.green) + 0.0722 * channel(color.blue)
    }

    private fun contrast(a: androidx.compose.ui.graphics.Color, b: androidx.compose.ui.graphics.Color): Double {
        val l1 = luminance(a)
        val l2 = luminance(b)
        return (max(l1, l2) + 0.05) / (min(l1, l2) + 0.05)
    }

    private fun assertRatio(pair: String, fg: androidx.compose.ui.graphics.Color, bg: androidx.compose.ui.graphics.Color, minimum: Double) {
        val ratio = contrast(fg, bg)
        assertTrue("$pair contrast $ratio < $minimum", ratio >= minimum)
    }

    @Test fun forumHomeTextControlsAndNavigationCuesMeetContrastTargets() {
        for ((base, dark) in listOf(lightPalette to false, darkPalette to true, amoledPalette to true, mochaPalette to true)) {
            fun check(p: ForumPalette) {
                val scheme = p.materialColors(if (dark) lightPalette else darkPalette, dark)
                for (surface in listOf(p.canvas, p.content, p.quote)) {
                    assertRatio("text/surface", p.text, surface, 4.5)
                    assertRatio("secondaryText/surface", p.secondaryText, surface, 4.5)
                }
                assertRatio("threadTitle/content", p.threadTitle, p.content, 4.5)
                assertRatio("primary/canvas", scheme.primary, p.canvas, 4.5)
                assertRatio("pinned/canvas", p.pinned, p.canvas, 3.0)
                assertRatio("pinned/content", p.pinned, p.content, 3.0)
                assertRatio("link/quote", p.link, p.quote, 3.0)
                assertRatio("outline/canvas", scheme.outline, p.canvas, 3.0)
                // The same pair is used for the forum glyph and the Bài mới label.
                assertRatio("onSecondaryContainer/secondaryContainer", scheme.onSecondaryContainer, scheme.secondaryContainer, 4.5)
            }
            check(base)
            if (base != mochaPalette) {
                val dynamic = if (dark) darkColorScheme(primary = Color(0xFF223344))
                    else lightColorScheme(primary = Color(0xFFCCDDEE))
                check(materialYouPalette(base, dynamic, dark))
            }
        }
    }

    @Test fun floatingSkipUsesContrastingThemeColors() {
        for ((base, dark) in listOf(lightPalette to false, darkPalette to true, amoledPalette to true, mochaPalette to true)) {
            val inverse = if (dark) lightPalette else darkPalette
            fun check(palette: ForumPalette) {
                val scheme = palette.materialColors(inverse, dark)
                assertEquals(palette.compose, scheme.tertiary)
                assertRatio("skip icon", scheme.onTertiary, scheme.tertiary, 4.5)
                for (surface in listOf(scheme.background, scheme.surface, scheme.surfaceVariant)) {
                    assertRatio("skip fill", scheme.tertiary, surface, 3.0)
                }
            }
            check(base)
            if (base == mochaPalette) continue
            val dynamic = if (dark) darkColorScheme(tertiary = Color(0xFF124043))
                else lightColorScheme(tertiary = Color(0xFFAADDFF))
            val adjusted = materialYouPalette(base, dynamic, dark)
            assertTrue(adjusted.compose != base.compose)
            check(adjusted)
        }
    }

    @Test fun mochaUsesDistinctCatppuccinSemanticRoles() {
        val p = mochaPalette
        assertTrue(p.accent != p.link)
        assertTrue(p.accent != p.compose)
        assertTrue(p.selectedContainer != p.content)
        assertTrue(p.quote != p.content && p.quote != p.canvas)
        assertTrue(p.error != p.accent && p.positive != p.accent && p.unread != p.accent)
        assertTrue(p.warning == p.pinned)
    }

    @Test fun unreadSurfaceAndContrastMeetWcagAcrossThemes() {
        for ((base, dark) in listOf(lightPalette to false, darkPalette to true, amoledPalette to true, mochaPalette to true)) {
            val variants = listOf(base) + listOf(0xFF686868, 0xFF223344, 0xFFCCDDEE).map {
                materialYouPalette(base, if (dark) darkColorScheme(primary = Color(it)) else lightColorScheme(primary = Color(it)), dark)
            }
            for (palette in variants) {
                val surface = palette.unreadSurface()
                assertTrue("unreadSurface differs from content", surface != palette.content)
                assertRatio("unread/content", palette.unread, palette.content, 4.5)
                assertRatio("unread/unreadSurface", palette.unread, surface, 4.5)
                assertRatio("text/unreadSurface", palette.text, surface, 4.5)
                assertRatio("secondaryText/unreadSurface", palette.secondaryText, surface, 4.5)
                assertRatio("onUnread/unread", palette.onUnread(), palette.unread, 4.5)
            }
        }
    }

    @Test fun mochaSemanticContrastMeetsWcag() {
        val p = mochaPalette
        // Normal text and secondary text.
        assertRatio("text/content", p.text, p.content, 4.5)
        assertRatio("text/canvas", p.text, p.canvas, 4.5)
        assertRatio("text/quote", p.text, p.quote, 4.5)
        assertRatio("text/selectedContainer", p.text, p.selectedContainer, 4.5)
        assertRatio("secondary/content", p.secondaryText, p.content, 4.5)
        assertRatio("secondary/canvas", p.secondaryText, p.canvas, 4.5)
        assertRatio("secondary/quote", p.secondaryText, p.quote, 4.5)
        assertRatio("secondary/selectedContainer", p.secondaryText, p.selectedContainer, 4.5)
        // Links, active/selected fills, and bright action fills use dark Crust content.
        assertRatio("link/content", p.link, p.content, 4.5)
        assertRatio("onLink/link", p.onLink, p.link, 4.5)
        assertRatio("onSelected/accent", p.onSelected, p.accent, 4.5)
        assertRatio("text/selected", p.text, p.selected, 4.5)
        assertRatio("onBright/accent", p.onBright, p.accent, 4.5)
        assertRatio("onBright/compose", p.onBright, p.compose, 4.5)
        assertRatio("onBright/pinned", p.onBright, p.pinned, 4.5)
        assertRatio("onBright/positive", p.onBright, p.positive, 4.5)
        assertRatio("onBright/error", p.onBright, p.error, 4.5)
        assertRatio("onHeader/header", p.onHeader, p.header, 4.5)
        assertRatio("onSection/section", p.onSection, p.section, 4.5)
        // Meaningful controls/icons and boundaries need 3:1.
        assertRatio("outline/content", p.outline, p.content, 3.0)
        assertRatio("accent/canvas", p.accent, p.canvas, 3.0)
        // Prefix foregrounds stay legible on their tinted backgrounds.
        for (id in listOf(4L, 5L, 6L, 7L, 8L, 9L, 10L, 11L, 12L, 13L, 14L, 15L, 16L, 17L, 18L, 19L, 20L, 21L, 22L)) {
            val prefix = p.prefix(id)
            assertRatio("prefix $id", prefix.foreground, prefix.background, 4.5)
        }
    }

    @Test fun lightAndDarkThemesRemainLegible() {
        for (p in listOf(lightPalette, darkPalette)) {
            assertRatio("text/content", p.text, p.content, 4.5)
            assertRatio("text/canvas", p.text, p.canvas, 4.5)
            assertRatio("secondary/content", p.secondaryText, p.content, 4.5)
            assertRatio("secondary/quote", p.secondaryText, p.quote, 4.5)
            assertRatio("secondary/selectedContainer", p.secondaryText, p.selectedContainer, 4.5)
            assertRatio("onSelected/accent", p.onSelected, p.accent, 4.5)
            assertRatio("link/content", p.link, p.content, 4.5)
            assertRatio("onLink/link", p.onLink, p.link, 4.5)
            assertRatio("onHeader/header", p.onHeader, p.header, 4.5)
            assertRatio("onSection/section", p.onSection, p.section, 4.5)
        }
    }
    @Test fun amoledAndMaterialYouPalettesKeepTextAndSurfaceContrast() {
        for (p in listOf(amoledPalette, materialYouPalette(amoledPalette,
            darkColorScheme(primary = Color(0xFF222222), onPrimary = Color.White), true))) {
            assertEquals(Color.Black, p.header)
            assertEquals(Color.Black, p.section)
            assertEquals(Color.Black, p.canvas)
            assertEquals(Color.Black, p.content)
            for (surface in listOf(p.canvas, p.content, p.quote, p.selectedContainer)) {
                assertRatio("text/surface", p.text, surface, 4.5)
                assertRatio("secondary/surface", p.secondaryText, surface, 4.5)
            }
            assertRatio("link/content", p.link, p.content, 4.5)
            assertRatio("accent/content", p.accent, p.content, 4.5)
            assertRatio("onLink/link", p.onLink, p.link, 4.5)
            assertRatio("onSelected/accent", p.onSelected, p.accent, 4.5)
        }
        for ((p, dark) in listOf(lightPalette to false, darkPalette to true, amoledPalette to true)) {
            val scheme = materialYouPalette(p, if (dark) darkColorScheme(primary = Color(0xFF808080)) else lightColorScheme(primary = Color(0xFF808080)), dark)
                .materialColors(if (dark) lightPalette else darkPalette, dark)
            assertRatio("Material primary", scheme.onPrimary, scheme.primary, 4.5)
            assertRatio("Material secondary container", scheme.onSecondaryContainer, scheme.secondaryContainer, 4.5)
        }
    }
}
