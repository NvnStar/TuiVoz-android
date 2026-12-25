package vn.tuivoz.app.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeResolverTest {
    @Test fun resolvesAppearanceAndCatppuccinOnlyForExplicitDark() {
        assertEquals(ResolvedTheme(lightPalette, false), resolveTheme("system", "voz", false))
        assertEquals(ResolvedTheme(mochaPalette, true), resolveTheme("system", "catppuccin_mocha", true))
        assertEquals(ResolvedTheme(lightPalette, false), resolveTheme("system", "catppuccin_mocha", false))
        assertEquals(ResolvedTheme(lightPalette, false), resolveTheme("light", "voz", true))
        assertEquals(ResolvedTheme(darkPalette, true), resolveTheme("dark", "voz", false))
        assertEquals(ResolvedTheme(mochaPalette, true), resolveTheme("dark", "catppuccin_mocha", false))
        assertEquals(ResolvedTheme(mochaPalette, true), resolveTheme("amoled", "catppuccin_mocha", false))
        assertEquals(ResolvedTheme(lightPalette, false), resolveTheme("system", "catppuccin_mocha", false))
        assertEquals(ResolvedTheme(darkPalette, true), resolveTheme("dark", "material_you", true))
    }

    @Test fun amoledKeepsBlackPrimarySurfacesAndReadableDistinctQuote() {
        assertEquals(Color.Black, amoledPalette.header)
        assertEquals(Color.Black, amoledPalette.section)
        assertEquals(Color.Black, amoledPalette.canvas)
        assertEquals(Color.Black, amoledPalette.content)
        assertNotEquals(amoledPalette.content, amoledPalette.quote)
        assertTrue(contrastRatio(amoledPalette.text, amoledPalette.quote) >= 4.5)
        assertTrue(contrastRatio(amoledPalette.secondaryText, amoledPalette.quote) >= 4.5)
        assertEquals(darkPalette.prefix(12), amoledPalette.prefix(12))
    }

    @Test fun materialYouOverlaysSafeAccentAndPreservesAppearanceRoles() {
        for ((base, scheme, dark) in listOf(
            Triple(lightPalette, lightColorScheme(primary = Color(0xFF777777), onPrimary = Color.White), false),
            Triple(darkPalette, darkColorScheme(primary = Color(0xFF444444), onPrimary = Color.Black), true),
            Triple(amoledPalette, darkColorScheme(primary = Color(0xFF101010), onPrimary = Color.White), true)
        )) {
            val result = materialYouPalette(base, scheme, dark)
            val unsafe = if (dark) Color(0xFF243255) else Color(0xFFFAF0FF)
            val adjusted = materialYouPalette(base, scheme.copy(tertiary = unsafe), dark)
            assertNotEquals(unsafe, adjusted.compose)
            assertEquals(materialYouPalette(base, scheme.copy(primary = unsafe), dark).accent, adjusted.compose)
            for (surface in listOf(base.canvas, base.content, base.quote)) {
                assertTrue(contrastRatio(result.link, surface) >= 4.5)
                assertTrue(contrastRatio(adjusted.compose, surface) >= 4.5)
            }
            assertTrue(contrastRatio(result.onLink, result.link) >= 4.5)
            assertTrue(contrastRatio(result.onSelected, result.accent) >= 4.5)
            assertTrue(contrastRatio(base.text, result.selectedContainer) >= 4.5)
            assertTrue(contrastRatio(base.secondaryText, result.selectedContainer) >= 4.5)
            assertEquals(base.header, result.header)
            assertEquals(base.canvas, result.canvas)
            assertEquals(base.content, result.content)
            assertEquals(base.quote, result.quote)
            assertEquals(base.text, result.text)
            assertEquals(base.error, result.error)
            assertNotEquals(base.compose, result.compose)
            assertEquals(scheme.tertiary, result.compose)
            assertEquals(base.prefix(12), result.prefix(12))
            assertEquals(if (dark) base.text else result.link, result.threadTitle)
        }
        val amoled = materialYouPalette(amoledPalette, darkColorScheme(primary = Color(0xFF121212)), true)
        assertEquals(Color.Black, amoled.canvas)
        assertEquals(Color.Black, amoled.content)
        assertNotEquals(Color.Black, amoled.quote)
    }
}
