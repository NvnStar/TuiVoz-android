package vn.tuivoz.app.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ForumMotionTest {
    @Test fun roleTimingsAndBackTravel() {
        assertEquals(ForumMotion.Off, effectiveForumMotion("standard", true))
        assertEquals(listOf(180, 80, 0), ForumMotion.entries.map { it.contentDurationMillis })
        assertEquals(listOf(140, 80, 0), ForumMotion.entries.map { it.quickDurationMillis })
        assertEquals(listOf(250, 100, 0), ForumMotion.entries.map { it.navigationDurationMillis(true) })
        assertEquals(200, DISCLOSURE_MS)
        assertEquals(80, PRESS_MS)
        assertNull(ForumMotion.Minimal.sizeSpec)
        assertNull(ForumMotion.Off.sizeSpec)
        check(backCurve.transform(.15f) > .15f)
        check((0..100).map { backCurve.transform(it / 100f) }.zipWithNext().all { (a, b) -> a <= b })
    }

    @Test fun selectionReversesBeforeReadyAndNeverReplays() {
        val state = PageMotionState()
        state.select(0, 2)
        state.select(2, 1)
        assertNull(state.intentFor(2))
        assertEquals(PageMotionIntent(1, -1), state.intentFor(1))
        state.commit(1)
        assertNull(state.intentFor(1))
        state.select(1, 2)
        state.cancel()
        assertNull(state.intentFor(2))
    }
    @Test fun savedModeAndSystemOverrideResolveIndependently() {
        assertEquals(ForumMotion.Off, effectiveForumMotion(null, systemOff = false))
        assertEquals(ForumMotion.Off, effectiveForumMotion("off", systemOff = false))
        assertEquals(ForumMotion.Off, effectiveForumMotion("minimal", systemOff = true))
        assertEquals(ForumMotion.Minimal, effectiveForumMotion("minimal", systemOff = false))
        assertEquals(ForumMotion.Standard, effectiveForumMotion("standard", systemOff = false))
        assertEquals(300, ForumMotion.Standard.navigationDurationMillis(pop = false))
        assertEquals(250, ForumMotion.Standard.navigationDurationMillis(pop = true))
    }

    @Test fun onlyExplicitTargetCanAnimateAndItCommitsOnce() {
        val tracker = PageMotionState()
        tracker.request(4)
        assertNull(tracker.intentFor(4))
        tracker.commit(2)
        tracker.request(4)
        assertNull(tracker.intentFor(3))
        assertEquals(PageMotionIntent(4, 1), tracker.intentFor(4))
        tracker.commit(4)
        assertNull(tracker.intentFor(4))
        tracker.request(4)
        assertNull(tracker.intentFor(4))
        tracker.request(1)
        assertEquals(PageMotionIntent(1, -1), tracker.intentFor(1))
        tracker.cancel()
        assertNull(tracker.intentFor(1))
    }

    @Test fun selectionSettlementAndPolicyEndpoints() {
        assertEquals(listOf(200, 80, 0), ForumMotion.entries.map { it.selectionDurationMillis(200) })
        assertEquals(listOf(180, 80, 0), ForumMotion.entries.map { it.selectionDurationMillis(180) })
        assertEquals(120, ForumMotion.Standard.settlementMillis(complete = true, progress = 0f))
        assertEquals(90, ForumMotion.Standard.settlementMillis(complete = true, progress = .25f))
        assertEquals(35, ForumMotion.Standard.settlementMillis(complete = false, progress = .25f))
        assertEquals(140, ForumMotion.Standard.settlementMillis(complete = false, progress = 1f))
        assertEquals(80, ForumMotion.Minimal.settlementMillis(complete = true, progress = 0f))
        assertEquals(60, ForumMotion.Minimal.settlementMillis(complete = true, progress = .25f))
        assertEquals(20, ForumMotion.Minimal.settlementMillis(complete = false, progress = .25f))
        assertEquals(0, ForumMotion.Off.settlementMillis(complete = true, progress = 0f))
        assertEquals(0, ForumMotion.Standard.settlementMillis(complete = true, progress = 2f))
        assertEquals(0, ForumMotion.Standard.settlementMillis(complete = false, progress = -1f))
    }

    @Test fun unchangedEarlierPageNeedsNoEntranceAfterPendingRequest() {
        val state = PageMotionState()
        state.commit(0)
        state.select(0, 2)
        state.select(2, 0)
        assertNull(state.intentFor(0))
        state.request(2)
        state.request(0)
        assertNull(state.intentFor(0))
        state.request(2)
        state.select(0, 1)
        assertNull(state.intentFor(2))
        assertEquals(PageMotionIntent(1, 1), state.intentFor(1))
    }

    @Test fun pageDirectionMirrorsInRtl() {
        val later = PageMotionIntent(2, 1)
        val earlier = PageMotionIntent(1, -1)
        assertEquals(24f, later.offset(24f, rtl = false))
        assertEquals(-24f, later.offset(24f, rtl = true))
        assertEquals(-24f, earlier.offset(24f, rtl = false))
        assertEquals(24f, earlier.offset(24f, rtl = true))
    }
}
