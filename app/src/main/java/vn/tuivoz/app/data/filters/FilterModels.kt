/** Serializable first-match rules matching the forum filter format. */
package vn.tuivoz.app.data.filters

import kotlinx.serialization.Serializable

@Serializable data class FilterCondition(val field: String, val op: String = "eq", val value: String, val mode: String = "contains", val or: Boolean = false)
@Serializable data class UrlRule(val v: String, val m: String = "plain")
@Serializable data class FilterRule(val id: String = java.util.UUID.randomUUID().toString(), val name: String = "Bộ lọc", val scopes: List<String> = listOf("posts"), val action: String = "hide", val enabled: Boolean = true, val join: String = "all", val color: String = "#fff3cd", val conditions: List<FilterCondition> = emptyList(), val customUrls: List<UrlRule> = emptyList())
data class FilterContext(val kind: String, val path: String, val fields: Map<String, String>)
