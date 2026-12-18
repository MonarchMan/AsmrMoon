package dev.asmrmoon.data.local.database

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import dev.asmrmoon.data.local.dao.FavoriteDao
import dev.asmrmoon.data.local.dao.OfflineDao
import dev.asmrmoon.data.local.entity.Favorite
import dev.asmrmoon.data.local.entity.Offline
import dev.asmrmoon.data.local.entity.Transfer

/** 下载与收藏共用持久库，清除媒体缓存不会删除下载。 */
@Database(entities = [Favorite::class, Offline::class, Transfer::class], version = 3)
abstract class LibraryDatabase : RoomDatabase() {
    abstract fun favorites(): FavoriteDao
    abstract fun offline(): OfflineDao

    companion object {
        /** v2 原有下载、任务与收藏原地保留，下一次目录检查再补齐来源信息。 */
        val FROM_2_TO_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE offline ADD COLUMN sourceSize INTEGER")
                db.execSQL("ALTER TABLE offline ADD COLUMN sourceModified INTEGER")
            }
        }
    }
}
