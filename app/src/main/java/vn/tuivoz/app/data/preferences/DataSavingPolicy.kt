/** Resolves data-saving mode and its foreground refresh cadence. */
package vn.tuivoz.app.data.preferences

object DataSavingPolicy {
    const val NORMAL_REFRESH_MILLIS = 60_000L
    const val SAVING_REFRESH_MILLIS = 5 * 60_000L

    fun enabled(mode: String, systemSaver: Boolean, cellular: Boolean, downstreamKbps: Int): Boolean = when (mode) {
        "on" -> true
        "off" -> false
        else -> systemSaver || cellular || downstreamKbps in 1..200
    }

    fun refreshIntervalMillis(enabled: Boolean): Long = if (enabled) SAVING_REFRESH_MILLIS else NORMAL_REFRESH_MILLIS
}
