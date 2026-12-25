/** Applies the saved compact or full count preference by screen scope. */
package vn.tuivoz.app.data.preferences

import java.util.Locale

object NumberDisplay {
    fun format(value: String, mode: String, scope: String): String {
        val number = value.toLongOrNull() ?: return "0"
        if (mode == "all" || (mode == "thread" && scope == "thread")) return String.format(Locale.US, "%,d", number)
        return when {
            number >= 1_000_000 -> "${Math.round(number / 1_000_000.0)}M"
            number >= 1_000 -> "${Math.round(number / 1_000.0)}K"
            else -> number.toString()
        }
    }
}
