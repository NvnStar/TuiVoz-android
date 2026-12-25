package vn.tuivoz.app.ui.screens

import org.junit.Assert.*
import org.junit.Test
import vn.tuivoz.app.data.api.PostEntry
import vn.tuivoz.app.data.api.PostActionFields
import vn.tuivoz.app.data.local.DraftConflictException

class ThreadReplyTest {
    private val post = PostEntry(7, "Lan", "<html>", actions = PostActionFields(originalMessage = "[b]xin[/b]"))
    private val draft = CompositionDraft(message = "  giữ  ", target = "9", attachmentKey = "abc")

    @Test fun appendPreservesBytesAndDeduplicatesOnlyTopLevelSources() {
        val a = draft.appendQuote(9, post)
        assertEquals(draft.copy(message = "  giữ  \n[QUOTE=\"Lan, post: 7\"]\n[b]xin[/b]\n[/QUOTE]\n"), a)
        assertSame(a, a.appendQuote(9, post))
        val b = a.appendQuote(9, post.copy(id = 8))
        val quotes = editorBlocks(b.message)
        assertEquals(listOf(7L, 8L), quotes.map { it.source?.postId })
        assertEquals(a.message, b.message.removeRange(quotes.last().range))
        val literal = "[code]${a.message}[/code][quote]${a.message}[/quote]"
        assertTrue(editorBlocks(literal).isEmpty())
        assertEquals(1, editorBlocks(draft.copy(message = literal).appendQuote(9, post).message).size)
    }

    @Test fun replyStartsAfterOneSeparatorAndOlderDraftsRoundTrip() {
        val quote = CompositionDraft(target = "9").appendQuote(9, post).message
        for (prefix in listOf(quote, quote + "\n", (quote + "\n").replace("\n", "\r\n"))) {
            val editor = EditorText(prefix + "Reply")
            assertEquals("Reply", editor.text)
            assertEquals(prefix + "New reply", editor.edited("New reply"))
            assertEquals("Reply", editor.body.removeRange(editor.blocks.single().range))
        }
    }

    @Test fun refusesPendingWrongTargetAndMissingRawText() {
        listOf(draft.copy(uploadPending = true), draft.copy(sendPending = true), draft.copy(target = "8")).forEach {
            assertThrows(DraftConflictException::class.java) { it.appendQuote(9, post) }
        }
        assertThrows(IllegalArgumentException::class.java) { draft.appendQuote(9, post.copy(actions = PostActionFields())) }
    }

    @Test fun optionalLocationNeverInventsPageOne() {
        assertEquals(ReplyLocation(7, 3), replyLocation(9, """{"post":{"post_id":7},"pagination":{"last_page":3}}"""))
        assertEquals(ReplyLocation(7, null), replyLocation(9, """{"post_id":7}"""))
        assertEquals(ReplyLocation(null, 4), replyLocation(9, """{"pagination":{"lastPage":4}}"""))
        for (raw in listOf("bad", "{}", """{"post_id":7,"thread_id":8}""", """{"pagination":{"last_page":0}}"""))
            assertEquals(ReplyLocation(), replyLocation(9, raw))
    }

    @Test fun quoteOnlyIgnoresWhitespaceButKeepsMediaContributions() {
        val quote = CompositionDraft(target = "9").appendQuote(9, post).message
        assertTrue(quoteOnly("  $quote\n$quote"))
        assertFalse(quoteOnly(quote + "[ATTACH]44[/ATTACH]"))
        assertFalse(quoteOnly(quote + "[img]https://example.com/photo.png[/img]"))
        assertFalse(quoteOnly("[code]$quote[/code]"))
        assertFalse(quoteOnly(quote + "Ý kiến"))
        assertFalse(quoteOnly("   "))
    }

    @Test fun quotedPostCanBeRemovedWithoutChangingOtherMarkers() {
        val raw = "[quote=\"A, post: 8\"]abc[/quote]\n\nx[attach]9[/attach]  [quote=\"A, post: 7\"]def[/quote]  y"
        val doc = EditorText(raw)
        assertEquals("x②  ③  y", doc.text)
        assertEquals(raw + "!", doc.edited(doc.text + "!"))
        assertEquals("x[attach]9[/attach]  [quote=\"A, post: 7\"]def[/quote]  y", raw.removeRange(doc.blocks.first().range))
        assertTrue(editorBlocks("[quote=\"A, post: 8]broken[/quote]").isEmpty())
    }
}
