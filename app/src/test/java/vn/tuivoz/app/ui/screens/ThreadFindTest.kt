package vn.tuivoz.app.ui.screens

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import vn.tuivoz.app.data.api.PostEntry
import vn.tuivoz.app.data.filters.FilterRule

class ThreadFindTest {
    @Test fun literalVietnameseMatchesOncePerVisiblePostAndHighlightsContext() = runBlocking {
        val post = PostEntry(7, "Tác giả", "Đầu bài ".repeat(50) +
            "[quote=name]Ca\u0300 phê    (A+B) cà phê (a+b)[/quote]" +
            "[spoiler]Không lộ[/spoiler][media=youtube]private-media-url[/media][img]private-image[/img]")
        val index = threadFindIndex(listOf(
            PreparedPost(post, null),
            PreparedPost(post.copy(id = 8), FilterRule(action = "hide")),
            PreparedPost(post.copy(id = 9), FilterRule(action = "delete"))
        ))
        val query = normalizedPostQuery("  CÀ PHÊ\t(A+B) ")
        val match = threadMatches(index, query).single()
        assertEquals(7L, match.postId)
        val snippet = match.snippet
        assertTrue(snippet.text.startsWith("…"))
        assertTrue(snippet.text.length <= 108)
        assertEquals("Cà phê (A+B)", snippet.text.substring(snippet.matchStart, snippet.matchEnd))
        for (term in listOf("ca phe", "name", "Không lộ", "private-media-url", "private-image")) {
            assertTrue(threadMatches(index, term).isEmpty())
        }
        assertNull(postSnippet("", query))
        assertEquals("Chữ khác", postSnippet("Chữ khác", query)?.text)
        assertNull(postSnippet("Chữ khác", query, requireMatch = true))
    }

    @Test fun directionalScansAreBoundedAndResumeFromTheNextUncheckedPage() = runBlocking {
        val pages = mutableListOf<Int>()
        val hits = listOf(ThreadMatch(11, PostSnippet("hit")), ThreadMatch(22, PostSnippet("hit")))
        val first = scanThreadPages(2, 10, FindDirection.NEXT, pages::add) { emptyList() }
        assertEquals(FindScan.Stopped(7), first)
        assertEquals((2..6).toList(), pages)
        val continuation = scanThreadPages((first as FindScan.Stopped).nextPage!!, 10, FindDirection.NEXT) {
            if (it == 8) hits else emptyList()
        }
        assertEquals(FindScan.Hit(8, 11), continuation)
        assertEquals(FindScan.Hit(3, 22), scanThreadPages(4, 10, FindDirection.PREVIOUS) {
            if (it == 3) hits else emptyList()
        })
        pages.clear()
        assertEquals(FindScan.Stopped(null), scanThreadPages(2, 10, FindDirection.PREVIOUS, pages::add) { emptyList() })
        assertEquals(listOf(2, 1), pages)
    }

    @Test fun failureRetainsThePageForRetryAndCancellationPropagates() = runBlocking {
        val failed = scanThreadPages(2, 8, FindDirection.NEXT) { page ->
            if (page == 3) error("Offline") else emptyList()
        }
        assertEquals(FindScan.Stopped(3, "Offline"), failed)
        val retried = scanThreadPages((failed as FindScan.Stopped).nextPage!!, 8, FindDirection.NEXT) {
            listOf(ThreadMatch(42, PostSnippet("hit")))
        }
        assertEquals(FindScan.Hit(3, 42), retried)
        val requests = mutableListOf<Int>()
        try {
            scanThreadPages(2, 8, FindDirection.NEXT, requests::add) { throw CancellationException() }
            fail("Expected cancellation")
        } catch (_: CancellationException) {
            assertEquals(listOf(2), requests)
        }
    }
}
