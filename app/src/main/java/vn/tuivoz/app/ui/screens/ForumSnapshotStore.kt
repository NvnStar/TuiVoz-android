/** Bounded navigation-scoped snapshots for instant Back restoration of forum lists. */
package vn.tuivoz.app.ui.screens

import vn.tuivoz.app.data.api.ThreadEntry

internal data class ForumListSnapshot(
    val origin: String,
    val threads: List<ThreadEntry>,
    val prepared: PreparedThreadList,
    val page: Int,
    val lastPage: Int?,
    val extraPages: Int,
    val appended: Int,
    val newestPageStart: Int,
    val stoppedAtEndPage: Int?,
    val staleNotice: String?,
    val error: String?,
    val childCount: Int,
    val starts: List<Int> = listOf(0)
)

internal class ForumSnapshotStore(maxEntries: Int = DEFAULT_MAX_ENTRIES) {
    private val limit = maxEntries.coerceAtLeast(1)
    private val entries = object : LinkedHashMap<String, ForumListSnapshot>(limit + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ForumListSnapshot>?): Boolean =
            size > limit
    }

    /** Bumped whenever snapshots are invalidated; screens use it to avoid re-saving stale state. */
    @Volatile var epoch: Long = 0L
        private set

    /** Returns a snapshot only when its stored page still matches the requested page. */
    @Synchronized fun get(key: String, page: Int): ForumListSnapshot? =
        entries[key]?.takeIf { it.page == page }

    fun matching(key: String, base: Int, appended: Int, children: Int): ForumListSnapshot? =
        get(key, base)?.takeIf { snapshot ->
            val starts = snapshot.starts
            snapshot.appended == appended && snapshot.childCount == children &&
                starts.size == appended + 1 && starts.firstOrNull() == 0 &&
                starts.last() == snapshot.newestPageStart && starts.last() <= snapshot.threads.size &&
                starts.indices.drop(1).all { starts[it] >= starts[it - 1] }
        }

    @Synchronized fun put(key: String, snapshot: ForumListSnapshot) {
        entries[key] = snapshot
    }

    @Synchronized fun remove(key: String) {
        if (entries.remove(key) != null) epoch++
    }

    @Synchronized fun clear() {
        entries.clear()
        epoch++
    }

    @Synchronized fun clearOrigin(origin: String) {
        val iterator = entries.entries.iterator()
        var removed = false
        while (iterator.hasNext()) {
            if (iterator.next().value.origin == origin) {
                iterator.remove()
                removed = true
            }
        }
        if (removed) epoch++
    }

    @Synchronized fun size(): Int = entries.size

    companion object {
        const val DEFAULT_MAX_ENTRIES = 6

        fun key(
            origin: String,
            accountKey: Long,
            retentionKey: String?,
            sectionKey: String,
            listKind: ForumMode,
            forumId: Long?
        ): String = listOf(
            origin,
            accountKey.toString(),
            retentionKey.orEmpty(),
            sectionKey,
            listKind.name,
            (forumId ?: 0L).toString()
        ).joinToString("|")
    }
}
