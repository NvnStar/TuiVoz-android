/** Local database containing account-scoped drafts and read cache snapshots. */
package vn.tuivoz.app.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [DraftEntity::class, ReadCacheEntity::class], version = 2, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun drafts(): DraftDao
    abstract fun readCache(): ReadCacheDao

    companion object {
        /** Non-destructive 1 -> 2 migration: creates only read_cache and preserves drafts. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `read_cache` (" +
                        "`key` TEXT NOT NULL, `origin` TEXT NOT NULL, `accountScope` TEXT NOT NULL, " +
                        "`kind` TEXT NOT NULL, `resourceId` TEXT NOT NULL, `page` INTEGER NOT NULL, " +
                        "`payload` TEXT NOT NULL, `fetchedAt` INTEGER NOT NULL, `lastAccessAt` INTEGER NOT NULL, " +
                        "`sizeBytes` INTEGER NOT NULL, PRIMARY KEY(`key`))"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_read_cache_origin` ON `read_cache` (`origin`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_read_cache_accountScope` ON `read_cache` (`accountScope`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_read_cache_kind` ON `read_cache` (`kind`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_read_cache_lastAccessAt` ON `read_cache` (`lastAccessAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_read_cache_fetchedAt` ON `read_cache` (`fetchedAt`)")
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_read_cache_origin_accountScope_kind_resourceId_page` " +
                        "ON `read_cache` (`origin`, `accountScope`, `kind`, `resourceId`, `page`)"
                )
            }
        }
    }
}
