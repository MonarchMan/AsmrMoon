package dev.asmrmoon.data.local.dao

import androidx.room.*
import dev.asmrmoon.data.local.entity.Offline
import dev.asmrmoon.data.local.entity.Transfer
import kotlinx.coroutines.flow.Flow

/** 文件发布和任务状态分别写入，下载过程不占用数据库事务。 */
@Dao
interface OfflineDao {
    @Query("SELECT * FROM offline WHERE path LIKE '/%' ORDER BY date DESC")
    fun observe(): Flow<List<Offline>>

    @Query("SELECT * FROM offline")
    suspend fun files(): List<Offline>

    @Query("SELECT * FROM offline WHERE path = :path")
    suspend fun find(path: String): Offline?

    @Upsert
    suspend fun save(rows: List<Offline>)

    /** 仅修改仍指向同一文件的记录，避免覆盖同时发生的删除操作。 */
    @Query("UPDATE offline SET folder = :folder, sourceSize = :size, sourceModified = :modified WHERE path = :path AND uri = :uri")
    suspend fun regroup(path: String, uri: String, folder: String, size: Long?, modified: Long?): Int

    @Delete
    suspend fun remove(row: Offline)

    @Query("SELECT * FROM transfers WHERE path LIKE '/%' ORDER BY created")
    fun tasks(): Flow<List<Transfer>>

    @Upsert
    suspend fun update(task: Transfer)

    @Query("DELETE FROM transfers WHERE id = :id")
    suspend fun finish(id: String)
}
