/** Ordered text, numeric, date and pathname filter evaluation. */
package vn.tuivoz.app.data.filters

import java.net.URI
import java.time.LocalDate
import java.time.ZoneOffset

object FilterMatcher {
    val textFields = setOf("username", "post_text", "thread_title", "thread_starter")
    val numberFields = setOf("reaction_score", "message_count", "react_ratio")
    private val quoteTokens = Regex("\\[(/?)quote(?:=[^]]*)?]", RegexOption.IGNORE_CASE)
    private val htmlTags = Regex("(?is)<[^>]*>")
    private val bbTags = Regex("\\[[^\\]]+\\]")
    private val whitespace = Regex("\\s+")
    private val literalPattern = Regex("^/(.*)/([ims]*)$")
    private val schemePrefix = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")
    private const val PATTERN_CACHE_LIMIT = 128
    private val patternCache = object : LinkedHashMap<String, Regex?>(PATTERN_CACHE_LIMIT + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Regex?>?): Boolean = size > PATTERN_CACHE_LIMIT
    }

    fun stripQuotes(message: String): String {
        val output = StringBuilder()
        var depth = 0
        var cursor = 0
        for (token in quoteTokens.findAll(message)) {
            if (depth == 0) output.append(message, cursor, token.range.first)
            depth = if (token.groupValues[1].isEmpty()) depth + 1 else (depth - 1).coerceAtLeast(0)
            cursor = token.range.last + 1
        }
        if (depth == 0) output.append(message.substring(cursor))
        return output.toString()
    }
    fun plainPostText(message: String): String {
        return stripQuotes(message)
            .replace(htmlTags, " ")
            .replace(bbTags, " ")
            .replace(whitespace, " ")
            .trim()
    }
    fun pattern(mode: String, value: String): Regex? {
        val key = "$mode\u0000$value"
        synchronized(patternCache) {
            if (patternCache.containsKey(key)) return patternCache[key]
            val compiled = compilePattern(mode, value)
            patternCache[key] = compiled
            return compiled
        }
    }
    private fun compilePattern(mode: String, value: String): Regex? = runCatching {
        require(value.isNotBlank() && value.length <= 1000)
        when (mode) {
            "wildcard" -> Regex("^" + value.map { when (it) { '*' -> ".*"; '?' -> "."; else -> Regex.escape(it.toString()) } }.joinToString("") + "$", RegexOption.IGNORE_CASE)
            "regex" -> {
                val literal = literalPattern.matchEntire(value)
                val flags = literal?.groupValues?.get(2).orEmpty()
                Regex(literal?.groupValues?.get(1) ?: value, buildSet { if (literal == null || flags.isEmpty() || 'i' in flags) add(RegexOption.IGNORE_CASE); if ('m' in flags) add(RegexOption.MULTILINE); if ('s' in flags) add(RegexOption.DOT_MATCHES_ALL) })
            }
            else -> null
        }
    }.getOrNull()

    fun normalizedPath(value: String): String? = runCatching {
        val raw = value.trim()
        require(raw.isNotEmpty() && raw.length <= 1000)
        if (raw.startsWith("//") || raw.contains("://")) {
            val uri = URI(if (raw.startsWith("//")) "https:$raw" else raw)
            require(uri.scheme in setOf("http", "https") && uri.host != null && uri.userInfo == null)
            uri.path.ifEmpty { "/" }
        } else {
            require(!schemePrefix.containsMatchIn(raw))
            val path = if (!raw.startsWith('/') && raw.substringBefore('/').contains('.')) raw.substringAfter('/', "/") else raw
            path.substringBefore('?').substringBefore('#')
        }
    }.getOrNull()

    fun urlMatches(rule: UrlRule, path: String): Boolean {
        val value = if (rule.m == "regex") rule.v else normalizedPath(rule.v) ?: return false
        return when (rule.m) { "plain" -> path.contains(value, true); "regex", "wildcard" -> pattern(rule.m, value)?.containsMatchIn(path) == true; else -> false }
    }

    fun condition(condition: FilterCondition, context: FilterContext): Boolean = runCatching {
        val field = condition.field
        if (field == "post_text" && context.kind != "posts" || field in setOf("thread_title", "thread_starter") && context.kind != "threads") return false
        val subject = context.fields[field] ?: return false
        if (field in textFields) {
            if (condition.value.isBlank() || condition.op !in setOf("eq", "ne")) return false
            val matched = when (condition.mode) {
                "contains" -> subject.contains(condition.value, true)
                "regex", "wildcard" -> (pattern(condition.mode, condition.value) ?: return false).containsMatchIn(subject)
                else -> return false
            }
            return if (condition.op == "ne") !matched else matched
        }
        val actual = subject.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return false
        if (field == "register_date") {
            if (actual <= 0) return false
            val start = LocalDate.parse(condition.value).atStartOfDay().toEpochSecond(ZoneOffset.UTC).toDouble()
            val end = start + 86_399
            return when (condition.op) { "lt" -> actual < start; "lte" -> actual <= end; "gt" -> actual > end; "gte" -> actual >= start; else -> false }
        }
        if (field !in numberFields) return false
        val target = condition.value.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return false
        when (condition.op) { "eq" -> actual == target; "ne" -> actual != target; "lt" -> actual < target; "lte" -> actual <= target; "gt" -> actual > target; "gte" -> actual >= target; else -> false }
    }.getOrDefault(false)

    fun match(rules: List<FilterRule>, context: FilterContext): FilterRule? = rules.firstOrNull { rule ->
        rule.enabled && (context.kind in rule.scopes || "custom" in rule.scopes && rule.customUrls.any { urlMatches(it, context.path) }) && rule.conditions.isNotEmpty() &&
            rule.conditions.map { condition(it, context) }.reduceIndexed { index, result, next -> when (rule.join) { "any" -> result || next; "all" -> result && next; else -> if (rule.conditions[index].or) result || next else result && next } }
    }
}
