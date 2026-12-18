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
import dev.asmrmoon.data.local.entity.TransferFile
import dev.asmrmoon.data.local.entity.Subscription
import dev.asmrmoon.data.local.entity.SeenFile

/** 下载与收藏共用持久库，清除媒体缓存不会删除下载。 */
@Database(entities = [Favorite::class, Offline::class, Transfer::class, TransferFile::class,
    Subscription::class, SeenFile::class], version = 6)
abstract class LibraryDatabase : RoomDatabase() {
    abstract fun favorites(): FavoriteDao
    abstract fun offline(): OfflineDao

    companion object {
        /** v5 未记录暂停时间，旧暂停项从升级时起享有完整保留期。首次启动再核对真实文件长度。 */
        val FROM_5_TO_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val now = System.currentTimeMillis()
                for (table in listOf("transfers", "transfer_files")) {
                    db.execSQL("ALTER TABLE $table ADD COLUMN pausedAt INTEGER")
                    db.execSQL("UPDATE $table SET pausedAt = $now WHERE status = 'paused'")
                }
                db.execSQL("ALTER TABLE transfer_files ADD COLUMN downloadedBytes INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE transfer_files ADD COLUMN totalBytes INTEGER")
                db.execSQL("ALTER TABLE transfer_files ADD COLUMN updatedAt INTEGER")
            }
        }

        /** 原有下载任务全部视为手动任务，空订阅表不会自行启动后台下载。 */
        val FROM_4_TO_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE transfers ADD COLUMN subscriptionId TEXT")
                db.execSQL("""CREATE TABLE subscriptions (
                    id TEXT NOT NULL PRIMARY KEY, owner TEXT, path TEXT NOT NULL, filter TEXT NOT NULL,
                    batch INTEGER NOT NULL, enabled INTEGER NOT NULL, initialized INTEGER NOT NULL,
                    checkedAt INTEGER NOT NULL, message TEXT)""")
                db.execSQL("""CREATE TABLE subscription_files (
                    subscriptionId TEXT NOT NULL, path TEXT NOT NULL, size INTEGER, modified INTEGER,
                    PRIMARY KEY(subscriptionId, path), FOREIGN KEY(subscriptionId) REFERENCES subscriptions(id)
                    ON UPDATE NO ACTION ON DELETE CASCADE)""")
            }
        }

        /** 旧任务没有明细，恢复后按原路径扫描一次。原有状态、索引和收藏保持不变。 */
        val FROM_3_TO_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE transfers ADD COLUMN priority INTEGER NOT NULL DEFAULT 0")
                db.execSQL("""CREATE TABLE transfer_files (
                    taskId TEXT NOT NULL, path TEXT NOT NULL, sourceSize INTEGER, sourceModified INTEGER,
                    status TEXT NOT NULL, error TEXT, priority INTEGER NOT NULL, PRIMARY KEY(taskId, path),
                    FOREIGN KEY(taskId) REFERENCES transfers(id) ON UPDATE NO ACTION ON DELETE CASCADE)""")
            }
        }

        /** v2 原有下载、任务与收藏原地保留，下一次目录检查再补齐来源信息。 */
        val FROM_2_TO_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE offline ADD COLUMN sourceSize INTEGER")
                db.execSQL("ALTER TABLE offline ADD COLUMN sourceModified INTEGER")
            }
        }
    }
}
