/** Enforces draft expiry, ownership, and guarded editor revisions. */
package vn.tuivoz.app.data.local

data class DraftSnapshot(
    val scoped: DraftEntity?,
    val legacy: DraftEntity?,
    val effective: DraftEntity?
)

internal class DraftConflictException : IllegalStateException("Bản nháp đã thay đổi ở nơi khác.")

class DraftRepository(
    private val dao: DraftDao,
    private val namespace: String? = null,
    private val legacyOwner: suspend () -> String? = { null },
    private val transaction: suspend (suspend () -> Unit) -> Unit = { it() },
    private val now: () -> Long = System::currentTimeMillis
) {
    private fun scoped(kind: String) = namespace?.let { "$it:$kind" } ?: kind
    private fun cleared(kind: String) = "cleared:${scoped(kind)}"

    private fun fresh(row: DraftEntity?): DraftEntity? =
        row?.takeIf { it.updatedAt >= now() - THIRTY_DAYS }

    private suspend fun snapshot(account: Long, kind: String, destination: String): DraftSnapshot {
        val scoped = fresh(dao.get(account, scoped(kind), destination))
        val legacy = if (namespace == null || get(account, cleared(kind), destination) != null) null
        else fresh(dao.get(account, kind, destination))
        val effective = scoped ?: if (ownsLegacy()) legacy else null
        return DraftSnapshot(scoped, legacy, effective)
    }

    private suspend fun get(account: Long, kind: String, destination: String) =
        fresh(dao.get(account, kind, destination))?.text

    suspend fun restoreSnapshot(account: Long, kind: String, destination: String): DraftSnapshot =
        snapshot(account, kind, destination)

    suspend fun restore(account: Long, kind: String, destination: String): String? =
        restoreSnapshot(account, kind, destination).effective?.text

    suspend fun canAssociate(account: Long, kind: String, destination: String): Boolean =
        namespace != null && legacyOwner() == null &&
            get(account, scoped(kind), destination) == null && legacy(account, kind, destination) != null

    private suspend fun legacy(account: Long, kind: String, destination: String): String? =
        if (get(account, cleared(kind), destination) == null) get(account, kind, destination) else null

    private suspend fun ownsLegacy() = namespace != null && legacyOwner() == namespace

    private fun nextTimestamp(current: DraftSnapshot): Long {
        val floor = listOfNotNull(current.scoped?.updatedAt, current.legacy?.updatedAt)
            .maxOrNull()?.let { if (it == Long.MAX_VALUE) it else it + 1 } ?: Long.MIN_VALUE
        return maxOf(now(), floor)
    }

    /** Saves only when [expected] still describes the effective rows read by this editor. */
    suspend fun save(
        account: Long,
        kind: String,
        destination: String,
        text: String,
        expected: DraftSnapshot? = null
    ): DraftSnapshot {
        var result: DraftSnapshot? = null
        transaction {
            val current = snapshot(account, kind, destination)
            if (expected != null && expected != current) throw DraftConflictException()
            val removeLegacy = ownsLegacy()
            dao.put(DraftEntity(account, scoped(kind), destination, text, nextTimestamp(current)))
            if (removeLegacy) dao.delete(account, kind, destination)
            result = snapshot(account, kind, destination)
        }
        return requireNotNull(result)
    }

    suspend fun sent(
        account: Long,
        kind: String,
        destination: String,
        expected: DraftSnapshot? = null
    ): DraftSnapshot = discard(account, kind, destination, expected)

    suspend fun discard(
        account: Long,
        kind: String,
        destination: String,
        expected: DraftSnapshot? = null
    ): DraftSnapshot {
        var result: DraftSnapshot? = null
        transaction {
            val current = snapshot(account, kind, destination)
            if (expected != null && expected != current) throw DraftConflictException()
            val removeLegacy = ownsLegacy()
            dao.delete(account, scoped(kind), destination)
            if (removeLegacy) dao.delete(account, kind, destination)
            else if (namespace != null && current.legacy != null) {
                // Preserve the unassigned row for its owner, but never resurrect it on this origin.
                dao.put(DraftEntity(account, cleared(kind), destination, "", nextTimestamp(current)))
            }
            result = snapshot(account, kind, destination)
        }
        return requireNotNull(result)
    }

    suspend fun cleanup() = dao.expire(now() - THIRTY_DAYS)

    companion object {
        const val THIRTY_DAYS = 30L * 24 * 60 * 60 * 1000
    }
}
