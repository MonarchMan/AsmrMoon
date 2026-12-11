package dev.asmrmoon.data.local.database

import androidx.room.*
import dev.asmrmoon.data.local.dao.FavoriteDao
import dev.asmrmoon.data.local.entity.Favorite

@Database(entities = [Favorite::class], version = 1)
abstract class LibraryDatabase : RoomDatabase() {
    abstract fun favorites(): FavoriteDao
}
