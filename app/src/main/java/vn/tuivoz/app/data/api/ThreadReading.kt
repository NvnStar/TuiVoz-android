/** Locate the first unread post using the server's chronological page order. */
package vn.tuivoz.app.data.api

import kotlinx.serialization.json.JsonObject

internal data class ReadingPoint(val page: Int, val postId: Long)

internal fun firstUnread(
    lastPage: Int, readDate: Long, fetch: (Int) -> List<JsonObject>
): ReadingPoint? {
    if (readDate <= 0) return null
    var low = 1
    var high = lastPage
    var candidate: ReadingPoint? = null
    while (low <= high) {
        val page = low + (high - low) / 2
        val rows = fetch(page)
        val index = rows.indexOfFirst { (ApiPayloadReader.id(it, "post_date") ?: 0) > readDate }
        if (index < 0) low = page + 1
        else {
            candidate = ReadingPoint(page, ApiPayloadReader.id(rows[index], "post_id") ?: return null)
            if (index > 0) break
            high = page - 1
        }
    }
    return candidate
}

internal fun mayWatch(thread: JsonObject): Boolean =
    "can_watch" !in thread || ApiPayloadReader.text(thread, "can_watch") == "true"
