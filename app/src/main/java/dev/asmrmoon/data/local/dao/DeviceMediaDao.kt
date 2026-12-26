package dev.asmrmoon.data.local.dao

import androidx.room.Dao
import androidx.room.Delete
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

    @Query("SELECT * FROM device_media")
    suspend fun files(): List<DeviceMedia>

    @Query("SELECT * FROM device_media WHERE id = :id")
    suspend fun find(id: String): DeviceMedia?

    @Query("SELECT * FROM device_media WHERE authority = :authority AND documentId = :documentId")
    suspend fun byDocument(authority: String, documentId: String): DeviceMedia?

    @Query("SELECT * FROM device_media WHERE directUri = :uri LIMIT 1")
    suspend fun byDirectUri(uri: String): DeviceMedia?

    @Query("SELECT * FROM device_media WHERE fileName = :name AND size = :size AND authority != :authority")
    suspend fun candidates(name: String, size: Long, authority: String): List<DeviceMedia>

    @Upsert
    suspend fun save(item: DeviceMedia)

    @Upsert
    suspend fun saveFiles(items: List<DeviceMedia>)

    @Delete
    suspend fun removeFiles(items: List<DeviceMedia>)

    @Query("SELECT * FROM device_folders ORDER BY name, id")
    fun observeFolders(): Flow<List<DeviceFolder>>

    @Query("SELECT * FROM device_folders")
    suspend fun folders(): List<DeviceFolder>

    @Query("SELECT * FROM device_folders WHERE id = :id")
    suspend fun folder(id: String): DeviceFolder?

    @Upsert
    suspend fun saveFolder(folder: DeviceFolder)

    @Upsert
    suspend fun saveFolders(items: List<DeviceFolder>)

    @Delete
    suspend fun removeFolders(items: List<DeviceFolder>)
}
