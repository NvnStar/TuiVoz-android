/** Width decisions shared by adaptive native content layouts. */
package vn.tuivoz.app.ui

object AdaptiveLayoutPolicy {
    const val NAVIGATION_RAIL_WIDTH_DP = 600f
    const val FORUM_TWO_PANE_WIDTH_DP = 720f
    const val CONTENT_TWO_PANE_WIDTH_DP = 840f

    fun usesNavigationRail(windowWidthDp: Float): Boolean =
        windowWidthDp >= NAVIGATION_RAIL_WIDTH_DP

    fun forumUsesTwoPane(availableWidthDp: Float): Boolean =
        availableWidthDp >= FORUM_TWO_PANE_WIDTH_DP

    fun profileUsesTwoPane(availableWidthDp: Float): Boolean =
        availableWidthDp >= CONTENT_TWO_PANE_WIDTH_DP
}
