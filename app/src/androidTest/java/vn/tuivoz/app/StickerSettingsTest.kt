package vn.tuivoz.app

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import vn.tuivoz.app.data.preferences.PreferencesCodec
import vn.tuivoz.app.data.preferences.BackupDocument
import vn.tuivoz.app.data.preferences.PreferencesStore
import vn.tuivoz.app.data.preferences.PrivateBackup
import vn.tuivoz.app.data.stickers.StickerRepository
import vn.tuivoz.app.data.filters.FilterCondition
import vn.tuivoz.app.data.filters.FilterContext
import vn.tuivoz.app.data.filters.FilterMatcher
import vn.tuivoz.app.data.filters.FilterRule

class StickerSettingsTest {
    @Test fun webDocumentSkipsLargePreviewsAndRetainsStickerLinks() {
        val url = "https://i.imgur.com/sticker.png"
        val document = """{"app":"voz-web","version":"1.2","theme":"catppuccin-mocha",
            "albums":[{"name":"Ảnh","images":[{"url":"$url","base64":"${"x".repeat(4_100_000)}"}]}],
            "recent":[{"url":"$url"}]}"""
        val backup = BackupDocument.read(document.byteInputStream())(PrivateBackup())
        assertEquals("dark", backup.settings.appearance)
        assertEquals("catppuccin_mocha", backup.settings.color)
        assertEquals(listOf(url), backup.stickers.albums.single().images)
        assertEquals(listOf(url), backup.stickers.recent)
        val encoded = PreferencesCodec.encode(backup)
        assertEquals(backup, BackupDocument.read(encoded.byteInputStream())(PrivateBackup()))
        assertTrue(runCatching { BackupDocument.read("{}".byteInputStream()) }.isFailure)
    }
    @Test fun webVersionsNormalizeOnlyCustomJoinsAndPreserveMixedConditionBehavior() {
        val mixed = FilterRule(id = "mixed", join = "legacy", conditions = listOf(
            FilterCondition("username", value = "member"),
            FilterCondition("post_text", value = "missing", or = true),
            FilterCondition("reaction_score", "gte", "100")
        ))
        val all = mixed.copy(id = "all", join = "all")
        val any = mixed.copy(id = "any", join = "any")
        val rules = listOf(mixed, all, any)
        val webRules = JsonArray(rules.mapIndexed { index, rule ->
            val value = Json.encodeToJsonElement(FilterRule.serializer(), rule).jsonObject
            if (index == 0) JsonObject(value + ("join" to JsonPrimitive("custom"))) else value
        })
        listOf(JsonPrimitive(1), JsonPrimitive("1.2")).forEach { version ->
            val document = buildJsonObject {
                put("app", "voz-web")
                put("version", version)
                put("theme", "dark")
                put("filters", webRules)
            }
            val imported = BackupDocument.read(document.toString().byteInputStream())(PrivateBackup())
            assertEquals(rules, imported.filters)
            assertEquals("dark", imported.settings.appearance)
            assertEquals("voz", imported.settings.color)
            val context = FilterContext("posts", "/t/12", mapOf("username" to "Member", "post_text" to "hello", "reaction_score" to "142"))
            assertEquals(mixed, FilterMatcher.match(imported.filters.take(1), context))
            assertNull(FilterMatcher.match(imported.filters.take(1), context.copy(fields = context.fields + ("reaction_score" to "42"))))
            val exported = PreferencesCodec.encode(imported)
            assertEquals(imported, BackupDocument.read(exported.byteInputStream())(PrivateBackup()))
            val invalid = document.toString().replace("\"custom\"", "\"unknown-join\"")
            assertTrue(runCatching { BackupDocument.read(invalid.byteInputStream()) }.isFailure)
        }
    }

    @Test fun albumAndRecentsSurviveReopenAndInvalidImportDoesNotReplaceSettings() = runBlocking {
        // Use the instrumentation package's own files, never the signed-in app's DataStore.
        val context = InstrumentationRegistry.getInstrumentation().context
        val store = PreferencesStore(context)
        val original = store.backup.first()
        try {
            val album = StickerRepository.imgurAlbum("abc", "Ảnh", """{"success":true,"data":[
                {"link":"https://i.imgur.com/one.png"},{"link":"https://i.imgur.com/two.png"}]}""")
            store.update { PrivateBackup().copy(settings = it.settings.copy(appearance = "dark", color = "catppuccin_mocha", staticAvatars = true),
                stickers = it.stickers.withAlbum(album).withRecent(album.images.first())) }
            store.update { it.copy(stickers = it.stickers.withRecent(album.images.last()).withRecent(album.images.first())) }
            val saved = PreferencesStore(context).backup.first()
            assertEquals(album, saved.stickers.albums.single { it.id == "abc" })
            assertEquals(album.images, saved.stickers.recent.take(2))
            val exported = PreferencesCodec.encode(saved)
            store.update { PrivateBackup() }
            store.import(exported)
            assertEquals(saved, store.backup.first())
            val bad = exported.replace("https://i.imgur.com/one.png", "javascript:alert(1)")
            assertTrue(runCatching { store.import(bad) }.exceptionOrNull() is IllegalArgumentException)
            assertEquals(saved, store.backup.first())
        } finally {
            store.update { original }
        }
    }
}
