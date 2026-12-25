/** Server- and account-scoped forum home selections: navigation slots and pins. */
package vn.tuivoz.app.data.preferences

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

const val MAX_FORUM_PINS = 6

@Serializable
data class ForumHomePreferences(
    /** Explicit board for the first middle navigation slot; null keeps the automatic default. */
    val firstForumId: Long? = null,
    /** Explicit board for the second middle navigation slot; null keeps the automatic default. */
    val secondForumId: Long? = null,
    val pinnedIds: List<Long> = emptyList()
) {
    fun normalized(): ForumHomePreferences {
        val first = firstForumId?.takeIf { it > 0 }
        val second = secondForumId?.takeIf { it > 0 }?.takeUnless { it == first }
        return copy(
            firstForumId = first,
            secondForumId = second,
            pinnedIds = pinnedIds.filter { it > 0 }.distinct().take(MAX_FORUM_PINS)
        )
    }

    fun slotId(position: Int): Long? = when (position) {
        0 -> firstForumId
        1 -> secondForumId
        else -> error("Vị trí điều hướng không hợp lệ: $position")
    }

    fun assignSlot(position: Int, forumId: Long?): ForumHomePreferences {
        require(position in 0..1) { "Vị trí điều hướng không hợp lệ: $position" }
        val value = forumId?.takeIf { it > 0 }
        val other = if (position == 0) secondForumId else firstForumId
        if (value != null && value == other) return this
        return (if (position == 0) copy(firstForumId = value) else copy(secondForumId = value)).normalized()
    }

    fun swapSlots(): ForumHomePreferences = copy(
        firstForumId = secondForumId,
        secondForumId = firstForumId
    ).normalized()

    fun resetSlots(): ForumHomePreferences = copy(firstForumId = null, secondForumId = null)

    fun isPinned(id: Long): Boolean = id > 0 && id in pinnedIds

    fun pin(id: Long): ForumHomePreferences =
        if (id <= 0 || id in pinnedIds || pinnedIds.size >= MAX_FORUM_PINS) this
        else copy(pinnedIds = pinnedIds + id)

    fun unpin(id: Long): ForumHomePreferences =
        if (id !in pinnedIds) this else copy(pinnedIds = pinnedIds.filterNot { it == id })

    fun togglePin(id: Long): ForumHomePreferences = if (isPinned(id)) unpin(id) else pin(id)

    /** Move a pinned forum one place toward the start (up) or end (down). */
    fun movePin(id: Long, up: Boolean): ForumHomePreferences {
        val from = pinnedIds.indexOf(id)
        if (from < 0) return this
        val to = (from + if (up) -1 else 1).coerceIn(0, pinnedIds.lastIndex)
        if (to == from) return this
        return copy(pinnedIds = pinnedIds.toMutableList().apply { add(to, removeAt(from)) })
    }

    fun reorderPins(ids: List<Long>): ForumHomePreferences =
        copy(pinnedIds = ids.filter { it > 0 }.distinct().take(MAX_FORUM_PINS)).normalized()

}

object ForumHomeCodec {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun validate(value: ForumHomePreferences): ForumHomePreferences = value.normalized()

    fun encode(value: ForumHomePreferences): String =
        json.encodeToString(ForumHomePreferences.serializer(), validate(value))

    fun decode(text: String): ForumHomePreferences =
        validate(json.decodeFromString(ForumHomePreferences.serializer(), text))
}
