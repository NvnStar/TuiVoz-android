package vn.tuivoz.app.data.cache

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.tuivoz.app.data.local.ReadCacheDao
import vn.tuivoz.app.data.local.ReadCacheEntity
import vn.tuivoz.app.data.local.ReadCacheMeta
import vn.tuivoz.app.data.local.ReadCacheTotals

/** Pure policy, scoping, freshness, invalidation and LRU eviction checks. */
class CachePolicyTest {
    private class FakeDao : ReadCacheDao {
        val rows = linkedMapOf<String, ReadCacheEntity>()
        override suspend fun get(key: String) = rows[key]
        override suspend fun put(entity: ReadCacheEntity) { rows[entity.key] = entity }
        override suspend fun touch(key: String, at: Long) {
            rows[key]?.let { rows[key] = it.copy(lastAccessAt = at) }
        }
        override suspend fun all() = rows.values.sortedBy { it.lastAccessAt }.toList()
        override suspend fun allMeta() = rows.values.sortedBy { it.lastAccessAt }.map {
            ReadCacheMeta(it.key, it.kind, it.fetchedAt, it.lastAccessAt, it.sizeBytes)
        }
        override suspend fun statsForScope(origin: String, account: String): ReadCacheTotals {
            val scoped = rows.values.filter { it.origin == origin && it.accountScope == account }
            return ReadCacheTotals(scoped.size, scoped.sumOf { it.sizeBytes })
        }
        override suspend fun delete(key: String) { rows.remove(key) }
        override suspend fun deleteKeys(keys: List<String>) { keys.forEach(rows::remove) }
        override suspend fun deleteResource(origin: String, account: String, kind: String, resourceId: String) {
            rows.entries.removeIf { it.value.origin == origin && it.value.accountScope == account && it.value.kind == kind && it.value.resourceId == resourceId }
        }
        override suspend fun deletePage(origin: String, account: String, kind: String, resourceId: String, page: Int) {
            rows.values.removeIf { it.origin == origin && it.accountScope == account && it.kind == kind && it.resourceId == resourceId && it.page == page }
        }
        override suspend fun deleteScopeKind(origin: String, account: String, kind: String) {
            rows.values.removeIf { it.origin == origin && it.accountScope == account && it.kind == kind }
        }
        override suspend fun deleteScope(origin: String, account: String) {
            rows.values.removeIf { it.origin == origin && it.accountScope == account }
        }
        override suspend fun deleteOrigin(origin: String) { rows.values.removeIf { it.origin == origin } }
        override suspend fun deleteOriginKind(origin: String, kind: String) {
            rows.values.removeIf { it.origin == origin && it.kind == kind }
        }
        override suspend fun deleteViewerScopes(origin: String) {
            rows.values.removeIf { it.origin == origin && it.accountScope != "public" }
        }
        override suspend fun deleteAll() { rows.clear() }
        override suspend fun totalBytes() = rows.values.sumOf { it.sizeBytes }
        override suspend fun count() = rows.size
        override suspend fun totalBytesByOrigin(origin: String) = rows.values.filter { it.origin == origin }.sumOf { it.sizeBytes }
        override suspend fun countByOrigin(origin: String) = rows.values.count { it.origin == origin }
        override suspend fun totalBytesByScope(origin: String, account: String) =
            rows.values.filter { it.origin == origin && it.accountScope == account }.sumOf { it.sizeBytes }
    }

    @Test fun keysIncludeOriginAccountKindResourceAndPage() {
        val guest = CacheScope.guest("origin-a")
        val alice = CacheScope.account("origin-a", 7)
        val bob = CacheScope.account("origin-a", 8)
        val otherOrigin = CacheScope.account("origin-b", 7)
        val key = CachePolicy.cacheKey(guest, CacheKind.THREAD_LIST, "forum:1", 2)
        assertTrue(key.contains("origin-a"))
        assertTrue(key.contains("guest"))
        assertTrue(key.contains("forum:1"))
        assertTrue(key.contains("|2"))
        assertEquals(key, CachePolicy.cacheKey(guest, CacheKind.THREAD_LIST, "forum:1", 2))
        assertFalse(CachePolicy.cacheKey(alice, CacheKind.THREAD_PAGE, "9", 1) ==
            CachePolicy.cacheKey(bob, CacheKind.THREAD_PAGE, "9", 1))
        assertFalse(CachePolicy.cacheKey(alice, CacheKind.THREAD_PAGE, "9", 1) ==
            CachePolicy.cacheKey(otherOrigin, CacheKind.THREAD_PAGE, "9", 1))
    }

    @Test fun viewerScopeUsesGuestOnlyWhenNoTokenExists() {
        assertEquals("guest", CacheScope.viewer("o", null, hasSessionToken = false)?.accountScope)
        assertNull(CacheScope.viewer("o", null, hasSessionToken = true))
        assertEquals("user:42", CacheScope.viewer("o", 42, hasSessionToken = true)?.accountScope)
    }

    @Test fun freshnessAndRetentionWindowsMatchSpec() {
        val now = 1_000_000_000L
        assertTrue(CachePolicy.isFresh(CacheKind.THREAD_PAGE, now - 59_000, now))
        assertFalse(CachePolicy.isFresh(CacheKind.THREAD_PAGE, now - 60_000, now))
        assertTrue(CachePolicy.isRetained(CacheKind.THREAD_PAGE, now - 6L * 24 * 3600 * 1000, now))
        assertFalse(CachePolicy.isRetained(CacheKind.THREAD_PAGE, now - 8L * 24 * 3600 * 1000, now))
        assertTrue(CachePolicy.isFresh(CacheKind.DIRECTORY, now - 23L * 3600 * 1000, now))
        assertFalse(CachePolicy.isFresh(CacheKind.DIRECTORY, now - 25L * 3600 * 1000, now))
        assertTrue(CachePolicy.isFresh(CacheKind.REACTION_CATALOG, now - 6L * 24 * 3600 * 1000, now))
        assertTrue(CachePolicy.isFresh(CacheKind.SMILIES, now - 6L * 24 * 3600 * 1000, now))
        assertEquals(CachePolicy.MAX_BYTES, 50L * 1024 * 1024)
        assertEquals(CachePolicy.MAX_ENTRIES, 500)
    }

    @Test fun repositorySeparatesAccountsAndInvalidatesScopedEntries() = runBlocking {
        val dao = FakeDao()
        var now = 100_000L
        val repo = ReadCacheRepository(dao, clock = { now })
        val alice = CacheScope.account("origin-a", 1)
        val bob = CacheScope.account("origin-a", 2)
        repo.put(alice, CacheKind.THREAD_PAGE, "5", "alice-page", page = 1, now = now)
        repo.put(bob, CacheKind.THREAD_PAGE, "5", "bob-page", page = 1, now = now)
        repo.put(CacheScope.public("origin-a"), CacheKind.DIRECTORY, "nodes", "public-dir", now = now)
        assertEquals("alice-page", repo.read(alice, CacheKind.THREAD_PAGE, "5")?.payload)
        assertEquals("bob-page", repo.read(bob, CacheKind.THREAD_PAGE, "5")?.payload)
        // A fresh viewer entry is served without network.
        var fetched = 0
        val fresh = repo.load(alice, CacheKind.THREAD_PAGE, "5") {
            fetched++
            "network"
        }
        assertEquals("alice-page", fresh.payload)
        assertEquals(0, fetched)
        // Clearing one account leaves other account and public entries untouched.
        repo.clearViewerScopes("origin-a")
        assertNull(repo.read(alice, CacheKind.THREAD_PAGE, "5"))
        assertNull(repo.read(bob, CacheKind.THREAD_PAGE, "5"))
        assertNotNull(repo.read(CacheScope.public("origin-a"), CacheKind.DIRECTORY, "nodes"))
        // Forced refresh bypasses freshness and updates atomically.
        repo.put(alice, CacheKind.THREAD_PAGE, "5", "old", now = now)
        val forced = repo.load(alice, CacheKind.THREAD_PAGE, "5", force = true) { "new" }
        assertEquals("new", forced.payload)
        assertEquals("new", repo.read(alice, CacheKind.THREAD_PAGE, "5")?.payload)
        repo.invalidate(alice, CacheKind.THREAD_PAGE, "5")
        assertNull(repo.read(alice, CacheKind.THREAD_PAGE, "5"))
    }

    @Test fun staleEntryRefreshesSilentlyAndSurvivesOfflineFailure() = runBlocking {
        val dao = FakeDao()
        var now = 100_000L
        val repo = ReadCacheRepository(dao, clock = { now })
        val scope = CacheScope.guest("origin-a")
        repo.put(scope, CacheKind.THREAD_PAGE, "8", "cached", now = now)
        now += 61_000L
        var emitted: String? = null
        val success = repo.load(scope, CacheKind.THREAD_PAGE, "8", onCached = { emitted = it.payload }) { "fresh" }
        assertEquals("cached", emitted)
        assertEquals("fresh", success.payload)
        assertEquals(false, success.stale)
        // Now stale again, and network fails: keep cached payload with error flag.
        now += 61_000L
        val failed = repo.load(scope, CacheKind.THREAD_PAGE, "8") { error("offline") }
        assertEquals("fresh", failed.payload)
        assertTrue(failed.fromCache)
        assertTrue(failed.stale)
        assertNotNull(failed.error)
    }

    @Test fun evictionEnforcesByteAndEntryLimitsByLeastRecentlyUsed() = runBlocking {
        val dao = FakeDao()
        var now = 1000L
        val repo = ReadCacheRepository(dao, clock = { now }, maxBytes = 12, maxEntries = 5)
        val scope = CacheScope.public("origin-a")
        repo.put(scope, CacheKind.SMILIES, "a", "1234", now = now)
        now += 1
        repo.put(scope, CacheKind.SMILIES, "b", "1234", now = now)
        now += 1
        repo.put(scope, CacheKind.SMILIES, "c", "1234", now = now)
        // Touch "a" so "b" becomes least recently used; adding "d" evicts past 10 bytes.
        repo.read(scope, CacheKind.SMILIES, "a", now = now + 1)
        repo.put(scope, CacheKind.SMILIES, "d", "1234", now = now + 2)
        assertNotNull(repo.read(scope, CacheKind.SMILIES, "a", now = now + 3))
        assertNull(repo.read(scope, CacheKind.SMILIES, "b", now = now + 3))
        assertTrue(dao.totalBytes() <= 12)
        // Entry-count pruning.
        val many = ReadCacheRepository(FakeDao(), clock = { now }, maxEntries = 2)
        many.put(scope, CacheKind.SMILIES, "1", "x", now = now)
        now++
        many.put(scope, CacheKind.SMILIES, "2", "x", now = now)
        now++
        many.put(scope, CacheKind.SMILIES, "3", "x", now = now)
        assertEquals(2, many.stats().count)
    }

    @Test fun expiredEntriesArePrunedOnReadAndInit() = runBlocking {
        val dao = FakeDao()
        var now = 10L * 24 * 3600 * 1000
        val repo = ReadCacheRepository(dao, clock = { now })
        val scope = CacheScope.guest("origin-a")
        // Insert already-expired entry directly to simulate restart with old data.
        dao.put(ReadCacheEntity(CachePolicy.cacheKey(scope, CacheKind.THREAD_PAGE, "1", 1),
            scope.origin, scope.accountScope, CacheKind.THREAD_PAGE.value, "1", 1, "old",
            0L, 0L, 3))
        repo.prune(now)
        assertEquals(0, dao.count())
    }
}
