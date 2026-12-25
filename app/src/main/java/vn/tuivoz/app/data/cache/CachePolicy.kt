/** Pure cache keys, scopes, kinds, freshness and retention policy. */
package vn.tuivoz.app.data.cache

enum class CacheKind(val value: String, val freshForMillis: Long, val retainForMillis: Long) {
    DIRECTORY("directory", 24 * 60 * 60 * 1000L, 7 * 24 * 60 * 60 * 1000L),
    THREAD_LIST("thread_list", 60 * 1000L, 7 * 24 * 60 * 60 * 1000L),
    THREAD_PAGE("thread_page", 60 * 1000L, 7 * 24 * 60 * 60 * 1000L),
    REACTION_CATALOG("reaction_catalog", 7 * 24 * 60 * 60 * 1000L, 7 * 24 * 60 * 60 * 1000L),
    SMILIES("smilies", 7 * 24 * 60 * 60 * 1000L, 7 * 24 * 60 * 60 * 1000L);

    companion object {
        fun fromValue(value: String): CacheKind? = entries.firstOrNull { it.value == value }
    }
}

/**
 * Origin namespace plus account scope. Viewer-dependent entries use [GUEST] only when
 * there is no session token at all, and the verified `user:<id>` otherwise.
 */
data class CacheScope(val origin: String, val accountScope: String) {
    companion object {
        const val PUBLIC = "public"
        const val GUEST = "guest"
        const val PENDING = "pending"

        fun public(origin: String) = CacheScope(origin, PUBLIC)
        fun guest(origin: String) = CacheScope(origin, GUEST)
        fun account(origin: String, userId: Long): CacheScope {
            require(userId > 0) { "Verified account id required" }
            return CacheScope(origin, "user:$userId")
        }

        /**
         * Resolves a viewer-dependent scope. Returns null when a session token exists
         * but the verified account has not been resolved yet; guest data must never be
         * shown to a logged-in or still-verifying session.
         */
        fun viewer(origin: String, verifiedAccountId: Long?, hasSessionToken: Boolean): CacheScope? = when {
            verifiedAccountId != null && verifiedAccountId > 0 -> account(origin, verifiedAccountId)
            hasSessionToken -> null
            else -> guest(origin)
        }
    }
}

data class CacheKey(val scope: CacheScope, val kind: CacheKind, val resourceId: String, val page: Int) {
    val value: String get() = build(scope, kind, resourceId, page)

    companion object {
        fun build(scope: CacheScope, kind: CacheKind, resourceId: String, page: Int = 1): String =
            listOf(kind.value, scope.origin, scope.accountScope, resourceId, page.coerceAtLeast(1)).joinToString("|")
    }
}

object CachePolicy {
    const val MAX_BYTES: Long = 50L * 1024 * 1024
    const val MAX_ENTRIES: Int = 500
    const val IMAGE_DISK_MAX_BYTES: Long = 256L * 1024 * 1024
    const val IMAGE_MEMORY_MAX_BYTES: Long = 64L * 1024 * 1024

    fun cacheKey(scope: CacheScope, kind: CacheKind, resourceId: String, page: Int = 1): String =
        CacheKey.build(scope, kind, resourceId, page)

    fun ageMillis(fetchedAt: Long, now: Long): Long = (now - fetchedAt).coerceAtLeast(0)

    fun isFresh(kind: CacheKind, fetchedAt: Long, now: Long): Boolean {
        val age = ageMillis(fetchedAt, now)
        return age < kind.freshForMillis
    }

    fun isRetained(kind: CacheKind, fetchedAt: Long, now: Long): Boolean {
        if (fetchedAt > now) return true
        return ageMillis(fetchedAt, now) < kind.retainForMillis
    }
}
