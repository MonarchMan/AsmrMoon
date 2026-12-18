package dev.asmrmoon.data.local.database

import androidx.room.Database
import androidx.room.RoomDatabase
import dev.asmrmoon.data.local.dao.FavoriteDao
import dev.asmrmoon.data.local.dao.OfflineDao
import dev.asmrmoon.data.local.entity.Favorite
import dev.asmrmoon.data.local.entity.Offline
import dev.asmrmoon.data.local.entity.Transfer

/** 下载与收藏共用持久库，清除媒体缓存不会删除下载。 */
@Database(entities = [Favorite::class, Offline::class, Transfer::class], version = 2)
abstract class LibraryDatabase : RoomDatabase() {
    abstract fun favorites(): FavoriteDao
    abstract fun offline(): OfflineDao
}
