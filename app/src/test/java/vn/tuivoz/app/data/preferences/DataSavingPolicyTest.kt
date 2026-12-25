/** Unit coverage for Android data-saving mode resolution. */
package vn.tuivoz.app.data.preferences

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DataSavingPolicyTest {
    @Test fun explicitModesOverrideDeviceNetworkSignals() {
        assertTrue(DataSavingPolicy.enabled("on", false, false, 10_000))
        assertFalse(DataSavingPolicy.enabled("off", true, true, 100))
    }

    @Test fun automaticModeFollowsSaverCellularAndSlowNetworkSignals() {
        assertTrue(DataSavingPolicy.enabled("auto", true, false, 10_000))
        assertTrue(DataSavingPolicy.enabled("auto", false, true, 10_000))
        assertTrue(DataSavingPolicy.enabled("auto", false, false, 200))
        assertFalse(DataSavingPolicy.enabled("auto", false, false, 201))
        assertFalse(DataSavingPolicy.enabled("auto", false, false, 0))
    }

    @Test fun dataSavingReducesForegroundRefreshFrequency() {
        assertEquals(60_000L, DataSavingPolicy.refreshIntervalMillis(false))
        assertEquals(300_000L, DataSavingPolicy.refreshIntervalMillis(true))
    }
}
