/** A persisted composition keyed by account and destination. */
package vn.tuivoz.app.data.local

import androidx.room.Entity

@Entity(tableName = "drafts", primaryKeys = ["accountId", "kind", "destinationId"])
data class DraftEntity(val accountId: Long, val kind: String, val destinationId: String, val text: String, val updatedAt: Long)
