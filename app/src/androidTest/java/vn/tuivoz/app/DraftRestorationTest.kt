/** Room draft restoration across database reopen with account isolation. */
package vn.tuivoz.app

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import vn.tuivoz.app.data.local.AppDatabase
import vn.tuivoz.app.data.local.DraftRepository
import vn.tuivoz.app.data.local.DraftConflictException

class DraftRestorationTest {
    @Test fun staleEditorsCannotReplaceOrDiscardAnOwnedClaimAfterDatabaseReopen() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "test-draft-conflict-${java.util.UUID.randomUUID()}.db"
        var database = Room.databaseBuilder(context, AppDatabase::class.java, name).build()
        fun repository(origin: String = "first") = DraftRepository(database.drafts(), namespace = origin,
            transaction = { block -> database.withTransaction { block() } }, now = { 1_700_000_000_000 })
        try {
            val first = repository()
            first.save(7, "reply", "12", "original")
            val owner = first.restoreSnapshot(7, "reply", "12")
            val stale = repository().restoreSnapshot(7, "reply", "12")
            val pending = first.save(7, "reply", "12", "pending send", owner)
            assertTrue(pending.effective!!.updatedAt > owner.effective!!.updatedAt)
            assertTrue(runCatching { repository().save(7, "reply", "12", "stale upload claim", stale) }.exceptionOrNull() is DraftConflictException)
            first.save(8, "reply", "12", "other account")
            first.save(7, "reply", "13", "other destination")
            repository("second").save(7, "reply", "12", "other origin")
            database.close()
            database = Room.databaseBuilder(context, AppDatabase::class.java, name).build()
            val reopened = repository()
            assertTrue(runCatching { reopened.save(7, "reply", "12", "stale send claim", stale) }.exceptionOrNull() is DraftConflictException)
            assertTrue(runCatching { reopened.discard(7, "reply", "12", stale) }.exceptionOrNull() is DraftConflictException)
            assertEquals("pending send", reopened.restore(7, "reply", "12"))
            reopened.sent(7, "reply", "12", pending)
            assertNull(reopened.restore(7, "reply", "12"))
            assertEquals("other account", reopened.restore(8, "reply", "12"))
            assertEquals("other destination", reopened.restore(7, "reply", "13"))
            assertEquals("other origin", repository("second").restore(7, "reply", "12"))
        } finally { database.close(); context.deleteDatabase(name) }
    }

    @Test fun persistsDraftAndClearsOnlyTheSentAccount() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "test-draft-${java.util.UUID.randomUUID()}.db"
        var database = Room.databaseBuilder(context, AppDatabase::class.java, name).build()
        try {
            DraftRepository(database.drafts()).save(7, "reply", "12", "restored text")
            DraftRepository(database.drafts()).save(8, "reply", "12", "other account")
            database.close()
            database = Room.databaseBuilder(context, AppDatabase::class.java, name).build()
            val repository = DraftRepository(database.drafts())
            assertEquals("restored text", repository.restore(7, "reply", "12"))
            repository.sent(7, "reply", "12")
            assertNull(repository.restore(7, "reply", "12"))
            assertEquals("other account", repository.restore(8, "reply", "12"))
        } finally { database.close(); context.deleteDatabase(name) }
    }
}
