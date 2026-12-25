/** Validates filter imports before replacing private persisted rules. */
package vn.tuivoz.app.data.filters

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

object FilterRepository {
    fun decode(text: String): List<FilterRule> = Json { ignoreUnknownKeys = true }.decodeFromString(ListSerializer(FilterRule.serializer()), text).also(::validate)
    fun validate(rules: List<FilterRule>) {
        require(rules.size <= 500)
        require(rules.map { it.id }.distinct().size == rules.size)
        for (rule in rules) {
            require(rule.id.length in 1..100 && rule.name.length <= 120 && rule.scopes.isNotEmpty() && rule.scopes.all { it in setOf("posts", "threads", "custom") })
            require(rule.action in setOf("hide", "delete", "highlight") && rule.join in setOf("all", "any", "legacy") && Regex("#[0-9a-fA-F]{6}").matches(rule.color))
            require(rule.conditions.size in 1..20 && rule.customUrls.size <= 100)
            rule.conditions.forEach { c ->
                require(c.field in FilterMatcher.textFields + FilterMatcher.numberFields + "register_date" && c.value.length in 1..1000)
                require(c.op in setOf("eq", "ne", "lt", "lte", "gt", "gte") && c.mode in setOf("contains", "wildcard", "regex"))
                if (c.mode != "contains") require(FilterMatcher.pattern(c.mode, c.value) != null)
            }
            rule.customUrls.forEach { url -> require(url.v.length in 1..1000 && url.m in setOf("plain", "wildcard", "regex")); if (url.m == "regex") require(FilterMatcher.pattern("regex", url.v) != null) else require(FilterMatcher.normalizedPath(url.v) != null) }
        }
    }
}
