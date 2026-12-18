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

    @Delete
    suspend fun remove(row: Offline)

    @Query("SELECT * FROM transfers WHERE path LIKE '/%' ORDER BY created")
    fun tasks(): Flow<List<Transfer>>

    @Upsert
    suspend fun update(task: Transfer)

    @Query("DELETE FROM transfers WHERE id = :id")
    suspend fun finish(id: String)
}
