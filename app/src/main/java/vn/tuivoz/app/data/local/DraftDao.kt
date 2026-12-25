/** Room operations for destination-scoped drafts. */
package vn.tuivoz.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao interface DraftDao {
    @Query("SELECT * FROM drafts WHERE accountId=:account AND kind=:kind AND destinationId=:destination") suspend fun get(account: Long, kind: String, destination: String): DraftEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(draft: DraftEntity)
    @Query("DELETE FROM drafts WHERE accountId=:account AND kind=:kind AND destinationId=:destination") suspend fun delete(account: Long, kind: String, destination: String)
    @Query("DELETE FROM drafts WHERE updatedAt < :cutoff") suspend fun expire(cutoff: Long)
}
