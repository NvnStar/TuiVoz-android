/** Breakpoint coverage for compact and expanded profile layouts. */
package vn.tuivoz.app.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveLayoutPolicyTest {
    @Test fun navigationRailStartsAtSixHundredDp() {
        assertFalse(AdaptiveLayoutPolicy.usesNavigationRail(599.9f))
        assertTrue(AdaptiveLayoutPolicy.usesNavigationRail(600f))
    }

    @Test fun forumTwoPaneStartsAtSevenTwentyDp() {
        assertFalse(AdaptiveLayoutPolicy.forumUsesTwoPane(719.9f))
        assertTrue(AdaptiveLayoutPolicy.forumUsesTwoPane(720f))
    }

    @Test fun profileUsesTwoPanesAtExpandedWidth() {
        assertFalse(AdaptiveLayoutPolicy.profileUsesTwoPane(839.9f))
        assertTrue(AdaptiveLayoutPolicy.profileUsesTwoPane(840f))
        assertTrue(AdaptiveLayoutPolicy.profileUsesTwoPane(1200f))
    }
}
