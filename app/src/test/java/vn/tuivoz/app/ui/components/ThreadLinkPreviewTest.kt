package vn.tuivoz.app.ui.components

import org.junit.Assert.*
import org.junit.Test
import vn.tuivoz.app.data.filters.FilterCondition
import vn.tuivoz.app.data.filters.FilterRule
import vn.tuivoz.app.navigation.TuiVozRoute

class ThreadLinkPreviewTest {
    private val thread = """{"thread_id":42,"title":"Chia sẻ NAS","username":"Chủ thớt","Forum":{"title":"Phần cứng"}}"""
    private val raw = """{"post":{"thread_id":42,"post_id":72,"User":{"username":"Minh"},"Thread":$thread,
        "message":"[QUOTE=An]quoted[/QUOTE][b]Chào[/b] bạn[spoiler]secret[/spoiler][embed]hidden[/embed]"}}"""
    private val target = TuiVozRoute.Thread(42, postId = 72)

    @Test fun threadAndPostUseTheirOwnAuthorsAndOnlyVisibleProse() {
        assertEquals(ThreadLinkPreview(42, "Chia sẻ NAS", "Chủ thớt", "Phần cứng", null),
            parseThreadLinkPreview("""{"thread":$thread}""", TuiVozRoute.Thread(42), emptyList()))
        assertEquals(ThreadLinkPreview(42, "Chia sẻ NAS", "Minh", "Phần cứng", "Chào bạn"),
            parseThreadLinkPreview(raw, target.copy(id = 0), emptyList()))
        assertNull(parseThreadLinkPreview(raw.replace("[b]Chào[/b] bạn", ""), target, emptyList())!!.excerpt)
        assertNull(parseThreadLinkPreview(raw.replace("\"message\"", "\"message_parsed\""), target, emptyList())!!.excerpt)
    }

    @Test fun missingOrMismatchedDestinationsAndFilteredContentKeepTheButton() {
        assertNull(parseThreadLinkPreview(raw, target.copy(id = 43), emptyList()))
        assertNull(parseThreadLinkPreview(raw, target.copy(postId = 73), emptyList()))
        assertNull(parseThreadLinkPreview(raw.replace("Chia sẻ NAS", ""), target, emptyList()))
        assertNull(parseThreadLinkPreview("{}", target, emptyList()))
        val hidden = FilterRule(conditions = listOf(FilterCondition("username", value = "Minh")))
        assertNull(parseThreadLinkPreview(raw, target, listOf(hidden)))
        val deleted = FilterRule(scopes = listOf("threads"), action = "delete",
            conditions = listOf(FilterCondition("thread_title", value = "NAS")))
        assertNull(parseThreadLinkPreview(raw, target, listOf(deleted)))
    }
}
