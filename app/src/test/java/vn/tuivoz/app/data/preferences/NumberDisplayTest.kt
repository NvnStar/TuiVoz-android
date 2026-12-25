/** Unit coverage for compact and full count formatting. */
package vn.tuivoz.app.data.preferences

import org.junit.Assert.assertEquals
import org.junit.Test

class NumberDisplayTest {
    @Test fun defaultAndThreadModesUseCompactCountsOutsideThreads() {
        assertEquals("12K", NumberDisplay.format("12345", "off", "profile"))
        assertEquals("12K", NumberDisplay.format("12345", "thread", "profile"))
        assertEquals("12,345", NumberDisplay.format("12345", "thread", "thread"))
    }

    @Test fun allModeUsesGroupedFullCountAndSmallCountsStayUnchanged() {
        assertEquals("1,234,567", NumberDisplay.format("1234567", "all", "profile"))
        assertEquals("999", NumberDisplay.format("999", "off", "profile"))
        assertEquals("0", NumberDisplay.format("invalid", "all", "profile"))
    }
}
