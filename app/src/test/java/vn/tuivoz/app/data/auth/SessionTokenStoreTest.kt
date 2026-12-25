package vn.tuivoz.app.data.auth

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class SessionTokenStoreTest {
    private class Storage(var value: String? = null) : SessionTokenStorage {
        override fun read() = value
        override fun write(value: String?) { this.value = value }
    }

    @Test fun migratesLegacyCookieAndDiscardsAttributes() {
        val storage = Storage("https://proxy.test:443\nfixture\nvoz_session=opaque-token; Path=/; Secure; HttpOnly")
        val store = SessionTokenStore(storage, "https://proxy.test".toHttpUrl())
        assertEquals("opaque-token", store.read())
        assertEquals("https://proxy.test:443\nfixture\nopaque-token", storage.value)
    }

    @Test fun activationAndOriginAreScoped() {
        val storage = Storage()
        val first = SessionTokenStore(storage, "https://first.test".toHttpUrl(), "old")
        val current = SessionTokenStore(storage, "https://first.test".toHttpUrl(), "current")
        first.update("old-token")
        assertNull(current.read())
        first.retire()
        current.update("current-token")
        first.update("late-token")
        assertEquals("current-token", current.read())
    }

    @Test fun clearIsLocalAndRetireBlocksLateWrites() {
        val storage = Storage()
        val store = SessionTokenStore(storage, "https://proxy.test".toHttpUrl())
        store.update("token")
        store.clear()
        assertNull(store.read())
        store.retire()
        store.update("late")
        assertNull(store.read())
    }

    @Test fun snapshotsRejectLateRotationsAndTokenBoundIsNamed() {
        val storage = Storage()
        val store = SessionTokenStore(storage, "https://proxy.test".toHttpUrl())
        store.update("A")
        val snapshot = store.snapshot()
        store.update("B")
        assertFalse(store.accept(snapshot, "late-token"))
        assertEquals("B", store.read())
        assertTrue(SessionTokenStore.validToken("x".repeat(4_267)))
        assertTrue(SessionTokenStore.validToken("x".repeat(5_067)))
        assertTrue(SessionTokenStore.validToken("x".repeat(SessionTokenStore.MAX_TOKEN_CHARS)))
        assertFalse(SessionTokenStore.validToken("x".repeat(SessionTokenStore.MAX_TOKEN_CHARS + 1)))
    }

    @Test fun transitionInvalidatesSnapshotsAndRetirementWins() {
        val storage = Storage()
        val store = SessionTokenStore(storage, "https://proxy.test".toHttpUrl())
        store.update("A")
        val before = store.snapshot()
        store.transition { transition ->
            assertFalse(store.accept(before, "stale"))
            assertTrue(store.accept(transition, "B"))
        }
        store.retire()
        assertNull(store.read())
    }
}
