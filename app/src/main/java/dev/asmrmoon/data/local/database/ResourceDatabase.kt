package dev.asmrmoon.data.local.database

import androidx.room.*
import dev.asmrmoon.data.local.dao.ResourceDao
import dev.asmrmoon.data.local.entity.ResourceRow

@Database(entities = [ResourceRow::class], version = 1)
internal abstract class ResourceDatabase : RoomDatabase() {
    abstract fun resources(): ResourceDao
}
