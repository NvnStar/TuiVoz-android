/** Unit coverage for display-only anonymous identity settings. */
package vn.tuivoz.app.data.preferences

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnonymousIdentityTest {
    @Test fun hideReplyOnlyRemovesTheReplyActionInHideMode() {
        assertEquals(false, AnonymousIdentity.shouldShowReply("hide", true))
        assertEquals(true, AnonymousIdentity.shouldShowReply("hide", false))
        assertEquals(true, AnonymousIdentity.shouldShowReply("mimic", true))
        assertEquals(true, AnonymousIdentity.shouldShowReply("off", true))
    }

    @Test fun displayModesOnlyReplaceThePresentedName() {
        assertEquals("Real account", AnonymousIdentity.displayName("off", "Real account", "Alias"))
        assertEquals("Thành viên", AnonymousIdentity.displayName("hide", "Real account", "Alias"))
        assertEquals("Alias", AnonymousIdentity.displayName("mimic", "Real account", " Alias "))
        assertEquals("Thành viên", AnonymousIdentity.displayName("mimic", "Real account", " "))
    }

    @Test fun mimicAvatarAcceptsOnlySafeHttpsUrls() {
        assertEquals("https://cdn.example/avatar.png", AnonymousIdentity.safeAvatarUrl("https://cdn.example/avatar.png"))
        assertNull(AnonymousIdentity.safeAvatarUrl("http://cdn.example/avatar.png"))
        assertNull(AnonymousIdentity.safeAvatarUrl("javascript:alert(1)"))
        assertNull(AnonymousIdentity.safeAvatarUrl("https://user:pass@cdn.example/avatar.png"))
        assertTrue(AnonymousIdentity.safeAvatarUrl("").isNullOrEmpty())
    }
}
