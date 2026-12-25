/** Queue, batching, sanitization, and best-effort behavior for reading signals. */
package vn.tuivoz.app.data.api

import org.junit.Assert.*
import org.junit.Test

class ReadingSignalsTest {
    @Test fun disabledEventsAreIgnoredAndClearPendingQueue() {
        val sent = mutableListOf<List<Map<String, Any?>>>()
        val signals = ReadingSignals(send = { sent += it }, now = { 1_700_000_000L })
        assertTrue(signals.enqueueOpen(42, allowed = true))
        assertFalse(signals.enqueueOpen(43, allowed = false))
        signals.flush()
        assertTrue(sent.isEmpty())
    }

    @Test fun ignoresNonPositiveThreadIdsAndSanitizesOpenAndReadPayloads() {
        val sent = mutableListOf<List<Map<String, Any?>>>()
        val signals = ReadingSignals(send = { sent += it }, now = { 1_700_000_000L })
        assertFalse(signals.enqueueOpen(0))
        assertFalse(signals.enqueueRead(-1, 10, 1, 1, 1))
        assertTrue(signals.enqueueOpen(42, source = "  ", position = 200_000))
        assertTrue(signals.enqueueOpen(43, source = "x".repeat(80), position = -10))
        assertTrue(signals.enqueueRead(44, seconds = -5, posts = -2, depth = 200_000, pages = 99_999))
        signals.flush()
        assertEquals(1, sent.size)
        val events = sent.single()
        assertEquals(3, events.size)
        val open = events[0]
        assertEquals(1_700_000_000L, open["timestamp"])
        assertEquals("open", open["type"])
        assertEquals(42L, open["thread_id"])
        assertEquals("other", open["source"])
        assertEquals(100_000, open["position"])
        val longOpen = events[1]
        assertEquals("x".repeat(32), longOpen["source"])
        assertEquals(0, longOpen["position"])
        val read = events[2]
        assertEquals("read", read["type"])
        assertEquals(44L, read["thread_id"])
        assertEquals(0L, read["seconds"])
        assertEquals(0, read["posts"])
        assertEquals(100_000, read["depth"])
        assertEquals(10_000, read["pages"])
    }

    @Test fun batchesAtTwentyEventsAndFlushesRemainingOnDemand() {
        val sent = mutableListOf<List<Map<String, Any?>>>()
        val signals = ReadingSignals(send = { sent += it }, now = { 1234L })
        repeat(ReadingSignals.MAX_BATCH - 1) { index ->
            assertTrue(signals.enqueueOpen(index + 1L))
        }
        assertTrue(sent.isEmpty())
        assertTrue(signals.enqueueOpen(99))
        assertEquals(1, sent.size)
        assertEquals(20, sent.single().size)

        assertTrue(signals.enqueueOpen(100))
        assertTrue(signals.enqueueRead(101, 2, 3, 4, 1))
        signals.flush()
        assertEquals(2, sent.size)
        assertEquals(2, sent.last().size)
        signals.flush()
        assertEquals(2, sent.size)
    }

    @Test fun failuresAreSwallowedAndClearNeverThrows() {
        val signals = ReadingSignals(send = { throw IllegalStateException("network") }, now = { 1L })
        signals.enqueueOpen(1)
        signals.flush()
        signals.clear()
        signals.enqueueRead(2, 3, 4, 5, 1, allowed = false)
    }
}
