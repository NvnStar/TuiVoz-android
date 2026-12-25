/** Draft isolation, restart restoration, expiry, and removal behavior. */
package vn.tuivoz.app.data.local

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class DraftRepositoryTest {
    private class MemoryDao : DraftDao {
        val rows = mutableMapOf<Triple<Long, String, String>, DraftEntity>()
        override suspend fun get(account: Long, kind: String, destination: String) = rows[Triple(account, kind, destination)]
        override suspend fun put(draft: DraftEntity) { rows[Triple(draft.accountId, draft.kind, draft.destinationId)] = draft }
        override suspend fun delete(account: Long, kind: String, destination: String) { rows.remove(Triple(account, kind, destination)) }
        override suspend fun expire(cutoff: Long) { rows.entries.removeAll { it.value.updatedAt < cutoff } }
    }

    @Test fun restoresAcrossRepositoryRecreationWithoutMixingAccountsOrDestinations() = runBlocking {
        val dao = MemoryDao()
        val repository = DraftRepository(dao) { 100 }
        repository.save(1, "thread", "10", "first")
        repository.save(2, "thread", "10", "second")
        repository.save(1, "conversation", "10", "private")
        repository.save(1, "thread", "20", "another thread")
        val restarted = DraftRepository(dao) { 101 }
        assertEquals("first", restarted.restore(1, "thread", "10"))
        assertEquals("second", restarted.restore(2, "thread", "10"))
        assertEquals("private", restarted.restore(1, "conversation", "10"))
        assertEquals("another thread", restarted.restore(1, "thread", "20"))
        assertNull(restarted.restore(3, "thread", "10"))
    }

    @Test fun expiresAfterThirtyDaysAndCleanupRemovesOnlyExpiredRows() = runBlocking {
        val dao = MemoryDao()
        var now = 100L
        val repository = DraftRepository(dao) { now }
        repository.save(1, "thread", "10", "old")
        now += DraftRepository.THIRTY_DAYS
        assertEquals("old", repository.restore(1, "thread", "10"))
        now++
        assertNull(repository.restore(1, "thread", "10"))
        repository.save(2, "thread", "10", "fresh")
        repository.cleanup()
        assertEquals(1, dao.rows.size)
        assertEquals("fresh", repository.restore(2, "thread", "10"))
    }

    @Test fun removesOnlyExplicitlySentOrDiscardedDrafts() = runBlocking {
        val repository = DraftRepository(MemoryDao())
        repository.save(1, "thread", "10", "keep after a failed request")
        repository.save(2, "thread", "10", "other account")
        assertEquals("keep after a failed request", repository.restore(1, "thread", "10"))
        repository.sent(1, "thread", "10")
        assertNull(repository.restore(1, "thread", "10"))
        assertEquals("other account", repository.restore(2, "thread", "10"))
        repository.discard(2, "thread", "10")
        assertNull(repository.restore(2, "thread", "10"))
    }

    @Test fun isolatesPendingMarkersAndRequiresExplicitLegacyOwnership() = runBlocking {
        val dao = MemoryDao()
        var owner: String? = null
        val legacy = DraftRepository(dao) { 100 }
        val first = DraftRepository(dao, "first", { owner }) { 101 }
        val second = DraftRepository(dao, "second", { owner }) { 101 }
        legacy.save(7, "reply", "42", """{"message":"legacy","uploadPending":true}""")
        legacy.save(7, "reply", "43", "unassigned")
        first.save(7, "reply", "43", "new draft")
        first.discard(7, "reply", "43")
        assertEquals("unassigned", legacy.restore(7, "reply", "43"))
        assertTrue(second.canAssociate(7, "reply", "43"))
        assertTrue(first.canAssociate(7, "reply", "42"))
        assertFalse(first.canAssociate(8, "reply", "42"))
        assertNull(first.restore(7, "reply", "42"))
        owner = "first"
        assertNull(first.restore(7, "reply", "43"))
        assertEquals("""{"message":"legacy","uploadPending":true}""", first.restore(7, "reply", "42"))
        assertNull(second.restore(7, "reply", "42"))
        assertFalse(second.canAssociate(7, "reply", "42"))
        val pending = """{"message":"first","sendPending":true}"""
        first.save(7, "reply", "42", pending)
        second.save(7, "reply", "42", "second")
        assertEquals(pending, DraftRepository(dao, "first", { owner }) { 102 }.restore(7, "reply", "42"))
        first.sent(7, "reply", "42")
        assertNull(first.restore(7, "reply", "42"))
        assertEquals("second", second.restore(7, "reply", "42"))
    }

    @Test fun staleSnapshotsCannotReplaceOrDiscardANewerDraft() = runBlocking {
        val dao = MemoryDao()
        var clock = 100L
        val repository = DraftRepository(dao, now = { clock })
        repository.save(1, "reply", "42", "first")
        val firstEditor = repository.restoreSnapshot(1, "reply", "42")
        val secondEditor = repository.restoreSnapshot(1, "reply", "42")
        val newer = repository.save(1, "reply", "42", "second", firstEditor)
        assertEquals("second", newer.effective?.text)
        assertThrows(DraftConflictException::class.java) {
            runBlocking { repository.save(1, "reply", "42", "stale", secondEditor) }
        }
        assertThrows(DraftConflictException::class.java) {
            runBlocking { repository.discard(1, "reply", "42", secondEditor) }
        }
        assertEquals("second", repository.restore(1, "reply", "42"))
        clock = 101L
        repository.save(1, "reply", "42", "third", newer)
        assertEquals("third", repository.restore(1, "reply", "42"))
    }
}
