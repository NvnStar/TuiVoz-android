/** Canonical routes, selected posts and host/scheme rejection coverage. */
package vn.tuivoz.app.navigation

import org.junit.Assert.*
import org.junit.Test
import vn.tuivoz.app.data.api.ApiOrigin

class TuiVozDeepLinkParserTest {
    @Test fun webGeneratedPathsKeepSlugIdsPagesAndAnchors() {
        assertEquals(TuiVozRoute.Thread(42, 3, 95), parse("/t/chuyen-tro.42/page-3/#post-95"))
        assertEquals(TuiVozRoute.Thread(42, 1, 95), parse("/t/chuyen-tro.42/?post=95"))
        assertEquals(TuiVozRoute.Forum(12, 4), parse("/s/tin-moi.12/page-4/"))
        assertEquals(TuiVozRoute.New(3), parse("/new/page-3/"))
        assertEquals(TuiVozRoute.New(4), parse("/new?page=4"))
        assertEquals(TuiVozRoute.Thread(42, 0), parse("/t/chuyen-tro.42/unread"))
        assertEquals(TuiVozRoute.Compose("thread", "12"), parse("/f/hoi-dap.12/post-thread"))
        assertEquals(TuiVozRoute.Profile(12), parse("/u/ten.12/"))
        assertEquals(TuiVozRoute.Conversation(21), parse("/direct-messages/hello.21/"))
        assertEquals(TuiVozRoute.Conversations, parse("/direct-messages/"))
        assertNull(parse("/t/hello.42/page-0/"))
    }
    private val origin = checkNotNull(ApiOrigin.parse("https://proxy.test:8443"))
    private fun parse(path: String) = TuiVozDeepLinkParser.parse("$origin$path", origin)
    @Test fun vozPermalinksResolveThroughTheSelectedServer() {
        fun voz(path: String) = TuiVozDeepLinkParser.parse("https://voz.vn$path", origin)
        assertEquals(TuiVozRoute.Thread(1312664, 3, 44771222), voz("/t/abc.1312664/page-3/#post-44771222"))
        assertEquals(TuiVozRoute.Thread(42, 4), voz("/threads/hoi-dap.42/page-4/"))
        assertEquals(TuiVozRoute.Thread(42, 0), voz("/t/hoi-dap.42/unread"))
        assertEquals(TuiVozRoute.Thread(42, 1, 72), voz("/t/hoi-dap.42/post-72"))
        for (path in listOf("/p/72", "/posts/72/", "/goto/post?id=72")) {
            assertEquals(TuiVozRoute.Thread(0, postId = 72), voz(path))
        }
        assertEquals(TuiVozRoute.Forum(17, 2), voz("/forums/chuyen-tro.17/page-2"))
        assertEquals(TuiVozRoute.Profile(82), voz("/members/binh.82/"))
        assertEquals(TuiVozRoute.New(2), voz("/whats-new/posts/?page=2"))
        assertNull(voz("/whats-new/latest-activity/"))
        assertNull(voz("/t/title.42/report"))
        assertNull(voz("/oauth2/authorize"))
        for (host in listOf("http://voz.vn", "https://voz.vn.evil", "https://voz.vn:8443",
            "https://user@voz.vn", "https://other.example", "https://tuivoz.vercel.app")) {
            assertNull(TuiVozDeepLinkParser.parse("$host/t/topic.42/", origin))
        }
    }

    @Test fun parsesForumComposeAndSelectedPosts() {
        assertEquals(TuiVozRoute.Forum(12), parse("/f/12"))
        assertEquals(TuiVozRoute.Compose("thread", "12"), parse("/f/12/post-thread"))
        assertEquals(TuiVozRoute.Thread(4, 3, 9), parse("/t/4?page=3#post-9"))
        assertEquals(TuiVozRoute.Thread(0, postId = 9), parse("/goto/post?id=9"))
        assertEquals(TuiVozRoute.Thread(0, postId = 9), parse("/p/9"))
        assertEquals(TuiVozRoute.ProfilePost(3), parse("/pp/3"))
        assertEquals(TuiVozRoute.Conversation(3), parse("/direct-messages/3"))
        assertEquals(TuiVozRoute.Personal("bookmarks"), parse("/bookmarks"))
    }
    @Test fun rejectsMalformedAndUnsafeUrls() {
        listOf("/t/-1", "/p/0", "/f/nope", "/goto/post", "/t/1/extra").forEach { assertNull(parse(it)) }
        listOf("javascript:alert(1)", "vozma26://oauth?code=x", "https://proxy.test.evil/t/1", "https://user@proxy.test:8443/t/1", "https://proxy.test:999/t/1", "https://proxy.test/t/1", "http://proxy.test:8443/t/1").forEach { assertNull(TuiVozDeepLinkParser.parse(it, origin)) }
    }
}
