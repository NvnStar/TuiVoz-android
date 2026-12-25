package vn.tuivoz.app.ui.screens

import org.junit.Assert.*
import org.junit.Test

class ReaderPostNavigationTest {
    private fun target(position: String, thread: Long = 9, post: Long = 7) = PostTarget.parse(
        """{"post":{"thread_id":$thread,"post_id":$post,"position":$position}}""", 7, 9)

    @Test fun locationChecksIdentityAndUsesZeroBasedPosition() {
        assertEquals(0, target("0").position)
        assertEquals(2, target("30").page(null))
        assertEquals(4, target("30").correction(2, 10))
        assertNull(target("30").correction(4, 10))
        assertEquals(Int.MAX_VALUE, target("2147483646").page(1))
        for (invalid in listOf("null", "-1", "2147483647")) assertEquals(5, target(invalid).page(10, 5))
        assertTrue(runCatching { target("0", thread = 8) }.isFailure)
        assertTrue(runCatching { target("0", post = 5) }.isFailure)
    }

    @Test fun latestReturnSurvivesRecreationAndUsesStableKeyBeforeIndex() {
        val a = ReaderPoint(1, 1)
        val b = ReaderPoint(2, 4, 5, 10, 316, 8, setOf(1, 3))
        val c = ReaderPoint(3, 6)
        val restored = ReaderHistory.decode(ReaderHistory(a).jump(b).jump(c).encode())
        assertEquals(c, restored.current)
        assertEquals(b, restored.back()?.current)
        assertNull(restored.back()?.back())
        assertEquals(2, b.restoredIndex(listOf(4, 5, 6)))
        assertEquals(3, b.restoredIndex(listOf(4, 6, 8)))
        assertEquals(0, a.restoredIndex(listOf(4, 5)))
    }
}
