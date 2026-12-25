/** Unit coverage for bounded Back-restoration snapshot retention and scope isolation. */
package vn.tuivoz.app.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.tuivoz.app.data.api.ThreadEntry

class ForumSnapshotStoreTest {
    private fun snapshot(
        origin: String = "origin-a",
        id: Long = 1,
        page: Int = 1,
        extraPages: Int = 0,
        appended: Int = 0
    ): ForumListSnapshot {
        val thread = ThreadEntry(id, "Chủ đề $id")
        val rows = listOf(thread)
        val prepared = PreparedThreadList(rows, emptyList(), listOf(null))
        return ForumListSnapshot(
            origin = origin,
            threads = rows,
            prepared = prepared,
            page = page,
            lastPage = 4,
            extraPages = extraPages,
            appended = appended,
            newestPageStart = 0,
            stoppedAtEndPage = null,
            staleNotice = null,
            error = null,
            childCount = 0,
            starts = List(appended + 1) { 0 }
        )
    }

    @Test fun matchesOnlyCompatibleWindowsIncludingRepeatedBoundaries() {
        val store = ForumSnapshotStore()
        val window = snapshot(extraPages = 2, appended = 2).copy(childCount = 3, starts = listOf(0, 1, 1), newestPageStart = 1)
        store.put("k", window)
        assertEquals(window, store.matching("k", 1, 2, 3))
        assertNull(store.matching("k", 2, 2, 3))
        assertNull(store.matching("k", 1, 1, 3))
        assertNull(store.matching("k", 1, 2, 0))
        store.clearOrigin(window.origin)
        assertNull(store.matching("k", 1, 2, 3))
        for (starts in listOf(listOf(0, 1), listOf(1, 1, 1), listOf(0, 1, 0), listOf(0, 1, 2))) {
            store.put("k", window.copy(starts = starts, newestPageStart = starts.last()))
            assertNull(store.matching("k", 1, 2, 3))
        }
    }

    @Test fun retainsOnlyMostRecentEntriesInAccessOrder() {
        val store = ForumSnapshotStore()
        for (i in 1..ForumSnapshotStore.DEFAULT_MAX_ENTRIES) {
            store.put("k$i", snapshot(id = i.toLong()))
        }
        assertEquals(6, store.size())
        // Reading the oldest key refreshes its LRU position before adding a seventh entry.
        assertNotNull(store.get("k1", 1))
        store.put("k7", snapshot(id = 7))
        assertEquals(6, store.size())
        assertNull(store.get("k2", 1))
        assertNotNull(store.get("k1", 1))
        assertNotNull(store.get("k7", 1))
    }

    @Test fun keysIsolateOriginAccountEntrySectionKindAndForum() {
        val base = ForumSnapshotStore.key("origin-a", 7, "entry-1", "forums", ForumMode.LATEST, null)
        assertEquals("origin-a|7|entry-1|forums|LATEST|0", base)
        val variants = listOf(
            ForumSnapshotStore.key("origin-b", 7, "entry-1", "forums", ForumMode.LATEST, null),
            ForumSnapshotStore.key("origin-a", 8, "entry-1", "forums", ForumMode.LATEST, null),
            ForumSnapshotStore.key("origin-a", 7, "entry-2", "forums", ForumMode.LATEST, null),
            ForumSnapshotStore.key("origin-a", 7, "entry-1", "board_1", ForumMode.LATEST, null),
            ForumSnapshotStore.key("origin-a", 7, "entry-1", "forums", ForumMode.FORUM, null),
            ForumSnapshotStore.key("origin-a", 7, "entry-1", "forums", ForumMode.LATEST, 12L)
        )
        assertTrue(variants.all { it != base })
        assertTrue(variants.toSet().size == variants.size)
    }

    @Test fun rejectsSnapshotsFromAnotherPage() {
        val store = ForumSnapshotStore()
        store.put("key", snapshot(page = 1, extraPages = 2, appended = 2))
        assertNull(store.get("key", 2))
        val restored = store.get("key", 1)
        assertNotNull(restored)
        assertEquals(1, restored?.page)
        assertEquals(2, restored?.extraPages)
        assertEquals(2, restored?.appended)
    }

    @Test fun clearRemoveAndOriginInvalidationDropOnlyMatchingSnapshots() {
        val store = ForumSnapshotStore()
        store.put("a", snapshot(origin = "origin-a", id = 1))
        store.put("b", snapshot(origin = "origin-a", id = 2))
        store.put("c", snapshot(origin = "origin-b", id = 3))
        store.clearOrigin("origin-a")
        assertNull(store.get("a", 1))
        assertNull(store.get("b", 1))
        assertNotNull(store.get("c", 1))
        store.remove("c")
        assertNull(store.get("c", 1))
        store.put("d", snapshot(origin = "origin-b", id = 4))
        store.clear()
        assertEquals(0, store.size())
    }
}
