/** Durable-cursor unread deduplication with account-switch baseline seeding. */
package vn.tuivoz.app.data.alerts

import kotlinx.serialization.json.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

data class UnreadSnapshot(val total: Int, val items: List<UnreadItem>)

class ForegroundUpdateMonitor {
    suspend fun poll(lifecycle: Lifecycle, intervalMillis: () -> Long, refresh: suspend () -> Unit) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var failures = 0
            while (isActive) {
                val succeeded = try {
                    refresh()
                    true
                } catch (e: CancellationException) {
                    throw e
                } catch (_: java.io.IOException) {
                    // Preserve the current badges until the next interval or resume.
                    false
                } catch (_: vn.tuivoz.app.data.api.ApiError) {
                    // The next status check may reflect a changed session.
                    false
                } catch (_: IllegalArgumentException) {
                    // A malformed snapshot must not advance the cursor.
                    false
                }
                if (succeeded) failures = 0 else failures++
                delay(retryDelay(intervalMillis(), failures))
            }
        }
    }

    private var active: Long? = null
    private var seen: Set<String> = emptySet()
    fun seed(account: Long, persisted: Set<String>?) { active = account; seen = persisted.orEmpty() }
    fun update(account: Long, items: List<UnreadItem>, baseline: Boolean = false): List<UnreadItem> {
        val switched = active != account
        if (switched) { active = account; seen = emptySet() }
        val result = if (baseline || switched) emptyList() else items.filter { it.id !in seen }.distinctBy { it.id }
        seen = (seen + items.map { it.id }).toList().takeLast(2000).toSet()
        return result
    }
    fun cursor(): Set<String> = seen
    companion object {
        const val REFRESH_INTERVAL_MILLIS = 60_000L
        private const val MAX_BACKOFF_MILLIS = 15 * 60_000L
        internal fun retryDelay(baseMillis: Long, failures: Int): Long {
            val base = baseMillis.coerceAtLeast(REFRESH_INTERVAL_MILLIS)
            if (failures <= 0) return base
            var delay = base
            repeat(failures.coerceAtMost(8)) {
                delay = if (delay > MAX_BACKOFF_MILLIS / 2) MAX_BACKOFF_MILLIS else delay * 2
            }
            return delay.coerceAtMost(MAX_BACKOFF_MILLIS)
        }
        fun parse(raw: String, conversations: Boolean): UnreadSnapshot {
            val root = Json.parseToJsonElement(raw).jsonObject
            val total = (root["pagination"] as? JsonObject)?.get("total")?.jsonPrimitive?.intOrNull ?: 0
            val rows = root[if (conversations) "conversations" else "alerts"] as? JsonArray ?: JsonArray(emptyList())
            val items = rows.mapNotNull { element ->
                val row = element as? JsonObject ?: return@mapNotNull null
                fun text(key: String) = (row[key] as? JsonPrimitive)?.contentOrNull
                val id = text(if (conversations) "conversation_id" else "alert_id")?.toLongOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
                if (conversations) {
                    val marker = text("last_message_id") ?: text("last_message_date") ?: return@mapNotNull null
                    UnreadItem("conversation:$id:$marker", text("title") ?: "Tin nhắn mới", "conversation/$id")
                } else UnreadItem("alert:$id", text("alert_text") ?: "Thông báo mới", "alert/$id")
            }
            return UnreadSnapshot(total.coerceAtLeast(0), items)
        }
    }
}
