/** Baseline, restart, account-switch and latest-message marker coverage. */
package vn.tuivoz.app.data.alerts

import org.junit.Assert.*
import org.junit.Test

class ForegroundUpdateMonitorTest {
    private fun item(id: String) = UnreadItem(id, "Activity", "inbox")
    @Test fun seedsThenAnnouncesEachNewItemOnceAcrossRestart() {
        val monitor = ForegroundUpdateMonitor()
        monitor.seed(1, null)
        assertTrue(monitor.update(1, listOf(item("a")), baseline = true).isEmpty())
        assertEquals(listOf(item("b")), monitor.update(1, listOf(item("a"), item("b"))))
        monitor.update(1, emptyList())
        assertTrue(monitor.update(1, listOf(item("b"))).isEmpty())
        val restarted = ForegroundUpdateMonitor()
        restarted.seed(1, monitor.cursor())
        assertTrue(restarted.update(1, listOf(item("b"))).isEmpty())
        assertTrue(restarted.update(2, listOf(item("c"))).isEmpty())
    }
    @Test fun failureBackoffDoublesFromBaseAndCapsAtFifteenMinutes() {
        assertEquals(60_000L, ForegroundUpdateMonitor.retryDelay(0, 0))
        assertEquals(60_000L, ForegroundUpdateMonitor.retryDelay(1_000, 0))
        assertEquals(120_000L, ForegroundUpdateMonitor.retryDelay(60_000, 1))
        assertEquals(240_000L, ForegroundUpdateMonitor.retryDelay(60_000, 2))
        assertEquals(900_000L, ForegroundUpdateMonitor.retryDelay(60_000, 20))
        assertEquals(600_000L, ForegroundUpdateMonitor.retryDelay(300_000, 1))
        assertEquals(900_000L, ForegroundUpdateMonitor.retryDelay(300_000, 2))
    }
    @Test fun countsUsePaginationAndConversationsRequireStableMarkers() {
        val snapshot = ForegroundUpdateMonitor.parse("""{"pagination":{"total":27},"conversations":[{"conversation_id":1,"last_message_id":3,"title":"Hi"},{"conversation_id":2,"last_message_date":123},{"conversation_id":3}]}""", true)
        assertEquals(27, snapshot.total)
        assertEquals(listOf("conversation:1:3", "conversation:2:123"), snapshot.items.map { it.id })
        val alerts = ForegroundUpdateMonitor.parse("""{"pagination":{"total":1},"alerts":[{"alert_id":7}]}""", false)
        assertEquals("alert:7", alerts.items.single().id)
    }
}
