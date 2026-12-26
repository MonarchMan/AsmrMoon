package dev.asmrmoon.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import dev.asmrmoon.data.local.entity.DeviceFolder
import dev.asmrmoon.data.local.entity.DeviceMedia
import kotlinx.coroutines.flow.Flow

/** 本地媒体索引。相同文档即使通过文件和目录两种方式导入，也只占用一个媒体标识。 */
@Dao
interface DeviceMediaDao {
    @Query("SELECT * FROM device_media ORDER BY addedAt DESC, rowid DESC")
    fun observe(): Flow<List<DeviceMedia>>

    @Query("SELECT * FROM device_media WHERE id = :id")
    suspend fun find(id: String): DeviceMedia?

    @Query("SELECT * FROM device_media WHERE authority = :authority AND documentId = :documentId")
    suspend fun byDocument(authority: String, documentId: String): DeviceMedia?

    @Upsert
    suspend fun save(item: DeviceMedia)

    @Query("SELECT * FROM device_folders WHERE id = :id")
    suspend fun folder(id: String): DeviceFolder?

    @Upsert
    suspend fun saveFolder(folder: DeviceFolder)
}
