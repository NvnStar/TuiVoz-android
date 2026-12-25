/** Preference defaults, font fallback, bounded backup import and round-trip checks. */
package vn.tuivoz.app.data.preferences

import org.junit.Assert.*
import org.junit.Test
import vn.tuivoz.app.data.stickers.StickerAlbum
import vn.tuivoz.app.data.stickers.StickerState

class PreferencesStoreTest {
    @Test fun alertMarksDefaultOnAndRoundTripIndependentlyOfReadingSignals() {
        assertTrue(DisplayPreferences().autoMarkAlertsRead)
        assertTrue(PreferencesCodec.decode("""{"version":1,"settings":{"readingSignals":false}}""").settings.autoMarkAlertsRead)
        assertFalse(PreferencesCodec.decode("""{"version":1,"settings":{"autoMarkAlertsRead":false}}""").settings.autoMarkAlertsRead)
        for (enabled in listOf(false, true)) {
            val backup = PrivateBackup(settings = DisplayPreferences(autoMarkAlertsRead = enabled, readingSignals = !enabled))
            assertEquals(backup, PreferencesCodec.decode(PreferencesCodec.encode(backup)))
        }
    }

    @Test fun fullscreenDefaultsApplyToNewAndLegacySettings() {
        val legacy = PreferencesCodec.decode("""{"version":1,"settings":{"theme":"dark"}}""")
        assertTrue(DisplayPreferences().hideStatusBar)
        assertTrue(DisplayPreferences().autoHideTopBar)
        assertTrue(legacy.settings.hideStatusBar)
        assertTrue(legacy.settings.autoHideTopBar)
        assertEquals("dark", legacy.settings.appearance)
        assertEquals("voz", legacy.settings.color)
    }

    @Test fun fullscreenSwitchesRoundTripIndependently() {
        for (hideStatusBar in listOf(false, true)) {
            for (autoHideTopBar in listOf(false, true)) {
                val settings = DisplayPreferences(hideStatusBar = hideStatusBar, autoHideTopBar = autoHideTopBar)
                val backup = PrivateBackup(settings = settings)
                assertEquals(backup, PreferencesCodec.decode(PreferencesCodec.encode(backup)))
            }
        }
    }

    @Test fun defaultsAndUnknownFontsUseSystem() {
        val value = PreferencesCodec.decode("""{"settings":{"font":"browser-only"}}""")
        assertEquals("system", value.settings.font)
        assertEquals(100, value.settings.postSize)
        assertEquals("manual", value.settings.infiniteScroll)
    }
    @Test fun motionDefaultsForLegacyNativeBackups() {
        assertEquals("standard", DisplayPreferences().motion)
        val legacy = PreferencesCodec.decode("""{"app":"tuivoz-android","version":1,"settings":{}}""")
        assertEquals("standard", legacy.settings.motion)
    }
    @Test fun motionRoundTripsAndRejectsUnknownModes() {
        for (motion in listOf("standard", "minimal", "off")) {
            val saved = PrivateBackup(settings = DisplayPreferences(motion = motion))
            assertEquals(saved, PreferencesCodec.decode(PreferencesCodec.encode(saved)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            PreferencesCodec.decode("""{"settings":{"motion":"slow"}}""")
        }
    }
    @Test fun roundTripsValidatedBackup() {
        val value = PrivateBackup(settings = DisplayPreferences(appearance = "dark", color = "catppuccin_mocha", navShortcuts = listOf(Shortcut("Diễn đàn", "/f/1"))), stickers = StickerState(listOf(StickerAlbum("album", "Ảnh", listOf("https://images.test/1.png")))))
        assertEquals(value, PreferencesCodec.decode(PreferencesCodec.encode(value)))
    }
    @Test fun appearanceColorAndLegacyMochaRoundTrip() {
        for (appearance in listOf("system", "light", "dark", "amoled")) {
            for (color in listOf("voz", "material_you", "catppuccin_mocha")) {
                if (color == "catppuccin_mocha" && appearance == "light") continue
                val settings = DisplayPreferences(appearance = appearance, color = color)
                assertEquals(settings, PreferencesCodec.decode(PreferencesCodec.encode(PrivateBackup(settings = settings))).settings)
            }
        }
        val migrated = PreferencesCodec.decode("""{"settings":{"theme":"mocha"}}""").settings
        assertEquals("dark", migrated.appearance)
        assertEquals("catppuccin_mocha", migrated.color)
        assertTrue(PreferencesCodec.encode(PrivateBackup(settings = migrated)).contains("\"theme\":\"dark\""))
        assertTrue(PreferencesCodec.encode(PrivateBackup(settings = migrated)).contains("\"color\":\"catppuccin_mocha\""))
    }
    @Test fun rejectsUnknownAppearanceColorAndInvalidCatppuccinCombination() {
        listOf(
            """{"settings":{"theme":"sepia"}}""",
            """{"settings":{"color":"unknown"}}""",
            """{"settings":{"theme":"light","color":"catppuccin_mocha"}}"""
        ).forEach { text ->
            assertThrows(IllegalArgumentException::class.java) { PreferencesCodec.decode(text) }
        }
    }
    @Test fun rejectsVersionsUnsafeUrlsAndInvalidBounds() {
        listOf("""{"version":2}""", """{"settings":{"postSize":999}}""", """{"settings":{"navShortcuts":[{"name":"bad","path":"//evil.test"}]}}""", """{"stickers":{"recent":["javascript:alert(1)"]}}""").forEach { text ->
            assertThrows(IllegalArgumentException::class.java) { PreferencesCodec.decode(text) }
        }
    }
}
