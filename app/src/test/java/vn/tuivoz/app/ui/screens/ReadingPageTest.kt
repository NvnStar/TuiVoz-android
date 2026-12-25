package vn.tuivoz.app.ui.screens

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import vn.tuivoz.app.data.api.PostActionFields
import vn.tuivoz.app.data.api.PostEntry
import vn.tuivoz.app.data.filters.FilterCondition
import vn.tuivoz.app.data.filters.FilterRule

class ReadingPageTest {
    @Test fun postAnchorUsesPageOrderAndKeepsCollapsedRows() {
        fun row(id: Long, action: String? = null) = PreparedPost(
            PostEntry(id, "", ""), action?.let { FilterRule(action = it) }
        )
        val rows = listOf(row(81), row(35, "delete"), row(68, "delete"), row(9, "hide"),
            row(57, "highlight"), row(12, "delete"))
        assertEquals(81L, resolvePostAnchor(rows, 0))
        assertEquals(9L, resolvePostAnchor(rows, 1))
        assertEquals(9L, resolvePostAnchor(rows, 2))
        assertEquals(9L, resolvePostAnchor(rows, 3))
        assertEquals(57L, resolvePostAnchor(rows, 4))
        assertEquals(57L, resolvePostAnchor(rows, 5))
        assertNull(resolvePostAnchor(rows.subList(1, 3), 1))
        assertNull(resolvePostAnchor(emptyList(), 0))
        assertNull(resolvePostAnchor(rows, -1))
        assertNull(resolvePostAnchor(rows, rows.size))
    }

    @Test fun mainSearchOmitsQuotedAndHiddenSubtreesBeforeMatching() {
        val raw = "[QUOTE=Lan]cà phê[quote]nested[/quote][/QUOTE]Tôi[quote]hai[/quote]mua " +
            "[b]Ca\u0300[/b] [i]phê[/i][spoiler]bí mật[/spoiler][ispoiler]x[/ispoiler]" +
            "[img]image[/img][media]video[/media][embed]url[/embed][attach]1[/attach]"
        val body = searchablePostBody(raw, excludeQuotes = true)
        assertEquals("Tôi mua Cà phê", body)
        assertEquals(PostSnippet(body, 8, 14), searchSnippet(body, normalizedPostQuery(" CÀ   PHÊ "), true))
        assertNull(searchSnippet(searchablePostBody("[quote]x[/quote]", true), "x"))
        assertNull(searchSnippet("", "x"))
        assertEquals(PostSnippet("reply"), searchSnippet("reply", "x"))
        assertEquals(PostSnippet("reply"), searchSnippet("reply", ""))
        assertNull(searchSnippet("reply", "x reply", true))
        assertEquals(PostSnippet("abc + b", 0, 3), searchSnippet("abc + b", "b a abc"))
        assertEquals(PostSnippet("abc (a+b)", 4, 9), searchSnippet("abc (a+b)", "(a+b)"))
    }

    @Test fun mainSearchReservesMatchBeforeContextAndClipsWholeCharacters() {
        val tail = searchSnippet("đầu ".repeat(50) + "Cà phê", "cà phê")!!
        assertTrue(tail.text.startsWith("…") && tail.matchStart <= 25)
        assertEquals("Cà phê", tail.text.substring(tail.matchStart, tail.matchEnd))
        assertEquals(tail.text.length, tail.matchEnd)
        for (cluster in listOf("😀", "x\u0301")) {
            val start = searchSnippet("a".repeat(238) + cluster + "more", "a")!!
            assertEquals(PostSnippet("a".repeat(238) + "…", 0, 1), start)
            val left = searchSnippet(cluster + "x".repeat(23) + "hit", "hit")!!
            assertEquals("…" + "x".repeat(23) + "hit", left.text)
        }
        val long = "😀".repeat(150)
        val clipped = searchSnippet("a$long", long)!!
        assertEquals(PostSnippet("…" + "😀".repeat(119) + "…", 1, 239), clipped)
    }

    @Test fun samePageRetainsSafeSnapshotAndCancelledReplacementCannotPublish() = runBlocking {
        val slot = PreparationSlot<String, String>()
        slot.replace("original") { "filtered $it" }
        val pending = launch(start = CoroutineStart.UNDISPATCHED) {
            slot.replace("refresh") { suspendCancellableCoroutine {} }
        }
        assertEquals(PreparedSnapshot("original", "filtered original"), slot.snapshot)
        pending.cancelAndJoin()
        assertEquals("original", slot.snapshot?.source)
        slot.replace("replacement") { "filtered $it" }
        assertEquals(PreparedSnapshot("replacement", "filtered replacement"), slot.snapshot)
    }

    @Test fun changedRulesStartWithNoRetainedSnapshot() = runBlocking {
        val post = PostEntry(1, "Writer", "matched")
        val original = PreparationSlot<List<PostEntry>, List<PreparedPost>>()
        original.replace(listOf(post)) { prepareReadingPage(it, emptyList(), "/t/1") }
        assertNull(original.snapshot?.value?.single()?.rule)
        val changed = PreparationSlot<List<PostEntry>, List<PreparedPost>>()
        assertNull(changed.snapshot)
        val rule = FilterRule(action = "delete", conditions = listOf(FilterCondition("post_text", value = "matched")))
        changed.replace(listOf(post)) { prepareReadingPage(it, listOf(rule), "/t/1") }
        assertEquals(rule, changed.snapshot?.value?.single()?.rule)
    }

    @Test fun orderedThreadPreparationReordersRowsReusesEqualRowsAndAppliesChangedRules() = runBlocking {
        val unchanged = vn.tuivoz.app.data.api.ThreadEntry(1, "Keep")
        val changed = vn.tuivoz.app.data.api.ThreadEntry(2, "Remove")
        val hide = FilterRule(scopes = listOf("threads"), action = "hide",
            conditions = listOf(FilterCondition("thread_title", value = "Remove")))
        val original = prepareThreadList(listOf(unchanged, changed), listOf(hide), "/f/1")
        assertEquals(listOf(unchanged, changed), original.rows)
        assertEquals(listOf(null, hide), original.decisions)

        val reordered = prepareThreadList(listOf(changed, unchanged), listOf(hide), "/f/1", original)
        assertEquals(listOf(changed, unchanged), reordered.rows)
        assertEquals(listOf(hide, null), reordered.decisions)
        assertEquals(setOf(2L), reordered.finderExcludedIds())

        val delete = hide.copy(action = "delete")
        val changedRules = prepareThreadList(listOf(changed, unchanged), listOf(delete), "/f/1", reordered)
        assertEquals(delete, changedRules.decisions.first())
        assertEquals(FeedVisibility(2, 1), changedRules.visibility())
    }

    @Test fun cancelledThreadPreparationCannotReplacePublishedSnapshot() = runBlocking {
        val row = vn.tuivoz.app.data.api.ThreadEntry(1, "Original")
        val slot = PreparationSlot<List<vn.tuivoz.app.data.api.ThreadEntry>, PreparedThreadList>()
        val rules = emptyList<FilterRule>()
        slot.replace(listOf(row)) { prepareThreadList(it, rules, "/") }
        val manyRows = (1..100_000).map { vn.tuivoz.app.data.api.ThreadEntry(it.toLong(), "Topic $it") }
        val pending = launch(start = CoroutineStart.UNDISPATCHED) {
            slot.replace(manyRows) { prepareThreadList(it, rules, "/") }
        }
        pending.cancelAndJoin()
        assertEquals(listOf(row), slot.snapshot?.value?.rows)
    }

    @Test fun feedVisibilityCountsRevealableRowsAndUsesFirstMatch() = runBlocking {
        val hide = FilterRule(action = "hide", conditions = listOf(FilterCondition("post_text", value = "matched")))
        val delete = hide.copy(action = "delete")
        val post = FeedPost("one", 1, "matched", "", emptyMap(), false)
        val unmatched = post.copy(key = "two", id = 2, message = "other")
        suspend fun visibility(rows: List<FeedPost>, rules: List<FilterRule>) =
            filterFeed(rows, rules, "/test").feedVisibility { it.second }

        assertEquals(FeedVisibility(0, 0), visibility(emptyList(), listOf(delete)))
        assertTrue(visibility(listOf(post), listOf(delete, hide)).allDeleted)
        assertEquals(FeedVisibility(1, 1), visibility(listOf(post), listOf(hide, delete)))
        assertEquals(FeedVisibility(2, 1), visibility(listOf(post, unmatched), listOf(delete)))
        assertEquals(FeedVisibility(2, 2), visibility(listOf(post, unmatched), listOf(hide.copy(action = "highlight"))))
    }

    @Test fun mixedKindsDuplicateIdsAndMissingIdsHaveUniqueSaveableKeys() {
        val keys = RowKeys()
        val first = keys.key("thread", 4, 1, 0)
        val mixed = listOf(
            first, keys.key("post", 4, 1, 1), keys.key("thread", 4, 1, 2),
            keys.key("thread", null, 1, 3), keys.key("thread", null, 2, 3)
        )
        assertEquals(mixed.size, mixed.toSet().size)
        assertEquals(first, RowKeys().key("thread", 4, 2, 30))
    }

    @Test fun preparationKeepsFirstMatchAndExcludesQuotes() = runBlocking {
        val quote = FilterRule(id = "quote", conditions = listOf(FilterCondition("post_text", value = "quoted")))
        val first = FilterRule(id = "first", conditions = listOf(FilterCondition("post_text", value = "answer")))
        val later = first.copy(id = "later", action = "delete")
        val post = PostEntry(1, "Writer", "[quote]quoted[/quote][b]answer[/b]")
        val row = prepareReadingPage(listOf(post), listOf(quote, first, later), "/t/1").single()
        assertEquals(post, row.post)
        assertEquals(first, row.rule)
        assertNull(prepareReadingPage(listOf(post), listOf(quote), "/t/1").single().rule)
    }

    @Test fun concurrentReadsShareOneRequestAndSurviveDisposalOfOneRow() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val result = CompletableDeferred<String>()
        var reads = 0
        val cache = ReaderReads<Int, String>(this) {
            reads++
            started.complete(Unit)
            result.await()
        }
        val first = async(start = CoroutineStart.UNDISPATCHED) { cache.read(7) }
        started.await()
        val second = async(start = CoroutineStart.UNDISPATCHED) { cache.read(7) }
        first.cancel()
        result.complete("details")
        assertEquals("details", second.await())
        assertEquals("details", cache.cached(7))
        assertEquals("details", cache.read(7))
        assertEquals(1, reads)
    }

    @Test fun failuresAreRetryableAndInvalidationCancelsOutstandingReads() = runBlocking {
        val active = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val started = CompletableDeferred<Unit>()
            var reads = 0
            val cache = ReaderReads<Int, String>(active) {
                when (++reads) {
                    1 -> error("offline")
                    2 -> {
                        started.complete(Unit)
                        CompletableDeferred<String>().await()
                    }
                    else -> "updated"
                }
            }
            assertEquals("offline", runCatching { cache.read(7) }.exceptionOrNull()?.message)
            val abandoned = async { cache.read(7) }
            started.await()
            cache.invalidate(7)
            abandoned.join()
            assertTrue(abandoned.isCancelled)
            assertEquals("updated", cache.read(7))
            assertEquals(3, reads)
        } finally {
            active.cancel()
        }
    }

    @Test fun deniedCapabilitiesCannotBeExpandedByAnotherResponse() {
        val page = PostActionFields(canReact = false, canEdit = true, originalMessage = "exact")
        val detail = PostActionFields(canReact = true, canEdit = false, canReport = true, originalMessage = "other")
        val combined = page.withDetails(detail)
        assertEquals(false, combined.canReact)
        assertEquals(false, combined.canEdit)
        assertEquals(true, combined.canReport)
        assertEquals("exact", combined.originalMessage)
    }

    @Test fun withDetailsMergesReactionCountsWithPagePrecedence() {
        val page = PostActionFields(reactionCounts = mapOf(1L to 9))
        val detail = PostActionFields(reactionCounts = mapOf(1L to 2, 2L to 4))
        assertEquals(mapOf(1L to 9, 2L to 4), page.withDetails(detail).reactionCounts)
        assertEquals(mapOf(1L to 2, 2L to 4), PostActionFields().withDetails(detail).reactionCounts)
    }
}
