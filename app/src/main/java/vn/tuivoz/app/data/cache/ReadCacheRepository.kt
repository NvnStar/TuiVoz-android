/** Scoped stale-while-revalidate read cache over Room with bounded LRU retention. */
package vn.tuivoz.app.data.cache

import kotlinx.coroutines.CancellationException
import vn.tuivoz.app.data.local.ReadCacheDao
import vn.tuivoz.app.data.local.ReadCacheEntity

class ReadCacheRepository(
    private val dao: ReadCacheDao,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val maxBytes: Long = CachePolicy.MAX_BYTES,
    private val maxEntries: Int = CachePolicy.MAX_ENTRIES
) {
    data class Snapshot(
        val payload: String,
        val fetchedAt: Long,
        val fresh: Boolean,
        val sizeBytes: Long
    )

    data class LoadResult(
        val payload: String,
        val fromCache: Boolean,
        val stale: Boolean,
        val error: Throwable? = null
    )

    data class Stats(val count: Int, val sizeBytes: Long)

    /** Reads a retained entry and updates its LRU access timestamp. */
    suspend fun read(
        scope: CacheScope,
        kind: CacheKind,
        resourceId: String,
        page: Int = 1,
        now: Long = clock()
    ): Snapshot? {
        val key = CachePolicy.cacheKey(scope, kind, resourceId, page)
        val entity = dao.get(key) ?: return null
        if (!CachePolicy.isRetained(kind, entity.fetchedAt, now)) {
            dao.delete(key)
            return null
        }
        dao.touch(key, now)
        return Snapshot(
            payload = entity.payload,
            fetchedAt = entity.fetchedAt,
            fresh = CachePolicy.isFresh(kind, entity.fetchedAt, now),
            sizeBytes = entity.sizeBytes
        )
    }

    /** Stores a fresh network snapshot and enforces retention/size limits. */
    suspend fun put(
        scope: CacheScope,
        kind: CacheKind,
        resourceId: String,
        payload: String,
        page: Int = 1,
        now: Long = clock()
    ) {
        val key = CachePolicy.cacheKey(scope, kind, resourceId, page)
        val size = payload.toByteArray(Charsets.UTF_8).size.toLong()
        dao.put(
            ReadCacheEntity(
                key = key,
                origin = scope.origin,
                accountScope = scope.accountScope,
                kind = kind.value,
                resourceId = resourceId,
                page = page.coerceAtLeast(1),
                payload = payload,
                fetchedAt = now,
                lastAccessAt = now,
                sizeBytes = size
            )
        )
        prune(now)
    }

    /**
     * Stale-while-revalidate read used by screens:
     * - delivers a retained entry to [onCached] immediately;
     * - skips the network while it is fresh unless [force] is true;
     * - refreshes stale content in place on success, or returns it with [LoadResult.error]
     *   on failure so the UI can keep showing content with a retry notice.
     */
    suspend fun load(
        scope: CacheScope,
        kind: CacheKind,
        resourceId: String,
        page: Int = 1,
        force: Boolean = false,
        onCached: suspend (Snapshot) -> Unit = {},
        fetch: suspend () -> String
    ): LoadResult {
        val now = clock()
        val cached = read(scope, kind, resourceId, page, now)
        if (cached != null) onCached(cached)
        if (cached != null && cached.fresh && !force) {
            return LoadResult(cached.payload, fromCache = true, stale = false)
        }
        return try {
            val fresh = fetch()
            put(scope, kind, resourceId, fresh, page, clock())
            LoadResult(fresh, fromCache = false, stale = false)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            if (cached != null) {
                LoadResult(cached.payload, fromCache = true, stale = true, error = failure)
            } else {
                throw failure
            }
        }
    }

    /** Invalidates one page, all pages of a resource, or a whole kind in a scope. */
    suspend fun invalidate(
        scope: CacheScope,
        kind: CacheKind,
        resourceId: String? = null,
        page: Int? = null
    ) {
        when {
            resourceId == null -> dao.deleteScopeKind(scope.origin, scope.accountScope, kind.value)
            page == null -> dao.deleteResource(scope.origin, scope.accountScope, kind.value, resourceId)
            else -> dao.deletePage(scope.origin, scope.accountScope, kind.value, resourceId, page)
        }
    }

    suspend fun invalidateKindAllAccounts(origin: String, kind: CacheKind) =
        dao.deleteOriginKind(origin, kind.value)

    suspend fun clearScope(scope: CacheScope) = dao.deleteScope(scope.origin, scope.accountScope)

    suspend fun clearOrigin(origin: String) = dao.deleteOrigin(origin)

    /** Called on logout/account switch/endpoint retirement: removes every viewer snapshot. */
    suspend fun clearViewerScopes(origin: String) = dao.deleteViewerScopes(origin)

    suspend fun clearAll() = dao.deleteAll()

    suspend fun stats(origin: String? = null): Stats = if (origin == null) {
        Stats(dao.count(), dao.totalBytes())
    } else {
        Stats(dao.countByOrigin(origin), dao.totalBytesByOrigin(origin))
    }

    suspend fun stats(scope: CacheScope): Stats {
        val totals = dao.statsForScope(scope.origin, scope.accountScope)
        return Stats(totals.count, totals.sizeBytes)
    }

    /** Prunes expired entries and LRU-evicts until both count and byte limits hold. */
    suspend fun prune(now: Long = clock()) {
        val all = dao.allMeta()
        val expired = all.filter { entity ->
            val kind = CacheKind.fromValue(entity.kind) ?: CacheKind.THREAD_LIST
            !CachePolicy.isRetained(kind, entity.fetchedAt, now)
        }
        val expiredKeys = expired.mapTo(hashSetOf()) { it.key }
        if (expiredKeys.isNotEmpty()) dao.deleteKeys(expired.map { it.key })
        val remaining = all.filterNot { it.key in expiredKeys }
        var bytes = remaining.sumOf { it.sizeBytes }
        var count = remaining.size
        val evict = mutableListOf<String>()
        for (entity in remaining) {
            if (count <= maxEntries && bytes <= maxBytes) break
            evict += entity.key
            count--
            bytes -= entity.sizeBytes
        }
        if (evict.isNotEmpty()) dao.deleteKeys(evict)
    }
}
