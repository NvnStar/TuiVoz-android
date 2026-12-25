/** Room operations for scoped read snapshots and bounded LRU eviction. */
package vn.tuivoz.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface ReadCacheDao {
    @Query("SELECT * FROM read_cache WHERE key = :key")
    suspend fun get(key: String): ReadCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(entity: ReadCacheEntity)

    @Query("UPDATE read_cache SET lastAccessAt = :at WHERE key = :key")
    suspend fun touch(key: String, at: Long)

    @Query("SELECT * FROM read_cache ORDER BY lastAccessAt ASC")
    suspend fun all(): List<ReadCacheEntity>

    @Query("SELECT key, kind, fetchedAt, lastAccessAt, sizeBytes FROM read_cache ORDER BY lastAccessAt ASC")
    suspend fun allMeta(): List<ReadCacheMeta>

    @Query("DELETE FROM read_cache WHERE key = :key")
    suspend fun delete(key: String)

    @Query("DELETE FROM read_cache WHERE key IN (:keys)")
    suspend fun deleteKeys(keys: List<String>)

    @Query("DELETE FROM read_cache WHERE origin = :origin AND accountScope = :account AND kind = :kind AND resourceId = :resourceId")
    suspend fun deleteResource(origin: String, account: String, kind: String, resourceId: String)

    @Query("DELETE FROM read_cache WHERE origin = :origin AND accountScope = :account AND kind = :kind AND resourceId = :resourceId AND page = :page")
    suspend fun deletePage(origin: String, account: String, kind: String, resourceId: String, page: Int)

    @Query("DELETE FROM read_cache WHERE origin = :origin AND accountScope = :account AND kind = :kind")
    suspend fun deleteScopeKind(origin: String, account: String, kind: String)

    @Query("DELETE FROM read_cache WHERE origin = :origin AND accountScope = :account")
    suspend fun deleteScope(origin: String, account: String)

    @Query("DELETE FROM read_cache WHERE origin = :origin")
    suspend fun deleteOrigin(origin: String)

    @Query("DELETE FROM read_cache WHERE origin = :origin AND kind = :kind")
    suspend fun deleteOriginKind(origin: String, kind: String)

    @Query("DELETE FROM read_cache WHERE origin = :origin AND accountScope != 'public'")
    suspend fun deleteViewerScopes(origin: String)

    @Query("DELETE FROM read_cache")
    suspend fun deleteAll()

    @Query("SELECT COALESCE(SUM(sizeBytes), 0) FROM read_cache")
    suspend fun totalBytes(): Long

    @Query("SELECT COUNT(*) FROM read_cache")
    suspend fun count(): Int

    @Query("SELECT COALESCE(SUM(sizeBytes), 0) FROM read_cache WHERE origin = :origin")
    suspend fun totalBytesByOrigin(origin: String): Long

    @Query("SELECT COUNT(*) FROM read_cache WHERE origin = :origin")
    suspend fun countByOrigin(origin: String): Int

    @Query("SELECT COALESCE(SUM(sizeBytes), 0) FROM read_cache WHERE origin = :origin AND accountScope = :account")
    suspend fun totalBytesByScope(origin: String, account: String): Long

    @Query("SELECT COUNT(*) AS count, COALESCE(SUM(sizeBytes), 0) AS sizeBytes FROM read_cache WHERE origin = :origin AND accountScope = :account")
    suspend fun statsForScope(origin: String, account: String): ReadCacheTotals
}
