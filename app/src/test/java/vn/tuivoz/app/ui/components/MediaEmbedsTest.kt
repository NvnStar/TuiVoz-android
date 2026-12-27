/** Douyin and Flickr embed parsing and URL allowlist checks. */
package vn.tuivoz.app.ui.components

import org.junit.Assert.*
import org.junit.Test

class MediaEmbedsTest {
    @Test fun outboundPagesPreserveEscapesAndRequireExactProvider() {
        val allowed = setOf("flic.kr")
        val url = "https://flic.kr:8443/p/Abc?q=%2F%20#photo"
        assertEquals(url, MediaEmbeds.externalPage(url, allowed))
        for (bad in listOf(null, "http://flic.kr/p/Abc", "https://flic.kr.example.org", "https://user@flic.kr",
            "https://flic.kr:0", "https://flic.kr:65536", "https://flic.kr/%zz", url + "x".repeat(4096))) {
            assertNull(MediaEmbeds.externalPage(bad, allowed))
        }
        val page = "https://www.douyin.com/video/123456"
        assertEquals(page, MediaEmbeds.playerExit(page, true, true, false))
        assertNull(MediaEmbeds.playerExit(page, false, true, false))
        assertNull(MediaEmbeds.playerExit(page, true, false, false))
        assertNull(MediaEmbeds.playerExit(page, true, true, true))
        assertNull(MediaEmbeds.playerExit(url, true, true, false))
        assertNull(MediaEmbeds.playerExit(MediaEmbeds.canonicalDouyin("123456")!!.embedUrl, true, true, false))
    }

    @Test fun flickrKeysValidateBeforeRequests() {
        assertTrue(MediaEmbeds.validFlickrKey("Abc_123-xyz"))
        assertFalse(MediaEmbeds.validFlickrKey("ab"))
        assertFalse(MediaEmbeds.validFlickrKey("a".repeat(33)))
        assertFalse(MediaEmbeds.validFlickrKey("bad key"))
        assertEquals("Abc123", MediaEmbeds.flickrKey("Abc123"))
        assertEquals("Abc123", MediaEmbeds.flickrKey("https://flic.kr/p/Abc123"))
        assertEquals("123456789", MediaEmbeds.flickrKey("https://www.flickr.com/photos/user/123456789/"))
        assertNull(MediaEmbeds.flickrKey("https://evil.example/p/Abc123"))
        assertNull(MediaEmbeds.flickrKey("http://flic.kr/p/Abc123"))
        assertNull(MediaEmbeds.flickrKey("https://user@flic.kr/p/Abc123"))
        assertNull(MediaEmbeds.flickrTarget("youtube", "Abc123"))
        assertEquals("Abc123", MediaEmbeds.flickrTarget("flickr", "Abc123"))
    }

    @Test fun flickrOembedRequiresHttpsAllowlistedImagesAndBoundsPlainTitle() {
        val longTitle = "<b>" + "T".repeat(300) + "</b>\u0007"
        val parsed = MediaEmbeds.parseFlickrOembed(
            """{"provider":"Flickr","type":"photo","title":"$longTitle",
                "url":"https://live.staticflickr.com/1/a.jpg",
                "thumbnail_url":"https://farm9.staticflickr.com/2/b.jpg",
                "width":1024,"height":768,"web_page":"https://www.flickr.com/photos/user/123456"}""",
            "Abc123"
        )!!
        assertEquals("Flickr", parsed.provider)
        assertEquals("photo", parsed.type)
        assertEquals(200, parsed.title.length)
        assertFalse(parsed.title.contains('\u0007'))
        assertEquals("https://live.staticflickr.com/1/a.jpg", parsed.imageUrl)
        assertEquals("https://farm9.staticflickr.com/2/b.jpg", parsed.thumbnailUrl)
        assertEquals("https://www.flickr.com/photos/user/123456", parsed.webPage)
        assertEquals(1024, parsed.width)
        assertEquals(768, parsed.height)

        val unsafe = MediaEmbeds.parseFlickrOembed(
            """{"title":"Photo","url":"http://live.staticflickr.com/1/a.jpg",
                "thumbnail_url":"https://evil.example/t.jpg","web_page":"http://www.flickr.com/photos/x"}""",
            "Abc123"
        )!!
        assertNull(unsafe.imageUrl)
        assertNull(unsafe.thumbnailUrl)
        assertEquals("https://flic.kr/p/Abc123", unsafe.webPage)
        assertEquals("https://flic.kr/p/Abc123", unsafe.url)
        assertNull(MediaEmbeds.parseFlickrOembed("not json", "Abc123"))
    }

    @Test fun douyinCanonicalUrlsAndValidationAllowlists() {
        val id = "7123456789012345678"
        val video = MediaEmbeds.canonicalDouyin(id)!!
        assertEquals(id, video.id)
        assertEquals("https://open.douyin.com/player/video?vid=$id&autoplay=0", video.embedUrl)
        assertEquals("https://www.douyin.com/video/$id", video.pageUrl)
        assertNull(MediaEmbeds.canonicalDouyin("12345"))
        assertNull(MediaEmbeds.canonicalDouyin("abc12345"))

        assertTrue(MediaEmbeds.isAllowedDouyinEmbed(video.embedUrl))
        assertTrue(MediaEmbeds.isAllowedDouyinEmbed("https://open.douyin.com/player/video?vid=$id"))
        for (bad in listOf(
            "http://open.douyin.com/player/video?vid=$id",
            "https://user@open.douyin.com/player/video?vid=$id",
            "https://open.douyin.com/other?vid=$id",
            "https://open.douyin.com/player/video?vid=abc",
            "https://evil.example/player/video?vid=$id",
            "${video.embedUrl}#frag"
        )) assertFalse(bad, MediaEmbeds.isAllowedDouyinEmbed(bad))

        assertTrue(MediaEmbeds.isAllowedDouyinPage(video.pageUrl))
        for (bad in listOf(
            "http://www.douyin.com/video/$id",
            "https://douyin.com/video/$id",
            "https://www.douyin.com/share/video/$id",
            "https://www.douyin.com/video/abc",
            "https://evil.example/video/$id"
        )) assertFalse(bad, MediaEmbeds.isAllowedDouyinPage(bad))
    }

    @Test fun douyinLinksResolveToCanonicalShortOrFullTargets() {
        val id = "7123456789012345678"
        assertEquals(id, MediaEmbeds.douyinVideoId("https://www.douyin.com/video/$id"))
        assertEquals(id, MediaEmbeds.douyinVideoId("https://douyin.com/share/video/$id/?from=x"))
        assertEquals(id, MediaEmbeds.douyinVideoId("https://www.iesdouyin.com/video/$id"))
        assertNull(MediaEmbeds.douyinVideoId("http://www.douyin.com/video/$id"))
        assertNull(MediaEmbeds.douyinVideoId("https://v.douyin.com/abc123"))
        assertEquals("https://v.douyin.com/abc123", MediaEmbeds.douyinShortUrl("https://v.douyin.com/abc123"))
        assertNull(MediaEmbeds.douyinShortUrl("https://v.douyin.com/abc"))
        assertNull(MediaEmbeds.douyinShortUrl("https://evil.example/abc123"))
        assertTrue(MediaEmbeds.douyinLink("https://v.douyin.com/abc123"))
        assertTrue(MediaEmbeds.douyinLink("https://www.douyin.com/video/$id"))
        assertFalse(MediaEmbeds.douyinLink("https://example.com/video/$id"))

        val numeric = MediaEmbeds.douyinTarget("douyin", id) as DouyinTarget.Video
        assertEquals(id, numeric.video.id)
        val fullUrl = "https://www.douyin.com/video/$id"
        val fromUrl = MediaEmbeds.douyinTarget(null, fullUrl) as DouyinTarget.Video
        assertEquals(fullUrl, fromUrl.originalUrl)
        val short = MediaEmbeds.douyinTarget("douyin", "https://v.douyin.com/abc123") as DouyinTarget.ShortLink
        assertEquals("https://v.douyin.com/abc123", short.url)
        assertNull(MediaEmbeds.douyinTarget("youtube", fullUrl))
        assertNull(MediaEmbeds.douyinTarget("douyin", "not-a-video"))
        assertNull(MediaEmbeds.douyinTarget(null, id))
    }

    @Test fun douyinServerResponseIsValidatedBeforePlayback() {
        val id = "7123456789012345678"
        val parsed = MediaEmbeds.parseDouyinResolution(
            """{"id":"$id","embed":"https://open.douyin.com/player/video?vid=$id&autoplay=0","page":"https://www.douyin.com/video/$id"}"""
        )!!
        assertEquals(id, parsed.id)
        assertEquals("https://open.douyin.com/player/video?vid=$id&autoplay=0", parsed.embedUrl)
        assertEquals("https://www.douyin.com/video/$id", parsed.pageUrl)
        assertNull(MediaEmbeds.parseDouyinResolution("""{"id":"$id","embed":"http://open.douyin.com/player/video?vid=$id","page":"https://www.douyin.com/video/$id"}"""))
        assertNull(MediaEmbeds.parseDouyinResolution("""{"id":"$id","embed":"https://open.douyin.com/player/video?vid=$id","page":"https://evil.example/video/$id"}"""))
        assertNull(MediaEmbeds.parseDouyinResolution("""{"id":"bad","embed":"https://open.douyin.com/player/video?vid=$id","page":"https://www.douyin.com/video/$id"}"""))
        assertFalse(MediaEmbeds.isAllowedMediaNavigation("https://www.douyin.com/video/$id"))
        assertTrue(MediaEmbeds.isAllowedMediaNavigation("https://open.douyin.com/player/video?vid=$id&autoplay=0"))
        assertFalse(MediaEmbeds.isAllowedMediaNavigation("https://evil.example/"))
    }
}
