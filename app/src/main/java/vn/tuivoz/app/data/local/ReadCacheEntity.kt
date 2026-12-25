/** Persisted API read snapshot. Drafts stay in their own account-scoped table. */
package vn.tuivoz.app.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "read_cache",
    indices = [
        Index("origin"),
        Index("accountScope"),
        Index("kind"),
        Index("lastAccessAt"),
        Index("fetchedAt"),
        Index(value = ["origin", "accountScope", "kind", "resourceId", "page"], unique = true)
    ]
)
data class ReadCacheEntity(
    @PrimaryKey val key: String,
    val origin: String,
    val accountScope: String,
    val kind: String,
    val resourceId: String,
    val page: Int,
    val payload: String,
    val fetchedAt: Long,
    val lastAccessAt: Long,
    val sizeBytes: Long
)

/** Lightweight projection used by pruning and statistics without loading payloads. */
data class ReadCacheMeta(
    val key: String,
    val kind: String,
    val fetchedAt: Long,
    val lastAccessAt: Long,
    val sizeBytes: Long
)

data class ReadCacheTotals(val count: Int, val sizeBytes: Long)
