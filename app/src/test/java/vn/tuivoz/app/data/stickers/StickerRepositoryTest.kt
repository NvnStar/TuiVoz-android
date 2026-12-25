/** Sticker recents are bounded and accept only app-safe URI schemes. */
package vn.tuivoz.app.data.stickers

import org.junit.Assert.*
import org.junit.Test

class StickerRepositoryTest {
    @Test fun refusesUnsafeSchemes() {
        listOf("javascript:alert(1)", "http://img.example/image.png", "https://x:y@img.example/image.png").forEach {
            assertThrows(IllegalArgumentException::class.java) { StickerState().withRecent(it) }
        }
    }
    @Test fun albumImportKeepsOnlyUniqueImgurImagesAndReplacesById() {
        val album = StickerRepository.imgurAlbum("abc", " Tên ", """{"success":true,"data":[
            {"link":"https://i.imgur.com/example.png","type":"image/png"},
            {"link":"https://i.imgur.com/example.png"},
            {"link":"https://i.imgur.com.evil.test/example.png"},
            {"link":"https://i.imgur.com/example.mp4","type":"video/mp4"}]}""")
        assertEquals(listOf("https://i.imgur.com/example.png"), album.images)
        val updated = StickerState().withAlbum(album).withAlbum(album.copy(name = "Tên mới"))
        assertEquals("Tên mới", updated.albums.single().name)
    }
    @Test fun mapsAllSmilieAliasesAndRejectsUnsafeSources() {
        val aliases = StickerRepository.smilieCodes("""{"smilies":[
            {"codes":[":)",":-)"],"image_url":"https://data.voz.vn/smile.png"},
            {"codes":[":bad:"],"image_url":"file:///bad"}]}""")
        assertEquals(setOf(":)", ":-)"), aliases.keys)
        assertEquals(aliases[":)"], aliases[":-)"])
    }
    @Test fun recentCollectionIsBounded() {
        val state = (0..40).fold(StickerState()) { state, i -> state.withRecent("https://img.example/$i") }
            .withRecent("https://img.example/23")
        assertEquals(30, state.recent.distinct().size)
        assertEquals("https://img.example/23", state.recent.first())
    }
    @Test fun validatesImgurAlbumsWithoutAcceptingSpoofedHosts() {
        assertEquals("abc123", vn.tuivoz.app.ui.components.extractImgurAlbumId("https://imgur.com/a/cute-cats-abc123"))
        assertEquals("abc123", vn.tuivoz.app.ui.components.extractImgurAlbumId("https://www.imgur.com/a/abc123/"))
        assertNull(vn.tuivoz.app.ui.components.extractImgurAlbumId("https://imgur.com.evil.test/a/abc123"))
        assertNull(vn.tuivoz.app.ui.components.extractImgurAlbumId("http://imgur.com/a/abc123"))
    }
}
