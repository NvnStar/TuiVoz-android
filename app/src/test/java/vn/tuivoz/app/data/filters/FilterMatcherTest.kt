/** Reference filter ordering, joins, scopes, date edges and invalid-rule tests. */
package vn.tuivoz.app.data.filters

import org.junit.Assert.*
import org.junit.Test

class FilterMatcherTest {
    private val context = FilterContext("posts", "/t/12", mapOf("username" to "Member", "post_text" to "hello world", "reaction_score" to "42", "register_date" to "1704153599"))
    private fun rule(vararg conditions: FilterCondition, action: String = "hide") = FilterRule(action = action, conditions = conditions.toList())
    @Test fun returnsFirstMatchingRule() {
        val first = rule(FilterCondition("post_text", value = "hello"))
        assertEquals(first, FilterMatcher.match(listOf(first, first.copy(action = "highlight")), context))
    }
    @Test fun invalidRegexNeverMatchesEvenWithNegation() { assertFalse(FilterMatcher.condition(FilterCondition("post_text", "ne", "[", "regex"), context)) }
    @Test fun scopesRequireMatchingPathAndThreadFieldsCannotMatchPosts() {
        val custom = rule(FilterCondition("username", value = "member")).copy(scopes = listOf("custom"), customUrls = listOf(UrlRule("https://proxy.test/t/*", "wildcard")))
        assertNotNull(FilterMatcher.match(listOf(custom), context))
        assertNull(FilterMatcher.match(listOf(custom), context.copy(path = "/f/12")))
        assertFalse(FilterMatcher.condition(FilterCondition("thread_title", value = "hello"), context.copy(fields = mapOf("thread_title" to "hello"))))
        assertNull(FilterMatcher.normalizedPath("javascript:alert(1)"))
    }
    @Test fun supportsAnyAllNumericAndDateBoundaries() {
        val conditions = arrayOf(FilterCondition("username", value = "missing"), FilterCondition("reaction_score", "gte", "42"))
        assertNull(FilterMatcher.match(listOf(rule(*conditions)), context))
        assertNotNull(FilterMatcher.match(listOf(rule(*conditions).copy(join = "any")), context))
        assertTrue(FilterMatcher.condition(FilterCondition("register_date", "lte", "2024-01-01"), context))
        assertFalse(FilterMatcher.condition(FilterCondition("register_date", "gt", "2024-01-01"), context))
    }
    @Test fun authorStatisticsMatchForThreadAndPostRowsAndPostQuotesAreExcluded() {
        val fields = mapOf("username" to "Member", "register_date" to "1704067200", "reaction_score" to "84", "message_count" to "42", "react_ratio" to "200")
        val thread = FilterContext("threads", "/", fields + mapOf("thread_title" to "A topic", "thread_starter" to "Member"))
        val post = FilterContext("posts", "/t/12", fields + mapOf("post_text" to FilterMatcher.plainPostText("[quote=Other]ignored [quote]nested ignored[/quote][/quote][b]author text[/b]")))
        assertTrue(FilterMatcher.condition(FilterCondition("register_date", "gte", "2024-01-01"), thread))
        assertTrue(FilterMatcher.condition(FilterCondition("reaction_score", "gte", "84"), thread))
        assertTrue(FilterMatcher.condition(FilterCondition("message_count", "eq", "42"), post))
        assertTrue(FilterMatcher.condition(FilterCondition("react_ratio", "eq", "200"), post))
        assertTrue(FilterMatcher.condition(FilterCondition("post_text", value = "author text"), post))
        assertFalse(FilterMatcher.condition(FilterCondition("post_text", value = "ignored word"), post))
    }
    @Test fun compiledPatternsAndTextNormalizationKeepEquivalence() {
        assertTrue(FilterMatcher.pattern("wildcard", "a?c*")!!.matches("ABCdef"))
        assertTrue(FilterMatcher.pattern("regex", "/hello world/")!!.containsMatchIn("HELLO WORLD"))
        assertTrue(FilterMatcher.pattern("regex", "/^two$/m")!!.containsMatchIn("one\ntwo"))
        assertTrue(FilterMatcher.pattern("regex", "/a.b/s")!!.containsMatchIn("a\nb"))
        assertNull(FilterMatcher.pattern("regex", "["))
        assertNull(FilterMatcher.pattern("contains", "anything"))
        assertEquals("author text", FilterMatcher.plainPostText("[quote=Other]ignored[/quote][b]author text[/b]"))
        assertEquals("after", FilterMatcher.stripQuotes("[quote]x[quote]y[/quote][/quote]after"))
        assertEquals("/a/b", FilterMatcher.normalizedPath("https://example.test/a/b?x=1#frag"))
        assertNull(FilterMatcher.normalizedPath("data:text/html,x"))
    }
    @Test fun rejectsInvalidImportsBeforeReplacement() {
        assertThrows(IllegalArgumentException::class.java) { FilterRepository.validate(listOf(rule(FilterCondition("post_text", value = "hello")).copy(action = "execute"))) }
        assertTrue(FilterRepository.decode("[]").isEmpty())
    }
}
