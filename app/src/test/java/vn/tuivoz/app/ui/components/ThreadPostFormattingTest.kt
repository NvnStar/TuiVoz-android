/** Pure formatting, quote-source and reaction-count helpers for thread post cards. */
package vn.tuivoz.app.ui.components

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.tuivoz.app.data.api.ApiOrigin
import vn.tuivoz.app.data.api.ReactionEntry

class ThreadPostFormattingTest {
    @Test fun removalOverrideDoesNotRestoreOriginalReaction() {
        val first = LocalReactionState(1, mapOf(1L to 5))
        val removed = first.after(null)
        assertEquals(4, removed.counts[1L])
        assertEquals(first, removed.after(1))
    }

    @Test fun quoteSourceNeverLeaksPostOrMemberMetadata() {
        assertEquals(QuoteSource("Tên", 42L), BBCodeRenderer.quoteSource("Tên, post: 42, member: 15"))
        assertEquals(QuoteSource("Tên, có phẩy", 42L), BBCodeRenderer.quoteSource("\"Tên, có phẩy\", post: 42, member: 15"))
        assertEquals(QuoteSource("Tên", null), BBCodeRenderer.quoteSource("Tên, member: 15"))
        assertEquals(QuoteSource("Tên", null), BBCodeRenderer.quoteSource("'Tên'"))
        assertEquals(QuoteSource(null, 7L), BBCodeRenderer.quoteSource("post: 7"))
        assertEquals(QuoteSource(null, null), BBCodeRenderer.quoteSource(""))
        val source = BBCodeRenderer.quoteSource("Tên, post: 42, member: 15")
        assertFalse(source.author.orEmpty().contains("post:"))
        assertFalse(source.author.orEmpty().contains("member:"))
    }

    @Test fun reactionDeltaChangesAddsRemovesAndClamps() {
        val counts = mapOf(1L to 5, 2L to 2)
        assertEquals(mapOf(1L to 4, 2L to 3), reactionCountsAfter(counts, previous = 1, next = 2))
        assertEquals(mapOf(1L to 4, 2L to 2), reactionCountsAfter(counts, previous = 1, next = null))
        assertEquals(mapOf(1L to 5, 2L to 3), reactionCountsAfter(counts, previous = null, next = 2))
        assertEquals(mapOf(1L to 0), reactionCountsAfter(mapOf(1L to 0), previous = 1, next = null))
        assertEquals(mapOf(3L to 1), reactionCountsAfter(emptyMap(), previous = null, next = 3))
    }

    @Test fun primaryReactionsPreferTitlesAndFallBackToKnownIds() {
        val titled = listOf(
            ReactionEntry(9, "Ưng"), ReactionEntry(8, "Gạch"), ReactionEntry(7, "Haha"), ReactionEntry(6, "Wow")
        )
        val primary = selectPrimaryReactions(titled)
        assertEquals(9L, primary.up?.id)
        assertEquals(8L, primary.down?.id)
        assertEquals(listOf("Haha", "Wow"), primary.extras.map { it.title })

        val byId = selectPrimaryReactions(listOf(ReactionEntry(1, ""), ReactionEntry(2, ""), ReactionEntry(3, "Haha")))
        assertEquals(1L, byId.up?.id)
        assertEquals(2L, byId.down?.id)
        assertEquals(listOf(3L), byId.extras.map { it.id })

        val onlyPrimary = selectPrimaryReactions(listOf(ReactionEntry(1, "Ưng"), ReactionEntry(2, "Gạch")))
        assertTrue(onlyPrimary.extras.isEmpty())
    }

    @Test fun statsOmitMissingInvalidAndNegativeValuesWithoutInventingZero() {
        assertTrue(postAuthorStats(emptyMap()).isEmpty())
        assertTrue(postAuthorStats(mapOf("message_count" to "abc", "reaction_score" to "-3", "register_date" to "0")).isEmpty())
        val stats = postAuthorStats(mapOf(
            "message_count" to "1234", "reaction_score" to "0", "register_date" to "1704067200"
        ), fullNumbers = "all")
        assertEquals(listOf("Bài viết", "Điểm", "Tham gia"), stats.map { it.label })
        assertEquals("1,234", stats[0].value)
        assertEquals("0", stats[1].value)
        assertTrue(stats[2].value.matches(Regex("""\d{2}/\d{4}""")))
        assertNull(formatAuthorCount("-1"))
        assertNull(formatJoinDate("bad"))
    }

    @Test fun railStacksBelow480OrOnLargeText() {
        assertTrue(shouldStackAuthor(200.dp, fontScale = 1f, uiSize = 100))
        assertTrue(shouldStackAuthor(320.dp, fontScale = 1f, uiSize = 100))
        assertTrue(shouldStackAuthor(360.dp, fontScale = 1f, uiSize = 100))
        assertTrue(shouldStackAuthor(375.dp, fontScale = 1f, uiSize = 100))
        assertTrue(shouldStackAuthor(479.dp, fontScale = 1f, uiSize = 100))
        assertFalse(shouldStackAuthor(480.dp, fontScale = 1f, uiSize = 100))
        assertFalse(shouldStackAuthor(600.dp, fontScale = 1f, uiSize = 100))
        assertTrue(shouldStackAuthor(600.dp, fontScale = 1.31f, uiSize = 100))
        assertFalse(shouldStackAuthor(600.dp, fontScale = 1.3f, uiSize = 100))
        assertTrue(shouldStackAuthor(600.dp, fontScale = 1f, uiSize = 100, postSize = 140))
        assertTrue(shouldStackAuthor(480.dp, fontScale = 1f, uiSize = 140, postSize = 100))
        assertFalse(shouldStackAuthor(600.dp, fontScale = 1f, uiSize = 130, postSize = 130))
    }

    @Test fun reactionImageSourcesFallBackToProxyWhenDirectFails() {
        val origin = requireNotNull(ApiOrigin.parse("https://tuivoz.example"))
        val external = ReactionEntry(1, "Ưng", "https://statics.voz.tech/reactions/sweet_kiss.png")
        assertEquals(
            listOf(
                "https://statics.voz.tech/reactions/sweet_kiss.png",
                "https://tuivoz.example/api/image-download?url=https%3A%2F%2Fstatics.voz.tech%2Freactions%2Fsweet_kiss.png"
            ),
            reactionImageSources(external, origin, proxyEnabled = false)
        )
        assertEquals(
            listOf("https://tuivoz.example/api/image-download?url=https%3A%2F%2Fstatics.voz.tech%2Freactions%2Fsweet_kiss.png"),
            reactionImageSources(external, origin, proxyEnabled = true)
        )
        assertEquals(listOf("https://tuivoz.example/reactions/local.png"),
            reactionImageSources(ReactionEntry(2, "Gạch", "https://tuivoz.example/reactions/local.png"), origin, proxyEnabled = false))
        assertTrue(reactionImageSources(external, origin, proxyEnabled = null).isEmpty())
        assertTrue(reactionImageSources(ReactionEntry(3, "Tim", "file:///unsafe.png"), origin, proxyEnabled = false).isEmpty())
    }

    @Test fun reactionFallbackIsDeterministicWithoutEmptyVisual() {
        val withEmoji = ReactionEntry(4, "Haha", "😀")
        assertEquals("😀", reactionFallbackLabel(withEmoji))
        val withUrl = ReactionEntry(1, "Ưng", "https://data.voz.vn/reactions/1.png")
        assertEquals("Ư", reactionFallbackLabel(withUrl))
        val blank = ReactionEntry(2, "Gạch", "")
        assertEquals("G", reactionFallbackLabel(blank))
        val broken = ReactionEntry(3, "Tim", "file:///unsafe.png")
        assertEquals("T", reactionFallbackLabel(broken))
    }
}
